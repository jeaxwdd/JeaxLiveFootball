package com.hakemgozu.app

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

private val Card = Paper.copy(alpha = 0.065f); private val Hair = Paper.copy(alpha = 0.08f)
private sealed interface Page { val key: String }
private object Main : Page { override val key = "ana" }
private class MatchP(val f: Fx) : Page { override val key = "m" + f.id }
private class TeamP(val c: Club) : Page { override val key = "t" + c.id }
private class LeagueP(val l: League) : Page { override val key = "l" + l.slug }

private fun hm(t: Long, c: android.content.Context) = DateTimeFormatter.ofPattern(if (android.text.format.DateFormat.is24HourFormat(c)) "HH:mm" else "h:mm a", L.loc).format(Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()))
private fun dm(t: Long, p: String = "d MMM") = DateTimeFormatter.ofPattern(p, L.loc).format(Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()))

/** İnternetli bölüm: maçlar, favoriler, ligler, haberler. [start]: bildirimden açılan maç. */
@Composable
fun Foot(a: MainActivity, start: Fx?, close: () -> Unit) {
    val stack = remember { mutableStateListOf<Page>(Main) }; var tab by remember { mutableIntStateOf(0) }; var alerts by remember { mutableStateOf(false) }; val keep = rememberSaveableStateHolder(); var depth by remember { mutableIntStateOf(1) }
    LaunchedEffect(start) { if (start != null) { while (stack.size > 1) stack.removeAt(stack.lastIndex); depth = 0; stack.add(MatchP(start)) } }
    fun go(p: Page) { if (stack.last().key != p.key) { depth = 0; stack.add(p) } }
    fun back() { if (alerts) alerts = false else if (stack.size > 1) { depth = 1; keep.removeState(stack.last().key); stack.removeAt(stack.lastIndex) } else close() }
    BackHandler { back() }
    Box(Modifier.fillMaxSize().background(Ink).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}) {
        AnimatedContent(stack.last(), Modifier.fillMaxSize().windowInsetsPadding(safe()), contentKey = { it.key }, label = "",
            transitionSpec = { val s = if (depth == 0) 1 else -1; (slideInHorizontally(spring(1f, 500f)) { it * s / 3 } + fadeIn(tween(180))) togetherWith (slideOutHorizontally(spring(1f, 500f)) { -it * s / 5 } + fadeOut(tween(120))) }) { p ->
            keep.SaveableStateProvider(p.key) {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.widthIn(max = 760.dp).fillMaxSize()) {
                        when (p) {
                            is Main -> Home1(tab, { tab = it }, ::go, { alerts = true }, close)
                            is MatchP -> MatchPage(p.f, ::back, ::go)
                            is TeamP -> TeamPage(p.c, ::back, ::go)
                            is LeagueP -> LeaguePage(p.l, ::back, ::go)
                        }
                    }
                }
            }
        }
        AnimatedVisibility(alerts, enter = fadeIn(tween(160)) + slideInVertically(spring(0.9f, 500f)) { it / 6 }, exit = fadeOut(tween(140)) + slideOutVertically(tween(160)) { it / 8 }) { AlertsPage(a) { alerts = false } }
    }
}

// ---- ortak parçalar ----
@Composable
private fun Logo(url: String, name: String, size: Dp) {
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { size.roundToPx() }; var b by remember(url) { mutableStateOf(Foot.cached(url)) }
    LaunchedEffect(url) { var n = 0; while (b == null && url.startsWith("https") && n++ < 3) { b = Foot.img(url, px); if (b == null) delay(1500L * n) } }
    if (url.startsWith("flag:")) { val f = remember(url) { flagText(url.drop(5)) }; Box(Modifier.size(size), Alignment.Center) { Text(f, Modifier.clearAndSetSemantics {}, style = st(1).copy(fontSize = with(androidx.compose.ui.platform.LocalDensity.current) { (size * 0.72f).toSp() }, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified), maxLines = 1) }; return }
    val i = b; if (i != null) Image(i, null, Modifier.size(size), contentScale = ContentScale.Fit) else Box(Modifier.size(size).background(Hair, CircleShape), Alignment.Center) { Text(name.split(' ').filter { it.firstOrNull()?.isLetter() == true }.take(2).joinToString("") { it.take(1) }, Modifier.clearAndSetSemantics {}, style = st(1, FontWeight.Bold, Dim).copy(fontSize = with(androidx.compose.ui.platform.LocalDensity.current) { (size * 0.42f).toSp() }, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified), maxLines = 1) }
}
/** Ülke kodundan bayrak yazısı; İngiltere, İskoçya ve Galler özel dizidir. */
private fun flagText(c: String): String = if (c.length == 2) String(Character.toChars(0x1F1E6 + (c[0] - 'A'))) + String(Character.toChars(0x1F1E6 + (c[1] - 'A'))) else if (c == "nir") flagText("GB") else String(Character.toChars(0x1F3F4)) + ("gb" + when (c) { "eng" -> "eng"; "sco" -> "sct"; else -> "wls" }).map { String(Character.toChars(0xE0000 + it.code)) }.joinToString("") + String(Character.toChars(0xE007F))
@Composable
private fun Star(on: Boolean, name: String, size: Dp = 48.dp, click: () -> Unit) {
    val s by animateFloatAsState(if (on) 1f else 0.82f, spring(0.4f, 500f), label = ""); val c by animateColorAsState(if (on) Lime else Paper.copy(alpha = 0.45f), label = ""); val d = t(if (on) R.string.f_following else R.string.f_follow) + ": " + name
    Canvas(Modifier.size(size).clip(CircleShape).clickable(role = Role.Checkbox, onClick = click).semantics { contentDescription = d }.padding(size / 4).graphicsLayer { scaleX = s; scaleY = s }) {
        val p = Path(); val r = this.size.minDimension / 2; for (i in 0 until 10) { val q = if (i % 2 == 0) r else r * 0.45f; val an = Math.PI * (i / 5.0 - 0.5); val x = center.x + q * cos(an).toFloat(); val y = center.y + q * sin(an).toFloat(); if (i == 0) p.moveTo(x, y) else p.lineTo(x, y) }; p.close()
        if (on) drawPath(p, c); drawPath(p, c, style = Stroke(1.6.dp.toPx(), join = androidx.compose.ui.graphics.StrokeJoin.Round))
    }
}
@Composable
private fun Top(title: String, back: () -> Unit, star: (@Composable () -> Unit)? = null) = Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    val d = t(R.string.close)
    Canvas(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = back).semantics { contentDescription = d }.padding(16.dp)) { val w = 2.4.dp.toPx(); drawLine(Paper, Offset(size.width * 0.75f, 0f), Offset(size.width * 0.2f, size.height / 2), w, androidx.compose.ui.graphics.StrokeCap.Round); drawLine(Paper, Offset(size.width * 0.2f, size.height / 2), Offset(size.width * 0.75f, size.height), w, androidx.compose.ui.graphics.StrokeCap.Round) }
    Text(title, Modifier.weight(1f), style = st(20, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis); star?.invoke()
}
/** Kayan alt çizgili sekmeler. */
@Composable
private fun Tabs(names: List<String>, sel: Int, on: (Int) -> Unit) = Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
    names.forEachIndexed { i, n ->
        val c by animateColorAsState(if (i == sel) Paper else Dim, label = ""); val w by animateFloatAsState(if (i == sel) 1f else 0f, spring(0.8f, 500f), label = "")
        Column(Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Tab) { on(i) }.padding(horizontal = 12.dp).height(48.dp).width(IntrinsicSize.Max), Arrangement.Center, Alignment.CenterHorizontally) { Text(n, style = st(17, FontWeight.SemiBold, c), maxLines = 1); Spacer(Modifier.height(5.dp)); Box(Modifier.fillMaxWidth().height(3.dp).graphicsLayer { scaleX = w }.background(Lime, RoundedCornerShape(2.dp))) }
    }
}
@Composable
private fun Chip(n: String, on: Boolean, dot: Boolean = false, click: () -> Unit) {
    val b by animateColorAsState(if (on) Lime else Card, label = ""); val c by animateColorAsState(if (on) Ink else Paper, label = "")
    Row(Modifier.height(48.dp).padding(vertical = 5.dp).clip(RoundedCornerShape(19.dp)).background(b).clickable(role = Role.Tab, onClick = click).padding(horizontal = 15.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) { if (dot) Pulse(if (on) Ink else Red); Text(n, style = st(16, FontWeight.SemiBold, c), maxLines = 1) }
}
@Composable
private fun Pulse(c: Color) { val q = rememberInfiniteTransition(label = ""); val a by q.animateFloat(1f, 0.25f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = ""); Box(Modifier.size(7.dp).graphicsLayer { alpha = a }.background(c, CircleShape)) }
@Composable private fun Head1(s: String) = Text(s, Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 8.dp), style = st(19, FontWeight.Bold))
@Composable private fun Note(s: String, again: (() -> Unit)? = null) = Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 30.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) { Text(s, style = st(16, FontWeight.Medium, Dim).copy(textAlign = TextAlign.Center)); if (again != null) Btn(t(R.string.f_retry), on = again) }
/** Yüklenirken satır iskeleti: içerik gelince yer kaymaz. */
@Composable
private fun Wait(n: Int = 6) { val q = rememberInfiniteTransition(label = ""); val a by q.animateFloat(0.4f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = ""); Column(Modifier.fillMaxWidth().padding(12.dp).graphicsLayer { alpha = a }, Arrangement.spacedBy(8.dp)) { repeat(n) { Box(Modifier.fillMaxWidth().height(64.dp).background(Card, RoundedCornerShape(14.dp))) } } }

