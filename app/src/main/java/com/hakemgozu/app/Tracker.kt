package com.hakemgozu.app

import android.graphics.Color
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Açısal ölçüm. Oyuncuda (yaw,pitch) ayak noktası, topta merkez. ha/wa açısal boy/en. */
class Obs(val ball: Boolean, val score: Float, val yaw: Float, var pitch: Float, val ha: Float, val wa: Float,
          val r: Float = -1f, val g: Float = 0f, val b: Float = 0f,
          /** Ayakları kadrajın altında kalan oyuncu: halkası çizilmez, yalnız arkasındakileri örttüğü bilinir. */
          val cut: Boolean = false)

class PlayerS(
    val id: Int, val yaw: Float, val pitch: Float, val vy: Float, val vp: Float, val ha: Float, val wa: Float,
    val team: Int, val dist: Float, val speed: Float, val top: Float, val run: Float, val owner: Boolean, val offside: Boolean,
) {
    /** Son ölçümden bu yana geçen süre (sn). */
    var lag = 0f
    val x get() = sin(yaw) * dist
    val y get() = cos(yaw) * dist
}

class BallS(val yaw: Float, val pitch: Float, val vy: Float, val vp: Float, val ang: Float, val seen: Boolean, val speedKmh: Float, val dist: Float)
class Chase(val id: Int, val eta: Float, val share: Float)

class Scene(
    val t: Long, val players: List<PlayerS>, val ball: BallS?, val traj: Trajectory?, val chase: List<Chase>,
    val camH: Float, val teamColor: IntArray, val offsideX: Float?, val offsideYaw: Float, val possession: Float, val passes: IntArray,
) {
    val ts = t / 1e9
    companion object { val EMPTY = Scene(0, emptyList(), null, null, emptyList(), 1.6f, intArrayOf(Theme.A, Theme.B, Theme.REF), null, 0f, 0.5f, intArrayOf(0, 0)) }
}

enum class Ev { PASS, STEAL, SHOT, LAND, GOAL, SAVE, POST, CORNER, THROW, GOALKICK, HALF, END }
class Event(val type: Ev, val team: Int, val value: Float, val fromId: Int = -1, val toId: Int = -1, val t: Long = 0)

private class Track(val id: Int, var yaw: Float, var pitch: Float, var ha: Float, var wa: Float, var t: Double) {
    var vy = 0f; var vp = 0f; var hits = 1; val born = t
    /** Son tespit anı; [t] ise konumun ait olduğu an (kare takibiyle ilerler). */
    var seen = t; var miss = 0; var flow = false
    var cr = 0f; var cg = 0f; var cb = 0f; var cn = 0
    var team = -1; var vote = 0
    var dist = 0f; var vd = 0f; var speed = 0f; var top = 0f; var run = 0f
    val x get() = sin(yaw) * dist; val y get() = cos(yaw) * dist
}

class Tracker(private val onEvent: (Event) -> Unit) {
    private val tracks = ArrayList<Track>()
    private var nextId = 1
    var camH = 1.6f; private set
    @Volatile var manualH = 0f
    /** -1 sola, +1 sağa hücum, 0 kapalı. */
    @Volatile var offsideDir = 0
    @Volatile var offsideYaw = 0f

    // takım renkleri
    private val cen = Array(2) { FloatArray(3) }
    private var haveTeams = false
    private var teamT = 0.0
    private var colors = intArrayOf(Theme.A, Theme.B, Theme.REF)

    // top
    private val seg = ArrayList<BallObs>()
    private val pend = ArrayList<BallObs>()
    private var startDist = 0f
    private var traj: Trajectory? = null
    private var flightVotes = 0
    private var bYaw = 0f; private var bPitch = 0f; private var bvy = 0f; private var bvp = 0f; private var bAng = 0f
    private var bT = -9.0; private var known = false
    private var cand: Obs? = null; private var candT = -9.0; private var candN = 0
    private val lost = FloatArray(3); private var lostT = -9.0; private var looks = 0
    private val speedo = Speedo(); private var kmh = 0f; private var shotT = -9.0

    // istatistik
    private var ownId = -1; private var ownTeam = -1; private var nearId = -1; private var nearT = 0.0
    private val poss = floatArrayOf(0f, 0f)
    private val passes = intArrayOf(0, 0)
    private var last = 0.0
    private var gap = 0.04f
    private var hSet = false
    /** Sensörsüz modda: tüm oyuncuların ortak sapması kamera pozu hatasıdır. Motor, son güncellemeden sonra pozdan düşer. */
    @Volatile var fixPose = false
    val poseFix = FloatArray(2)

    @Synchronized fun reset() {
        tracks.clear(); seg.clear(); pend.clear(); traj = null; known = false; cand = null; haveTeams = false; gap = 0.04f
        ownId = -1; ownTeam = -1; nearId = -1; poss.fill(0f); passes.fill(0); last = 0.0; lastDet = 0.0; camH = 1.6f; hSet = false; candN = 0; bT = -9.0; lostT = -9.0
        colors = intArrayOf(Theme.A, Theme.B, Theme.REF)
    }

    /** Ev sahibi ile deplasman renkleri ters eşleştiyse çevir. */
    @Synchronized fun swapTeams() {
        val c = cen[0].copyOf(); cen[1].copyInto(cen[0]); c.copyInto(cen[1]); colors = intArrayOf(colors[1], colors[0], colors[2])
        for (k in tracks) if (k.team in 0..1) k.team = 1 - k.team
        if (ownTeam in 0..1) ownTeam = 1 - ownTeam
        poss.reverse(); passes.reverse()
    }

