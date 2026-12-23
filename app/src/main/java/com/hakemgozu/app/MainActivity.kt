package com.hakemgozu.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.display.DisplayManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.MediaStore
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class MainActivity : ComponentActivity() {
    lateinit var eng: Engine; lateinit var ar: ArView; val opt by lazy { Opts(getSharedPreferences("katman", MODE_PRIVATE)) }; lateinit var match: Match
    private lateinit var root: FrameLayout; private lateinit var preview: PreviewView; private lateinit var texture: TextureView
    private var provider: ProcessCameraProvider? = null; private var camera: Camera? = null; private var analysis: ImageAnalysis? = null;
    private var player: MediaPlayer? = null; private var videoUri: Uri? = null; private var grab: Bitmap? = null; private var surface: Surface? = null; private var prepared = false
    private var tts: TextToSpeech? = null; private var ttsReady = false; private var wanted = Mode.CAMERA
    private var tsOffset = 0L
    private val main = Handler(Looper.getMainLooper())

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startCamera(wanted) else { match.askPerm = true; match.dialog = L.s(R.string.need_cam) }
    }
    // ---- maç merkezi, açılış, izinler ----
    var footOpen by mutableStateOf(false); private set
    var footMatch by mutableStateOf<Fx?>(null); private set
    var splash by mutableStateOf(true); var permTick by mutableIntStateOf(0); private set
    var permitsDone by mutableStateOf(true); private set
    private val intro by lazy { getSharedPreferences("giris", MODE_PRIVATE) }
    private val askMany = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permTick++; Alerts.plan(this) }
    fun hasCam() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    fun askAll() = askMany.launch(listOfNotNull(Manifest.permission.CAMERA, if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null).toTypedArray())
    /** Daha önce kesin reddedildiyse Android pencere açmaz: ayarlara götür. */
    fun askNotify() { if (Build.VERSION.SDK_INT < 33) return; if (intro.getBoolean("bildirim", false) && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) openSettings() else { intro.edit().putBoolean("bildirim", true).apply(); askMany.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) } }
    fun finishPermits() { permitsDone = true; intro.edit().putBoolean("tamam", true).apply() }
    /** Açıkken arkadaki tanıtım maçı durur ve kamera belleği boşaltılır. */
    fun foot(on: Boolean) { if (on == footOpen) return; footOpen = on; if (!on) footMatch = null; if (on) { ar.halt(); ar.visibility = View.INVISIBLE; eng.trim() } else { Foot.trim(); ar.visibility = View.VISIBLE; ar.begin() } }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); openMatch(i) }
    private fun openMatch(i: Intent?) {
        val id = i?.getStringExtra("mac") ?: return; i.removeExtra("mac"); splash = false; if (!match.home) home(); opt.settings = false
        // dışarıdan gelen değer: yalnız bilinen biçimde ya da favorilerde olan maç açılır
        footMatch = Alerts.list(this).firstOrNull { it.id == id } ?: Fav.matches[id]; foot(true)
    }
    override fun onTrimMemory(level: Int) { super.onTrimMemory(level); if (level >= TRIM_MEMORY_UI_HIDDEN && ::eng.isInitialized) { eng.trim(); Foot.trim() } }

    private val pickVideo = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> if (u != null) startVideo(u) }

    private val askRec = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val d = r.data; if (r.resultCode != RESULT_OK || d == null) return@registerForActivityResult
        // kayıt boyutu sabittir: bitene kadar ekran dönmesin
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED; RecService.start(this, d, root.width, root.height)
    }
    fun record() {
        if (opt.recAt != 0L) { RecService.stop(); return }
        val pm = getSystemService(MediaProjectionManager::class.java)
        askRec.launch(if (Build.VERSION.SDK_INT >= 34) pm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()) else pm.createScreenCaptureIntent())
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge(); window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); immersive()
        @Suppress("DEPRECATION") val disp = windowManager.defaultDisplay
        // ekranın desteklediği en yüksek yenileme hızı (90/120 Hz) istenir
        disp.supportedModes.filter { it.physicalWidth == disp.mode.physicalWidth }.maxByOrNull { it.refreshRate }?.let { m -> window.attributes = window.attributes.apply { preferredDisplayModeId = m.modeId } }
        L.apply(this, L.TAGS[opt.lang]); Theme.LIME = Theme.ACCENTS[opt.accent]; orient()
        Foot.init(applicationContext); permitsDone = intro.getBoolean("tamam", false) || hasCam() && Alerts.can(this); splash = b == null && Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        eng = Engine(applicationContext); tune(); match = Match(getSharedPreferences("mac", MODE_PRIVATE)); match.opt = opt
        ar = ArView(this, eng, opt)
        preview = PreviewView(this).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE; scaleType = PreviewView.ScaleType.FILL_CENTER; visibility = View.GONE }
        // ekrana basılan karenin zaman damgası: katman tam o karenin pozuyla çizilir (saat tabanı cihaza göre değişebilir)
        preview.setFrameUpdateListener({ it.run() }) { ts ->
            val now = SystemClock.elapsedRealtimeNanos(); val t = longArrayOf(ts + tsOffset, ts, ts + now - System.nanoTime()).firstOrNull { now - it in 0..300_000_000L }
            if (t != null) eng.onShown(t + 6_000_000L)
        }
        texture = TextureView(this).apply { visibility = View.GONE; surfaceTextureListener = videoListener }
        root = FrameLayout(this).apply {
            addView(preview, -1, -1); addView(texture, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER)); addView(ar, -1, -1)
            addView(ComposeView(context).apply { setContent { App(this@MainActivity) } }, -1, -1)
        }
        setContentView(root)
        RecService.onState = { on, ok ->
            if (on) { opt.recAt = SystemClock.elapsedRealtime(); match.panel = 0; opt.clean = true }
            else { opt.recAt = 0L; opt.clean = false; orient(); match.show(L.s(if (ok == true) R.string.rec_ok else R.string.rec_fail), Theme.PAPER) }
        }
        root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if ((r - l != or - ol || b - t != ob - ot) && eng.mode == Mode.VIDEO && vw > 0) root.post { if (vw > 0) fitVideo(vw, vh) } }
        ViewCompat.setOnApplyWindowInsetsListener(ar) { _, i -> ar.insetL = i.getInsets(WindowInsetsCompat.Type.displayCutout()).left.toFloat(); ar.insetB = i.getInsets(WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.mandatorySystemGestures()).bottom.toFloat(); i }
        eng.onEvent = { e -> ar.event(e); if (eng.mode != null && !match.home) match.event(e, ::say, ::whistle, null) }
        (getSystemService(DISPLAY_SERVICE) as DisplayManager).registerDisplayListener(rotListener, main); applyRotation()
        home(); openMatch(intent); Alerts.channels(this); Alerts.plan(this)
    }

    private val rotListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) = applyRotation()
    }
    /** Dik/yatay geçişte görüntü oranı ve odak değişir: kamera yeni yönle yeniden bağlanır, eski pozlar geçersizdir. */
    @Suppress("DEPRECATION") private fun applyRotation() {
        val r = windowManager.defaultDisplay.rotation; if (r == eng.rotation) return
        eng.rotation = r; eng.poses.clear()
        if (camera != null) runCatching { bind(true) }.onFailure { Log.w("HakemGozu", "yon degisimi", it); runCatching { bind(false) } }
    }
    fun orient() { requestedOrientation = when (opt.orient) { 1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE; 2 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT; else -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER } }
    fun tune() { eng.sense = opt.sense / 100f; eng.ballSense = opt.ballSense / 100f; eng.quality = opt.quality }
    fun language(i: Int) { opt.lang = i; L.apply(this, L.TAGS[i]); tts?.language = L.loc }
    fun accent(i: Int) { opt.accent = i; Theme.LIME = Theme.ACCENTS[i] }

    private fun immersive() { WindowCompat.getInsetsController(window, window.decorView).apply { systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; hide(WindowInsetsCompat.Type.systemBars()) } }
    override fun onWindowFocusChanged(f: Boolean) { super.onWindowFocusChanged(f); if (f) immersive() }
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); applyRotation() }
    override fun onResume() { super.onResume(); eng.resume(); permTick++; if (!footOpen) ar.begin(); if (!eng.paused && prepared) runCatching { player?.start() } }
    override fun onPause() { if (prepared) runCatching { player?.pause() }; ar.halt(); eng.pause(); if (match.demo && match.playing && !match.home) pauseDemo(); match.save(); super.onPause() }
    // uygulamadan çıkınca telefonun geri kalanı kayda girmesin
    override fun onStop() { RecService.stop(); super.onStop() }
    override fun onDestroy() { RecService.onState = null; (getSystemService(DISPLAY_SERVICE) as DisplayManager).unregisterDisplayListener(rotListener); releaseVideo(); analysis?.clearAnalyzer(); provider?.unbindAll(); eng.close(); tts?.shutdown(); super.onDestroy() }

    // ---- modlar ----
    private fun enter(m: Mode, isHome: Boolean) {
        if (isHome) RecService.stop(); eng.stop(); if (m != Mode.VIDEO) releaseVideo(); if (m != Mode.CAMERA && m != Mode.TV) { provider?.unbindAll(); camera = null }
        ar.sim = if (m == Mode.DEMO) Sim().also { q -> q.onEvent = { e -> ar.event(e); if (!isHome && ar.sim === q) match.event(e, ::say, ::whistle, q) } } else null; opt.speed = 1f; ar.clear(); ar.calm = isHome; match.enter(isHome); opt.offside = 0; eng.tracker.offsideDir = 0; opt.wall = false; opt.clean = false
        preview.visibility = if (m == Mode.CAMERA || m == Mode.TV) View.VISIBLE else View.GONE; texture.visibility = if (m == Mode.VIDEO) View.VISIBLE else View.GONE
        eng.start(m)
    }
    fun home() = enter(Mode.DEMO, true)
    fun demo() { enter(Mode.DEMO, false); match.demo = true; match.playing = true }
    fun pauseDemo() { eng.paused = !eng.paused; match.playing = !eng.paused }
    fun pick() = pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
    fun openSettings() = startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    fun live(m: Mode) {
        wanted = m
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) { match.dialog = L.s(R.string.no_cam); return }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera(m) else askCamera.launch(Manifest.permission.CAMERA)
    }

    private fun startCamera(m: Mode) {
        enter(m, false)
        val fut = ProcessCameraProvider.getInstance(this)
        fut.addListener({
            if (eng.mode != m || isDestroyed) return@addListener
            try { provider = fut.get(); try { bind(true) } catch (e: Exception) { Log.w("HakemGozu", "60 fps baglanamadi", e); bind(false) } }
            catch (e: Exception) { Log.e("HakemGozu", "kamera acilamadi", e); home(); match.dialog = L.s(R.string.cam_fail) }
        }, ContextCompat.getMainExecutor(this))
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun bind(fast: Boolean) {
        val p = provider ?: return; p.unbindAll()
        val sel = if (p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
        val info = p.getCameraInfo(sel); val c2 = Camera2CameraInfo.from(info)
        val fps60 = fast && info.supportedFrameRateRanges.any { it.lower == 60 && it.upper == 60 }
        @Suppress("DEPRECATION") val rot = windowManager.defaultDisplay.rotation
        val wide = AspectRatioStrategy(AspectRatio.RATIO_16_9, AspectRatioStrategy.FALLBACK_RULE_AUTO)
        val pv = Preview.Builder().setTargetRotation(rot).setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(wide).setResolutionStrategy(ResolutionStrategy(Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build())
            .apply {
                // loş ortamda otomatik pozlama kare hızını düşürür; sabit hız akıcılığı korur
                (if (fps60) Range(60, 60) else info.supportedFrameRateRanges.filter { it.upper == 30 }.maxByOrNull { it.lower })?.let { setTargetFrameRate(it) }
                // sabitleme görüntüyü jiroskoptan ayrı kaydırır, halkalar kayar
                val x = Camera2Interop.Extender(this)
                x.setCaptureRequestOption(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
                if (c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF) == true) x.setCaptureRequestOption(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF)
            }.build()
        val an = ImageAnalysis.Builder().setTargetRotation(rot).setOutputImageRotationEnabled(true).setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888).setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(wide).setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()).build()
        // sensör ve kamera saatleri farklı tabanda olabilir
        val real = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) == CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
        tsOffset = if (real) 0 else SystemClock.elapsedRealtimeNanos() - System.nanoTime()
        an.setAnalyzer(eng.analyzerExecutor()) { img -> val now = SystemClock.elapsedRealtimeNanos(); val t = img.imageInfo.timestamp + tsOffset + 6_000_000L; eng.onImage(img, if (now - t in 0..900_000_000L) t else now - 45_000_000L) }
        camera = p.bindToLifecycle(this, sel, pv, an); pv.surfaceProvider = preview.surfaceProvider; analysis = an
        if (eng.mode == Mode.CAMERA) {
            val fl = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull(); val sw = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width
            // odak, görüntü genişliği cinsinden; dik tutuşta görüntü genişliği algılayıcının kısa (kırpılmış) kenarıdır
            if (fl != null && sw != null && sw > 0f && fl / sw in 0.3f..4f) eng.baseFocal = fl / sw * if (rot == Surface.ROTATION_0 || rot == Surface.ROTATION_180) 16f / 9 else 1f
        }
    }

    fun zoom(z: Float) {
        val c = camera ?: return; val st = c.cameraInfo.zoomState.value ?: return
        val r = clamp(z, max(1f, st.minZoomRatio), min(st.maxZoomRatio, 8f)); c.cameraControl.setZoomRatio(r); eng.zoom = r
    }

    // ---- video ----
    private fun startVideo(u: Uri) {
        releaseVideo(); videoUri = u; enter(Mode.VIDEO, false); texture.surfaceTexture?.let { openVideo(it) }
    }
    private fun openVideo(st: SurfaceTexture) {
        val u = videoUri ?: return; if (player != null) return
        val fail = { releaseVideo(); home(); match.dialog = L.s(R.string.video_fail) }
        val mp = MediaPlayer(); player = mp
        try {
            mp.setDataSource(this, u); surface = Surface(st); mp.setSurface(surface); mp.isLooping = true
            mp.setOnVideoSizeChangedListener { _, w, h -> if (w > 0 && h > 0) fitVideo(w, h) }
            mp.setOnPreparedListener { prepared = true; if (it.videoWidth == 0) fail() else { fitVideo(it.videoWidth, it.videoHeight); it.start(); match.playing = true } }
            mp.setOnErrorListener { _, _, _ -> fail(); true }
            mp.prepareAsync()
        } catch (e: Exception) { Log.w("HakemGozu", "video", e); fail() }
    }
    private fun fitVideo(w: Int, h: Int) {
        val a = w / h.toFloat(); eng.aspect = a; vw = w; vh = h; val s = coverWidth(root.width.toFloat(), root.height.toFloat(), a)
        texture.layoutParams = FrameLayout.LayoutParams(s.toInt(), (s / a).toInt(), Gravity.CENTER)
        if (grab != null) return
        val k = 1280f / max(w, h); grab = Bitmap.createBitmap((w * k).toInt() and -2, (h * k).toInt() and -2, Bitmap.Config.ARGB_8888)
    }
    private var vw = 0; private var vh = 0
    private fun releaseVideo() { player?.let { it.setOnErrorListener(null); it.setSurface(null); it.release() }; player = null; prepared = false; surface?.release(); surface = null; videoUri = null; grab = null; vw = 0 }
    fun playPause() { val p = player; if (!prepared) return; eng.paused = !eng.paused; match.playing = !eng.paused; runCatching { if (eng.paused) p?.pause() else p?.start() } }
    fun seekVideo(f: Float) { if (prepared) runCatching { player?.let { it.seekTo((it.duration * f).toLong(), MediaPlayer.SEEK_CLOSEST) } } }
    fun videoPos(): Float = if (!prepared) 0f else runCatching { player?.let { if (it.duration > 0) it.currentPosition / it.duration.toFloat() else 0f } }.getOrNull() ?: 0f

    private val videoListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { if (eng.mode == Mode.VIDEO) openVideo(st) }
        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = true
        override fun onSurfaceTextureUpdated(st: SurfaceTexture) { val b = grab ?: return; val t = SystemClock.elapsedRealtimeNanos(); eng.onVideoShown(t); if (eng.wantsBitmap()) { texture.getBitmap(b); eng.onBitmap(b, t) } }
    }

    // ---- hakem araçları ----
    fun whistle(times: Int) {
        val rate = 22050; val one = (rate * 0.42).toInt(); val gap = (rate * 0.16).toInt(); val buf = ShortArray((one + gap) * times)
        for (k in 0 until times) for (i in 0 until one) { val t = i / rate.toDouble(); val env = min(1.0, min(i, one - i) / 400.0); buf[k * (one + gap) + i] = (env * 15000 * (sin(2 * Math.PI * 2850 * t + 5 * sin(2 * Math.PI * 38 * t)) + 0.5 * sin(2 * Math.PI * 3010 * t))).toInt().toShort() }
        runCatching {
            val tr = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()).setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(buf.size * 2).build()
            tr.write(buf, 0, buf.size); tr.play(); main.postDelayed({ tr.release() }, buf.size * 1000L / rate + 300)
        }
        buzz(120L * times)
    }
    @Suppress("DEPRECATION") fun buzz(ms: Long) { if (opt.haptic) runCatching { (getSystemService(VIBRATOR_SERVICE) as Vibrator).vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)) } }

    fun say(s: String) {
        if (!match.voice) return
        val t = tts
        if (t == null) tts = TextToSpeech(this) { st -> if (st == TextToSpeech.SUCCESS) { ttsReady = true; tts?.language = L.loc; tts?.speak(s, TextToSpeech.QUEUE_FLUSH, null, "x") } }
        else if (ttsReady) t.speak(s, TextToSpeech.QUEUE_FLUSH, null, "x")
    }

    fun photo() {
        val out = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888); val c = Canvas(out); c.drawColor(Theme.INK)
        if (!opt.replaying) {
            val bg = when (eng.mode) { Mode.CAMERA, Mode.TV -> preview.bitmap; Mode.VIDEO -> texture.bitmap; else -> null }
            if (bg != null) c.drawBitmap(bg, (out.width - bg.width) / 2f, (out.height - bg.height) / 2f, null)
        }
        ar.draw(c)
        Thread {
            val ok = runCatching {
                val v = ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME, "live_football_${System.currentTimeMillis()}.jpg"); put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg"); put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Live Football") }
                val u = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)!!; contentResolver.openOutputStream(u)!!.use { check(out.compress(Bitmap.CompressFormat.JPEG, 93, it)) }
            }.isSuccess
            main.post { match.show(L.s(if (ok) R.string.photo_ok else R.string.photo_fail), Theme.PAPER) }
        }.start()
    }
}
