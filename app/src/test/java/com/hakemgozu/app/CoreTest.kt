package com.hakemgozu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin

class CoreTest {
    @Test fun projectionRoundTrip() {
        val c = Cam().apply { f = 0.8f; h = 1.7f }
        poseFrom(0.4f, -0.1f, 0.05f, c.p)
        c.unproject(0.2f, 0.1f); val y = c.yaw; val p = c.pitch
        assertTrue(c.projectDir(y, p)); assertEquals(0.2f, c.u, 1e-4f); assertEquals(0.1f, c.v, 1e-4f)
        poseFrom(0f, 0f, 0f, c.p); c.unproject(0.1f, 0f); assertTrue("saga bakan yaw artmali", c.yaw > 0)
        c.unproject(0f, 0.1f); assertTrue("asagi bakan pitch azalmali", c.pitch < 0)
    }

    @Test fun poseBufferInterpolates() {
        val b = PoseBuffer(); val p = FloatArray(9); val o = Cam()
        for (i in 0..10) { poseFrom(i * 0.01f, 0f, 0f, p); b.add(i * 5_000_000L, p) }
        assertTrue(b.at(12_500_000L, o.p)); assertEquals(0.025f, o.camYaw, 1e-3f)
        b.at(60_000_000L, o.p); assertEquals(0.12f, o.camYaw, 3e-3f)      // ileri tahmin
        b.at(-5L, o.p); assertEquals(0f, o.camYaw, 1e-3f)
    }

    /** Uçtan uca: benzetim -> gürültülü ölçüm -> izleyici. İniş tahmini gerçekle karşılaştırılır. */
    @Test fun demoMatchPipeline() {
        val early = ArrayList<Float>(); val late = ArrayList<Float>(); val timeErr = ArrayList<Float>(); var steps = 0; var tracked = 0; var visible = 0; var wrongAir = 0; var ground = 0
        var ids = 0; var passes = 0; var shots = 0; var teamsOk = 0; var teamsAll = 0
        for (seed in 1L..6L) {
            val sim = Sim(seed); var ev = 0; val tr = Tracker { if (it.type == Ev.PASS) ev++; if (it.type == Ev.SHOT) shots++ }; val c = Cam().apply { h = Sim.CAM_H; f = Sim.FOCAL }; var t = 1_000_000_000L; var airSince = -1f
            for (n in 0 until 60 * 75) {
                sim.step(1 / 60f); t += 16_666_667L
                val tru = sim.truth; if (tru == null) airSince = -1f else if (airSince < 0) airSince = sim.time
                if (n % 2 != 0) continue
                poseFrom(sim.yaw, sim.pitch, 0f, c.p); val obs = sim.observe(c, 16f / 9); val s = tr.update(t, obs, 1 / (1280 * c.f)); steps++
                visible += obs.count { !it.ball }; tracked += s.players.size
                if (n > 900) for (p in s.players) if (p.team in 0..1) teamsAll++
                val j = s.traj
                if (tru != null && tru[2] > 0.15f && j != null && j.flight) {
                    val e = hypot(j.ex - tru[0], j.ey - tru[1]); if (sim.time - airSince < 0.45f) early.add(e) else late.add(e); timeErr.add(abs((j.tEnd - t / 1e9).toFloat() - tru[2]))
                }
                if (tru == null && s.ball != null) { ground++; if (j != null && j.flight && j.tEnd > t / 1e9) wrongAir++ }
                ids = maxOf(ids, s.players.maxOfOrNull { it.id } ?: 0)
            }
            passes += ev
        }
        early.sort(); late.sort(); timeErr.sort()
        println("takip/gorunen=${tracked / visible.toFloat()} maxId=$ids pas=$passes sut=$shots erken n=${early.size} med=${early.getOrNull(early.size / 2)} gec n=${late.size} med=${late.getOrNull(late.size / 2)} p90=${late.getOrNull(late.size * 9 / 10)} sure med=${timeErr.getOrNull(timeErr.size / 2)} yanlisHava=${wrongAir / ground.toFloat()}")
        assertTrue(tracked > visible * 0.85f); assertTrue(late.size > 100); assertTrue("inis medyan hatasi ${late[late.size / 2]}", late[late.size / 2] < 2.0f)
        assertTrue(timeErr[timeErr.size / 2] < 0.2f); assertTrue(wrongAir < ground * 0.06f); assertTrue(passes > 20)
    }

