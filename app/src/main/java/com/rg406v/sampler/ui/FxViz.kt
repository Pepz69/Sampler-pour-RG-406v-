package com.rg406v.sampler.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.rg406v.sampler.audio.Param
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rg406v.sampler.SamplerState
import com.rg406v.sampler.TAB_PUNCH
import com.rg406v.sampler.audio.PunchFx
import com.rg406v.sampler.audio.BitcrusherFx
import com.rg406v.sampler.audio.ChorusFx
import com.rg406v.sampler.audio.CompressorFx
import com.rg406v.sampler.audio.DelayFx
import com.rg406v.sampler.audio.DistortionFx
import com.rg406v.sampler.audio.Effect
import com.rg406v.sampler.audio.FilterFx
import com.rg406v.sampler.audio.FilterverseFx
import com.rg406v.sampler.audio.ManipulatorFx
import com.rg406v.sampler.audio.PadParams
import com.rg406v.sampler.audio.ReverbFx
import com.rg406v.sampler.audio.Wavetables
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/*
 * Visualisations façon Grainbrick : chaque effet, chaque mode de pad et chaque outil d'édition dessine ce qu'il
 * fait au son. Tout est calculé à partir des réglages : un bouton qu'on tourne redessine la courbe tout de suite.
 */

private const val TWO_PI_F = (2.0 * PI).toFloat()

/** Spectre du son en direct, partagé par tous les graphiques pour les faire réagir à la musique. */
internal object VizBus {
    @Volatile var bins: FloatArray? = null
    fun energy(): Float {
        val b = bins ?: return 0f
        var sum = 0f
        for (v in b) sum += v
        return (sum / b.size * 1.6f).coerceIn(0f, 1f)
    }
}

/** Trait lumineux : trois passes de plus en plus larges et transparentes autour du trait net. */
private fun DrawScope.glowPath(p: Path, c: Color, w: Float = 2.dp.toPx()) {
    drawPath(p, c.copy(alpha = 0.10f), style = Stroke(w * 5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(p, c.copy(alpha = 0.22f), style = Stroke(w * 2.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(p, c, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** Une bande lumineuse qui balaie le graphique de gauche à droite, comme un scanner. */
private fun DrawScope.scanLine(col: Color, period: Float = 2.6f) {
    val x = ((nowSec() % period) / period) * (size.width + 80.dp.toPx()) - 40.dp.toPx()
    val bw = 40.dp.toPx()
    drawRect(
        Brush.horizontalGradient(listOf(Color.Transparent, col.copy(alpha = 0.28f), Color.Transparent), startX = x - bw, endX = x + bw),
        Offset(x - bw, 0f),
        Size(bw * 2f, size.height),
    )
    drawLine(col.copy(alpha = 0.7f), Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
}

/** Point situé à la fraction f (0..1) de la longueur d'une ligne brisée. */
private fun pointAlong(pts: List<Offset>, f: Float): Offset {
    var total = 0f
    for (i in 1 until pts.size) total += (pts[i] - pts[i - 1]).getDistance()
    var left = f.coerceIn(0f, 1f) * total
    for (i in 1 until pts.size) {
        val seg = (pts[i] - pts[i - 1]).getDistance()
        if (left <= seg || i == pts.size - 1) {
            val t = if (seg > 0f) (left / seg).coerceIn(0f, 1f) else 0f
            return Offset(pts[i - 1].x + (pts[i].x - pts[i - 1].x) * t, pts[i - 1].y + (pts[i].y - pts[i - 1].y) * t)
        }
        left -= seg
    }
    return pts.last()
}

/** Vrai quand le graphique est affiché en plein écran. */
internal val LocalVizFull = compositionLocalOf { false }

/** Contenu actuellement affiché en plein écran (null = aucun) et réglages proposés dessous. */
internal object VizFull {
    var content by mutableStateOf<(@Composable () -> Unit)?>(null)
    var knobs: List<Param> = emptyList()
}

/**
 * Cadre commun : fond sombre, bord arrondi, redessiné en continu si `live`.
 * `onTouch(x, y, début)` reçoit le doigt en position 0..1 (y = 0 en haut) ; `handle` donne la position
 * actuelle de la poignée, dessinée en rond blanc avec un réticule.
 */
@Composable
private fun VizCanvas(
    live: Boolean = true,
    height: Dp = 96.dp,
    handle: (() -> Offset?)? = null,
    onTouch: ((Float, Float, Boolean) -> Unit)? = null,
    draw: DrawScope.() -> Unit,
) {
    val tick = rememberTick(40)
    val shape = RoundedCornerShape(12.dp)
    val full = LocalVizFull.current
    val cfg = LocalConfiguration.current
    val hh = if (full) (height * 2.6f).coerceAtMost((cfg.screenHeightDp * 0.58f).dp) else height * 1.35f
    val touch = rememberUpdatedState(onTouch)
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(hh)
            .clip(shape)
            .background(Bg, shape)
            .border(1.dp, Line, shape)
            .pointerInput(onTouch != null) {
                if (onTouch == null) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val h = size.height.toFloat().coerceAtLeast(1f)
                    touch.value?.invoke((down.position.x / w).coerceIn(0f, 1f), (down.position.y / h).coerceIn(0f, 1f), true)
                    down.consume()
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull() ?: break
                        if (!c.pressed) break
                        touch.value?.invoke((c.position.x / w).coerceIn(0f, 1f), (c.position.y / h).coerceIn(0f, 1f), false)
                        c.consume()
                    }
                }
            }
    ) {
        if (live) tick.intValue
        draw()
        if (live) {
            // la bordure s'allume avec l'énergie du son en direct
            val en = VizBus.energy()
            if (en > 0.03f) {
                drawRoundRect(
                    Violet.copy(alpha = (en * 1.4f).coerceAtMost(0.85f)),
                    Offset(1f, 1f),
                    Size(size.width - 2f, size.height - 2f),
                    CornerRadius(12.dp.toPx()),
                    style = Stroke(2.dp.toPx()),
                )
            }
        }
        val hd = handle?.invoke()
        if (hd != null) {
            val cx = hd.x.coerceIn(0f, 1f) * size.width
            val cy = hd.y.coerceIn(0f, 1f) * size.height
            val dash = PathEffect.dashPathEffect(floatArrayOf(4f, 6f))
            drawLine(Color.White.copy(alpha = 0.25f), Offset(cx, 0f), Offset(cx, size.height), strokeWidth = 1f, pathEffect = dash)
            drawLine(Color.White.copy(alpha = 0.25f), Offset(0f, cy), Offset(size.width, cy), strokeWidth = 1f, pathEffect = dash)
            drawCircle(Color.White.copy(alpha = 0.18f), 22.dp.toPx(), Offset(cx, cy))
            drawCircle(Color.White, 11.dp.toPx(), Offset(cx, cy), style = Stroke(2.5.dp.toPx()))
            drawCircle(Pink, 5.5.dp.toPx(), Offset(cx, cy))
        }
    }
}

/** Ajoute le bouton « plein écran » en haut à droite du graphique. En plein écran, affiche seulement le contenu. */
@Composable
private fun Vizable(knobs: List<Param>, body: @Composable () -> Unit) {
    if (LocalVizFull.current) {
        body()
        return
    }
    Box {
        Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp)) { body() }
        val sh = RoundedCornerShape(8.dp)
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .size(40.dp)
                .clip(sh)
                .background(Bg.copy(alpha = 0.75f), sh)
                .border(1.dp, Line, sh)
                .clickable {
                    VizFull.knobs = knobs
                    VizFull.content = { body() }
                },
            contentAlignment = Alignment.Center,
        ) { Text("⤢", fontSize = 20.sp, color = TextHi) }
    }
}

/**
 * Plein écran : un calque posé sur l'appli (pas une fenêtre séparée), donc la manette et les pads continuent de
 * jouer, rien ne le ferme par erreur, et les 16 pads restent touchables en bas pour entendre ce qu'on règle.
 * Se ferme avec « fermer ✕ » ou le bouton retour.
 */
@Composable
internal fun VizFullscreen(state: SamplerState) {
    val c = VizFull.content ?: return
    androidx.activity.compose.BackHandler { VizFull.content = null }
    Box(
        Modifier
            .fillMaxSize()
            .background(Bg)
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        Column(Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 8.dp)) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 44.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
            ) {
                CompositionLocalProvider(LocalVizFull provides true) { c() }
                val ks = VizFull.knobs
                if (ks.isNotEmpty()) {
                    Text("réglages · ou touche directement le graphique · les pads du bas jouent le son", fontSize = 10.sp, color = Dim)
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        ks.forEach { k -> Box(Modifier.width(84.dp)) { Knob(k, AccFx, knobSize = 64.dp) } }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            PadStrip(state)
        }
        Pill("fermer ✕", false, AccFx, Modifier.align(Alignment.TopEnd).padding(10.dp)) { VizFull.content = null }
    }
}

private fun setFreq(p: Param, x: Float) { p.value = (20f * 1000f.pow(x)).coerceIn(p.min, p.max) }
private fun freqN(f: Float): Float = (ln(f.coerceIn(20f, 20000f) / 20f) / ln(1000f)).coerceIn(0f, 1f)

@Composable
private fun VizCaption(text: String) {
    Text(text, fontSize = 10.sp, color = Dim)
}

