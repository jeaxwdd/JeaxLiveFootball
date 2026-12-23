package com.hakemgozu.app

import android.content.Context
import android.util.Log
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.TensorBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** RGBA kare; her piksel 0xAABBGGRR (little-endian RGBA_8888). */
class Frame(val w: Int, val h: Int) {
    val px = IntArray(w * h)
    var t = 0L
}

/** Kutu merkezi ve boyutu, kare pikseli cinsinden. */
class Det(val ball: Boolean, val score: Float, val x: Float, val y: Float, val w: Float, val h: Float)

fun isGrass(c: Int): Boolean {
    val r = c and 255; val g = c shr 8 and 255; val b = c shr 16 and 255
    return g > 32 && g * 20 > r * 19 && g * 10 > b * 11 && (g - b) + (g - r) > 14
}

/** Kutunun ayak altındaki çim oranı (0..1). */
fun grassUnder(f: Frame, d: Det): Float {
    var n = 0; var k = 0
    for (j in 0..2) for (i in -3..3) {
        val x = (d.x + i * 0.22f * max(d.w, 8f)).toInt()
        val y = (d.y + d.h * (if (d.ball) 0.9f + j * 0.35f else 0.5f + j * 0.035f) + 1).toInt()
        if (x < 0 || x >= f.w || y < 0 || y >= f.h) continue
        n++; if (isGrass(f.px[y * f.w + x])) k++
    }
    return if (n < 6) 1f else k / n.toFloat()
}

fun grassFraction(f: Frame): Float {
    var n = 0; var k = 0; var y = f.h / 3
    while (y < f.h) { var x = 8; while (x < f.w) { n++; if (isGrass(f.px[y * f.w + x])) k++; x += 24 }; y += 24 }
    return k / n.toFloat()
}

class Detector(ctx: Context, quality: Int = 0) {
    private var size = 416
    private var input = FloatArray(0)
    private val model: CompiledModel
    private val inBuf: List<TensorBuffer>
    private val outBuf: List<TensorBuffer>
    val gpu: Boolean

    init {
        // Bazı GPU sürücüleri uygulamayı çökertebiliyor: deneme sırasında çöktüysek bir sonraki açılışta CPU kullan.
        val pref = ctx.getSharedPreferences("gpu", Context.MODE_PRIVATE)
        var loaded: Triple<CompiledModel, List<TensorBuffer>, List<TensorBuffer>>? = null
        if (!pref.getBoolean("denemede", false)) {
            pref.edit().putBoolean("denemede", true).commit()
            // her karede bakabilen küçük model, seyrek bakan büyük modelden iyidir: büyük model yalnız yeterince hızlıysa
            val all = listOf(Triple("yolox_s.tflite", SIZE_S, 20f), Triple("yolox_tiny.tflite", 416, if (quality == 2) 1e9f else 34f), Triple("yolox_nano.tflite", 416, 1e9f))
            val known = if (quality == 0) pref.getInt("secim", 0) else 0      // hız ölçümü bir kez yapılır, sonraki açılış hızlı olur
            // düşük öncelik ekran akıcılığını korur; sürücü desteklemiyorsa varsayılan ayar
            for ((n, x) in (if (quality == 1) all.drop(2) else if (quality == 2) all.drop(1) else all.drop(known)).withIndex()) for (low in listOf(true, false)) if (loaded == null) {
                try {
                    val opt = CompiledModel.Options(Accelerator.GPU); if (low) opt.gpuOptions = CompiledModel.GpuOptions(priority = CompiledModel.GpuOptions.Priority.LOW)
                    loaded = load(ctx, x.first, opt, x.second, x.third); if (quality == 0) pref.edit().putInt("secim", known + n).apply()
                } catch (e: Slow) { Log.i("HakemGozu", "${x.first}: $e"); break }
                catch (e: Throwable) { Log.w("HakemGozu", "${x.first} GPU acilamadi (dusuk oncelik=$low): $e") }
            }
            pref.edit().putBoolean("denemede", false).commit()
        }
        gpu = loaded != null
        val m = loaded ?: load(ctx, "yolox_nano.tflite", CompiledModel.Options(Accelerator.CPU).apply {
            cpuOptions = CompiledModel.CpuOptions(numThreads = min(4, max(2, Runtime.getRuntime().availableProcessors() / 2)))
        }, 416, 1e9f)
        model = m.first; inBuf = m.second; outBuf = m.third
    }

