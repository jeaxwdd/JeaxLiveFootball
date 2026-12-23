package com.hakemgozu.app

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import java.util.Random
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Demo maçı: 11'e 11, gol, kaleci, korner, taç ve süre kuralları olan küçük benzetim. İzlenir ya da kırmızı takımla oynanır.
 * Koordinatlar metre; saha merkezi (0, OY). Takım 0 +x yönüne hücum eder.
 */
class Sim(seed: Long = System.nanoTime()) {
    private val rnd = Random(seed)
    private val x = FloatArray(N); private val y = FloatArray(N); private val vx = FloatArray(N); private val vy = FloatArray(N)
    private val ph = FloatArray(N); private val face = FloatArray(N); private val run = FloatArray(N); private val top = FloatArray(N)
    private val b = FloatArray(6)                       // top: x y z vx vy vz
    private var spin = 0f; private var owner = 9; private var hold = 1.2f; private var immune = 0f; private var kicker = -1; private var lastOwner = 9; private var held = 0f
    private var aim = -1; private var ax = 0f; private var ay = 0f; private var shotLive = false
    var time = 0f; private set
    /** Sabit kenar kamerası (testler ve ilk kare). */
    var yaw = 0f; private set
    var pitch = -0.05f; private set
    /** Gerçek iniş noktası: x, y, kalan süre; havada değilse null. */
    var truth: FloatArray? = null; private set

    // maç
    val goals = intArrayOf(0, 0); val passes = intArrayOf(0, 0); val shots = intArrayOf(0, 0); private val poss = floatArrayOf(0f, 0f)
    /** Bir devrenin gerçek süresi (sn); 0 = süresiz. */
    var halfLen = 0f
    var clock = 0f; private set
    var half = 1; private set
    var over = false; private set
    private var dead = 0f; private var taker = -1; private var kickoff = false
    var onEvent: (Event) -> Unit = {}

    // kamera
    var camMode = 1; val cam = Cam(); private var camReady = false; private var tx = 0f; private var ty = 0f; private var tz = 0f; private var dirA = 1.57f

    init { for (i in 0 until N) { val h = home(i); x[i] = h[0]; y[i] = h[1]; ph[i] = rnd.nextFloat() * 6 }; b[2] = BALL_R; b[0] = x[owner]; b[1] = y[owner] }

    private fun team(i: Int) = if (i < 11) 0 else if (i < 22) 1 else 2
    private fun sgn(t: Int) = if (t == 0) 1f else -1f
    private fun ev(t: Ev, team: Int, v: Float = 0f, from: Int = -1, to: Int = -1) = onEvent(Event(t, team, v, from + 1, to + 1))

    private fun home(i: Int): FloatArray {
        val bx = b[0]; val by = b[1] - OY
        if (i == 22) return floatArrayOf(bx * 0.8f - 9f, by * 0.7f + 8f + OY)
        val k = i % 11; val s = if (i < 11) 1f else -1f
        if (k == 0) return floatArrayOf(-50.6f * s, clamp(by * 0.16f, -2.8f, 2.8f) + OY)
        // topa sahip takım ileri çıkar, diğeri kapanır
        val push = if (kickoff) 0f else if (owner in 0..21) (if (team(owner) == team(i)) 15f else -4f) * s else 0f
        var hx = HX[k] * s + (if (kickoff) 0f else bx * 0.42f) + push; val hy = HY[k] * s + if (kickoff) 0f else by * 0.42f
        if (kickoff) hx = if (s > 0) min(hx, -1.5f) else max(hx, 1.5f)
        val w = 2.6f
        return floatArrayOf((hx + w * sin(time * 0.31f + i * 1.7f)).coerceIn(-50f, 50f), (hy + w * cos(time * 0.27f + i * 2.3f)).coerceIn(-33.5f, 33.5f) + OY)
    }

    private fun foe(i: Int, px: Float, py: Float): Float { var d = 99f; for (j in 0 until 22) if (team(j) != team(i)) d = min(d, hypot(x[j] - px, y[j] - py)); return d }
    private val near = IntArray(2)