private fun nowSec(): Float = (System.nanoTime() / 1_000_000L % 1_000_000L) / 1000f

private fun freqX(f: Float, w: Float): Float = (ln(f.coerceIn(20f, 20000f) / 20f) / ln(1000f)) * w

private fun DrawScope.gridFreq() {
    val w = size.width
    val h = size.height
    for (f in floatArrayOf(100f, 1000f, 10000f)) {
        val x = freqX(f, w)
        drawLine(Line, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
    }
}

private fun DrawScope.curvePath(pts: FloatArray, yMin: Float, yMax: Float, close: Boolean): Path {
    val w = size.width
    val h = size.height
    val p = Path()
    for (i in pts.indices) {
        val x = w * i / (pts.size - 1f)
        val y = h * (1f - ((pts[i] - yMin) / (yMax - yMin)).coerceIn(0f, 1f))
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    if (close) {
        p.lineTo(w, h)
        p.lineTo(0f, h)
        p.close()
    }
    return p
}

private fun db(x: Float): Float = 20f * log10(x + 1e-6f)

// ------------------------------------------------------------------ point d'entrée

/** Dessin propre à l'effet choisi (rien pour les effets sans visuel). */
@Composable
internal fun FxVisual(state: SamplerState, e: Effect) {
    when (e) {
        is FilterFx -> Vizable(e.params) { FilterViz(state, e) }
        is FilterverseFx -> Vizable(e.params) { FilterverseViz(state, e) }
        is DistortionFx -> Vizable(e.params) { DistortionViz(e) }
        is BitcrusherFx -> Vizable(e.params) { CrusherViz(e) }
        is ChorusFx -> Vizable(e.params) { ChorusViz(e) }
        is DelayFx -> Vizable(e.params) { DelayViz(e) }
        is ReverbFx -> Vizable(e.params) { ReverbViz(e) }
        is ManipulatorFx -> Vizable(e.params) { ManipulatorViz(e) }
        is CompressorFx -> Vizable(e.params) { CompressorViz(e) }
        else -> {}
    }
}

// ------------------------------------------------------------------ filtres

private fun resp2(x: Float, k: Float, type: Int): Float {
    val re = 1f - x * x
    val im = k * x
    val den = sqrt(re * re + im * im) + 1e-6f
    return when (type) {
        0 -> 1f / den
        1 -> x * x / den
        2 -> k * x / den
        else -> abs(re) / den
    }
}

@Composable
private fun FilterViz(state: SamplerState, f: FilterFx) {
    val spectrum = state.engine.spectrum
    VizCanvas(
        live = true, height = 100.dp,
        handle = { Offset(freqN(f.cutoff.value), 1f - f.res.norm) },
        onTouch = { x, y, _ -> setFreq(f.cutoff, x); f.res.norm = 1f - y },
    ) {
        val w = size.width
        val h = size.height
        gridFreq()
        val bins = spectrum.bins
        val bw = w / bins.size
        for (i in bins.indices) {
            val bh = bins[i] * h * 0.8f
            drawRect(Violet.copy(alpha = 0.22f), Offset(i * bw, h - bh), Size(bw * 0.8f, bh))
        }
        val fc = f.cutoff.value
        val k = 2f - 1.95f * f.res.value
        val t = f.type.value.toInt()
        val pts = FloatArray(160) { i ->
            val fr = 20f * 1000f.pow(i / 159f)
            db(resp2(fr / fc, k, t))
        }
        val fill = curvePath(pts, -48f, 24f, true)
        drawPath(fill, Brush.verticalGradient(listOf(Pink.copy(alpha = 0.35f), Color.Transparent)))
        glowPath(curvePath(pts, -48f, 24f, false), Color.White)
        scanLine(Cyan)
        val x = freqX(fc, w)
        drawLine(Pink, Offset(x, 0f), Offset(x, h), strokeWidth = 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
    }
    VizCaption("réponse du filtre en fréquence · fond violet = spectre du son en direct")
}

private val VF1 = floatArrayOf(320f, 450f, 750f, 520f, 300f)
private val VF2 = floatArrayOf(800f, 850f, 1150f, 1800f, 2300f)

private fun gaussLog(f: Float, c: Float, w: Float): Float {
    val d = ln(f / c) / w
    return exp(-0.5f * d * d)
}

@Composable
private fun FilterverseViz(state: SamplerState, f: FilterverseFx) {
    val spectrum = state.engine.spectrum
    VizCanvas(
        live = true, height = 112.dp,
        handle = { Offset(freqN(f.cutoff.value), 1f - f.res.norm) },
        onTouch = { x, y, _ -> setFreq(f.cutoff, x); f.res.norm = 1f - y },
    ) {
        val w = size.width
        val h = size.height
        gridFreq()
        val bins = spectrum.bins
        val bw = w / bins.size
        for (i in bins.indices) {
            val bh = bins[i] * h * 0.8f
            drawRect(Violet.copy(alpha = 0.22f), Offset(i * bw, h - bh), Size(bw * 0.8f, bh))
        }
        val t = f.type.value.toInt()
        val resV = f.res.value
        val dep = f.depth.value
        val rate = f.rate.value
        val kind = f.shape.value.toInt()
        // position du LFO (illustrative : même vitesse que le réglage, pas la phase réelle)
        val ph = (nowSec() * rate) % 1f
        val lfoV = when (kind) {
            0 -> sin(TWO_PI_F * ph)
            1 -> if (ph < 0.5f) 4f * ph - 1f else 3f - 4f * ph
            2 -> 2f * ph - 1f
            3 -> if (ph < 0.5f) 1f else -1f
            else -> sin(TWO_PI_F * ph * 7.31f)
        }
        val base = f.cutoff.value
        val fcNow = (base * 2f.pow(lfoV * dep * 3f)).coerceIn(20f, 19000f)
        val k = 2f - 1.95f * resV
        val pts = FloatArray(160) { i ->
            val fr = 20f * 1000f.pow(i / 159f)
            when (t) {
                0 -> db(resp2(fr / fcNow, k, 0))
                1 -> db(resp2(fr / fcNow, k, 0)) * 2f
                2 -> db(resp2(fr / fcNow, k, 1))
                3 -> db(resp2(fr / fcNow, k, 2))
                4 -> db(resp2(fr / fcNow, k, 3))
                5 -> {
                    val g = 0.3f + resV * 0.65f
                    val th = TWO_PI_F * fr / fcNow
                    db(sqrt((1f + g * cos(th)).pow(2) + (g * sin(th)).pow(2)) / (1f + g) * 1.2f)
                }
                6 -> {
                    val pos = (ln(fcNow / 30f) / ln(18000f / 30f) * 4f).coerceIn(0f, 3.999f)
                    val ix = pos.toInt()
                    val fr2 = pos - ix
                    val a = VF1[ix] + (VF1[ix + 1] - VF1[ix]) * fr2
                    val b = VF2[ix] + (VF2[ix + 1] - VF2[ix]) * fr2
                    val wd = 0.35f - resV * 0.2f
                    db(0.03f + gaussLog(fr, a, wd) + 0.7f * gaussLog(fr, b, wd))
                }
                else -> {
                    var m = 1f
                    for (n in floatArrayOf(1f, 2.6f, 6.8f)) m *= 1f - (0.5f + 0.45f * resV) * gaussLog(fr, fcNow * n, 0.28f)
                    db(m)
                }
            }
        }
        // bande balayée par le LFO
        val xa = freqX((base * 2f.pow(-dep * 3f)).coerceIn(20f, 19000f), w)
        val xb = freqX((base * 2f.pow(dep * 3f)).coerceIn(20f, 19000f), w)
        drawRect(Amber.copy(alpha = 0.10f), Offset(xa, 0f), Size((xb - xa).coerceAtLeast(1f), h))
        drawPath(curvePath(pts, -48f, 24f, true), Brush.verticalGradient(listOf(Pink.copy(alpha = 0.35f), Color.Transparent)))
        glowPath(curvePath(pts, -48f, 24f, false), Color.White)
        scanLine(Cyan)
        val x = freqX(fcNow, w)
        drawLine(Pink, Offset(x, 0f), Offset(x, h), strokeWidth = 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        // petit LFO en haut à droite
        val lw = w * 0.22f
        val lh = h * 0.28f
        val lx = w - lw - 6.dp.toPx()
        val ly = 6.dp.toPx()
        val lp = Path()
        for (i in 0..40) {
            val q = i / 40f
            val v = when (kind) {
                0 -> sin(TWO_PI_F * q)
                1 -> if (q < 0.5f) 4f * q - 1f else 3f - 4f * q
                2 -> 2f * q - 1f
                3 -> if (q < 0.5f) 1f else -1f
                else -> if (i % 8 < 4) 0.6f else -0.4f
            }
            val px = lx + lw * q
            val py = ly + lh * (0.5f - 0.45f * v * max(dep, 0.15f))
            if (i == 0) lp.moveTo(px, py) else lp.lineTo(px, py)
        }
        drawPath(lp, Amber, style = Stroke(1.5.dp.toPx()))
        drawCircle(Color.White, 3.dp.toPx(), Offset(lx + lw * ph, ly + lh * (0.5f - 0.45f * lfoV * max(dep, 0.15f))))
    }
    VizCaption("réponse du filtre · bande orange = zone balayée par le LFO · trait rose = cutoff en ce moment")
}

// ------------------------------------------------------------------ distorsion / crusher

@Composable
private fun DistortionViz(d: DistortionFx) {
    VizCanvas(
        height = 104.dp,
        handle = { Offset(d.drive.norm, 1f - d.tone.norm) },
        onTouch = { x, y, _ -> d.drive.norm = x; d.tone.norm = 1f - y },
    ) {
        val w = size.width
        val h = size.height
        val half = w * 0.38f
        val gain = 10f.pow(d.drive.value * 2f)
        // courbe de transfert (gauche)
        val cx = half / 2f + 6.dp.toPx()
        val cy = h / 2f
        val r = min(half, h) * 0.42f
        drawLine(Line, Offset(cx - r, cy), Offset(cx + r, cy), strokeWidth = 1f)
        drawLine(Line, Offset(cx, cy - r), Offset(cx, cy + r), strokeWidth = 1f)
        drawLine(Line, Offset(cx - r, cy + r), Offset(cx + r, cy - r), strokeWidth = 1f)
        val tp = Path()
        for (i in 0..60) {
            val x = -1f + 2f * i / 60f
            val y = tanh(x * gain) * 0.6f / 0.6f
            val px = cx + r * x
            val py = cy - r * y.coerceIn(-1f, 1f)
            if (i == 0) tp.moveTo(px, py) else tp.lineTo(px, py)
        }
        glowPath(tp, Pink)
        // un point suit le signal d'entrée sur la courbe : on voit où il est écrasé
        val tIn = nowSec()
        val xin = sin(TWO_PI_F * tIn * 0.45f)
        val yout = tanh(xin * gain).coerceIn(-1f, 1f)
        drawLine(Pink.copy(alpha = 0.35f), Offset(cx + r * xin, cy), Offset(cx + r * xin, cy - r * yout), strokeWidth = 1.dp.toPx())
        drawCircle(Pink.copy(alpha = 0.3f), 10.dp.toPx(), Offset(cx + r * xin, cy - r * yout))
        drawCircle(Color.White, 4.dp.toPx(), Offset(cx + r * xin, cy - r * yout))
        // sinus avant / après (droite)
        val x0 = half + 18.dp.toPx()
        val ww = w - x0 - 6.dp.toPx()
        val a = Path()
        val b = Path()
        val mx = d.mix.value
        for (i in 0..120) {
            val q = i / 120f
            val s = sin(TWO_PI_F * (2f * q - nowSec() * 0.45f))
            val y = tanh(s * gain)
            val o = s * (1f - mx) + y * mx
            val px = x0 + ww * q
            if (i == 0) {
                a.moveTo(px, cy - r * s)
                b.moveTo(px, cy - r * o)
            } else {
                a.lineTo(px, cy - r * s)
                b.lineTo(px, cy - r * o)
            }
        }
        drawPath(a, Dim.copy(alpha = 0.6f), style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f))))
        glowPath(b, Color.White)
    }
    VizCaption("gauche : courbe de saturation · droite : sinus avant (pointillé) et après")
}

@Composable
private fun CrusherViz(c: BitcrusherFx) {
    VizCanvas(
        height = 104.dp,
        handle = { Offset(c.down.norm, 1f - c.bits.norm) },
        onTouch = { x, y, _ -> c.down.norm = x; c.bits.norm = 1f - y },
    ) {
        val w = size.width
        val h = size.height
        val levels = 2f.pow(c.bits.value - 1f)
        val ds = c.down.value.toInt().coerceAtLeast(1)
        val mx = c.mix.value
        val n = 96
        val ghost = Path()
        val out = Path()
        var held = 0f
        val amp = h * 0.38f
        val cy = h / 2f
        for (i in 0 until n) {
            val s = sin(TWO_PI_F * (1.5f * i / n - nowSec() * 0.35f)) * 0.9f
            if (i % ds == 0) held = (s * levels).roundToInt() / levels
            val o = s * (1f - mx) + held * mx
            val x = w * i / (n - 1f)
            if (i == 0) {
                ghost.moveTo(x, cy - amp * s)
                out.moveTo(x, cy - amp * o)
            } else {
                ghost.lineTo(x, cy - amp * s)
                out.lineTo(x, cy - amp * o)
            }
        }
        // grille des niveaux de quantification
        if (levels <= 16f) {
            val steps = (levels * 2f).toInt()
            for (j in -steps / 2..steps / 2) {
                val y = cy - amp * (j / levels)
                drawLine(Line, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
            }
        }
        drawPath(ghost, Dim.copy(alpha = 0.6f), style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f))))
        glowPath(out, Amber)
    }
    VizCaption("sinus d'origine (pointillé) et sinus écrasé : plus de marches = moins de bits, paliers larges = downsample")
}