private class Load<T>(val v: T?, val fail: Boolean)
/** Veriyi getirir, [every] ms'de bir tazeler; sayfa kapanınca ya da uygulama arkaya geçince durur. */
@Composable
private fun <T> live(key: Any?, every: (T?) -> Long, get: suspend () -> Result<T>): Pair<Load<T>, () -> Unit> {
    var s by remember(key) { mutableStateOf(Load<T>(null, false)) }; var n by remember(key) { mutableIntStateOf(0) }; val own = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(key, n) { own.lifecycle.let { lc -> while (true) { if (lc.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) { val r = get(); s = Load(r.getOrNull() ?: s.v, r.isFailure) }; val w = every(s.v); if (w <= 0 && !s.fail) break; delay(if (s.fail) 15_000 else w) } } }
    return s to { s = Load(s.v, false); n++ }
}

@Composable
private fun MatchRow(f: Fx, date: Boolean, go: (Page) -> Unit) {
    val c = LocalContext.current; val live = f.state == 1
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { go(MatchP(f)) }.padding(start = 12.dp, top = 9.dp, bottom = 9.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(58.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (date) Text(dm(f.t), style = st(13, FontWeight.Medium, Dim), maxLines = 1)
            if (live) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) { Pulse(Red); Text(status(f), style = st(15, FontWeight.Bold, Lime), maxLines = 1) }
            else Text(if (f.state == 0 && !f.off) hm(f.t, c) else status(f), style = st(if (f.off) 12 else 15, FontWeight.SemiBold, if (f.state == 0 && !f.off) Paper else Dim).copy(textAlign = TextAlign.Center), maxLines = 2)
        }
        Column(Modifier.weight(1f).padding(horizontal = 10.dp), Arrangement.spacedBy(6.dp)) { for (k in 0..1) { val q = if (k == 0) f.h else f.a; val lose = f.state == 2 && (if (k == 0) f.hs < f.aw else f.aw < f.hs); Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) { Logo(q.logo, q.name, 22.dp); Text(q.name, style = st(16, FontWeight.SemiBold, if (lose) Dim else Paper), maxLines = 1, overflow = TextOverflow.Ellipsis) } } }
        if (f.state > 0 && !f.off) Column(Modifier.widthIn(min = 22.dp), Arrangement.spacedBy(6.dp), Alignment.End) { Num(f.hs, live); Num(f.aw, live) }
        Star(Fav.has(f), f.h.name + " - " + f.a.name) { Fav.toggle(c, f) }
    }
}
@Composable private fun Num(v: Int, live: Boolean) = AnimatedContent(v, transitionSpec = { (slideInVertically(spring(0.6f, 400f)) { -it } + fadeIn()) togetherWith (slideOutVertically { it } + fadeOut()) }, label = "") { Text("$it", Modifier.height(22.dp), style = st(18, FontWeight.Bold, if (live) Lime else Paper)) }
@Composable private fun status(f: Fx) = when { f.code.contains("POSTPONED") -> t(R.string.f_post); f.off -> t(R.string.f_canc); f.code.contains("HALFTIME") -> t(R.string.f_ht); f.state == 1 -> f.clock.ifEmpty { t(R.string.f_live) }; f.state == 2 -> t(R.string.f_ft) + if ('-' in f.clock) " (${f.clock})" else ""; else -> "" }

private fun LazyListScope.group(l: League?, slug: String, name: String, m: List<Fx>, go: (Page) -> Unit, date: Boolean = false) {
    val home = Foot.order(slug) < 0
    item(key = "g$slug$name") {
        val c = LocalContext.current
        Row(Modifier.fillMaxWidth().padding(top = 12.dp).padding(horizontal = 12.dp).background(if (home) Lime.copy(alpha = 0.17f) else Card, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)).clickable(l != null, role = Role.Button) { l?.let { go(LeagueP(it)) } }.padding(start = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Logo(l?.logo.orEmpty(), name, if (home) 30.dp else 22.dp); Column(Modifier.weight(1f).padding(vertical = 8.dp)) { Text(name, style = st(if (home) 18 else 16, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis); val n = l?.let { land(it) }.orEmpty(); if (n.isNotEmpty()) Text(n, style = st(13, FontWeight.Medium, Dim), maxLines = 1) }
            if (l != null) Star(Fav.leagues.containsKey(slug), name) { Fav.toggle(c, slug) } else Spacer(Modifier.height(48.dp))
        }
    }
    items(m, key = { "$slug${it.id}" }) { f -> Column(Modifier.padding(horizontal = 12.dp).background(Card, if (f === m.last()) RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp) else RoundedCornerShape(0.dp))) { Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(1.dp).background(Hair)); MatchRow(f, date, go) } }
}

