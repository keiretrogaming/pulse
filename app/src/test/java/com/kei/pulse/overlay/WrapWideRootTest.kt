package com.kei.pulse.overlay

import android.content.Context
import android.view.View
import android.view.View.MeasureSpec
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The overlay window's root (2026-12-05, Portal): Android first measures a self-sizing window at its dialog width
 * (320 dp = 738 px there) and keeps it unless the view says it is too small. Compact's shrink-to-fit made it fit, so the
 * 100 % bar was squeezed into 320 dp and 80 % looked the same as 100 %.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WrapWideRootTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    /** Like the overlay's content: its own width when it fits, squeezed to what it is offered when it doesn't. */
    private class Shrinks(context: Context, val w: Int, val h: Int) : View(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
            setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    private fun rootWith(child: View, screenW: Int = 1920) = WrapWideRoot(context) { screenW }.apply {
        addView(child, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
    }

    private fun atMost(px: Int) = MeasureSpec.makeMeasureSpec(px, MeasureSpec.AT_MOST)

    private fun tooSmall(v: View) = v.measuredWidthAndState and View.MEASURED_STATE_TOO_SMALL != 0

    @Test fun `offered the dialog width, a wider bar says it is too small`() {
        val root = rootWith(Shrinks(context, 1150, 69))
        root.measure(atMost(738), atMost(1080))
        assertTrue("Android only retries wider when told", tooSmall(root))
        assertEquals(738, root.measuredWidth)
    }

    @Test fun `offered the whole screen, the bar gets its own width`() {
        val root = rootWith(Shrinks(context, 1150, 69))
        root.measure(atMost(1920), atMost(1080))
        assertFalse(tooSmall(root))
        assertEquals(1150, root.measuredWidth)
        assertEquals(69, root.measuredHeight)
    }

    @Test fun `a panel that fits the dialog width is left alone`() {
        val root = rootWith(Shrinks(context, 720, 500))
        root.measure(atMost(738), atMost(1080))
        assertFalse(tooSmall(root))
        assertEquals(720, root.measuredWidth)
    }

    @Test fun `wider than the screen it takes the screen and does not ask again`() {
        val root = rootWith(Shrinks(context, 2400, 69))
        root.measure(atMost(1920), atMost(1080))
        assertFalse(tooSmall(root))
        assertEquals(1920, root.measuredWidth)
    }

    @Test fun `an exact width is never second-guessed`() {
        val root = rootWith(Shrinks(context, 1150, 69))
        root.measure(MeasureSpec.makeMeasureSpec(500, MeasureSpec.EXACTLY), atMost(1080))
        assertFalse(tooSmall(root))
        assertEquals(500, root.measuredWidth)
    }
}