// ------------------------------------------------------------------ modulation / temps

@Composable
private fun ChorusViz(c: ChorusFx) {
    VizCanvas(
        live = true, height = 96.dp,
        handle = { Offset(c.rate.norm, 1f - c.depth.norm) },
        onTouch = { x, y, _ -> c.rate.norm = x; c.depth.norm = 1f - y },
    ) {
        val w = size.width
        val h = size.height
        val rate = c.rate.value
        val dep = c.depth.value
        val t = nowSec()
        val p1 = Path()
        val p2 = Path()
        for (i in 0..120) {
            val q = i / 120f
            val ph = q * 2f - t * rate
            val v = sin(TWO_PI_F * ph)
            val x = w * q
            val y1 = h * (0.5f - 0.38f * dep * v)
            val y2 = h * (0.5f + 0.38f * dep * v)
            if (i == 0) { p1.moveTo(x, y1); p2.moveTo(x, y2) } else { p1.lineTo(x, y1); p2.lineTo(x, y2) }
        }
        drawLine(Line, Offset(0f, h / 2f), Offset(w, h / 2f), strokeWidth = 1f)
        glowPath(p1, Cyan)
        glowPath(p2, Pink)
        // zone entre les deux voix = épaisseur
        val vNow = sin(TWO_PI_F * (-t * rate))
        val a = h * (0.5f - 0.38f * dep * vNow)
        val b = h * (0.5f + 0.38f * dep * vNow)
        drawLine(Color.White.copy(alpha = 0.5f), Offset(w * 0.02f, a), Offset(w * 0.02f, b), strokeWidth = 3f)
    }
    VizCaption("deux voix dont le retard oscille : l'écart entre les courbes = épaisseur du chorus")
}