    private fun load(ctx: Context, asset: String, opt: CompiledModel.Options, sz: Int, limitMs: Float): Triple<CompiledModel, List<TensorBuffer>, List<TensorBuffer>> {
        val m = CompiledModel.create(ctx.assets, asset, opt)
        try {
            val i = m.createInputBuffers(); val o = m.createOutputBuffers()
            size = sz; input = FloatArray(sz * sz * 3) { 114f }; i[0].writeFloat(input); m.run(i, o)
            val r = o[0].readFloat()
            check(r.size == 21 * (sz / 32) * (sz / 32) * 85 && r.none { it.isNaN() } && r.any { it != 0f }) { "model ciktisi gecersiz" }
            if (limitMs < 1e6f) {
                val ms = List(6) { val t = System.nanoTime(); i[0].writeFloat(input); m.run(i, o); o[0].readFloat(); (System.nanoTime() - t) / 1e6f }.sorted()[2]
                if (ms > limitMs) throw Slow(ms)
            }
            Log.i("HakemGozu", "model: $asset")
            return Triple(m, i, o)
        } catch (e: Throwable) { m.close(); throw e }
    }

    private class Slow(ms: Float) : Exception("bu telefonda yavas: $ms ms")

    fun scale(w: Int, h: Int) = min(size / w.toFloat(), size / h.toFloat())
    /** Tam kare tuvale sığınca boş kalan şeridin eni: topun yakın planı buraya birebir ölçekte konur. */
    fun spare(f: Frame) = min(size - (min(f.w, f.h) * scale(f.w, f.h)).toInt() - 6, size / 2)

    /** Karenin [x0],[y0],[w]x[h] bölgesini tarar; sonuçlar tam kare koordinatında [out] listesine eklenir. */
    fun run(f: Frame, x0: Int, y0: Int, w: Int, h: Int, out: MutableList<Det>, ballThr: Float, manThr: Float = 0.3f) {
        input.fill(114f); val r = scale(w, h)
        fillInput(f, x0, y0, w, h, 0, 0, min(size, (w * r).toInt()), min(size, (h * r).toInt()))
        infer(); decode(f, x0, y0, w, h, r, 0f, 0f, size.toFloat(), size.toFloat(), out, ballThr, manThr)
    }

    /** Tek bakışta tam kare + topun çevresinin yakın planı ([bs] px kenarlı kare; 0 ise yok). */
    fun mosaic(f: Frame, bx: Int, by: Int, bs: Int, out: MutableList<Det>, ballThr: Float, zoomThr: Float, manThr: Float) {
        input.fill(114f); val r = scale(f.w, f.h); val tw = min(size, (f.w * r).toInt()); val th = min(size, (f.h * r).toInt())
        fillInput(f, 0, 0, f.w, f.h, 0, 0, tw, th)
        val sp = spare(f); val wide = f.w >= f.h; val ox = if (wide) 0 else size - sp; val oy = if (wide) size - sp else 0
        if (bs > 0) fillInput(f, bx, by, bs, bs, ox, oy, sp, sp)
        infer()
        decode(f, 0, 0, f.w, f.h, r, 0f, 0f, if (wide) size.toFloat() else tw + 3f, if (wide) th + 3f else size.toFloat(), out, ballThr, manThr)
        if (bs > 0) decode(f, bx, by, bs, bs, sp / bs.toFloat(), ox.toFloat(), oy.toFloat(), ox + sp.toFloat(), oy + sp.toFloat(), out, zoomThr, 2f)
    }

