package com.hakemgozu.app

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log

/** Ekranı (görüntü + animasyonlar) doğrudan video kodlayıcıya verir, galeriye yazar. Android bunun için ön plan servisi ister. */
// ponytail: sessiz kayıt; ses istenirse RECORD_AUDIO izni + setAudioSource(MIC)
class RecService : Service() {
    private var proj: MediaProjection? = null; private var disp: VirtualDisplay? = null; private var rec: MediaRecorder? = null; private var uri: Uri? = null; private var fd: ParcelFileDescriptor? = null
    private var done = false

    override fun onBind(i: Intent?) = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i == null) { stopSelf(); return START_NOT_STICKY }
        val ok = runCatching { begin(i) }.onFailure { Log.e("HakemGozu", "kayit", it) }.isSuccess
        if (ok) { live = this; onState?.invoke(true, null) } else finish(false)
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun begin(i: Intent) {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("rec", L.s(R.string.rec), NotificationManager.IMPORTANCE_LOW))
        startForeground(1, Notification.Builder(this, "rec").setSmallIcon(android.R.drawable.presence_video_online).setContentTitle(L.s(R.string.rec_on)).build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        val p = getSystemService(MediaProjectionManager::class.java).getMediaProjection(Activity.RESULT_OK, i.getParcelableExtra("data")!!)!!; proj = p
        val h = Handler(Looper.getMainLooper()); p.registerCallback(object : MediaProjection.Callback() { override fun onStop() = finish(true) }, h)
        val v = ContentValues().apply { put(MediaStore.Video.Media.DISPLAY_NAME, "live_football_${System.currentTimeMillis()}.mp4"); put(MediaStore.Video.Media.MIME_TYPE, "video/mp4"); put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Live Football"); put(MediaStore.Video.Media.IS_PENDING, 1) }
        val u = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v)!!; uri = u; fd = contentResolver.openFileDescriptor(u, "rw")!!
        val w = i.getIntExtra("w", 1920) and -2; val hh = i.getIntExtra("h", 1080) and -2
        val r = MediaRecorder(); rec = r
        r.setVideoSource(MediaRecorder.VideoSource.SURFACE); r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4); r.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        r.setVideoSize(w, hh); r.setVideoFrameRate(60); r.setVideoEncodingBitRate(16_000_000); r.setOutputFile(fd!!.fileDescriptor)
        r.setOnErrorListener { _, _, _ -> finish(true) }
        r.prepare()
        disp = p.createVirtualDisplay("hakemgozu", w, hh, resources.displayMetrics.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, h); r.start()
    }

    private fun finish(started: Boolean) {
        if (done) return; done = true; live = null
        // hiç kare yazılmadıysa stop() hata verir: bozuk dosya galeriye bırakılmaz
        val ok = started && runCatching { rec!!.stop() }.isSuccess
        rec?.release(); disp?.release(); proj?.stop(); runCatching { fd?.close() }
        uri?.let { u -> runCatching { if (ok) contentResolver.update(u, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null) else contentResolver.delete(u, null, null) } }
        onState?.invoke(false, ok); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }
    override fun onDestroy() { finish(true); super.onDestroy() }

    companion object {
        private var live: RecService? = null
        /** (kayıtta mı, bitince: galeriye yazıldı mı) */
        var onState: ((Boolean, Boolean?) -> Unit)? = null
        fun start(c: Context, data: Intent, w: Int, h: Int) { c.startForegroundService(Intent(c, RecService::class.java).putExtra("data", data).putExtra("w", w).putExtra("h", h)) }
        fun stop() { live?.finish(true) }
    }
}
