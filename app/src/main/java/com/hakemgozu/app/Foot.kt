package com.hakemgozu.app

import android.content.Context
import android.content.res.Resources
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import android.util.Xml
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

class Club(val id: String, val name: String, val logo: String)
/** [slug]: ESPN lig adı ("tur.1"); "k:" yalnız Mackolik'te, "t:" yalnız TFF'de, "o:" OpenLigaDB (Almanya amatör). [iso]: ülke kodu. [hide]: tek turluk aşama, lig listesinde yok. */
class League(val id: String, val slug: String, private val raw: String, val iso: String, val logo: String, val table: Boolean, val hide: Boolean) {
    val name get() = if (L.loc.language == "tr") TR[slug] ?: raw else raw
    private companion object { val TR = mapOf("tur.1" to "Süper Lig", "uefa.champions" to "UEFA Şampiyonlar Ligi", "uefa.europa" to "UEFA Avrupa Ligi", "uefa.europa.conf" to "UEFA Konferans Ligi", "uefa.nations" to "UEFA Uluslar Ligi", "fifa.world" to "Dünya Kupası", "uefa.euro" to "Avrupa Şampiyonası", "fifa.worldq.uefa" to "Dünya Kupası Elemeleri", "uefa.super_cup" to "UEFA Süper Kupa") }
}
/** Ülke adı telefonun dil verisinden, bütün dillerde. */
fun land(l: League): String = when (l.iso) { "" -> ""; "eng" -> L.s(R.string.c_eng); "sco" -> L.s(R.string.c_sco); "wal" -> "Wales"; "nir" -> "Northern Ireland"; else -> Locale("", l.iso).getDisplayCountry(L.loc) }
/** [state]: 0 başlamadı, 1 oynanıyor, 2 bitti. [code]: kaynağın durum adı. */
class Fx(val id: String, val slug: String, val lgName: String, val t: Long, val h: Club, val a: Club, val hs: Int, val aw: Int, val state: Int, val clock: String, val code: String, val last: String = "") {
    val off get() = code.contains("POSTPONED") || code.contains("CANCEL") || code.contains("ABANDON")
}
class Row(val club: Club, val rank: Int, val p: Int, val w: Int, val d: Int, val l: Int, val gd: Int, val pts: Int)
class Table(val name: String, val rows: List<Row>)
class Ev1(val min: String, val kind: Int, val home: Boolean, val who: String, val other: String, val note: Int)
class Man(val name: String, val no: String, val pos: String, val out: Boolean, val sub: Boolean)
class Line(val formation: String, val start: List<Man>, val bench: List<Man>)
class Detail(val fx: Fx, val evs: List<Ev1>, val lines: List<Line>, val stats: List<Triple<String, String, String>>, val tables: List<Table>, val venue: String)
class TeamInfo(val club: Club, val summary: String, val next: List<Fx>, val past: List<Fx>, val squad: List<Man>)
class News(val title: String, val url: String, val img: String, val t: Long, val src: String)

/** Maç merkezi verisi. Her yanıt diske yazılır: internet yokken son görülen gösterilir, taze veri yeniden indirilmez. */
object Foot {
    private const val E = "https://site.api.espn.com/apis"
    private val io = Dispatchers.IO.limitedParallelism(6)
    private lateinit var dir: File; private lateinit var app: Context
    var leagues: List<League> = emptyList(); private set
    private val bySlug = java.util.concurrent.ConcurrentHashMap<String, League>(); private val byMk = HashMap<String, League>(); private val byId = HashMap<String, League>()
    /** Son istek ağa ulaşabildi mi. */
    var online by mutableStateOf(true); private set

    @Synchronized fun init(c: Context) {
        if (leagues.isNotEmpty()) return; app = c.applicationContext
        dir = File(c.cacheDir, "foot").apply { mkdirs() }
        leagues = c.assets.open("leagues.tsv").bufferedReader().readLines().filter { it.isNotBlank() }.map { val p = it.split('\t'); val l = League(p[3], p[0], p[1], p[2], if (p[4].isEmpty()) flag(p[2]) else "https://a.espncdn.com/combiner/i?img=/i/leaguelogos/soccer/500/${p[4]}.png&w=80&h=80", p[5] == "1", p[6] == "1"); for (k in p[7].split(',')) if (k.isNotEmpty()) byMk[k] = l; l }
        for (l in leagues) { bySlug[l.slug] = l; if (l.id.isNotEmpty()) byId[l.id] = l }
        Fav.init(c)
        Thread { val old = System.currentTimeMillis() - 20 * 86400_000L; dir.listFiles()?.forEach { if (it.lastModified() < old) it.delete() } }.start()
    }
    fun league(slug: String): League? = bySlug[slug]
    /** Logosu olmayan ligde ülke bayrağı (yazı tipinden, internetsiz). */
    fun flag(iso: String) = if (iso.isEmpty()) "" else "flag:$iso"

