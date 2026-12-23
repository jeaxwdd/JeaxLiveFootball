package com.hakemgozu.app

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/*
 * Dünya ekseni: Z yukarı, kamera (0,0,H). Yön = (yaw, pitch); yaw saat yönünde artar (ekranda sağa), ileri = +Y.
 * Poz = 9 float: sağ, yukarı, ileri eksenleri. Görüntü koordinatı: genişliğe bölünmüş, merkez (0,0), y aşağı.
 */
const val BALL_R = 0.11f
const val BALL_D = 0.22f
const val PLAYER_H = 1.75f
const val G = 9.81
private const val DRAG = 0.012 // 0.5*rho*Cd*A/m, futbol topu

fun wrap(a: Float): Float {
    var x = a
    while (x > Math.PI) x -= (2 * Math.PI).toFloat()
    while (x < -Math.PI) x += (2 * Math.PI).toFloat()
    return x
}

fun clamp(v: Float, lo: Float, hi: Float) = max(lo, min(hi, v))

fun poseFrom(yaw: Float, pitch: Float, roll: Float, out: FloatArray) {
    val cy = cos(yaw); val sy = sin(yaw); val cp = cos(pitch); val sp = sin(pitch)
    val r0 = cy; val r1 = -sy; val r2 = 0f
    val u0 = -sy * sp; val u1 = -cy * sp; val u2 = cp
    val c = cos(roll); val s = sin(roll)
    out[0] = r0 * c + u0 * s; out[1] = r1 * c + u1 * s; out[2] = r2 * c + u2 * s
    out[3] = u0 * c - r0 * s; out[4] = u1 * c - r1 * s; out[5] = u2 * c - r2 * s
    out[6] = sy * cp; out[7] = cy * cp; out[8] = sp
}

/** Zaman damgalı kamera pozları. Yazan: sensör/analiz; okuyan: çizim. */
class PoseBuffer {
    private val n = 256
    private val t = LongArray(n)
    private val p = Array(n) { FloatArray(9) }
    private var head = 0
    private var count = 0

    @Synchronized fun clear() { count = 0 }

    @Synchronized fun add(time: Long, pose: FloatArray) {
        head = (head + 1) % n; t[head] = time; pose.copyInto(p[head]); if (count < n) count++
    }

    /** Birikmiş tüm pozları döndürür (sensörsüz modda kayma düzeltmesi). */
    @Synchronized fun shift(dYaw: Float, dPitch: Float) {
        if (dYaw == 0f && dPitch == 0f) return
        for (k in 0 until count) { val q = p[(head + n - k) % n]; poseFrom(atan2(q[6], q[7]) - dYaw, asin(clamp(q[8], -1f, 1f)) - dPitch, 0f, q) }
    }

    /** [time] anındaki poz; son örnekten sonrası için en fazla 80 ms ileri tahmin. */
    @Synchronized fun at(time: Long, out: FloatArray): Boolean {
        if (count == 0) return false
        var i = head; var k = 1
        while (k < count && t[i] > time) { i = (i + n - 1) % n; k++ }
        val a: Int; val b: Int
        if (i == head) {
            if (count < 2) { p[head].copyInto(out); return true }
            a = (head + n - 1) % n; b = head
        } else { a = i; b = (i + 1) % n }
        val span = (t[b] - t[a]).toFloat()
        if (span <= 0f) { p[b].copyInto(out); return true }
        val f = clamp((min(time, t[b] + 80_000_000L) - t[a]) / span, 0f, 1f + 80_000_000f / span)
        for (j in 0 until 9) out[j] = p[a][j] + (p[b][j] - p[a][j]) * f
        normalize(out, 0); normalize(out, 6)
        return true
    }

    private fun normalize(v: FloatArray, o: Int) {
        val l = sqrt(v[o] * v[o] + v[o + 1] * v[o + 1] + v[o + 2] * v[o + 2])
        if (l > 1e-6f) { v[o] /= l; v[o + 1] /= l; v[o + 2] /= l }
    }
}