    fun step(dt: Float) {
        time += dt; immune -= dt; held += dt
        if (!over && dead <= 0f) clock += dt
        if (halfLen > 0f && clock >= halfLen && !over && b[2] < 1.5f && !shotLive) {
            if (half == 1) { half = 2; clock = 0f; ev(Ev.HALF, -1); center(1) } else { over = true; owner = -1; b[3] = 0f; b[4] = 0f; ev(Ev.END, -1) }
        }
        for (t in 0..1) { var best = 999f; for (i in t * 11 + 1 until t * 11 + 11) { val d = hypot(x[i] - goalX(), y[i] - goalY()) - if (i == near[t]) 0.8f else 0f; if (d < best) { best = d; near[t] = i } } }
        if (dead > 0f) { dead -= dt; if (dead <= 0f) restart() }
        for (i in 0 until N) {
            var gx: Float; var gy: Float; var vm = 4.6f; val t = team(i)
            if (over) { gx = x[i]; gy = y[i]; vm = 1f }
            else if (i == taker && dead > 0f) { gx = b[0]; gy = b[1]; vm = 8f }
            else if (i == owner) {
                val s = sgn(t); val g = hypot(52f * s - x[i], OY - y[i]); val f = foe(i, x[i] + 3 * s, y[i])
                gx = x[i] + 6 * s; gy = y[i] + (OY - y[i]) * (if (g < 30f) 0.25f else 0.02f) + if (f < 3.5f) 5f * sin(time * 0.9f + i) else 2f * sin(time + i)
                if (i % 11 == 0) { gx = x[i]; gy = y[i] }; vm = 5.9f; if (g < 21f && i % 11 != 0) hold = min(hold, 0.12f)
            }
            else if (i % 11 == 0 && i < 22) {
                val h = home(i); gx = h[0]; gy = h[1]; vm = 4f; val s = -sgn(t)
                if (owner < 0 && b[3] * s > 5f) { val tau = (52f * s - b[0]) / b[3]; if (tau in 0f..2.2f) { gy = OY + clamp(b[1] + b[4] * tau - OY, -3.6f, 3.6f); vm = 3.2f } }
                else if (owner < 0 && dead <= 0f && hypot(b[0] - x[i], b[1] - y[i]) < 9f && abs(b[0]) > 38f) { gx = goalX(); gy = goalY(); vm = 6.5f }
            }
            else if (owner < 0 && dead <= 0f && (i == aim || i == near[0] || i == near[1])) { gx = goalX(); gy = goalY(); vm = 7.4f + (i % 5) * 0.3f }
            else if (owner >= 0 && t < 2 && t != team(owner) && i == near[t]) { gx = x[owner] + sgn(team(owner)) * 0.7f; gy = y[owner]; vm = 5.66f }
            else { val h = home(i); gx = h[0]; gy = h[1]; vm = if (dead > 0f || kickoff) 7f else if (i % 11 == 8 || i % 11 == 10) 6.6f else 5.2f }
            val dx = gx - x[i]; val dy = gy - y[i]; val d = hypot(dx, dy); val sp = min(vm, d * 1.6f); val a = min(1f, dt * 3.4f)
            if (d > 0.05f) { vx[i] += (dx / d * sp - vx[i]) * a; vy[i] += (dy / d * sp - vy[i]) * a } else { vx[i] -= vx[i] * a; vy[i] -= vy[i] * a }
            for (j in 0 until N) if (j != i) { val ex = x[i] - x[j]; val ey = y[i] - y[j]; val e = hypot(ex, ey); if (e in 0.01f..0.9f) { x[i] += ex / e * dt * 1.6f; y[i] += ey / e * dt * 1.6f } }
            x[i] = (x[i] + vx[i] * dt).coerceIn(-55f, 55f); y[i] = (y[i] + vy[i] * dt).coerceIn(OY - 36.5f, OY + 36.5f)
            val s = hypot(vx[i], vy[i]); ph[i] += dt * (2.2f + s * 1.75f); if (s > 0.7f) run[i] += s * dt; top[i] = max(top[i], s)
            val f = if (s > 0.6f) atan2(vx[i], vy[i]) else atan2(b[0] - x[i], b[1] - y[i]); face[i] = wrap(face[i] + wrap(f - face[i]) * min(1f, dt * 9))
        }
        if (dead > 0f || over) { b[2] = max(BALL_R, b[2] - dt * 3); truth = null }
        else if (owner >= 0) {
            val o = owner; val r = 0.55f + 0.12f * sin(ph[o]); poss[team(o)] += dt
            b[0] += (x[o] + sin(face[o]) * r - b[0]) * min(1f, dt * 14); b[1] += (y[o] + cos(face[o]) * r - b[1]) * min(1f, dt * 14); b[2] = BALL_R
            spin += dt * hypot(vx[o], vy[o]) / BALL_R; hold -= dt; truth = null
            // baskı altında daha çabuk pas
            if (foe(o, x[o], y[o]) < 2f) hold -= dt * 1.2f
            if (hold <= 0 && time > 1f) kick()
            else {
                // top kapma
                if (held > 0.7f && o % 11 != 0) for (i in 0 until 22) if (team(i) != team(o) && hypot(x[i] - b[0], y[i] - b[1]) < 0.95f) {
                    if (rnd.nextFloat() < 0.38f * dt) { take(i); break }
                }
                if (owner >= 0 && (abs(b[0]) > 52.7f || abs(b[1] - OY) > 34.2f)) out()
            }
        } else fly(dt)
        val by = atan2(b[0], b[1]); yaw += wrap(by - yaw) * min(1f, dt * 2.4f)
        pitch += (clamp(-0.075f + 0.012f * b[2], -0.12f, 0.12f) - pitch) * min(1f, dt * 1.6f)
    }

    private fun goalX() = if (owner < 0 && b[2] > 0.3f) ax else b[0] + b[3] * 0.35f
    private fun goalY() = if (owner < 0 && b[2] > 0.3f) ay else b[1] + b[4] * 0.35f

    private fun take(i: Int) {
        val p = lastOwner; owner = i; lastOwner = i; held = 0f; aim = -1; shotLive = false; b[3] = 0f; b[4] = 0f; b[5] = 0f; kickoff = false
        hold = 0.6f + rnd.nextFloat() * 1.6f
        if (p >= 0 && p != i) { if (team(p) == team(i)) { passes[team(i)]++; ev(Ev.PASS, team(i), 0f, p, i) } else ev(Ev.STEAL, team(i), 0f, p, i) }
    }