    /** Sahne kesmesinde konumları unut, istatistik ve takımlar kalsın. */
    @Synchronized fun cut() { tracks.clear(); dropBall(); lostT = -9.0; bT = -9.0; ownId = -1; nearId = -1 }

    /** Ufuk düzeltmesi: tüm açıları kaydır. Büyük düzeltmede eski yörünge geçersizdir. */
    @Synchronized fun shift(dPitch: Float) {
        for (k in tracks) k.pitch += dPitch
        bPitch += dPitch; for (o in seg) o.pitch += dPitch; for (o in pend) o.pitch += dPitch
        if (abs(dPitch) > 0.02f) { seg.clear(); pend.clear(); traj = null }
    }

    private fun dropBall() { known = false; seg.clear(); pend.clear(); traj = null; flightVotes = 0; kmh = 0f; speedo.clear() }

    /** Topun [t] anında beklenen yönü; bilinmiyorsa null. */
    @Synchronized fun ballDir(t: Double): FloatArray? {
        if (!known) return null
        val j = traj
        if (j != null && t <= j.tEnd + 0.05) {
            val q = FloatArray(3); j.at(t, q); val d = max(hypot(q[0], q[1]), 0.05f)
            return floatArrayOf(kotlin.math.atan2(q[0], q[1]), atan((q[2] - camH) / d), max(bAng, 0.0005f))
        }
        val dt = min(t - bT, 0.35).toFloat()
        return floatArrayOf(bYaw + bvy * dt, bPitch + bvp * dt, bAng)
    }

    /** Top aranırken bakılacak yön: bilinen top ya da doğrulanmayı bekleyen aday. */
    @Synchronized fun lookAt(t: Double): FloatArray? = ballDir(t) ?: cand?.takeIf { t - candT < max(0.4f, 3 * gap) }?.let { floatArrayOf(it.yaw, it.pitch, ang(it)) }
        // yeni kaybedilen top çoğunlukla kaybolduğu yerin yakınındadır: iki bakıştan biri oraya
        ?: if (t - lostT in 0.0..2.5 && looks++ % 2 == 0) floatArrayOf(lost[0], lost[1], 1.6f * lost[2]) else null

    /** Bölge tarama sırası: L/R yakın plan, F tam kare. [big]: tam karede rahat bulunan açısal boy. */
    @Synchronized fun plan(big: Float): String {
        val n = tracks.count { it.ha > big }
        return if (n == 0) (if (tracks.size < 3) "LZRF" else "LZRZF") else if (n == tracks.size) "FFLFFR" else "LFRF"
    }

    private var lastDet = 0.0
    /** Tek adımda her şey: kare takibi olmayan kaynaklar (testler) için. [pxAng]: bir pikselin açısı, ölçüm gürültüsünün birimi. */
    @Synchronized fun update(tNs: Long, obs: List<Obs>, pxAng: Float): Scene { detect(tNs, obs, pxAng); ball(tNs / 1e9, obs, pxAng); return publish(tNs) }

    /** Oyuncu tespitleri. [flow]: verilmişse izlerin [tNs] anındaki gerçek yeri; [covers]: bakılan bölge o yönü içeriyor mu. */
    @Synchronized fun detect(tNs: Long, obs: List<Obs>, pxAng: Float, flow: Flow? = null, covers: ((Float, Float, Float) -> Boolean)? = null) {
        val t = tNs / 1e9; val dt = if (lastDet == 0.0) 0f else (t - lastDet).toFloat().coerceIn(0f, 0.3f); lastDet = t
        if (dt > 0f) gap += 0.1f * (dt - gap)
        players(t, tNs, obs, pxAng, flow, covers)
        if (traj?.flight != true || manualH > 0f) height()   // uçuş sırasında göz yüksekliği değişirse hesaplanan yol kayar, top yoldan çıkmış sanılır
        if (t - teamT > 0.6) { teamT = t; teams() }
    }

