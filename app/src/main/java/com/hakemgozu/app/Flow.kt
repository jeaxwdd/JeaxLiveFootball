package com.hakemgozu.app

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Yapay zekânın iki bakışı arasında oyuncuyu ve topu her kamera karesinde görüntüden izler (küçük desen eşleme).
 * Konumlar kare pikselidir; yön karşılığı o karenin pozuyla hesaplanır.
 */
class Flow {
    /** Son kareler: geç biten tespit, ait olduğu kareden bugüne sarılabilsin. */
    class Slot { var f = Frame(16, 9); val pose = FloatArray(9); var foc = 0.7f; var t = 0L }
    private val ring = Array(8) { Slot() }; private var head = 0
    /** Tespit sürerken üstüne yazılmayacak kare. */
    @Volatile var pinned: Slot? = null

    /** [x],[y]: ayak noktası (topta merkez). */
    class Ent(val id: Int, val ball: Boolean) {
        var x = 0f; var y = 0f; var up = 0f; var hp = 0f; var wp = 0f; var step = 1f
        val tpl = FloatArray(NX * NY); var ok = false; var bad = 0; var q = 0f; var con = 0f
        var yaw = 0f; var pitch = 0f; var vy = 0f; var vp = 0f; var t = 0L; var n = 0
        val ht = LongArray(12); val hy = FloatArray(12); val hp2 = FloatArray(12); var hn = 0
        fun push() { val i = hn++ % 12; ht[i] = t; hy[i] = yaw; hp2[i] = pitch }
        /** [time] anında izlenen yön; o kare izlenmediyse null. */
        fun at(time: Long): FloatArray? { for (i in 0 until min(hn, 12)) if (ht[i] == time) return floatArrayOf(hy[i], hp2[i]); return null }
    }
    val players = HashMap<Int, Ent>()
    var ball: Ent? = null
    private val cam = Cam(); private val smp = FloatArray(NX * NY)

    /** Kare belleğini bırak (~30 MB). */
    fun free() { reset(); for (s in ring) s.f = Frame(16, 9) }
    fun reset() { players.clear(); ball = null; for (s in ring) s.t = 0L }
    fun shift(dPitch: Float) { for (e in players.values + listOfNotNull(ball)) { e.pitch += dPitch; for (i in e.hp2.indices) e.hp2[i] += dPitch }; for (s in ring) if (s.t != 0L) shiftPose(s.pose, 0f, -dPitch) }

    /** Yazılacak bir sonraki yuva. */
    fun next(w: Int, h: Int): Slot { var i = (head + 1) % ring.size; if (ring[i] === pinned) i = (i + 1) % ring.size; val s = ring[i]; s.t = 0L; if (s.f.w != w || s.f.h != h) s.f = Frame(w, h); if (w != lw || h != lh) { lw = w; lh = h; players.clear(); ball = null }; return s }
    private var lw = 0; private var lh = 0
    val latest get() = ring[head]
    private fun from(t: Long) = ring.filter { it.t >= t && it.t != 0L }.sortedBy { it.t }

    private fun use(s: Slot) { s.pose.copyInto(cam.p); cam.f = s.foc }

    /** Yeni kareye bütün izleri taşı. */
    fun step(s: Slot) { head = ring.indexOf(s).coerceAtLeast(0); for (e in players.values) advance(e, s); ball?.let { advance(it, s) } }

