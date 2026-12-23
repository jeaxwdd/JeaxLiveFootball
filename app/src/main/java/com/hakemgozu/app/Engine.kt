package com.hakemgozu.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.camera.core.ImageProxy
import java.io.ByteArrayOutputStream
import java.nio.ByteOrder
import java.nio.IntBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.min

enum class Mode { CAMERA, TV, VIDEO, DEMO }

/** VAR tekrarı için tek kare: görüntü (ya da demo durumu) + o anki analiz ve poz. */
class ReplayFrame(val scene: Scene, val pose: FloatArray, val f: Float, val jpeg: ByteArray?, val sim: FloatArray?)

class Engine(private val ctx: Context) : SensorEventListener {
    val poses = PoseBuffer()
    @Volatile var scene = Scene.EMPTY; private set
    @Volatile var mode: Mode? = null; private set
    @Volatile var baseFocal = 0.72f
    @Volatile var zoom = 1f
    @Volatile var fovScale = 1f
    val focal get() = baseFocal * zoom * fovScale
    /** Elle ince ayar; gerçek gecikme [onShown] ile her karede ölçülür. */
    @Volatile var latencyMs = 0f
    private var shownPrev = 0L; private var shownT = 0L; private var shownGap = 33_333_333L
    /** Ekrandaki kamera karesinin ölçülen gecikmesi (ms); henüz ölçülmediyse 0. */
    var shownLag = 0f; private set

    /** TextureView çizilirken, ana iş parçacığında. [ts] bir önceki karenindir; şimdi basılan kare bir aralık sonrakidir. */
    fun onShown(ts: Long) {
        val g = ts - shownPrev; if (shownPrev != 0L && g in 6_000_000L..110_000_000L) shownGap += (g - shownGap) / 4
        shownPrev = ts; shownT = ts + shownGap
    }
    /** Ekrandaki video karesi: katman kareler arasında kendi başına ilerlemez. */
    fun onVideoShown(t: Long) { shownT = t }
    /** Çizimin ait olduğu an: kamerada ekrandaki karenin çekildiği an, diğer modlarda şimdi. */
    fun displayTime(now: Long): Long {
        val cam = mode == Mode.CAMERA || mode == Mode.TV
        if (cam && now - shownT in 0..300_000_000L) { shownLag += 0.05f * ((now - shownT) / 1e6f - shownLag); return shownT - (latencyMs * 1e6f).toLong() }
        if (mode == Mode.VIDEO && now - shownT in 0..300_000_000L) return shownT
        return now - ((latencyMs + if (cam) 60f else 0f) * 1e6f).toLong()
    }
    @Volatile var aspect = 16f / 9
    @Volatile var rotation = Surface.ROTATION_90
    @Volatile var inferMs = 0f; private set
    @Volatile var analysisFps = 0f; private set
    @Volatile var status = ""; private set
    @Volatile var paused = false

