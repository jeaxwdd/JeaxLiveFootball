package com.hakemgozu.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** 3B dünya -> ekran çizim yardımcısı. Kare başına bellek ayırmaz. */
class Draw3(val dp: Float) {
    val cam = Cam(); var w = 0f; var h = 0f; var s = 1f
    val path = Path()
    private val a = FloatArray(48); private val b = FloatArray(64)
    fun sx(u: Float) = w / 2 + u * s
    fun sy(v: Float) = h / 2 + v * s
    fun depth(x: Float, y: Float) = (x - cam.cx) * cam.p[6] + (y - cam.cy) * cam.p[7]

    private fun toCam(xw: Float, yw: Float, z: Float, o: Int, t: FloatArray) {
        val p = cam.p; val x = xw - cam.cx; val y = yw - cam.cy; val dz = z - cam.h
        t[o] = x * p[0] + y * p[1] + dz * p[2]; t[o + 1] = x * p[3] + y * p[4] + dz * p[5]; t[o + 2] = x * p[6] + y * p[7] + dz * p[8]
    }

    /** n köşeli çokgeni yakın düzlemde kırpıp [path]'e koyar. */
    fun poly(v: FloatArray, n: Int): Boolean {
        for (i in 0 until n) toCam(v[i * 3], v[i * 3 + 1], v[i * 3 + 2], i * 3, a)
        var m = 0
        for (i in 0 until n) {
            val j = (i + 1) % n; val zi = a[i * 3 + 2] - NEAR; val zj = a[j * 3 + 2] - NEAR
            if (zi >= 0) { for (k in 0..2) b[m * 3 + k] = a[i * 3 + k]; m++ }
            if (zi >= 0 != zj >= 0) { val f = zi / (zi - zj); for (k in 0..2) b[m * 3 + k] = a[i * 3 + k] + (a[j * 3 + k] - a[i * 3 + k]) * f; m++ }
        }
        if (m < 3) return false
        path.rewind()
        for (i in 0 until m) { val z = b[i * 3 + 2]; val x = sx(cam.f * b[i * 3] / z); val y = sy(-cam.f * b[i * 3 + 1] / z); if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
        path.close(); return true
    }

    /** [wm]: metre cinsinden kalınlık. */
    fun line(c: Canvas, x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, wm: Float, p: Paint) {
        toCam(x0, y0, z0, 0, a); toCam(x1, y1, z1, 3, a)
        if (a[2] < NEAR && a[5] < NEAR) return
        if (a[2] < NEAR || a[5] < NEAR) { val i = if (a[2] < NEAR) 0 else 3; val o = 3 - i; val f = (NEAR - a[i + 2]) / (a[o + 2] - a[i + 2]); for (k in 0..2) a[i + k] += (a[o + k] - a[i + k]) * f }
        p.strokeWidth = max(wm * cam.f * s * 2 / (a[2] + a[5]), dp * 0.5f)
        c.drawLine(sx(cam.f * a[0] / a[2]), sy(-cam.f * a[1] / a[2]), sx(cam.f * a[3] / a[5]), sy(-cam.f * a[4] / a[5]), p)
    }

    fun dot(c: Canvas, x: Float, y: Float, z: Float, wm: Float, p: Paint) { if (cam.project(x, y, z)) { p.strokeWidth = max(wm * cam.f * s / cam.z, dp * 0.7f); c.drawPoint(sx(cam.u), sy(cam.v), p) } }

    /** Yerde r yarıçaplı daire; tamamı kameranın önündeyse. */
    fun disc(x: Float, y: Float, r: Float, z: Float = 0f): Boolean {
        path.rewind()
        for (i in 0 until 30) { if (!cam.project(x + r * COS[i], y + r * SIN[i], z) || cam.z < NEAR) return false; if (i == 0) path.moveTo(sx(cam.u), sy(cam.v)) else path.lineTo(sx(cam.u), sy(cam.v)) }
        path.close(); return true
    }
    private companion object { const val NEAR = 0.25f; val COS = FloatArray(30) { cos(it / 30f * 6.28319f) }; val SIN = FloatArray(30) { sin(it / 30f * 6.28319f) } }
}

private class Vis(val id: Int) {
    var yaw = 0f; var pitch = 0f; var ha = 0f; var a = 0f; var born = 0f; var live = false; var p: PlayerS? = null; var own = 0f; var hot = 0f
    val ty = FloatArray(40); val tp = FloatArray(40); var n = 0; var tt = 0f
    var sx = 0f; var sy = 0f; var hp = 0f; var on = false
}
private class Spark(val from: Int, val to: Int, val team: Int, val t: Float, val kind: Int, val x: Float = 0f, val y: Float = 0f)

class ArView(ctx: Context, private val eng: Engine, val opt: Opts) : View(ctx), Choreographer.FrameCallback {
    /** Birim boy: ekranın dar kenarına oranlanır, küçük ve büyük telefonda arayüz aynı yeri kaplar. */
    private var dens = resources.displayMetrics.density
    private var dp = dens
    private val d = Draw3(dens)
    private val bold: Typeface = resources.getFont(R.font.barlow_bold)
    private val semi: Typeface = resources.getFont(R.font.barlow_semibold)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = semi; fontFeatureSettings = "tnum" }
    private val bmp = Paint(Paint.FILTER_BITMAP_FLAG)
    private val rf = RectF(); private val dst = RectF(); private val src = Rect(); private val hole = Path(); private val hull = Path()
    private val vis = HashMap<Int, Vis>(); private val fx = ArrayList<Spark>()
    private val poly = FloatArray(12); private val q = FloatArray(3)
    private var time = 0f; private var prevNs = 0L; private var frames = 0; private var fpsT = 0L; private var running = false
    private val clock = SystemClock.elapsedRealtimeNanos() - System.nanoTime()
    var sim: Sim? = null; private var simFrame: FloatArray? = null
    // top
    private var by = 0f; private var bp = 0f; private var ba = 0f; private var bAlpha = 0f; private var bOn = false
    private val bty = FloatArray(56); private val btp = FloatArray(56); private val btz = FloatArray(56); private var btn = 0
    // iniş
    private var lx = 0f; private var ly = 0f; private var ls = 1f; private var lA = 0f; private var lTotal = 1f; private var lBorn = 0f; private var lLeft = 0f
    /** Ekranda çizilen yörünge: yeni hesapla eski çizim arasındaki fark sönerek kapanır, çizgi zıplamaz. */
    private val pq = FloatArray(PN * 3); private val pe = FloatArray(PN * 3); private var pOn = false; private var pAir = false; private var pSrc: Trajectory? = null; private var pA = 0f; private var pT = 0.0
    private var range = 30f
    // tekrar
    private var rep: List<ReplayFrame> = emptyList(); private var repIdx = -1; private var repBmp: Bitmap? = null; private var repT = 0f
    private var shade: LinearGradient? = null
    private val live: Boolean get() = eng.mode != null

    fun begin() { if (!running) { running = true; prevNs = 0; Choreographer.getInstance().postFrameCallback(this) } }
    fun halt() { running = false; Choreographer.getInstance().removeFrameCallback(this) }
    fun clear() { pOn = false; pA = 0f; pSrc = null; vis.clear(); fx.clear(); btn = 0; bAlpha = 0f; bOn = false; lA = 0f; simFrame = null; lastDisp = 0; animT = 0; cur = Scene.EMPTY; endReplay(); opt.locked = -1 }