    private fun advance(e: Ent, s: Slot) {
        if (s.t <= e.t) return
        use(s); val f = s.f; val w = f.w; val dt = min((s.t - e.t) / 1e9f, 0.3f)
        val py = e.yaw + e.vy * dt; val pp = e.pitch + e.vp * dt
        e.t = s.t
        if (!cam.projectDir(py, pp)) { e.ok = false; e.bad++; return }
        val gx = cam.u * w + w / 2f; val gy = cam.v * w + f.h / 2f - e.up
        val near = search(e, f, gx, gy)
        e.q = near
        val floor = if (e.ball) 0.62f else 0.5f
        if (near < floor || sx < 2 || sy < 2 || sx > w - 3 || sy > f.h - 3) { e.ok = false; if (++e.bad > 8) return; e.yaw = wrap(py); e.pitch = pp; e.vy *= 0.9f; e.vp *= 0.9f; e.push(); return }
        e.ok = true; e.bad = 0; e.x = sx; e.y = sy + e.up
        cam.unproject((e.x - w / 2f) / w, (e.y - f.h / 2f) / w)
        // top ani yön değiştirir, oyuncu değiştirmez: hız süzgeci buna göre
        val k = min(1f, if (e.ball) 0.55f else dt / 0.13f + (if (e.n < 4) 0.3f else 0f))
        if (dt > 0.004f) { val ry = wrap(cam.yaw - e.yaw) / dt; val rp = (cam.pitch - e.pitch) / dt; if (e.n == 0) { e.vy = ry; e.vp = rp } else { e.vy += k * (ry - e.vy); e.vp += k * (rp - e.vp) } }
        e.vy = clamp(e.vy, -4f, 4f); e.vp = clamp(e.vp, -4f, 4f)
        e.yaw = cam.yaw; e.pitch = cam.pitch; e.n++; e.push()
    }

    private var sx = 0f; private var sy = 0f
    /** Sıfır ortalamalı normalleştirilmiş çapraz ilinti; kaba tarama + ince arama + alt piksel. */
    private fun search(e: Ent, f: Frame, cx: Float, cy: Float): Float {
        val r = if (e.ball) 9 else 7; val st = max(1f, if (e.ball) max(1.5f, e.step) else e.step); var best = -2f; var bx = 0f; var by = 0f; var bs = -2f
        for (j in -r..r) for (i in -r..r) {
            val c = ncc(e, f, cx + i * st, cy + j * st); val s = c - 0.22f * (i * i + j * j) / (r * r).toFloat()
            if (s > bs) { bs = s; best = c; bx = cx + i * st; by = cy + j * st }
        }
        if (best < 0.3f) { sx = bx; sy = by; return best }
        var h = st / 2
        while (h > 0.4f) {
            val ox = bx; val oy = by
            for (j in -1..1) for (i in -1..1) if (i != 0 || j != 0) { val c = ncc(e, f, ox + i * h, oy + j * h); if (c > best) { best = c; bx = ox + i * h; by = oy + j * h } }
            h /= 2
        }
        fun sub(a: Float, b: Float, c: Float): Float { val d = a - 2 * b + c; return if (d < -1e-5f) clamp(0.5f * (a - c) / d, -0.5f, 0.5f) else 0f }
        val q = max(1f, h * 2)
        val dx = sub(ncc(e, f, bx - q, by), best, ncc(e, f, bx + q, by)) * q; val dy = sub(ncc(e, f, bx, by - q), best, ncc(e, f, bx, by + q)) * q
        sx = bx + dx; sy = by + dy; return best
    }