/** Sabit ızgarasız iğne deliği kamera: poz + odak (görüntü genişliği cinsinden). */
class Cam {
    val p = FloatArray(9)
    var f = 0.8f
    var h = 1.6f
    var cx = 0f; var cy = 0f                    // kameranın sahadaki yeri; canlıda hep (0,0), demoda gezer
    var u = 0f; var v = 0f; var z = 0f          // project() çıktısı
    var yaw = 0f; var pitch = 0f                // unproject() çıktısı

    fun project(xw: Float, yw: Float, zw: Float): Boolean {
        val x = xw - cx; val y = yw - cy; val dz = zw - h
        z = x * p[6] + y * p[7] + dz * p[8]
        if (z < 0.05f) return false
        u = f * (x * p[0] + y * p[1] + dz * p[2]) / z
        v = -f * (x * p[3] + y * p[4] + dz * p[5]) / z
        return true
    }

    fun projectDir(yaw: Float, pitch: Float): Boolean {
        val c = cos(pitch)
        return project(sin(yaw) * c + cx, cos(yaw) * c + cy, sin(pitch) + h)
    }

    fun unproject(u: Float, v: Float) {
        val a = u / f; val b = -v / f
        val x = a * p[0] + b * p[3] + p[6]
        val y = a * p[1] + b * p[4] + p[7]
        val zz = a * p[2] + b * p[5] + p[8]
        yaw = atan2(x, y); pitch = asin(clamp(zz / sqrt(x * x + y * y + zz * zz), -1f, 1f))
    }

    val camYaw get() = atan2(p[6], p[7])
    val camPitch get() = asin(clamp(p[8], -1f, 1f))
}

/** Oyuncunun yatay uzaklığı: yer kesişimi (yakında iyi) ile boy tahmininin (uzakta iyi) ters-varyans ortalaması. */
fun groundDistance(feetPitch: Float, angHeight: Float, camH: Float): Float {
    val dh = clamp(PLAYER_H / max(tan(angHeight), 0.004f), 0.8f, 160f)
    val dep = -feetPitch
    if (dep < 0.006f) return dh
    val dg = min(camH / tan(dep), 200f)
    val sg = max(0.15f, dg * dg * 0.008f / camH); val sh = 0.13f * dh
    val wg = 1f / (sg * sg); val wh = 1f / (sh * sh)
    return (dg * wg + dh * wh) / (wg + wh)
}

class BallObs(val t: Double, val yaw: Float, var pitch: Float, val ang: Float)

class Trajectory(
    val t0: Double, val p: DoubleArray, val v: DoubleArray, val flight: Boolean, val rms: Double,
    /** Yere değme anı (flight) ya da topun duracağı an (yuvarlanma). */
    val tEnd: Double, val ex: Float, val ey: Float, val sigma: Float, val apex: Float, val path: FloatArray, val pathDt: Double,
) {
    fun at(t: Double, out: FloatArray) {
        val k = ((t - t0) / pathDt).coerceIn(0.0, (path.size / 3 - 1).toDouble()); val i = min(k.toInt(), path.size / 3 - 2).coerceAtLeast(0)
        val f = (k - i).toFloat()
        for (j in 0..2) out[j] = path[i * 3 + j] + (path[min(i + 1, path.size / 3 - 1) * 3 + j] - path[i * 3 + j]) * f
    }
    fun speedAt(t: Double): Float {
        val a = FloatArray(3); val b = FloatArray(3); at(t - 0.03, a); at(t + 0.03, b)
        val dt = (min(t + 0.03, t0 + pathDt * (path.size / 3 - 1)) - max(t - 0.03, t0)).coerceAtLeast(0.01)
        return (sqrt((b[0] - a[0]) * (b[0] - a[0]) + (b[1] - a[1]) * (b[1] - a[1]) + (b[2] - a[2]) * (b[2] - a[2])) / dt).toFloat()
    }
}

