package com.hakemgozu.app

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** Skor değişiminden bildirim kararı; Android'den bağımsız, test edilebilir. */
enum class News1 { START, GOAL_H, GOAL_A, CANCEL, END }
fun changes(oldState: Int, oh: Int, oa: Int, n: Fx, late: Boolean): List<News1> {
    if (n.off) return emptyList(); val r = ArrayList<News1>()
    if (oldState < 0) { if (n.state == 1 && !late) r += News1.START; return r }      // ilk görüşte eski goller haber değildir
    if (oldState == 0 && n.state == 1) r += News1.START
    if (n.hs > oh) r += News1.GOAL_H; if (n.aw > oa) r += News1.GOAL_A
    if (n.hs < oh || n.aw < oa) r += News1.CANCEL
    if (oldState < 2 && n.state == 2) r += News1.END
    return r
}

/** Favori maçları zamanlar: sunucumuz yok, telefon maç saatinde uyanıp skoru kendisi izler. */
object Alerts {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    fun pref(c: Context): android.content.SharedPreferences = c.getSharedPreferences("bildirim", Context.MODE_PRIVATE)
    fun on(c: Context, k: String) = pref(c).getBoolean(k, true)
    fun can(c: Context) = Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun list(c: Context): List<Fx> = runCatching { val a = JSONArray(pref(c).getString("list", "[]")); List(a.length()) { Fav.read(a.getJSONObject(it)) } }.getOrDefault(emptyList())
    private var job: kotlinx.coroutines.Job? = null
    /** Favoriler değişince, açılışta ve 12 saatte bir: yaklaşan maçları bul, sıradakine alarm kur. */
    fun plan(c0: Context, done: () -> Unit = {}) {
        val c = c0.applicationContext; job?.cancel()
        val teams = Fav.teams.values.toList(); val own = Fav.matches.values.toList()
        job = scope.launch {
            try {
                delay(400); val now = System.currentTimeMillis(); val old = list(c).associateBy { it.id }; val all = LinkedHashMap<String, Fx>(); for (f in own) all[f.id] = f
                for (t in teams) if (t.id.isNotEmpty()) {
                    // ağ yoksa önceki plan geçerli kalsın
                    val l = runCatching { Foot.fixtures(t, 3 * 3600_000L) }.getOrElse { old.values.filter { it.h.id == t.id || it.a.id == t.id } }
                    for (f in l) all.putIfAbsent(f.id, f)
                }
                val keep = all.values.filter { it.t > now - 4 * 3600_000L && it.t < now + 10 * 86400_000L && !it.off }.sortedBy { it.t }
                pref(c).edit().putString("list", JSONArray(keep.map { Fav.write(it) }).toString()).apply(); arm(c)
            } finally { done() }
        }
    }
    fun ended(c: Context, id: String) = pref(c).getInt("s_$id", -1) == 2
    fun active(c: Context, now: Long) = list(c).filter { it.t < now + 90_000 && now - it.t < 4 * 3600_000L && !ended(c, it.id) }