    /** Ufuk şeridi: karenin bütün eni, birebir ölçekte, tuvalde alt alta dizilir. Uzaktaki küçük oyuncu ve top küçültülmeden görülür. */
    fun stripH(f: Frame) = min(size / max(1, (f.w + size - 1) / size.coerceAtMost(f.w)).coerceAtMost(3) - 1, f.h)
    fun stripW(f: Frame) = min(size, f.w)
    fun strip(f: Frame, y0: Int, out: MutableList<Det>, ballThr: Float, manThr: Float) {
        input.fill(114f); val tw = stripW(f); val th = stripH(f); val n = min(size / (th + 1), (f.w + tw - 1) / tw)
        for (i in 0 until n) fillInput(f, stripX(f, i, n), y0, tw, th, 0, i * (th + 1), tw, th)
        infer()
        for (i in 0 until n) decode(f, stripX(f, i, n), y0, tw, th, 1f, 0f, i * (th + 1f), tw.toFloat(), i * (th + 1f) + th, out, ballThr, manThr)
    }
    private fun stripX(f: Frame, i: Int, n: Int) = if (n < 2) 0 else (f.w - stripW(f)) * i / (n - 1)

    private var o = FloatArray(0)
    private fun infer() { inBuf[0].writeFloat(input); model.run(inBuf, outBuf); o = outBuf[0].readFloat() }

    /** Tuvalin ([ox],[oy])..([ex],[ey]) penceresine düşen kutular; [r]: tuval pikseli / kare pikseli. */
    private fun decode(f: Frame, x0: Int, y0: Int, w: Int, h: Int, r: Float, ox: Float, oy: Float, ex: Float, ey: Float, out: MutableList<Det>, ballThr: Float, manThr: Float) {
        var a = 0; val o = o
        for (s in intArrayOf(8, 16, 32)) {
            val n = size / s
            for (gy in 0 until n) for (gx in 0 until n) {
                val k = a++ * 85; val obj = o[k + 4]
                if (obj < 0.04f) continue
                val sp = obj * o[k + 5]; val sb = obj * o[k + 5 + 32]
                val ball = sb > sp
                if (ball && sb < ballThr || !ball && sp < manThr) continue
                val mx = (o[k] + gx) * s; val my = (o[k + 1] + gy) * s
                if (mx < ox || mx >= ex || my < oy || my >= ey) continue
                val bw = exp(o[k + 2]) * s / r; val bh = exp(o[k + 3]) * s / r; val cx = (mx - ox) / r; val cy = (my - oy) / r
                if (!ball) {
                    // bölge kenarında kesilen oyuncuyu at; komşu bölge ya da tam kare onu bütün görür
                    if (x0 > 0 && cx - bw / 2 < 4 || y0 > 0 && cy - bh / 2 < 4) continue
                    if (x0 + w < f.w && cx + bw / 2 > w - 4 || y0 + h < f.h && cy + bh / 2 > h - 4) continue
                    if (bh < bw * 0.7f) continue
                } else if (ox + oy > 0 && (cx < 3 && x0 > 0 || cy < 3 && y0 > 0 || cx > w - 3 && x0 + w < f.w || cy > h - 3 && y0 + h < f.h)) continue
                out.add(Det(ball, if (ball) sb else sp, cx + x0, cy + y0, bw, bh))
            }
        }
    }

    private fun fillInput(f: Frame, x0: Int, y0: Int, w: Int, h: Int, ox: Int, oy: Int, tw: Int, th: Int) {
        val px = f.px; val fw = f.w; val inp = input
        val sx = (w shl 16) / tw; val sy = (h shl 16) / th
        for (y in 0 until th) {
            val fy = max(0, y * sy + sy / 2 - 32768); val iy = min(y0 + (fy shr 16), f.h - 1); val iy2 = min(iy + 1, f.h - 1)
            val wy = fy shr 8 and 255; val ra = iy * fw; val rb = iy2 * fw
            var o = ((y + oy) * size + ox) * 3; var fx = max(0, sx / 2 - 32768)
            for (x in 0 until tw) {
                val ix = min(x0 + (fx shr 16), fw - 1); val ix2 = if (ix + 1 < fw) ix + 1 else ix; val wx = fx shr 8 and 255
                val a = px[ra + ix]; val b = px[ra + ix2]; val c = px[rb + ix]; val d = px[rb + ix2]
                val w11 = wx * wy; val w10 = (wx shl 8) - w11; val w01 = (wy shl 8) - w11; val w00 = 65536 - w10 - w01 - w11
                // çift doğrusal örnekleme, BGR sırası (YOLOX)
                inp[o++] = ((a shr 16 and 255) * w00 + (b shr 16 and 255) * w10 + (c shr 16 and 255) * w01 + (d shr 16 and 255) * w11 ushr 16).toFloat()
                inp[o++] = ((a shr 8 and 255) * w00 + (b shr 8 and 255) * w10 + (c shr 8 and 255) * w01 + (d shr 8 and 255) * w11 ushr 16).toFloat()
                inp[o++] = ((a and 255) * w00 + (b and 255) * w10 + (c and 255) * w01 + (d and 255) * w11 ushr 16).toFloat()
                fx += sx
            }
        }
    }