// ---- ana sayfa ----
@Composable
private fun Home1(tab: Int, set: (Int) -> Unit, go: (Page) -> Unit, alerts: () -> Unit, close: () -> Unit) {
    var q by remember { mutableStateOf("") }; val fm = LocalFocusManager.current; val names = listOf(t(R.string.tab_m), t(R.string.tab_f), t(R.string.tab_l), t(R.string.tab_n)); val keep = rememberSaveableStateHolder()
    BackHandler(q.isNotEmpty()) { q = ""; fm.clearFocus() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) { Text(t(R.string.foot_t), Modifier.weight(1f), style = st(27, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis); Btn(t(R.string.a_t), on = alerts); Btn(t(R.string.close), on = close) }
        val hint = t(R.string.f_search)
        BasicTextField(q, { q = it.take(40) }, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp).semantics { contentDescription = hint }, singleLine = true, textStyle = st(17, FontWeight.Medium), cursorBrush = SolidColor(Lime), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { fm.clearFocus() })) { inner ->
            Row(Modifier.height(48.dp).background(Paper.copy(alpha = 0.1f), RoundedCornerShape(14.dp)).padding(start = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Canvas(Modifier.size(17.dp)) { val r = size.width * 0.38f; drawCircle(Dim, r, Offset(r + 1, r + 1), style = Stroke(2.dp.toPx())); drawLine(Dim, Offset(r * 1.8f, r * 1.8f), Offset(size.width, size.height), 2.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round) }
                Box(Modifier.weight(1f)) { if (q.isEmpty()) Text(hint, style = st(17, FontWeight.Medium, Dim), maxLines = 1); inner() }
                if (q.isNotEmpty()) { val d = t(R.string.close); Canvas(Modifier.size(48.dp).clickable(role = Role.Button) { q = ""; fm.clearFocus() }.semantics { contentDescription = d }.padding(17.dp)) { drawLine(Paper, Offset.Zero, Offset(size.width, size.height), 2.dp.toPx()); drawLine(Paper, Offset(size.width, 0f), Offset(0f, size.height), 2.dp.toPx()) } }
            }
        }
        AnimatedVisibility(!Foot.online) { Text(t(R.string.f_offline), Modifier.fillMaxWidth().background(Amber).padding(horizontal = 16.dp, vertical = 8.dp), style = st(15, FontWeight.SemiBold, Ink)) }
        Box(Modifier.weight(1f)) {
            if (q.trim().length >= 2) Search(q.trim(), go) else AnimatedContent(tab, transitionSpec = { val s = if (targetState > initialState) 1 else -1; (slideInHorizontally(spring(1f, 600f)) { it * s / 8 } + fadeIn(tween(160))) togetherWith fadeOut(tween(90)) }, label = "") { k -> keep.SaveableStateProvider(k) { when (k) { 0 -> Matches(go); 1 -> Favs(go, set); 2 -> Leagues(go); else -> NewsList() } } }
        }
        Row(Modifier.fillMaxWidth().background(Color(0xFF111915)).padding(horizontal = 6.dp, vertical = 4.dp)) {
            names.forEachIndexed { i, n -> val on = i == tab && q.isEmpty(); val c by animateColorAsState(if (on) Lime else Dim, label = ""); val s by animateFloatAsState(if (on) 1f else 0f, spring(0.55f, 500f), label = "")
                Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Tab) { q = ""; fm.clearFocus(); set(i) }.padding(vertical = 7.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) { Icon1(i, c, s); Text(n, style = st(13, FontWeight.SemiBold, c), maxLines = 1, overflow = TextOverflow.Ellipsis) } }
        }
    }
}
@Composable
private fun Icon1(i: Int, c: Color, on: Float) = Canvas(Modifier.size(24.dp).graphicsLayer { val s = 0.92f + 0.14f * on; scaleX = s; scaleY = s; translationY = -2 * on * density }) {
    val w = 2.dp.toPx(); val k = Stroke(w, join = androidx.compose.ui.graphics.StrokeJoin.Round); val s = size.width
    when (i) {
        0 -> { drawCircle(c, s * 0.42f, style = k); val p = Path(); for (j in 0..4) { val a = Math.PI * (j * 0.4 - 0.5); val x = s / 2 + s * 0.17f * cos(a).toFloat(); val y = s / 2 + s * 0.17f * sin(a).toFloat(); if (j == 0) p.moveTo(x, y) else p.lineTo(x, y); drawLine(c, Offset(x, y), Offset(s / 2 + s * 0.4f * cos(a).toFloat(), s / 2 + s * 0.4f * sin(a).toFloat()), w * 0.8f) }; p.close(); drawPath(p, c) }
        1 -> { val p = Path(); for (j in 0 until 10) { val r = if (j % 2 == 0) s * 0.46f else s * 0.21f; val a = Math.PI * (j / 5.0 - 0.5); val x = s / 2 + r * cos(a).toFloat(); val y = s * 0.53f + r * sin(a).toFloat(); if (j == 0) p.moveTo(x, y) else p.lineTo(x, y) }; p.close(); drawPath(p, c, style = k) }
        2 -> { val p = Path(); p.moveTo(s * 0.25f, s * 0.12f); p.lineTo(s * 0.75f, s * 0.12f); p.lineTo(s * 0.72f, s * 0.42f); p.quadraticTo(s * 0.5f, s * 0.78f, s * 0.28f, s * 0.42f); p.close(); drawPath(p, c, style = k); drawLine(c, Offset(s / 2, s * 0.6f), Offset(s / 2, s * 0.86f), w); drawLine(c, Offset(s * 0.3f, s * 0.88f), Offset(s * 0.7f, s * 0.88f), w, androidx.compose.ui.graphics.StrokeCap.Round) }
        else -> { drawRoundRect(c, Offset(s * 0.1f, s * 0.14f), Size(s * 0.8f, s * 0.72f), CornerRadius(s * 0.1f), style = k); drawRect(c, Offset(s * 0.24f, s * 0.3f), Size(s * 0.22f, s * 0.2f)); for (y in listOf(0.34f, 0.48f)) drawLine(c, Offset(s * 0.56f, s * y), Offset(s * 0.76f, s * y), w * 0.8f); drawLine(c, Offset(s * 0.24f, s * 0.67f), Offset(s * 0.76f, s * 0.67f), w * 0.8f) }
    }
}