/**
 * Tek kameradan 3B top yörüngesi. Yerçekimi metre cinsinden bilindiği için ışınlardan ölçek de çıkar;
 * topun görünen çapı ve vuruş noktası zayıf ön bilgi olarak eklenir. Doğrusal en küçük kareler + hava direnci iterasyonu.
 */
object Ballistics {
    private const val DT = 1.0 / 60

    /** [flying]: bu parça zaten uçuş sayılıyordu; inişe geçip ufkun altına inen top yerde sanılmaz. [startDist]: vuruş anında topun yerdeki yatay uzaklığı biliniyorsa (oyuncu ayağı), yoksa 0. */
    fun fit(obs: List<BallObs>, camH: Float, startDist: Float, pxAng: Float, flying: Boolean = false): Trajectory? {
        if (obs.size < 4) return null
        val t0 = obs[0].t; val span = obs.last().t - t0
        if (span < 0.1) return null
        val ground = solve(obs, t0, camH, startDist, pxAng, false)?.takeIf { hypot(it.v[0], it.v[1]) < 45 && it.rms < max(12.0 * pxAng, 0.02) }
        val air = if (span >= 0.13) solve(obs, t0, camH, startDist, pxAng, true) else null
        val aboveHorizon = obs.count { it.pitch > 0.01f } * 2 > obs.size
        val better = air != null && air.apex > 0.45f && air.p[2] > -1.5 && hypot(air.v[0], air.v[1]) < 45 && air.v[2] < 35 &&
            (ground == null || aboveHorizon || flying && air.rms < ground.rms * 1.1 || (air.rms < ground.rms * 0.55 && ground.rms > pxAng * 1.3) ||
                // kameraya gelen şut yerde uzaklaşıyormuş gibi görünür; ama top büyüyorsa yerde değil, havada ve yakındadır
                (air.rms < max(ground.rms * 1.15, pxAng.toDouble()) && near(obs, ground, camH) > 0.4 && abs(near(obs, air, camH)) < 0.25))
        return if (better) air else ground
    }

    /** Son örneklerde topun görünen boyu, yolun verdiği uzaklığa göre ne kadar büyük (doğal log). */
    private fun near(obs: List<BallObs>, j: Trajectory, camH: Float): Double {
        val q = FloatArray(3); val k = obs.takeLast(max(3, obs.size / 3)).map { j.at(it.t, q); ln(it.ang * sqrt(q[0] * q[0] + q[1] * q[1] + (q[2] - camH) * (q[2] - camH)) / BALL_D).toDouble() }.sorted()
        return k[k.size / 2]
    }