    /**
     * Tek başına hareket eden küçük leke (havadaki, uzaktaki top): iki önceki kareyle fark, kamera dönüşü düşülerek. [skip]: bakılmayacak (x,y,yarı en,yarı boy) kutular.
     * Yalnız nereye yakından bakılacağını söyler; top olup olmadığına yapay zekâ karar verir. Sonuç: kare pikseli.
     */
    fun mover(s: Slot, skip: List<FloatArray>): FloatArray? {
        val old = ring.filter { it !== s && it.t != 0L && it.t < s.t && it.f.w == s.f.w }.sortedByDescending { it.t }
        val p1 = old.firstOrNull { s.t - it.t > 25_000_000L } ?: return null; val p2 = old.firstOrNull { s.t - it.t > 58_000_000L } ?: return null; if (s.t - p2.t > 250_000_000L) return null
        val w = s.f.w; val h = s.f.h; val nx = w / CELL; val ny = h / CELL; val sum = IntArray((nx + 1) * (ny + 1)); val a = warp(s, p1) ?: return null; val b = warp(s, p2) ?: return null
        for (j in 0 until ny) { var row = 0
            for (i in 0 until nx) { var c = 0
                for (v in 2 until CELL step 4) for (u in 2 until CELL step 4) {
                    val x = i * CELL + u; val y = j * CELL + v; val g = lum(s.f.px[y * w + x])
                    fun d(p: Slot, m: FloatArray): Float {
                        val xx = (m[0] + m[1] * x + m[2] * y).roundToInt(); val yy = (m[3] + m[4] * x + m[5] * y).roundToInt(); if (xx < 2 || yy < 2 || xx >= w - 2 || yy >= h - 2) return 0f
                        val f = p.f.px; val k = yy * w + xx; val e = abs(g - lum(f[k])); if (e <= 72f) return e
                        // duran ışığın ve çizginin kenarı, dönüş bir iki piksel şaşsa da hareket sayılmaz
                        return min(e, min(min(abs(g - lum(f[k - 2])), abs(g - lum(f[k + 2]))), min(abs(g - lum(f[k - 2 * w])), abs(g - lum(f[k + 2 * w])))))
                    }
                    val q = d(p1, a); if (q > 72f) { val z = min(q, d(p2, b)) - 72f; if (z > 0) c += (1.8f * min(z, 200f)).toInt() }
                }
                row += c; sum[(j + 1) * (nx + 1) + i + 1] = sum[j * (nx + 1) + i + 1] + row }
        }
        fun box(x0: Int, y0: Int, x1: Int, y1: Int): Int { val l = max(x0, 0); val t = max(y0, 0); val r = min(x1, nx); val e = min(y1, ny); return sum[e * (nx + 1) + r] - sum[t * (nx + 1) + r] - sum[e * (nx + 1) + l] + sum[t * (nx + 1) + l] }
        var best = 260f; var out: FloatArray? = null
        for (j in 0 until ny) for (i in 0 until nx) {
            val c = box(i - 1, j - 1, i + 2, j + 2); if (1.5f * c <= best) continue
            // çevresi de oynuyorsa top değil: kol, bacak, yaprak, kayan görüntü
            val v = c - 1.5f * (box(i - 4, j - 4, i + 5, j + 5) - c) + 0.5f * box(i, j, i + 1, j + 1); if (v <= best) continue
            val x = (i + 0.5f) * CELL; val y = (j + 0.5f) * CELL; if (skip.any { abs(x - it[0]) < it[2] && abs(y - it[1]) < it[3] }) continue
            best = v; out = floatArrayOf(x, y)
        }
        return out
    }
    /** [s] pikselinin [p] karesindeki yeri: x' = m0 + m1 x + m2 y. */
    private fun warp(s: Slot, p: Slot): FloatArray? {
        val w = s.f.w; val h = s.f.h; val o = FloatArray(6); val cam = Cam(); val r = FloatArray(6)
        for ((k, q) in arrayOf(floatArrayOf(0.2f * w, 0.2f * h), floatArrayOf(0.8f * w, 0.2f * h), floatArrayOf(0.2f * w, 0.8f * h)).withIndex()) {
            s.pose.copyInto(cam.p); cam.f = s.foc; cam.unproject((q[0] - w / 2f) / w, (q[1] - h / 2f) / w); val y = cam.yaw; val e = cam.pitch
            p.pose.copyInto(cam.p); cam.f = p.foc; if (!cam.projectDir(y, e)) return null; o[k * 2] = cam.u * w + w / 2f; o[k * 2 + 1] = cam.v * w + h / 2f
        }
        for (c in 0..1) { r[c * 3 + 1] = (o[2 + c] - o[c]) / (0.6f * w); r[c * 3 + 2] = (o[4 + c] - o[c]) / (0.6f * h); r[c * 3] = o[c] - 0.2f * w * r[c * 3 + 1] - 0.2f * h * r[c * 3 + 2] }
        return r
    }