    fun close() { inBuf.forEach { it.close() }; outBuf.forEach { it.close() }; model.close() }

    private companion object { const val SIZE_S = 640 }
}

fun nms(d: List<Det>): List<Det> {
    val s = d.sortedByDescending { it.score }; val keep = ArrayList<Det>()
    for (a in s) {
        if (keep.none { b ->
                val iw = min(a.x + a.w / 2, b.x + b.w / 2) - max(a.x - a.w / 2, b.x - b.w / 2)
                val ih = min(a.y + a.h / 2, b.y + b.h / 2) - max(a.y - a.h / 2, b.y - b.h / 2)
                a.ball == b.ball && iw > 0 && ih > 0 && iw * ih / (a.w * a.h + b.w * b.h - iw * ih) > 0.5f
            }) keep.add(a)
    }
    return keep
}

/** İki kare arasındaki genel görüntü kayması (sensör pozu yokken: video ve TV modu). Satır/sütun izdüşümü korelasyonu. */
class ImageMotion {
    private var pc: FloatArray? = null
    private var pr: FloatArray? = null
    var dx = 0f; private set
    var dy = 0f; private set
    /** Sahne kesmesi: karşılaştırma tutmadı. */
    var cut = false; private set

    fun reset() { pc = null; pr = null }

    fun update(f: Frame) {
        val step = max(1, max(f.w, f.h) / 320); val nc = f.w / step; val nr = f.h / step
        val c = FloatArray(nc); val r = FloatArray(nr)
        for (y in 0 until nr) for (x in 0 until nc) {
            val p = f.px[y * step * f.w + x * step]; val g = ((p and 255) + 2 * (p shr 8 and 255) + (p shr 16 and 255)).toFloat()
            c[x] += g; r[y] += g
        }
        for (i in 0 until nc) c[i] /= nr; for (i in 0 until nr) r[i] /= nc
        diff(c); diff(r)
        val a = pc; val b = pr
        cut = false
        if (a != null && b != null && a.size == nc) {
            val (sx, qx) = shift(a, c, 28); val (sy, qy) = shift(b, r, 16)
            dx = sx * step; dy = sy * step
            cut = qx > 0.85f && qy > 0.85f
            if (cut) { dx = 0f; dy = 0f }
        } else { dx = 0f; dy = 0f }
        pc = c; pr = r
    }

    private fun diff(v: FloatArray) { for (i in 0 until v.size - 1) v[i] = v[i + 1] - v[i]; v[v.size - 1] = 0f }

    private fun shift(a: FloatArray, b: FloatArray, m: Int): Pair<Float, Float> {
        val e = FloatArray(2 * m + 1); var best = m; var norm = 1e-3f
        for (i in m until a.size - m) norm += a[i] * a[i] + b[i] * b[i]
        for (s in -m..m) {
            var q = 0f; for (i in m until a.size - m) { val d = b[i + s] - a[i]; q += d * d }
            e[s + m] = q; if (q < e[best] || s == -m) best = s + m
        }
        var sub = 0f
        if (best in 1 until 2 * m) { val l = e[best - 1]; val r = e[best + 1]; val den = l - 2 * e[best] + r; if (den > 0) sub = clamp(0.5f * (l - r) / den, -0.5f, 0.5f) }
        return Pair(best - m + sub, e[best] / norm)
    }
}

/** Bu eğimin üstü ufuk ve gökyüzüdür: arkasında çim aranmaz. */
const val HIGH = -0.02f

