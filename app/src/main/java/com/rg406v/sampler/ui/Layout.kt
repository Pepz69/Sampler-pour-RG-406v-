@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.rg406v.sampler.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import com.rg406v.sampler.MODES
import com.rg406v.sampler.ModeDef
import com.rg406v.sampler.SamplerState
import com.rg406v.sampler.TAB_AUDIO
import com.rg406v.sampler.TAB_FX
import com.rg406v.sampler.TAB_KITS
import com.rg406v.sampler.TAB_MIX
import com.rg406v.sampler.TAB_PAD
import com.rg406v.sampler.TAB_PADFX
import com.rg406v.sampler.TAB_PADS
import com.rg406v.sampler.TAB_PIANO
import com.rg406v.sampler.TAB_PUNCH
import com.rg406v.sampler.TAB_SEQ
import com.rg406v.sampler.audio.Param

/*
 * Organisation de l'écran, inspirée de Maschine (bandeau du haut : projet, transport, patterns, niveaux)
 * et de la MPC One (rail de modes à gauche, grand écran au centre, mixer à faders).
 *
 *   ┌──────────────── bandeau : nom, transport, tempo, patterns, niveaux ───────────────┐
 *   │ rail  │                                                                           │
 *   │ PADS  │            écran du mode choisi (+ sous-pages, + bande des 16 pads)        │
 *   │ SEQ   │                                                                           │
 *   │ ...   │                                                                           │
 *   └───────┴───────────────────────────────────────────────────────────────────────────┘
 */

@Composable
internal fun AppShell(state: SamplerState) {
    Column(
        Modifier.fillMaxSize().padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TopBar(state)
        LaunchedEffect(Unit) { VizBus.bins = state.engine.spectrum.bins }
        val pager = rememberPagerState(initialPage = state.modeIndex(), pageCount = { MODES.size })
        val cur = state.modeIndex()
        // la manette, la barre du bas ou un geste changent le mode : le pager suit, et inversement
        LaunchedEffect(cur) { if (pager.currentPage != cur) pager.animateScrollToPage(cur) }
        LaunchedEffect(pager) {
            snapshotFlow { pager.settledPage }.collect { if (it != state.modeIndex()) state.goMode(it) }
        }
        // pendant qu'un pad ou un punch-in est tenu, le glissement de page est suspendu (pas de changement involontaire)
        val locked = state.padActive.any { it } || state.punchActive.any { it }
        HorizontalPager(
            state = pager,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            pageSpacing = 8.dp,
            userScrollEnabled = !locked,
            key = { it },
        ) { page -> ModePage(state, page, Modifier.fillMaxSize()) }
        BottomNav(state, pager)
    }
}

/** Barre du bas : les 7 pages. Toucher un nom y va ; on peut aussi faire glisser l'écran de gauche à droite. */
@Composable
private fun BottomNav(state: SamplerState, pager: PagerState) {
    val shape = RoundedCornerShape(14.dp)
    val cur = pager.currentPage
    Row(
        Modifier.fillMaxWidth().height(46.dp).clip(shape).background(Module, shape).border(1.dp, Line, shape).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        MODES.forEachIndexed { i, m ->
            val on = i == cur
            val inner = RoundedCornerShape(10.dp)
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(inner)
                    .then(
                        if (on) Modifier.background(
                            Brush.horizontalGradient(listOf(Violet.copy(alpha = 0.50f), Pink.copy(alpha = 0.50f))),
                            inner,
                        ) else Modifier.background(Bg, inner)
                    )
                    .border(1.dp, if (on) Violet else Line, inner)
                    .clickable { state.goMode(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    m.label,
                    fontSize = 12.sp,
                    fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                    color = if (on) TextHi else Dim,
                    maxLines = 1,
                )
            }
        }
        val sh = RoundedCornerShape(10.dp)
        Box(
            Modifier
                .width(54.dp)
                .fillMaxHeight()
                .clip(sh)
                .background(if (state.shiftHeld) Pink else Bg, sh)
                .border(1.dp, Line, sh),
            contentAlignment = Alignment.Center,
        ) {
            Text("SHIFT", fontSize = 10.sp, color = if (state.shiftHeld) Color.White else Dim)
        }
    }
}

