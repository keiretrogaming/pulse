package com.kei.pulse.ui.v2

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.delay

/** Longer than a quick second tap takes, short enough not to be in the way. */
private const val HOLD_MS = 500L

/**
 * Keeps the mode buttons under the finger while modes are picked quickly. AutoTDP's own controls open in the card ABOVE them,
 * so a pick moved the row down 160 px on the Portal, and a second tap 0.4 s later switched Aggressive park off instead of
 * picking Custom (2026-12-26). For a moment after a pick the page scrolls along with the row, with some room lent
 * below its last card where it ends too soon ([ModePickRoom]), and nothing above or below the row takes a tap: at the very
 * top there is nothing to scroll back, so the row has to move.
 */
@Stable
class ModePickHold(private val scroll: ScrollState) {
    internal var picks by mutableIntStateOf(0)
    internal var active by mutableStateOf(false)
    internal var top by mutableFloatStateOf(0f)
    internal var bottom by mutableFloatStateOf(0f)
    internal var room by mutableFloatStateOf(0f)
    private var pageTop = 0f
    private var pinned = 0f
    private var owed = 0f

    fun picked() {
        if (!active) pinned = top
        active = true
        picks++
    }

    /** The box the page scrolls in. */
    fun pagePlaced(page: LayoutCoordinates) {
        pageTop = page.positionInRoot().y
    }

    fun rowPlaced(row: LayoutCoordinates) {
        top = row.positionInRoot().y - pageTop
        bottom = top + row.size.height
        if (scroll.isScrollInProgress) active = false // the player scrolls: it's theirs
        if (active) {
            val off = top - pinned
            if (off == 0f) return
            owed = (off - scroll.dispatchRawDelta(off)).coerceAtLeast(0f)
            room += owed
        } else {
            giveBackRoom()
        }
    }

    internal fun ended() {
        active = false
        giveBackRoom()
    }

    /** What lies below the screen isn't needed any more. */
    private fun giveBackRoom() {
        if (room > 0f) room = (room - (scroll.maxValue - scroll.value)).coerceAtLeast(0f)
    }

    internal fun roomPlaced() {
        if (owed > 0f) owed -= scroll.dispatchRawDelta(owed)
    }
}

/** Last in the page's scrolling column. */
@Composable
fun ModePickRoom(hold: ModePickHold) {
    if (hold.room <= 0f) return
    Box(Modifier.height(with(LocalDensity.current) { hold.room.toDp() }).fillMaxWidth().onGloballyPositioned { hold.roomPlaced() })
}

/** Last in the page's box, over everything but the mode buttons. */
@Composable
fun ModePickShield(hold: ModePickHold) {
    LaunchedEffect(hold.picks) {
        if (hold.picks == 0) return@LaunchedEffect
        delay(HOLD_MS)
        hold.ended()
    }
    if (!hold.active) return
    val density = LocalDensity.current
    val top = with(density) { hold.top.coerceAtLeast(0f).toDp() }
    val bottom = with(density) { hold.bottom.coerceAtLeast(0f).toDp() }
    Box(Modifier.fillMaxWidth().height(top).pointerInput(Unit) {})
    Box(Modifier.padding(top = bottom).fillMaxWidth().fillMaxHeight().pointerInput(Unit) {})
}
