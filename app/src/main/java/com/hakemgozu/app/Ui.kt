package com.hakemgozu.app

import android.content.SharedPreferences
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

internal val Ink = Color(Theme.INK); internal val Paper = Color(Theme.PAPER); internal val Lime get() = Color(Theme.LIME); internal val Amber = Color(Theme.REF); internal val Red = Color(0xFFFF3B4E)
private val Panel = Ink.copy(alpha = 0.8f); internal val Dim = Paper.copy(alpha = 0.72f)
private val Barlow = FontFamily(Font(R.font.barlow_medium, FontWeight.Medium), Font(R.font.barlow_semibold, FontWeight.SemiBold), Font(R.font.barlow_bold, FontWeight.Bold))
internal fun st(s: Int, w: FontWeight = FontWeight.SemiBold, c: Color = Paper) = TextStyle(fontFamily = Barlow, fontWeight = w, fontSize = s.sp, color = c, fontFeatureSettings = "tnum", lineHeight = (s * 1.15f).sp)
@Composable internal fun t(id: Int) = L.s(id)

/** Maç durumu: skor, saat, kartlar, olay listesi. Uygulama kapanırsa kaldığı yerden sürer. */
class Match(private val pref: SharedPreferences) {
    var home by mutableStateOf(true); var goals by mutableStateOf(listOf(0, 0)); var log by mutableStateOf(listOf<String>())
    var acc by mutableLongStateOf(0L); var since by mutableLongStateOf(0L); var half by mutableIntStateOf(1); var now by mutableLongStateOf(System.currentTimeMillis())
    var demo by mutableStateOf(false); var askPerm = false
    var banner by mutableStateOf<Triple<String, Int, Long>?>(null); var dialog by mutableStateOf<String?>(null)
    var panel by mutableIntStateOf(0); var voice by mutableStateOf(false); var playing by mutableStateOf(false); var topShot by mutableFloatStateOf(0f)
    private var shotSaid = 0L

    init {
        if (System.currentTimeMillis() - pref.getLong("t", 0) < 4 * 3600_000L) {
            goals = listOf(pref.getInt("a", 0), pref.getInt("b", 0)); acc = pref.getLong("acc", 0); since = pref.getLong("since", 0); half = pref.getInt("half", 1)
            log = pref.getString("log", "").orEmpty().split('\n').filter { it.isNotBlank() }
        }
    }
    fun save() = pref.edit().putLong("t", System.currentTimeMillis()).putInt("a", goals[0]).putInt("b", goals[1]).putLong("acc", acc).putLong("since", since).putInt("half", half).putString("log", log.joinToString("\n")).apply()

    val elapsed get() = acc + if (since > 0) (now - since).coerceAtLeast(0) else 0
    val clock: String get() { val s = elapsed / 1000; return String.format(L.loc, "%02d:%02d", s / 60, s % 60) }
    fun enter(h: Boolean) { home = h; demo = false; result = false; panel = 0; banner = null; topShot = 0f; playing = false }
    fun toggleClock() { now = System.currentTimeMillis(); if (since > 0) { acc = elapsed; since = 0 } else since = now; save() }
    fun nextHalf() { half = if (half == 1) 2 else 1; since = 0; acc = if (half == 2) 45 * 60_000L else 0; note(L.s(if (half == 2) R.string.half2 else R.string.half1)); save() }
    fun reset() { goals = listOf(0, 0); acc = 0; since = 0; half = 1; log = emptyList(); topShot = 0f; save() }
    fun goal(t: Int, d: Int) { val v = (goals[t] + d).coerceIn(0, 99); if (v == goals[t]) return; goals = goals.toMutableList().also { it[t] = v }; note(L.s(if (d > 0) R.string.goal else R.string.goal_off) + ", " + name(t) + "  ${goals[0]}-${goals[1]}"); save() }
    fun note(s: String) { log = (listOf("$clock  $s") + log).take(40); save() }
    fun show(s: String, c: Int) { banner = Triple(s, c, System.nanoTime()) }
    var result by mutableStateOf(false); private var lastBig = 0L
    lateinit var opt: Opts
    /** [sim]: demo maçı olayları; gerçek görüntüde null. */
    fun event(e: Event, say: (String) -> Unit, whistle: (Int) -> Unit, sim: Sim?) {
        val now = System.nanoTime(); val big = { t: Int, c: Int -> lastBig = now; show(L.s(t), c); say(L.s(t)) }
        val col = if (sim != null && e.team in 0..1) Theme.PAPER else Theme.PAPER
        when (e.type) {
            Ev.SHOT -> { if (e.value > topShot) topShot = e.value; if (sim == null || e.value > 95) { show(L.f(R.string.e_shot, opt.kmh(e.value)), Theme.HOT); if (now - shotSaid > 4_000_000_000L) { shotSaid = now; say(opt.kmh(e.value)) } } }
            Ev.GOAL -> { lastBig = now; whistle(1); show(L.s(R.string.e_goal) + "  ${sim!!.goals[0]} - ${sim.goals[1]}", Theme.LIME); say(L.s(R.string.e_goal)) }
            Ev.SAVE -> big(R.string.e_save, col); Ev.POST -> big(R.string.e_post, Theme.HOT)
            Ev.HALF -> { whistle(2); big(R.string.e_half, Theme.REF) }
            Ev.END -> { whistle(3); big(R.string.e_end, Theme.REF); result = true }
            Ev.CORNER -> show(L.s(R.string.e_corner), col); Ev.GOALKICK -> show(L.s(R.string.e_goalkick), col); Ev.THROW -> show(L.s(R.string.e_throw), col)
            else -> {}
        }
    }
    companion object { fun name(t: Int) = L.s(if (t == 0) R.string.home_team else R.string.away_team) }
}

@Composable
fun App(a: MainActivity) = key(a.opt.accent) { Root(a) }