@Composable
private fun DelayViz(d: DelayFx) {
    VizCanvas(
        height = 100.dp,
        handle = { Offset(d.time.norm, 1f - d.feedback.norm) },
        onTouch = { x, y, _ -> d.time.norm = x; d.feedback.norm = 1f - y },
    ) {
        val w = size.width
        val h = size.height
        val time = d.time.value
        val fb = d.feedback.value
        val mix = d.mix.value
        val totalMs = 3000f
        val pad = 8.dp.toPx()
        val ww = w - 2 * pad
        // échelle de temps : 0, 1 s, 2 s, 3 s
        for (s in 0..3) {
            val x = pad + ww * (s * 1000f / totalMs)
            drawLine(Line, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
        }
        // une impulsion part du son direct et allume chaque écho au passage
        val pp = (nowSec() * 900f) % (totalMs * 1.15f)
        drawRect(Color.White.copy(alpha = 0.6f + 0.4f * exp(-pp / 120f)), Offset(pad, h * 0.1f), Size(4.dp.toPx(), h * 0.8f))
        drawCircle(Cyan, 5.dp.toPx(), Offset(pad + ww * (pp / totalMs).coerceAtMost(1f), h * 0.96f))
        drawCircle(Cyan.copy(alpha = 0.3f), 11.dp.toPx(), Offset(pad + ww * (pp / totalMs).coerceAtMost(1f), h * 0.96f))
        var amp = mix
        var t = time
        var n = 0
        while (t < totalMs && amp > 0.015f && n < 60) {
            val x = pad + ww * (t / totalMs)
            val bh = (h * 0.8f * amp.coerceIn(0f, 1f)).coerceAtLeast(2f)
            drawRect(
                Brush.verticalGradient(listOf(Cyan, Violet), startY = h - bh, endY = h),
                Offset(x, h - bh - h * 0.1f),
                Size(4.dp.toPx(), bh),
            )
            val lit = if (pp >= t) exp(-(pp - t) / 200f) else 0f
            if (lit > 0.02f) drawRect(Color.White.copy(alpha = lit * 0.7f), Offset(x, h - bh - h * 0.1f), Size(4.dp.toPx(), bh))
            amp *= fb
            t += time
            n++
        }
    }
    VizCaption("chaque barre = un écho : l'espacement = time, la hauteur qui décroît = feedback · repères : 1 s, 2 s, 3 s")
}

@Composable
private fun ReverbViz(r: ReverbFx) {
    VizCanvas(
        height = 100.dp,
        handle = { Offset(r.size.norm, r.damp.norm) },
        onTouch = { x, y, _ -> r.size.norm = x; r.damp.norm = y },
    ) {
        val w = size.width
        val h = size.height
        val fb = 0.7f + 0.28f * r.size.value
        val damp = r.damp.value
        val mix = r.mix.value
        val loopMs = 35f
        val rt60 = ln(1e-3f) / ln(fb) * loopMs / 1000f
        val maxT = 4f
        val pad = 6.dp.toPx()
        val ww = w - 2 * pad
        val base = h * 0.92f
        // enveloppe de la queue
        val env = Path()
        env.moveTo(pad, base)
        val nPts = 80
        for (i in 0..nPts) {
            val tt = maxT * i / nPts
            val a = exp(-6.9f * tt / rt60.coerceAtLeast(0.05f)) * (0.35f + 0.65f * mix)
            env.lineTo(pad + ww * i / nPts, base - h * 0.8f * a)
        }
        env.lineTo(pad + ww, base)
        env.close()
        val tint = Color(
            red = (0.55f + 0.2f * (1f - damp)).coerceIn(0f, 1f),
            green = (0.42f + 0.3f * (1f - damp)).coerceIn(0f, 1f),
            blue = 1f,
            alpha = 1f,
        )
        drawPath(env, Brush.verticalGradient(listOf(tint.copy(alpha = 0.55f), Color.Transparent)))
        // grains de la queue (densité qui monte)
        val ppT = (nowSec() * 1.1f) % (maxT * 1.2f)
        var seed = 12345
        for (i in 0 until 90) {
            seed = seed * 1103515245 + 12345
            val rnd = ((seed ushr 8) and 0xFFFF) / 65535f
            val tt = maxT * (i / 90f)
            val a = exp(-6.9f * tt / rt60.coerceAtLeast(0.05f)) * (0.35f + 0.65f * mix)
            val x = pad + ww * (i / 90f)
            val bh = h * 0.8f * a * (0.3f + 0.7f * rnd)
            drawLine(tint.copy(alpha = 0.8f), Offset(x, base), Offset(x, base - bh), strokeWidth = 1.5f)
            val lit = if (ppT >= tt) exp(-(ppT - tt) * 2.2f) else 0f
            if (lit > 0.03f) drawLine(Color.White.copy(alpha = lit * 0.9f), Offset(x, base), Offset(x, base - bh), strokeWidth = 2.5f)
        }
        drawLine(Color.White.copy(alpha = 0.55f + 0.45f * exp(-ppT * 3f)), Offset(pad, base), Offset(pad, base - h * 0.85f), strokeWidth = 3f)
        val xp = pad + ww * (ppT / maxT).coerceAtMost(1f)
        drawCircle(Cyan.copy(alpha = 0.35f), 10.dp.toPx(), Offset(xp, base))
        drawCircle(Cyan, 4.dp.toPx(), Offset(xp, base))
        // repère RT60
        val xr = pad + ww * (rt60 / maxT).coerceIn(0f, 1f)
        drawLine(Pink, Offset(xr, 0f), Offset(xr, h), strokeWidth = 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
    }
    VizCaption("décroissance de la salle : trait rose ≈ durée de la queue (−60 dB) · plus sombre = damp élevé")
}

// ------------------------------------------------------------------ manipulator

@Composable
private fun ManipulatorViz(m: ManipulatorFx) {
    VizCanvas(
        height = 108.dp,
        handle = { Offset(m.pitch.norm, 1f - m.mix.norm) },
        onTouch = { x, y, _ -> m.pitch.norm = x; m.mix.norm = 1f - y },
    ) {
        val w = size.width
        val h = size.height
        gridFreq()
        val semis = m.pitch.value + m.fine.value / 100f
        val ratio = 2f.pow(semis / 12f)
        val mix = m.mix.value
        val fb = m.feedback.value
        val spread = m.spread.value / 1200f
        val f0 = 130f
        val base = h * 0.95f
        // son d'origine : 10 harmoniques
        for (hh in 1..10) {
            val f = f0 * hh
            val a = (1f / hh) * h * 0.75f
            val x = freqX(f, w)
            drawRect(Dim.copy(alpha = 0.55f), Offset(x - 2f, base - a), Size(4f, a))
        }
        // son transposé, puis ses répétitions (retour)
        var gain = mix
        var cur = ratio
        var rep = 0
        while (rep < 5 && gain > 0.04f) {
            for (hh in 1..10) {
                val f = f0 * hh * cur
                if (f > 20000f) continue
                val a = (1f / hh) * h * 0.75f * gain * (1f + 0.07f * sin(nowSec() * 3f + hh * 0.8f + rep))
                val x = freqX(f, w)
                val col = if (rep == 0) Pink else Violet
                drawRect(col.copy(alpha = 0.9f - rep * 0.12f), Offset(x - 2f, base - a), Size(4f, a))
                if (spread > 0f) {
                    drawRect(col.copy(alpha = 0.4f), Offset(freqX(f * 2f.pow(spread), w) - 1.5f, base - a * 0.8f), Size(3f, a * 0.8f))
                    drawRect(col.copy(alpha = 0.4f), Offset(freqX(f * 2f.pow(-spread), w) - 1.5f, base - a * 0.8f), Size(3f, a * 0.8f))
                }
            }
            gain *= fb
            cur *= ratio
            rep++
        }
        // flèche de déplacement du premier harmonique
        val xa = freqX(f0, w)
        val xb = freqX(f0 * ratio, w)
        val y = h * 0.14f
        drawLine(Amber, Offset(xa, y), Offset(xb, y), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(Amber, 4.dp.toPx(), Offset(xb, y))
        val tq = (nowSec() * 0.6f) % 1f
        drawCircle(Color.White.copy(alpha = 0.35f), 9.dp.toPx(), Offset(xa + (xb - xa) * tq, y))
        drawCircle(Color.White, 3.dp.toPx(), Offset(xa + (xb - xa) * tq, y))
    }
    VizCaption("gris = harmoniques d'origine · rose = transposés · violet = répétitions du retour · flèche = décalage")
}

// ------------------------------------------------------------------ compresseur

@Composable
private fun CompressorViz(c: CompressorFx) {
    VizCanvas(
        live = true, height = 112.dp,
        handle = { Offset(c.threshold.norm, 1f - c.ratio.norm) },
        onTouch = { x, y, _ -> c.threshold.norm = x; c.ratio.norm = 1f - y },
    ) {
        val w = size.width
        val h = size.height
        val th = c.threshold.value
        val ratio = c.ratio.value
        val mk = c.makeup.value
        val side = min(w, h) - 12.dp.toPx()
        val ox = 8.dp.toPx()
        val oy = h - 6.dp.toPx()
        fun px(inDb: Float) = ox + side * ((inDb + 48f) / 48f)
        fun py(outDb: Float) = oy - side * ((outDb + 48f) / 60f).coerceIn(0f, 1f)
        drawLine(Line, Offset(ox, oy), Offset(ox + side, oy - side * 48f / 60f), strokeWidth = 1f)
        drawLine(Line, Offset(px(th), 0f), Offset(px(th), oy), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f)))
        val p = Path()
        for (i in 0..96) {
            val x = -48f + 48f * i / 96f
            val y = (if (x < th) x else th + (x - th) / ratio) + mk
            val X = px(x)
            val Y = py(y)
            if (i == 0) p.moveTo(X, Y) else p.lineTo(X, Y)
        }
        glowPath(p, Color.White)
        // niveau d'entrée qui monte et descend : on voit où il tombe sur la courbe
        val inDb = -24f + 20f * sin(nowSec() * 1.7f)
        val outDb = (if (inDb < th) inDb else th + (inDb - th) / ratio) + mk
        drawLine(Pink.copy(alpha = 0.35f), Offset(px(inDb), oy), Offset(px(inDb), py(outDb)), strokeWidth = 1.dp.toPx())
        drawCircle(Pink.copy(alpha = 0.3f), 10.dp.toPx(), Offset(px(inDb), py(outDb)))
        drawCircle(Color.White, 4.dp.toPx(), Offset(px(inDb), py(outDb)))
        // sinus avant / après compression (à droite)
        val x0 = ox + side + 16.dp.toPx()
        val ww = w - x0 - 6.dp.toPx()
        val cy = h * 0.42f
        val amp = h * 0.32f
        val a = Path()
        val b = Path()
        val grLin = 10f.pow(-c.reduction / 20f)
        for (i in 0..100) {
            val q = i / 100f
            val env = 0.25f + 0.75f * (1f - q)
            val s = sin(TWO_PI_F * (6f * q - nowSec() * 0.8f)) * env * (0.75f + 0.25f * sin(nowSec() * 2f))
            val gr = if (db(abs(s)) > th) grLin else 1f
            val x = x0 + ww * q
            if (i == 0) { a.moveTo(x, cy - amp * s); b.moveTo(x, cy - amp * s * gr) } else { a.lineTo(x, cy - amp * s); b.lineTo(x, cy - amp * s * gr) }
        }
        drawPath(a, Dim.copy(alpha = 0.6f), style = Stroke(1.dp.toPx()))
        drawPath(b, Pink, style = Stroke(1.5.dp.toPx()))
        // barre de réduction en direct
        val g = (c.reduction / 24f).coerceIn(0f, 1f)
        drawRect(TrackCol, Offset(x0, h - 14.dp.toPx()), Size(ww, 8.dp.toPx()))
        drawRect(Amber, Offset(x0, h - 14.dp.toPx()), Size(ww * g, 8.dp.toPx()))
    }
    VizCaption("courbe entrée → sortie : le coude = seuil, la pente après = ratio · barre ambre = réduction en direct")
}

// ------------------------------------------------------------------ pads : grain, fm, wavetable, enveloppe

/** Nuage de grains : fenêtres de grain posées autour de la position, selon taille, densité et spray. */
@Composable
internal fun GrainViz(pad: PadParams) =
    Vizable(listOf(pad.gPos, pad.gSize, pad.gDens, pad.gSpray, pad.gDetune, pad.gScan)) { GrainVizBody(pad) }

@Composable
private fun GrainVizBody(pad: PadParams) {
    val peaks = pad.sample?.peaks
    VizCanvas(
        live = true, height = 84.dp,
        handle = { Offset(pad.gPos.norm, 1f - pad.gSpray.norm) },
        onTouch = { x, y, _ -> pad.gPos.norm = x; pad.gSpray.norm = 1f - y },
    ) {
        val w = size.width
        val h = size.height
        if (peaks != null) {
            val step = w / peaks.size
            for (i in peaks.indices) {
                val a = (peaks[i] * h * 0.3f).coerceAtLeast(1f)
                drawLine(Dim.copy(alpha = 0.3f), Offset(i * step, h / 2f - a), Offset(i * step, h / 2f + a), strokeWidth = step.coerceAtLeast(1f))
            }
        }
        val st = pad.start.value
        val en = pad.end.value
        val pos = st + pad.gPos.value * (en - st)
        val spray = pad.gSpray.value
        val dens = pad.gDens.value
        val sizeMs = pad.gSize.value
        val total = (pad.sample?.let { it.data.size / it.sampleRate.toFloat() } ?: 2f).coerceAtLeast(0.05f)
        val gw = (sizeMs / 1000f / total * w * (en - st).coerceAtLeast(0.05f)).coerceIn(3f, w * 0.5f)
        val count = (dens / 120f * 42f).toInt().coerceIn(2, 42)
        val t = (nowSec() * 3f)
        var seed = (t.toInt() * 7919) + 17
        for (i in 0 until count) {
            seed = seed * 1103515245 + 12345
            val r1 = ((seed ushr 8) and 0xFFFF) / 65535f * 2f - 1f
            seed = seed * 1103515245 + 12345
            val r2 = ((seed ushr 8) and 0xFFFF) / 65535f
            val cx = ((pos + r1 * spray * (en - st) * 0.5f) * w).coerceIn(0f, w)
            val cy = h * (0.12f + 0.76f * r2)
            val p = Path()
            val gh = (h * 0.12f).coerceAtLeast(3f)
            for (j in 0..16) {
                val q = j / 16f - 0.5f
                val win = 0.5f + 0.5f * cos(TWO_PI_F * q)
                val x = cx + q * gw
                val y = cy - gh * win
                if (j == 0) p.moveTo(x, cy) else p.lineTo(x, y)
            }
            p.lineTo(cx + gw / 2f, cy)
            p.close()
            drawPath(p, Amber.copy(alpha = 0.22f))
        }
        val px = pos * w
        drawLine(Color.White, Offset(px, 0f), Offset(px, h), strokeWidth = 2.5f)
        drawLine(Pink.copy(alpha = 0.5f), Offset((pos - spray * (en - st) * 0.5f).coerceIn(0f, 1f) * w, h - 3f), Offset((pos + spray * (en - st) * 0.5f).coerceIn(0f, 1f) * w, h - 3f), strokeWidth = 4f)
    }
    VizCaption("chaque petite cloche = un grain · largeur = taille · nombre = densité · barre rose = zone de spray")
}

/** FM : modulateur, porteuse et forme résultante. */
@Composable
internal fun FmViz(pad: PadParams) =
    Vizable(listOf(pad.fmRatio, pad.fmIndex, pad.fmFeedback, pad.fmModDecay)) { FmVizBody(pad) }

@Composable
private fun FmVizBody(pad: PadParams) {
    VizCanvas(
        live = true, height = 96.dp,
        handle = { Offset(pad.fmRatio.norm, 1f - pad.fmIndex.norm) },
        onTouch = { x, y, _ -> pad.fmRatio.norm = x; pad.fmIndex.norm = 1f - y },
    ) {
        val w = size.width
        val h = size.height
        val ratio = pad.fmRatio.value
        val idx = pad.fmIndex.value
        val fbk = pad.fmFeedback.value
        val dec = pad.fmModDecay.value
        val t = nowSec()
        // l'index « respire » comme l'enveloppe du modulateur (1 note toutes les 2 s)
        val cyc = (t % 2f) / 2f
        val live = idx * exp(-cyc * 2f / dec)
        val cy = h / 2f
        val amp = h * 0.4f
        val mod = Path()
        val out = Path()
        val ghost = Path()
        for (i in 0..160) {
            val q = i / 160f
            val ph = q * 3f
            val m = sin(TWO_PI_F * ratio * ph)
            val y = sin(TWO_PI_F * ph + live * m + fbk * 1.5f * sin(TWO_PI_F * ph * 1.0f))
            val g = sin(TWO_PI_F * ph)
            val x = w * q
            if (i == 0) { mod.moveTo(x, cy - amp * 0.35f * m); out.moveTo(x, cy - amp * y); ghost.moveTo(x, cy - amp * g) }
            else { mod.lineTo(x, cy - amp * 0.35f * m); out.lineTo(x, cy - amp * y); ghost.lineTo(x, cy - amp * g) }
        }
        drawPath(ghost, Dim.copy(alpha = 0.5f), style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f))))
        drawPath(mod, Cyan.copy(alpha = 0.55f), style = Stroke(1.dp.toPx()))
        glowPath(out, Pink)
        // jauge d'index
        val gw = w * 0.2f
        drawRect(TrackCol, Offset(8.dp.toPx(), h - 10.dp.toPx()), Size(gw, 4.dp.toPx()))
        drawRect(Amber, Offset(8.dp.toPx(), h - 10.dp.toPx()), Size(gw * (live / 12f).coerceIn(0f, 1f), 4.dp.toPx()))
    }
    VizCaption("rose = son final · bleu = modulateur · pointillé = porteuse seule · jauge = index qui retombe (mod decay)")
}