    private fun lum(p: Int) = ((p and 255) + 2 * (p shr 8 and 255) + (p shr 16 and 255)).toFloat()

    private fun sample(f: Frame, cx: Float, cy: Float, st: Float, o: FloatArray): Float {
        val w = f.w; val h = f.h; val px = f.px; var m = 0f; var k = 0
        for (j in 0 until NY) {
            val y = (cy + (j - (NY - 1) / 2f) * st).roundToInt(); val row = min(max(y, 0), h - 1) * w
            for (i in 0 until NX) { val x = (cx + (i - (NX - 1) / 2f) * st).roundToInt(); val g = lum(px[row + min(max(x, 0), w - 1)]); o[k++] = g; m += g }
        }
        m /= k; var v = 0f; for (i in 0 until k) { o[i] -= m; v += o[i] * o[i] }
        return sqrt(v)
    }

    private fun ncc(e: Ent, f: Frame, cx: Float, cy: Float): Float {
        val n = sample(f, cx, cy, e.step, smp); if (n < 40f || e.ball && n < 0.4f * e.con) return -1f   // boş çim, topun soluk bir kopyası gibi eşleşebiliyor
        var s = 0f; for (i in smp.indices) s += smp[i] * e.tpl[i]
        return s / n
    }

    private fun cut(e: Ent, f: Frame) {
        // oyuncuda gövde (bacaklar sallanır, desen bozulur), topta top + ince çevre
        e.up = if (e.ball) 0f else 0.64f * e.hp
        e.step = if (e.ball) max(1f, max(e.hp, 5f) * 1.7f / NY) else max(0.8f, 0.62f * e.hp / NY)
        val n = max(sample(f, e.x, e.y - e.up, e.step, e.tpl), 1e-3f); e.con = n; for (i in e.tpl.indices) e.tpl[i] /= n
    }

    private fun place(e: Ent, s: Slot, yaw: Float, pitch: Float, ha: Float, wa: Float): Boolean {
        use(s); if (!cam.projectDir(yaw, pitch)) return false
        val w = s.f.w; e.x = cam.u * w + w / 2f; e.y = cam.v * w + s.f.h / 2f; e.hp = ha * w * s.foc; e.wp = wa * w * s.foc
        if (e.x < 2 || e.x > w - 3 || e.y - 0.6f * e.hp < 2 || e.y > s.f.h + 0.4f * e.hp) return false
        e.yaw = yaw; e.pitch = pitch; e.t = s.t; e.ok = true; e.bad = 0; cut(e, s.f); return true
    }

    /** [t] karesindeki ölçümden yeni iz başlat ve bugüne kadar sar; geçilen her kare [each] ile bildirilir. */
    fun seed(id: Int, isBall: Boolean, t: Long, yaw: Float, pitch: Float, vy: Float, vp: Float, ha: Float, wa: Float, each: ((Ent) -> Unit)? = null): Ent? {
        val fr = from(t); val s0 = fr.firstOrNull() ?: return null
        val e = Ent(id, isBall); if (!place(e, s0, yaw, pitch, ha, wa)) return null
        e.vy = vy; e.vp = vp; e.push(); if (isBall) ball = e else players[id] = e
        for (i in 1 until fr.size) { advance(e, fr[i]); each?.invoke(e) }
        return e
    }

    /** Tespitle doğrulanan izi düzelt ve deseni güncel kareden yenile. */
    fun refresh(e: Ent, yaw: Float, pitch: Float, ha: Float, wa: Float) {
        val s = latest; if (s.t == 0L || e.t != s.t) return
        val dy = wrap(yaw - e.yaw); val dp = pitch - e.pitch; val y0 = e.yaw; val p0 = e.pitch
        if (place(e, s, yaw, pitch, ha, wa)) for (i in e.hy.indices) { e.hy[i] += dy; e.hp2[i] += dp } else { e.yaw = y0; e.pitch = p0 }
    }
    companion object { const val NX = 9; const val NY = 11; private const val CELL = 12 }
}

