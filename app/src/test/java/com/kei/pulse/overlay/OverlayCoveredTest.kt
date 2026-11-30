package com.kei.pulse.overlay

import android.content.Context
import android.os.Looper
import android.view.View
import android.view.WindowManager
import com.kei.pulse.model.AppSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowWindowManagerImpl

/**
 * The overlay steps out of sight while the tile's panel is open (its numbers are the panel's own then, and it sat on the
 * panel's corner), and comes back exactly as it was: the window stays, so its averages and timer go on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OverlayCoveredTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val overlay by lazy { PerformanceOverlay(context) }

    @Before
    fun allow() = ShadowSettings.setCanDrawOverlays(true)

    @After
    fun tearDown() {
        overlay.hide()
        idle()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun windows(): List<View> =
        Shadow.extract<ShadowWindowManagerImpl>(context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).views

    private fun show() {
        val settings = AppSettings(overlayEnabled = true)
        overlay.show(settings, OverlayConfig.fromSettings(settings, true))
        idle()
    }

    private fun cover(on: Boolean) {
        overlay.setCovered(on)
        idle()
    }

    @Test
    fun goesOutOfSightAndComesBackInTheSameWindow() {
        show()
        val window = windows().single()
        assertEquals(View.VISIBLE, window.visibility)
        cover(true)
        assertEquals(View.INVISIBLE, window.visibility)
        assertTrue("it is hidden, not torn down", overlay.isShowing)
        cover(false)
        assertEquals(View.VISIBLE, window.visibility)
        assertEquals(listOf(window), windows())
    }

    @Test
    fun shownWhileThePanelIsOpenItStartsOutOfSight() {
        cover(true)
        show()
        assertEquals(View.INVISIBLE, windows().single().visibility)
        cover(false)
        assertEquals(View.VISIBLE, windows().single().visibility)
    }
}