/** Wavetable : la table en perspective, l'image jouée est mise en valeur. */
@Composable
internal fun WavetableViz(pad: PadParams) =
    Vizable(listOf(pad.wtPos, pad.wtWarp, pad.wtUni, pad.wtDetune, pad.wtSpread, pad.wtSub, pad.wtMotion, pad.wtDepth)) {
        WavetableVizBody(pad)
    }

@Composable
private fun WavetableVizBody(pad: PadParams) {
    VizCanvas(
        live = true, height = 128.dp,
        handle = { Offset(pad.wtPos.norm, 1f - pad.wtWarp.norm) },
        onTouch = { x, y, _ -> pad.wtPos.norm = x; pad.wtWarp.norm = 1f - y },
    ) {
        val w = size.width
        val h = size.height
        val tbl = Wavetables.get(pad.wtTable.value.toInt())
        if (tbl == null) {
            drawLine(Dim, Offset(0f, h / 2f), Offset(w, h / 2f), strokeWidth = 2f)
            return@VizCanvas
        }
        val data = tbl.mip[0]
        val tsz = Wavetables.SIZE
        val frames = Wavetables.FRAMES
        val shown = 16
        val posBase = pad.wtPos.value
        val depth = pad.wtDepth.value
        val lfoPh = (nowSec() * pad.wtMotion.value) % 1f
        val pos = (posBase + depth * sin(TWO_PI_F * lfoPh)).coerceIn(0f, 1f)
        val warp = pad.wtWarp.value
        val ampH = h * 0.22f
        val x0 = 14.dp.toPx()
        val ww = w - x0 - 40.dp.toPx()
        val dx = 28.dp.toPx() / shown
        val dy = (h - ampH * 2.1f) / shown
        for (k in shown - 1 downTo 0) {
            val fIdx = (k * (frames - 1f) / (shown - 1f)).roundToInt()
            val p = Path()
            val offX = x0 + dx * k
            val offY = h - ampH * 1.1f - dy * k
            for (i in 0..96) {
                val q = i / 96f
                val qq = if (warp > 0f) (q * (1f + warp * 7f)) % 1f else q
                val v = data[fIdx * tsz + (qq * (tsz - 1)).toInt()]
                val x = offX + ww * q
                val y = offY - ampH * v
                if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            val nearest = abs(fIdx / (frames - 1f) - pos) < 0.5f / (shown - 1f)
            drawPath(p, if (nearest) Pink else lerpC(Cyan, Violet, k / shown.toFloat()).copy(alpha = 0.3f + 0.5f * (1f - k / shown.toFloat())), style = Stroke(if (nearest) (2.6f + 1.2f * sin(nowSec() * 5f)).dp.toPx() else 1.dp.toPx()))
        }
        // courbe interpolée exacte jouée maintenant (en blanc, devant)
        val fp = pos * (frames - 1)
        val f0 = fp.toInt().coerceIn(0, frames - 1)
        val f1 = (f0 + 1).coerceAtMost(frames - 1)
        val ff = fp - f0
        val cur = Path()
        val bigY = h * 0.5f
        val bigH = h * 0.28f
        for (i in 0..128) {
            val q = i / 128f
            val qq = if (warp > 0f) (q * (1f + warp * 7f)) % 1f else q
            val ix = (qq * (tsz - 1)).toInt()
            val a = data[f0 * tsz + ix]
            val b = data[f1 * tsz + ix]
            val v = a + (b - a) * ff
            val x = w - 36.dp.toPx() + 30.dp.toPx() * q - 0f
            val y = bigY - bigH * v
            if (i == 0) cur.moveTo(x, y) else cur.lineTo(x, y)
        }
        drawPath(cur, Color.White, style = Stroke(1.5.dp.toPx()))
        // jauge de position
        drawRect(TrackCol, Offset(w - 6.dp.toPx(), 8.dp.toPx()), Size(3.dp.toPx(), h - 16.dp.toPx()))
        drawCircle(Pink, 4.dp.toPx(), Offset(w - 4.5.dp.toPx(), h - 8.dp.toPx() - (h - 16.dp.toPx()) * pos))
    }
    VizCaption("la table en 3D : l'image rose est celle qui joue · forme blanche = forme exacte en ce moment (avec sync)")
}

/** Enveloppe ADSR dessinée d'après les boutons ; on déplace les trois points directement avec le doigt. */
@Composable
internal fun EnvelopeViz(pad: PadParams) =
    Vizable(listOf(pad.attack, pad.decay, pad.sustain, pad.release)) { EnvelopeVizBody(pad) }

@Composable
private fun EnvelopeVizBody(pad: PadParams) {
    val grab = remember { intArrayOf(0) }
    val m = 0.03f
    val top = 0.12f
    val bot = 0.9f
    VizCanvas(
        height = 72.dp,
        onTouch = { x, y, start ->
            val a = 0.06f + pad.attack.norm * 0.9f
            val d = 0.06f + pad.decay.norm * 0.9f
            val sN = pad.sustain.norm
            val r = 0.06f + pad.release.norm * 0.9f
            val tot = a + d + 0.5f + r
            val k = (1f - 2f * m) / tot
            val x1 = m + k * a
            val x2 = x1 + k * d
            val x4 = x2 + k * 0.5f + k * r
            if (start) {
                val sy = bot - (bot - top) * sN
                val d0 = abs(x - x1) + abs(y - top) * 0.3f
                val d1 = abs(x - x2) + abs(y - sy) * 0.3f
                val d2 = abs(x - x4) + abs(y - bot) * 0.3f
                grab[0] = if (d0 <= d1 && d0 <= d2) 0 else if (d1 <= d2) 1 else 2
            }
            when (grab[0]) {
                0 -> pad.attack.norm = (((x - m) / k - 0.06f) / 0.9f).coerceIn(0f, 1f)
                1 -> {
                    pad.decay.norm = ((((x - x1) / k) - 0.06f) / 0.9f).coerceIn(0f, 1f)
                    pad.sustain.norm = ((bot - y) / (bot - top)).coerceIn(0f, 1f)
                }
                else -> pad.release.norm = ((((x - (x2 + k * 0.5f)) / k) - 0.06f) / 0.9f).coerceIn(0f, 1f)
            }
        },
    ) {
        val w = size.width
        val h = size.height
        val pad4 = w * m
        val ww = w - 2 * pad4
        val a = 0.06f + pad.attack.norm * 0.9f
        val d = 0.06f + pad.decay.norm * 0.9f
        val s = pad.sustain.norm
        val r = 0.06f + pad.release.norm * 0.9f
        val hold = 0.5f
        val tot = a + d + hold + r
        val topY = h * top
        val botY = h * bot
        val sy = botY - (botY - topY) * s
        val x1 = pad4 + ww * a / tot
        val x2 = x1 + ww * d / tot
        val x3 = x2 + ww * hold / tot
        val x4 = x3 + ww * r / tot
        val p = Path()
        p.moveTo(pad4, botY)
        p.lineTo(x1, topY)
        p.lineTo(x2, sy)
        p.lineTo(x3, sy)
        p.lineTo(x4, botY)
        val fill = Path()
        fill.addPath(p)
        fill.lineTo(pad4, botY)
        fill.close()
        drawPath(fill, Brush.verticalGradient(listOf(Violet.copy(alpha = 0.35f), Color.Transparent)))
        glowPath(p, Color.White)
        for (x in floatArrayOf(x1, x2, x3)) drawLine(Line, Offset(x, topY), Offset(x, botY), strokeWidth = 1f)
        // poignées
        for (pt in listOf(Offset(x1, topY), Offset(x2, sy), Offset(x4, botY))) {
            drawCircle(Color.White, 11.dp.toPx(), pt, style = Stroke(2.5.dp.toPx()))
            drawCircle(Pink, 5.5.dp.toPx(), pt)
        }
        // une note virtuelle parcourt l'enveloppe : attaque, decay, sustain, release, puis repos
        val cyc = (nowSec() % 3.4f) / 3.4f
        val prog = (cyc / 0.8f).coerceAtMost(1f)
        val track = listOf(Offset(pad4, botY), Offset(x1, topY), Offset(x2, sy), Offset(x3, sy), Offset(x4, botY))
        if (cyc < 0.85f) {
            for (k in 1..6) {
                val pk = pointAlong(track, (prog - k * 0.025f).coerceAtLeast(0f))
                drawCircle(Amber.copy(alpha = 0.30f - k * 0.04f), (7 - k).dp.toPx(), pk)
            }
            val head = pointAlong(track, prog)
            drawCircle(Amber.copy(alpha = 0.35f), 12.dp.toPx(), head)
            drawCircle(Color.White, 4.5.dp.toPx(), head)
        }
    }
}

// ------------------------------------------------------------------ édition

/**
 * Vue de la sélection : forme d'onde zoomée, sonagramme (fréquences dans le temps), lignes de découpe,
 * durée avant/après étirement et déplacement de hauteur.
 */
@Composable
internal fun EditViz(state: SamplerState, pad: PadParams, acc: Accent) =
    Vizable(listOf(state.stretch, state.shift, state.slices)) { EditVizBody(state, pad, acc) }

@Composable
private fun EditVizBody(state: SamplerState, pad: PadParams, acc: Accent) {
    val version = pad.sampleVersion
    val s = pad.sample
    val st = pad.start.value
    val en = pad.end.value
    if (s == null || version < 0) return
    val data = s.data
    val len = data.size
    val a = (st * len).toInt().coerceIn(0, max(0, len - 2))
    val b = (en * len).toInt().coerceIn(a + 1, len)

    SectionTitle("vue de la sélection")
    val slices = state.slices.value.toInt()
    val stretch = state.stretch.value
    val shift = state.shift.value

    // forme d'onde zoomée + lignes de découpe
    val cols = 220
    val mins = FloatArray(cols)
    val maxs = FloatArray(cols)
    val chunk = (b - a).toFloat() / cols
    for (c in 0 until cols) {
        val i0 = a + (c * chunk).toInt()
        val i1 = (a + ((c + 1) * chunk).toInt()).coerceAtMost(b).coerceAtLeast(i0 + 1)
        val stride = max(1, (i1 - i0) / 24)
        var lo = 0f
        var hi = 0f
        var j = i0
        while (j < i1) {
            val v = data[j]
            if (v < lo) lo = v
            if (v > hi) hi = v
            j += stride
        }
        mins[c] = lo
        maxs[c] = hi
    }
    val grabEdge = remember { floatArrayOf(0f, 0f, 0f) } // bord pris, début et fin de la sélection au toucher
    VizCanvas(
        height = 78.dp,
        onTouch = { x, _, start ->
            if (start) {
                grabEdge[0] = if (x < 0.5f) 0f else 1f
                grabEdge[1] = pad.start.value
                grabEdge[2] = pad.end.value
            }
            val f = (grabEdge[1] + x * (grabEdge[2] - grabEdge[1])).coerceIn(0f, 1f)
            if (grabEdge[0] == 0f) pad.start.value = min(f, pad.end.value - 0.002f).coerceAtLeast(0f)
            else pad.end.value = max(f, pad.start.value + 0.002f).coerceAtMost(1f)
        },
    ) {
        val w = size.width
        val h = size.height
        val cy = h / 2f
        drawLine(Line, Offset(0f, cy), Offset(w, cy), strokeWidth = 1f)
        val brush = acc.brush(w, h)
        val step = w / cols
        for (c in 0 until cols) {
            val x = c * step + step / 2f
            drawLine(brush, Offset(x, cy - maxs[c] * h * 0.46f - 0.5f), Offset(x, cy - mins[c] * h * 0.46f + 0.5f), strokeWidth = step.coerceAtLeast(1f))
        }
        // niveau de crête
        var pk = 0f
        for (c in 0 until cols) pk = max(pk, max(maxs[c], -mins[c]))
        val ypk = cy - pk * h * 0.46f
        drawLine(Amber.copy(alpha = 0.6f), Offset(0f, ypk), Offset(w, ypk), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f)))
        scanLine(Cyan, 3.2f)
        // découpes
        for (i in 1 until slices) {
            val x = w * i / slices
            drawLine(Pink, Offset(x, 0f), Offset(x, h), strokeWidth = 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f)))
        }
    }
    val peakDb = ((20.0 * log10(max(1e-6f, data.let { d ->
        var m = 0f
        val stride = max(1, (b - a) / 4000)
        var j = a
        while (j < b) { m = max(m, abs(d[j])); j += stride }
        m
    }).toDouble()))).toFloat()
    VizCaption("sélection zoomée · crête %.1f dB (pointillé ambre) · lignes roses = les %d parts de « découper » · glisse pour déplacer les repères".format(peakDb, slices))

    // sonagramme
    val spec by produceState<FloatArray?>(initialValue = null, version, a, b) {
        value = withContext(Dispatchers.Default) { spectrogram(data, s.sampleRate, a, b, SG_T, SG_B) }
    }
    VizCanvas(
        live = false,
        height = 86.dp,
        handle = { Offset(state.slices.norm, 0.5f) },
        onTouch = { x, _, _ -> state.slices.norm = x },
    ) {
        val w = size.width
        val h = size.height
        val sp = spec
        if (sp == null) {
            drawLine(Dim, Offset(0f, h / 2f), Offset(w, h / 2f), strokeWidth = 1f)
        } else {
            val cw = w / SG_T
            val ch = h / SG_B
            for (t in 0 until SG_T) {
                for (f in 0 until SG_B) {
                    val v = sp[t * SG_B + f]
                    if (v < 0.04f) continue
                    drawRect(heat(v), Offset(t * cw, h - (f + 1) * ch), Size(cw + 0.6f, ch + 0.6f))
                }
            }
        }
        for (i in 1 until slices) {
            val x = w * i / slices
            drawLine(Pink.copy(alpha = 0.7f), Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
        }
    }
    VizCaption("sonagramme : temps vers la droite, fréquences vers le haut · glisse ici pour choisir le nombre de parts")

    // étirement et hauteur
    val dur = (b - a) / s.sampleRate.toFloat()
    val grabSt = remember { intArrayOf(0) }
    VizCanvas(
        live = false,
        height = 58.dp,
        onTouch = { x, y, start ->
            if (start) grabSt[0] = if (y < 0.62f) 0 else 1
            if (grabSt[0] == 0) state.stretch.norm = x else state.shift.norm = x
        },
    ) {
        val w = size.width
        val h = size.height
        val pad8 = 8.dp.toPx()
        val ww = w - 2 * pad8
        val maxD = max(dur, dur * stretch)
        val l1 = ww * dur / maxD
        val l2 = ww * dur * stretch / maxD
        drawRect(Dim.copy(alpha = 0.5f), Offset(pad8, h * 0.12f), Size(l1, h * 0.22f))
        drawRect(acc.a, Offset(pad8, h * 0.42f), Size(l2, h * 0.22f))
        // règle de hauteur
        val ry = h * 0.86f
        drawLine(Line, Offset(pad8, ry), Offset(w - pad8, ry), strokeWidth = 1f)
        for (i in -12..12) {
            val x = w / 2f + (w / 2f - pad8) * i / 12f
            drawLine(if (i % 12 == 0) Dim else Line, Offset(x, ry - (if (i % 12 == 0) 6f else 3f)), Offset(x, ry + (if (i % 12 == 0) 6f else 3f)), strokeWidth = 1f)
        }
        val mx = w / 2f + (w / 2f - pad8) * (shift / 12f)
        drawCircle(Pink, 5.dp.toPx(), Offset(mx, ry))
    }
    VizCaption("durée : gris = actuelle (%.2f s), couleur = après étirement (%.2f s) · règle : −12 à +12 demi-tons · glisse en haut = étirement, en bas = hauteur".format(dur, dur * stretch))
}