@Composable
private fun Root(a: MainActivity) {
    val m = a.match
    LaunchedEffect(Unit) {
        while (true) {
            val before = m.elapsed; m.now = System.currentTimeMillis(); val end = if (m.half == 1) 45 * 60_000L else 90 * 60_000L
            if (m.since > 0 && before < end && m.elapsed >= end) { a.whistle(if (m.half == 1) 2 else 3); m.show(L.s(if (m.half == 1) R.string.t45 else R.string.t90), Theme.REF) }
            delay(250)
        }
    }
    LaunchedEffect(m.banner) { if (m.banner != null) { delay(2200); m.banner = null } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val port = maxHeight > maxWidth
        AnimatedVisibility(m.home, enter = fadeIn(tween(250)), exit = fadeOut(tween(200))) { Scaled(if (port) 0.88f else 0.78f) { Home(a, port) } }
        AnimatedVisibility(!m.home, enter = fadeIn(tween(250)), exit = fadeOut(tween(200))) { Scaled(a.opt.uiPct / 100f) { if (a.opt.replaying) Replay(a, port) else Live(a, port) } }
        AnimatedVisibility(a.opt.settings, enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 12 }, exit = fadeOut(tween(150))) { Scaled(0.88f) { Settings(a, port) } }
        AnimatedVisibility(a.footOpen, enter = fadeIn(tween(200)) + slideInVertically(spring(1f, 450f)) { it / 5 }, exit = fadeOut(tween(160)) + slideOutVertically(tween(200)) { it / 6 }) { Scaled(0.94f) { Foot(a, a.footMatch) { a.foot(false) } } }
        m.dialog?.let { s ->
            Box(Modifier.fillMaxSize().background(Ink.copy(alpha = 0.7f)).clickable(remember { MutableInteractionSource() }, null) { m.dialog = null; m.askPerm = false }, Alignment.Center) {
                Column(Modifier.padding(16.dp).widthIn(max = 420.dp).background(Color(0xFF16201A), RoundedCornerShape(16.dp)).padding(22.dp)) {
                    Text(s, style = st(19, FontWeight.Medium)); Spacer(Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Btn(t(R.string.ok), fill = Lime, ink = Ink) { m.dialog = null; m.askPerm = false }; if (m.askPerm) Btn(t(R.string.open_settings)) { m.dialog = null; m.askPerm = false; a.openSettings() } }
                }
            }
        }
    }
    if (!a.splash) AnimatedVisibility(remember { androidx.compose.animation.core.MutableTransitionState(!a.permitsDone) }.apply { targetState = !a.permitsDone }, exit = fadeOut(tween(220))) { Scaled(0.94f) { Permits(a) { a.finishPermits() } } }
    if (a.splash) Splash { a.splash = false }
    BackHandler(!m.home || m.dialog != null || a.opt.settings) { when { m.dialog != null -> m.dialog = null; a.opt.settings -> a.opt.settings = false; a.opt.replaying -> a.ar.endReplay(); a.opt.clean -> a.opt.clean = false; m.panel != 0 -> m.panel = 0; else -> a.home() } }
}

/** İçindeki her şeyi (tuş, yazı, boşluk) aynı oranda küçültür. */
@Composable
private fun Scaled(k0: Float, body: @Composable () -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    // telefonun boyu ve "ekran yakınlaştırma" ayarı ne olursa olsun arayüz ekranın aynı oranını kaplar
    val d = androidx.compose.ui.platform.LocalDensity.current; val k = k0 * uiScale(minOf(maxWidth, maxHeight).value)
    CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density * k, d.fontScale.coerceAtMost(1.15f)), content = body)
}
/** Çentik ve alttaki hareket çubuğu: tuşlar ikisinin de altına girmez. */
@Composable internal fun safe() = WindowInsets.displayCutout.union(WindowInsets.mandatorySystemGestures.only(WindowInsetsSides.Bottom))

@Composable
private fun Home(a: MainActivity, port: Boolean) {
    val top = @Composable { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Live Football", Modifier.weight(1f), style = st(30, FontWeight.Bold), maxLines = 1); Key(I.GEAR, t(R.string.settings), Paper.copy(alpha = 0.12f)) { a.opt.settings = true } } }
    val pitch = @Composable { Text(t(R.string.home_sub), style = st(if (port) 21 else 20, FontWeight.SemiBold), modifier = Modifier.widthIn(max = 400.dp)) }
    val acts = @Composable {
        Tile(I.CAM, t(R.string.live_t), t(R.string.live_s), true) { a.live(Mode.CAMERA) }
        Row(Modifier.height(IntrinsicSize.Max), Arrangement.spacedBy(8.dp)) {
            val m = Modifier.weight(1f).fillMaxHeight(); Small(I.TV, t(R.string.tv_t), m) { a.live(Mode.TV) }; Small(I.FILM, t(R.string.video_t), m) { a.pick() }; Small(I.PLAY, t(R.string.watch_t), m) { a.demo() }
        }
        Tile(I.BOARD, t(R.string.foot_t), t(R.string.foot_s), false) { a.foot(true) }
    }
    // üst yarı açık kalır: arkada canlı tespit çalışırken görünür
    if (port) Column(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Ink.copy(alpha = 0.72f), 0.16f to Ink.copy(alpha = 0.05f), 0.4f to Ink.copy(alpha = 0.12f), 0.5f to Ink.copy(alpha = 0.55f), 0.62f to Ink.copy(alpha = 0.94f), 1f to Ink)).windowInsetsPadding(safe()).padding(horizontal = 18.dp, vertical = 14.dp)) {
        top(); Column(Modifier.weight(1f).verticalScroll(rememberScrollState(), reverseScrolling = true), Arrangement.spacedBy(8.dp, Alignment.Bottom)) { pitch(); Spacer(Modifier.height(6.dp)); acts() }
    } else Row(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Ink.copy(alpha = 0.5f), 0.4f to Ink.copy(alpha = 0.15f), 0.62f to Ink.copy(alpha = 0.92f), 1f to Ink)).windowInsetsPadding(safe()).padding(horizontal = 26.dp, vertical = 14.dp), Arrangement.spacedBy(24.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight()) { Text("Live Football", style = st(34, FontWeight.Bold), maxLines = 1); Spacer(Modifier.weight(1f)); pitch() }
        Column(Modifier.width(370.dp).fillMaxHeight().verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) { acts() }
        Key(I.GEAR, t(R.string.settings), Paper.copy(alpha = 0.12f)) { a.opt.settings = true }
    }
}