    private fun kick() {
        val o = owner; val t = team(o); val s = sgn(t); val g = hypot(52.5f * s - x[o], OY - y[o])
        if (o % 11 != 0 && (g < 19f || g < 31f && rnd.nextFloat() < 0.6f)) {
            val far = if (y[if (t == 0) 11 else 0] > OY) -2.5f else 2.5f; val e = (0.6f + g * 0.075f) * rnd.nextGaussian().toFloat(); val v = 20f + rnd.nextFloat() * 8
            strike(o, 53f * s, OY + far + e, v, (0.3f + rnd.nextFloat() * 1.9f) / g * v + 9.81f * g / v / 2 * 0.85f); return
        }
        val m = (0 until 22).filter { team(it) == t && it != o && it % 11 != 0 && hypot(x[it] - x[o], y[it] - y[o]) in 7f..46f }
        val to = m.maxByOrNull { s * (x[it] - x[o]) * 0.95f + min(foe(it, x[it], y[it]), 9f) * 2.2f + rnd.nextFloat() * 20f }
        if (to == null) { hold = 0.5f; return }
        val d = hypot(x[to] - x[o], y[to] - y[o]); launch(o, to, d > 21f || rnd.nextFloat() < 0.3f)
    }

    private fun launch(o: Int, to: Int, lob: Boolean) {
        val lead = if (lob) 1.1f else 0.7f; val er = 0.09f * hypot(x[to] - x[o], y[to] - y[o]); val px = x[to] + vx[to] * lead + er * rnd.nextGaussian().toFloat(); val py = y[to] + vy[to] * lead + er * rnd.nextGaussian().toFloat()
        val dx = px - b[0]; val dy = py - b[1]; val d = max(hypot(dx, dy), 1f); aim = to
        if (lob) {
            val a = 0.5f + rnd.nextFloat() * 0.34f; var lo = 6f; var hi = 42f
            repeat(18) { val v = (lo + hi) / 2; if (range(v, a) < d) lo = v else hi = v }
            b[3] = dx / d * lo * cos(a); b[4] = dy / d * lo * cos(a); b[5] = lo * sin(a)
        } else { val v = sqrt(2 * d + 36f); b[3] = dx / d * v; b[4] = dy / d * v; b[5] = 0f }
        free(o, px, py)
    }
    private var beaten = false   // kaleci bu şuta yetişemez
    private fun strike(o: Int, px: Float, py: Float, v: Float, up: Float) {
        val dx = px - b[0]; val dy = py - b[1]; val d = max(hypot(dx, dy), 1f); b[3] = dx / d * v; b[4] = dy / d * v; b[5] = clamp(up, 0.5f, 11f); aim = -1; shots[team(o)]++; shotLive = true; beaten = rnd.nextFloat() < 0.6f
        free(o, px, py); ev(Ev.SHOT, team(o), hypot(v, b[5]) * 3.6f, o)
    }
    private fun free(o: Int, px: Float, py: Float) { ax = px; ay = py; owner = -1; kicker = o; immune = 0.3f; hold = 0.7f; kickoff = false }

    private fun range(v: Float, a: Float): Float { val s = floatArrayOf(0f, 0f, BALL_R, v * cos(a), 0f, v * sin(a)); var n = 0; while (s[2] >= BALL_R && n++ < 600) air(s, 1 / 60f); return s[0] }
    private fun air(s: FloatArray, h: Float) {
        val sp = sqrt(s[3] * s[3] + s[4] * s[4] + s[5] * s[5]); val k = 0.0125f * sp
        s[3] -= k * s[3] * h; s[4] -= k * s[4] * h; s[5] -= (9.81f + k * s[5]) * h
        s[0] += s[3] * h; s[1] += s[4] * h; s[2] += s[5] * h
    }