private const val SG_T = 56
private const val SG_B = 36

private fun heat(v: Float): Color {
    val x = v.coerceIn(0f, 1f)
    return when {
        x < 0.4f -> lerpC(Color(0xFF14151C), Violet, x / 0.4f)
        x < 0.75f -> lerpC(Violet, Pink, (x - 0.4f) / 0.35f)
        else -> lerpC(Pink, Amber, (x - 0.75f) / 0.25f)
    }
}

private fun lerpC(a: Color, b: Color, t: Float) = Color(
    a.red + (b.red - a.red) * t,
    a.green + (b.green - a.green) * t,
    a.blue + (b.blue - a.blue) * t,
    1f,
)

/** Sonagramme simple : Goertzel sur des bandes logarithmiques (60 Hz → 14 kHz), normalisé sur le maximum. */
private fun spectrogram(d: FloatArray, sr: Int, a: Int, b: Int, tN: Int, bN: Int): FloatArray {
    val out = FloatArray(tN * bN)
    val win = 512
    val span = (b - a).coerceAtLeast(1)
    val freqs = FloatArray(bN) { 60f * (14000f / 60f).pow(it / (bN - 1f)) }
    val hann = FloatArray(win) { (0.5 - 0.5 * cos(2.0 * PI * it / win)).toFloat() }
    var mx = 1e-9f
    for (t in 0 until tN) {
        val c = a + ((t + 0.5f) / tN * span).toInt()
        val s0 = (c - win / 2).coerceIn(0, max(0, d.size - win))
        for (f in 0 until bN) {
            val k = 2.0 * cos(2.0 * PI * freqs[f] / sr)
            var s1 = 0.0
            var s2 = 0.0
            for (i in 0 until win) {
                val x = if (s0 + i < d.size) d[s0 + i] * hann[i] else 0f
                val s0v = x + k * s1 - s2
                s2 = s1
                s1 = s0v
            }
            val p = (s1 * s1 + s2 * s2 - k * s1 * s2).toFloat()
            val m = sqrt(max(0f, p))
            out[t * bN + f] = m
            if (m > mx) mx = m
        }
    }
    for (i in out.indices) {
        val dbv = 20f * log10(out[i] / mx + 1e-6f)
        out[i] = ((dbv + 60f) / 60f).coerceIn(0f, 1f)
    }
    return out
}