/** Kutuları açısal ölçüme çevirir; saha dışındakileri, kafa ve reklam gibi sahte topları eler. */
fun toObs(f: Frame, dets: List<Det>, cam: Cam, pxAng: Float, ballKnown: Boolean): List<Obs> {
    val pitchGreen = grassFraction(f) > 0.2f; val w = f.w.toFloat(); val out = ArrayList<Obs>()
    for (d in dets) {
        if (d.ball) {
            cam.unproject((d.x - f.w / 2) / w, (d.y - f.h / 2) / w)
            val ha = d.h * pxAng; val wa = d.w * pxAng
            if (cam.pitch < -0.02f && max(ha, wa) < 0.35f * BALL_D * -cam.pitch / cam.h) continue
            if (!ballKnown) {
                // yerdeki bir top bu uzaklıkta bu kadar büyük görünemez
                if (cam.pitch < -0.02f && min(ha, wa) > 2.4f * BALL_D * -cam.pitch / cam.h + 3 * pxAng) continue
                // net görülen top gökyüzü önünde de toptur; ufkun üstündeki soluk adayı izleyici ancak hareket ediyorsa kabul eder
                if (d.score < 0.5f && cam.pitch < HIGH && pitchGreen && grassUnder(f, d) < 0.35f) continue
                if (d.score < 0.6f && dets.any { p -> !p.ball && abs(d.x - p.x) < p.w * 0.5f && d.y - (p.y - p.h / 2) in -0.05f * p.h..0.35f * p.h }) continue // kafa
            }
            out.add(Obs(true, d.score, cam.yaw, cam.pitch, ha, wa))
        } else {
            if (pitchGreen && grassUnder(f, d) < 0.3f) continue
            cam.unproject((d.x - f.w / 2) / w, (d.y - d.h / 2 - f.h / 2) / w); val top = cam.pitch
            cam.unproject((d.x - f.w / 2) / w, (d.y + d.h / 2 - f.h / 2) / w)
            val c = torso(f, d)
            out.add(Obs(false, d.score, cam.yaw, cam.pitch, max(top - cam.pitch, pxAng), d.w * pxAng, c[0], c[1], c[2], d.y + d.h / 2 > f.h - 4))
        }
    }
    return out
}

fun torso(f: Frame, d: Det): FloatArray {
    val a = FloatArray(4); val g = FloatArray(4)
    for (j in 0..7) for (i in 0..5) {
        val x = (d.x + d.w * (i / 5f - 0.5f) * 0.42f).toInt(); val y = (d.y - d.h / 2 + d.h * (0.2f + 0.28f * j / 7f)).toInt()
        if (x !in 0 until f.w || y !in 0 until f.h) continue
        val p = f.px[y * f.w + x]; val o = if (isGrass(p)) g else a
        o[0] += (p and 255).toFloat(); o[1] += (p shr 8 and 255).toFloat(); o[2] += (p shr 16 and 255).toFloat(); o[3] += 1f
    }
    val o = if (a[3] >= 0.3f * (a[3] + g[3])) a else g
    return if (o[3] < 1f) floatArrayOf(-1f, 0f, 0f) else floatArrayOf(o[0] / o[3], o[1] / o[3], o[2] / o[3])
}

/** Sensörsüz modda ufuk: oyuncu boyu, ayağın ufka uzaklığıyla orantılıdır; eğimlerin ortancasından ufku bul. */
fun horizonStep(obs: List<Obs>, pxAng: Float, settled: Boolean): Float {
    val p = obs.filter { !it.ball && it.ha > 12 * pxAng }; if (p.size < 4) return 0f
    val s = ArrayList<Float>()
    for (i in p.indices) for (j in 0 until i) { val dh = p[i].ha - p[j].ha; if (abs(dh) > 0.15f * max(p[i].ha, p[j].ha)) s.add((p[j].pitch - p[i].pitch) / dh) }
    if (s.size < 3) return 0f
    s.sort(); val m = s[s.size / 2]; if (m < 0.2f || m > 40f) return 0f    // m = kamera yüksekliği / oyuncu boyu
    val h = p.map { it.pitch + m * it.ha }.sorted()[p.size / 2]             // ufkun şu anki poza göre açısı; 0 olmalı
    return if (!settled) h else if (abs(h) < 0.01f) 0f else clamp(h * 0.03f, -0.002f, 0.002f)
}