    /** Kare takibinin bulduğu konumlar. */
    @Synchronized fun follow(tNs: Long, flow: Flow) {
        val t = tNs / 1e9
        for (k in tracks) { val e = flow.players[k.id]; k.flow = e != null && e.ok && e.t == tNs; if (k.flow) { k.yaw = e!!.yaw; k.pitch = e.pitch; k.vy = e.vy; k.vp = e.vp; k.t = t } }
    }
    @Synchronized fun ballSeen(tNs: Long, yaw: Float, pitch: Float, ha: Float, wa: Float, pxAng: Float) = ball(tNs / 1e9, listOf(Obs(true, 0.5f, yaw, pitch, ha, wa)), pxAng)
    @Synchronized fun balls(tNs: Long, obs: List<Obs>, pxAng: Float) = ball(tNs / 1e9, obs, pxAng)
    @Synchronized fun forgetBall() { lost[0] = bYaw; lost[1] = bPitch; lost[2] = bAng; lostT = bT; dropBall() }
    /** Top az önce görülüyordu: yeniden bulmak için daha az kanıt yeter, arkasında çim olması da gerekmez (kaleye giden top). */
    /** Topun görülmediği süre (sn); az önce görülmüşse vurulup uzaklaşmış olabilir. */
    @Synchronized fun unseen(t: Double) = (t - bT).toFloat()
    /** Gözden kaçan top nerede aranmalı: uçuyorsa hesaplanan yolu üzerinde; değilse sırayla kale hizasında ve onun üstündeki havada. */
    @Synchronized fun hunt(t: Double, k: Int): FloatArray {
        val j = traj; if (known && j != null && j.flight) return ballDir(t)!!
        val dt = min(t - bT, 0.5).toFloat(); val y = bYaw + bvy * dt
        return if (k % 2 == 0) floatArrayOf(bYaw, farHead()) else floatArrayOf(y, max(farHead(), min(bPitch + bvp * dt, 0.6f)) + 0.12f)
    }
    /** En uzaktaki oyuncunun baş hizası: videoda ufuk kestirimi kaysa da kalenin yüksekliğini verir. */
    @Synchronized fun farHead() = tracks.filter { it.hits >= 3 }.minByOrNull { it.ha }?.let { it.pitch + it.ha } ?: 0f
    /** Uzaktaki oyuncuların orta hizası: ufuk şeridi buraya oturur. */
    @Synchronized fun farMid(): Float { val s = tracks.filter { it.hits >= 3 }.sortedBy { it.ha }; return if (s.isEmpty()) 0f else s[s.size / 4].let { it.pitch + it.ha / 2 } }
    /** Uçan ya da hızlı giden top: oyunculardan çok topa bakılır. */
    @Synchronized fun quick() = known && (traj?.flight == true || hypot(bvy, bvp) > 0.25f)
    /** Bir kez görülen, doğrulanması gereken aday var: hemen yanından bakılır. */
    @Synchronized fun pending(t: Double) = !known && cand != null && t - candT < 0.25
    /** Oyuncuların gövdeleri (yön, ayak eğimi, boy, en). */
    @Synchronized fun bodies() = tracks.map { floatArrayOf(it.yaw, it.pitch, it.ha, it.wa) }
    @Synchronized fun recent(t: Double) = known || t - lostT in -0.5..1.5
    val ballKnown get() = known
    /** Topun son ölçümü: yön, hız ve açısal çap. */
    @Synchronized fun ballState() = floatArrayOf(bYaw, bPitch, bvy, bvp, bAng)
    @Synchronized fun publish(tNs: Long): Scene { val t = tNs / 1e9; val dt = if (last == 0.0) 0f else (t - last).toFloat().coerceIn(0f, 0.3f); last = t; possession(t, dt); return scene(tNs, t) }