    private val main = Handler(Looper.getMainLooper())
    private val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "analiz") }
    private val jpegExec = Executors.newSingleThreadExecutor { r -> Thread(r, "tekrar").apply { priority = Thread.MIN_PRIORITY } }
    /** Görüntü hareketi her karede burada ölçülür; yapay zekâ meşgulken bile katman kamerayla birlikte döner. */
    private val motionExec = Executors.newSingleThreadExecutor { r -> Thread(r, "hareket").apply { priority = Thread.NORM_PRIORITY + 2 } }
    fun analyzerExecutor() = motionExec
    var onEvent: (Event) -> Unit = {}
    val tracker = Tracker { e -> main.post { onEvent(e) } }
    private val fusion = Fusion(tracker); private val flow = fusion.flow
    /** Kullanıcı ayarı: tespit eşikleri (0 seçici .. 1 hassas) ve model tercihi. */
    @Volatile var sense = 0.5f; @Volatile var ballSense = 0.5f
    @Volatile var quality = 0; set(v) { if (field != v) { field = v; exec.execute { det?.close(); det = null; if (mode != null && mode != Mode.DEMO) ensureDetector() } } }

    private var det: Detector? = null
    private val motion = ImageMotion()
    private var yaw = 0f; private var pitch = 0f; @Volatile private var horizonOk = false
    private var regionIdx = 0; private var scanIdx = 0
    private var lastT = 0L
    private val cam = Cam()
    private val busy = AtomicBoolean(false)
    private var epoch = 0

    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rot: Sensor? = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) ?: sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val r9 = FloatArray(9); private val pose9 = FloatArray(9)
    /** Kamera modunda jiroskop varsa sensör, yoksa görüntü hareketi kullanılır. */
    private val imagePose get() = mode == Mode.VIDEO || mode == Mode.TV || rot == null

    // ---- yaşam döngüsü ----
    fun start(m: Mode) {
        stop(); mode = m; paused = false; zoom = 1f; demoT = 0L; if (m == Mode.DEMO) aspect = 16f / 9
        val e = ++epoch
        latencyMs = if (m == Mode.CAMERA || m == Mode.TV) latencyMs else 0f
        poses.clear(); tracker.reset(); fusion.reset(); scene = Scene.EMPTY; clearReplay()
        if (m == Mode.VIDEO || m == Mode.TV) baseFocal = 0.95f
        motionExec.execute { motion.reset(); synchronized(poseLock) { yaw = 0f; pitch = 0f }; motionT = 0L }
        exec.execute { horizonOk = false; lastT = 0L; frameT = 0L; analysisFps = 0f; inferMs = 0f; if (m != Mode.DEMO && e == epoch) ensureDetector() }
        resume()
    }

    fun resume() { if (mode == Mode.CAMERA && rot != null) { sm.unregisterListener(this); sm.registerListener(this, rot, 5000) } }
    fun pause() { sm.unregisterListener(this) }
    fun stop() { pause(); mode = null; epoch++ }
    fun close() { stop(); exec.execute { det?.close(); det = null }; exec.shutdown(); motionExec.shutdown(); jpegExec.shutdown() }

    /** Kamera/video kullanılmıyorken yapay zekâyı, kare belleğini ve tekrar kaydını bırakır; gerekince yeniden yüklenir. */
    fun trim() { if (mode == null || mode == Mode.DEMO) { exec.execute { if (mode == null || mode == Mode.DEMO) { det?.close(); det = null; rgb = IntArray(0) } }; motionExec.execute { if (mode == null || mode == Mode.DEMO) flow.free() } } }

    private fun ensureDetector(): Detector? {
        det?.let { return it }
        status = ""
        return try { Detector(ctx, quality).also { det = it; status = if (it.gpu) "GPU" else "CPU" } }
        catch (e: Throwable) { Log.e("HakemGozu", "model yuklenemedi", e); status = "!"; null }
    }

    // ---- poz ----
    override fun onSensorChanged(e: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(r9, e.values)
        // ekranın sağı ve yukarısı, telefonun x/y eksenlerinden: dik, yatay ve ters tutuş
        val rx: Float; val ry: Float
        when (rotation) { Surface.ROTATION_90 -> { rx = 0f; ry = -1f }; Surface.ROTATION_180 -> { rx = -1f; ry = 0f }; Surface.ROTATION_270 -> { rx = 0f; ry = 1f }; else -> { rx = 1f; ry = 0f } }
        for (i in 0..2) { val x = r9[i * 3]; val y = r9[i * 3 + 1]; pose9[i] = rx * x + ry * y; pose9[3 + i] = -ry * x + rx * y; pose9[6 + i] = -r9[i * 3 + 2] }
        poses.add(e.timestamp, pose9)
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    // ---- kare girişi ----
    private val poseLock = Any()
    private var motionT = 0L

    /** Sensör yokken kamera dönüşünü ardışık karelerin kaymasından biriktirir. */
    private fun track(f: Frame) {
        if (f.t <= motionT) return
        motionT = f.t; motion.update(f)
        if (motion.cut) { fusion.cut(); horizonOk = false }
        val p = FloatArray(9); val foc = focal
        synchronized(poseLock) {
            yaw = wrap(yaw - atan(motion.dx / f.w / foc)); pitch = clamp(pitch + atan(motion.dy / f.w / foc), -1.2f, 0.8f)
            poseFrom(yaw, pitch, 0f, p); poses.add(f.t, p)
        }
    }

    /** Kare işleme süresi (ms) ve saniyedeki kare sayısı: kare takibinin hızı. */
    @Volatile var flowMs = 0f; private set
    @Volatile var flowFps = 0f; private set
    private var frameT = 0L

    /** CameraX karesi: hareket iş parçacığında, her karede. */
    fun onImage(img: ImageProxy, tNs: Long) {
        val s: Flow.Slot
        try {
            if (paused || mode != Mode.CAMERA && mode != Mode.TV) return
            s = flow.next(img.width, img.height); val f = s.f; val pl = img.planes[0]
            val b = pl.buffer.order(ByteOrder.nativeOrder()).asIntBuffer(); val stride = pl.rowStride / 4
            if (stride == f.w) { b.position(0); b.get(f.px, 0, f.w * f.h) } else for (y in 0 until f.h) { b.position(y * stride); b.get(f.px, y * f.w, f.w) }
        } catch (e: Exception) { Log.w("HakemGozu", "kare okunamadi", e); return } finally { img.close() }
        aspect = s.f.w / s.f.h.toFloat(); frame(s, tNs)
    }

    private fun frame(s: Flow.Slot, tNs: Long) {
        if (tNs <= frameT) return
        val b0 = SystemClock.elapsedRealtimeNanos(); s.f.t = tNs
        if (imagePose) track(s.f)
        if (!poses.at(tNs, s.pose)) poseFrom(0f, -0.05f, 0f, s.pose)
        s.foc = focal
        if (frameT != 0L) flowFps += 0.1f * (min(1e9f / (tNs - frameT), 240f) - flowFps); frameT = tNs
        val e = epoch; val sc = fusion.frame(s, tNs); if (e == epoch) scene = sc
        flowMs += 0.1f * ((SystemClock.elapsedRealtimeNanos() - b0) / 1e6f - flowMs)
        if (busy.compareAndSet(false, true)) {
            try { exec.execute { try {
                // biter bitmez en yeni kareye geç: bir sonraki kareyi beklemek tespiti yarıya düşürüyordu
                var c = s; var n = 0
                while (e == epoch && !paused) { flow.pinned = c; analyze(c); val l = flow.latest; if (l.t <= c.t || ++n > 8) break; c = l }
            } finally { flow.pinned = null; busy.set(false) } } } catch (_: java.util.concurrent.RejectedExecutionException) { flow.pinned = null; busy.set(false) }
        }
    }

    private val gate = AtomicBoolean(false)
    fun wantsBitmap() = mode == Mode.VIDEO && !paused && !gate.get()
    /** Video karesi: UI iş parçacığında alınır, hareket iş parçacığında işlenir; meşgulse kare atlanır. */
    fun onBitmap(bm: Bitmap, tNs: Long) {
        if (!gate.compareAndSet(false, true)) return
        val e = epoch
        try { motionExec.execute { try { if (e == epoch) { val s = flow.next(bm.width, bm.height); bm.copyPixelsToBuffer(IntBuffer.wrap(s.f.px)); frame(s, tNs) } } finally { gate.set(false) } } } catch (_: java.util.concurrent.RejectedExecutionException) { gate.set(false) }
    }

    /** Demo: sahne benzetimden hazır gelir. */
    fun onDemo(s: Scene, pose: FloatArray, sim: FloatArray) { scene = s; if (s.t - demoT > 40_000_000L || s.t < demoT) { demoT = s.t; pushReplay(ReplayFrame(s, pose.copyOf(), focal, null, sim)) } }
    private var demoT = 0L

    private fun fps(t: Long) { if (lastT != 0L && t > lastT) { val f = 1e9f / (t - lastT); analysisFps += 0.1f * (f - analysisFps) }; lastT = t }

    /** Topa ayrılan bakış sayacı. */
    private var turn = 0; private var chase = 0
    private fun analyze(sl: Flow.Slot) {
        val d = ensureDetector() ?: return
        val f = sl.f; val e = epoch; val foc = sl.foc; val w = f.w.toFloat(); val t = sl.t
        if (t <= lastT) return
        fps(t)
        val pose = sl.pose.copyOf(); pose.copyInto(cam.p); cam.f = foc; cam.h = tracker.camH
        val px = 1f / (w * foc); val start = SystemClock.elapsedRealtimeNanos(); val raw = ArrayList<Det>()
        val q = min(f.w, f.h); val known = tracker.ballKnown; val dir = tracker.lookAt(t / 1e9)
        var looked = false; val low = 0.16f - 0.12f * ballSense; val pt = 0.42f - 0.26f * sense
        // topun çevresinden yakın plan: tam kare tuvalinin boş kalan şeridine sığar, ek süre istemez
        var bx = -1; var by = -1; var bs = 0
        if (dir != null && cam.projectDir(dir[0], dir[1]) && abs(cam.u) < 0.52f && abs(cam.v) < 0.52f / aspect) {
            bs = d.spare(f); bs = (dir[2] / px * 12).toInt().coerceIn(bs, min(q, 3 * bs)); bx = (cam.u * w + f.w / 2 - bs / 2).toInt().coerceIn(0, f.w - bs); by = (cam.v * w + f.h / 2 - bs / 2).toInt().coerceIn(0, f.h - bs)
        }
        val regions = ArrayList<IntArray>()
        // top gözden kaçtı: iki bakıştan biri gitmiş olabileceği yere (kale hizası, hava, hesaplanan yol) birebir ölçekte yakın plan
        val gone = tracker.unseen(t / 1e9); val lostNow = gone in 0.09f..1.4f; val pend = bs > 0 && tracker.pending(t / 1e9); val near = if (!pend && (lostNow || !known)) chase++ % 2 == 0 else false
        // bir kez görülen aday: hemen aynı yerden bir yakın plan daha; yoksa hareket ipucu
        val mv = if (pend && cam.projectDir(dir!![0], dir[1])) floatArrayOf(cam.u * w + f.w / 2, cam.v * w + f.h / 2) else if (near && (!lostNow || chase % 4 == 1)) fusion.hint(sl, cam) else null
        if (mv != null) { cam.u = (mv[0] - f.w / 2) / w; cam.v = (mv[1] - f.h / 2) / w }
        if (mv != null || near && lostNow && tracker.hunt(t / 1e9, chase / 2).let { cam.projectDir(it[0], it[1]) }) {
            val s = min(q, max(416, q * 5 / 9)); val x = (clamp(cam.u, -0.5f, 0.5f) * w * (if (mv != null) 1f else 0.7f) + f.w / 2 - s / 2).toInt().coerceIn(0, f.w - s); val y = (cam.v * w + f.h / 2 - s / 2).toInt().coerceIn(0, f.h - s)
            regions.add(intArrayOf(x, y, s, s)); d.run(f, x, y, s, s, raw, 0.2f, pt)
        } else if (!known && turn++ % 3 == 2) {
            // top kayıp: her üç bakıştan biri küçük bölgeleri sırayla gezer
            val s = min(q, max(416, q * 5 / 9)); val nx = (f.w * 10 / s + 8) / 9; val ny = (f.h * 10 / s + 8) / 9; val i = scanIdx++ % (nx * ny); val ix = i % nx; val iy = i / nx
            val r = intArrayOf(if (nx > 1) (f.w - s) * ix / (nx - 1) else 0, if (ny > 1) (f.h - s) * iy / (ny - 1) else 0, s, s); regions.add(r); d.run(f, r[0], r[1], s, s, raw, 0.2f, pt)
        } else {
            val c = tracker.plan(0.3f * q * px).let { it[regionIdx++ % it.length] }
            if (c == 'Z' && !(known && sinceBall >= 3)) {
                sinceBall++; val h = d.stripH(f); cam.projectDir(cam.camYaw, tracker.farMid()); val y = (cam.v * w + f.h / 2 - h / 2).toInt().coerceIn(0, f.h - h)
                regions.add(intArrayOf(0, y, f.w, h, d.stripW(f))); d.strip(f, y, raw, 0.25f, pt)
            } else if (c == 'F' || known && ++sinceBall > (if (tracker.quick()) 2 else 3)) {
                sinceBall = 0; regions.add(intArrayOf(0, 0, f.w, f.h)); d.mosaic(f, bx, by, bs, raw, 0.25f, low, pt)
                if (bs > 0) looked = true
            } else {
                // uzaktakiler için yakın plan kare: yatayda sol/sağ, dikeyde oyuncuların bulunduğu yükseklik
                val r = if (f.w >= f.h) intArrayOf(if (c == 'L') 0 else f.w - q, 0, q, q) else intArrayOf(0, ((if (cam.projectDir(cam.camYaw, -0.06f)) cam.v * w + f.h / 2 else f.h / 2f) - q * (if (c == 'L') 0.5f else 0.3f)).toInt().coerceIn(0, f.h - q), q, q)
                regions.add(r); d.run(f, r[0], r[1], q, q, raw, 0.2f, pt)
                looked = dir != null && bx + bs / 2 in r[0] + 8..r[0] + q - 8 && by + bs / 2 in r[1] + 8..r[1] + q - 8 && f.h <= 720
            }
        }
        inferMs += 0.1f * ((SystemClock.elapsedRealtimeNanos() - start) / 1e6f - inferMs)
        if (e != epoch) return
        val obs = toObs(f, nms(raw), cam, px, tracker.recent(t / 1e9))
        if (imagePose) horizonStep(obs, px, horizonOk).let { if (it != 0f) { horizonOk = true; synchronized(poseLock) { pitch -= it; poses.shift(0f, it) }; fusion.shift(-it); for (o in obs) o.pitch -= it; shiftPose(cam.p, 0f, it) } }
        tracker.fixPose = imagePose
        val r = regions[0]
        val s = fusion.detected(t, obs, px, looked) { yw, pp, ha ->
            cam.projectDir(yw, pp) && run { val x = cam.u * w + f.w / 2; val y = cam.v * w + f.h / 2; val hp = ha / px; x > r[0] + 0.3f * hp + 6 && x < r[0] + r[2] - 0.3f * hp - 6 && y < r[1] + r[3] - 6 && y - hp > r[1] + 6 && hp * (if (r.size > 4) 1f else d.scale(r[2], r[3])) > 24 &&
                // şeridin parça sınırında kesilen oyuncu "yok" sayılmaz
                (r.size < 5 || (0..2).none { k -> val a = (f.w - r[4]) * k / 2f; abs(x - a) < 0.3f * hp + 6 || abs(x - a - r[4]) < 0.3f * hp + 6 }) }
        }
        if (e != epoch) return
        scene = s
        jpeg(f, s, pose, foc)
    }
    private var sinceBall = 0

    // ---- VAR tekrar halkası (son ~8 sn) ----
    private val ring = ArrayDeque<ReplayFrame>()
    private var rgb = IntArray(0)
    private val jpegBusy = AtomicBoolean(false)

    private fun pushReplay(r: ReplayFrame) = synchronized(ring) {
        ring.addLast(r); while (ring.size > 2 && r.scene.t - ring.first().scene.t > 8_000_000_000L) ring.removeFirst()
    }
    private fun clearReplay() = synchronized(ring) { ring.clear() }
    fun replay(): List<ReplayFrame> = synchronized(ring) { ring.toList() }

    private var jpegT = 0L
    private fun jpeg(f: Frame, s: Scene, pose: FloatArray, foc: Float) {
        // tekrar için saniyede ~20 kare yeter: bellek boşa dolmasın
        if (s.t - jpegT in 0..44_000_000L || !jpegBusy.compareAndSet(false, true)) return
        jpegT = s.t
        val e = epoch
        try {
            jpegExec.execute {
                try {
                    // kare halkası 8 karelik: kopya, üstüne yazılmadan çok önce biter
                    val w = if (f.w >= f.h) 854 else 480; val h = w * f.h / f.w; if (rgb.size != w * h) rgb = IntArray(w * h)
                    for (y in 0 until h) { val r = y * f.h / h * f.w; for (x in 0 until w) { val p = f.px[r + x * f.w / w]; rgb[y * w + x] = p and 0xFF00FF00.toInt() or (p and 255 shl 16) or (p shr 16 and 255) } }
                    val bm = Bitmap.createBitmap(rgb, w, h, Bitmap.Config.ARGB_8888); val o = ByteArrayOutputStream(80_000)
                    bm.compress(Bitmap.CompressFormat.JPEG, 72, o); bm.recycle()
                    if (e == epoch) pushReplay(ReplayFrame(s, pose, foc, o.toByteArray(), null))
                } finally { jpegBusy.set(false) }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) { jpegBusy.set(false) }
    }
}

fun decodeReplay(r: ReplayFrame, reuse: Bitmap?): Bitmap? = r.jpeg?.let {
    val o = BitmapFactory.Options().apply { inMutable = true; inBitmap = reuse }
    try { BitmapFactory.decodeByteArray(it, 0, it.size, o) } catch (_: IllegalArgumentException) { BitmapFactory.decodeByteArray(it, 0, it.size) }
}