/** 24x24 simgeler. */
internal object I {
    const val BACK = "M20,11H7.83l5.59,-5.59L12,4l-8,8 8,8 1.41,-1.41L7.83,13H20v-2z"
    const val LAYERS = "M11.99,18.54l-7.37,-5.73L3,14.07l9,7 9,-7 -1.63,-1.27zM12,16l7.36,-5.73L21,9l-9,-7 -9,7 1.63,1.27z"
    const val FULL = "M7,14H5v5h5v-2H7v-3zM5,10h2V7h3V5H5v5zM17,17h-3v2h5v-5h-2v3zM14,5v2h3v3h2V5h-5z"
    const val CAM = "M8.8,12a3.2,3.2 0 1,0 6.4,0a3.2,3.2 0 1,0 -6.4,0zM9,2L7.17,4H4c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V6c0,-1.1 -0.9,-2 -2,-2h-3.17L15,2H9zM12,17c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5 5,2.24 5,5 -2.24,5 -5,5z"
    const val VAR = "M12,5V1L7,6l5,5V7c3.31,0 6,2.69 6,6s-2.69,6 -6,6 -6,-2.69 -6,-6H4c0,4.42 3.58,8 8,8s8,-3.58 8,-8 -3.58,-8 -8,-8z"
    const val WHISTLE = "M8.5,7H22v4.2h-7.1A6.5,6.5 0 1,1 8.5,7zM8.5,10.6a2.9,2.9 0 1,0 0,5.8a2.9,2.9 0 1,0 0,-5.8z"
    const val BOARD = "M4,5h16a2,2 0 0,1 2,2v10a2,2 0 0,1 -2,2H4a2,2 0 0,1 -2,-2V7a2,2 0 0,1 2,-2zM4,7v10h7V7zM13,7v10h7V7z"
    const val TV = "M21,3H3c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h5v2h8v-2h5c1.1,0 2,-0.9 2,-2V5c0,-1.1 -0.9,-2 -2,-2zM21,17H3V5h18v12z"
    const val FILM = "M4,4h16a2,2 0 0,1 2,2v12a2,2 0 0,1 -2,2H4a2,2 0 0,1 -2,-2V6a2,2 0 0,1 2,-2zM10,8v8l6,-4z"
    const val PLAY = "M8,5v14l11,-7z"
    const val PAUSE = "M6,19h4V5H6v14zM14,5v14h4V5h-4z"
    const val MAN = "M12,12c2.21,0 4,-1.79 4,-4s-1.79,-4 -4,-4 -4,1.79 -4,4 1.79,4 4,4zM12,14c-2.67,0 -8,1.34 -8,4v2h16v-2c0,-2.66 -5.33,-4 -8,-4z"
    const val GEAR = "M19.14,12.94c0.04,-0.3 0.06,-0.61 0.06,-0.94c0,-0.32 -0.02,-0.64 -0.07,-0.94l2.03,-1.58c0.18,-0.14 0.23,-0.41 0.12,-0.61l-1.92,-3.32c-0.12,-0.22 -0.37,-0.29 -0.59,-0.22l-2.39,0.96c-0.5,-0.38 -1.03,-0.7 -1.62,-0.94L14.4,2.81c-0.04,-0.24 -0.24,-0.41 -0.48,-0.41h-3.84c-0.24,0 -0.43,0.17 -0.47,0.41L9.25,5.35C8.66,5.59 8.12,5.92 7.63,6.29L5.24,5.33c-0.22,-0.08 -0.47,0 -0.59,0.22L2.74,8.87C2.62,9.08 2.66,9.34 2.86,9.48l2.03,1.58C4.84,11.36 4.8,11.69 4.8,12s0.02,0.64 0.07,0.94l-2.03,1.58c-0.18,0.14 -0.23,0.41 -0.12,0.61l1.92,3.32c0.12,0.22 0.37,0.29 0.59,0.22l2.39,-0.96c0.5,0.38 1.03,0.7 1.62,0.94l0.36,2.54c0.05,0.24 0.24,0.41 0.48,0.41h3.84c0.24,0 0.44,-0.17 0.47,-0.41l0.36,-2.54c0.59,-0.24 1.13,-0.56 1.62,-0.94l2.39,0.96c0.22,0.08 0.47,0 0.59,-0.22l1.92,-3.32c0.12,-0.22 0.07,-0.47 -0.12,-0.61L19.14,12.94zM12,15.6c-1.98,0 -3.6,-1.62 -3.6,-3.6s1.62,-3.6 3.6,-3.6s3.6,1.62 3.6,3.6S13.98,15.6 12,15.6z"
}
@Composable
internal fun Ico(d: String, c: Color, size: androidx.compose.ui.unit.Dp = 22.dp, mod: Modifier = Modifier) {
    val p = remember(d) { androidx.compose.ui.graphics.vector.PathParser().parsePathString(d).toPath().apply { fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd } }
    androidx.compose.foundation.Canvas(mod.size(size)) { val k = this.size.width / 24f; drawContext.canvas.save(); drawContext.canvas.scale(k, k); drawPath(p, c); drawContext.canvas.restore() }
}
/** Basınca küçülen, ortak dokunma davranışı. */
@Composable
private fun Modifier.press(on: () -> Unit, shape: androidx.compose.ui.graphics.Shape, bg: Color): Modifier {
    val src = remember { MutableInteractionSource() }; val pr by src.collectIsPressedAsState(); val s by animateFloatAsState(if (pr) 0.94f else 1f, spring(0.55f, 700f), label = ""); val b by animateColorAsState(bg, label = "")
    return graphicsLayer { scaleX = s; scaleY = s }.clip(shape).background(b).clickable(src, null, role = Role.Button, onClick = on)
}
/** Yuvarlak simge tuşu. */
@Composable
internal fun Key(d: String, name: String, bg: Color = Panel, mod: Modifier = Modifier, ink: Color = Paper, size: Int = 48, on: () -> Unit) =
    Box(mod.press(on, CircleShape, bg).size(size.dp).semantics { contentDescription = name }, Alignment.Center) { Ico(d, ink) }