    private fun fly(dt: Float) {
        val x0 = b[0]
        if (b[2] > BALL_R + 0.01f || b[5] > 0.5f) {
            air(b, dt)
            if (b[2] < BALL_R) { b[2] = BALL_R; if (b[5] < -1.6f) { ev(Ev.LAND, -1); b[5] *= -0.52f; b[3] *= 0.7f; b[4] *= 0.7f } else b[5] = 0f }
        } else { val v = hypot(b[3], b[4]); val k = if (v > 0.05f) max(0f, 1 - 1.1f * dt / v) else 0f; b[3] *= k; b[4] *= k; b[0] += b[3] * dt; b[1] += b[4] * dt; b[2] = BALL_R }
        spin += dt * hypot(b[3], b[4]) / BALL_R
        if (b[2] > 0.4f || b[5] > 1f) { val s = b.copyOf(); var n = 0; while (s[2] >= BALL_R && n < 480) { air(s, 1 / 60f); n++ }; truth = floatArrayOf(s[0], s[1], n / 60f); if (!shotLive) { ax = s[0]; ay = s[1] } } else truth = null
        // kaleci
        if (dead <= 0f) for (k in intArrayOf(0, 11)) if (k != kicker && !(beaten && shotLive) && hypot(x[k] - b[0], y[k] - b[1]) < (if (b[2] > 2.5f) 0f else if (hypot(b[3], b[4]) > 14f) 0.8f else 1.2f)) {
            val sp = hypot(b[3], b[4]); val fromFoe = kicker >= 0 && team(kicker) != team(k)
            if (sp > 16f && fromFoe && rnd.nextFloat() < 0.35f) { if (immune < 0f) { b[3] *= -0.25f; b[4] = (if (b[4] >= 0) 1 else -1) * (4f + rnd.nextFloat() * 5); b[5] = 2.5f; immune = 0.4f; kicker = k; shotLive = false; ev(Ev.SAVE, team(k), 0f, k) } }
            else { val was = shotLive && fromFoe; take(k); hold = 1.4f; if (was) ev(Ev.SAVE, team(k), 0f, k) }
            return
        }
        // direk, gol, aut
        if (abs(b[0]) > 52.5f && abs(x0) <= 52.5f) {
            val w = abs(b[1] - OY); val s = if (b[0] > 0) 1f else -1f
            if (b[2] < 2.55f && w < 3.78f && (b[2] > 2.36f || w > 3.58f)) { b[0] = 52.4f * s; b[3] *= -0.45f; ev(Ev.POST, -1); return }
            if (w < 3.6f && b[2] < 2.4f) { val t = if (s > 0) 0 else 1; goals[t]++; shotLive = false; ev(Ev.GOAL, t, 0f, kicker); dead = 3.4f; kickoffTeam = 1 - t; next = 3; b[3] = 0f; b[4] = 0f; b[5] = 0f; b[0] = 53.6f * s; taker = -1; return }
        }
        if (abs(b[0]) > 52.7f || abs(b[1] - OY) > 34.2f) { out(); return }
        if (b[2] < 1.4f) for (i in 0 until 22) if (i % 11 != 0 && (i != kicker || immune < -0.6f) && immune < 0 && hypot(x[i] - b[0], y[i] - b[1]) < 0.9f) {
            val w = b[1] - OY; val foe = kicker in 0..21 && team(kicker) != team(i); take(i)
            if (foe && abs(w) > 16f && rnd.nextFloat() < 0.2f) { b[4] = (if (w > 0) 1 else -1) * 13f; b[5] = 1f; free(i, b[0], b[1]) }   // kenarda rakibin pasını taca at
            break
        }
    }

    // ---- duran top ----
    private var next = 0; private var kickoffTeam = 1; private var rx = 0f; private var ry = 0f
    private fun out() {
        val lt = team(if (owner >= 0) owner else kicker.coerceAtLeast(0)); owner = -1; shotLive = false; aim = -1; val s = if (b[0] > 0) 1f else -1f; val u = if (b[1] > OY) 1f else -1f
        val t: Int
        if (abs(b[1] - OY) > 34.2f && abs(b[0]) < 52.7f) { t = 1 - lt; rx = b[0]; ry = OY + 34f * u; ev(Ev.THROW, t); next = 0 }
        else { val def = if (s > 0) 1 else 0; if (lt == def) { t = 1 - def; rx = 52f * s; ry = OY + 33.6f * u; ev(Ev.CORNER, t); next = 1 } else { t = def; rx = 47f * s; ry = OY + 5f * u; ev(Ev.GOALKICK, t); next = 2 } }
        b[3] = 0f; b[4] = 0f; b[5] = 0f; taker = if (next == 2) t * 11 else (t * 11 + 1..t * 11 + 10).minByOrNull { hypot(x[it] - rx, y[it] - ry) }!!; dead = 2.2f
    }
    private fun center(t: Int) { kickoffTeam = t; next = 3; dead = 0.8f; taker = -1; owner = -1; shotLive = false; b[3] = 0f; b[4] = 0f; b[5] = 0f }
    private fun restart() {
        if (next == 3) { next = 4; kickoff = true; b[0] = 0f; b[1] = OY; b[2] = BALL_R; taker = kickoffTeam * 11 + 9; dead = 2.6f; return }
        val i = taker; if (i < 0) return
        if (next != 4) { b[0] = rx; b[1] = ry }; b[2] = BALL_R
        if (hypot(x[i] - b[0], y[i] - b[1]) > 1.2f) { x[i] = b[0] - 0.6f * sgn(team(i)); y[i] = b[1] }
        owner = i; lastOwner = i; held = 0f; taker = -1; hold = 0.5f; vx[i] = 0f; vy[i] = 0f
        if (next == 1) { val s = sgn(team(i)); val m = (team(i) * 11 + 1..team(i) * 11 + 10).filter { it != i }.maxByOrNull { x[it] * s }!!; launch(i, m, true) }
    }
    fun rematch() { goals.fill(0); passes.fill(0); shots.fill(0); poss.fill(0f); clock = 0f; half = 1; over = false; run.fill(0f); top.fill(0f); center(1) }