// ------------------------------------------------------------------ bandeau du haut

@Composable
private fun TopBar(state: SamplerState) {
    val shape = RoundedCornerShape(14.dp)
    val seq = state.seq
    val pad = state.pads[state.selectedPad]
    val n = state.selectedPad + 1
    // une seule ligne : nom, gamme, transport, pattern, tempo, volume, rendu des punch-in, niveaux
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Module, shape)
            .border(1.dp, Line, shape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Column(Modifier.weight(0.9f)) {
            Text(
                state.currentProject.ifBlank { "sans projet" },
                fontSize = 9.sp,
                color = Dim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (state.recording) "● rec → pad $n" else "pad $n · " + pad.displayName,
                fontSize = 12.sp,
                color = if (state.recording) Pink else TextHi,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val scale = state.engine.scale
        Pill(if (scale.value > 0f) "♪ " + scale.display().take(4) else "♪", scale.value > 0f, AccFx, hPad = 8) { state.goTab(TAB_PIANO) }
        Pill(if (seq.playing) "■" else "▶", seq.playing, AccSampler, hPad = 12) { state.seqToggle() }
        Pill("●", seq.recArmed, AccFm, hPad = 12) { seq.recArmed = !seq.recArmed }
        Pill("P${seq.current + 1}", false, AccSampler, hPad = 8) { state.setPattern((seq.current + 1) % 8) }
        Knob(seq.bpm, AccFx, knobSize = 34.dp, showName = false)
        Knob(state.engine.master, AccFx, knobSize = 34.dp, showName = false, showValue = false)
        PunchTopViz(state, Modifier.weight(1.4f).height(48.dp))
        MeterMini(state, Modifier.weight(0.6f).height(48.dp))
    }
}

// ------------------------------------------------------------------ rail de modes (à gauche)

@Composable
private fun ModeRail(state: SamplerState, modifier: Modifier) {
    val shape = RoundedCornerShape(14.dp)
    val current = state.modeIndex()
    Column(
        modifier.clip(shape).background(Module, shape).border(1.dp, Line, shape).padding(5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        MODES.forEachIndexed { i, m ->
            val on = i == current
            val inner = RoundedCornerShape(10.dp)
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(inner)
                    .then(
                        if (on) Modifier.background(
                            Brush.verticalGradient(listOf(Violet.copy(alpha = 0.50f), Pink.copy(alpha = 0.50f))),
                            inner,
                        ) else Modifier.background(Bg, inner)
                    )
                    .border(1.dp, if (on) Violet else Line, inner)
                    .clickable { state.goMode(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    m.label,
                    fontSize = 10.sp,
                    fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                    color = if (on) TextHi else Dim,
                    letterSpacing = 0.5.sp,
                    maxLines = 1,
                )
            }
        }
        val sh = RoundedCornerShape(8.dp)
        Box(
            Modifier
                .fillMaxWidth()
                .height(22.dp)
                .clip(sh)
                .background(if (state.shiftHeld) Pink else Bg, sh)
                .border(1.dp, Line, sh),
            contentAlignment = Alignment.Center,
        ) {
            Text("SHIFT", fontSize = 9.sp, color = if (state.shiftHeld) Color.White else Dim)
        }
    }
}

// ------------------------------------------------------------------ écran central

@Composable
private fun ModePage(state: SamplerState, m: Int, modifier: Modifier) {
    val shape = RoundedCornerShape(16.dp)
    val md = MODES[m]
    val tab = state.tabFor(m)
    val withStrip = tab == TAB_PAD || tab == TAB_PADFX || tab == TAB_SEQ || tab == TAB_PIANO
    Column(
        modifier.clip(shape).background(Module, shape).border(1.dp, Line, shape).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (md.tabs.size > 1) SubTabs(state, md, tab)
        if (withStrip) PadStrip(state)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                TAB_PADS -> PadsScreen(state)
                TAB_PAD -> PadPanel(state)
                TAB_SEQ -> SeqPanel(state)
                TAB_PIANO -> PianoPanel(state)
                TAB_MIX -> MixerScreen(state)
                TAB_KITS -> KitsPanel(state)
                TAB_PUNCH -> PunchPanel(state)
                TAB_AUDIO -> AudioPanel(state)
                else -> FxPanel(state)
            }
        }
    }
}