    // ---- ağ ----
    /** [age] ms'den taze kopya varsa ağa çıkmaz. Ağ yoksa eski kopya, o da yoksa hata; [stale] kapalıysa eski kopya verilmez (canlı skor). */
    private fun file(url: String) = File(dir, url.hashCode().toUInt().toString(36) + url.length.toString(36))
    /** Başarılı istekte disconnect() çağrılmaz: havuza dönen bağlantıyı kullanan başka isteği bozar. Hata yanıtında gövde okunmadan kapatılır: bozuk bağlantı havuza girmez. */
    private fun fetch(url: String): ByteArray {
        var n = 0
        while (true) {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 10_000; c.readTimeout = 15_000; c.setRequestProperty("User-Agent", "Mozilla/5.0 (Android)")
                val code = c.responseCode; if (code != 200) { c.disconnect(); online = true; throw if (code == 404) java.io.FileNotFoundException(url) else java.io.IOException("$code") }
                return c.inputStream.use { it.readBytes() }
            } catch (e: javax.net.ssl.SSLException) { if (++n > 1) throw e; Log.i("HakemGozu", "yeniden deneme $n"); Thread.sleep(250L * n) }
        }
    }
    private fun load(url: String, age: Long, stale: Boolean = true): ByteArray {
        val f = file(url); val now = System.currentTimeMillis()
        if (f.exists() && now - f.lastModified() in 0 until age) return f.readBytes()
        try {
            val b = fetch(url); online = true
            val tmp = File.createTempFile("foot", null, dir); tmp.writeBytes(b); if (!tmp.renameTo(f)) tmp.delete()
            return b
        } catch (e: java.io.IOException) {
            if (e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.SocketTimeoutException) online = false
            if (stale && f.exists()) return f.readBytes(); throw e
        }
    }
    private fun json(url: String, age: Long) = JSONObject(String(load(url, age)))
    private suspend fun <T> get(f: () -> T): Result<T> = withContext(io) { runCatching(f).onFailure { Log.w("HakemGozu", "mac merkezi: $it") } }

    private val mem = object : LruCache<String, ImageBitmap>(5 shl 20) { override fun sizeOf(k: String, v: ImageBitmap) = v.width * v.height * 4 }
    fun cached(url: String): ImageBitmap? = mem.get(url)
    /** Zemin koyu: varsa logonun koyu zemin sürümü. Olmadığı bir kez öğrenilince (normali diskteyse) yeniden sorulmaz. */
    private fun logoBytes(url: String): ByteArray {
        // olmayan dosyada bazı sunucular 404 yerine bağlantıyı bozuyor: her ağ hatasında normaline düş
        val age = 20 * 86400_000L; if ("/500/" !in url || file(url).exists()) return load(url, age)
        return try { load(url.replace("/500/", "/500-dark/"), age) } catch (e: java.io.IOException) { load(url, age) }
    }
    suspend fun img(url: String, px: Int): ImageBitmap? = if (!url.startsWith("https://")) null else mem.get(url) ?: get {
        val b = logoBytes(url); val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(b, 0, b.size, o)
        o.inSampleSize = 1; while (o.outWidth / (o.inSampleSize * 2) >= px) o.inSampleSize *= 2; o.inJustDecodeBounds = false
        BitmapFactory.decodeByteArray(b, 0, b.size, o)?.asImageBitmap()?.also { mem.put(url, it) }
    }.getOrNull() ?: idxId[url.substringAfter("/teamlogos/soccer/500/", "").substringBefore('.')]?.mk?.substringBefore(',')?.takeIf { it.isNotEmpty() }?.let { m -> get { BitmapFactory.decodeStream(load(mkLogo(m), 20 * 86400_000L).inputStream())?.asImageBitmap()?.also { mem.put(url, it) } }.getOrNull() }   // arması olmayan takım: diğer kaynağınki
    fun trim() = mem.evictAll()

    // ---- ayrıştırma ----
    fun logo(id: String) = "https://a.espncdn.com/combiner/i?img=/i/teamlogos/soccer/500/$id.png&w=96&h=96"
    private fun club(o: JSONObject): Club { val id = o.optString("id"); idxId[id]?.let { return it.club() }; val l = o.optString("logo").ifEmpty { o.optJSONArray("logos")?.optJSONObject(0)?.optString("href").orEmpty() }; return Club(id, o.optString("displayName").ifEmpty { o.optString("name") }, if (l.contains("/teamlogos/")) logo(id) else l) }
    private fun time(s: String) = runCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrDefault(0L)
    private inline fun JSONArray?.each(f: (JSONObject) -> Unit) { if (this != null) for (i in 0 until length()) optJSONObject(i)?.let(f) }

    /** Skor tablosundaki ya da takım fikstüründeki tek maç. */
    fun event(e: JSONObject, slug0: String?): Fx? {
        val c = e.optJSONArray("competitions")?.optJSONObject(0) ?: e; var h: JSONObject? = null; var a: JSONObject? = null
        c.optJSONArray("competitors").each { if (it.optString("homeAway") == "home") h = it else a = it }
        val hh = h ?: return null; val aa = a ?: return null
        val st = (c.optJSONObject("status") ?: e.optJSONObject("status")) ?: JSONObject(); val ty = st.optJSONObject("type") ?: JSONObject()
        val lid = Regex("l:(\\d+)").find(e.optString("uid"))?.groupValues?.get(1); val lg = byId[lid] ?: slug0?.let { bySlug[it] } ?: bySlug[e.optJSONObject("league")?.optString("slug")]
        fun sc(o: JSONObject): Int { val s = o.opt("score"); return when (s) { is JSONObject -> s.optDouble("value", 0.0).toInt(); null -> 0; else -> s.toString().toDoubleOrNull()?.toInt() ?: 0 } }
        var last = ""; c.optJSONArray("details").each { if (it.optBoolean("scoringPlay") && !it.optBoolean("shootout")) last = it.optJSONObject("clock")?.optString("displayValue").orEmpty() + " " + it.optJSONArray("athletesInvolved")?.optJSONObject(0)?.optString("displayName").orEmpty() }
        return Fx(e.optString("id"), lg?.slug ?: slug0 ?: "", lg?.name ?: c.optString("altGameNote").ifEmpty { e.optJSONObject("season")?.optString("displayName").orEmpty() }, time(e.optString("date").ifEmpty { c.optString("date") }),
            club(hh.getJSONObject("team")), club(aa.getJSONObject("team")), sc(hh), sc(aa), when (ty.optString("state")) { "in" -> 1; "post" -> 2; else -> 0 }, st.optString("displayClock"), ty.optString("name"), last.trim())
    }
    fun events(o: JSONObject, slug: String?): List<Fx> { val r = ArrayList<Fx>(); o.optJSONArray("events").each { e -> runCatching { event(e, slug) }.getOrNull()?.let { r.add(it) } }; return r }

    private fun open(o: JSONObject): Fx {
        fun t(k: String) = o.getJSONObject(k).let { Club("", it.optString("teamName"), it.optString("teamIconUrl")) }
        val s = "o:" + o.optString("leagueShortcut"); val at = time(o.optString("matchDateTimeUTC")); val now = System.currentTimeMillis(); val end = o.optBoolean("matchIsFinished"); var x = 0; var y = 0; var last = ""
        o.optJSONArray("goals").each { x = maxOf(x, it.optInt("scoreTeam1")); y = maxOf(y, it.optInt("scoreTeam2")); last = it.optString("goalGetterName") }
        o.optJSONArray("matchResults").each { if (it.optInt("resultTypeID") == 2) { x = it.optInt("pointsTeam1"); y = it.optInt("pointsTeam2") } }
        return Fx("o" + o.optString("matchID"), s, bySlug[s]?.name ?: o.optString("leagueName"), at, t("team1"), t("team2"), x, y, if (end) 2 else if (at < now && now - at < 3 * 3600_000L) 1 else if (at < now) 2 else 0, "", if (end) "STATUS_FULL_TIME" else "", last)
    }
    private fun openAll(slug: String, age: Long): List<Fx> { val a = JSONArray(String(load("https://api.openligadb.de/getmatchdata/" + slug.drop(2), age))); val r = ArrayList<Fx>(); a.each { r.add(open(it)) }; return r }

    // ---- Mackolik: canlı skorun ana kaynağı, bütün dünyanın maç listesi ----
    private val ist = ZoneId.of("Europe/Istanbul"); private val dmy = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT); private val dmyhm = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm", Locale.ROOT)
    private fun mk(d: LocalDate, age: Long, stale: Boolean = true): List<Fx> {
        val a = JSONObject(String(load("https://vd.mackolik.com/livedata?date=" + dmy.format(d), age, stale))).optJSONArray("m") ?: return emptyList(); val r = ArrayList<Fx>(a.length())
        for (i in 0 until a.length()) runCatching { mkOne(a.getJSONArray(i))?.let { r.add(it) } }
        return r
    }
    private fun mkOne(x: JSONArray): Fx? {
        val g = x.getJSONArray(36); if (x.optInt(23) != 1 || g.optInt(11) != 1) return null   // yalnız futbol
        val gid = g.optString(2); val land = g.optString(1); val slug = if (land == "Türkiye" && g.optString(3).startsWith("Kupa")) "k:trk" else "k:$gid"
        val lg = byMk[gid] ?: bySlug.getOrPut(slug) { League("", slug, land + ": " + g.optString(3), "", "", false, true) }
        fun club(k: Int): Club { val id = x.optString(k); return idxMk[id]?.club() ?: Club("k:$id", x.optString(k + 1), mkLogo(id)) }
        val s = x.optInt(5); val m = x.optString(6); val num = m.firstOrNull()?.isDigit() == true
        val t = LocalDateTime.parse(x.optString(35) + " " + x.optString(16), dmyhm).atZone(ist).toInstant().toEpochMilli()
        return Fx("k:" + x.optString(0), lg.slug, lg.name, t, club(1), club(3), x.optInt(12), x.optInt(13), if (s in 1..3 || num) 1 else if (s == 4 || s == 8 || s == 10) 2 else 0, if (num) "$m'" else "", if (s == 2) "HALFTIME" else if (s == 9) "POSTPONED" else "")
    }
    private fun mkLogo(id: String) = "https://im.mackolik.com/img/logo/buyuk/$id.gif"
    private var nearby: Pair<Long, List<Fx>> = 0L to emptyList()
    /** Önceki ve sonraki 7 gün: başka fikstür kaynağı olmayan lig ve takımlar için. */
    private suspend fun near(): List<Fx> = coroutineScope {
        val now = System.currentTimeMillis(); nearby.let { if (now - it.first < 900_000 && it.second.isNotEmpty()) return@coroutineScope it.second }
        val q = (-7L..7L).map { k -> async { get { mk(LocalDate.now(ist).plusDays(k), if (k < -1) 10 * 86400_000L else if (k < 2) 600_000L else 6 * 3600_000L) } } }.awaitAll(); if (q.all { it.isFailure }) throw q[0].exceptionOrNull()!!
        q.flatMap { it.getOrDefault(emptyList()) }.also { nearby = now to it }
    }

    // ---- TFF: Türkiye alt ligleri ve kadınların resmî puan durumu ----
    private val tffPage = mapOf("k:2" to "142", "k:1708" to "976 Beyaz", "k:1707" to "976 Kırmızı", "k:60" to "971 01", "k:61" to "971 02", "k:62" to "971 03", "k:13254" to "1000", "k:5355" to "1750", "t:1602" to "1602 *", "t:1001" to "1001 *")
    private fun tff(slug: String): List<Table> {
        val (page, want) = (tffPage[slug] ?: return emptyList()).let { it.substringBefore(' ') to it.substringAfter(' ', "") }; val u = "https://www.tff.org/default.aspx?pageID=$page"; val cs = charset("windows-1254")
        val h = String(load(u, 1800_000), cs); if (want.isEmpty()) return listOf(Table("", tffRows(h, slug)))
        val g = tffGroups(h).filter { want == "*" || it.second == want }
        return g.map { (id, n) -> Table(n, tffRows(String(load("$u&grupID=$id", 1800_000), cs), slug)) }.filter { it.rows.isNotEmpty() }
    }
    private fun tffRows(h: String, slug: String): List<Row> {
        val li = leagues.indexOfFirst { it.slug == slug }; val own = idx.filter { li in it.ls }; val tr = Locale.forLanguageTag("tr")
        return tffTable(h).map { (rank, n, v) -> val k = key(n)
            val c = own.filter { t -> t.key.length > 3 && t.key in k || t.norm.split(' ').any { it.length > 5 && it !in setOf("belediye", "belediyespor", "istanbul", "ankara") && it in k } }.maxByOrNull { t -> t.norm.split(' ').filter { it in k }.sumOf { it.length } }
            Row(c?.club() ?: Club("", n.lowercase(tr).split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(tr) } }, ""), rank, v[0], v[1], v[2], v[3], v[6], v[7]) }
    }

    // ---- takım dizini ----
    private class T(val id: String, val name: String, val mk: String, val ls: IntArray, val pic: Boolean) { val norm = plain1(name); val key = key(name) }
    /** Yaklaşık 9.300 takım uygulamanın içinde: arama anında ve internetsiz çalışır; iki kaynağın takım numaralarını da eşler. */
    private val idx: List<T> by lazy { app.assets.open("teams.tsv").bufferedReader().readLines().filter { it.isNotBlank() }.map { val p = it.split('\t'); T(p[0], p[1], p[2], p[3].split(',').map { x -> x.toInt() }.toIntArray(), p[4] == "1") } }
    private val idxId by lazy { idx.associateBy { it.id } }; private val idxMk by lazy { HashMap<String, T>().also { m -> for (t in idx) if (t.mk.isNotEmpty()) for (k in t.mk.split(',')) m[k] = t } }
    private fun T.club() = Club(id, name, if (pic) logo(id) else mkLogo(mk.substringBefore(',')))
    private fun T.own() = ls.map { leagues[it] }.let { l -> l.filter { it.table && !it.hide }.minByOrNull { order(it.slug) } ?: l.minBy { order(it.slug) } }
    private val nick = mapOf("gs" to "galatasaray", "fb" to "fenerbahce", "bjk" to "besiktas", "ts" to "trabzonspor", "psg" to "paris saint", "man utd" to "manchester united", "man city" to "manchester city", "barca" to "barcelona", "bayern munih" to "bayern munich")
    fun find(q0: String): List<Pair<Club, String>> {
        val q = plain1(q0).let { nick[it] ?: it }; val k = key(q); if (k.isEmpty()) return emptyList(); val h = home()
        return idx.mapNotNull { t -> val m = when { t.key == k || t.norm == q -> 0; t.norm.startsWith(q) || t.key.startsWith(k) -> 1; t.norm.contains(" $q") -> 2; q.length > 2 && (t.norm.contains(q) || t.key.contains(k)) -> 3; else -> return@mapNotNull null }; val o = t.own()
            Triple(t, m * 10 + (if (t.id in big) -8 else 0) + (if (o.iso in h) -5 else 0) + (if (young(t.name + " " + o.slug + " " + o.name)) 12 else 0), o) }.sortedWith(compareBy({ it.second }, { order(it.third.slug) }, { it.first.name.length })).take(25)
            .map { (t, _, l) -> t.club() to listOf(l.name, land(l)).filter { it.isNotEmpty() }.joinToString(" · ") }
    }

    // ---- sorgular ----
    private val ny = ZoneId.of("America/New_York"); private val ymd = DateTimeFormatter.BASIC_ISO_DATE.withLocale(Locale.ROOT)
    private val days = HashMap<LocalDate, Pair<Long, List<Fx>>>()
    /** ESPN'in günü (New York takvimi). Büyük yanıt: canlı skor Mackolik'ten geldiği için seyrek yenilenir. */
    private fun source(d: LocalDate): List<Fx> {
        val now = System.currentTimeMillis(); val old = synchronized(days) { days[d] }
        val age = old?.second.let { l -> if (l == null) 90_000L else if (l.any { it.state == 1 || it.state == 0 && !it.off && it.t < now + 60_000 && now - it.t < 4 * 3600_000L }) 90_000L else if (l.isNotEmpty() && l.all { it.state == 2 }) 6 * 3600_000L else 15 * 60_000L }
        if (old != null && now - old.first < age) return old.second
        val l = events(json("$E/site/v2/sports/soccer/all/scoreboard?limit=900&dates=" + ymd.format(d), 60_000), null)
        synchronized(days) { if (days.size > 12) days.clear(); days[d] = now to l }; return l
    }
    /** Yerel gün, kaynağın takviminde iki güne yayılabilir. */
    private fun cover(d: LocalDate, z: ZoneId): Set<LocalDate> { val o = ZoneId.systemDefault(); return setOf(d.atStartOfDay(o).withZoneSameInstant(z).toLocalDate(), d.plusDays(1).atStartOfDay(o).minusSeconds(1).withZoneSameInstant(z).toLocalDate()) }
    suspend fun day(d: LocalDate): Result<List<Fx>> = coroutineScope {
        val z = ZoneId.systemDefault(); val a = d.atStartOfDay(z).toInstant().toEpochMilli(); val b = d.plusDays(1).atStartOfDay(z).toInstant().toEpochMilli(); val now = d == LocalDate.now()
        val m = cover(d, ist).map { async { get { mk(it, if (now) 10_000 else if (d < LocalDate.now()) 3600_000 else 900_000, !now || !online) } } }; val e = cover(d, ny).map { async { get { source(it) } } }
        val x = m.awaitAll(); val y = e.awaitAll(); if ((x + y).all { it.isFailure }) return@coroutineScope Result.failure(y[0].exceptionOrNull()!!)
        fun all(l: List<Result<List<Fx>>>) = l.flatMap { it.getOrDefault(emptyList()) }.distinctBy { it.id }.filter { it.t in a until b || now && it.state == 1 }
        Result.success(blend(all(y), all(x)).sortedBy { it.t })
    }
    /** Bildirim servisi için: tek maçın şu anki durumu. */
    fun now(f: Fx): Fx {
        if (f.id.startsWith("o")) return openAll(f.slug, 0).first { it.id == f.id }
        val e = if (f.id.startsWith("k:")) emptyList() else runCatching { events(json("$E/site/v2/sports/soccer/${f.slug.ifEmpty { "all" }.let { if (it.startsWith("k:")) "all" else it }}/scoreboard?limit=300&dates=" + ymd.format(Instant.ofEpochMilli(f.t).atZone(ny).toLocalDate()), 15_000), f.slug) }.getOrDefault(emptyList()).filter { it.id == f.id }
        val m = runCatching { mk(Instant.ofEpochMilli(f.t).atZone(ist).toLocalDate(), 12_000, false) }; if (e.isEmpty() && m.isFailure) throw m.exceptionOrNull()!!
        val x = blend(e, m.getOrDefault(emptyList()).filter { it.id == f.id || same(it, f) }).first(); return Fx(f.id, f.slug, f.lgName, x.t, f.h, f.a, x.hs, x.aw, x.state, x.clock, x.code, x.last)
    }
    private fun rows(entries: JSONArray?): List<Row> {
        val r = ArrayList<Row>()
        entries.each { e ->
            val s = HashMap<String, Int>(); e.optJSONArray("stats").each { s[it.optString("name")] = it.optDouble("value", 0.0).toInt() }
            val t = e.opt("team"); val c = if (t is JSONObject) club(t) else Club(e.optString("id"), t.toString(), logo(e.optString("id")))
            r.add(Row(c, s["rank"] ?: 0, s["gamesPlayed"] ?: 0, s["wins"] ?: 0, s["ties"] ?: 0, s["losses"] ?: 0, s["pointDifferential"] ?: 0, s["points"] ?: 0))
        }
        return r.sortedBy { if (it.rank == 0) 999 else it.rank }.mapIndexed { i, x -> if (x.rank != 0) x else Row(x.club, i + 1, x.p, x.w, x.d, x.l, x.gd, x.pts) }
    }
    suspend fun table(slug: String): Result<List<Table>> = get {
        if (slug.startsWith("o:")) {
            val now = LocalDate.now(); val a = JSONArray(String(load("https://api.openligadb.de/getbltable/${slug.drop(2)}/${if (now.monthValue > 6) now.year else now.year - 1}", 1800_000))); val r = ArrayList<Row>()
            a.each { r.add(Row(Club("", it.optString("teamName"), it.optString("teamIconUrl")), r.size + 1, it.optInt("matches"), it.optInt("won"), it.optInt("draw"), it.optInt("lost"), it.optInt("goalDiff"), it.optInt("points"))) }
            listOf(Table("", r))
        } else if (':' in slug) tff(slug)
        else { val r = ArrayList<Table>(); json("$E/v2/sports/soccer/$slug/standings", 900_000).optJSONArray("children").each { r.add(Table(it.optString("name"), rows(it.optJSONObject("standings")?.optJSONArray("entries")))) }; r.filter { it.rows.isNotEmpty() } }
    }
    /** Ligin geçen, bu ve gelecek aydaki maçları; yalnız Mackolik'te olan liglerde iki hafta. */
    suspend fun season(slug: String, age: Long = 60_000): Result<List<Fx>> = coroutineScope {
        if (slug.startsWith("o:")) return@coroutineScope get { openAll(slug, 120_000) }
        if (':' in slug) return@coroutineScope runCatching { near().filter { it.slug == slug }.sortedBy { it.t } }
        val m = LocalDate.now(); val f = DateTimeFormatter.ofPattern("yyyyMM", Locale.ROOT)
        val q = listOf(m.minusMonths(1), m, m.plusMonths(1)).map { x -> async { get { events(json("$E/site/v2/sports/soccer/$slug/scoreboard?limit=400&dates=" + f.format(x), if (x == m) age else 6 * 3600_000L), slug) } } }.awaitAll()
        val ok = q.mapNotNull { it.getOrNull() }; if (ok.isEmpty()) Result.failure(q[0].exceptionOrNull()!!) else Result.success(ok.flatten().distinctBy { it.id }.sortedBy { it.t })
    }

    suspend fun match(f: Fx): Result<Detail> = get {
        if (f.id.startsWith("o")) {
            val o = JSONObject(String(load("https://api.openligadb.de/getmatchdata/" + f.id.drop(1), 25_000))); val ev = ArrayList<Ev1>(); var p = 0
            o.optJSONArray("goals").each { val x = it.optInt("scoreTeam1"); ev.add(Ev1(it.optString("matchMinute").let { m -> if (m == "null" || m.isEmpty()) "" else "$m'" }, 0, x > p, it.optString("goalGetterName"), "", if (it.optBoolean("isOwnGoal")) 1 else if (it.optBoolean("isPenalty")) 2 else 0)); p = x }
            return@get Detail(open(o), ev, emptyList(), emptyList(), emptyList(), "")
        }
        val fresh = f.state < 2 && f.t < System.currentTimeMillis() + 600_000
        if (f.id.startsWith("k:")) return@get Detail(if (fresh) now(f) else f, emptyList(), emptyList(), emptyList(), if (league(f.slug)?.table == true) runCatching { tff(f.slug) }.getOrDefault(emptyList()) else emptyList(), "")
        val d = detail(json("$E/site/v2/sports/soccer/all/summary?event=${f.id}", if (f.state == 2) 3600_000 else 15_000), f); if (!fresh) return@get d
        val m = runCatching { mk(Instant.ofEpochMilli(f.t).atZone(ist).toLocalDate(), 12_000, false).filter { same(it, d.fx) } }.getOrDefault(emptyList()); Detail(blend(listOf(d.fx), m).first(), d.evs, d.lines, d.stats, d.tables, d.venue)
    }
    fun detail(o: JSONObject, f0: Fx?): Detail {
        val head = o.getJSONObject("header"); val f = event(head, head.optJSONObject("league")?.optString("slug")).let { x -> if (x == null) f0!! else if (f0 != null) Fx(f0.id, f0.slug.ifEmpty { x.slug }, f0.lgName.ifEmpty { x.lgName }, x.t, x.h, x.a, x.hs, x.aw, x.state, x.clock.ifEmpty { f0.clock }, x.code) else x }
        val ev = ArrayList<Ev1>()
        o.optJSONArray("keyEvents").each { k ->
            val ty = k.optJSONObject("type")?.optString("type").orEmpty(); val txt = k.optJSONObject("type")?.optString("text").orEmpty()
            val kind = when { k.optBoolean("shootout") -> -1; k.optBoolean("scoringPlay") || ty.startsWith("goal") || ty.contains("penalty---scored") || ty == "own-goal" -> 0; ty.contains("red-card") -> 2; ty.contains("yellow") -> 1; ty == "substitution" -> 3; else -> -1 }
            if (kind >= 0) { val p = k.optJSONArray("participants"); fun n(i: Int) = p?.optJSONObject(i)?.optJSONObject("athlete")?.optString("displayName").orEmpty()
                ev.add(Ev1(k.optJSONObject("clock")?.optString("displayValue").orEmpty(), kind, k.optJSONObject("team")?.optString("id") == f.h.id, n(0), n(1), if (txt.contains("Own", true)) 1 else if (txt.contains("Penalty", true)) 2 else 0)) }
        }
        val ln = ArrayList<Pair<Boolean, Line>>()
        o.optJSONArray("rosters").each { r ->
            val s = ArrayList<Man>(); val b = ArrayList<Man>()
            r.optJSONArray("roster").each { m -> val x = Man(m.optJSONObject("athlete")?.optString("displayName").orEmpty(), m.optString("jersey"), m.optJSONObject("position")?.optString("abbreviation").orEmpty(), m.optBoolean("subbedOut"), m.optBoolean("subbedIn")); if (m.optBoolean("starter")) s.add(x) else b.add(x) }
            ln.add((r.optString("homeAway") == "home") to Line(r.optString("formation"), s, b))
        }
        val lines = ln.sortedByDescending { it.first }.map { it.second }.let { l -> if (l.size == 2 && l.any { it.start.isNotEmpty() }) l else emptyList() }
        val st = LinkedHashMap<String, Array<String>>()
        o.optJSONObject("boxscore")?.optJSONArray("teams").each { t -> val i = if (t.optJSONObject("team")?.optString("id") == f.h.id) 0 else 1; t.optJSONArray("statistics").each { x -> st.getOrPut(x.optString("name")) { arrayOf("", "") }[i] = x.optString("displayValue") } }
        val tb = ArrayList<Table>(); o.optJSONObject("standings")?.optJSONArray("groups").each { g -> rows(g.optJSONObject("standings")?.optJSONArray("entries")).let { if (it.isNotEmpty()) tb.add(Table(g.optString("header"), it)) } }
        return Detail(f, ev, lines, listOf("possessionPct", "totalShots", "shotsOnTarget", "wonCorners", "foulsCommitted", "offsides", "saves").mapNotNull { k -> st[k]?.takeIf { it[0].isNotEmpty() && it[1].isNotEmpty() }?.let { Triple(k, it[0], it[1]) } }, tb, o.optJSONObject("gameInfo")?.optJSONObject("venue")?.optString("fullName").orEmpty())
    }

    private fun schedule(id: String, next: Boolean, age: Long): List<Fx> = events(json("$E/site/v2/sports/soccer/all/teams/$id/schedule" + if (next) "?fixture=true" else "", age), null)
    /** Takımın geçmiş ve gelecek maçları, iki kaynaktan. */
    suspend fun fixtures(c: Club, age: Long): List<Fx> = coroutineScope {
        val e = if (c.id.startsWith("k:")) emptyList() else listOf(true, false).map { async { get { schedule(c.id, it, age) } } }; val m = async { runCatching { near().filter { it.h.id == c.id || it.a.id == c.id } } }
        val x = e.awaitAll(); val y = m.await(); if (x.all { it.isFailure } && y.isFailure) throw y.exceptionOrNull()!!
        blend(x.flatMap { it.getOrDefault(emptyList()) }.distinctBy { it.id }, y.getOrDefault(emptyList())).sortedBy { it.t }
    }
    private fun squad(slug: String, id: String): List<Man> { val r = ArrayList<Man>(); json("$E/site/v2/sports/soccer/$slug/teams/$id/roster", 86400_000).optJSONArray("athletes").each { r.add(Man(it.optString("displayName"), it.optString("jersey"), it.optJSONObject("position")?.optString("abbreviation").orEmpty(), false, false)) }; return r }
    suspend fun team(c: Club): Result<TeamInfo> = coroutineScope {
        val t = idxId[c.id]; val g = t?.own()?.takeIf { it.table }
        val sum = async { g?.let { x -> table(x.slug).getOrNull()?.firstNotNullOfOrNull { q -> q.rows.firstOrNull { it.club.id == c.id } }?.let { "${x.name}  ${it.rank}." } }.orEmpty() }
        val men = async { if (c.id.startsWith("k:")) emptyList() else get { t?.ls.orEmpty().map { leagues[it] }.filter { ':' !in it.slug }.sortedWith(compareBy({ !it.table }, { order(it.slug) })).take(3).firstNotNullOfOrNull { l -> runCatching { squad(l.slug, c.id) }.getOrNull()?.ifEmpty { null } }.orEmpty() }.getOrDefault(emptyList()) }
        val l = runCatching { fixtures(c, 600_000) }.getOrElse { return@coroutineScope Result.failure(it) }
        Result.success(TeamInfo(c, sum.await(), l.filter { it.state < 2 && it.t > System.currentTimeMillis() - 12 * 3600_000L }, l.filter { it.state == 2 }.reversed(), men.await()))
    }
    private fun IntArray?.orEmpty() = this ?: IntArray(0)

    // ---- haberler ----
    private val feeds = mapOf(
        "tr" to listOf("Fanatik" to "https://www.fanatik.com.tr/rss/futbol", "NTV Spor" to "https://www.ntvspor.net/rss/kategori/super-lig", "NTV Spor" to "https://www.ntvspor.net/rss/kategori/futbol"), "de" to listOf("kicker" to "https://newsfeed.kicker.de/news/fussball"),
        "es" to listOf("Marca" to "https://e00-marca.uecdn.es/rss/futbol/primera-division.xml"), "fr" to listOf("L'Équipe" to "https://dwh.lequipe.fr/api/edito/rss?path=/Football/"), "it" to listOf("Gazzetta" to "https://www.gazzetta.it/dynamic-feed/rss/section/Calcio.xml"),
        "pt" to listOf("ge" to "https://ge.globo.com/rss/ge/futebol/"), "ru" to listOf("Чемпионат" to "https://www.championat.com/rss/news/football/"), "nl" to listOf("NU.nl" to "https://www.nu.nl/rss/Voetbal"), "pl" to listOf("Interia" to "https://sport.interia.pl/pilka-nozna/feed"),
        "uk" to listOf("Football.ua" to "https://football.ua/rss2.ashx"), "id" to listOf("detikSport" to "https://sport.detik.com/sepakbola/rss"), "ro" to listOf("GSP" to "https://www.gsp.ro/rss.xml"))
    private val world = listOf("BBC Sport" to "https://feeds.bbci.co.uk/sport/football/rss.xml")
    fun sources(lang: String) = ((feeds[lang] ?: world).map { it.first } + "Mackolik" + "ESPN" + (if (lang == "tr") listOf("TFF") else emptyList()) + "OpenLigaDB").distinct()
    suspend fun news(lang: String): Result<List<News>> = coroutineScope {
        val own = feeds[lang] ?: world
        val q = own.map { (n, u) -> async { get { rss(String(load(u, 600_000)), n) } } }.awaitAll().toMutableList()
        if (lang == "en" || q.all { it.isFailure }) q += async { get { val r = ArrayList<News>(); json("$E/site/v2/sports/soccer/eng.1/news?limit=25", 600_000).optJSONArray("articles").each { r.add(News(it.optString("headline"), it.optJSONObject("links")?.optJSONObject("web")?.optString("href").orEmpty(), it.optJSONArray("images")?.optJSONObject(0)?.optString("url").orEmpty(), time(it.optString("published")), "ESPN")) }; r } }.await()
        val ok = q.mapNotNull { it.getOrNull() }.flatten().filter { it.title.isNotBlank() && it.url.startsWith("http") }.distinctBy { it.url }.sortedByDescending { it.t }.take(60)
        if (ok.isEmpty() && q.all { it.isFailure }) Result.failure(q[0].exceptionOrNull()!!) else Result.success(ok)
    }
    /** RSS 2.0 ve Atom. */
    fun rss(x: String, src: String): List<News> {
        val p = Xml.newPullParser(); p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false); p.setInput(x.trimStart('\uFEFF', ' ', '\n', '\r').reader())
        val r = ArrayList<News>(); var on = false; var ti = ""; var li = ""; var im = ""; var at = 0L; val pic = Regex("<img[^>]+src=[\"'](https://[^\"']+)")
        fun txt(): String = if (p.next() == XmlPullParser.TEXT) p.text.orEmpty().trim() else ""
        try {
            var e = p.eventType
            while (e != XmlPullParser.END_DOCUMENT) {
                if (e == XmlPullParser.START_TAG) when (val n = p.name) {
                    "item", "entry" -> { on = true; ti = ""; li = ""; im = ""; at = 0 }
                    "title" -> if (on && ti.isEmpty()) ti = plain(txt())
                    "link" -> if (on && li.isEmpty()) li = p.getAttributeValue(null, "href") ?: txt()
                    "enclosure", "media:content", "media:thumbnail" -> if (on && im.isEmpty()) im = p.getAttributeValue(null, "url").orEmpty().replace("http://", "https://")
                    "pubDate", "published" -> if (on) at = date(txt())
                    "description", "content", "content:encoded", "summary" -> if (on && im.isEmpty()) pic.find(txt())?.let { im = it.groupValues[1].replace("&amp;", "&") }
                    else -> n
                } else if (e == XmlPullParser.END_TAG && (p.name == "item" || p.name == "entry")) { on = false; r.add(News(ti, li, im, at, src)) }
                e = p.next()
            }
        } catch (e: Exception) { if (r.isEmpty()) throw e }   // sonu bozuk akışta okunan haberler kalsın
        return r
    }
    private fun plain(s: String) = android.text.Html.fromHtml(s, 0).toString().trim()
    private fun date(s: String): Long = runCatching { time(s).takeIf { it > 0 } ?: ZonedDateTime.parse(s, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrDefault(0L)

    // ---- sıralama ----
    private val top = "fifa.world uefa.euro uefa.champions eng.1 esp.1 ita.1 ger.1 fra.1 tur.1 uefa.europa uefa.nations fifa.worldq.uefa uefa.europa.conf por.1 ned.1 bra.1 arg.1 eng.fa eng.league_cup esp.copa_del_rey ita.coppa_italia ger.dfb_pokal fra.coupe_de_france conmebol.libertadores caf.nations ksa.1 usa.1 mex.1 bel.1 sco.1 gre.1 rus.1 eng.2 ger.2 esp.2 ita.2 k:28 k:79 k:78 k:486 jpn.1 chn.1 ind.1 k:594 k:642 k:10327 k:3676 k:trk k:2 k:1708 k:1707 k:60 k:61 k:62".split(' ')
    private val lands = mapOf("tr" to "TR", "az" to "AZ TR", "en" to "eng", "de" to "DE", "es" to "ES", "fr" to "FR", "it" to "IT", "pt" to "PT BR", "ru" to "RU", "ar" to "SA EG MA", "nl" to "NL", "pl" to "PL", "id" to "ID", "hi" to "IN", "ja" to "JP", "ko" to "KR", "zh" to "CN", "uk" to "UA", "ro" to "RO", "el" to "GR")
    /** Seçili dilin futbol ülkeleri. Telefonun kendi dili de buysa bölgesi öne geçer: Meksika İspanyolcasında Meksika ligi. */
    fun home(): List<String> {
        val g = L.loc.language.let { if (it == "in") "id" else it }; val p = Resources.getSystem().configuration.locales[0]; val own = if (p.language == L.loc.language) (if (p.country == "GB") "eng" else p.country) else ""
        return (listOf(own).filter { o -> leagues.any { it.iso == o && it.slug in top } } + lands[g].orEmpty().split(' ')).filter { it.isNotEmpty() }.distinct()
    }
    /** Dilin en üst ligi ve sıradaki maçları; sezonu bitmişse sonraki ülkeninki. */
    suspend fun first(): Pair<League, List<Fx>>? { for (c in home()) { val l = top.firstNotNullOfOrNull { s -> league(s)?.takeIf { it.iso == c } } ?: continue; val n = season(l.slug, 1800_000).getOrDefault(emptyList()).filter { it.state == 0 && !it.off && it.t > System.currentTimeMillis() }.take(3); if (n.isNotEmpty()) return l to n }; return null }
    fun popular(): List<League> { val h = home(); return top.mapNotNull { league(it) }.filter { it.iso !in h || it.iso.isEmpty() }.take(16) }
    private val ranks = java.util.concurrent.ConcurrentHashMap<String, Int>(); private var rankFor = ""
    fun order(slug: String): Int {
        val g = L.loc.toLanguageTag(); if (rankFor != g) { ranks.clear(); rankFor = g }
        return ranks.getOrPut(slug) {
            val l = league(slug); val h = if (l == null || l.iso.isEmpty()) -1 else home().indexOf(l.iso); val i = top.indexOf(slug); val kid = young(slug + " " + l?.name.orEmpty())
            if (h >= 0 && !kid) -1000 + h * 200 + (if (i >= 0) i else 60 + leagues.indexOf(l).let { if (it < 0) 130 else it / 6 }) else if (i >= 0) i else if (h >= 0) 60 else if (kid || "friendl" in slug || "Hazırlık" in l?.name.orEmpty()) 200 else if (':' in slug) 150 else 100
        }
    }
    /** Çok izlenen takımlar: "öne çıkan maçlar" bunlara ve ligin sırasına göre seçilir. */
    private val big = setOf("432", "436", "1895", "997", "359", "382", "364", "363", "360", "367", "361", "83", "86", "1068", "110", "103", "104", "111", "114", "112", "124", "132", "131", "11420", "160", "176", "167", "174", "437", "1929", "2250", "148", "139", "142", "819", "2029", "874", "5", "16", "929", "817", "8346", "2276", "20232", "256", "257")
    fun weight(f: Fx): Int = (if (f.h.id in big) 40 else 0) + (if (f.a.id in big) 40 else 0) + order(f.slug).let { if (it < 0) 45 - ((it + 1000) / 8).coerceAtMost(40) else (40 - it).coerceAtLeast(0) } + (if (f.state == 1) 15 else 0) - if (f.off) 200 else 0
}

/** Favoriler. Bildirim yalnız buradaki maç ve takımlardan gelir. */
object Fav {
    private var pref: android.content.SharedPreferences? = null
    val teams = mutableStateMapOf<String, Club>(); val matches = mutableStateMapOf<String, Fx>(); val leagues = mutableStateMapOf<String, Boolean>()
    fun init(c: Context) {
        if (pref != null) return; val p = c.getSharedPreferences("fav", Context.MODE_PRIVATE); pref = p
        runCatching {
            val o = JSONObject(p.getString("v", null) ?: return)
            o.optJSONArray("t")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { teams[it.getString("id")] = Club(it.getString("id"), it.getString("n"), it.optString("l")) } }
            o.optJSONArray("m")?.let { a -> for (i in 0 until a.length()) read(a.getJSONObject(i)).let { if (System.currentTimeMillis() - it.t < 3 * 86400_000L) matches[it.id] = it } }
            o.optJSONArray("l")?.let { a -> for (i in 0 until a.length()) leagues[a.getString(i)] = true }
        }
    }
    fun write(f: Fx): JSONObject = JSONObject().put("id", f.id).put("s", f.slug).put("g", f.lgName).put("t", f.t).put("h", f.h.id).put("hn", f.h.name).put("hl", f.h.logo).put("a", f.a.id).put("an", f.a.name).put("al", f.a.logo)
    fun read(o: JSONObject) = Fx(o.getString("id"), o.optString("s"), o.optString("g"), o.optLong("t"), Club(o.optString("h"), o.optString("hn"), o.optString("hl")), Club(o.optString("a"), o.optString("an"), o.optString("al")), 0, 0, 0, "", "")
    private fun save(c: Context) {
        val o = JSONObject().put("t", JSONArray(teams.values.map { JSONObject().put("id", it.id).put("n", it.name).put("l", it.logo) })).put("m", JSONArray(matches.values.map { write(it) })).put("l", JSONArray(leagues.keys.toList()))
        pref?.edit()?.putString("v", o.toString())?.apply(); Alerts.plan(c)
    }
    fun has(f: Fx) = matches.containsKey(f.id) || teams.containsKey(f.h.id) || teams.containsKey(f.a.id)
    fun toggle(c: Context, f: Fx) { if (matches.remove(f.id) == null) matches[f.id] = f; save(c) }
    fun toggle(c: Context, t: Club) { if (teams.remove(t.id) == null) teams[t.id] = t; save(c) }
    fun toggle(c: Context, slug: String) { if (leagues.remove(slug) == null) leagues[slug] = true; save(c) }
}