    fun startReplay(): Boolean {
        val r = eng.replay(); if (r.size < 8) return false
        rep = r; repIdx = -1; repT = 0f; opt.replayPos = 0f; opt.replayRun = true; opt.replaying = true; vis.clear(); btn = 0; lA = 0f; return true
    }
    fun seekReplay(f: Float) { opt.replayPos = f; if (rep.isNotEmpty()) repT = f * (rep.last().scene.t - rep[0].scene.t) / 1e9f }
    fun endReplay() { if (opt.replaying) { opt.replaying = false; vis.clear(); btn = 0; lA = 0f }; rep = emptyList(); repBmp = null }

    fun event(e: Event) {
        if (opt.replaying) return
        when (e.type) {
            Ev.PASS, Ev.STEAL -> fx.add(Spark(e.fromId, e.toId, e.team, time, 0))
            Ev.SHOT -> fx.add(Spark(e.fromId, -1, e.team, time, 1))
            Ev.LAND -> fx.add(Spark(-1, -1, -1, time, 2, lx, ly))
            else -> {}
        }
        if (fx.size > 12) fx.removeAt(0)
    }

    /** Dokunulan oyuncuyu kilitle / bırak. */
    fun tap(x: Float, y: Float) {
        val v = vis.values.filter { it.on && it.live }.minByOrNull { hypot(it.sx - x, it.sy - it.hp / 2 - y) }
        val ok = v != null && hypot(v.sx - x, v.sy - v.hp / 2 - y) < max(v.hp * 0.7f, 40 * dp)
        opt.locked = if (ok && v!!.id != opt.locked) v.id else -1
    }

    override fun doFrame(ns: Long) {
        if (!running) return
        Choreographer.getInstance().postFrameCallback(this)
        val dt = if (prevNs == 0L) 0.016f else min((ns - prevNs) / 1e9f, 0.1f); prevNs = ns; time += dt
        frames++; if (ns - fpsT > 500_000_000L) { if (fpsT != 0L) opt.uiFps = frames * 1e9f / (ns - fpsT); fpsT = ns; frames = 0 }
        if (live && width > 0) { dueNs = ns; dueDt += dt; invalidate() }
    }

    /** Demoda kırmızı takımı kullanıcı yönetir. */
    private val kitOut = IntArray(3); private var kitKey = -1
    private fun kitCol(): IntArray { val k = opt.kitA * 100 + opt.kitB; if (k != kitKey) { kitKey = k; fun v(i: Int) = Sim.KITS[i].let { floatArrayOf((it shr 16 and 255).toFloat(), (it shr 8 and 255).toFloat(), (it and 255).toFloat()) }
        Theme.teamColors(v(opt.kitA), v(opt.kitB)).copyInto(kitOut) }; return kitOut }
    /** Bekleyen kare: konumlar [onDraw] içinde hesaplanır; o an altta hangi kamera karesinin basıldığı artık bellidir. */
    private var dueNs = 0L; private var dueDt = 0f; private var animT = 0L
    private var lastDisp = 0L
    /** Ekran çentiği payı (px). */
    var insetL = 0f; var insetB = 0f
    /** Açılış ekranının arka planı: yazı ve radar çizilmez. */
    var calm = false
    val camYaw get() = d.cam.camYaw
    private fun tick(ns: Long, dt: Float) {
        d.w = width.toFloat(); d.h = height.toFloat()
        d.s = coverWidth(d.w, d.h, eng.aspect)
        val sm = sim
        var disp = sm?.timeNs ?: eng.displayTime(ns + clock)
        // video/demo duraklatıldığında çizim zamanı da durur
        if (eng.paused && lastDisp != 0L) disp = lastDisp else lastDisp = disp
        val scene: Scene
        if (opt.replaying && rep.isNotEmpty()) {
            val span = (rep.last().scene.t - rep[0].scene.t) / 1e9f
            if (opt.replayRun) { repT += dt * 0.4f; if (repT >= span) repT = 0f; opt.replayPos = repT / max(span, 0.01f) }
            val target = rep[0].scene.t + (repT * 1e9).toLong()
            var i = rep.indexOfLast { it.scene.t <= target }; if (i < 0) i = 0
            val r = rep[i]
            if (i != repIdx) { if (abs(i - repIdx) > 3) { vis.clear(); btn = 0 }; repIdx = i; if (r.jpeg != null) repBmp = decodeReplay(r, repBmp) }
            r.pose.copyInto(d.cam.p); r.sim?.let { q -> d.cam.cx = q[q.size - 3]; d.cam.cy = q[q.size - 2] }; d.cam.f = r.f; scene = r.scene; disp = scene.t; simFrame = r.sim
        } else {
            if (sm != null) {
                sm.camMode = if (calm) 1 else opt.camMode; sm.halfLen = if (calm) 0f else opt.halfMin * 60f; Sim.kitA = opt.kitA; Sim.kitB = opt.kitB; Sim.night = opt.night
                if (!eng.paused) { var left = min(dt, 0.05f) * opt.speed; while (left > 1e-4f) { val h = min(left, 0.034f); sm.step(h); left -= h } }
                sm.camera(dt, d.h > d.w); disp = sm.timeNs; lastDisp = disp
                sm.cam.p.copyInto(d.cam.p); d.cam.cx = sm.cam.cx; d.cam.cy = sm.cam.cy; eng.baseFocal = sm.cam.f; d.cam.f = sm.cam.f
                simFrame = sm.snapshot(); eng.onDemo(sm.scene(kitCol()), d.cam.p, simFrame!!); scene = eng.scene
            } else {
            d.cam.cx = 0f; d.cam.cy = 0f
            if (!eng.poses.at(disp, d.cam.p)) poseFrom(0f, -0.05f, 0f, d.cam.p)
            d.cam.f = eng.focal; scene = eng.scene
            }
        }
        d.cam.h = scene.camH
        animate(scene, disp, dt)
        cur = scene; curT = disp / 1e9
    }
    private var cur = Scene.EMPTY; private var curT = 0.0