    // ---- kamera ----
    /** Seçili bakıştan kamerayı yumuşakça taşır. */
    fun camera(dt: Float, portrait: Boolean) {
        val bx = b[0]; val by = b[1]; val i = if (owner >= 0) owner else if (aim >= 0) aim else lastOwner.coerceAtLeast(0); val at = team(i).coerceAtMost(1)
        var px: Float; var py: Float; var pz: Float; var lx = bx; var ly = by; var lz = 0.6f + b[2] * 0.35f; var f = 0.86f; var k = 2.4f
        when (camMode) {
            0 -> { px = bx * 0.78f; py = OY - 50f; pz = 17f; ly = by * 0.75f + OY * 0.25f; f = 1.02f }
            1 -> { px = clamp(bx - 5f * sgn(at), -50f, 50f); py = max(by - 15f, OY - 40f); pz = 2.1f; f = 0.84f; k = 1.5f; lz = 0.9f + b[2] * 0.6f }
            2 -> { val want = atan2(sgn(at) * 1f, clamp((OY - y[i]) / 60f, -0.5f, 0.5f)); dirA = wrap(dirA + wrap(want - dirA) * min(1f, dt * 2f)); px = x[i] - sin(dirA) * 7f; py = y[i] - cos(dirA) * 7f; pz = 3.1f; lx = x[i] + sin(dirA) * 9f; ly = y[i] + cos(dirA) * 9f; f = 0.7f; k = 5f; lz = 0.8f }
            3 -> { px = bx; py = by - 15f; pz = 36f; f = 0.95f }
            else -> { px = 58.5f * sgn(at); py = OY + (by - OY) * 0.15f; pz = 7f; f = 1.05f }
        }
        if (portrait) f *= if (camMode == 0) 1.25f else 0.68f
        val a = if (camReady) 1 - exp(-dt * k) else 1f; val q = if (camReady) 1 - exp(-dt * 4.5f) else 1f; camReady = true
        cam.cx += (px - cam.cx) * a; cam.cy += (py - cam.cy) * a; cam.h += (pz - cam.h) * a; cam.f += (f - cam.f) * a; tx += (lx - tx) * q; ty += (ly - ty) * q; tz += (lz - tz) * q
        val dx = tx - cam.cx; val dy = ty - cam.cy; poseFrom(atan2(dx, dy), atan((tz - cam.h) / max(hypot(dx, dy), 0.5f)), 0f, cam.p)
    }

    // ---- analiz katmanı için hazır sahne ----
    private fun path(): Trajectory? {
        if (owner >= 0 || dead > 0f || over) return null
        val s = b.copyOf(); val fl = b[2] > 0.4f || b[5] > 1f; if (!fl && hypot(b[3], b[4]) < 1.5f) return null
        val out = FloatArray(3 * 130); var n = 0; val h = 1 / 25f; var ap = 0f; val t0 = 1.0 + time
        while (n < 130) { out[n * 3] = s[0]; out[n * 3 + 1] = s[1]; out[n * 3 + 2] = max(s[2], 0f); n++; ap = max(ap, s[2])
            if (fl) { if (s[2] < BALL_R) break; air(s, h) } else { val v = hypot(s[3], s[4]); if (v < 0.4f || n > 55) break; val k = max(0f, 1 - 1.1f * h / v); s[3] *= k; s[4] *= k; s[0] += s[3] * h; s[1] += s[4] * h } }
        if (n < 3) return null
        return Trajectory(t0, DoubleArray(3), DoubleArray(3), fl, 0.0, t0 + (n - 1) * h, s[0], s[1], 0.5f, ap, out.copyOf(n * 3), h.toDouble())
    }
    val timeNs get() = ((1.0 + time) * 1e9).toLong()
    fun scene(kits: IntArray): Scene {
        val ps = ArrayList<PlayerS>(N)
        for (i in 0 until N) { val dx = x[i] - cam.cx; val dy = y[i] - cam.cy; val d = max(hypot(dx, dy), 0.3f); val ft = -atan(cam.h / d); ps.add(PlayerS(i + 1, atan2(dx, dy), ft, 0f, 0f, atan((1.78f - cam.h) / d) - ft, 0f, team(i), d, hypot(vx[i], vy[i]), top[i], run[i], i == owner, false)) }
        val dx = b[0] - cam.cx; val dy = b[1] - cam.cy; val d = max(hypot(dx, dy), 0.3f); val j = path()
        val sp = if (owner >= 0) hypot(vx[owner], vy[owner]) else sqrt(b[3] * b[3] + b[4] * b[4] + b[5] * b[5])
        val ch = if (j != null && j.flight) { val left = (j.tEnd - j.t0).toFloat(); (0 until 22).map { Pair(it, 0.25f + max(0f, hypot(j.ex - x[it], j.ey - y[it]) - 0.7f) / 7f) }.sortedBy { it.second }.take(3).let { e -> if (e[0].second > left + 3f) emptyList() else { val w = e.map { exp(-(it.second - e[0].second) * 2.2f) }; val q = w.sum(); e.mapIndexed { n, p -> Chase(p.first + 1, p.second, w[n] / q) } } } } else emptyList()
        val sum = poss[0] + poss[1]
        return Scene(timeNs, ps, BallS(atan2(dx, dy), atan((b[2] - cam.h) / d), 0f, 0f, BALL_D / sqrt(d * d + cam.h * cam.h), true, if (dead > 0f) 0f else sp * 3.6f, d), j, ch, cam.h, kits, null, 0f, if (sum < 1f) 0.5f else poss[0] / sum, passes.copyOf())
    }

    fun snapshot(): FloatArray {
        val s = FloatArray(N * 5 + 8)
        for (i in 0 until N) { s[i * 5] = x[i]; s[i * 5 + 1] = y[i]; s[i * 5 + 2] = face[i]; s[i * 5 + 3] = ph[i]; s[i * 5 + 4] = hypot(vx[i], vy[i]) }
        for (j in 0..2) s[N * 5 + j] = b[j]; s[N * 5 + 3] = spin; s[N * 5 + 4] = time; s[N * 5 + 5] = cam.cx; s[N * 5 + 6] = cam.cy; s[N * 5 + 7] = cam.h
        return s
    }