@Composable
private fun Matches(go: (Page) -> Unit) {
    val today = LocalDate.now(); var off by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }; var mode by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }; val d = today.plusDays(off.toLong())
    val (s, again) = live(d, { l: List<Fx>? -> if (l?.any { it.state == 1 } == true) 20_000 else 45_000 }) { Foot.day(d) }
    val row = rememberLazyListState(5)
    LazyRow(Modifier.fillMaxWidth(), row, PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items((-7..14).toList()) { k ->
            val x = today.plusDays(k.toLong()); val on = k == off; val b by animateColorAsState(if (on) Lime else Color.Transparent, label = ""); val c = if (on) Ink else Paper
            Column(Modifier.clip(RoundedCornerShape(14.dp)).background(b).clickable(role = Role.Tab) { off = k }.widthIn(min = 58.dp).height(52.dp).padding(horizontal = 10.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                Text(when (k) { 0 -> t(R.string.f_today); -1 -> t(R.string.f_yest); 1 -> t(R.string.f_tom); else -> DateTimeFormatter.ofPattern("EEE", L.loc).format(x) }, style = st(14, FontWeight.SemiBold, if (on) Ink else Dim), maxLines = 1); Text(DateTimeFormatter.ofPattern("d MMM", L.loc).format(x), style = st(16, FontWeight.Bold, c), maxLines = 1) }
        }
    }
    val all = s.v; val nLive = all?.count { it.state == 1 } ?: 0
    Column(Modifier.fillMaxSize().padding(top = 56.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp)) { Chip(t(R.string.f_all), mode == 0) { mode = 0 }; Chip(t(R.string.f_live) + if (nLive > 0) "  $nLive" else "", mode == 1, nLive > 0) { mode = 1 }; Chip(t(R.string.f_top), mode == 2) { mode = 2 }; Chip(t(R.string.tab_f), mode == 3) { mode = 3 } }
        if (all == null) { if (s.fail) Note(t(R.string.f_fail), again) else Wait(); return@Column }
        val fav = Fav.matches.size + Fav.teams.size + Fav.leagues.size
        val shown = remember(all, mode, fav) { when (mode) { 1 -> all.filter { it.state == 1 }; 3 -> all.filter { Fav.has(it) || Fav.leagues.containsKey(it.slug) }; else -> all } }
        val lives = remember(all) { all.filter { it.state == 1 }.sortedByDescending { Foot.weight(it) } }; val best = remember(all) { all.filter { !it.off }.sortedByDescending { Foot.weight(it) }.take(8) }
        val groups = remember(shown, fav, L.loc) { shown.groupBy { it.slug to it.lgName }.entries.sortedWith(compareBy({ Foot.order(it.key.first) >= 0 }, { !Fav.leagues.containsKey(it.key.first) }, { Foot.order(it.key.first) }, { it.key.second })) }
        // kendi ligi o gün oynamıyorsa sıradaki maçlarıyla yine en üstte
        val first by produceState<Pair<League, List<Fx>>?>(null, L.loc) { value = Foot.first() }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 20.dp)) {
            fun strip(k: String, title: String, l: List<Fx>) { item(key = "h$k") { Head1(title) }; item(key = k) { LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { items(l, key = { it.id }) { f -> Box(Modifier.width(300.dp)) { Big(f, go, 0.dp) } } } } }
            if (mode == 2) { item { Spacer(Modifier.height(8.dp)) }; items(best, key = { it.id }) { f -> Big(f, go) } }
            else {
                if (mode == 0 && lives.isNotEmpty()) strip("canli", L.s(R.string.f_live) + "  " + lives.size, lives.take(15))
                if (shown.isEmpty()) item { Note(if (mode == 1) t(R.string.f_nolive) else if (mode == 3) t(R.string.f_favhint) else t(R.string.f_none)) }
                if (mode == 1 && shown.isEmpty()) { val next = all.filter { it.state == 0 && !it.off && it.t > System.currentTimeMillis() }.take(12); if (next.isNotEmpty()) { item { Head1(t(R.string.f_fix)) }; items(next, key = { it.id }) { MatchRow(it, false, go) } } }
                first?.let { (l, m) -> if (mode == 0 && off >= 0 && groups.none { it.key.first == l.slug }) group(l, l.slug, l.name, m, go, true) }
                val (own, rest) = groups.partition { Foot.order(it.key.first) < 0 }
                for ((k, m) in own) group(Foot.league(k.first), k.first, k.second, m, go)
                val top = best.filter { it.state != 1 && Foot.order(it.slug) >= 0 }.take(6); if (mode == 0 && top.any { Foot.weight(it) >= 60 }) strip("one", L.s(R.string.f_top), top)
                for ((k, m) in rest) group(Foot.league(k.first), k.first, k.second, m, go)
            }
        }
    }
}
/** Öne çıkan maç: iki arma, ortada skor ya da saat. */
@Composable
private fun Big(f: Fx, go: (Page) -> Unit, side: Dp = 12.dp) {
    val c = LocalContext.current
    Column(Modifier.padding(horizontal = side, vertical = 5.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0xFF16211B)).clickable(role = Role.Button) { go(MatchP(f)) }.padding(horizontal = 10.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(f.lgName, style = st(13, FontWeight.Medium, Dim), maxLines = 1, overflow = TextOverflow.Ellipsis); Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Side(f.h, Modifier.weight(1f), 42.dp); Mid(f, 28, c); Side(f.a, Modifier.weight(1f), 42.dp) }
    }
}
@Composable private fun Side(c: Club, m: Modifier, s: Dp) = Column(m, Arrangement.spacedBy(7.dp), Alignment.CenterHorizontally) { Logo(c.logo, c.name, s); Text(c.name, style = st(15, FontWeight.SemiBold).copy(textAlign = TextAlign.Center), maxLines = 2, overflow = TextOverflow.Ellipsis) }
@Composable
private fun Mid(f: Fx, big: Int, c: android.content.Context) = Column(Modifier.widthIn(min = 92.dp), Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally) {
    if (f.state == 0 || f.off) { Text(if (f.off) status(f) else hm(f.t, c), style = st(if (f.off) 16 else big - 4, FontWeight.Bold)); Text(dm(f.t), style = st(14, FontWeight.Medium, Dim)) }
    else { Row(verticalAlignment = Alignment.CenterVertically) { val z = if (f.state == 1) Lime else Paper; Text("${f.hs}", style = st(big, FontWeight.Bold, z)); Text("  -  ", style = st(big - 6, FontWeight.Medium, Dim)); Text("${f.aw}", style = st(big, FontWeight.Bold, z)) }; Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) { if (f.state == 1) Pulse(Red); Text(status(f), style = st(14, FontWeight.SemiBold, if (f.state == 1) Lime else Dim)) } }
}