    /** Ölçümler arasını hızla doldur, düzeltmeyi yumuşat: 25 Hz tespit ekranda 60/120 Hz akar. */
    private fun animate(s: Scene, disp: Long, dt: Float) {
        val exact = simFrame != null
        val ahead = ((disp - s.t) / 1e9f).coerceIn(-0.1f, 0.3f); val k = if (exact) 1f else 1 - exp(-dt / 0.05f); val mv = ((disp - animT) / 1e9f).let { if (animT == 0L || it !in 0f..0.15f) 0f else it }; animT = disp; val slow = 1 - exp(-dt / 0.14f)
        for (v in vis.values) v.live = false
        for (p in s.players) {
            val e = (ahead + p.lag).coerceIn(-0.1f, 0.35f); val ty = p.yaw + p.vy * e; val tp = p.pitch + p.vp * e
            val v = vis.getOrPut(p.id) { Vis(p.id).also { it.yaw = ty; it.pitch = tp; it.ha = p.ha; it.born = time } }
            v.yaw = wrap(v.yaw + p.vy * mv); v.pitch += p.vp * mv
            v.yaw = wrap(v.yaw + wrap(ty - v.yaw) * k); v.pitch += (tp - v.pitch) * k; v.ha += (p.ha - v.ha) * slow
            v.live = true; v.p = p; v.own += ((if (p.owner) 1f else 0f) - v.own) * slow; v.hot += ((if (p.speed > SPRINT) 1f else 0f) - v.hot) * slow
            v.tt += dt; if (v.tt > 0.045f) { v.tt = 0f; if (v.n == 40) { v.ty.copyInto(v.ty, 0, 1, 40); v.tp.copyInto(v.tp, 0, 1, 40); v.n-- }; val sf = simFrame; if (sf != null) { v.ty[v.n] = sf[(v.id - 1) * 5]; v.tp[v.n++] = sf[(v.id - 1) * 5 + 1] } else { v.ty[v.n] = v.yaw; v.tp[v.n++] = v.pitch } }
        }
        val it = vis.values.iterator()
        while (it.hasNext()) {
            val v = it.next(); v.a += ((if (v.live) 1f else 0f) - v.a) * (1 - exp(-dt / 0.12f)); if (!v.live && v.a < 0.03f) { it.remove(); continue }
            v.on = d.cam.projectDir(v.yaw, v.pitch) && abs(d.cam.u) < 0.7f
            if (v.on) { v.sx = d.sx(d.cam.u); v.sy = d.sy(d.cam.v); v.hp = max(v.ha * d.cam.f * d.s, 6 * dp) }
        }
        val b = s.ball
        if (b != null) {
            var ty = b.yaw; var tp = b.pitch; val j = s.traj; val t = disp / 1e9
            // top için fizik modeli varsa ondan, yoksa sabit hızdan ilerlet; ölçümden kopmasın diye farkı ekle
            var fy = b.vy * mv; var fp = b.vp * mv   // bu karede topun kendi hareketi: süzgeç geride kalmasın
            if (j != null) { j.at(t - mv, q); val ya = atan2(q[0], q[1]); val pa = atan2(q[2] - s.camH, hypot(q[0], q[1])); j.at(t, q); fy = wrap(atan2(q[0], q[1]) - ya); fp = atan2(q[2] - s.camH, hypot(q[0], q[1])) - pa }
            if (j != null) { j.at(s.ts, q); val y0 = atan2(q[0], q[1]); val p0 = atan2(q[2] - s.camH, hypot(q[0], q[1])); j.at(t, q); ty += wrap(atan2(q[0], q[1]) - y0); tp += atan2(q[2] - s.camH, hypot(q[0], q[1])) - p0 }
            else { ty += b.vy * ahead; tp += b.vp * ahead }
            if (!bOn || !exact && abs(wrap(ty - by)) + abs(tp - bp) > 0.25f) { by = ty; bp = tp; ba = b.ang; btn = 0 }
            else { by = wrap(by + fy); bp += fp }
            val kb = if (exact) 1f else 1 - exp(-dt / 0.04f); by = wrap(by + wrap(ty - by) * kb); bp += (tp - bp) * kb; ba += (b.ang - ba) * slow; bOn = true
            if (btn == 56) { bty.copyInto(bty, 0, 1, 56); btp.copyInto(btp, 0, 1, 56); btz.copyInto(btz, 0, 1, 56); btn-- }
            val sf = simFrame; if (sf != null) { val o = Sim.N * 5; bty[btn] = sf[o]; btp[btn] = sf[o + 1]; btz[btn++] = sf[o + 2] } else { bty[btn] = by; btp[btn++] = bp }
        } else { bOn = false; if (btn > 0) btn-- }
        bAlpha += ((if (b != null) 1f else 0f) - bAlpha) * slow
        val j = s.traj; val t = disp / 1e9
        val air = j != null && j.flight && j.tEnd > t - 0.05 && (exact || landing.ok(j, time))
        smoothPath(j?.takeIf { it.flight == false || air }, t, dt, exact)
        if (air && opt.predict) {
            val left = (j!!.tEnd - t).toFloat()
            // yeni vuruş: eskisi sönmeden başka yere sıçrama, yeni noktada yeniden belir
            if (lA < 0.06f || hypot(j.ex - lx, j.ey - ly) > 9f && !exact) { lx = j.ex; ly = j.ey; ls = j.sigma; lBorn = time; lA = min(lA, 0.05f); lTotal = max(left, 0.3f); lLeft = left }
            // tahmin netleştikçe daha sıkı izle: ilk anda oynayan tahmin ekranda titremesin
            val kl = if (exact) 1 - exp(-dt / 0.08f) else 1 - exp(-dt / (0.1f + 0.05f * j.sigma)); lx += (j.ex - lx) * kl; ly += (j.ey - ly) * kl; ls += (j.sigma - ls) * kl
            lLeft = max(0f, lLeft - dt * (if (exact) opt.speed else 1f)); lLeft += (left - lLeft) * kl
            lA += (1 - lA) * (1 - exp(-dt / 0.1f)); lTotal = max(lTotal, left)
        } else { lA += (0 - lA) * (1 - exp(-dt / 0.18f)); lLeft = max(0f, lLeft - dt) }
        fx.removeAll { time - it.t > 1.3f }
        val far = s.players.maxOfOrNull { it.dist } ?: 30f; range += (clamp(far * 1.08f, 22f, 90f) - range) * (1 - exp(-dt / 0.6f))
        if (opt.locked >= 0 && vis[opt.locked] == null) opt.locked = -1
    }

    private val landing = Landing()

    private fun smoothPath(j: Trajectory?, t: Double, dt: Float, exact: Boolean) {
        if (j == null) { pA += (0 - pA) * (1 - exp(-dt / 0.15f)); pSrc = null; if (pA < 0.03f) pOn = false; return }
        val t0 = max(t, j.t0); val len = max(j.tEnd - t0, 0.02); val fresh = !pOn || pAir != j.flight
        // eski çizginin aynı anlara düşen noktaları: fark, yeni eğri üzerine eklenip söndürülür
        val swap = !exact && !fresh && pSrc !== j
        if (swap) { val old = pq.copyOf(); for (i in 0 until PN) { val ti = t0 + len * i / (PN - 1); val u = clamp(((ti - pT) / pLen).toFloat(), 0f, 1f) * (PN - 1); val a = min(u.toInt(), PN - 2); val f = u - a; j.at(ti, q); for (c in 0..2) pe[i * 3 + c] = clamp(old[a * 3 + c] + (old[a * 3 + 3 + c] - old[a * 3 + c]) * f - q[c], -8f, 8f) } }
        if (fresh || exact) pe.fill(0f)
        val d = exp(-dt / 0.16f)
        for (i in 0 until PN) { j.at(t0 + len * i / (PN - 1), q); for (c in 0..2) { pe[i * 3 + c] *= d; pq[i * 3 + c] = q[c] + pe[i * 3 + c] }; pq[i * 3 + 2] = max(0f, pq[i * 3 + 2]) }
        if (fresh) pA = min(pA, 0.1f)
        pOn = true; pAir = j.flight; pSrc = j; pT = t0; pLen = len; pA += (1 - pA) * (1 - exp(-dt / 0.12f))
    }
    private var pLen = 1.0