    private fun players(t: Double, tNs: Long, obs: List<Obs>, pxAng: Float, flow: Flow?, covers: ((Float, Float, Float) -> Boolean)?) {
        val dets = obs.filter { !it.ball && !it.cut }
        // tespit anındaki beklenen yer: kare takibi varsa ölçülmüş, yoksa hızdan tahmin
        val at = HashMap<Int, FloatArray>(); val hist = HashSet<Int>()
        for (k in tracks) { val e = flow?.players?.get(k.id)?.takeIf { it.bad < 5 }?.at(tNs); if (e != null) hist.add(k.id); val d = (t - k.t).toFloat(); at[k.id] = e ?: floatArrayOf(k.yaw + k.vy * d, k.pitch + k.vp * d) }
        class Pair3(val k: Track, val o: Int, val c: Float)
        val pairs = ArrayList<Pair3>()
        for (k in tracks) {
            val dt = max((t - (if (k.id in hist) t else k.t)).toFloat(), 0f); val a = at[k.id]!!; val py = a[0]; val pp = a[1]
            for ((i, o) in dets.withIndex()) {
                val du = wrap(o.yaw - py) * cos(o.pitch); val dv = o.pitch - pp; val s = max(k.ha, o.ha)
                val ratio = max(k.ha, o.ha) / max(min(k.ha, o.ha), 1e-4f)
                if (ratio > 1.7f) continue
                var c = hypot(du, dv) / s
                if (c > 0.35f + 1.1f * dt) continue
                c += 0.25f * (ratio - 1)
                if (k.cn > 2 && o.r >= 0) c += 0.0035f * (abs(k.cr - o.r) + abs(k.cg - o.g) + abs(k.cb - o.b)).coerceAtMost(150f)
                pairs.add(Pair3(k, i, c))
            }
        }
        pairs.sortBy { it.c }
        val usedT = HashSet<Int>(); val usedO = BooleanArray(dets.size)
        val hit = pairs.filter { p -> if (p.k.id in usedT || usedO[p.o]) false else { usedT.add(p.k.id); usedO[p.o] = true; true } }
        poseFix.fill(0f)
        val sure = hit.filter { it.k.hits >= 3 }
        if (fixPose && sure.size >= 5) {
            fun med(f: (Pair3) -> Float) = sure.map(f).sorted()[sure.size / 2]
            poseFix[0] = 0.8f * med { p -> wrap(dets[p.o].yaw - at[p.k.id]!![0]) }
            poseFix[1] = 0.8f * med { p -> dets[p.o].pitch - at[p.k.id]!![1] }
        }
        val drift = if (fixPose && sure.size >= 5) sure.map { it.k.vy }.sorted()[sure.size / 2] else 0f
        for (p in hit) {
            val k = p.k; val o = dets[p.o]; val dt = clamp((t - k.seen).toFloat(), 0.004f, 0.4f); val a = at[k.id]!!
            val ry = wrap(o.yaw - poseFix[0] - a[0]); val rp = o.pitch - poseFix[1] - a[1]; k.miss = 0
            if (k.id in hist) {
                // kare takibi yerini biliyor: tespit yalnız sapmayı geri çeker, zıplatmaz
                val far = clamp(hypot(ry, rp) / (0.18f * o.ha), 0f, 1f); val g = if (k.hits < 4) 0.8f else 0.35f + 0.45f * far
                k.yaw = wrap(k.yaw + g * ry); k.pitch += g * 0.9f * rp
            } else {
                val b = if (k.hits < 4) 0.5f else 0.13f
                k.yaw = wrap(a[0] + 0.55f * ry); k.pitch = a[1] + 0.45f * rp; k.t = t
                k.vy = clamp(k.vy + b * ry / dt.coerceAtLeast(0.03f), -3f, 3f); k.vp = clamp(k.vp + 0.6f * b * rp / dt.coerceAtLeast(0.03f), -1f, 1f)
            }
            k.ha += 0.25f * (o.ha - k.ha); k.wa += 0.15f * (o.wa - k.wa)
            if (o.r >= 0) { val a = max(0.08f, 1f / (++k.cn)); k.cr += a * (o.r - k.cr); k.cg += a * (o.g - k.cg); k.cb += a * (o.b - k.cb) }
            k.seen = t; k.hits++
            val d = groundDistance(k.pitch, k.ha, camH)
            if (k.dist == 0f) k.dist = d else {
                val e = d - (k.dist + k.vd * dt); val g = 1 - exp(-dt / 0.6f)      // koşarken kutu boyu salınır; uzaklık kabaca yarım saniyede yumuşar
                k.dist = clamp(k.dist + k.vd * dt + g * e, 0.8f, 160f); k.vd = clamp(k.vd + g * g / (2 - g) * e / dt.coerceAtLeast(0.03f), -8f, 8f)
            }
            if (t - k.born > 1.0) {
                // ufuk ve odak bilinmeyen görüntüde (video, TV) ölçek oyuncunun kendi boyudur
                val far = if (fixPose) PLAYER_H / tan(max(k.ha, 0.004f)) else k.dist
                val v = hypot((k.vy - drift) * far, max(0f, abs(k.vd) - (if (fixPose) 0.05f else 0.012f) * k.dist))
                // insan saniyede 5 m/s'den fazla hızlanamaz: kamera sarsıntısı koşu sayılmaz
                k.speed += clamp((min(v, 9.5f) - k.speed) * min(1f, dt * 2.5f), -9f * dt, 5f * dt)
                // açısal gürültünün hıza katkısı bu eşiğin altında kalıyorsa mesafe sayma
                if (k.speed > 0.7f) k.run += k.speed * dt
                if (t - k.born > 2.0) k.top = max(k.top, k.speed)
            }
        }
        // kamera dönüşü eksik ölçülürse herkes aynı yöne koşuyor görünür; ortak hızı yavaşça poza geri ver
        if (flow == null && fixPose && sure.size >= 5) {
            val my = sure.map { it.k.vy }.sorted()[sure.size / 2]; val mp = sure.map { it.k.vp }.sorted()[sure.size / 2]; val g = min(0.2f, 2.5f * gap)
            for (k in tracks) { k.vy -= g * my; k.vp -= g * mp }
        }
        for ((i, o) in dets.withIndex()) {
            if (usedO[i] || o.ha < 9 * pxAng || flow != null && o.score < 0.36f) continue
            // mevcut bir izin üstüne ikinci iz açma
            if (tracks.any { it.seen == t && at[it.id]?.let { a -> hypot(wrap(o.yaw - a[0]), o.pitch - a[1]) < 0.22f * o.ha } ?: true && hypot(wrap(o.yaw - it.yaw), o.pitch - it.pitch) < 0.22f * o.ha }) continue
            tracks.add(Track(nextId++, o.yaw, o.pitch, o.ha, o.wa, t).also { if (o.score > 0.6f) it.hits = 2; if (o.r >= 0) { it.cr = o.r; it.cg = o.g; it.cb = o.b; it.cn = 1 } })
        }
        if (covers != null) for (k in tracks) if (k.seen != t && at[k.id]?.let { covers(it[0], it[1], k.ha) } == true) k.miss++
        // öne geçen yakın oyuncu uzaktakini örttüyse iz onun gövdesine yapışmasın
        tracks.removeAll { k -> k.seen != t && at[k.id]?.let { a -> obs.any { o -> !o.ball && (o.cut || o.ha > 1.6f * k.ha) && abs(wrap(a[0] - o.yaw)) < 0.4f * o.wa && a[1] - o.pitch in 0.2f * o.ha..o.ha } } == true }
        // hayalet halka: tespitin görmediği iz, görülen birinin dibindeyse aynı oyuncudur
        tracks.removeAll { o -> (if (covers != null) o.miss >= 1 else t - o.seen > 1.5f * gap) && tracks.any { it !== o && it.seen > o.seen && it.hits >= 2 && (it.team == o.team || it.team < 0 || o.team < 0) && max(it.ha, o.ha) < 1.6f * min(it.ha, o.ha) && hypot(wrap(o.yaw + o.vy * (it.t - o.t).toFloat() - it.yaw), o.pitch + o.vp * (it.t - o.t).toFloat() - it.pitch) < 0.4f * it.ha } }
        // bakılan bölgede üst üste görülmeyen iz düşer; yavaş cihazda bölgeler seyrek taranır, süre buna uyar
        tracks.removeAll { if (covers != null) it.miss >= (if (it.hits < 3) 2 else if (it.flow) 6 else 3) || t - it.seen > (if (it.flow) 1.6 else 0.9) else t - it.seen > if (it.hits < 3) max(0.35f, 4.5f * gap) else max(0.9f, 7f * gap).coerceAtMost(1.6f) }
        if (flow != null) {
            flow.players.keys.retainAll(tracks.mapTo(HashSet()) { it.id })
            for (k in tracks) if (k.seen == t) { val e = flow.players[k.id]; if (e != null && e.bad == 0 && k.id in hist) flow.refresh(e, k.yaw, k.pitch, k.ha, k.wa) else flow.seed(k.id, false, tNs, k.yaw, k.pitch, k.vy, k.vp, k.ha, k.wa) }
            follow(flow.latest.t, flow)
        }
    }