    @Test fun imageMotionFindsShift() {
        val a = Frame(1280, 720); val b = Frame(1280, 720)
        fun g(x: Int, y: Int) = (128 + 50 * sin(x * 0.021 + y * 0.004) + 40 * sin(x * 0.0073 + 1) + 30 * sin(y * 0.031 + x * 0.002)).toInt().coerceIn(0, 255).let { it or (it shl 8) or (it shl 16) }
        for (y in 0 until 720) for (x in 0 until 1280) { a.px[y * 1280 + x] = g(x, y); b.px[y * 1280 + x] = g(x - 18, y + 7) }
        val m = ImageMotion(); m.update(a); m.update(b)
        assertEquals(18f, m.dx, 2.5f); assertEquals(-7f, m.dy, 2.5f); assertTrue(!m.cut)
    }

    /** Demo maçı baştan sona: goller, duran toplar, devre ve bitiş çalışır, top sahada kalır, iniş tahmini tutar. */
    @Test fun demoMatchRules() {
        var goals = 0; val seen = HashMap<Ev, Int>(); val land = ArrayList<Float>()
        for (seed in 1L..8L) {
            val m = Sim(seed); m.halfLen = 120f; m.onEvent = { seen.merge(it.type, 1, Int::plus) }; var guess: FloatArray? = null; var n = 0
            while (!m.over && n++ < 60 * 400) {
                m.step(1 / 60f); m.camera(1 / 60f, seed % 2 == 0L); val s = m.scene(intArrayOf(1, 2, 3)); val j = s.traj
                assertTrue(s.players.size == Sim.N && s.players.none { it.yaw.isNaN() || it.dist.isNaN() }); val q = m.snapshot(); assertTrue("top sahadan kacti ${q[Sim.N * 5]} ${q[Sim.N * 5 + 1]}", abs(q[Sim.N * 5]) < 60 && abs(q[Sim.N * 5 + 1] - Sim.OY) < 40)
                val g = guess; if (g != null && j == null) guess = null
                if (g != null && q[Sim.N * 5 + 2] < 0.13f) { land.add(hypot(g[0] - q[Sim.N * 5], g[1] - q[Sim.N * 5 + 1])); guess = null } else if (g == null && j != null && j.flight && j.tEnd - j.t0 > 0.8) guess = floatArrayOf(j.ex, j.ey)
            }
            assertTrue("mac bitmedi", m.over); goals += m.goals.sum()
        }
        land.sort(); println("gol=$goals olay=$seen inis n=${land.size} med=${land[land.size / 2]}")
        assertTrue(goals in 3..60); for (e in listOf(Ev.GOAL, Ev.SAVE, Ev.THROW, Ev.HALF, Ev.END, Ev.PASS)) assertTrue("$e yok", (seen[e] ?: 0) > 0); assertTrue(land[land.size / 2] < 0.6f)
    }