    /** Yapay zekânın göreceği gibi gürültülü, eksikli ölçümler. */
    fun observe(c: Cam, aspect: Float): List<Obs> {
        val out = ArrayList<Obs>(); val px = 1 / (1280f * c.f); fun g(s: Float) = rnd.nextGaussian().toFloat() * s
        for (i in 0 until N) {
            if (!c.project(x[i], y[i], 0f) || abs(c.u) > 0.49f || abs(c.v) > 0.49f / aspect || rnd.nextFloat() < 0.06f) continue
            val d = hypot(x[i], y[i]); val f = -atan(c.h / d); val top = atan((1.78f - c.h) / d); val k = kit(i)
            out.add(Obs(false, 0.8f, atan2(x[i], y[i]) + g(px), f + g(px), (top - f) * (1 + g(0.03f)), (top - f) * 0.4f, (k shr 16 and 255) + g(6f), (k shr 8 and 255) + g(6f), (k and 255) + g(6f)))
        }
        val d = sqrt(b[0] * b[0] + b[1] * b[1] + (b[2] - c.h) * (b[2] - c.h))
        if (c.project(b[0], b[1], b[2]) && abs(c.u) < 0.49f && abs(c.v) < 0.49f / aspect && rnd.nextFloat() > 0.12f)
            out.add(Obs(true, 0.6f, atan2(b[0], b[1]) + g(0.8f * px), atan((b[2] - c.h) / hypot(b[0], b[1])) + g(0.8f * px), BALL_D / d * (1 + g(0.12f)), BALL_D / d * (1 + g(0.12f))))
        return out
    }