    /** Kamera yüksekliğini oyuncu boylarından çıkar (oyuncu ~1.75 m). */
    private fun height() {
        if (manualH > 0f) { camH = manualH; return }
        val h = tracks.filter { it.hits > 4 && -it.pitch > 0.03f }.map { PLAYER_H / tan(max(it.ha, 0.004f)) * tan(-it.pitch) }.sorted()
        if (h.size < 2) return
        val m = clamp(h[h.size / 2], 0.8f, 40f)
        if (!hSet) { hSet = true; camH = m; for (k in tracks) k.dist = 0f; return }
        camH += (m - camH) * if (abs(m - camH) > 0.5f * camH) 0.15f else 0.02f
    }

    private fun d(a: FloatArray, b: FloatArray): Float {
        val l = 0.6f * (a[0] + a[1] + a[2] - b[0] - b[1] - b[2]) / 3; val u = (a[0] - a[1]) - (b[0] - b[1]); val w = (a[0] + a[1]) / 2 - a[2] - ((b[0] + b[1]) / 2 - b[2])
        return sqrt(l * l + u * u + w * w)
    }

    /** İki forma rengini aykırı değerlere (hakem, kaleci) dayanıklı biçimde bul. */
    private fun teams() {
        val k = tracks.filter { it.cn >= 3 }; val f = k.map { floatArrayOf(it.cr, it.cg, it.cb) }
        if (f.size >= 3) {
            val cap = 48f; var best = Float.MAX_VALUE; var a: FloatArray? = null; var b: FloatArray? = null
            fun cost(p: FloatArray, q: FloatArray): Float { var s = 0f; for (x in f) { val e = min(min(d(x, p), d(x, q)), cap); s += e * e }; return s }
            if (haveTeams) { best = cost(cen[0], cen[1]) * 0.8f; a = cen[0].copyOf(); b = cen[1].copyOf() }
            for (i in f.indices) for (j in 0 until i) if (d(f[i], f[j]) > 30f) { val c = cost(f[i], f[j]); if (c < best) { best = c; a = f[i]; b = f[j] } }
            if (a != null && b != null) {
                for (z in 0..3) {
                    val s = Array(2) { FloatArray(3) }; val n = IntArray(2)
                    for (x in f) { val p = d(x, a!!); val q = d(x, b!!); if (min(p, q) > cap) continue; val g = if (p < q) 0 else 1; n[g]++; for (c in 0..2) s[g][c] += x[c] }
                    if (n[0] > 0) a = FloatArray(3) { s[0][it] / n[0] }; if (n[1] > 0) b = FloatArray(3) { s[1][it] / n[1] }
                }
                if (haveTeams && d(a!!, cen[0]) + d(b!!, cen[1]) > d(a, cen[1]) + d(b, cen[0])) { val x = a; a = b; b = x }
                val al = if (haveTeams) 0.3f else 1f
                for (c in 0..2) { cen[0][c] += al * (a!![c] - cen[0][c]); cen[1][c] += al * (b!![c] - cen[1][c]) }
                haveTeams = true; colors = Theme.teamColors(cen[0], cen[1])
            }
        }
        if (!haveTeams) return
        for ((i, x) in f.withIndex()) {
            val p = d(x, cen[0]); val q = d(x, cen[1]); val m = min(p, q)
            val g = if (m > max(42f, 0.6f * d(cen[0], cen[1]))) 2 else if (p < q) 0 else 1
            if (k[i].team == g) k[i].vote = 0 else if (k[i].team == -1 || ++k[i].vote >= 3) { k[i].team = g; k[i].vote = 0 }
        }
    }

    private fun nearest(yaw: Float, pitch: Float, lim: Float): Track? {
        var best: Track? = null; var bd = lim
        for (k in tracks) {
            if (k.hits < 3) continue
            val du = abs(wrap(yaw - k.yaw)) / k.ha; val dv = (pitch - k.pitch) / k.ha
            if (dv < -0.3f || dv > 0.55f) continue
            val e = hypot(du, dv * 0.6f); if (e < bd) { bd = e; best = k }
        }
        return best
    }