    /** Kare takibi: kayan görüntüde oyuncu izi, tespit gelmeden de deseni izler. */
    @Test fun flowFollowsPattern() {
        val fl = Flow(); val r = java.util.Random(3); val bg = IntArray(700 * 400) { 60 + r.nextInt(30) }; var e: Flow.Ent? = null; val c = Cam().apply { f = 0.8f }
        poseFrom(0f, 0f, 0f, c.p)
        for (n in 0..20) {
            val s = fl.next(640, 360); val ox = 200 + n * 6; val oy = 150 + n
            for (y in 0 until 360) for (x in 0 until 640) { val dx = x - ox; val dy = y - oy; val g = if (dx in -10..10 && dy in -30..30) intArrayOf(120, 225, 225, 200, 30, 150, 40)[(dy + 30) / 9] + dx else bg[y * 640 + x]; s.f.px[y * 640 + x] = g or (g shl 8) or (g shl 16) }
            c.p.copyInto(s.pose); s.foc = 0.8f; s.t = 1_000_000_000L + n * 33_333_333L; fl.step(s)
            if (n == 0) { c.unproject((ox - 320) / 640f, (oy + 30 - 180) / 640f); e = fl.seed(1, false, s.t, c.yaw, c.pitch, 0f, 0f, 60 / (640 * 0.8f), 20 / (640 * 0.8f)) }
            assertTrue(e!!.ok); assertEquals(ox.toFloat(), e.x, 3f); assertEquals(oy + 30f, e.y, 3f)
        }
    }