// ------------------------------------------------------------------ punch-in

/** Signal de démonstration (en temps de croches) : des attaques qui retombent, pour qu'on voie ce que fait l'effet. */
private fun punchSig(b: Float): Float {
    val fr = b - floor(b)
    val env = 0.15f + 0.85f * exp(-4f * fr)
    return env * (0.7f * sin(TWO_PI_F * 9f * b) + 0.3f * sin(TWO_PI_F * 23f * b + 1f))
}

/**
 * Dessine l'effet punch k : ce que devient le signal quand on le maintient.
 * `since` = secondes depuis l'appui, `scroll` = défilement du signal (en temps), `glyph` = version miniature.
 */
private fun DrawScope.drawPunch(k: Int, since: Float, scroll: Float, glyph: Boolean, col: Color, ghost: Color) {
    val w = size.width
    val h = size.height
    val cy = h / 2f
    val amp = h * 0.42f
    val n = if (glyph) 60 else 200
    val span = 4f // le dessin montre 4 temps
    val sw = if (glyph) 1.6.dp.toPx() else 2.2.dp.toPx()

    fun path(f: (Float) -> Float): Path {
        val p = Path()
        for (i in 0..n) {
            val q = i / n.toFloat()
            val y = cy - amp * f(q).coerceIn(-1.2f, 1.2f)
            if (i == 0) p.moveTo(w * q, y) else p.lineTo(w * q, y)
        }
        return p
    }

    // le signal d'origine, en pointillé léger
    if (k >= 0) drawPath(path { punchSig(it * span + scroll) }, ghost, style = Stroke(1.dp.toPx()))

    when (k) {
        -1 -> drawPath(path { punchSig(it * span + scroll) }, col, style = Stroke(sw, cap = StrokeCap.Round))
        0, 1, 2, 3, 11 -> {
            val len = when (k) { 0 -> 1f; 1 -> 0.5f; 2 -> 0.25f; 3 -> 0.125f; else -> 2f }
            // la boucle répète les derniers instants : on fige le début et on le répète
            val frozen = scroll
            val reps = (span / len).toInt().coerceAtLeast(1)
            for (r in 1 until reps + 1) {
                val x = w * (r * len / span)
                if (x < w) drawLine(col.copy(alpha = 0.35f), Offset(x, h * 0.08f), Offset(x, h * 0.92f), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)))
            }
            drawRect(col.copy(alpha = 0.10f), Offset(0f, 0f), Size(w * (len / span).coerceAtMost(1f), h))
            drawPath(path { punchSig(((it * span) % len) + frozen) }, col, style = Stroke(sw, cap = StrokeCap.Round))
        }
        4 -> {
            val gate = 0.25f
            // le son est coupé en rythme (stutter)
            val p = path { q ->
                val b = q * span
                val on = ((b / gate).toInt() % 2) == 0
                if (on) punchSig(b + scroll) else 0f
            }
            drawPath(p, col, style = Stroke(sw, cap = StrokeCap.Round))
        }
        5 -> {
            drawPath(path { punchSig((1f - it) * span + scroll) }, col, style = Stroke(sw, cap = StrokeCap.Round))
            val ay = h * 0.12f
            drawLine(col, Offset(w * 0.9f, ay), Offset(w * 0.1f, ay), strokeWidth = sw)
            drawLine(col, Offset(w * 0.1f, ay), Offset(w * 0.16f, ay - h * 0.07f), strokeWidth = sw)
            drawLine(col, Offset(w * 0.1f, ay), Offset(w * 0.16f, ay + h * 0.07f), strokeWidth = sw)
        }
        6 -> {
            // tape stop : la vitesse retombe à zéro en 0,8 s, les ondes s'étirent puis s'arrêtent
            var u = 0f
            val dx = 0.8f / n
            val pts = FloatArray(n + 1)
            for (i in 0..n) {
                pts[i] = u
                val t = since + i * dx
                val sp = (1f - t / 0.8f).coerceAtLeast(0f)
                u += sp * span / n * 1.0f * 1.0f
            }
            drawPath(path { q -> punchSig(pts[(q * n).toInt().coerceIn(0, n)] + scroll) }, col, style = Stroke(sw, cap = StrokeCap.Round))
        }
        7 -> drawPath(path { punchSig((it * span) * 2f + scroll) }, col, style = Stroke(sw, cap = StrokeCap.Round))
        8 -> drawPath(path { punchSig((it * span) * 0.5f + scroll) }, col, style = Stroke(sw, cap = StrokeCap.Round))
        9 -> {
            drawPath(path { punchSig(it * span + scroll - 0.012f) }, col.copy(alpha = 0.55f), style = Stroke(sw, cap = StrokeCap.Round))
            drawPath(path { punchSig(it * span * 1.01f + scroll) }, col.copy(alpha = 0.8f), style = Stroke(sw, cap = StrokeCap.Round))
            drawPath(path { punchSig(it * span * 0.99f + scroll + 0.012f) }, col.copy(alpha = 0.55f), style = Stroke(sw, cap = StrokeCap.Round))
        }
        else -> {
            // filtre passe-bas qui balaie : le signal s'adoucit
            val sweep = (since * 0.7f).coerceIn(0f, 1f)
            val soft = 1f - 0.9f * sweep
            drawPath(path { q ->
                val b = q * span + scroll
                (0.7f * sin(TWO_PI_F * 9f * b) + 0.3f * soft * sin(TWO_PI_F * 23f * b + 1f)) *
                    (0.15f + 0.85f * exp(-4f * (b - floor(b))))
            }, col, style = Stroke(sw, cap = StrokeCap.Round))
            val x = w * (1f - sweep)
            drawLine(Amber, Offset(x, 0f), Offset(x, h), strokeWidth = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f)))
        }
    }
}