@Composable
private fun Tile(d: String, a: String, b: String, main: Boolean, on: () -> Unit) = Row(Modifier.fillMaxWidth().press(on, RoundedCornerShape(18.dp), if (main) Lime else Color(0xFF1B2620)).padding(horizontal = 18.dp, vertical = if (main) 16.dp else 12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
    Ico(d, if (main) Ink else Lime, if (main) 30.dp else 24.dp)
    Column(Modifier.weight(1f)) { Text(a, style = st(if (main) 25 else 19, FontWeight.Bold, if (main) Ink else Paper)); Text(b, style = st(15, FontWeight.Medium, if (main) Ink.copy(alpha = 0.78f) else Dim)) }
}
@Composable
private fun Small(d: String, a: String, mod: Modifier, on: () -> Unit) = Column(mod.press(on, RoundedCornerShape(18.dp), Color(0xFF1B2620)).padding(horizontal = 8.dp, vertical = 14.dp), Arrangement.spacedBy(7.dp), Alignment.CenterHorizontally) {
    Ico(d, Lime, 24.dp); Text(a, style = st(16, FontWeight.SemiBold).copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), maxLines = 2)
}

@Composable
internal fun Btn(t: String, modifier: Modifier = Modifier, fill: Color = Paper.copy(alpha = 0.12f), ink: Color = Paper, on: () -> Unit) {
    val src = remember { MutableInteractionSource() }; val pr by src.collectIsPressedAsState(); val s by animateFloatAsState(if (pr) 0.94f else 1f, spring(stiffness = Spring.StiffnessMedium), label = ""); val bg by animateColorAsState(fill, label = "")
    Box(modifier.graphicsLayer { scaleX = s; scaleY = s }.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).clip(RoundedCornerShape(12.dp)).background(bg).clickable(src, null, role = Role.Button, onClick = on).padding(horizontal = 14.dp), Alignment.Center) { Text(t, style = st(17, c = ink), maxLines = 1) }
}

/** Kaydı başlatır; kayıttayken geçen süreyi gösterir ve durdurur. */
@Composable
private fun RecBtn(a: MainActivity, mod: Modifier) {
    val at = a.opt.recAt; var s by remember { mutableLongStateOf(0L) }
    LaunchedEffect(at) { while (at != 0L) { s = (android.os.SystemClock.elapsedRealtime() - at) / 1000; delay(250) } }
    val on = at != 0L; val k by animateFloatAsState(if (on) 1f else 0f, spring(0.7f, 500f), label = "")
    Column(mod, Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
        Box(Modifier.press({ a.record() }, CircleShape, Ink.copy(alpha = 0.35f)).size(66.dp).border(3.5.dp, Paper, CircleShape).semantics { contentDescription = L.s(if (on) R.string.rec_stop else R.string.rec) }, Alignment.Center) { Box(Modifier.size((50 - 24 * k).dp).background(Red, RoundedCornerShape((25 - 19 * k).dp))) }
        if (on) Text(String.format(L.loc, "%d:%02d", s / 60, s % 60), Modifier.background(Red, RoundedCornerShape(7.dp)).padding(horizontal = 7.dp, vertical = 1.dp), style = st(14, FontWeight.Bold))
    }
}

private class Snap(val poss: Float, val pass: IntArray, val col: IntArray, val ms: Float, val hz: Float, val flow: Float, val status: String, val goals: IntArray, val clock: Float, val half: Int, val shots: IntArray, val men: Int, val ball: Boolean)

