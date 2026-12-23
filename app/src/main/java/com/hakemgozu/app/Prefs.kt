package com.hakemgozu.app

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.res.Resources
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import kotlin.reflect.KProperty

/** Uygulama içi dil: metinler seçilen dilin kaynaklarından gelir, Compose değişimi kendiliğinden izler. */
object L {
    val TAGS = listOf("tr", "en", "de", "es", "fr", "it", "pt", "ru", "ar", "nl", "pl", "az", "id", "hi", "ja", "ko", "zh", "uk", "ro", "el")
    val NAMES = listOf("Türkçe", "English", "Deutsch", "Español", "Français", "Italiano", "Português", "Русский", "العربية", "Nederlands", "Polski", "Azərbaycanca", "Bahasa Indonesia", "हिन्दी", "日本語", "한국어", "中文", "Українська", "Română", "Ελληνικά")
    /** Telefonun dili; desteklenmiyorsa İngilizce. */
    fun phone() = TAGS.indexOf(Resources.getSystem().configuration.locales[0].language.let { if (it == "in") "id" else it }).let { if (it < 0) 1 else it }
    /** Ekran açılmadan (bildirim, alarm) metin gerekince. */
    fun boot(c: Context) { if (res == null) apply(c, TAGS[c.getSharedPreferences("katman", Context.MODE_PRIVATE).getInt("lang", phone())]) }
    private var res by mutableStateOf<Resources?>(null)
    var loc: Locale = Locale.forLanguageTag("tr"); private set
    fun pct(v: Any) = if (loc.language == "tr") "%$v" else "$v%"
    private val memo = HashMap<Int, String>()
    fun apply(c: Context, tag: String) {
        loc = Locale.forLanguageTag(tag); memo.clear()
        res = c.createConfigurationContext(Configuration(c.resources.configuration).apply { setLocale(loc) }).resources
    }
    fun s(id: Int): String { val r = res ?: return ""; return memo.getOrPut(id) { r.getString(id) } }
    fun f(id: Int, vararg a: Any): String = String.format(loc, s(id), *a)
    fun num(v: Float, n: Int): String = String.format(loc, if (n == 0) "%.0f" else "%.1f", v)
}

/** Katman anahtarları, ayarlar ve seçim; Compose ve çizim ortak okur. Seçimler uygulama kapansa da kalır. */
class Opts(private val pref: SharedPreferences) {
    private inner class Sw(private val key: String, def: Boolean = true) {
        private val s = mutableStateOf(pref.getBoolean(key, def))
        operator fun getValue(o: Any?, p: KProperty<*>) = s.value
        operator fun setValue(o: Any?, p: KProperty<*>, v: Boolean) { s.value = v; pref.edit().putBoolean(key, v).apply() }
    }
    private inner class Num(private val key: String, def: Int) {
        private val s = mutableIntStateOf(pref.getInt(key, def))
        operator fun getValue(o: Any?, p: KProperty<*>) = s.intValue
        operator fun setValue(o: Any?, p: KProperty<*>, v: Int) { s.intValue = v; pref.edit().putInt(key, v).apply() }
    }
    // sahanın üstüne çizilenler
    var rings by Sw("rings"); var tags by Sw("tags"); var ball by Sw("ball"); var predict by Sw("predict"); var trails by Sw("trails"); var passes by Sw("passes"); var shape by Sw("shape", false); var scan by Sw("scan")
    // ekrandaki kutular ve tuşlar
    var radar by Sw("radar"); var score by Sw("score"); var poss by Sw("poss"); var fps by Sw("fps"); var zoom by Sw("zoom"); var banner by Sw("banner")
    var bVar by Sw("bVar"); var bMatch by Sw("bMatch"); var bWhistle by Sw("bWhistle"); var bPhoto by Sw("bPhoto"); var bRec by Sw("bRec")
    // ayarlar
    var lang by Num("lang", L.phone())
    /** 0 otomatik, 1 yatay, 2 dikey. */
    var orient by Num("orient", 0)
    var accent by Num("accent", 0); var marker by Num("marker", 0); var textPct by Num("textPct", 100); var mph by Sw("mph", false)
    /** Maç ekranındaki tuş, radar ve etiketlerin boyutu (%). */
    var uiPct by Num("uiPct", 72)
    var quality by Num("quality", 0); var sense by Num("sense", 50); var ballSense by Num("ballSense", 50)
    var haptic by Sw("haptic")
    var halfMin by Num("halfMin", 3); var kitA by Num("kitA", 0); var kitB by Num("kitB", 1); var night by Sw("night"); var camMode by Num("camMode", 0)
    /** Yalnız tuşları gizler; tespitler, radar ve skor ekranda kalır. */
    var clean by mutableStateOf(false); var settings by mutableStateOf(false)
    var wall by mutableStateOf(false); var offside by mutableIntStateOf(0); var speed by mutableFloatStateOf(1f)
    /** Kaydın başladığı an (ms); 0: kayıt yok. */
    var recAt by mutableLongStateOf(0L)
    var locked by mutableIntStateOf(-1); var uiFps by mutableFloatStateOf(0f)
    var replaying by mutableStateOf(false); var replayPos by mutableFloatStateOf(0f); var replayRun by mutableStateOf(true)

    fun defaults() {
        rings = true; tags = true; ball = true; predict = true; trails = true; passes = true; shape = false; scan = true; radar = true; score = true; poss = true; fps = true; zoom = true; banner = true
        bVar = true; bMatch = true; bWhistle = true; bPhoto = true; bRec = true; orient = 0; accent = 0; marker = 0; textPct = 100; uiPct = 72; mph = false; quality = 0; sense = 50; ballSense = 50; haptic = true
        halfMin = 3; kitA = 0; kitB = 1; night = true
    }
    fun kmh(v: Float) = L.num(if (mph) v * 0.6214f else v, 0) + " " + if (mph) "mph" else L.s(R.string.u_kmh)
}