/** Petit pictogramme d'un effet punch, dessiné dans son bouton. */
@Composable
internal fun PunchGlyph(k: Int, on: Boolean, modifier: Modifier) {
    Canvas(modifier) {
        drawPunch(k, 0.25f, 0.2f, true, if (on) Color.White else Cyan, Dim.copy(alpha = 0.35f))
    }
}

/** Vue animée de l'effet punch maintenu : le signal avant (gris) et après (rose), sur le spectre du son en direct. */
@Composable
internal fun PunchViz(state: SamplerState) = Vizable(listOf(state.engine.punch.mix)) { PunchVizBody(state) }

@Composable
private fun PunchVizBody(state: SamplerState) {
    val spectrum = state.engine.spectrum
    val memo = remember { floatArrayOf(-1f, 0f) } // effet actif, moment de l'appui
    VizCanvas(live = true, height = 110.dp) {
        val w = size.width
        val h = size.height
        var act = -1
        for (k in 0 until 12) if (state.punchActive[k]) act = k
        val now = nowSec()
        if (act.toFloat() != memo[0]) {
            memo[0] = act.toFloat()
            memo[1] = now
        }
        val since = (now - memo[1]).coerceAtLeast(0f)
        // spectre du mix en fond (reste visible : on voit le filtre ou le tape stop agir)
        val bins = spectrum.bins
        val bw = w / bins.size
        for (i in bins.indices) {
            val bh = bins[i] * h * 0.7f
            drawRect(Violet.copy(alpha = 0.20f), Offset(i * bw, h - bh), Size(bw * 0.8f, bh))
        }
        val scroll = if (act < 0) now * 0.9f else memo[1] * 0.9f // l'effet fige la position au moment de l'appui
        drawPunch(act, since, scroll, false, if (act < 0) Dim else Pink, Dim.copy(alpha = 0.45f))
        if (act < 0) {
            // invite
        }
    }
    VizCaption("gris = le son tel qu'il est · rose = le son avec l'effet maintenu (boucle, coupure, inversion, ralentissement, octave, filtre)")
}


// ------------------------------------------------------------------ LFO animé

/** Forme du LFO choisi, avec un point lumineux qui la parcourt à la vitesse réglée (touche : profondeur). */
@Composable
internal fun LfoViz(state: SamplerState, e: Effect) {
    VizCanvas(
        height = 84.dp,
        onTouch = { _, y, _ -> e.autoDepth.norm = 1f - y },
    ) {
        val w = size.width
        val h = size.height
        val idx = e.autoRate.value.toInt().coerceIn(0, 7)
        val beats = floatArrayOf(16f, 8f, 4f, 2f, 1f, 0.5f, 0.25f)
        val hz = if (idx >= 7) e.autoHz.value else state.seq.bpm.value / 60f / beats[idx]
        val kind = e.autoShape.value.toInt()
        val dep = max(e.autoDepth.value, 0.06f)
        val cy = h / 2f
        val amp = h * 0.40f * dep
        fun shape(p: Float): Float {
            val q = p - floor(p)
            return when (kind) {
                0 -> sin(TWO_PI_F * q)
                1 -> if (q < 0.5f) 4f * q - 1f else 3f - 4f * q
                2 -> 2f * q - 1f
                3 -> if (q < 0.5f) 1f else -1f
                else -> sin(floor(q * 6f) * 12.9898f)
            }
        }
        drawLine(Line, Offset(0f, cy), Offset(w, cy), strokeWidth = 1f)
        val ph = (nowSec() * hz) % 1f
        val full = Path()
        for (i in 0..120) {
            val q = i / 120f
            val x = w * q
            val y = cy - amp * shape(q)
            if (i == 0) full.moveTo(x, y) else full.lineTo(x, y)
        }
        drawPath(full, Amber.copy(alpha = 0.35f), style = Stroke(1.5.dp.toPx()))
        // partie déjà parcourue, en lumineux
        val done = Path()
        val upTo = (ph * 120f).toInt()
        for (i in 0..upTo) {
            val q = i / 120f
            val x = w * q
            val y = cy - amp * shape(q)
            if (i == 0) done.moveTo(x, y) else done.lineTo(x, y)
        }
        glowPath(done, Amber)
        val dx = w * ph
        val dy = cy - amp * shape(ph)
        drawLine(Amber.copy(alpha = 0.3f), Offset(dx, 0f), Offset(dx, h), strokeWidth = 1.dp.toPx())
        drawCircle(Amber.copy(alpha = 0.35f), 12.dp.toPx(), Offset(dx, dy))
        drawCircle(Color.White, 5.dp.toPx(), Offset(dx, dy))
    }
    VizCaption("forme du LFO · le point parcourt un cycle à la vitesse réglée · touche en haut/bas pour la profondeur")
}


/** Rendu des effets punch-in en petit, pour le bandeau du haut : toujours visible. Toucher = aller à la page punch-in. */
@Composable
internal fun PunchTopViz(state: SamplerState, modifier: Modifier) {
    val tick = rememberTick(40)
    val shape = RoundedCornerShape(10.dp)
    val memo = remember { floatArrayOf(-1f, 0f) }
    var active = -1
    for (k in 0 until 12) if (state.punchActive[k]) active = k
    Box(modifier.clip(shape).background(Bg, shape).border(1.dp, Line, shape).clickable { state.goTab(TAB_PUNCH) }) {
        Canvas(Modifier.fillMaxSize()) {
            tick.intValue
            val w = size.width
            val h = size.height
            var act = -1
            for (k in 0 until 12) if (state.punchActive[k]) act = k
            val now = nowSec()
            if (act.toFloat() != memo[0]) {
                memo[0] = act.toFloat()
                memo[1] = now
            }
            val since = (now - memo[1]).coerceAtLeast(0f)
            val bins = state.engine.spectrum.bins
            val bw = w / bins.size
            for (i in bins.indices) {
                val bh = bins[i] * h * 0.8f
                drawRect(Violet.copy(alpha = 0.22f), Offset(i * bw, h - bh), Size(bw * 0.8f, bh))
            }
            val scroll = if (act < 0) now * 0.9f else memo[1] * 0.9f
            drawPunch(act, since, scroll, true, if (act < 0) Dim else Pink, Dim.copy(alpha = 0.4f))
            val en = VizBus.energy()
            if (en > 0.03f) {
                drawRoundRect(
                    Violet.copy(alpha = (en * 1.4f).coerceAtMost(0.85f)),
                    Offset(1f, 1f),
                    Size(w - 2f, h - 2f),
                    CornerRadius(10.dp.toPx()),
                    style = Stroke(2.dp.toPx()),
                )
            }
        }
        Text(
            if (active >= 0) PunchFx.NAMES[active] else "punch-in",
            fontSize = 9.sp,
            color = if (active >= 0) Pink else Dim,
            maxLines = 1,
            modifier = Modifier.align(Alignment.TopStart).padding(start = 5.dp, top = 2.dp),
        )
    }
}