    companion object {
        const val N = 23; const val OY = 25f; const val CAM_H = 1.9f; const val FOCAL = 0.86f
        private val HX = floatArrayOf(-49f, -31f, -35f, -35f, -31f, -14f, -18f, -14f, 3f, 7f, 3f)
        private val HY = floatArrayOf(0f, -22f, -8f, 8f, 22f, -13f, 1f, 14f, -20f, 0f, 20f)
        /** Seçilebilir forma renkleri. */
        val KITS = intArrayOf(0xD8262F, 0xF3F5F2, 0x1E5BD8, 0xF4C21B, 0x111418, 0x7A2BC2, 0xF07A1A, 0x0FA3A3)
        var kitA = 0; var kitB = 1; var night = true
        fun kit(i: Int) = when { i == 0 -> 0xF2A33A; i == 11 -> 0x9B6BFF; i < 11 -> KITS[kitA]; i < 22 -> KITS[kitB]; else -> 0xE6E23A }

        private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private var sky: LinearGradient? = null; private var skyH = 0f; private var skyN = true
        private val q = FloatArray(12); private val order = (0 until N).toMutableList()

        fun draw(cv: Canvas, d: Draw3, s: FloatArray) {
            val w = cv.width.toFloat(); val h = cv.height.toFloat()
            d.cam.projectDir(d.cam.camYaw, 0f); val hor = d.sy(d.cam.v)
            if (sky == null || skyH != h || skyN != night) { skyH = h; skyN = night; sky = LinearGradient(0f, -h, 0f, 0f, if (night) intArrayOf(0xFF050B14.toInt(), 0xFF0B1A2B.toInt(), 0xFF1C3A4A.toInt()) else intArrayOf(0xFF2F7FD0.toInt(), 0xFF6FB1E8.toInt(), 0xFFCFE6F2.toInt()), floatArrayOf(0f, 0.65f, 1f), Shader.TileMode.CLAMP) }
            cv.save(); cv.translate(0f, hor); fill.shader = sky; cv.drawRect(0f, -max(hor, 1f), w, 2f, fill); fill.shader = null; cv.restore()
            fill.color = if (night) 0xFF1B5E2E.toInt() else 0xFF2E8B43.toInt(); cv.drawRect(0f, hor, w, h, fill)
            // biçilmiş çim şeritleri
            for (i in -11..10) { fill.color = if (night) (if (i and 1 == 0) 0xFF237A3A.toInt() else 0xFF1D6B32.toInt()) else if (i and 1 == 0) 0xFF3BA352.toInt() else 0xFF329548.toInt(); quad(cv, d, i * 5.25f, -36f, i * 5.25f + 5.25f, 36f, fill) }
            stands(cv, d)
            fill.color = 0xE6F1F5EC.toInt()
            lineX(cv, d, -52.5f, 52.5f, -34f); lineX(cv, d, -52.5f, 52.5f, 34f); for (x in floatArrayOf(-52.5f, 0f, 52.5f)) lineY(cv, d, x, -34f, 34f)
            for (k in intArrayOf(-1, 1)) {
                lineX(cv, d, min(36f * k, 52.5f * k), max(36f * k, 52.5f * k), -20.16f); lineX(cv, d, min(36f * k, 52.5f * k), max(36f * k, 52.5f * k), 20.16f); lineY(cv, d, 36f * k, -20.16f, 20.16f)
                lineX(cv, d, min(47f * k, 52.5f * k), max(47f * k, 52.5f * k), -9.16f); lineX(cv, d, min(47f * k, 52.5f * k), max(47f * k, 52.5f * k), 9.16f); lineY(cv, d, 47f * k, -9.16f, 9.16f)
                goal(cv, d, 52.5f * k, k)
            }
            stroke.color = 0xE6F1F5EC.toInt()
            for (i in 0 until 48) { val a = i / 48f * 6.2832f; val e = (i + 1) / 48f * 6.2832f; d.line(cv, 9.15f * cos(a), OY + 9.15f * sin(a), 0f, 9.15f * cos(e), OY + 9.15f * sin(e), 0f, 0.12f, stroke) }
            for (i in 0 until N) { fill.color = 0x55000A05; if (d.disc(s[i * 5], s[i * 5 + 1], 0.42f)) cv.drawPath(d.path, fill) }
            val bi = N * 5; fill.color = 0x66000A05; if (d.disc(s[bi], s[bi + 1], 0.13f + s[bi + 2] * 0.03f)) cv.drawPath(d.path, fill)
            order.sortByDescending { d.depth(s[it * 5], s[it * 5 + 1]) }
            val bd = d.depth(s[bi], s[bi + 1]); var done = false
            for (i in order) { if (!done && d.depth(s[i * 5], s[i * 5 + 1]) < bd) { ball(cv, d, s, bi); done = true }; man(cv, d, s, i) }
            if (!done) ball(cv, d, s, bi)
        }

        private fun quad(cv: Canvas, d: Draw3, x0: Float, y0: Float, x1: Float, y1: Float, p: Paint) {
            q[0] = x0; q[1] = y0 + OY; q[2] = 0f; q[3] = x1; q[4] = y0 + OY; q[5] = 0f; q[6] = x1; q[7] = y1 + OY; q[8] = 0f; q[9] = x0; q[10] = y1 + OY; q[11] = 0f
            if (d.poly(q, 4)) cv.drawPath(d.path, p)
        }
        private fun lineX(cv: Canvas, d: Draw3, x0: Float, x1: Float, y: Float) = quad(cv, d, x0, y - 0.07f, x1, y + 0.07f, fill)
        private fun lineY(cv: Canvas, d: Draw3, x: Float, y0: Float, y1: Float) = quad(cv, d, x - 0.07f, y0, x + 0.07f, y1, fill)

        private fun stands(cv: Canvas, d: Draw3) {
            fun wall(x0: Float, y0: Float, x1: Float, y1: Float, z0: Float, z1: Float, c: Int) {
                q[0] = x0; q[1] = y0 + OY; q[2] = z0; q[3] = x1; q[4] = y1 + OY; q[5] = z0; q[6] = x1; q[7] = y1 + OY; q[8] = z1; q[9] = x0; q[10] = y0 + OY; q[11] = z1
                fill.color = c; if (d.poly(q, 4)) cv.drawPath(d.path, fill)
            }
            for (k in 3 downTo 0) { val e = 44f + k * 6; val z = 1f + k * 3.4f; val c = if (night) intArrayOf(0xFF14242C.toInt(), 0xFF12202A.toInt(), 0xFF0F1B25.toInt(), 0xFF0C1620.toInt())[k] else intArrayOf(0xFF5B6B78.toInt(), 0xFF526270.toInt(), 0xFF495866.toInt(), 0xFF404E5B.toInt())[k]
                val lo = max(0f, z - 5f); wall(-70f, e, 70f, e, lo, z + 3.4f, c); wall(-60f - k * 5, -40f, -60f - k * 5, 44f, lo, z + 3.4f, c); wall(60f + k * 5, -40f, 60f + k * 5, 44f, lo, z + 3.4f, c) }
            for (i in 0..11) wall(-60f + i * 10f, 42f, -50.4f + i * 10f, 42f, 0f, 1f, if (i % 3 == 0) 0xFFC8FF3D.toInt() else if (i % 3 == 1) 0xFF123A2A.toInt() else 0xFFF1F5EC.toInt())
            for (i in 0 until 170) { val r = i * 7919 % 1000 / 1000f; val k = i % 4; stroke.color = if (i % 5 == 0) KITS[kitB] or 0x99000000.toInt() else if (i % 3 == 0) KITS[kitA] or 0x99000000.toInt() else 0x66DCEBE4; d.dot(cv, -66f + r * 132f, 43.8f + k * 6 + OY, 2f + k * 3.4f + (i % 3) * 0.8f, 0.28f, stroke) }
            // projektörler
            if (night) for (x in floatArrayOf(-48f, -16f, 16f, 48f)) if (d.cam.project(x, 72f + OY, 27f)) { val px = d.sx(d.cam.u); val py = d.sy(d.cam.v); val r = d.s * d.cam.f / d.cam.z
                fill.color = 0x18E8F6FF; cv.drawCircle(px, py, r * 7, fill); fill.color = 0x30E8F6FF; cv.drawCircle(px, py, r * 3.6f, fill); fill.color = 0xFFF4FBFF.toInt(); cv.drawRoundRect(px - r * 2.4f, py - r * 0.7f, px + r * 2.4f, py + r * 0.7f, r * 0.3f, r * 0.3f, fill) }
        }

        private fun goal(cv: Canvas, d: Draw3, x: Float, k: Int) {
            stroke.color = 0x44FFFFFF
            for (i in 0..7) { val y = OY - 3.66f + i * 7.32f / 7; d.line(cv, x + 1.8f * k, y, 0f, x + 1.8f * k, y, 1.9f, 0.03f, stroke); d.line(cv, x, y, 2.44f, x + 1.8f * k, y, 1.9f, 0.03f, stroke) }
            for (i in 0..4) d.line(cv, x + 1.8f * k, OY - 3.66f, i * 0.47f, x + 1.8f * k, OY + 3.66f, i * 0.47f, 0.03f, stroke)
            stroke.color = 0xFFFFFFFF.toInt()
            d.line(cv, x, OY - 3.66f, 0f, x, OY - 3.66f, 2.44f, 0.12f, stroke); d.line(cv, x, OY + 3.66f, 0f, x, OY + 3.66f, 2.44f, 0.12f, stroke); d.line(cv, x, OY - 3.66f, 2.44f, x, OY + 3.66f, 2.44f, 0.12f, stroke)
        }

        private fun ball(cv: Canvas, d: Draw3, s: FloatArray, i: Int) {
            if (!d.cam.project(s[i], s[i + 1], s[i + 2])) return
            val r = max(BALL_R * d.s * d.cam.f / d.cam.z, d.dp * 1.6f); val px = d.sx(d.cam.u); val py = d.sy(d.cam.v); val a = s[i + 3]
            fill.color = 0xFFFDFEFB.toInt(); cv.drawCircle(px, py, r, fill); fill.color = 0xFF1A2420.toInt()
            cv.drawCircle(px + r * 0.45f * cos(a), py + r * 0.4f * sin(a), r * 0.3f, fill); cv.drawCircle(px - r * 0.5f * cos(a), py - r * 0.35f * sin(a), r * 0.24f, fill)
        }

        /** Eklemli koşucu: kalça, diz, dirsek açıları koşu evresinden. */
        private fun man(cv: Canvas, d: Draw3, s: FloatArray, i: Int) {
            val o = i * 5; val x = s[o]; val y = s[o + 1]; if (d.depth(x, y) < 0.8f) return
            val a = s[o + 2]; val p = s[o + 3]; val v = s[o + 4]; val fx = sin(a); val fy = cos(a); val rx = fy; val ry = -fx
            val amp = min(0.95f, 0.08f + v * 0.13f); val bob = 0.03f * abs(sin(p)) * min(1f, v); val lean = min(0.16f, v * 0.022f)
            val hip = 0.9f + bob; val sh = 1.42f + bob; val kit = kit(i) or 0xFF000000.toInt(); val skin = intArrayOf(0xFFE2B08C.toInt(), 0xFFB97F57.toInt(), 0xFF7D5136.toInt())[i * 7 % 3]
            val shorts = if (i < 11) (if (kitA == 1) 0xFF1C2C4C.toInt() else 0xFFF4F4F2.toInt()) else if (i < 22) (if (kitB == 1) 0xFF1C2C4C.toInt() else 0xFFF4F4F2.toInt()) else 0xFF16181A.toInt()
            for (k in intArrayOf(-1, 1)) {
                val t = amp * sin(p + if (k > 0) 0f else 3.1416f); val bend = amp * (0.75f + 0.9f * max(0f, cos(p + if (k > 0) 0f else 3.1416f)))
                val ox = rx * 0.1f * k; val oy = ry * 0.1f * k
                val kf = sin(t) * 0.44f; val kz = hip - cos(t) * 0.44f; val ff = kf + sin(t - bend) * 0.44f; val fz = max(0.05f, kz - cos(t - bend) * 0.44f)
                stroke.color = skin; d.line(cv, x + ox, y + oy, hip, x + ox + fx * kf, y + oy + fy * kf, kz, 0.14f, stroke)
                stroke.color = kit; d.line(cv, x + ox + fx * kf, y + oy + fy * kf, kz, x + ox + fx * ff, y + oy + fy * ff, fz, 0.11f, stroke)
                stroke.color = 0xFF101614.toInt(); d.line(cv, x + ox + fx * ff, y + oy + fy * ff, fz, x + ox + fx * (ff + 0.14f), y + oy + fy * (ff + 0.14f), fz - 0.01f, 0.09f, stroke)
                stroke.color = shorts; d.line(cv, x + ox, y + oy, hip, x + ox + fx * kf * 0.5f, y + oy + fy * kf * 0.5f, (hip + kz) / 2, 0.19f, stroke)
            }
            stroke.color = kit; d.line(cv, x, y, hip + 0.06f, x + fx * lean, y + fy * lean, sh - 0.08f, 0.36f, stroke)
            for (k in intArrayOf(-1, 1)) {
                val t = -amp * 0.9f * sin(p + if (k > 0) 0f else 3.1416f); val e = 0.35f + amp
                val ox = rx * 0.22f * k + fx * lean; val oy = ry * 0.22f * k + fy * lean; val ef = sin(t) * 0.28f; val ez = sh - cos(t) * 0.28f
                stroke.color = kit; d.line(cv, x + ox, y + oy, sh, x + ox + fx * ef, y + oy + fy * ef, ez, 0.1f, stroke)
                stroke.color = skin; d.line(cv, x + ox + fx * ef, y + oy + fy * ef, ez, x + ox + fx * (ef + sin(t + e) * 0.26f), y + oy + fy * (ef + sin(t + e) * 0.26f), ez - cos(t + e) * 0.26f, 0.08f, stroke)
            }
            stroke.color = skin; d.dot(cv, x + fx * (lean + 0.03f), y + fy * (lean + 0.03f), sh + 0.24f, 0.23f, stroke)
            stroke.color = if (i * 5 % 3 == 0) 0xFF3A2A1C.toInt() else 0xFF15110E.toInt(); d.dot(cv, x + fx * (lean - 0.02f), y + fy * (lean - 0.02f), sh + 0.3f, 0.2f, stroke)
        }
    }
}