@Composable
private fun Favs(go: (Page) -> Unit, set: (Int) -> Unit) {
    val c = LocalContext.current; val key = Fav.teams.keys.sorted() + Fav.matches.keys.sorted()
    val (s, _) = live(key, { l: List<Fx>? -> if (l?.any { it.state == 1 } == true) 20_000 else 45_000 }) { Foot.day(LocalDate.now()) }
    if (Fav.teams.isEmpty() && Fav.matches.isEmpty() && Fav.leagues.isEmpty()) { Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) { Note(t(R.string.f_favhint)); Btn(t(R.string.tab_m), fill = Lime, ink = Ink) { set(0) } }; return }
    var plan by remember { mutableStateOf(Alerts.list(c)) }; LaunchedEffect(key) { plan = Alerts.list(c); delay(2500); plan = Alerts.list(c) }
    val now = s.v.orEmpty().associateBy { it.id }; val soon = (plan + Fav.matches.values).distinctBy { it.id }.map { now[it.id] ?: it }.plus(now.values.filter { Fav.has(it) }).distinctBy { it.id }.sortedBy { it.t }.filter { it.state == 1 || it.t > System.currentTimeMillis() - 36 * 3600_000L }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 20.dp)) {
        if (Fav.teams.isNotEmpty()) { item { Head1(t(R.string.f_teams)) }; items(Fav.teams.values.sortedBy { it.name }, key = { "t" + it.id }) { x -> Line1(x.logo, x.name, "", { Star(true, x.name) { Fav.toggle(c, x) } }) { go(TeamP(x)) } } }
        if (soon.isNotEmpty()) { item { Head1(t(R.string.tab_m)) }; items(soon.take(40), key = { "m" + it.id }) { MatchRow(it, true, go) } }
        val lg = Fav.leagues.keys.mapNotNull { Foot.league(it) }
        if (lg.isNotEmpty()) { item { Head1(t(R.string.f_leagues)) }; items(lg, key = { "l" + it.slug }) { l -> LeagueLine(l, go) } }
        item { Text(t(R.string.f_favhint), Modifier.padding(16.dp), style = st(14, FontWeight.Medium, Dim)) }
    }
}
@Composable
private fun Line1(logo: String, a: String, b: String, end: @Composable () -> Unit, on: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = on).heightIn(min = 56.dp).padding(start = 16.dp, end = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Logo(logo, a, 30.dp); Column(Modifier.weight(1f)) { Text(a, style = st(17), maxLines = 1, overflow = TextOverflow.Ellipsis); if (b.isNotEmpty()) Text(b, style = st(14, FontWeight.Medium, Dim), maxLines = 1, overflow = TextOverflow.Ellipsis) }; end() }
@Composable private fun LeagueLine(l: League, go: (Page) -> Unit) { val c = LocalContext.current; Line1(l.logo, l.name, land(l), { Star(Fav.leagues.containsKey(l.slug), l.name) { Fav.toggle(c, l.slug) } }) { go(LeagueP(l)) } }

@Composable
private fun Leagues(go: (Page) -> Unit) {
    val g = remember(L.loc) { val all = Foot.leagues.filter { !it.hide }.sortedBy { Foot.order(it.slug) }; val (home, intl) = all.partition { it.iso.isNotEmpty() }; val (w, rest) = intl.partition { young(it.slug + " " + it.name) }; home.groupBy { land(it) }.toSortedMap(java.text.Collator.getInstance(L.loc)) to listOf(R.string.f_int to rest, R.string.f_women to w, R.string.f_amat to all.filter { it.slug.startsWith("o:") || it.slug.startsWith("t:") }) }
    val mine = remember(L.loc) { Foot.home().map { c -> Foot.leagues.filter { it.iso == c && !it.hide }.sortedBy { Foot.order(it.slug) } }.filter { it.isNotEmpty() } }; val pop = remember(L.loc) { Foot.popular() }
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 20.dp)) {
        fun fold(k: String, logo: String, l: List<League>) { item(key = "f$k") { val r by animateFloatAsState(if (open == k) 90f else 0f, spring(0.7f, 500f), label = ""); Line1(logo, k, "${l.size}", { Canvas(Modifier.size(48.dp).padding(17.dp).graphicsLayer { rotationZ = r }) { val w = 2.dp.toPx(); drawLine(Dim, Offset(size.width * 0.3f, 0f), Offset(size.width * 0.8f, size.height / 2), w); drawLine(Dim, Offset(size.width * 0.8f, size.height / 2), Offset(size.width * 0.3f, size.height), w) } }) { open = if (open == k) "" else k } }; if (open == k) items(l, key = { "$k${it.slug}" }) { Box(Modifier.padding(start = 14.dp).animateItem()) { LeagueLine(it, go) } } }
        for (l in mine) { item(key = "h" + l[0].iso) { Head1(land(l[0])) }; items(l.take(8), key = { "e" + it.slug }) { LeagueLine(it, go) } }
        item { Head1(t(R.string.f_pop)) }; items(pop, key = { "p" + it.slug }) { LeagueLine(it, go) }
        item { Head1(t(R.string.f_country)) }; for ((k, l) in g.first) fold(k, Foot.flag(l[0].iso), l)
        item { Head1(t(R.string.other)) }; for ((n, l) in g.second) if (l.isNotEmpty()) fold(L.s(n), l.firstOrNull { it.logo.isNotEmpty() }?.logo.orEmpty(), l)
    }
}

/** Takım ve ligler uygulamadaki dizinden anında; maçlar ağdan ardından gelir. */
@Composable
private fun Search(q: String, go: (Page) -> Unit) {
    val c = LocalContext.current; val k = plain1(q)
    val lg = remember(k) { Foot.leagues.filter { !it.hide && (plain1(it.name).contains(k) || plain1(land(it)).startsWith(k)) }.sortedBy { Foot.order(it.slug) }.take(30) }
    val teams by produceState<List<Pair<Club, String>>?>(null, k) { value = withContext(Dispatchers.Default) { Foot.find(q) } }
    val best = teams?.firstOrNull()?.first
    val today by produceState(emptyList<Fx>(), k) { while (true) { value = Foot.day(LocalDate.now()).getOrNull().orEmpty().filter { plain1(it.h.name).contains(k) || plain1(it.a.name).contains(k) || it.h.id == best?.id || it.a.id == best?.id || plain1(it.lgName).contains(k) }.sortedBy { if (it.state == 1) 0 else 1 }.take(20); delay(if (value.any { it.state == 1 }) 15_000 else 60_000) } }
    val near by produceState(emptyList<Fx>(), best?.id) { value = emptyList(); val b = best ?: return@produceState; delay(450); value = runCatching { Foot.fixtures(b, 1800_000) }.getOrDefault(emptyList()).let { l -> l.filter { it.state < 2 && it.t > System.currentTimeMillis() }.take(3) + l.filter { it.state == 2 }.takeLast(3).reversed() } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 20.dp)) {
        if (today.isNotEmpty()) { item { Head1(t(R.string.f_today)) }; items(today, key = { "m" + it.id }) { MatchRow(it, false, go) } }
        val v = teams; if (v == null) item { Wait(3) } else if (v.isEmpty() && lg.isEmpty() && today.isEmpty()) item { Note(t(R.string.f_empty)) }
        @Composable fun row(x: Club, sub: String) = Line1(x.logo, x.name, sub, { Star(Fav.teams.containsKey(x.id), x.name) { Fav.toggle(c, x) } }) { go(TeamP(x)) }
        fun leagues() { if (lg.isNotEmpty()) { item { Head1(t(R.string.f_leagues)) }; items(lg, key = { "l" + it.slug }) { LeagueLine(it, go) } } }
        if (lg.any { plain1(it.name).startsWith(k) || plain1(land(it)) == k }) leagues()
        if (!v.isNullOrEmpty()) {
            item { Head1(t(R.string.f_teams)) }; item(key = "t" + v[0].first.id) { row(v[0].first, v[0].second) }
            val m = near.filter { x -> today.none { it.id == x.id } }; items(m, key = { "n" + it.id }) { Box(Modifier.padding(start = 14.dp)) { MatchRow(it, true, go) } }
            items(v.drop(1), key = { "t" + it.first.id }) { row(it.first, it.second) }
        }
        if (lg.none { plain1(it.name).startsWith(k) || plain1(land(it)) == k }) leagues()
    }
}