    /** Havadaki top: uzağa şut, yandan orta, kameraya gelen yüksek top, havadan kısa pas ve yerden pas. Bulanıklık ve gökyüzü boşluklarıyla. */
    @Test fun airborneIsShown() {
        for (kind in listOf("sut", "orta", "gelen", "sert", "asirtma", "gec", "yer")) {
            val delay = ArrayList<Float>(); val err = ArrayList<Float>(); val half = ArrayList<Float>(); var fl = 0; var vis = 0; var land = 0; var fa = 0; var flights = 0; var shownFl = 0
            for (seed in 1L..60L) {
                val r = java.util.Random(seed * 7919); fun u(a: Float, b: Float) = a + (b - a) * r.nextFloat()
                val side = if (r.nextBoolean()) 1f else -1f
                // başlangıç x,y ve hız (kamera +y'ye bakar)
                val k = when (kind) {
                    "sut" -> floatArrayOf(u(-4f, 4f), u(5f, 12f), u(-5f, 5f), u(14f, 24f), u(4f, 9f))
                    "orta", "gec" -> floatArrayOf(side * u(8f, 13f), u(12f, 22f), -side * u(9f, 15f), u(-3f, 3f), u(6f, 11f))
                    "gelen" -> floatArrayOf(u(-6f, 6f), u(24f, 40f), u(-2f, 2f), -u(10f, 15f), u(8f, 12f))
                    "sert" -> floatArrayOf(u(-4f, 4f), u(13f, 22f), u(-2f, 2f), -u(15f, 22f), u(3f, 6f))
                    "asirtma" -> floatArrayOf(u(-4f, 4f), u(6f, 14f), side * u(3f, 7f), u(-1f, 6f), u(5f, 8f))
                    else -> { val v = u(7f, 20f); val a = u(0f, 6.283f); floatArrayOf(u(-4f, 4f), u(9f, 18f), v * kotlin.math.cos(a), v * sin(a), 0f) }
                }
                val s = floatArrayOf(k[0], k[1], BALL_R, 0f, 0f, 0f); val tr = Tracker {}; val lan = Landing(); val c = Cam().apply { h = 1.6f; f = Sim.FOCAL }; val px = 1 / (1280 * c.f); val bias = 1 + 0.15f * r.nextGaussian().toFloat(); val lag = 0.004f * r.nextGaussian().toFloat()   // sensör saati kayması: kamera dönerken açı hatası
                var gapTo = 0f; var cy = kotlin.math.atan2(k[0], k[1]); var cp = -0.05f; var first = -1f; var tEnd = -1f; val guesses = ArrayList<FloatArray>()
                fun step(h: Float) { val sp = kotlin.math.sqrt(s[3] * s[3] + s[4] * s[4] + s[5] * s[5]); val d = if (kind == "yer") (if (sp > 0.1f) 1f / sp else 0f) else 0.012f * sp; for (i in 0..1) s[3 + i] -= s[3 + i] * d * h; if (kind != "yer") s[5] -= (9.81f + s[5] * d) * h; for (i in 0..2) s[i] += s[3 + i] * h }
                for (n in 0 until 150) {
                    val tm = n / 30f - 1f
                    if (n == 30) { s[3] = k[2]; s[4] = k[3]; s[5] = k[4]; if (kind != "yer") s[2] = 0.15f }
                    if (n > 30) for (q in 0..3) step(1 / 120f)
                    if (kind != "yer" && n > 31 && s[2] < BALL_R) { tEnd = tm; break }; if (kind == "yer" && tm > 1.2f || s[1] < 1f) { tEnd = tm; break }
                    val yaw = kotlin.math.atan2(s[0], s[1]); val gr = hypot(s[0], s[1]); val pit = kotlin.math.atan2(s[2] - 1.6f, gr); val ds = hypot(gr, s[2] - 1.6f)
                    // elde tutan kişi topu gecikmeyle izler
                    val wy = (yaw - cy) * 0.12f; val wp = ((pit * 0.7f - 0.03f) - cp) * 0.12f; cy += wy; cp += wp; val ey = wy * 30 * lag; val ep = wp * 30 * lag; poseFrom(cy, cp, 0f, c.p)
                    val ob = ArrayList<Obs>(); ob.add(Obs(false, 0.9f, kotlin.math.atan2(k[0] + 0.25f, k[1] + 0.2f), -kotlin.math.atan2(1.6f, hypot(k[0], k[1])), 1.75f / hypot(k[0], k[1]), 0.5f / hypot(k[0], k[1])))
                    val a = BALL_D / ds; val inView = c.projectDir(yaw, pit) && abs(c.u) < 0.49f && abs(c.v) < 0.27f
                    if (r.nextFloat() < 0.03f) gapTo = tm + u(0.1f, 0.45f)      // gökyüzü, ağ, ışık: top bir süre seçilmiyor
                    val miss = (if (tm in 0f..0.15f) 0.6f else if (pit > 0.05f) 0.4f else 0.2f) + (if (a < 6 * px) 0.2f else 0f)
                    if (kind == "gec" && tm in 0f..0.45f) gapTo = tm + 0.01f   // vuruş görülmedi, top havada bulundu
                    if (inView && tm >= gapTo && r.nextFloat() > miss) { val z = a * bias * (1 + 0.1f * r.nextGaussian().toFloat()); ob.add(Obs(true, u(0.2f, 0.7f), yaw + ey + (0.5f * px + 0.05f * a) * r.nextGaussian().toFloat(), pit + ep + (0.5f * px + 0.05f * a) * r.nextGaussian().toFloat(), z, z)) }
                    val sc = tr.update(1_000_000_000L + (n * 1e9 / 30).toLong(), ob, px); val j = sc.traj; val air = j != null && j.flight && j.tEnd > sc.ts - 0.05 && lan.ok(j, tm + 1)
                    if (n <= 30) continue
                    if (kind == "yer") { fl++; if (air) fa++; continue }
                    fl++; if (inView || abs(c.u) < 0.55f) { val b = sc.ball; if (b != null && hypot(wrap(b.yaw - yaw), b.pitch - pit) < 0.03f + a) vis++ } else fl--
                    if (air) { land++; if (first < 0) first = tm; guesses.add(floatArrayOf(tm, j!!.ex, j.ey)) }
                }
                if (kind == "yer") continue
                flights++; if (first >= 0) { shownFl++; delay.add(first / tEnd) }
                for (g in guesses) { val e = hypot(g[1] - s[0], g[2] - s[1]); if (g[0] < tEnd / 2) half.add(e) else err.add(e) }
            }
            fun pct(l: List<Float>, q: Float): Float = if (l.isEmpty()) -1f else l.sorted()[(l.size * q).toInt()]
            fun med(l: List<Float>) = pct(l, 0.5f)
            fun p90(l: List<Float>) = pct(l, 0.9f)
            println("%-8s top=%.2f inis gosterilen=%d/%d ilk(ucus orani)=%.2f ilkYari n=%d med=%.1f p90=%.1f sonYari n=%d med=%.1f p90=%.1f yanlisHava=%.3f".format(kind, vis / fl.toFloat(), shownFl, flights, med(delay), half.size, med(half), p90(half), err.size, med(err), p90(err), fa / fl.toFloat()))
            if (kind == "yer") assertTrue("yerden pasta iniş gösterildi", fa < fl * 0.03f)
            else { assertTrue("$kind: top gorunmuyor", vis > fl * (if (kind == "gec") 0.55f else 0.75f)); assertTrue("$kind: inis yok", shownFl > flights * (if (kind == "sert") 0.6f else 0.85f)); assertTrue("$kind: inis yanlis", med(err) < 1.2f) }
        }
    }

