package com.kei.pulse.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.widget.FrameLayout

/**
 * The root of a self-sizing (WRAP_CONTENT) overlay window.
 *
 * Width: Android first measures such a window at its dialog width (config_prefDialogWidth, 320 dp) and keeps that width
 * unless the view reports MEASURED_STATE_TOO_SMALL; only then does it retry wider. A ComposeView never reports it, and
 * the overlay's shrink-to-fit happily fits whatever it is offered, so the Compact bar (about 500 dp) was squeezed into
 * 320 dp: 100 % looked small and 80 % looked the same as 100 % (Portal, 2026-12-05: window 738 px = 320 dp at density 369).
 * Detailed and Full are narrower than 320 dp, which is why it never showed before Compact could float. This measures its
 * content against the whole screen width and, when the window offered less, says it is too small.
 *
 * Dragging: while [onTouch] is set, every touch on the window goes to it with SCREEN coordinates (raw x / y). A drag
 * measured inside the window jittered (2.0.4 and earlier too): each move shifts the window under the finger, so the next
 * step, measured from the window, partly undid or overshot the last one.
 */
@SuppressLint("ViewConstructor") // built in code for an overlay window, never inflated from XML
internal class WrapWideRoot(context: Context, private val screenWidthPx: () -> Int) : FrameLayout(context) {

    /** Gets every touch on this window (action, raw x, raw y) while set; the content then sees none. */
    var onTouch: ((action: Int, rawX: Float, rawY: Float) -> Unit)? = null

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val offered = MeasureSpec.getSize(widthMeasureSpec)
        val full = screenWidthPx()
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.AT_MOST || full <= offered) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        super.onMeasure(MeasureSpec.makeMeasureSpec(full, MeasureSpec.AT_MOST), heightMeasureSpec)
        if (measuredWidth > offered) {
            setMeasuredDimension(resolveSizeAndState(measuredWidth, widthMeasureSpec, 0), measuredHeightAndState)
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = onTouch != null || super.onInterceptTouchEvent(ev)

    @SuppressLint("ClickableViewAccessibility") // a drag surface: no click to perform
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val handler = onTouch ?: return super.onTouchEvent(event)
        handler(event.actionMasked, event.rawX, event.rawY)
        return true
    }
}