    fun arm(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java); val now = System.currentTimeMillis()
        fun pi(n: Int) = PendingIntent.getBroadcast(c, n, Intent(c, AlertReceiver::class.java).setAction(if (n == 1) "mac" else "plan"), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        am.cancel(pi(1)); am.cancel(pi(2)); val l = list(c)
        if (Fav.teams.isEmpty() && l.isEmpty()) return
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, now + 12 * 3600_000L, pi(2))
        if (!can(c)) return
        if (active(c, now).isNotEmpty()) { start(c); return }
        val t = l.firstOrNull { it.t > now }?.let { it.t - 60_000 } ?: return
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi(1)) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi(1))
    }
    fun start(c: Context) { runCatching { c.startForegroundService(Intent(c, WatchService::class.java)) }.onFailure { Log.w("HakemGozu", "mac izleme baslatilamadi", it) } }

    // ---- gol sesi: kodla üretilir, telefonun bildirim sesi düzeyine ve sessiz moda uyar ----
    @Volatile private var track: AudioTrack? = null
    fun sound(c: Context, kind: Int = pref(c).getInt("sound", 0), vol: Int = pref(c).getInt("vol", 80)) {
        if (kind == 4 || vol == 0) return; val v = vol / 100f
        val at = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        if (kind == 3) { runCatching { RingtoneManager.getRingtone(c.applicationContext, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))?.apply { audioAttributes = at; if (Build.VERSION.SDK_INT >= 28) volume = v; play() } }; return }
        scope.launch {
            runCatching {
                val b = pcm(kind); runCatching { track?.stop() }
                val tr = AudioTrack.Builder().setAudioAttributes(at).setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()).setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(b.size * 2).build()
                track = tr; tr.write(b, 0, b.size); tr.setVolume(v); tr.play(); delay(b.size * 1000L / RATE + 200); if (track === tr) track = null; tr.release()
            }
        }
    }
    private const val RATE = 22050
    /** 0 tribün, 1 korna, 2 düdük. */
    fun pcm(kind: Int): ShortArray {
        val sec = if (kind == 0) 3.4 else if (kind == 1) 2.2 else 1.1; val n = (RATE * sec).toInt(); val o = ShortArray(n); val r = java.util.Random(5); var lo = 0.0; var hi = 0.0
        for (i in 0 until n) {
            val t = i / RATE.toDouble(); val end = min(1.0, (sec - t) / 0.5); val s = when (kind) {
                0 -> { // uğultu: süzülmüş gürültü birden yükselir, üstünde kalabalık dalgalanması
                    val w = r.nextGaussian(); lo += 0.22 * (w - lo); hi += 0.03 * (lo - hi); val up = min(1.0, t / 0.35); val wob = 0.8 + 0.2 * sin(2 * PI * 3.1 * t) * sin(2 * PI * 0.7 * t)
                    (lo - hi) * 1.15 * up * up * wob * end + 0.05 * sin(2 * PI * (520 + 40 * sin(2 * PI * 5.5 * t)) * t) * up * end }
                1 -> { var q = 0.0; for (f in doubleArrayOf(233.0, 294.0, 349.0)) for (h in 1..6) q += sin(2 * PI * f * h * t) / h; q * 0.16 * min(1.0, t / 0.04) * end }
                else -> { val g = if (t % 0.38 < 0.3) 1.0 else 0.0; g * 0.55 * sin(2 * PI * 2850 * t + 5 * sin(2 * PI * 38 * t)) * min(1.0, t / 0.02) * min(1.0, (sec - t) / 0.05) }
            }
            o[i] = (s.coerceIn(-1.0, 1.0) * 30000).toInt().toShort()
        }
        return o
    }

    fun channels(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("mac", L.s(R.string.a_start), NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel("gol", L.s(R.string.a_goal), NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); enableVibration(true); vibrationPattern = longArrayOf(0, 200, 100, 200, 100, 400) })
        nm.createNotificationChannel(NotificationChannel("izle", L.s(R.string.n_watch), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
    }
    fun open(c: Context, id: String?): PendingIntent = PendingIntent.getActivity(c, id?.hashCode() ?: 0, Intent(c, MainActivity::class.java).putExtra("mac", id ?: "").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** Yeni durumu eskisiyle karşılaştır, bildir, kaydet. */
    fun check(c: Context, f: Fx) {
        val p = pref(c); val k = "s_${f.id}"; val os = p.getInt(k, -1); val oh = p.getInt("h_${f.id}", 0); val oa = p.getInt("a_${f.id}", 0)
        for (e in changes(os, oh, oa, f, System.currentTimeMillis() - f.t > 12 * 60_000L)) {
            val score = "${f.h.name} ${f.hs} - ${f.aw} ${f.a.name}"
            when (e) {
                News1.START -> if (on(c, "start")) post(c, "mac", f, L.s(R.string.n_start), "${f.h.name} - ${f.a.name}")
                News1.GOAL_H, News1.GOAL_A -> if (on(c, "goal")) { post(c, "gol", f, L.f(R.string.n_goal, if (e == News1.GOAL_H) f.h.name else f.a.name), if (f.last.isBlank()) score else "$score\n${f.last}"); sound(c) }
                News1.CANCEL -> if (on(c, "goal")) post(c, "mac", f, L.s(R.string.n_cancel), score)
                News1.END -> if (on(c, "end")) post(c, "mac", f, L.s(R.string.e_end), score)
            }
        }
        if (os != f.state || oh != f.hs || oa != f.aw) p.edit().putInt(k, f.state).putInt("h_${f.id}", f.hs).putInt("a_${f.id}", f.aw).apply()
    }
    private fun post(c: Context, ch: String, f: Fx, title: String, text: String) {
        if (!can(c)) return
        c.getSystemService(NotificationManager::class.java).notify(f.id.hashCode(), Notification.Builder(c, ch).setSmallIcon(R.drawable.ic_note).setColor(0xFF4C8F1F.toInt()).setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).setSubText(f.lgName).setAutoCancel(true).setContentIntent(open(c, f.id)).setCategory(Notification.CATEGORY_EVENT).build())
    }
    /** Eski maçların kayıtları birikmesin. */
    fun prune(c: Context) { val ids = list(c).map { it.id }.toSet(); val e = pref(c).edit(); for (k in pref(c).all.keys) if (k.length > 2 && k[1] == '_' && k.drop(2) !in ids) e.remove(k); e.apply() }
}

class AlertReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        ready(c)
        if (i.action == "mac") { Alerts.start(c); return }
        val p = goAsync(); Alerts.plan(c) { p.finish() }
    }
    companion object { fun ready(c: Context) { L.boot(c); Foot.init(c) } }
}

/** Yalnız favori bir maç oynanırken çalışır; son maç bitince kendini kapatır. */
class WatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO); private var on = false; private var wake: PowerManager.WakeLock? = null
    override fun onBind(i: Intent?) = null
    private fun note(t: String): Notification = Notification.Builder(this, "izle").setSmallIcon(R.drawable.ic_note).setContentTitle(L.s(R.string.n_watch)).setContentText(t).setStyle(Notification.BigTextStyle().bigText(t)).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(Alerts.open(this, null)).build()

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        AlertReceiver.ready(this); Alerts.channels(this)
        val ok = runCatching { if (Build.VERSION.SDK_INT >= 34) startForeground(2, note(""), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(2, note("")) }.onFailure { Log.w("HakemGozu", "on plan", it) }.isSuccess
        if (!ok) { stopSelf(); return START_NOT_STICKY }
        if (on) return START_STICKY
        on = true; wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "livefootball:mac").apply { setReferenceCounted(false) }
        scope.launch {
            while (true) {
                val now = System.currentTimeMillis(); val act = Alerts.active(this@WatchService, now); if (act.isEmpty()) break
                wake?.acquire(120_000); val seen = ArrayList<Fx>()
                for (x in act) runCatching { seen += Foot.now(x) }.onFailure { Log.w("HakemGozu", "skor: $it") }
                for (x in seen.distinctBy { it.id }) Alerts.check(this@WatchService, x)
                val line = seen.distinctBy { it.id }.filter { it.state < 2 }.joinToString("\n") { if (it.state == 1) "${it.h.name} ${it.hs} - ${it.aw} ${it.a.name}  ${it.clock}" else "${it.h.name} - ${it.a.name}" }
                if (line.isNotEmpty()) getSystemService(NotificationManager::class.java).notify(2, note(line))
                delay(if (seen.any { it.state == 1 && !it.code.contains("HALFTIME") }) 20_000 else 40_000)
            }
            Handler(Looper.getMainLooper()).post { on = false; Alerts.prune(this@WatchService); Alerts.arm(this@WatchService); if (!on) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() } }
        }
        return START_STICKY
    }
    override fun onDestroy() { scope.cancel(); wake?.let { if (it.isHeld) it.release() }; super.onDestroy() }
}