@Composable
private fun NewsList() {
    val c = LocalContext.current; val lang = L.loc.language.let { if (it == "in") "id" else it }; val (s, again) = live(lang, { _: List<News>? -> 600_000L }) { Foot.news(lang) }; val v = s.v
    if (v == null) { if (s.fail) Note(t(R.string.f_fail), again) else Wait(); return }
    fun ago(t: Long) = if (t <= 0) "" else android.text.format.DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), 60_000L).let { if (Locale.getDefault().language == L.loc.language) it.toString() else dm(t, "d MMM") + " " + hm(t, c) }
    fun open(n: News) { runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(n.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(v, key = { it.url }) { n ->
            val first = n === v[0] && n.img.isNotEmpty()
            if (first) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Card).clickable(role = Role.Button) { open(n) }) { Pic(n.img, Modifier.fillMaxWidth().aspectRatio(16 / 9f), 720); Column(Modifier.padding(14.dp), Arrangement.spacedBy(6.dp)) { Text(n.title, style = st(21, FontWeight.Bold), maxLines = 3, overflow = TextOverflow.Ellipsis); Text(n.src + "   " + ago(n.t), style = st(14, FontWeight.Medium, Dim)) } }
            else Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button) { open(n) }.padding(vertical = 8.dp, horizontal = 4.dp), Arrangement.spacedBy(12.dp)) { if (n.img.isNotEmpty()) Pic(n.img, Modifier.size(104.dp, 70.dp).clip(RoundedCornerShape(10.dp)), 260); Column(Modifier.weight(1f), Arrangement.spacedBy(5.dp)) { Text(n.title, style = st(16), maxLines = 3, overflow = TextOverflow.Ellipsis); Text(n.src + "   " + ago(n.t), style = st(13, FontWeight.Medium, Dim), maxLines = 1) } }
        }
        item { Text(L.f(R.string.f_src, Foot.sources(lang).joinToString(", ")), Modifier.padding(6.dp), style = st(13, FontWeight.Medium, Dim)) }
    }
}
@Composable private fun Pic(url: String, m: Modifier, px: Int) { var b by remember(url) { mutableStateOf(Foot.cached(url)) }; LaunchedEffect(url) { if (b == null) b = Foot.img(url, px) }; Box(m.background(Hair)) { b?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } } }

// ---- maç ----
@Composable
private fun MatchPage(f0: Fx, back: () -> Unit, go: (Page) -> Unit) {
    val c = LocalContext.current; val (s, again) = live(f0.id, { d: Detail? -> if (d?.fx?.state == 1) 15_000 else if (d?.fx?.state == 2) 0 else 120_000 }) { Foot.match(f0) }
    val d = s.v; val f = d?.fx ?: f0; var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Top(f.lgName, back) { Star(Fav.has(f), f.h.name + " - " + f.a.name) { Fav.toggle(c, f) } }
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) { for (k in 0..1) { if (k == 1) Mid(f, 42, c); val x = if (k == 0) f.h else f.a; Side(x, Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable(x.id.isNotEmpty(), role = Role.Button) { go(TeamP(x)) }.padding(6.dp), 62.dp) } }
        if (d != null && d.venue.isNotEmpty()) Text(d.venue, Modifier.fillMaxWidth().padding(horizontal = 16.dp), style = st(14, FontWeight.Medium, Dim).copy(textAlign = TextAlign.Center), maxLines = 1)
        Tabs(listOf(t(R.string.f_events), t(R.string.f_line), t(R.string.f_stats), t(R.string.f_table)), tab) { tab = it }
        if (d == null) { if (s.fail) Note(t(R.string.f_fail), again) else Wait(4); return@Column }
        Box(Modifier.fillMaxSize()) { when (tab) {
            0 -> if (d.evs.isEmpty()) Note(t(R.string.f_noev)) else LazyColumn(contentPadding = PaddingValues(12.dp)) { items(d.evs.asReversed()) { EvRow(it) } }
            1 -> if (d.lines.size < 2) Note(t(R.string.f_noline)) else Lineups(d, f)
            2 -> if (d.stats.isEmpty()) Note(t(R.string.f_noev)) else LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) { items(d.stats) { (k, a, b) -> Stat(k, a, b) } }
            else -> Tables(d.tables, setOf(f.h.id, f.a.id), go)
        } }
    }
}
@Composable
private fun EvRow(e: Ev1) {
    val mark = @Composable { Canvas(Modifier.size(18.dp)) { when (e.kind) { 0 -> { drawCircle(Paper, size.width * 0.45f); drawCircle(Ink, size.width * 0.16f) }; 1 -> drawRoundRect(Amber, Offset(size.width * 0.2f, 0f), Size(size.width * 0.6f, size.height), CornerRadius(3f)); 2 -> drawRoundRect(Red, Offset(size.width * 0.2f, 0f), Size(size.width * 0.6f, size.height), CornerRadius(3f)); else -> { val w = 2.dp.toPx(); val x = size.width; drawLine(Lime, Offset(x * 0.3f, x * 0.9f), Offset(x * 0.3f, x * 0.1f), w); drawLine(Lime, Offset(x * 0.08f, x * 0.35f), Offset(x * 0.3f, x * 0.1f), w); drawLine(Red, Offset(x * 0.7f, x * 0.1f), Offset(x * 0.7f, x * 0.9f), w); drawLine(Red, Offset(x * 0.92f, x * 0.65f), Offset(x * 0.7f, x * 0.9f), w) } } } }
    val txt = @Composable { al: TextAlign -> Column(horizontalAlignment = if (al == TextAlign.End) Alignment.End else Alignment.Start) { val o = if (e.note == 1) " (" + t(R.string.f_own) + ")" else if (e.note == 2) " (" + t(R.string.f_pen) + ")" else ""; Text(e.who + o, style = st(16, if (e.kind == 0) FontWeight.Bold else FontWeight.SemiBold).copy(textAlign = al)); if (e.other.isNotEmpty()) Text(e.other, style = st(14, FontWeight.Medium, Dim).copy(textAlign = al)) } }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
        Row(Modifier.weight(1f), Arrangement.spacedBy(9.dp, Alignment.End), Alignment.CenterVertically) { if (e.home) { Box(Modifier.weight(1f, false)) { txt(TextAlign.End) }; mark() } }
        Text(e.min, Modifier.width(56.dp), style = st(15, FontWeight.Bold, if (e.kind == 0) Lime else Dim).copy(textAlign = TextAlign.Center), maxLines = 1)
        Row(Modifier.weight(1f), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) { if (!e.home) { mark(); Box(Modifier.weight(1f, false)) { txt(TextAlign.Start) } } }
    }
}
@Composable
private fun Stat(k: String, a: String, b: String) {
    val n = when (k) { "possessionPct" -> R.string.possession; "totalShots" -> R.string.shots; "shotsOnTarget" -> R.string.f_ontarget; "wonCorners" -> R.string.f_corners; "foulsCommitted" -> R.string.f_fouls; "offsides" -> R.string.f_offsides; else -> R.string.f_saves }
    val x = a.toFloatOrNull() ?: 0f; val y = b.toFloatOrNull() ?: 0f; val p by animateFloatAsState(if (x + y == 0f) 0.5f else x / (x + y), tween(500), label = ""); val pc = k == "possessionPct"
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text(if (pc) L.pct(a) else a, style = st(18, FontWeight.Bold)); Text(t(n), style = st(15, FontWeight.Medium, Dim)); Text(if (pc) L.pct(b) else b, style = st(18, FontWeight.Bold)) }
        Row(Modifier.fillMaxWidth().height(7.dp), Arrangement.spacedBy(3.dp)) { Box(Modifier.weight(p.coerceIn(0.02f, 0.98f)).fillMaxHeight().background(if (x >= y) Lime else Paper.copy(alpha = 0.3f), RoundedCornerShape(4.dp))); Box(Modifier.weight((1 - p).coerceIn(0.02f, 0.98f)).fillMaxHeight().background(if (y > x) Lime else Paper.copy(alpha = 0.3f), RoundedCornerShape(4.dp))) }
    }
}
@Composable
private fun Lineups(d: Detail, f: Fx) = LazyColumn(contentPadding = PaddingValues(12.dp)) {
    val map = d.lines.all { l -> l.start.isNotEmpty() && l.start.all { it.pos.isNotEmpty() } }   // yerleri bilinmiyorsa saha çizilmez, liste verilir
    if (map) item {
        val port = 1.45f
        BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1 / port).clip(RoundedCornerShape(16.dp)).background(Color(0xFF1F5A34))) {
            Canvas(Modifier.fillMaxSize()) { val w = 1.5.dp.toPx(); val c = Color.White.copy(alpha = 0.28f); for (i in 0 until 10 step 2) drawRect(Color.Black.copy(alpha = 0.07f), Offset(0f, size.height * i / 10), Size(size.width, size.height / 10)); val m = 10.dp.toPx(); drawRect(c, Offset(m, m), Size(size.width - 2 * m, size.height - 2 * m), style = Stroke(w)); drawLine(c, Offset(m, size.height / 2), Offset(size.width - m, size.height / 2), w); drawCircle(c, size.width * 0.13f, style = Stroke(w)); val bw = size.width * 0.44f; val bh = size.height * 0.11f; drawRect(c, Offset((size.width - bw) / 2, m), Size(bw, bh), style = Stroke(w)); drawRect(c, Offset((size.width - bw) / 2, size.height - m - bh), Size(bw, bh), style = Stroke(w)) }
            val W = maxWidth; val H = maxHeight
            for (k in 0..1) {
                val rows = d.lines[k].start.groupBy { spot(it.pos).first }.toSortedMap().values.toList()
                rows.forEachIndexed { i, r0 -> val r = r0.sortedBy { spot(it.pos).second }; r.forEachIndexed { j, m ->
                    val u = (j + 1f) / (r.size + 1); val v = (i + 0.55f) / rows.size * 0.47f + 0.015f; val cw = W / maxOf(r.size, 4) * 0.98f
                    Column(Modifier.offset(W * (if (k == 0) 1 - u else u) - cw / 2, H * (if (k == 0) v else 1 - v) - 21.dp).width(cw), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(27.dp).background(if (k == 0) Paper else Ink, CircleShape), Alignment.Center) { Text(m.no, style = st(14, FontWeight.Bold, if (k == 0) Ink else Paper)) }
                        Text(m.name.substringAfterLast(' '), style = st(12, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } } }
            }
            Text(f.h.name + "  " + d.lines[0].formation, Modifier.align(Alignment.TopStart).padding(16.dp, 13.dp), style = st(13, FontWeight.Bold)); Text(f.a.name + "  " + d.lines[1].formation, Modifier.align(Alignment.BottomEnd).padding(16.dp, 13.dp), style = st(13, FontWeight.Bold))
        }
    }
    item { Row(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.spacedBy(14.dp)) { for (k in 0..1) Column(Modifier.weight(1f), Arrangement.spacedBy(7.dp)) { Text(if (k == 0) f.h.name else f.a.name, style = st(16, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis); if (!map) { for (m in d.lines[k].start) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Text(m.no, Modifier.width(24.dp), style = st(15, FontWeight.Bold)); Text(m.name, style = st(15), maxLines = 1, overflow = TextOverflow.Ellipsis) }; Spacer(Modifier.height(6.dp)) }; Text(t(R.string.f_subs), style = st(14, FontWeight.Medium, Dim)); for (m in d.lines[k].bench) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Text(m.no, Modifier.width(24.dp), style = st(15, FontWeight.Bold, if (m.sub) Lime else Dim)); Text(m.name, style = st(15, if (m.sub) FontWeight.Bold else FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis) } } } }
}
@Composable
private fun Tables(l: List<Table>, mark: Set<String>, go: (Page) -> Unit) {
    if (l.isEmpty()) { Note(t(R.string.f_notable)); return }
    val h = t(R.string.f_cols).split('|')
    LazyColumn(contentPadding = PaddingValues(bottom = 20.dp)) { for (tb in l) {
        item { Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) { Text(if (l.size > 1) tb.name else "", Modifier.weight(1f), style = st(16, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis); for (x in h) Text(x, Modifier.width(33.dp), style = st(13, FontWeight.Medium, Dim).copy(textAlign = TextAlign.Center), maxLines = 1) } }
        items(tb.rows) { r -> Row(Modifier.fillMaxWidth().background(if (r.club.id.isNotEmpty() && r.club.id in mark) Lime.copy(alpha = 0.13f) else Color.Transparent).clickable(r.club.id.isNotEmpty(), role = Role.Button) { go(TeamP(r.club)) }.heightIn(min = 48.dp).padding(start = 12.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${r.rank}", Modifier.width(26.dp), style = st(15, FontWeight.Bold, if (r.rank <= 4) Lime else Dim)); Logo(r.club.logo, r.club.name, 24.dp); Text(r.club.name, Modifier.weight(1f).padding(horizontal = 9.dp), style = st(15), maxLines = 1, overflow = TextOverflow.Ellipsis)
            for ((i, v) in listOf(r.p, r.w, r.d, r.l, r.gd, r.pts).withIndex()) Text(if (i == 4 && v > 0) "+$v" else "$v", Modifier.width(33.dp), style = st(15, if (i == 5) FontWeight.Bold else FontWeight.Medium, if (i == 5) Paper else Dim).copy(textAlign = TextAlign.Center), maxLines = 1) } }
    } }
}

// ---- lig ve takım ----
@Composable
private fun LeaguePage(l: League, back: () -> Unit, go: (Page) -> Unit) {
    val c = LocalContext.current; var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(if (l.table) 0 else 1) }
    Column(Modifier.fillMaxSize()) {
        Top(l.name, back) { Star(Fav.leagues.containsKey(l.slug), l.name) { Fav.toggle(c, l.slug) } }
        Tabs(listOf(t(R.string.f_table), t(R.string.f_fix), t(R.string.f_res)), tab) { tab = it }
        if (tab == 0) { val (s, again) = live(l.slug, { _: List<Table>? -> 0L }) { Foot.table(l.slug) }; val v = s.v; if (v == null) { if (s.fail) Note(t(R.string.f_notable), again) else Wait(8) } else Tables(v, Fav.teams.keys.toSet(), go) }
        else { val (s, again) = live("f" + l.slug, { x: List<Fx>? -> if (x?.any { it.state == 1 } == true) 60_000 else 0L }) { Foot.season(l.slug) }; val v = s.v; if (v == null) { if (s.fail) Note(t(R.string.f_fail), again) else Wait(8) } else Games(if (tab == 1) v.filter { it.state < 2 } else v.filter { it.state == 2 }.reversed(), go) }
    }
}
@Composable private fun Games(l: List<Fx>, go: (Page) -> Unit) { if (l.isEmpty()) Note(t(R.string.f_empty)) else LazyColumn(contentPadding = PaddingValues(bottom = 20.dp, top = 6.dp)) { items(l, key = { it.id }) { MatchRow(it, true, go) } } }
@Composable
private fun TeamPage(x: Club, back: () -> Unit, go: (Page) -> Unit) {
    val c = LocalContext.current; val (s, again) = live(x.id, { _: TeamInfo? -> 0L }) { Foot.team(x) }; var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }; val v = s.v; val on = Fav.teams.containsKey(x.id)
    Column(Modifier.fillMaxSize()) {
        Top(x.name, back)
        Row(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { Logo(x.logo, x.name, 66.dp); Column(Modifier.weight(1f)) { Text(x.name, style = st(23, FontWeight.Bold), maxLines = 2); if (!v?.summary.isNullOrEmpty()) Text(v!!.summary, style = st(15, FontWeight.Medium, Dim)) }; Btn(t(if (on) R.string.f_following else R.string.f_follow), fill = if (on) Paper.copy(alpha = 0.12f) else Lime, ink = if (on) Paper else Ink) { Fav.toggle(c, x) } }
        Tabs(listOf(t(R.string.f_fix), t(R.string.f_res), t(R.string.f_squad)), tab) { tab = it }
        if (v == null) { if (s.fail) Note(t(R.string.f_fail), again) else Wait() } else when (tab) { 0 -> Games(v.next, go); 1 -> Games(v.past, go); else -> { val pn = t(R.string.f_pos).split('|'); if (v.squad.isEmpty()) Note(t(R.string.f_empty)) else LazyColumn(contentPadding = PaddingValues(bottom = 20.dp)) { listOf("G", "D", "M", "F").forEachIndexed { i, p -> val g = v.squad.filter { it.pos.startsWith(p) }.sortedBy { it.no.toIntOrNull() ?: 999 }; if (g.isNotEmpty()) { item { Head1(pn[i]) }; items(g) { m -> Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp), Arrangement.spacedBy(12.dp)) { Text(m.no.ifEmpty { "-" }, Modifier.width(30.dp), style = st(17, FontWeight.Bold, Lime)); Text(m.name, style = st(17)) } } } } } } }
    }
}