@Composable
private fun Live(a: MainActivity, port: Boolean) {
    val m = a.match; val o = a.opt; val e = a.eng
    fun read(): Snap { val s = e.scene; val q = a.ar.sim; return Snap(s.possession, s.passes, s.teamColor, e.inferMs, e.analysisFps, e.flowFps, e.status, q?.goals?.copyOf() ?: IntArray(2), q?.let { it.clock + if (it.half == 2) it.halfLen else 0f } ?: 0f, q?.half ?: 1, q?.shots?.copyOf() ?: IntArray(2), s.players.size, s.ball != null) }
    val snap by produceState(read()) { while (true) { value = read(); delay(200) } }
    val demo = m.demo; val cam = e.mode == Mode.CAMERA || e.mode == Mode.TV
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { if (m.panel != 0) m.panel = 0 else a.ar.tap(it.x, it.y) } }.pointerInput(Unit) { detectTransformGestures { _, _, z, _ -> if (z != 1f) a.zoom(e.zoom * z) } }) {
        val inner = Modifier.fillMaxSize().windowInsetsPadding(safe()).padding(12.dp)
        val keys = !o.clean
        Box(inner) {
            if (!keys) Row(Modifier.align(Alignment.BottomEnd), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (o.recAt != 0L) RecBtn(a, Modifier)
                Key(I.FULL, t(R.string.show), Ink.copy(alpha = 0.4f), ink = Paper.copy(alpha = 0.8f)) { o.clean = false }
            }
            Row(Modifier.align(Alignment.TopStart), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (keys) Key(I.BACK, t(R.string.exit)) { a.home() }
                if (o.fps) Status(snap, o.uiFps.toInt(), demo)
                if (o.score && !port) Score(a, snap, Modifier)
            }
            if (o.score && port) Score(a, snap, Modifier.align(Alignment.TopCenter).padding(top = 58.dp))
            AnimatedVisibility(m.banner != null && o.banner, Modifier.align(Alignment.TopCenter).padding(top = if (port) 122.dp else 62.dp), enter = slideInVertically(spring(0.6f, 500f)) { -it } + scaleIn(spring(0.6f, 500f), 0.85f) + fadeIn(), exit = slideOutVertically { -it / 2 } + fadeOut()) {
                var last by remember { mutableStateOf(m.banner) }; if (m.banner != null) last = m.banner
                last?.let { Text(it.first, Modifier.background(Color(it.second), RoundedCornerShape(10.dp)).padding(horizontal = 18.dp, vertical = 7.dp), style = st(24, FontWeight.Bold, Ink)) }
            }
            val tog = { n: Int -> m.panel = if (m.panel == n) 0 else n }
            // ayar tuşları üst köşede, çekim tuşları sağ ortada (kamera düzeni): sahanın üstü açık kalır
            val panel = @Composable { d: String, id: Int, n: Int -> Key(d, t(id), if (m.panel == n) Lime else Panel, ink = if (m.panel == n) Ink else Paper) { tog(n) } }
            if (keys) Row(Modifier.align(Alignment.TopEnd), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (demo) panel(I.CAM, R.string.camera, 3) else { if (o.bWhistle) Key(I.WHISTLE, t(R.string.whistle)) { a.whistle(1) }; if (o.bMatch) panel(I.BOARD, R.string.match, 1) }
                panel(I.LAYERS, R.string.layers, 2)
                Key(I.FULL, t(R.string.hide)) { m.panel = 0; o.clean = true }
            }
            if (keys && m.panel == 0) Column(Modifier.align(Alignment.CenterEnd).padding(top = 34.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                if (demo) Key(if (m.playing) I.PAUSE else I.PLAY, t(if (m.playing) R.string.pause else R.string.play)) { a.pauseDemo() } else if (o.bPhoto) Key(I.CAM, t(R.string.photo)) { a.photo() }
                if (o.bRec || o.recAt != 0L) RecBtn(a, Modifier)
                if (o.bVar) Key(I.VAR, "VAR", ink = Lime) { m.panel = 0; if (!a.ar.startReplay()) m.show(L.s(R.string.wait_replay), Theme.PAPER) }
            }
            if (demo) { if (o.poss) Possession(snap, Modifier.align(Alignment.BottomStart).padding(bottom = if (port) 40.dp else 0.dp)) }
            else Column(Modifier.align(Alignment.BottomCenter), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (keys && cam && o.zoom) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { var z by remember { mutableFloatStateOf(1f) }; LaunchedEffect(Unit) { while (true) { z = e.zoom; delay(200) } }; for (k in listOf(1f, 2f, 4f)) { val on = kotlin.math.abs(z - k) < 0.15f; Btn("${k.toInt()}x", fill = if (on) Paper else Panel, ink = if (on) Ink else Paper) { a.zoom(k); z = e.zoom } } }
                if (e.mode == Mode.VIDEO) { if (keys) VideoBar(a) } else if (o.poss) Possession(snap, Modifier)
            }
            AnimatedVisibility(m.panel != 0, Modifier.align(if (port) Alignment.BottomCenter else Alignment.BottomEnd).padding(top = if (port) 0.dp else 58.dp), enter = slideInHorizontally(spring(0.85f, 600f)) { if (port) 0 else it / 3 } + fadeIn(), exit = slideOutHorizontally(tween(150)) { if (port) 0 else it / 4 } + fadeOut(tween(120))) {
                var p by remember { mutableIntStateOf(m.panel) }; if (m.panel != 0) p = m.panel
                Column((if (port) Modifier.fillMaxWidth().fillMaxHeight(0.62f) else Modifier.width(336.dp).fillMaxHeight()).clip(RoundedCornerShape(16.dp)).background(Ink.copy(alpha = 0.95f)).pointerInput(Unit) { detectTapGestures { } }.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { if (port) Btn(t(R.string.close), Modifier.align(Alignment.End)) { m.panel = 0 }; when (p) { 1 -> MatchPanel(a); 3 -> CamPanel(a); else -> Layers(a) } }
            }
            if (m.result) Box(Modifier.align(Alignment.Center).background(Ink.copy(alpha = 0.94f), RoundedCornerShape(18.dp)).padding(24.dp)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(t(R.string.e_end), style = st(20, c = Dim)); Text("${snap.goals[0]} - ${snap.goals[1]}", style = st(56, FontWeight.Bold))
                    Text("${t(R.string.shots)} ${snap.shots[0]} - ${snap.shots[1]}   ${t(R.string.passes)} ${snap.pass[0]} - ${snap.pass[1]}   ${L.pct((snap.poss * 100).toInt())}", style = st(16, FontWeight.Medium, Dim))
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Btn(t(R.string.again), fill = Lime, ink = Ink) { m.result = false; a.ar.sim?.rematch() }; Btn(t(R.string.exit)) { a.home() } }
                }
            }
        }
    }
}