    private fun ball(t: Double, obs: List<Obs>, pxAng: Float) {
        val dir = ballDir(t); val dt = (t - bT).toFloat()
        var best: Obs? = null; var bs = 0f
        for (o in obs) if (o.ball) {
            var s = o.score
            if (dir != null) {
                // şutta top bir anda hızlanır ve küçülür: görülmediği süre uzadıkça daha geniş alanda, daha farklı boyda kabul et
                val late = clamp(dt - 0.07f, 0f, 0.4f); val gate = max(5 * pxAng, bAng) * 2.2f + min(dt, 0.4f) * 1.1f + late * 0.5f
                val e = hypot(wrap(o.yaw - dir[0]) * cos(o.pitch), o.pitch - dir[1]) / gate
                if (e > 1.6f) continue
                val q = max(o.ha, bAng) / max(min(o.ha, bAng), 1e-5f)
                if (q > 2.6f + 8 * late) continue
                s *= exp(-e * e); if (late > 0f && s < 0.12f) continue
            }
            if (s > bs) { bs = s; best = o }
        }
        if (dir == null) {
            val c = cand
            // yeni top: ya güçlü tek tespit ya da kısa sürede birbirini izleyen üç tespit
            if (best != null) {
                val near = c != null && t - candT < max(0.5f, 4 * gap) && hypot(wrap(best.yaw - c.yaw), best.pitch - c.pitch) < 0.03f + 1.5f * (t - candT).toFloat()
                candN = if (near) candN + 1 else 1
                // top az önce kaybolduysa duran soluk bir leke (köşe çizgisi, direk) değil, kaybolduğu yerin yakınındaki ya da hareket eden aday aranır
                val moved = near && hypot(wrap(best.yaw - c!!.yaw), best.pitch - c.pitch) > max(0.6f * best.ha, 3 * pxAng); val high = best.pitch > HIGH   // ufkun üstünde ışık, ay, tabela da top sanılır: orada hareket şart
                val hot = recent(t); val live = !hot || hypot(wrap(best.yaw - lost[0]), best.pitch - lost[1]) < 0.12f || moved
                if (best.score > 0.55f || hot && best.score > 0.4f || (if (high) moved else live && (candN >= 3 || hot && candN >= 2 && best.score > 0.28f))) {
                    dropBall(); known = true; bYaw = best.yaw; bPitch = best.pitch; bvy = 0f; bvp = 0f; bAng = ang(best); bT = t; startDist = 0f
                    // ilk iki görüşten hız: hızlı giden top bir sonraki karede kaçmasın
                    if (moved) { val q = (t - candT).toFloat(); bvy = clamp(wrap(best.yaw - c!!.yaw) / q, -4f, 4f); bvp = clamp((best.pitch - c.pitch) / q, -4f, 4f); seg.add(BallObs(candT, c.yaw, c.pitch, ang(c))) }
                    seg.add(BallObs(t, bYaw, bPitch, bAng)); cand = null
                } else { cand = best; candT = t }
            }
            return
        }
        if (best == null) {
            val j = traj; val hold = if (j != null && j.flight && t < j.tEnd + 0.4) 1.6 else 0.45   // havadaki topun yolu bellidir: gökyüzünde seçilmese de iniş anına kadar beklenir
            if (t - bT > hold) { dir.copyInto(lost); lostT = t; dropBall() }
            return
        }
        val o = BallObs(t, best.yaw, best.pitch, ang(best))
        // hareket bulanıklığı kutuyu bir yönde uzatır: ölçek için kısa kenar
        speedo.add(t, best.yaw, best.pitch, min(best.ha, best.wa)); kmh += 0.3f * (speedo.mps() * 3.6f - kmh)
        val ddt = max(dt, 0.008f)
        // küçük sapma ölçüm gürültüsüdür, yumuşatılır; büyük sapma vuruştur, hemen izlenir
        val py = bYaw + bvy * dt; val pp = bPitch + bvp * dt; val ry = wrap(o.yaw - py); val rp = o.pitch - pp
        val kick = clamp(hypot(ry, rp) / (2.5f * pxAng + 0.3f * bAng) - 1, 0f, 1f); val al = 0.55f + 0.45f * kick; val be = 0.25f + 0.55f * kick
        bYaw = wrap(py + al * ry); bPitch = pp + al * rp; bvy = clamp(bvy + be * ry / ddt, -4f, 4f); bvp = clamp(bvp + be * rp / ddt, -4f, 4f); bAng += 0.3f * (o.ang - bAng); bT = t

        val j = traj
        if (j != null) {
            val err = hypot(wrap(o.yaw - dir[0]) * cos(o.pitch), o.pitch - dir[1])
            val ended = j.flight && t > j.tEnd
            if (ended || err > 3.2f * pxAng + 0.35f * bAng) {
                pend.add(o)
                // bir süre görünmeyip başka yerde bulunduysa vurulmuştur: eski yola bir kare daha inanmak topu yeniden kaçırtır
                if (pend.size >= 2 || ended || dt > 0.07f) newSegment(j, ended)
                else { possessionSpeed(t); return }
            } else { pend.clear(); seg.add(o) }
        } else seg.add(o)
        // yerde yuvarlanırken yalnız yakın geçmiş anlamlı; havadayken vuruştan beri her örnek ölçeği iyileştirir
        val keep = if (traj?.flight == true) 4.0 else 0.8
        while (seg.size > 4 && (t - seg[0].t > keep || seg.size > 160)) { seg.removeAt(0); if (traj?.flight != true) startDist = 0f }
        val f = Ballistics.fit(seg, camH, startDist, 0.8f * pxAng + 0.06f * bAng, traj?.flight == true)
        if (f != null) {
            if (f.flight) flightVotes++ else flightVotes = 0
            // tek karelik yanlış "havada" kararı ekrana iniş direği dikmesin
            // topun görünen boyu, hesaplanan uzaklıkla uyuşmuyorsa (sektirme, kısa dokunuş) yol güvenilmezdir
            val real = !f.flight || run { val m = FloatArray(3); f.at(t, m); m[2] -= camH; sqrt(m[0] * m[0] + m[1] * m[1] + m[2] * m[2]) * bAng / BALL_D in 0.5f..2f }
            traj = if (f.flight && flightVotes < 2) traj else if (real) f else null
            if (traj === f) { val m = FloatArray(3); f.at(t, m); val my = kotlin.math.atan2(m[0], m[1]); val mp = atan((m[2] - camH) / max(hypot(m[0], m[1]), 0.05f)); if (hypot(wrap(my - o.yaw), mp - o.pitch) < 3 * pxAng + 0.3f * bAng) { bYaw = wrap(my + 0.4f * wrap(bYaw - my)); bPitch = mp + 0.4f * (bPitch - mp) } }
        }
        possessionSpeed(t)
    }