    private fun solve(obs: List<BallObs>, t0: Double, camH: Float, startDist: Float, pxAng: Float, air: Boolean): Trajectory? {
        val n = if (air) 6 else 4
        val p = DoubleArray(3); val v = DoubleArray(3); p[2] = BALL_R.toDouble()
        val m = obs.size
        val drift = Array(m) { DoubleArray(3) }
        val depth = DoubleArray(m) { i ->
            val o = obs[i]
            if (!air && o.pitch < -0.004f) (camH - BALL_R) / sin(-o.pitch.toDouble()) else (BALL_D / max(o.ang, 0.0008f)).toDouble()
        }
        val ata = Array(n) { DoubleArray(n) }; val atb = DoubleArray(n); val row = DoubleArray(n)
        fun acc(b: Double, w: Double) {
            for (i in 0 until n) { if (row[i] == 0.0) continue; for (j in 0 until n) ata[i][j] += w * row[i] * row[j]; atb[i] += w * row[i] * b }
        }
        // bilinmeyenler: air -> px,py,pz,vx,vy,vz ; yer -> px,py,vx,vy
        fun setRow(nx: Double, ny: Double, nz: Double, tau: Double) {
            row[0] = nx; row[1] = ny
            if (air) { row[2] = nz; row[3] = nx * tau; row[4] = ny * tau; row[5] = nz * tau } else { row[2] = nx * tau; row[3] = ny * tau }
        }
        for (iter in 0 until 5) {
            for (r in ata) r.fill(0.0); atb.fill(0.0)
            for (i in 0 until m) {
                val o = obs[i]; val tau = o.t - t0
                val cp = cos(o.pitch.toDouble()); val sp = sin(o.pitch.toDouble()); val cy = cos(o.yaw.toDouble()); val sy = sin(o.yaw.toDouble())
                val d = drift[i]; val z = depth[i].coerceIn(0.5, 150.0)
                val wR = 1 / (pxAng * z).let { it * it }
                fun eq(nx: Double, ny: Double, nz: Double, rhs: Double, w: Double) {
                    setRow(nx, ny, nz, tau)
                    acc(rhs + nz * camH - nx * d[0] - ny * d[1] - nz * d[2] - if (air) 0.0 else nz * BALL_R, w)
                }
                eq(cy, -sy, 0.0, 0.0, wR)                       // ışına dik, yatay
                eq(-sy * sp, -cy * sp, cp, 0.0, wR)             // ışına dik, düşey
                // görünen çaptan derinlik: ardışık kareler bağımlı hata taşır, bu yüzden ağırlığı örnek sayısına bölünür
                val zs = BALL_D / max(o.ang, 0.0008f).toDouble(); val sz = 0.22 * zs
                eq(sy * cp, cy * cp, sp, zs, 1 / (sz * sz) / max(1.0, m / 4.0))
            }
            if (startDist > 0f) {
                val o = obs[0]; val s = 0.12 * startDist + 0.2; val cy = cos(o.yaw.toDouble()); val sy = sin(o.yaw.toDouble())
                setRow(sy, cy, 0.0, 0.0); acc(startDist.toDouble(), 1 / (s * s))
                if (air) { setRow(0.0, 0.0, 1.0, 0.0); acc(0.25, 1 / (0.35 * 0.35)) }
            }
            // zayıf düzenlileştirme: makul top hızı
            val vi = if (air) 3 else 2
            for (j in vi until n) ata[j][j] += 1 / (40.0 * 40.0)
            val x = cholSolve(ata, atb) ?: return null
            p[0] = x[0]; p[1] = x[1]
            if (air) { p[2] = x[2]; v[0] = x[3]; v[1] = x[4]; v[2] = x[5] } else { v[0] = x[2]; v[1] = x[3] }
            // hava direnci/yerçekimi kaymasını bu hızla yeniden hesapla
            val s = doubleArrayOf(0.0, 0.0, 0.0, v[0], v[1], v[2]); var t = 0.0
            for (i in 0 until m) {
                val tau = obs[i].t - t0
                while (t < tau - 1e-9) { val h = min(DT, tau - t); step(s, h, air); t += h }
                for (j in 0..2) drift[i][j] = s[j] - v[j] * tau
                val dx = p[0] + s[0]; val dy = p[1] + s[1]; val dz = p[2] + s[2] - camH
                depth[i] = sqrt(dx * dx + dy * dy + dz * dz)
            }
        }
        var e = 0.0
        for (i in 0 until m) {
            val tau = obs[i].t - t0
            val x = p[0] + v[0] * tau + drift[i][0]; val y = p[1] + v[1] * tau + drift[i][1]; val z = p[2] + v[2] * tau + drift[i][2] - camH
            val dy = wrap(atan2(x, y).toFloat() - obs[i].yaw) * cos(obs[i].pitch); val dp = atan2(z, hypot(x, y)).toFloat() - obs[i].pitch
            e += (dy * dy + dp * dp).toDouble()
        }
        val rms = sqrt(e / m)
        if (rms > 0.08) return null

        val path = ArrayList<Float>(256); val end = DoubleArray(3); var apex = 0.0
        val last = obs.last().t - t0
        fun run(pp: DoubleArray, vv: DoubleArray, rec: Boolean, out: DoubleArray) {
            val s = doubleArrayOf(pp[0], pp[1], pp[2], vv[0], vv[1], vv[2]); var t = 0.0; var k = 0
            while (true) {
                if (rec) { path.add(s[0].toFloat()); path.add(s[1].toFloat()); path.add(max(s[2], 0.0).toFloat()); apex = max(apex, s[2]) }
                if (air && t > 0.05 && s[5] < 0 && s[2] <= BALL_R) break
                if (!air && (hypot(s[3], s[4]) < 0.25 || t > last + 2.5)) break
                if (t > 8.0 || k++ > 480) break
                step(s, DT, air); t += DT
            }
            out[0] = s[0]; out[1] = s[1]; out[2] = t
        }
        run(p, v, true, end)
        if (path.size < 6) { path.addAll(path.toList()) }
        // belirsizlik: parametre kovaryansını iniş noktasına sayısal türevle taşı
        var sig = 0.4
        if (air) {
            var vsum = 0.0; val q = DoubleArray(3)
            for (j in 0 until n) {
                val e1 = DoubleArray(n); e1[j] = 1.0
                val col = cholSolve(ata, e1) ?: continue
                val sd = sqrt(abs(col[j])); val a = p.copyOf(); val b = v.copyOf()
                if (j < 3) a[j] += sd else b[j - 3] += sd
                run(a, b, false, q); val d = hypot(q[0] - end[0], q[1] - end[1]); vsum += d * d
            }
            sig = sqrt(vsum / 6)
        }
        return Trajectory(t0, p, v, air, rms, t0 + end[2], end[0].toFloat(), end[1].toFloat(), clamp(sig.toFloat(), 0.4f, 6f), apex.toFloat(), path.toFloatArray(), DT)
    }