@Composable
private fun SubTabs(state: SamplerState, md: ModeDef, curTab: Int) {
    val outer = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(outer)
            .background(Bg, outer)
            .border(1.dp, Line, outer)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        md.tabs.forEachIndexed { k, t ->
            val on = curTab == t
            val inner = RoundedCornerShape(9.dp)
            val label = when (t) {
                TAB_FX -> "fx master"
                TAB_PADFX -> "fx pad ${state.selectedPad + 1}"
                TAB_SEQ -> "pas à pas"
                TAB_PIANO -> "piano roll"
                TAB_PUNCH -> "punch-in"
                else -> md.subs[k]
            }
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(inner)
                    .then(
                        if (on) Modifier.background(
                            Brush.horizontalGradient(listOf(Violet.copy(alpha = 0.40f), Pink.copy(alpha = 0.40f))),
                            inner,
                        ) else Modifier
                    )
                    .clickable { state.goTab(t) },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, fontSize = 13.sp, color = if (on) TextHi else Dim, maxLines = 1)
            }
        }
    }
}

/** Les 16 pads en miniature : choisir le pad édité et l'écouter, depuis n'importe quel écran. */
@Composable
internal fun PadStrip(state: SamplerState) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (i in 0 until 16) {
            val sel = state.selectedPad == i
            val act = state.padActive[i]
            val shape = RoundedCornerShape(8.dp)
            Box(
                Modifier
                    .weight(1f)
                    .height(38.dp)
                    .clip(shape)
                    .background(if (act) Violet else if (sel) ModuleHi else Bg, shape)
                    .border(if (sel) 1.5.dp else 1.dp, if (sel) Cyan else Line, shape)
                    .pointerInput(i) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            state.padDown(i)
                            waitForUpOrCancellation()
                            state.padUp(i)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text("${i + 1}", fontSize = 12.sp, color = if (sel || act) TextHi else Dim, maxLines = 1)
            }
        }
    }
}

// ------------------------------------------------------------------ mode PADS : grande grille + fiche du pad

@Composable
private fun PadsScreen(state: SamplerState) {
    val pad = state.pads[state.selectedPad]
    val mode = pad.mode.value.toInt()
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PadGrid(state, Modifier.weight(1.3f).fillMaxHeight())
        Column(
            Modifier.weight(0.7f).fillMaxHeight().verticalScroll(rememberPageScroll()),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Text("pad ${state.selectedPad + 1}", fontSize = 16.sp, fontWeight = FontWeight.Light)
            Text(
                pad.displayName + " · " + pad.mode.display().lowercase(),
                fontSize = 11.sp,
                color = Dim,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                Knob(pad.volume, AccSampler, knobSize = 52.dp)
                Knob(pad.pitch, AccGrain, knobSize = 52.dp)
            }
            SectionTitle("aller à")
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                EditBtn("sample", Modifier.weight(1f)) { state.goTab(TAB_PAD) }
                EditBtn("fx pad", Modifier.weight(1f)) { state.goTab(TAB_PADFX) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                EditBtn("séquence", Modifier.weight(1f)) { state.goTab(TAB_SEQ) }
                EditBtn("mixer", Modifier.weight(1f)) { state.goTab(TAB_MIX) }
            }
            SectionTitle("raccourcis manette")
            Text(
                "A B X Y + croix = pads 1–8 · L1 = pads 9–16 · R1 = punch-in · " +
                    "L2 / R2 = faire défiler le menu · L1 + L2/R2 = pattern − / + · Select = mode suivant · " +
                    "Select maintenu (shift) + pad = choisir sans jouer, + L2/R2 = sous-page, + start = rec.",
                fontSize = 10.sp,
                color = Dim,
            )
        }
    }
}

// ------------------------------------------------------------------ mode MIXER