/** Canlı tespit göstergesi: izlenen oyuncu sayısı, top görülüyor mu, akıcılık. */
@Composable
private fun Status(s: Snap, fps: Int, demo: Boolean) = Row(Modifier.height(48.dp).background(Panel, RoundedCornerShape(24.dp)).padding(horizontal = 15.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
    if (!demo && (s.status == "!" || s.status.isEmpty())) Text(t(if (s.status == "!") R.string.ai_fail else R.string.loading), style = st(15, FontWeight.SemiBold, if (s.status == "!") Red else Dim), maxLines = 1)
    else {
        val b by animateColorAsState(if (s.ball) Lime else Paper.copy(alpha = 0.3f), label = "")
        Ico(I.MAN, if (s.men > 0) Lime else Paper.copy(alpha = 0.3f), 18.dp); Text("${s.men}", style = st(17, FontWeight.Bold)); Spacer(Modifier.width(3.dp))
        Box(Modifier.size(14.dp).border(3.dp, b, CircleShape)); Spacer(Modifier.width(3.dp))
    }
    Text("$fps FPS", style = st(14, FontWeight.SemiBold, if (fps >= 50) Dim else Amber), maxLines = 1)
}

@Composable
private fun CamPanel(a: MainActivity) {
    val o = a.opt
    Head(t(R.string.camera))
    Pick(listOf(R.string.cam_tv, R.string.cam_ref, R.string.cam_player, R.string.cam_drone, R.string.cam_goal).map { t(it) }, o.camMode) { o.camMode = it }
    Head(t(R.string.play)); Pick(listOf("0.25x", "0.5x", "1x", "2x"), listOf(0.25f, 0.5f, 1f, 2f).indexOf(o.speed)) { o.speed = listOf(0.25f, 0.5f, 1f, 2f)[it] }
    Btn(t(R.string.photo), Modifier.fillMaxWidth()) { a.photo() }
    DemoSettings(a)
}

@Composable
private fun DemoSettings(a: MainActivity) {
    val o = a.opt
    Head(t(R.string.s_len)); Pick(listOf("2", "3", "5", "10"), listOf(2, 3, 5, 10).indexOf(o.halfMin)) { o.halfMin = listOf(2, 3, 5, 10)[it] }
    val kits = Sim.KITS.map { Color(it or 0xFF000000.toInt()) }
    Head(t(R.string.s_kita)); Dots(kits, o.kitA) { if (it != o.kitB) o.kitA = it }
    Head(t(R.string.s_kitb)); Dots(kits, o.kitB) { if (it != o.kitA) o.kitB = it }
    Tog(t(R.string.s_night), o.night) { o.night = it }
}

@Composable internal fun Head(s: String) = Text(s, Modifier.padding(top = 6.dp), style = st(15, FontWeight.Medium, Lime))
@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun Pick(l: List<String>, sel: Int, on: (Int) -> Unit) = FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) { for ((i, s) in l.withIndex()) Btn(s, fill = if (i == sel) Paper else Paper.copy(alpha = 0.12f), ink = if (i == sel) Ink else Paper) { on(i) } }
@OptIn(ExperimentalLayoutApi::class)
@Composable private fun Dots(l: List<Color>, sel: Int, on: (Int) -> Unit) = FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) { for ((i, c) in l.withIndex()) Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.RadioButton) { on(i) }.semantics { contentDescription = "${i + 1}" }, Alignment.Center) { Box(Modifier.size(if (i == sel) 40.dp else 30.dp).background(c, CircleShape).border(if (i == sel) 3.dp else 1.dp, if (i == sel) Paper else Paper.copy(alpha = 0.4f), CircleShape)) } }

@Composable
private fun Settings(a: MainActivity, port: Boolean) {
    val o = a.opt
    Column(Modifier.fillMaxSize().background(Ink).pointerInput(Unit) { detectTapGestures { } }.windowInsetsPadding(safe()).padding(horizontal = if (port) 18.dp else 32.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 720.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text(t(R.string.settings), Modifier.weight(1f), style = st(32, FontWeight.Bold)); Btn(t(R.string.close), fill = Lime, ink = Ink) { o.settings = false } }
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Head(t(R.string.s_lang)); Pick(L.NAMES, o.lang) { a.language(it) }
            Head(t(R.string.s_orient)); Pick(listOf(t(R.string.auto), t(R.string.o_land), t(R.string.o_port)), o.orient) { o.orient = it; a.orient() }
            Title(t(R.string.s_detect))
            Pick(listOf(t(R.string.auto), t(R.string.q_fast), t(R.string.q_fine)), o.quality) { o.quality = it; a.tune() }
            Text(L.f(R.string.s_sense, L.pct(o.sense)), style = st(17)); Bar(o.sense.toFloat(), 0f..100f) { o.sense = it.toInt(); a.tune() }
            Text(L.f(R.string.s_ballsense, L.pct(o.ballSense)), style = st(17)); Bar(o.ballSense.toFloat(), 0f..100f) { o.ballSense = it.toInt(); a.tune() }
            Text(t(R.string.s_sense_hint), style = st(14, FontWeight.Medium, Dim))
            Title(t(R.string.s_look))
            Head(t(R.string.s_accent)); Dots(Theme.ACCENTS.map { Color(it) }, o.accent) { a.accent(it) }
            Head(t(R.string.s_ring)); Pick(listOf(t(R.string.r_ring), t(R.string.r_glow), t(R.string.r_box), t(R.string.r_arrow)), o.marker) { o.marker = it }
            Text(L.f(R.string.s_ui, L.pct(o.uiPct)), style = st(17)); Bar(o.uiPct.toFloat(), 55f..120f) { o.uiPct = it.toInt() }
            Text(L.f(R.string.s_text, L.pct(o.textPct)), style = st(17)); Bar(o.textPct.toFloat(), 80f..150f) { o.textPct = it.toInt() }
            Head(t(R.string.s_unit)); Pick(listOf(t(R.string.u_kmh), "mph"), if (o.mph) 1 else 0) { o.mph = it == 1 }
            Title(t(R.string.s_demo)); DemoSettings(a)
            Title(t(R.string.other))
            Tog(t(R.string.voice), a.match.voice) { a.match.voice = it; if (it) a.say(L.s(R.string.voice_on)) }
            Tog(t(R.string.s_haptic), o.haptic) { o.haptic = it }
            Btn(t(R.string.s_defaults), Modifier.fillMaxWidth()) { o.defaults(); a.accent(0); a.orient(); a.tune() }
            Text("Live Football ${BuildConfig.VERSION_NAME}", style = st(14, FontWeight.Medium, Dim))
        }
    }
}
@Composable private fun Title(s: String) = Text(s, Modifier.padding(top = 14.dp), style = st(22, FontWeight.Bold))