/** Hat numarası (0 kaleci .. 5 forvet) ve soldan sağa yer; kaynağın mevki kısaltmasından. */
fun spot(pos: String): Pair<Int, Float> {
    val base = pos.substringBefore('-'); val row = when { base == "G" || base == "GK" -> 0; base == "DM" -> 2; base == "AM" -> 4; base.endsWith("B") || base.endsWith("D") -> 1; base.endsWith("M") -> 3; else -> 5 }
    val x = when { pos.endsWith("-L") -> -0.5f; pos.endsWith("-R") -> 0.5f; base.length > 1 && base[0] == 'L' -> -1f; base.length > 1 && base[0] == 'R' -> 1f; else -> 0f }; return row to x
}

// ---- iki kaynağı birleştirme: Android'den bağımsız, test edilebilir ----
private val marks = Regex("\\p{M}"); private val signs = Regex("[^\\p{L}\\p{N}]+"); private val junk = setOf("fk", "fc", "sk", "cf", "sc", "ac", "as", "afc", "if", "bk", "kulubu", "jk", "cd", "ud", "club")
/** Küçük harf, aksansız: "Beşiktaş" -> "besiktas". */
fun plain1(s: String): String = signs.replace(marks.replace(java.text.Normalizer.normalize(s.lowercase(Locale.ROOT).replace('ı', 'i').replace('ł', 'l').replace('ø', 'o').replace('đ', 'd').replace("ß", "ss"), java.text.Normalizer.Form.NFD), ""), " ").trim()
fun key(s: String): String = plain1(s).split(' ').let { l -> l.filter { it !in junk }.ifEmpty { l } }.joinToString("")
private val kids = Regex("kadın|women|\\bu-?\\d\\d|paf|youth|genç|rezerv|reserve|\\(k\\)|\\.w\\.|nwsl|wchamp|wwc|wworld|shebelieves", RegexOption.IGNORE_CASE)
fun young(s: String) = kids.containsMatchIn(s)
private fun near(a: String, b: String): Boolean { val x = key(a); val y = key(b); return x == y || minOf(x.length, y.length) >= 4 && (x.startsWith(y) || y.startsWith(x)) || plain1(a).split(' ').any { p -> p.length > 4 && p !in junk && plain1(b).split(' ').any { it.length > 4 && it.take(5) == p.take(5) } } }
/** İki kaynaktaki aynı maç mı: aynı saat ve aynı takım; takım eşlenmemişse benzer ad. */
fun same(x: Fx, y: Fx): Boolean {
    if (kotlin.math.abs(x.t - y.t) > 1200_000) return false; val h = x.h.id == y.h.id; val a = x.a.id == y.a.id; if (h && a) return true
    return young(x.slug + " " + x.lgName + " " + x.h.name) == young(y.slug + " " + y.lgName + " " + y.h.name) && (h || a || near(x.h.name, y.h.name) && near(x.a.name, y.a.name))
}
/** [e]: ayrıntısı olan kaynak, [m]: skoru hızlı olan. Aynı maç bir kez kalır; daha ileride olanın durumu ve skoru geçerlidir. */
fun blend(e: List<Fx>, m: List<Fx>): List<Fx> {
    val at = m.groupBy { it.t / 1200_000 }; val used = HashSet<String>()
    val r = e.map { y -> val x = ((-1L)..1L).firstNotNullOfOrNull { k -> at[y.t / 1200_000 + k]?.firstOrNull { it.id !in used && same(it, y) } }; if (x == null) y else { used.add(x.id)
        if (x.state < y.state || x.state == 0 && !x.off) y else Fx(y.id, y.slug.ifEmpty { x.slug }, if (y.slug.isEmpty()) x.lgName else y.lgName, y.t, y.h, y.a, x.hs, x.aw, x.state, x.clock.ifEmpty { if (x.state == 1) y.clock else "" }, x.code, if (x.hs == y.hs && x.aw == y.aw) y.last else "") } }
    return r + m.filter { it.id !in used }
}
/** TFF sayfasındaki puan tablosu: sıra, ad, [oynanan, galibiyet, beraberlik, mağlubiyet, attığı, yediği, averaj, puan]. */
fun tffTable(h: String): List<Triple<Int, String, List<Int>>> = Regex("lnkTakim\"[^>]*>\\s*(\\d+)\\.(.*?)</a>(.*?)</tr>", RegexOption.DOT_MATCHES_ALL).findAll(h).mapNotNull { m -> val v = Regex(">\\s*(-?\\d+)\\s*</span>").findAll(m.groupValues[3]).map { it.groupValues[1].toInt() }.toList(); if (v.size < 8) null else Triple(m.groupValues[1].toInt(), m.groupValues[2].replace("&amp;", "&").replace(Regex("&#(\\d+);")) { it.groupValues[1].toInt().toChar().toString() }.trim(), v) }.toList()
/** Grup bağlantıları: numara, ad. */
fun tffGroups(h: String): List<Pair<String, String>> = Regex("grupID=(\\d+)#grp\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL).findAll(h).map { it.groupValues[1] to it.groupValues[2].replace(Regex("<[^>]+>"), "").trim() }.distinct().toList()
