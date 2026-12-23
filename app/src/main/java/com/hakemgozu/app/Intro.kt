package com.hakemgozu.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/** Açılış: top yay çizerek gelir, seker, indiği yerde halka açılır, ad yükselir; sonra sahne topun içine doğru açılır. Dokununca geçilir. */
@Composable
fun Splash(done: () -> Unit) {
    val p = remember { Animatable(0f) }; val out = remember { Animatable(0f) }; var skip by remember { mutableStateOf(false) }
    LaunchedEffect(skip) { if (skip) { out.animateTo(1f, tween(180)); done() } }
    LaunchedEffect(Unit) { p.animateTo(1f, tween(1500, easing = LinearEasing)); delay(180); out.animateTo(1f, tween(320)); done() }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1 - out.value; val s = 1 + 0.35f * out.value; scaleX = s; scaleY = s }.background(Ink).clickable(remember { MutableInteractionSource() }, null) { skip = true }, Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val u = p.value; val m = size.minDimension; val gx = size.width / 2; val gy = size.height * 0.46f
            // 0..0.42 uçuş, sonra sönen sekmeler
            fun at(v: Float): Offset { if (v < 0.42f) { val k = v / 0.42f; return Offset(gx - m * 0.62f * (1 - k), gy - m * 0.62f * 4 * k * (1 - k) * (0.55f + 0.45f * (1 - k))) }; val w = v - 0.42f; val hop = if (w < 0.2f) 0.2f * 4 * (w / 0.2f) * (1 - w / 0.2f) else if (w < 0.32f) 0.06f * 4 * ((w - 0.2f) / 0.12f) * (1 - (w - 0.2f) / 0.12f) else 0f; return Offset(gx, gy - m * hop) }
            val r = m * 0.062f; val floor = gy + r
            for (k in 0..1) { val w = ((u - 0.42f - k * 0.1f) / 0.5f).coerceIn(0f, 1f); if (w > 0) { val q = 1 - (1 - w).pow(3); drawOval(Lime.copy(alpha = (1 - w) * 0.9f), Offset(gx - m * 0.42f * q, floor - m * 0.11f * q), Size(m * 0.84f * q, m * 0.22f * q), style = Stroke(3.dp.toPx() * (1 - w) + 1f)) } }
            if (u > 0.42f) { val q = 1 - exp(-(u - 0.42f) * 14); drawOval(Lime.copy(alpha = 0.75f), Offset(gx - m * 0.15f * q, floor - m * 0.04f * q), Size(m * 0.3f * q, m * 0.08f * q), style = Stroke(2.5.dp.toPx())) }
            val b = at(u); for (i in 1..16) { val v = u - i * 0.009f; if (v > 0 && u < 0.66f) { val z = at(v); drawLine(Lime.copy(alpha = 0.55f * (1 - i / 16f)), at(v + 0.009f), z, r * 0.55f * (1 - i / 17f), StrokeCap.Round) } }
            rotate(u * 900, b) { drawCircle(Paper, r, b); val s = Path(); for (j in 0..4) { val a = 2 * PI * j / 5; val x = b.x + r * 0.36f * cos(a).toFloat(); val y = b.y + r * 0.36f * sin(a).toFloat(); if (j == 0) s.moveTo(x, y) else s.lineTo(x, y); drawLine(Ink, Offset(x, y), Offset(b.x + r * 0.98f * cos(a).toFloat(), b.y + r * 0.98f * sin(a).toFloat()), r * 0.09f) }; s.close(); drawPath(s, Ink) }
        }
        Row(Modifier.fillMaxWidth().fillMaxHeight(0.36f).align(Alignment.BottomCenter), Arrangement.Center) {
            "Live Football".forEachIndexed { i, c -> val w = ((p.value - 0.46f - i * 0.016f) / 0.2f).coerceIn(0f, 1f); val e = 1 - (1 - w).pow(3); Text(c.toString(), Modifier.graphicsLayer { alpha = e; translationY = (1 - e) * 34 * density }, style = st(44, FontWeight.Bold, if (i < 4) Lime else Paper)) }
        }
    }
}

/** İlk açılış: hangi izin neden gerekli. Reddedilse de uygulama açılır. */
@Composable
fun Permits(a: MainActivity, done: () -> Unit) {
    val cam = remember(a.permTick) { a.hasCam() }; val note = remember(a.permTick) { Alerts.can(a) }; val all = cam && note; var asked by remember { mutableStateOf(false) }; var show by remember { mutableStateOf(false) }; LaunchedEffect(Unit) { show = true }
    BackHandler { done() }
    Column(Modifier.fillMaxSize().background(Ink).clickable(remember { MutableInteractionSource() }, null) {}.windowInsetsPadding(safe()).verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth(), Arrangement.spacedBy(14.dp)) {
            Text(t(R.string.p_t), style = st(34, FontWeight.Bold)); Text(t(R.string.p_s), style = st(18, FontWeight.Medium, Dim)); Spacer(Modifier.height(4.dp))
            listOf(Triple(R.string.camera, R.string.p_cam_s, cam), Triple(R.string.p_not, R.string.p_not_s, note)).forEachIndexed { i, (n, s, ok) ->
                AnimatedVisibility(show, enter = fadeIn(tween(260, 90 * i + 80)) + slideInVertically(tween(320, 90 * i + 80)) { it / 3 }) {
                    Row(Modifier.fillMaxWidth().background(Paper.copy(alpha = 0.08f), RoundedCornerShape(16.dp)).padding(16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) { Text(t(n), style = st(20, FontWeight.Bold)); Text(t(s), style = st(16, FontWeight.Medium, Dim)) }
                        val k by androidx.compose.animation.core.animateFloatAsState(if (ok) 1f else 0f, spring(0.6f, 400f), label = "")
                        Canvas(Modifier.size(30.dp)) { drawCircle(if (ok) Lime else Paper.copy(alpha = 0.25f), style = if (ok) androidx.compose.ui.graphics.drawscope.Fill else Stroke(2.dp.toPx())); if (k > 0) { val w = 3.dp.toPx(); val z = size.width; drawLine(Ink, Offset(z * 0.28f, z * 0.52f), Offset(z * 0.44f, z * 0.68f), w * k, StrokeCap.Round); drawLine(Ink, Offset(z * 0.44f, z * 0.68f), Offset(z * 0.73f, z * 0.36f), w * k, StrokeCap.Round) } }
                    }
                }
            }
            Text(t(R.string.p_priv), style = st(15, FontWeight.Medium, Dim)); Spacer(Modifier.height(6.dp))
            Btn(t(if (all || asked) R.string.p_done else R.string.p_go), Modifier.fillMaxWidth(), Lime, Ink) { if (all || asked) done() else { asked = true; a.askAll() } }
            if (!all && !asked) Btn(t(R.string.p_skip), Modifier.fillMaxWidth(), on = done)
        }
    }
}