@Composable
private fun Score(a: MainActivity, s: Snap, mod: Modifier) {
    val m = a.match
    Row(mod.height(48.dp).clip(RoundedCornerShape(12.dp)).background(Panel), verticalAlignment = Alignment.CenterVertically) {
        for (k in 0..1) {
            if (k == 1) Text("-", style = st(22, c = Dim))
            Row(Modifier.fillMaxHeight().clickable(!m.demo, onClickLabel = t(R.string.match)) { m.panel = 1 }.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val bar = @Composable { Box(Modifier.size(5.dp, 24.dp).background(Color(s.col[k]), RoundedCornerShape(2.dp))) }
                if (k == 0) { bar(); Text(t(R.string.home_s), style = st(16)) }
                AnimatedContent(if (m.demo) s.goals[k] else m.goals[k], transitionSpec = { (slideInVertically(spring(0.6f, 400f)) { -it } + fadeIn()) togetherWith (slideOutVertically { it } + fadeOut()) }, label = "") { Text("$it", style = st(28, FontWeight.Bold)) }
                if (k == 1) { Text(t(R.string.away_s), style = st(16)); bar() }
            }
        }
        val run = if (m.demo) m.playing else m.since > 0
        val sec = s.clock.toInt()
        Box(Modifier.fillMaxHeight().background(if (run) Lime else Paper.copy(alpha = 0.14f)).clickable(onClickLabel = t(if (run) R.string.clock_stop else R.string.clock_start)) { if (m.demo) a.pauseDemo() else m.toggleClock() }.padding(horizontal = 12.dp), Alignment.Center) { Text(if (m.demo) String.format(L.loc, "%d:%02d", sec / 60, sec % 60) else m.clock, style = st(21, FontWeight.Bold, if (run) Ink else Paper)) }
    }
}

@Composable
private fun Possession(s: Snap, mod: Modifier) {
    val p by animateFloatAsState(s.poss, spring(stiffness = Spring.StiffnessLow), label = "")
    Column(mod.width(262.dp).background(Panel, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(L.pct((p * 100).toInt()), style = st(17, FontWeight.Bold)); Text("${t(R.string.possession)}   ${t(R.string.passes)} ${s.pass[0]} - ${s.pass[1]}", style = st(13, FontWeight.Medium, Dim), maxLines = 1); Text("%${100 - (p * 100).toInt()}", style = st(17, FontWeight.Bold)) }
        Row(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), Arrangement.spacedBy(2.dp)) { Box(Modifier.weight(p.coerceIn(0.02f, 0.98f)).fillMaxHeight().background(Color(s.col[0]))); Box(Modifier.weight((1 - p).coerceIn(0.02f, 0.98f)).fillMaxHeight().background(Color(s.col[1]))) }
    }
}

@Composable
private fun VideoBar(a: MainActivity) {
    var f by remember { mutableFloatStateOf(0f) }; var drag by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { while (true) { if (!drag) f = a.videoPos(); delay(120) } }
    Row(Modifier.width(360.dp).background(Panel, RoundedCornerShape(12.dp)).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) { Key(if (a.match.playing) I.PAUSE else I.PLAY, t(if (a.match.playing) R.string.pause else R.string.play), Color.Transparent) { a.playPause() }; Bar(f, 0f..1f, { a.seekVideo(f); drag = false }, Modifier.weight(1f)) { drag = true; f = it } }
}

@Composable
internal fun Bar(v: Float, r: ClosedFloatingPointRange<Float>, end: () -> Unit = {}, modifier: Modifier = Modifier, on: (Float) -> Unit) =
    Slider(v.coerceIn(r.start, r.endInclusive), on, modifier, valueRange = r, onValueChangeFinished = end, colors = SliderDefaults.colors(thumbColor = Lime, activeTrackColor = Lime, inactiveTrackColor = Paper.copy(alpha = 0.22f)))

