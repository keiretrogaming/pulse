package com.kei.pulse.ui.v2

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.coroutines.launch

// Controller navigation shared by every page: where the D-pad can go, how a page follows it, and text fields that
// don't get in its way. Found by walking the pages with the D-pad on the Portal and the Nova (2026-11-27).

/**
 * How far a page scrolls to show the control the D-pad just reached. Compose's own rule stops as soon as the control
 * touches the edge of the screen, which left it under the page's bottom fade and "more below" arrow.
 */
internal object PadReveal {
    /** Clear of the bottom fade ([ScrollMoreHint]'s height) and its arrow. */
    val BOTTOM = 56.dp

    /** Room for the focus ring above the control. */
    val TOP = 16.dp

    /** The distance to scroll (px, positive = down) for a control at [offset] of [size] in a [container]-high page. */
    fun distance(offset: Float, size: Float, container: Float, top: Float, bottom: Float): Float {
        // Too big to show with the margins: its edges may touch the screen's.
        val roomy = size + top + bottom <= container
        val start = if (roomy) top else 0f
        val end = if (roomy) container - bottom else container
        val above = offset - start
        val below = offset + size - end
        return when {
            above >= 0f && below <= 0f -> 0f
            above < 0f && below > 0f -> 0f
            abs(above) < abs(below) -> above
            else -> below
        }
    }
}

/** Applies [PadReveal] to every scrolling area in [content]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PadRevealMargins(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val spec = remember(density) {
        val top = with(density) { PadReveal.TOP.toPx() }
        val bottom = with(density) { PadReveal.BOTTOM.toPx() }
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
                PadReveal.distance(offset, size, containerSize, top, bottom)
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

/**
 * [padScroll] for a page in a `verticalScroll` column. Place it before the `verticalScroll`. [leavesAtEnds]: a dialog,
 * whose buttons sit outside the scrolling part: down goes on to them once the end is on screen.
 */
fun Modifier.padScroll(state: ScrollState, leavesAtEnds: Boolean = false): Modifier =
    padScroll(state, leavesAtEnds) { state.viewportSize }

/** [padScroll] for a page whose long part is a grid. Place it on the column that holds the whole page. */
fun Modifier.padScroll(state: LazyGridState): Modifier =
    padScroll(state, leavesAtEnds = false) { state.layoutInfo.viewportSize.height }

/** One press with nothing further to focus scrolls this much of the screen, so no text is ever skipped over. */
private const val PAD_SCROLL_STEP = 0.7f

/**
 * D-pad up and down stay on the page and reach both of its ends: they move to the next control, and when there is none
 * that way they scroll. Without this the page stopped at its last button, with whatever text or card sits below it
 * cut off, or the press jumped across to the side rail. Left and right are untouched (left goes to the rail).
 */
@OptIn(ExperimentalComposeUiApi::class)
private fun Modifier.padScroll(state: ScrollableState, leavesAtEnds: Boolean, viewportPx: () -> Int): Modifier = composed {
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    this
        .onKeyEvent { e ->
            val down = when (e.key) {
                Key.DirectionDown -> true
                Key.DirectionUp -> false
                else -> return@onKeyEvent false
            }
            if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
            if (!focus.moveFocus(if (down) FocusDirection.Down else FocusDirection.Up)) {
                val step = viewportPx() * PAD_SCROLL_STEP
                if (if (down) state.canScrollForward else state.canScrollBackward) {
                    scope.launch { state.animateScrollBy(if (down) step else -step) }
                }
            }
            true
        }
        .focusProperties {
            exit = {
                val stays = when (it) {
                    FocusDirection.Down -> !leavesAtEnds || state.canScrollForward
                    FocusDirection.Up -> !leavesAtEnds || state.canScrollBackward
                    else -> false
                }
                if (stays) FocusRequester.Cancel else FocusRequester.Default
            }
        }
        .focusGroup()
}

/**
 * A one-line text field a controller can walk across. Reaching it with the D-pad only highlights it; **A** (or a tap)
 * starts typing, which is what opens the on-screen keyboard, and the keyboard's own button, leaving the field or
 * closing the keyboard ends it. A plain text field opens the keyboard as soon as it has focus and then keeps the D-pad
 * for moving its cursor: on the Nova the full-screen keyboard covered the Games list and the D-pad could not get out.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PadTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    imeAction: ImeAction = ImeAction.Done,
    shape: Shape = OutlinedTextFieldDefaults.shape,
    colors: TextFieldColors = OutlinedTextFieldDefaults.colors(),
) {
    var typing by remember { mutableStateOf(false) }
    val inputModes = LocalInputModeManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val interactions = remember { MutableInteractionSource() }
    // A tap on a field that already has focus (reached with the D-pad) starts typing too.
    LaunchedEffect(interactions) {
        interactions.interactions.collect { if (it is PressInteraction.Release) typing = true }
    }
    // The keyboard closed (B, or its own button): the D-pad walks past the field again.
    val keyboardUp = WindowInsets.isImeVisible
    var keyboardWasUp by remember { mutableStateOf(false) }
    LaunchedEffect(keyboardUp) {
        if (keyboardWasUp && !keyboardUp) typing = false
        keyboardWasUp = keyboardUp
    }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        // Read-only until typing starts: Compose connects the on-screen keyboard only to a field it can edit.
        readOnly = !typing,
        singleLine = true,
        label = label,
        placeholder = placeholder,
        leadingIcon = leadingIcon,
        shape = shape,
        colors = colors,
        interactionSource = interactions,
        keyboardOptions = KeyboardOptions(imeAction = imeAction),
        keyboardActions = KeyboardActions(onAny = {
            keyboard?.hide()
            typing = false
        }),
        modifier = modifier
            .onFocusChanged {
                // Focus without a controller is a touch (or a screen reader): that means typing.
                typing = it.isFocused && (typing || inputModes.inputMode == InputMode.Touch)
            }
            .padThrough(typing) {
                typing = true
                keyboard?.show()
            },
    )
}

/**
 * Lets the D-pad cross a text field: while nothing is being typed all four directions move focus; while [typing] up and
 * down still do (left and right move the cursor). A (or Enter) runs [onConfirm]. Compose does this itself only for a
 * device that reports a real D-pad, and these handhelds report theirs as a joystick hat.
 */
fun Modifier.padThrough(typing: Boolean = false, onConfirm: () -> Unit): Modifier = composed {
    val focus = LocalFocusManager.current
    onPreviewKeyEvent { e ->
        val direction = when (e.key) {
            Key.DirectionDown -> FocusDirection.Down
            Key.DirectionUp -> FocusDirection.Up
            Key.DirectionLeft -> FocusDirection.Left.takeIf { !typing }
            Key.DirectionRight -> FocusDirection.Right.takeIf { !typing }
            else -> null
        }
        val confirm = e.key == Key.DirectionCenter || (!typing && (e.key == Key.Enter || e.key == Key.NumPadEnter))
        when {
            direction != null -> {
                if (e.type == KeyEventType.KeyDown) focus.moveFocus(direction)
                true
            }
            confirm -> {
                if (e.type == KeyEventType.KeyDown) onConfirm()
                true
            }
            else -> false
        }
    }
}
