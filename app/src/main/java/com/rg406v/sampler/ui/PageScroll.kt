package com.rg406v.sampler.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember

/**
 * Défilement vertical de la page affichée, piloté par la manette (L2 = vers le haut, R2 = vers le bas).
 * Chaque page qui défile s'enregistre ici ; la dernière affichée est celle qui reçoit les ordres.
 */
internal object PageScroll {
    @Volatile var state: ScrollState? = null

    /** Fait défiler de dy pixels (négatif = vers le haut). Renvoie faux s'il n'y a rien à faire défiler. */
    fun by(dy: Float): Boolean {
        val s = state ?: return false
        s.dispatchRawDelta(dy)
        return true
    }
}

@Composable
internal fun rememberPageScroll(): ScrollState {
    val s = rememberScrollState()
    val previous = remember { PageScroll.state }
    SideEffect { PageScroll.state = s }
    DisposableEffect(s) {
        onDispose { if (PageScroll.state === s) PageScroll.state = previous }
    }
    return s
}