fun shiftPose(q: FloatArray, dYaw: Float, dPitch: Float) = poseFrom(kotlin.math.atan2(q[6], q[7]) - dYaw, kotlin.math.asin(clamp(q[8], -1f, 1f)) - dPitch, 0f, q)

/** Seyrek tespit ile kare kare takibi birleştirir. Kare ve tespit ayrı iş parçacıklarından gelir. */
class Fusion(val tracker: Tracker, val flow: Flow = Flow()) {
    private var ballMiss = 0; private var rival = 0; private val fakes = ArrayList<Triple<Float, Float, Long>>()

    @Synchronized fun reset() { flow.reset(); ballMiss = 0; fakes.clear() }
    @Synchronized fun shift(dPitch: Float) { tracker.shift(dPitch); flow.shift(dPitch) }
    @Synchronized fun cut() { tracker.cut(); fakes.clear(); flow.players.clear(); flow.ball = null }

    /** Her kamera karesinde: izleri taşı, topu ölç, sahneyi yayınla. */
    @Synchronized fun frame(s: Flow.Slot, t: Long): Scene {
        s.t = t; val px = 1 / (s.f.w * s.foc); flow.step(s); tracker.follow(s.t, flow)
        val e = flow.ball
        if (e != null && e.ok) tracker.ballSeen(s.t, e.yaw, e.pitch, e.hp * px, e.wp * px, px) else tracker.balls(s.t, emptyList(), px)
        if (!tracker.ballKnown || e != null && e.bad > 6) flow.ball = null
        return tracker.publish(s.t)
    }

    /** Yapay zekâ sonucu; [t] geçmişteki bir karedir. [looked]: topun beklendiği yere bakıldı mı. */
    @Synchronized fun detected(t: Long, obs: List<Obs>, px: Float, looked: Boolean, covers: (Float, Float, Float) -> Boolean): Scene {
        tracker.detect(t, obs, px, flow, covers)
        val e = flow.ball; val all = obs.filter { it.ball }
        val a = e?.takeIf { it.ok }?.at(t)
        // gerçek top başka yerde izlenirken görülen "top" sahtedir (çizgi, direk, ışık): yeri hatırlanır, top kaybolunca ona atlanmaz
        fakes.removeAll { t - it.third > 5_000_000_000L }
        val still0 = e != null && hyp(e.vy, e.vp) < 0.06f   // duran iz kendisi sahte olabilir: ona bakarak başkası elenmez
        if (a != null && !still0 && all.any { hyp(wrap(it.yaw - a[0]), it.pitch - a[1]) < 5 * px + it.ha }) for (o in all) if (o.score < 0.45f && hyp(wrap(o.yaw - a[0]), o.pitch - a[1]) > 12 * px + 4 * o.ha) { fakes.removeAll { hyp(wrap(it.first - o.yaw), it.second - o.pitch) < 6 * px + o.ha }; fakes.add(Triple(o.yaw, o.pitch, t)) }
        val b = all.filter { o -> a != null && hyp(wrap(o.yaw - a[0]), o.pitch - a[1]) < 5 * px + 1.3f * max(o.ha, e.hp * px) ||
            (o.score > 0.55f || fakes.none { hyp(wrap(it.first - o.yaw), it.second - o.pitch) < 6 * px + o.ha }) &&
            // el, diz ve baş topa benzer: gövdenin üstündeki aday ancak çok netse kabul
            (o.score > 0.6f || obs.none { m -> !m.ball && abs(wrap(o.yaw - m.yaw)) < 0.6f * m.wa && o.pitch - m.pitch in 0.24f * m.ha..1.05f * m.ha }) }
        if (e != null && a != null) {
            val near = b.filter { hyp(wrap(it.yaw - a[0]), it.pitch - a[1]) < 5 * px + 1.3f * max(it.ha, e.hp * px) }.maxByOrNull { it.score }
            val best = b.maxByOrNull { it.score }
            // duran soluk iz sürerken başka yerde daha net bir top iki kez görülürse asıl top odur
            if (best != null && best !== near && best.score > (if (still0) 0.3f else 0.5f) && best.score > 1.2f * (near?.score ?: 0f)) rival++ else if (near != null) rival = 0
            if (rival >= 2) { rival = 0; ballMiss = 0; tracker.forgetBall(); flow.ball = null; start(t, listOf(best!!), px); if (!tracker.ballKnown) start(t, listOf(best), px) }
            else if (near != null) { ballMiss = 0; flow.refresh(e, wrap(e.yaw + 0.6f * wrap(near.yaw - a[0])), e.pitch + 0.6f * (near.pitch - a[1]), near.ha, near.wa) }
            else {
                if (looked) ballMiss++
                // iz çizgiye ya da ayakkabıya takılmış olabilir: duran iz çabuk, hızlı giden iz geç bırakılır
                val still = hyp(e.vy, e.vp) < 0.05f
                if (best != null && (best.score > 0.45f || best.score > 0.4f && ballMiss >= 2) || ballMiss > if (still) 6 else 12) { tracker.forgetBall(); flow.ball = null; ballMiss = 0; if (best != null) start(t, listOf(best), px) }
            }
        } else if (b.isNotEmpty() && !start(t, b, px) && tracker.ballKnown && (e == null || e.bad >= 2)) {
            // izi kopan top beklenen yerde değil ama başka yerde açıkça görülüyor
            val best = b.maxByOrNull { it.score }!!; if (best.score > 0.35f) { tracker.forgetBall(); flow.ball = null; start(t, listOf(best), px) }
        }
        val s = flow.latest; return tracker.publish(if (s.t != 0L) s.t else t)
    }