// ---- bildirim ayarları ----
@Composable
private fun AlertsPage(a: MainActivity, close: () -> Unit) {
    val p = remember { Alerts.pref(a) }; var v by remember { mutableIntStateOf(0) }; val can = remember(v, a.permTick) { Alerts.can(a) }; val snd = remember(v) { p.getInt("sound", 0) }; var vol by remember { mutableFloatStateOf(p.getInt("vol", 80).toFloat()) }
    Column(Modifier.fillMaxSize().background(Ink).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}.windowInsetsPadding(safe()).padding(horizontal = 18.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 720.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text(t(R.string.a_t), Modifier.weight(1f), style = st(28, FontWeight.Bold)); Btn(t(R.string.close), fill = Lime, ink = Ink, on = close) }
        LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
            item { Text(t(R.string.f_favhint), style = st(15, FontWeight.Medium, Dim)) }
            if (!can) item { Column(Modifier.fillMaxWidth().background(Card, RoundedCornerShape(14.dp)).padding(14.dp), Arrangement.spacedBy(10.dp)) { Text(t(R.string.p_not_s), style = st(16)); Btn(t(R.string.p_go), fill = Lime, ink = Ink) { a.askNotify() } } }
            for ((k, n) in listOf("start" to R.string.a_start, "goal" to R.string.a_goal, "end" to R.string.a_end)) item { var on by remember { mutableStateOf(Alerts.on(a, k)) }; Tog(t(n), on) { on = it; p.edit().putBoolean(k, it).apply() } }
            item { Head(t(R.string.a_sound)); Spacer(Modifier.height(6.dp)); Pick(listOf(t(R.string.snd_crowd), t(R.string.snd_horn), t(R.string.whistle), t(R.string.snd_phone), t(R.string.off)), snd) { p.edit().putInt("sound", it).apply(); v++; Alerts.sound(a, it, vol.toInt()) } }
            if (snd != 4) item { Text(L.f(R.string.a_vol, L.pct(vol.toInt())), style = st(17)); Bar(vol, 0f..100f, { p.edit().putInt("vol", vol.toInt()).apply(); Alerts.sound(a, snd, vol.toInt()) }) { vol = it }; Btn(t(R.string.a_try), Modifier.fillMaxWidth()) { Alerts.sound(a, snd, vol.toInt()) } }
        }
    }
}