@Composable
private fun MixerScreen(state: SamplerState) {
    val bank = remember { mutableIntStateOf(0) }
    state.seq.version // relit mute / solo quand ils changent
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill("pads 1–8", bank.intValue == 0, AccSampler) { bank.intValue = 0 }
            Pill("pads 9–16", bank.intValue == 1, AccSampler) { bank.intValue = 1 }
            Spacer(Modifier.weight(1f))
            BeatDot(state)
            Text("niveaux en direct · traits = pic de chaque battement", fontSize = 10.sp, color = Dim)
        }
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            for (k in 0 until 8) {
                val i = bank.intValue * 8 + k
                MixChannel(state, i, Modifier.weight(1f).fillMaxHeight())
            }
            MixMaster(state, Modifier.width(54.dp).fillMaxHeight())
        }
    }
}

@Composable
private fun MixChannel(state: SamplerState, i: Int, modifier: Modifier) {
    val pad = state.pads[i]
    val sel = state.selectedPad == i
    val muted = state.seq.mute[i]
    val solo = state.soloPad == i
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier
            .clip(shape)
            .background(if (sel) ModuleHi else Bg, shape)
            .then(
                if (sel) Modifier.border(1.5.dp, AccSampler.brush(), shape)
                else Modifier.border(1.dp, Line, shape)
            )
            .clickable { state.selectedPad = i }
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("${i + 1}", fontSize = 11.sp, color = TextHi)
        Text(
            pad.displayName,
            fontSize = 8.sp,
            color = Dim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        Knob(pad.pan, AccFx, knobSize = 28.dp, showValue = false)
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            VFader(pad.volume, AccSampler, Modifier.width(24.dp).fillMaxHeight())
            TrackMeter(state, i, Modifier.weight(1f).fillMaxHeight())
        }
        PeakText(state, i)
        Text(pad.volume.display(), fontSize = 8.sp, color = Dim, maxLines = 1)
        Pill("M", muted, AccFm, Modifier.fillMaxWidth(), hPad = 0) { state.toggleMute(i) }
        Pill("S", solo, AccGrain, Modifier.fillMaxWidth(), hPad = 0) { state.toggleSolo(i) }
    }
}

@Composable
private fun MixMaster(state: SamplerState, modifier: Modifier) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier.clip(shape).background(ModuleHi, shape).border(1.dp, Line, shape).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("master", fontSize = 10.sp, color = TextHi)
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            VFader(state.engine.master, AccFx, Modifier.width(22.dp).fillMaxHeight())
            TrackMeter(state, 16, Modifier.weight(1f).fillMaxHeight())
        }
        PeakText(state, 16)
        Text(state.engine.master.display(), fontSize = 8.sp, color = Dim, maxLines = 1)
    }
}

/** Fader vertical : glisser ou toucher pour régler, double-tap = valeur par défaut. */
@Composable
internal fun VFader(p: Param, acc: Accent, modifier: Modifier) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier
            .clip(shape)
            .background(Bg, shape)
            .border(1.dp, Line, shape)
            .pointerInput(p) {
                detectTapGestures(
                    onDoubleTap = { p.value = p.defaultValue },
                    onTap = { o -> p.norm = (1f - o.y / size.height).coerceIn(0f, 1f) },
                )
            }
            .pointerInput(p) {
                detectVerticalDragGestures { change, _ ->
                    p.norm = (1f - change.position.y / size.height).coerceIn(0f, 1f)
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val h = size.height * p.norm.coerceIn(0f, 1f)
            drawRoundRect(
                brush = acc.brush(size.width, size.height),
                topLeft = Offset(0f, size.height - h),
                size = Size(size.width, h),
                cornerRadius = CornerRadius(10f, 10f),
                alpha = 0.85f,
            )
            drawLine(Color.White, Offset(0f, size.height - h), Offset(size.width, size.height - h), strokeWidth = 4f)
        }
    }
}

private fun peakDb(x: Float): Float = 20f * kotlin.math.log10(x + 1e-6f)
private fun dbPos(db: Float): Float = ((db + 48f) / 48f).coerceIn(0f, 1f)

/**
 * Niveau de la piste en temps réel (barre à gauche, trait blanc = pic retenu) et, à droite, un trait à la
 * hauteur du pic de chacun des 8 derniers battements : le plus récent est le plus clair.
 */