    private val duds = ArrayList<Pair<FloatArray, Long>>()
    /** Kayıp top için bakılacak piksel: oyuncuların dışında, tek başına hareket eden leke. Az önce bakılıp boş çıkan yer atlanır. */
    fun hint(s: Flow.Slot, cam: Cam): FloatArray? {
        val w = s.f.w; duds.removeAll { s.t - it.second !in 0L..700_000_000L }
        fun at(y: Float, p: Float, hw: Float, hh: Float) = if (cam.projectDir(y, p)) floatArrayOf(cam.u * w + w / 2f, cam.v * w + s.f.h / 2f, hw, hh) else null
        val k = w * cam.f; val m = flow.mover(s, tracker.bodies().mapNotNull { at(it[0], it[1] + it[2] / 2, it[3] * k * 0.6f + 8, it[2] * k * 0.55f + 4) } + duds.mapNotNull { at(it.first[0], it.first[1], 24f, 24f) }) ?: return null
        cam.unproject((m[0] - w / 2f) / w, (m[1] - s.f.h / 2f) / w); duds.add(Pair(floatArrayOf(cam.yaw, cam.pitch), s.t)); return m
    }

    private fun start(t: Long, b: List<Obs>, px: Float): Boolean {
        tracker.balls(t, b, px); if (!tracker.ballKnown) return false
        val s = tracker.ballState(); if (b.none { hyp(wrap(it.yaw - s[0]), it.pitch - s[1]) < 6 * px + max(it.ha, it.wa) }) return false
        ballMiss = 0
        flow.seed(0, true, t, s[0], s[1], s[2], s[3], s[4], s[4]) { e -> if (e.ok) tracker.ballSeen(e.t, e.yaw, e.pitch, s[4], s[4], px) }
        return true
    }
    private fun hyp(a: Float, b: Float) = sqrt(a * a + b * b)
}