    private fun possessionSpeed(t: Double) {
        val j = traj ?: return
        if (j.flight && kmh > 80f && seg.size > 5 && t - seg[0].t > 0.2 && t - shotT > 2.5) { shotT = t; onEvent(Event(Ev.SHOT, ownTeam, kmh, ownId)) }
    }

    private fun newSegment(j: Trajectory, landed: Boolean) {
        val o = pend[0]; val q = FloatArray(3); j.at(o.t, q)
        val near = nearest(o.yaw, o.pitch, 0.7f)
        startDist = near?.dist ?: if (landed || !j.flight) hypot(q[0], q[1]) else 0f
        if (landed) onEvent(Event(Ev.LAND, -1, hypot(j.ex, j.ey), t = (o.t * 1e9).toLong()))
        seg.clear(); seg.addAll(pend); pend.clear(); traj = null; flightVotes = 0
    }

    private fun ang(o: Obs) = sqrt(o.ha * o.wa)

    private fun possession(t: Double, dt: Float) {
        if (ownTeam in 0..1) poss[ownTeam] += dt
        if (!known || t - bT > 0.3) return
        if (traj?.flight == true) { nearId = -1; if (t - (traj?.t0 ?: t) > 0.35) { /* top yolda: sahip pas bitene kadar korunur */ }; return }
        val k = nearest(bYaw, bPitch, 0.55f)
        if (k == null || k.team !in 0..1) { nearId = -1; return }
        if (k.id != nearId) { nearId = k.id; nearT = t; return }
        if (t - nearT < 0.16 || k.id == ownId) return
        val prev = ownId; val pt = ownTeam
        ownId = k.id; ownTeam = k.team
        if (prev >= 0 && pt in 0..1) {
            if (pt == k.team) { passes[pt]++; onEvent(Event(Ev.PASS, pt, 0f, prev, k.id)) } else onEvent(Event(Ev.STEAL, k.team, 0f, prev, k.id))
        }
    }

    private fun scene(tNs: Long, t: Double): Scene {
        // görüntüde deseni kaybolan ve tespitin de görmediği iz çizilmez: boş çimde halka kalmasın
        val live = tracks.filter { it.hits >= 3 && (it.flow || it.miss < 2) }
        var offX: Float? = null; val dir = offsideDir; val off = HashSet<Int>()
        if (dir != 0 && haveTeams) {
            val c = cos(offsideYaw); val s = sin(offsideYaw)
            fun fx(k: Track) = (k.x * c - k.y * s) * dir
            val deep = FloatArray(2) { g -> live.filter { it.team == g }.maxOfOrNull { fx(it) } ?: -999f }
            val def = if (deep[0] > deep[1]) 0 else 1
            if (deep[def] > -900f && deep[1 - def] > -900f) {
                // savunma: kale yönündeki takım. ponytail: "sondan ikinci" yerine son forma renkli savunmacı (kaleci farklı renk varsayımı)
                offX = deep[def] * dir
                val bx = if (known) { val q = groundBall(t); (q[0] * c - q[1] * s) * dir } else -999f
                for (k in live) if (k.team == 1 - def && fx(k) > max(deep[def], bx) + 0.35f) off.add(k.id)
                // hücumcu en derindeyse savunma ters seçilmiş olur; topa sahip takım hücumdadır
                if (ownTeam == def && live.count { it.team == 1 - def } > 0) {
                    offX = deep[1 - def] * dir; off.clear()
                    for (k in live) if (k.team == def && fx(k) > max(deep[1 - def], bx) + 0.35f) off.add(k.id)
                }
            }
        }
        val away = traj.let { it != null && it.flight && t - it.t0 > 0.3 }
        val ps = live.map { PlayerS(it.id, it.yaw, it.pitch, it.vy, it.vp, it.ha, it.wa, it.team, it.dist, it.speed, it.top, it.run, it.id == ownId && known && !away, it.id in off).also { p -> p.lag = (t - it.t).toFloat() } }
        val j = traj?.takeIf { known && t < it.tEnd + 0.25 }
        val chase = if (j != null && j.flight && j.tEnd > t) chase(live, j, (j.tEnd - t).toFloat()) else emptyList()
        // uzun süredir görülmeyen topun yeri tahmindir: boş çimde halka gösterme (havadaki topta yol bilinir, orada sürer)
        val b = if (known && (t - bT < (if (hypot(bvy, bvp) > 0.2f) 0.25 else 0.14) || traj.let { it != null && it.flight && t < it.tEnd } && t - bT < 1.2)) { val q = groundBall(t); val w = if (bT < t) ballDir(t)!! else floatArrayOf(bYaw, bPitch); BallS(w[0], w[1], bvy, bvp, bAng, t - bT < 0.12, kmh, hypot(q[0], q[1])) } else null
        val sum = poss[0] + poss[1]
        return Scene(tNs, ps, b, j, chase, camH, colors, offX, offsideYaw, if (sum < 1f) 0.5f else poss[0] / sum, passes.copyOf())
    }

    private fun groundBall(t: Double): FloatArray {
        val q = FloatArray(3); val j = traj
        if (j != null) { j.at(t, q); return q }
        val dz = if (bPitch < -0.01f) (camH - BALL_R) / tan(-bPitch) else BALL_D / max(bAng, 0.001f)
        val dist = min(dz, 120f); q[0] = sin(bYaw) * dist; q[1] = cos(bYaw) * dist; return q
    }