@Composable
private fun Replay(a: MainActivity, port: Boolean) {
    val o = a.opt
    Box(Modifier.fillMaxSize().windowInsetsPadding(safe()).padding(12.dp)) {
        Text(t(R.string.replay), Modifier.align(Alignment.TopCenter).background(Lime, RoundedCornerShape(10.dp)).padding(horizontal = 16.dp, vertical = 7.dp), style = st(22, FontWeight.Bold, Ink))
        Row(Modifier.align(Alignment.BottomCenter).widthIn(max = 620.dp).padding(start = if (port) 0.dp else 120.dp).background(Panel, RoundedCornerShape(12.dp)).padding(6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn(t(if (o.replayRun) R.string.pause else R.string.play)) { o.replayRun = !o.replayRun }
            Bar(o.replayPos, 0f..1f, modifier = Modifier.weight(1f)) { o.replayRun = false; a.ar.seekReplay(it) }
            if (!port) Btn(t(R.string.photo)) { a.photo() }; Btn(t(R.string.back_live), fill = Lime, ink = Ink) { a.ar.endReplay() }
        }
    }
}

@Composable
private fun MatchPanel(a: MainActivity) {
    val m = a.match
    for (k in 0..1) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        val y = t(R.string.yellow); val rd = t(R.string.red); val nm = Match.name(k)
        Text("$nm  ${m.goals[k]}", Modifier.weight(1f), style = st(18), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Btn(t(R.string.goal), fill = Lime, ink = Ink) { m.goal(k, 1); m.show(L.s(R.string.e_goal), Theme.LIME); a.whistle(1); a.say(L.s(R.string.e_goal)) }
        Btn("−") { m.goal(k, -1) }
        Card(Amber, y) { m.note("$y, $nm"); m.show("$y, $nm", Theme.REF); a.buzz(80); a.say(y) }
        Card(Red, rd) { m.note("$rd, $nm"); m.show("$rd, $nm", 0xFFFF3B4E.toInt()); a.buzz(200); a.say(rd) }
    }
    Btn(t(if (m.since > 0) R.string.clock_stop else R.string.clock_start), Modifier.fillMaxWidth()) { m.toggleClock() }
    Btn(t(if (m.half == 1) R.string.half2 else R.string.half1), Modifier.fillMaxWidth()) { m.nextHalf() }
    Btn(t(R.string.swap), Modifier.fillMaxWidth()) { a.eng.tracker.swapTeams() }
    var sure by remember { mutableStateOf(false) }; LaunchedEffect(sure) { if (sure) { delay(3000); sure = false } }
    Btn(t(if (sure) R.string.reset_sure else R.string.reset), Modifier.fillMaxWidth(), if (sure) Red else Paper.copy(alpha = 0.12f)) { if (sure) { m.reset(); sure = false } else sure = true }
    if (m.topShot > 0) Text(L.f(R.string.top_shot, a.opt.kmh(m.topShot)), style = st(16, FontWeight.Medium, Dim))
    if (m.log.isEmpty()) Text(t(R.string.log_empty), style = st(15, FontWeight.Medium, Dim))
    for (l in m.log) Text(l, style = st(16, FontWeight.Medium))
}

@Composable
private fun Card(c: Color, label: String, on: () -> Unit) = Box(Modifier.size(40.dp, 48.dp).clip(RoundedCornerShape(10.dp)).semantics { contentDescription = label }.clickable(onClickLabel = label, onClick = on), Alignment.Center) { Box(Modifier.size(20.dp, 28.dp).background(c, RoundedCornerShape(3.dp))) }

@Composable
private fun Layers(a: MainActivity) {
    val o = a.opt; val e = a.eng; val m = a.match; val demo = m.demo
    Btn(t(R.string.settings), Modifier.fillMaxWidth(), Lime, Ink) { m.panel = 0; if (demo && m.playing) a.pauseDemo(); o.settings = true }
    Head(t(R.string.sec_field))
    Tog(t(R.string.l_rings), o.rings) { o.rings = it }; Tog(t(R.string.l_tags), o.tags) { o.tags = it }; Tog(t(R.string.l_ball), o.ball) { o.ball = it }; Tog(t(R.string.l_predict), o.predict) { o.predict = it }
    Tog(t(R.string.l_trails), o.trails) { o.trails = it }; Tog(t(R.string.l_passes), o.passes) { o.passes = it }; Tog(t(R.string.l_shape), o.shape) { o.shape = it }; Tog(t(R.string.l_wall), o.wall) { o.wall = it }; Tog(t(R.string.l_scan), o.scan) { o.scan = it }
    Head(t(R.string.sec_screen))
    Tog(t(R.string.l_radar), o.radar) { o.radar = it }; Tog(t(R.string.l_score), o.score) { o.score = it }; Tog(t(R.string.possession), o.poss) { o.poss = it }; Tog(t(R.string.l_fps), o.fps) { o.fps = it }; Tog(t(R.string.l_zoom), o.zoom) { o.zoom = it }; Tog(t(R.string.l_banner), o.banner) { o.banner = it }
    Tog(L.f(R.string.btn_x, "VAR"), o.bVar) { o.bVar = it }; Tog(L.f(R.string.btn_x, t(R.string.match)), o.bMatch) { o.bMatch = it }; Tog(L.f(R.string.btn_x, t(R.string.whistle)), o.bWhistle) { o.bWhistle = it }; Tog(L.f(R.string.btn_x, t(R.string.photo)), o.bPhoto) { o.bPhoto = it }; Tog(L.f(R.string.btn_x, t(R.string.rec)), o.bRec) { o.bRec = it }
    Head(t(R.string.other))
    Tog(t(R.string.voice), m.voice) { m.voice = it; if (it) a.say(L.s(R.string.voice_on)) }
    if (demo) return
    Text(t(R.string.offside), style = st(17)); Text(t(R.string.offside_hint), style = st(14, FontWeight.Medium, Dim))
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) { for ((v, s) in listOf(-1 to R.string.left, 0 to R.string.off, 1 to R.string.right)) Btn(t(s), Modifier.weight(1f), if (o.offside == v) Paper else Paper.copy(alpha = 0.12f), if (o.offside == v) Ink else Paper) { o.offside = v; e.tracker.offsideYaw = a.ar.camYaw; e.tracker.offsideDir = v } }
    var h by remember { mutableFloatStateOf(e.tracker.manualH) }
    Text(L.f(R.string.cam_h, if (h < 0.5f) t(R.string.auto) else L.num(h, 1) + " m"), style = st(17)); Bar(h, 0f..15f) { h = if (it < 0.5f) 0f else it; e.tracker.manualH = h }
    var fv by remember { mutableFloatStateOf(e.fovScale) }; Text(L.f(R.string.dist_adj, L.pct((fv * 100).toInt())), style = st(17)); Bar(fv, 0.6f..1.6f) { fv = it; e.fovScale = it }
    if (e.mode == Mode.CAMERA || e.mode == Mode.TV) { var l by remember { mutableFloatStateOf(e.latencyMs) }; Text(L.f(R.string.lag, l.toInt()), style = st(17)); Text(L.f(R.string.lag_hint, e.shownLag.toInt()), style = st(14, FontWeight.Medium, Dim)); Bar(l, -80f..80f) { l = it; e.latencyMs = it } }
}

@Composable
internal fun Tog(t: String, on: Boolean, set: (Boolean) -> Unit) {
    val x by animateFloatAsState(if (on) 1f else 0f, spring(0.7f, 700f), label = ""); val bg by animateColorAsState(if (on) Lime else Paper.copy(alpha = 0.2f), label = "")
    Row(Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(10.dp)).then(Modifier.clickable(role = Role.Switch) { set(!on) }).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(t, Modifier.weight(1f), style = st(18)); Box(Modifier.size(46.dp, 26.dp).background(bg, RoundedCornerShape(13.dp)).padding(3.dp)) { Box(Modifier.graphicsLayer { translationX = x * 20.dp.toPx() }.size(20.dp).background(if (on) Ink else Paper, RoundedCornerShape(10.dp))) }
    }
}