    // ---------------------------------------------------------------- çizim
    private fun al(c: Int, a: Float) = c and 0xFFFFFF or ((clamp(a, 0f, 1f) * 255).toInt() shl 24)
    private fun col(s: Scene, t: Int) = if (t in 0..2) s.teamColor[t] else Theme.PAPER
    private fun num(v: Float, n: Int) = L.num(v, n)

    override fun onDraw(c: Canvas) {
        if (!live) return
        if (dueNs != 0L) { tick(dueNs, min(dueDt, 0.1f)); dueNs = 0L; dueDt = 0f }
        if (d.w == 0f) return
        dp = dens * (0.35f + 0.65f * opt.uiPct / 100f)
        val s = cur
        if (opt.replaying) repBmp?.let { b -> src.set(0, 0, b.width, b.height); dst.set(d.w / 2 - d.s / 2, d.h / 2 - d.s / eng.aspect / 2, d.w / 2 + d.s / 2, d.h / 2 + d.s / eng.aspect / 2); c.drawColor(Theme.INK); c.drawBitmap(b, src, dst, bmp) }
        simFrame?.let { Sim.draw(c, d, it) }
        if (shade == null) shade = LinearGradient(0f, 0f, 0f, d.h, intArrayOf(0x990A100D.toInt(), 0, 0, 0x990A100D.toInt()), floatArrayOf(0f, 0.2f, 0.74f, 1f), Shader.TileMode.CLAMP)
        fill.shader = shade; fill.alpha = 255; c.drawRect(0f, 0f, d.w, d.h, fill); fill.shader = null

        val lock = vis[opt.locked]?.takeIf { it.on }
        if (lock != null) spotlight(c, lock)
        offside(c, s)
        if (opt.shape) { shape(c, s, 0); shape(c, s, 1) }
        if (opt.wall) wall(c, s)
        if (opt.trails) trails(c, s)
        if (lA > 0.02f) landingGround(c, s)
        if (opt.rings) for (v in vis.values) if (v.on && v.a > 0.02f) ring(c, s, v)
        if (opt.passes) effects(c, s)
        if (opt.predict) arc(c, s)
        if (lA > 0.02f) pole(c, s)
        if (opt.ball) ball(c, s)
        if (opt.tags && !calm) tags(c, s)
        if (opt.radar && !calm) radar(c, s)
        if (opt.scan && s.players.isEmpty() && s.ball == null && !opt.replaying) scan(c)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { shade = null; val k = resources.displayMetrics.density; if (w > 0 && h > 0) dens = k * uiScale(min(w, h) / k) }

    private fun ring(c: Canvas, s: Scene, v: Vis) {
        val p = v.p ?: return; val age = time - v.born
        val pop = 1 + 0.7f * exp(-age * 7) * cos(age * 13)                       // yaylanarak oturur
        val rx = clamp(v.hp * 0.32f, 7 * dp, 90 * dp) * pop * (1 + 0.25f * v.own); val tilt = clamp(-sin(v.pitch) * 1.15f + 0.12f, 0.2f, 0.92f); val ry = rx * tilt
        val co = if (p.offside) 0xFFFF3B4E.toInt() else col(s, p.team); val st = clamp(v.hp * 0.022f, 1.6f * dp, 4.5f * dp)
        rf.set(v.sx - rx, v.sy - ry, v.sx + rx, v.sy + ry)
        if (opt.marker == 1) { for (k in 0..2) { val z = 1.5f - k * 0.35f; rf.set(v.sx - rx * z, v.sy - ry * z, v.sx + rx * z, v.sy + ry * z); fill.color = al(co, 0.24f * v.a); c.drawOval(rf, fill) } }
        if (opt.marker == 2) corners(c, v, co)
        else if (opt.marker == 3) { if (v.own < 0.3f) { val y = v.sy - v.hp - 10 * dp; val z = clamp(v.hp * 0.09f, 4 * dp, 9 * dp); d.path.rewind(); d.path.moveTo(v.sx - z, y - z); d.path.lineTo(v.sx + z, y - z); d.path.lineTo(v.sx, y + z * 0.6f); d.path.close(); fill.color = al(co, v.a); c.drawPath(d.path, fill) } }
        if (opt.marker == 0) {
        fill.color = al(co, 0.2f * v.a); c.drawOval(rf, fill)
        // arkadaki parça bacakların ardında kalıyormuş gibi açık bırakılır
        line.strokeWidth = st + 2.4f * dp; line.color = al(Theme.INK, 0.35f * v.a); c.drawArc(rf, -40f, 260f, false, line)
        line.strokeWidth = st; line.color = al(co, 0.95f * v.a); c.drawArc(rf, -40f, 260f, false, line)
        if (v.hp > 34 * dp || v.own > 0.1f) {
            val k = 1.3f; rf.set(v.sx - rx * k, v.sy - ry * k, v.sx + rx * k, v.sy + ry * k); val r = (time * 70f + v.id * 47) % 360
            line.strokeWidth = st * 0.55f; line.color = al(co, 0.7f * v.a); c.drawArc(rf, r, 62f, false, line); c.drawArc(rf, r + 180, 62f, false, line)
        }
        }
        if (v.own > 0.05f) {
            val u = (time * 1.1f) % 1f; val k = 1.3f + u * 0.9f; rf.set(v.sx - rx * k, v.sy - ry * k, v.sx + rx * k, v.sy + ry * k)
            line.strokeWidth = st * 0.8f; line.color = al(Theme.LIME, (1 - u) * v.own * v.a); c.drawOval(rf, line)
            val y = v.sy - v.hp - (13 + 3 * sin(time * 5)) * dp; val z = 6 * dp
            d.path.rewind(); d.path.moveTo(v.sx - z, y - z); d.path.lineTo(v.sx + z, y - z); d.path.lineTo(v.sx, y + z * 0.6f); d.path.close(); fill.color = al(Theme.LIME, v.own * v.a); c.drawPath(d.path, fill)
        }
    }

    /** Geçmiş konum: demoda saha noktası (kamera gezer), gerçek görüntüde yön. */
    private fun past(a: Float, b: Float, z: Float) = if (simFrame != null) d.cam.project(a, b, z) else d.cam.projectDir(a, b)

    private fun trails(c: Canvas, s: Scene) {
        for (v in vis.values) {
            val on = max(v.hot, if (v.id == opt.locked) 1f else 0f) * v.a; if (on < 0.05f || v.n < 3) continue
            val co = if (v.hot > 0.4f) Theme.HOT else col(s, v.p?.team ?: -1); var px = 0f; var py = 0f; var ok = false; val m = if (v.id == opt.locked) 40 else 16
            for (i in max(0, v.n - m) until v.n) {
                if (past(v.ty[i], v.tp[i], 0f) && abs(d.cam.u) < 1f) { val x = d.sx(d.cam.u); val y = d.sy(d.cam.v); val f = 1 - (v.n - i) / m.toFloat()
                    if (ok) { line.strokeWidth = (1 + f * 5) * dp * clamp(v.hp / (90 * dp), 0.4f, 1.6f); line.color = al(co, f * 0.75f * on); c.drawLine(px, py, x, y, line) }; px = x; py = y; ok = true } else ok = false
            }
        }
    }

    private var shotA = 0f
    private fun ball(c: Canvas, s: Scene) {
        if (bAlpha < 0.02f || btn == 0) return
        var px = 0f; var py = 0f; var ok = false; val br = max(ba * d.cam.f * d.s / 2, 3 * dp); val r0 = br + 5 * dp; var bx = -9999f; var bw = 0f
        if (d.cam.projectDir(by, bp)) { bx = d.sx(d.cam.u); bw = d.sy(d.cam.v) }
        // kısa, ince tek çizgi; topun üstüne binmez
        val i0 = max(0, btn - 18); if (opt.trails) for (i in i0 until btn) {
            if (past(bty[i], btp[i], btz[i]) && abs(d.cam.u) < 1f) { val x = d.sx(d.cam.u); val y = d.sy(d.cam.v); val f = (i - i0 + 1f) / (btn - i0)
                if (ok && hypot(x - bx, y - bw) > r0) { line.strokeWidth = (0.8f + (1.4f + 1.2f * shotA) * f) * dp; line.color = al(Theme.LIME, f * (0.6f + 0.3f * shotA) * bAlpha); c.drawLine(px, py, x, y, line) }
                px = x; py = y; ok = true } else ok = false
        }
        val seen = s.ball?.seen ?: false
        if (d.cam.projectDir(by, bp) && abs(d.cam.u) < 0.5f && abs(d.sy(d.cam.v) - d.h / 2) < d.h / 2) {
            val x = d.sx(d.cam.u); val y = d.sy(d.cam.v); val v = s.ball?.speedKmh ?: 0f
            // şutta top küçülür ve hızlanır: halka büyür, kalınlaşır; koyu kenar açık gökyüzünde de okutur
            shotA += ((if (seen && v > 28) 1f else 0f) - shotA) * 0.12f; val r = max(br + 5 * dp, 11 * dp) + 5 * dp * shotA; val sw = (2f + 1.6f * shotA) * dp
            rf.set(x - r, y - r, x + r, y + r); val ka = (if (seen) 1f else 0.45f) * bAlpha
            val a = time * 160 % 360; val sweep = 78f + 42f * shotA
            line.strokeWidth = sw + 2.4f * dp; line.color = al(Theme.INK, 0.55f * ka); for (k in 0..2) c.drawArc(rf, a + k * 120, sweep, false, line)
            line.strokeWidth = sw; line.color = al(Theme.LIME, ka); for (k in 0..2) c.drawArc(rf, a + k * 120, sweep, false, line)
            if (v > 15 && opt.tags && !calm && (v > 60 || s.players.none { it.owner })) pill(c, x + r + 8 * dp, y - r - 4 * dp, opt.kmh(v), Theme.LIME, bAlpha, 13f, false)
        } else if (bOn) {
            // top kadraj dışında: kenarda yön oku
            val dy = wrap(by - d.cam.camYaw); val dpv = bp - d.cam.camPitch; val an = atan2(-dpv, dy); val ex = d.w / 2 + cos(an) * (d.w / 2 - 92 * dp); val ey = d.h / 2 + sin(an) * (d.h / 2 - 78 * dp); val z = (13 + 2 * sin(time * 8)) * dp
            c.save(); c.translate(ex, ey); fill.color = al(Theme.INK, 0.7f); c.drawCircle(0f, 0f, 24 * dp, fill); c.rotate(Math.toDegrees(an.toDouble()).toFloat())
            d.path.rewind(); d.path.moveTo(z, 0f); d.path.lineTo(-z * 0.7f, -z * 0.75f); d.path.lineTo(-z * 0.3f, 0f); d.path.lineTo(-z * 0.7f, z * 0.75f); d.path.close(); fill.color = Theme.LIME; c.drawPath(d.path, fill); c.restore()
        }
    }

    /** Topun izleyeceği yol: ince tek çizgi ve yerdeki soluk gölgesi. */
    private fun arc(c: Canvas, s: Scene) {
        if (!pOn || pA < 0.03f || !pAir && (s.ball?.speedKmh ?: 0f) < 9f) return
        val a = pA * if (pAir) 1f else 0.6f; val air = pAir
        if (air) { // yerdeki gölge
            d.path.rewind(); var on = false
            for (i in 0 until PN) if (d.cam.project(pq[i * 3], pq[i * 3 + 1], 0f) && d.cam.z > 0.4f) { val x = d.sx(d.cam.u); val y = d.sy(d.cam.v); if (on) d.path.lineTo(x, y) else d.path.moveTo(x, y); on = true } else on = false
            line.strokeWidth = 1.5f * dp; line.color = al(Theme.INK, 0.3f * a); c.drawPath(d.path, line)
            // topun tam altı: ne kadar yüksekte olduğu buradan okunur
            if (pq[2] > 0.6f && d.cam.project(pq[0], pq[1], 0f) && d.cam.z > 0.6f) { val gx = d.sx(d.cam.u); val gy = d.sy(d.cam.v); if (d.cam.project(pq[0], pq[1], pq[2])) { line.strokeWidth = 1.2f * dp; line.color = al(Theme.LIME, 0.4f * a); c.drawLine(gx, gy, d.sx(d.cam.u), d.sy(d.cam.v), line); fill.color = al(Theme.LIME, 0.5f * a); c.drawCircle(gx, gy, 2.5f * dp, fill) } }
        }
        // yerden giden topun varacağı yer
        if (!air && d.disc(pq[PN * 3 - 3], pq[PN * 3 - 2], 0.45f)) { line.strokeWidth = 2 * dp; line.color = al(Theme.LIME, 0.8f * a); c.drawPath(d.path, line); fill.color = al(Theme.LIME, 0.18f * a); c.drawPath(d.path, fill) }
        var px = 0f; var py = 0f; var ok = false
        // hat topun halkasının kıyısından başlar: topu örtmez
        val clear = max(ba * d.cam.f * d.s / 2, 3 * dp) + 6 * dp; var ox = -9999f; var oy = 0f
        if (bOn && d.cam.projectDir(by, bp)) { px = d.sx(d.cam.u); py = d.sy(d.cam.v); ox = px; oy = py; ok = true }
        for (i in 1 until PN) {
            if (d.cam.project(pq[i * 3], pq[i * 3 + 1], pq[i * 3 + 2]) && d.cam.z > 0.4f) {
                val x = d.sx(d.cam.u); val y = d.sy(d.cam.v); val f = i / (PN - 1f)
                if (ok) { val dist = hypot(x - ox, y - oy); if (dist > clear) {
                    // topun içinde kalan ilk parça kısaltılır
                    val near = hypot(px - ox, py - oy); val k = if (near < clear) (clear - near) / max(dist - near, 0.01f) else 0f
                    line.strokeWidth = 2 * dp; line.color = al(Theme.LIME, (0.9f - 0.45f * f) * a); c.drawLine(px + (x - px) * k, py + (y - py) * k, x, y, line) } }
                px = x; py = y; ok = true
            } else ok = false
        }
    }

    private fun landingGround(c: Canvas, s: Scene) {
        if (d.disc(lx, ly, ls)) { fill.color = al(Theme.LIME, 0.12f * lA); c.drawPath(d.path, fill); line.strokeWidth = 1.2f * dp; line.color = al(Theme.LIME, 0.5f * lA); c.drawPath(d.path, line) }
        run { val u = (time * 0.8f) % 1f; if (d.disc(lx, ly, 0.3f + u * 1.5f)) { line.strokeWidth = 1.8f * dp; line.color = al(Theme.LIME, (1 - u) * lA); c.drawPath(d.path, line) } }
        if (d.disc(lx, ly, 0.28f)) { fill.color = al(Theme.LIME, lA); c.drawPath(d.path, fill) }
        // topa koşanlar
        var firstX = -9999f; var firstY = 0f
        for ((i, h) in s.chase.withIndex()) {
            val v = vis[h.id] ?: continue; if (!v.on || !d.cam.project(lx, ly, 0f)) continue
            val x = d.sx(d.cam.u); val y = d.sy(d.cam.v); val co = col(s, v.p?.team ?: -1); val w = (1.5f + 4 * h.share) * dp
            line.strokeWidth = w; line.color = al(co, (0.18f + 0.25f * h.share) * lA); c.drawLine(v.sx, v.sy, x, y, line)
            for (k in 0..3) { val f = (time * 1.2f + k / 4f) % 1f; fill.color = al(co, sin(f * 3.14f) * lA); c.drawCircle(v.sx + (x - v.sx) * f, v.sy + (y - v.sy) * f, w * 0.75f + dp, fill) }
            val py = v.sy + 12 * dp + if (i == 1 && abs(v.sx - firstX) < 58 * dp && abs(v.sy - firstY) < 24 * dp) 25 * dp else 0f
            if (i == 0) { firstX = v.sx; firstY = v.sy }
            if (i < 2 && !calm) pill(c, v.sx, py, L.pct(num(h.share * 100, 0)), co, lA, if (i == 0) 15f else 12f, true)
        }
    }

    /** İniş direği: kalan süre bittikçe boşalan çubuk + süre ve uzaklık. */
    private fun pole(c: Canvas, s: Scene) {
        // kameranın yanına ya da arkasına düşecek top: işaret ekranın alt kenarında, düşeceği tarafta durur
        val front = d.cam.project(lx, ly, 0f) && d.cam.z > 0.5f; val side = sin(wrap(atan2(lx - d.cam.cx, ly - d.cam.cy) - d.cam.camYaw))
        val x = if (front) d.sx(d.cam.u) else d.w / 2 + d.w * 0.4f * side; val y = if (front) d.sy(d.cam.v) else d.h; val age = time - lBorn; val grow = 1 - exp(-age * 6) * cos(age * 11)
        val h = clamp(2.7f * d.cam.f * d.s / d.cam.z, 70 * dp, d.h * 0.5f) * grow; val w = clamp(h * 0.05f, 4 * dp, 11 * dp)
        val left = lLeft; val f = clamp(left / lTotal, 0f, 1f)
        if (front) { rf.set(x - w / 2, y - h, x + w / 2, y); fill.color = al(Theme.INK, 0.55f * lA); c.drawRoundRect(rf, w / 2, w / 2, fill)
        for (k in 0 until 10) { val a0 = k / 10f; if (a0 > f) break; val t = min(f, a0 + 0.088f); rf.set(x - w / 2 + dp, y - h * t, x + w / 2 - dp, y - h * a0); fill.color = al(if (f < 0.25f) Theme.HOT else Theme.LIME, lA * (0.55f + 0.45f * a0)); c.drawRoundRect(rf, w / 4, w / 4, fill) }
        fill.color = al(Theme.LIME, 0.1f * lA); c.drawRect(x - w * 1.6f, y - h, x + w * 1.6f, y, fill) }
        val dist = hypot(lx - d.cam.cx, ly - d.cam.cy); text.typeface = bold; text.textSize = 26 * dp; val a = num(left, 1); val wa = text.measureText(a); text.textSize = 13 * dp; text.typeface = semi
        val b = L.s(R.string.u_s); val e = num(dist, 0) + " m"; val wb = text.measureText(b); val we = text.measureText(e); val tw = wa + wb + we + 34 * dp; val th = 34 * dp
        val bx = clamp(x - tw / 2, 8 * dp, d.w - tw - 8 * dp); val byy = clamp(y - h - th - 6 * dp, 62 * dp, d.h - 90 * dp)
        if (!front || y > d.h) { val m = clamp(x, bx + 14 * dp, bx + tw - 14 * dp); d.path.rewind(); d.path.moveTo(m - 9 * dp, byy + th - 1); d.path.lineTo(m + 9 * dp, byy + th - 1); d.path.lineTo(m, byy + th + 11 * dp); d.path.close(); fill.color = al(Theme.LIME, lA); c.drawPath(d.path, fill) }
        rf.set(bx, byy, bx + tw, byy + th); fill.color = al(Theme.LIME, lA); c.drawRoundRect(rf, 8 * dp, 8 * dp, fill)
        text.color = al(Theme.INK, lA); text.typeface = bold; text.textSize = 26 * dp; c.drawText(a, bx + 10 * dp, byy + 26 * dp, text); text.typeface = semi; text.textSize = 13 * dp
        c.drawText(b, bx + 13 * dp + wa, byy + 26 * dp, text); c.drawText(e, bx + tw - we - 10 * dp, byy + 26 * dp, text); fill.color = al(Theme.INK, 0.25f * lA); c.drawRect(bx + 18 * dp + wa + wb, byy + 9 * dp, bx + 19 * dp + wa + wb, byy + th - 9 * dp, fill)
    }

    private fun effects(c: Canvas, s: Scene) {
        for (f in fx) {
            val u = (time - f.t) / 1.3f
            if (f.kind == 0) {
                val a = vis[f.from] ?: continue; val b = vis[f.to] ?: continue; if (!a.on || !b.on) continue
                val g = 1 - (1 - min(1f, u * 2.4f)).let { it * it * it }; val co = col(s, f.team); val fade = 1 - max(0f, u * 2 - 1); val h = abs(b.sx - a.sx) * 0.08f; var px = a.sx; var py = a.sy
                for (k in 1..16) { val t = g * k / 16; val x = a.sx + (b.sx - a.sx) * t; val y = a.sy + (b.sy - a.sy) * t - h * 4 * t * (1 - t); line.strokeWidth = (1.5f + 3 * t) * dp; line.color = al(co, fade * (0.3f + 0.7f * t)); c.drawLine(px, py, x, y, line); px = x; py = y }
                fill.color = al(Theme.PAPER, fade); c.drawCircle(px, py, 4 * dp, fill)
            } else if (f.kind == 1) {
                val v = vis[f.from] ?: continue; if (!v.on) continue
                for (k in 0..2) { val t = u * 1.5f - k * 0.13f; if (t !in 0f..1f) continue; val r = v.hp * (0.3f + 1.5f * t); rf.set(v.sx - r, v.sy - r * 0.35f, v.sx + r, v.sy + r * 0.35f); line.strokeWidth = (6 * (1 - t) + 1) * dp; line.color = al(Theme.HOT, 1 - t); c.drawOval(rf, line) }
            } else for (k in 0..1) { val t = u * 1.3f - k * 0.15f; if (t in 0f..1f && d.disc(f.x, f.y, 0.3f + 3.4f * t)) { line.strokeWidth = 5 * (1 - t) * dp + dp; line.color = al(Theme.PAPER, 1 - t); c.drawPath(d.path, line) } }
        }
    }

    private fun tags(c: Canvas, s: Scene) {
        var n = 0
        for (p in s.players.sortedBy { it.dist }) {
            val v = vis[p.id] ?: continue; if (!v.on || v.a < 0.2f) continue
            val must = p.id == opt.locked || p.owner || p.offside || p.speed > SPRINT
            if (!must && (v.hp < 62 * dp || n >= 5) || n > 9) continue
            if (!must && p.speed < 1.1f) continue        // duran oyuncuya "0 km/sa" yazma
            n++; val y = v.sy - v.hp - (if (p.owner) 30 else 12) * dp; val km = opt.kmh(p.speed * 3.6f)
            when {
                p.id == opt.locked -> {
                    corners(c, v, col(s, p.team)); pill(c, v.sx, y - 16 * dp, "No ${p.id}  $km", col(s, p.team), v.a, 16f, true)
                    pill(c, v.sx, v.sy + 14 * dp, L.f(R.string.t_info, opt.kmh(p.top * 3.6f), num(p.run, 0), num(p.dist, 0)), Theme.PAPER, v.a, 12f, true)
                }
                p.offside -> pill(c, v.sx, y, L.s(R.string.t_offside), 0xFFFF3B4E.toInt(), v.a, 14f, true)
                p.speed > SPRINT -> pill(c, v.sx, y, L.s(R.string.t_sprint) + "  $km", Theme.HOT, v.a, 13f, true)
                p.owner -> pill(c, v.sx, y, L.s(R.string.t_owner) + if (p.speed < 1.1f) "" else "  $km", Theme.LIME, v.a, 13f, true)
                else -> pill(c, v.sx, y, km, col(s, p.team), v.a * 0.92f, 12f, true)
            }
        }
    }

    private fun pill(c: Canvas, x: Float, y: Float, t: String, co: Int, a: Float, sp0: Float, center: Boolean) {
        val sp = sp0 * opt.textPct / 100f
        text.typeface = semi; text.textSize = sp * dp; val w = text.measureText(t) + 17 * dp; val h = (sp + 8) * dp
        val l = clamp(if (center) x - w / 2 else x, 4 * dp, max(4 * dp, d.w - w - 4 * dp)); val top = clamp(y - h / 2, 4 * dp, d.h - h - 4 * dp)
        rf.set(l, top, l + w, top + h); fill.color = al(Theme.INK, 0.78f * a); c.drawRoundRect(rf, 6 * dp, 6 * dp, fill)
        rf.set(l + 4 * dp, top + 4 * dp, l + 7 * dp, top + h - 4 * dp); fill.color = al(co, a); c.drawRoundRect(rf, 1.5f * dp, 1.5f * dp, fill)
        text.color = al(Theme.PAPER, a); c.drawText(t, l + 11 * dp, top + h / 2 + sp * dp * 0.35f, text)
    }

    private fun corners(c: Canvas, v: Vis, co: Int) {
        val w = v.hp * 0.34f + 4 * dp * sin(time * 4); val t = v.sy - v.hp * 1.06f; val b = v.sy + v.hp * 0.08f; val k = v.hp * 0.16f; line.strokeWidth = 2.6f * dp; line.color = al(co, v.a)
        for (sx in intArrayOf(-1, 1)) { val x = v.sx + sx * w; c.drawLine(x, t, x - sx * k, t, line); c.drawLine(x, t, x, t + k, line); c.drawLine(x, b, x - sx * k, b, line); c.drawLine(x, b, x, b - k, line) }
    }

    private fun spotlight(c: Canvas, v: Vis) {
        hole.rewind(); hole.fillType = Path.FillType.EVEN_ODD; hole.addRect(0f, 0f, d.w, d.h, Path.Direction.CW); rf.set(v.sx - v.hp * 0.62f, v.sy - v.hp * 1.25f, v.sx + v.hp * 0.62f, v.sy + v.hp * 0.25f); hole.addOval(rf, Path.Direction.CW)
        fill.color = al(Theme.INK, 0.5f * v.a); c.drawPath(hole, fill)
        d.path.rewind(); d.path.moveTo(v.sx - v.hp * 0.12f, 0f); d.path.lineTo(v.sx + v.hp * 0.12f, 0f); d.path.lineTo(v.sx + v.hp * 0.55f, v.sy); d.path.lineTo(v.sx - v.hp * 0.55f, v.sy); d.path.close(); fill.color = al(Theme.PAPER, 0.07f * v.a); c.drawPath(d.path, fill)
    }

    private fun offside(c: Canvas, s: Scene) {
        val x = s.offsideX ?: return; val cs = cos(s.offsideYaw); val sn = sin(s.offsideYaw)
        fun set(i: Int, y: Float, z: Float) { poly[i * 3] = x * cs + y * sn; poly[i * 3 + 1] = -x * sn + y * cs; poly[i * 3 + 2] = z }
        set(0, 0.5f, 0f); set(1, 75f, 0f); set(2, 75f, 1.9f); set(3, 0.5f, 1.9f); if (d.poly(poly, 4)) { fill.color = al(Theme.REF, 0.13f); c.drawPath(d.path, fill) }
        line.color = Theme.REF; d.line(c, x * cs + 0.5f * sn, -x * sn + 0.5f * cs, 0f, x * cs + 75 * sn, -x * sn + 75 * cs, 0f, 0.14f, line)
        for (k in 0..5) { val y = 4f + ((time * 5 + k * 8) % 48f); line.color = al(Theme.PAPER, 0.8f); d.dot(c, x * cs + y * sn, -x * sn + y * cs, 0f, 0.3f, line) }
    }

    /** 9,15 m baraj halkası. */
    private fun wall(c: Canvas, s: Scene) {
        val b = s.ball ?: return; val gx = d.cam.cx + sin(by) * b.dist; val gy = d.cam.cy + cos(by) * b.dist; val gap = s.players.filter { hypot(it.x + d.cam.cx - gx, it.y + d.cam.cy - gy) in 1.2f..9.0f }
        val co = if (gap.isEmpty()) Theme.PAPER else Theme.REF; line.color = al(co, 0.9f); val o = time * 0.15f
        for (i in 0 until 48 step 2) { val a = i / 48f * 6.2832f + o; val e = (i + 1.2f) / 48f * 6.2832f + o; d.line(c, gx + 9.15f * cos(a), gy + 9.15f * sin(a), 0f, gx + 9.15f * cos(e), gy + 9.15f * sin(e), 0f, 0.13f, line) }
        if (d.cam.project(gx, gy + 9.15f, 0f)) pill(c, d.sx(d.cam.u), d.sy(d.cam.v), if (gap.isEmpty()) "9,15 m" else L.f(R.string.t_wall, gap.size), co, 1f, 13f, true)
    }

    /** Takımın kapladığı alan (dışbükey zarf). */
    private fun shape(c: Canvas, s: Scene, team: Int) {
        val v = vis.values.filter { it.on && it.live && it.p?.team == team }.sortedWith(compareBy({ it.sx }, { it.sy })); if (v.size < 3) return
        val h = ArrayList<Vis>()
        for (pass in 0..1) { val st = h.size; for (p in if (pass == 0) v else v.asReversed()) { while (h.size >= st + 2 && (h[h.size - 1].sx - h[h.size - 2].sx) * (p.sy - h[h.size - 2].sy) - (h[h.size - 1].sy - h[h.size - 2].sy) * (p.sx - h[h.size - 2].sx) <= 0) h.removeAt(h.size - 1); h.add(p) }; h.removeAt(h.size - 1) }
        if (h.size < 3) return
        hull.rewind(); for ((i, p) in h.withIndex()) if (i == 0) hull.moveTo(p.sx, p.sy) else hull.lineTo(p.sx, p.sy); hull.close(); val co = col(s, team)
        fill.color = al(co, 0.1f); c.drawPath(hull, fill); line.strokeWidth = 1.6f * dp; line.color = al(co, 0.6f); c.drawPath(hull, line)
    }

    /** Hakem radarı: kamera altta, yukarısı baktığın yön. */
    private fun radar(c: Canvas, s: Scene) {
        if (simFrame != null) { pitchMap(c, s); return }
        val port = d.h > d.w
        val u = dens * opt.uiPct / 100f; val r = min(104 * u, min(d.h, d.w) * 0.31f); val cx = r + 20 * dp + insetL; val cy = d.h - insetB - (if (port) 170 * u else 20 * dp); val yaw = d.cam.camYaw; val k = r / range
        rf.set(cx - r, cy - r, cx + r, cy + r); fill.color = al(Theme.INK, 0.72f); c.drawArc(rf, 180f, 180f, true, fill)
        val fov = Math.toDegrees(kotlin.math.atan(0.5 / d.cam.f)).toFloat(); fill.color = al(Theme.PAPER, 0.09f); c.drawArc(rf, -90 - fov, fov * 2, true, fill)
        val sw = (time * 0.35f) % 1f; line.strokeWidth = 1.4f * dp; line.color = al(Theme.LIME, 0.5f * (1 - sw)); rf.set(cx - r * sw, cy - r * sw, cx + r * sw, cy + r * sw); c.drawArc(rf, 180f, 180f, false, line)
        text.textSize = 10 * dp; text.typeface = semi; val step = if (range > 55) 20 else 10; var m = step
        while (m < range) { val q = m * k; rf.set(cx - q, cy - q, cx + q, cy + q); line.strokeWidth = dp; line.color = al(Theme.PAPER, 0.16f); c.drawArc(rf, 180f, 180f, false, line); text.color = al(Theme.PAPER, 0.6f); c.drawText("$m", cx + 2 * dp, cy - q - 2 * dp, text); m += step }
        c.save(); rf.set(cx - r, cy - r, cx + r, cy); c.clipRect(rf)
        for (v in vis.values) { val p = v.p ?: continue; val a = wrap(v.yaw - yaw); val q = p.dist * k; if (q > r * 1.02f || abs(a) > 1.6f) continue; val x = cx + sin(a) * q; val y = cy - cos(a) * q
            if (p.owner) { line.strokeWidth = 1.5f * dp; line.color = al(Theme.LIME, v.a); c.drawCircle(x, y, 7 * dp, line) }; fill.color = al(if (p.offside) 0xFFFF3B4E.toInt() else col(s, p.team), v.a); c.drawCircle(x, y, (if (v.id == opt.locked) 5.4f else 3.8f) * dp, fill) }
        if (lA > 0.05f) { val a = wrap(atan2(lx, ly) - yaw); val q = hypot(lx, ly) * k; if (q < r) { val x = cx + sin(a) * q; val y = cy - cos(a) * q; line.strokeWidth = 2 * dp; line.color = al(Theme.LIME, lA); val z = 4 * dp; c.drawLine(x - z, y - z, x + z, y + z, line); c.drawLine(x - z, y + z, x + z, y - z, line) } }
        s.ball?.let { b -> val a = wrap(by - yaw); val q = min(b.dist * k, r); fill.color = al(Theme.LIME, 0.25f); val x = cx + sin(a) * q; val y = cy - cos(a) * q; c.drawCircle(x, y, (6 + 2 * sin(time * 6)) * dp, fill); fill.color = Theme.LIME; c.drawCircle(x, y, 3 * dp, fill) }
        c.restore(); fill.color = Theme.PAPER; c.drawCircle(cx, cy - 2 * dp, 3.4f * dp, fill)
    }

    /** Demoda kuşbakışı mini saha. */
    private fun pitchMap(c: Canvas, s: Scene) {
        val q = simFrame ?: return; val u = dens * opt.uiPct / 100f; val w = min(156 * u, d.w * 0.4f); val h = w * 0.65f; val x0 = d.w / 2 - w / 2; val y0 = -insetB + if (d.h > d.w) d.h - h - 122 * u else d.h - h - 12 * u; val k = w / 107f
        fun px(x: Float) = x0 + w / 2 + x * k
        fun py(y: Float) = y0 + h / 2 - (y - Sim.OY) * k
        rf.set(x0, y0, x0 + w, y0 + h); fill.color = al(Theme.INK, 0.66f); c.drawRoundRect(rf, 8 * dp, 8 * dp, fill)
        line.strokeWidth = dp; line.color = al(Theme.PAPER, 0.35f); c.drawRect(px(-52.5f), py(Sim.OY + 34), px(52.5f), py(Sim.OY - 34), line); c.drawLine(px(0f), py(Sim.OY + 34), px(0f), py(Sim.OY - 34), line); c.drawCircle(px(0f), py(Sim.OY), 9.15f * k, line)
        for (g in intArrayOf(-1, 1)) c.drawRect(min(px(36f * g), px(52.5f * g)), py(Sim.OY + 20), max(px(36f * g), px(52.5f * g)), py(Sim.OY - 20), line)
        for (i in 0 until Sim.N) { fill.color = col(s, if (i < 11) 0 else if (i < 22) 1 else 2); c.drawCircle(px(q[i * 5]), py(q[i * 5 + 1]), 2.8f * dp, fill); }
        if (lA > 0.1f) { line.strokeWidth = 1.5f * dp; line.color = al(Theme.LIME, lA); c.drawCircle(px(lx), py(ly), 4 * dp, line) }
        fill.color = Theme.LIME; c.drawCircle(px(q[Sim.N * 5]), py(q[Sim.N * 5 + 1]), 3 * dp, fill)
    }

    private fun scan(c: Canvas) {
        val u = (time * 0.45f) % 1f; val x = u * (d.w * 1.2f) - d.w * 0.1f
        for (k in 0..11) { fill.color = al(Theme.LIME, 0.1f * (1 - k / 12f)); c.drawRect(x - (k + 1) * 9 * dp, 0f, x - k * 9 * dp, d.h, fill) }
        line.strokeWidth = 2 * dp; line.color = al(Theme.LIME, 0.9f); c.drawLine(x, 0f, x, d.h, line)
    }
    private companion object { const val SPRINT = 6.4f; const val PN = 41 }
}

/** Görüntünün ekranda kapladığı genişlik: ekranı doldurur; biçimler çok ayrıksa (dik ekranda yatay video) sığdırır. */
fun coverWidth(w: Float, h: Float, aspect: Float): Float { val r = aspect * h / w; return if (r in 0.7f..1.45f) max(w, h * aspect) else min(w, h * aspect) }

/** Arayüz çarpanı: 384 dp genişliğindeki telefona göre ayarlı ölçüleri başka ekranlara oranlar. */
fun uiScale(minDp: Float) = clamp(minDp / 384f, 0.75f, 1.4f)