    /** Hareket ipucu: gökyüzünde uçan küçük topu bulur, duran ışığı ve kameranın dönüşünü top sanmaz. */
    @Test fun moverFindsFlyingBall() {
        val fl = Flow(); val r = java.util.Random(5); val bg = IntArray(900 * 500) { val y = it / 900; if (y < 250) 150 + (it % 900) / 20 else 60 + r.nextInt(25) }
        fun run(ball: Boolean): FloatArray? { fl.reset(); var s = fl.next(640, 360)
            for (n in 0..4) { s = fl.next(640, 360); val pan = n * 5; for (y in 0 until 360) for (x in 0 until 640) { val dx = x - (200 + n * 9); val dy = y - (90 - n * 4); val lamp = (x + pan - 420) * (x + pan - 420) + (y - 60) * (y - 60) < 30; val g = if (ball && dx * dx + dy * dy < 26 || lamp) 250 else bg[y * 900 + x + pan]; s.f.px[y * 640 + x] = g or (g shl 8) or (g shl 16) }
                poseFrom(kotlin.math.atan(pan / 640f / 0.8f), 0f, 0f, s.pose); s.foc = 0.8f; s.t = 1_000_000_000L + n * 33_333_333L; fl.step(s) }
            return fl.mover(s, emptyList()) }
        val m = run(true); assertTrue("ucan top bulunamadi ${m?.toList()}", m != null && hypot(m[0] - 236, m[1] - 74) < 14); assertTrue("bos gokyuzunde leke", run(false) == null)
    }

    /** Bilinen hızla giden top: yana, uzağa ve duran; ölçüm gürültüsüyle. */
    @Test fun ballSpeedIsRight() {
        fun run(lat: Float, away: Float, d0: Float): Float {
            val r = java.util.Random(3); val s = Speedo(); val v = ArrayList<Float>()
            for (i in 0..24) { val t = i / 30.0; val x = (lat * t).toFloat() - 5f; val y = d0 + (away * t).toFloat(); val d = kotlin.math.hypot(x, y)
                s.add(t, kotlin.math.atan2(x, y) + r.nextGaussian().toFloat() * 0.0008f, -0.05f, BALL_D / d * (1 + 0.06f * r.nextGaussian().toFloat())); if (i > 9) v.add(s.mps() * 3.6f) }
            return v.sorted()[v.size / 2]
        }
        val side = run(14f, 0f, 12f); val far = run(0f, 20f, 8f); val still = run(0f, 0f, 12f); println("hiz yana(50)=$side uzaga(72)=$far duran(0)=$still")
        assertTrue(side in 40f..60f); assertTrue(far in 45f..90f); assertTrue(still < 8f)
    }