@Composable
private fun TrackMeter(state: SamplerState, i: Int, modifier: Modifier) {
    val eng = state.engine
    val tick = rememberTick(33)
    val mem = remember { floatArrayOf(0f, 0f, 0f) } // niveau, retenue, compteur de retenue
    val shape = RoundedCornerShape(6.dp)
    Canvas(modifier.clip(shape).background(Bg, shape).border(1.dp, Line, shape)) {
        tick.intValue
        val w = size.width
        val h = size.height
        // temps réel : attaque instantanée, retombée douce
        val pk = eng.padPk[i]
        eng.padPk[i] = 0f
        mem[0] = max(pk, mem[0] * 0.80f)
        if (pk >= mem[1]) { mem[1] = pk; mem[2] = 0f } else { mem[2] += 1f; if (mem[2] > 30f) mem[1] *= 0.93f }
        val barW = w * 0.42f
        val lvl = dbPos(peakDb(mem[0]))
        // repères à -6, -12, -24 dB
        for (d in floatArrayOf(-6f, -12f, -24f)) {
            val y = h - h * dbPos(d)
            drawLine(Line, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
        }
        val segs = 24
        val sh = h / segs
        for (sIdx in 0 until segs) {
            val pos = (sIdx + 1f) / segs
            if (pos > lvl) break
            val col = if (pos > 0.96f) Color(0xFFFF3B5C) else if (pos > 0.80f) Amber else Color(0xFF5CE1A1)
            drawRect(col, Offset(0f, h - (sIdx + 1) * sh + 1f), Size(barW, sh - 1.5f))
        }
        val hy = h - h * dbPos(peakDb(mem[1]))
        drawLine(Color.White, Offset(0f, hy), Offset(barW, hy), strokeWidth = 2f)
        // pic de chaque battement
        val bc = eng.beatCount
        val x0 = barW + 3f
        val tw = w - x0 - 2f
        for (k in 0 until com.rg406v.sampler.audio.AudioEngine.BEAT_HIST) {
            val n = bc - 1 - k
            if (n < 0) break
            val v = eng.beatHist[i * com.rg406v.sampler.audio.AudioEngine.BEAT_HIST + (n % com.rg406v.sampler.audio.AudioEngine.BEAT_HIST).toInt()]
            val y = h - h * dbPos(peakDb(v))
            val a = 1f - k * 0.11f
            val col = if (v >= 0.89f) Color(0xFFFF3B5C) else Cyan
            drawLine(col.copy(alpha = a), Offset(x0, y), Offset(x0 + tw, y), strokeWidth = if (k == 0) 4f else 2.5f)
        }
    }
}

/** Pic du dernier battement en dB sous le niveau (rouge si proche de la saturation). */
@Composable
private fun PeakText(state: SamplerState, i: Int) {
    val tick = rememberTick(120)
    tick.intValue
    val eng = state.engine
    val bc = eng.beatCount
    val v = if (bc > 0) eng.beatHist[i * com.rg406v.sampler.audio.AudioEngine.BEAT_HIST + ((bc - 1) % com.rg406v.sampler.audio.AudioEngine.BEAT_HIST).toInt()] else 0f
    val db = peakDb(v)
    Text(
        if (v < 0.0005f) "−∞" else "%.1f".format(db),
        fontSize = 9.sp,
        color = if (v >= 0.89f) Pink else TextHi,
        maxLines = 1,
    )
}

/** Petit voyant qui s'allume à chaque battement. */
@Composable
private fun BeatDot(state: SamplerState) {
    val tick = rememberTick(33)
    val mem = remember { longArrayOf(-1L, 0L) }
    Canvas(Modifier.width(18.dp).height(18.dp)) {
        tick.intValue
        val bc = state.engine.beatCount
        if (bc != mem[0]) { mem[0] = bc; mem[1] = System.nanoTime() }
        val age = (System.nanoTime() - mem[1]) / 1e9f
        val a = (1f - age * 4f).coerceIn(0f, 1f)
        drawCircle(Line, size.minDimension * 0.28f, center)
        drawCircle(Pink.copy(alpha = a), size.minDimension * 0.42f, center)
        drawCircle(Color.White.copy(alpha = a), size.minDimension * 0.2f, center)
    }
}