    private fun step(s: DoubleArray, h: Double, air: Boolean) {
        val sp = sqrt(s[3] * s[3] + s[4] * s[4] + s[5] * s[5])
        val ax: Double; val ay: Double; val az: Double
        if (air) { ax = -DRAG * sp * s[3]; ay = -DRAG * sp * s[4]; az = -G - DRAG * sp * s[5] }
        else { val k = if (sp > 0.05) min(1.0, sp / h) / sp else 0.0; ax = -k * s[3]; ay = -k * s[4]; az = 0.0 } // çimde ~1 m/s² yavaşlama
        s[0] += s[3] * h + 0.5 * ax * h * h; s[1] += s[4] * h + 0.5 * ay * h * h; s[2] += s[5] * h + 0.5 * az * h * h
        s[3] += ax * h; s[4] += ay * h; s[5] += az * h
    }

    private fun cholSolve(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val n = b.size; val l = Array(n) { DoubleArray(n) }
        for (i in 0 until n) for (j in 0..i) {
            var s = a[i][j]; for (k in 0 until j) s -= l[i][k] * l[j][k]
            if (i == j) { if (s <= 1e-12) return null; l[i][i] = sqrt(s) } else l[i][j] = s / l[j][j]
        }
        val y = DoubleArray(n)
        for (i in 0 until n) { var s = b[i]; for (k in 0 until i) s -= l[i][k] * y[k]; y[i] = s / l[i][i] }
        for (i in n - 1 downTo 0) { var s = y[i]; for (k in i + 1 until n) s -= l[k][i] * y[k]; y[i] = s / l[i][i] }
        return y
    }
}

/** İniş işaretinin ekrana çıkma kararı: çok belirsiz tahmin gösterilmez, art arda birkaç hesapta aynı yerde kalmadan direk dikilmez. */
class Landing {
    private var x = 0f; private var y = 0f; private var hold = 0; private var shown = -9f; private var last: Trajectory? = null
    private fun sane(j: Trajectory) = hypot(j.ex, j.ey).let { r -> r < 70f && j.sigma < max(2.6f, 0.35f * r) }
    fun ok(j: Trajectory, time: Float): Boolean {
        if (last !== j) { last = j; if (hypot(j.ex - x, j.ey - y) < 0.6f + 0.1f * hypot(j.ex, j.ey)) hold++ else hold = 0; x = j.ex; y = j.ey }
        // bir kez dikilen direk, tek bir oynak hesapta kaybolmaz
        val ok = sane(j) && (hold >= 2 || time - shown < 0.3f); if (ok && hold >= 2) shown = time; return ok
    }
}