    /** Topa kim önce yetişir: tepki süresi + 7 m/s koşu. */
    private fun chase(live: List<Track>, j: Trajectory, left: Float): List<Chase> {
        val e = live.filter { it.team in 0..1 }.map { k ->
            val sx = sin(k.yaw); val cx = cos(k.yaw); val lat = clamp(k.vy * k.dist, -8f, 8f)
            val vx = cx * lat + sx * k.vd; val vy = -sx * lat + cx * k.vd
            Pair(k, 0.25f + max(0f, hypot(j.ex - k.x - vx * 0.4f, j.ey - k.y - vy * 0.4f) - 0.7f) / 7f)
        }.sortedBy { it.second }.take(3)
        if (e.isEmpty() || e[0].second > left + 3f) return emptyList()
        val w = e.map { exp(-(it.second - e[0].second) * 2.2f) }; val s = w.sum()
        return e.mapIndexed { i, p -> Chase(p.first.id, p.second, w[i] / s) }
    }
}

/** Top hızı: topun bilinen çapı cetveldir; ekranda kaç top boyu gittiği, odak uzaklığı bilinmese de metre verir. */
class Speedo {
    private val q = ArrayDeque<FloatArray>(); private var t0 = 0.0
    fun clear() = q.clear()
    fun add(t: Double, yaw: Float, pitch: Float, size: Float) {
        if (q.isEmpty()) t0 = t
        val x = (t - t0).toFloat(); if (q.isNotEmpty() && x <= q.last()[0]) return
        q.addLast(floatArrayOf(x, if (q.isEmpty()) yaw else q.last()[1] + wrap(yaw - q.last()[1]), pitch, max(size, 1e-4f)))
        while (x - q.first()[0] > 0.45f) q.removeFirst()
    }
    private fun slope(k: List<FloatArray>, f: (FloatArray) -> Float): FloatArray {
        val n = k.size; val mt = k.sumOf { it[0].toDouble() } / n; val m = k.sumOf { f(it).toDouble() } / n; var a = 0.0; var b = 1e-9; var c = 1e-12
        for (p in k) { val u = p[0] - mt; val v = f(p) - m; a += u * v; b += u * u; c += v * v }
        return floatArrayOf((a / b).toFloat(), (a * a / (b * c)).toFloat())
    }
    /** Yana hız son 0,3 saniyeden, uzaklaşma son 0,45 saniyeden; m/s. */
    fun mps(): Float {
        val k = q.filter { q.last()[0] - it[0] <= 0.3f }; if (k.size < 4 || k.last()[0] - k[0][0] < 0.1f) return 0f
        val dist = BALL_D / k.map { it[3] }.sorted()[k.size / 2]
        // kutu boyu tek karede sıçrayabilir (basamak: uyum en çok 0,75); uzaklaşma ancak boy düzenli değişiyorsa hıza katılır
        val r = if (q.size >= 8 && q.last()[0] - q.first()[0] > 0.25f) slope(q) { BALL_D / it[3] } else floatArrayOf(0f, 0f)
        val away = r[0] * clamp((r[1] - 0.76f) / 0.08f, 0f, 1f)
        return min(hypot(hypot(slope(k) { it[1] }[0] * cos(q.last()[2]), slope(k) { it[2] }[0]) * dist, away), 38f)
    }
}

object Theme {
    const val INK = 0xFF0A100D.toInt(); const val PAPER = 0xFFF1F5EC.toInt(); const val LIME0 = 0xFFC8FF3D.toInt()
    /** Vurgu rengi; ayarlardan değişir. */
    @JvmField var LIME = LIME0
    val ACCENTS = intArrayOf(LIME0, 0xFF35D6FF.toInt(), 0xFFFF7ACB.toInt(), 0xFFFFB03A.toInt(), 0xFFF1F5EC.toInt())
    const val A = 0xFF35D6FF.toInt(); const val B = 0xFFFF5D5D.toInt(); const val REF = 0xFFFFC83D.toInt(); const val HOT = 0xFFFF7A2F.toInt()

    /** Forma renginden, yeşil sahada okunacak parlak ekran rengi üret. */
    fun teamColors(a: FloatArray, b: FloatArray): IntArray {
        fun vivid(c: FloatArray): Int {
            val h = FloatArray(3); Color.RGBToHSV(c[0].toInt().coerceIn(0, 255), c[1].toInt().coerceIn(0, 255), c[2].toInt().coerceIn(0, 255), h)
            if (h[1] < 0.22f) return if (h[2] > 0.42f) PAPER else 0xFF9FB6FF.toInt()
            // çimle ve top vurgusuyla karışmasın diye yeşil-sarı aralığı turkuaza kaydır
            if (h[0] in 62f..150f) h[0] = 168f
            h[1] = clamp(h[1] * 1.25f, 0.6f, 0.85f); h[2] = 1f
            return Color.HSVToColor(h)
        }
        var x = vivid(a); var y = vivid(b)
        fun far(p: Int, q: Int) = abs(Color.red(p) - Color.red(q)) + abs(Color.green(p) - Color.green(q)) + abs(Color.blue(p) - Color.blue(q)) > 150
        if (!far(x, y)) {
            // iki soluk forma: açık olan beyaz kalsın, koyu olan kendi tonuna boyansın
            fun tint(c: FloatArray): Int { val h = FloatArray(3); Color.RGBToHSV(c[0].toInt().coerceIn(0, 255), c[1].toInt().coerceIn(0, 255), c[2].toInt().coerceIn(0, 255), h); return if (h[1] > 0.12f && (h[0] < 50f || h[0] > 185f)) Color.HSVToColor(floatArrayOf(h[0], 0.62f, 1f)) else A }
            if (a.sum() > b.sum()) { x = PAPER; y = tint(b) } else { y = PAPER; x = tint(a) }
            if (!far(x, y)) { x = A; y = B }
        }
        return intArrayOf(x, y, REF)
    }
}