    /** Favori maç bildirimi: başlama, gol, iptal, bitiş; ilk görüşte eski gol haber olmaz. */
    @Test fun alertsOnlyOnChange() {
        val c = Club("1", "A", ""); fun fx(st: Int, h: Int, a: Int, code: String = "") = Fx("1", "tur.1", "", 0L, c, c, h, a, st, "", code)
        assertEquals(emptyList<News1>(), changes(0, 0, 0, fx(0, 0, 0), false)); assertEquals(listOf(News1.START), changes(0, 0, 0, fx(1, 0, 0), false))
        assertEquals(emptyList<News1>(), changes(-1, 0, 0, fx(1, 2, 1), true)); assertEquals(emptyList<News1>(), changes(1, 1, 0, fx(1, 1, 0), false))
        assertEquals(listOf(News1.GOAL_H), changes(1, 0, 0, fx(1, 1, 0), false)); assertEquals(listOf(News1.GOAL_A), changes(1, 1, 0, fx(1, 1, 1), false))
        assertEquals(listOf(News1.CANCEL), changes(1, 1, 0, fx(1, 0, 0), false)); assertEquals(listOf(News1.GOAL_A, News1.END), changes(1, 1, 0, fx(2, 1, 1), false))
        assertEquals(emptyList<News1>(), changes(1, 1, 0, fx(2, 0, 0, "STATUS_POSTPONED"), false))
        assertEquals(0 to 0f, spot("G")); assertEquals(1 to -1f, spot("LB")); assertEquals(1 to 0.5f, spot("CD-R")); assertEquals(5 to 0f, spot("F"))
    }

    /** İki kaynağın aynı maçı bir kez görünür; kadın ve genç maçları A takımınkiyle karışmaz. */
    @Test fun sourcesMerge() {
        var n = 0; fun m(h: String, a: String, lg: String = "", t: Long = 0L, slug: String = "") = Fx("m${n++}", slug, lg, t, Club("x${n++}", h, ""), Club("y${n++}", a, ""), 0, 0, 0, "", "")
        assertEquals("besiktas", key("Beşiktaş JK")); assertEquals(key("Muş Spor"), key("Muşspor")); assertEquals("istanbul basaksehir", plain1("İstanbul Başakşehir"))
        assertTrue(same(m("Alanyaspor", "Hekimoğlu Trabzon"), m("Alanyaspor", "Hekimoglu Trabzon FK"))); assertTrue(same(m("Bayern Münih", "B. Dortmund"), m("Bayern Munich", "Borussia Dortmund")))
        assertTrue(!same(m("Galatasaray", "Samsunspor"), m("Galatasaray", "Samsunspor", t = 3600_000))); assertTrue(!same(m("Galatasaray", "Fenerbahçe", "Kadınlar Süper Lig"), m("Galatasaray", "Fenerbahçe", "Süper Lig")))
        assertTrue(!same(m("Real Madrid", "Getafe"), m("Real Sociedad", "Sevilla")))
        fun s(id: String, st: Int, h: Int, a: Int) = Fx(id, "tur.1", "", 0L, Club("1", "A", ""), Club("2", "B", ""), h, a, st, "", "", "9' X")
        val z = blend(listOf(s("e", 0, 0, 0)), listOf(s("k:1", 1, 1, 0))); assertEquals(1, z.size); assertEquals("e", z[0].id); assertEquals(1, z[0].state); assertEquals(1, z[0].hs)   // ayrıntı kaynağı geride: canlı skor hızlı olandan
        assertEquals(2, blend(listOf(s("e", 2, 2, 0)), listOf(s("k:1", 1, 1, 0)))[0].state); assertEquals(2, blend(emptyList(), listOf(m("A", "B"), m("C", "D"))).size)
        val h = "<a id=\"x_lnkTakim\" href=\"y\">1.BURSASPOR</a></b></td>" + listOf(19, 14, 3, 2, 41, 14, 27, 45).joinToString("") { "<span id=\"q\">$it</span>" } + "</tr>"
        assertEquals(Triple(1, "BURSASPOR", listOf(19, 14, 3, 2, 41, 14, 27, 45)), tffTable(h)[0]); assertEquals(listOf("3541" to "Beyaz"), tffGroups("<a href=\"Default.aspx?pageID=976&grupID=3541#grp\"><b>Beyaz</b></a>"))
    }
}
