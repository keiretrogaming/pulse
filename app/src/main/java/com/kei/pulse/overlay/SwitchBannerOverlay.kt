package com.kei.pulse.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.getSystemService
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.SwitchBanner
import com.kei.pulse.ui.theme.LocalPulseStyle
import com.kei.pulse.ui.theme.PulseTheme
import com.kei.pulse.ui.v2.AppMark
import com.kei.pulse.ui.v2.PCard
import com.kei.pulse.ui.v2.bodyStyle
import com.kei.pulse.ui.v2.emberRim
import com.kei.pulse.ui.v2.metaStyle

/**
 * The themed game-start / game-exit banner: the theme's own card with the PULSE mark, a title and a detail line,
 * top-centre over the game for [SHOW_MS], then gone. It replaced the plain Android toast, which an app can't theme
 * (2026-11-26). Never takes a touch or a controller press. Drawn only with the overlay permission; without it the
 * service falls back to the toast.
 */
@Composable
fun SwitchBannerCard(banner: SwitchBanner, modifier: Modifier = Modifier) {
    val s = LocalPulseStyle.current
    PCard(
        modifier
            // As wide as its text (300 dp up to its widest): the card fills its width, so without this it stretched
            // to the window's full width with an empty right side.
            .width(androidx.compose.foundation.layout.IntrinsicSize.Max)
            .widthIn(min = 300.dp, max = SwitchBannerOverlay.MAX_WIDTH_DP.dp)
            .testTag("switch-banner")
            // Its window is exactly the card, so the light stays inside the edge.
            .then(if (s.eclipse) Modifier.eclipseEdge(s.cardRadius, outside = false) else if (s.crimson) Modifier.emberRim(s.cardRadius) else Modifier)
            // A solid backing under the theme's card: glass themes (Ad Astra, Ronin) are see-through, and a
            // banner over a busy game or PULSE's own header was hard to read (Odin 3, 2026-11-26).
            .background(s.screenBottom.copy(alpha = 1f), s.cardShape),
        padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppMark(size = 34.dp)
            Spacer(Modifier.width(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    banner.title,
                    style = bodyStyle(15.sp, s.ink, FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    banner.detail,
                    style = metaStyle(12.5.sp, if (s.eclipse) s.inkDim else s.accentBright),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The window that shows [SwitchBannerCard]. One banner at a time; a new one replaces the one showing. */
class SwitchBannerOverlay(private val context: Context) {

    private val windowManager = context.getSystemService<WindowManager>()
    private val main = Handler(Looper.getMainLooper())

    private var host: OverlayViewHost? = null
    private val banner = mutableStateOf(SwitchBanner("", ""))
    private val visible = MutableTransitionState(false)
    private val themeSettings = mutableStateOf(AppSettings())
    private val anchor = mutableStateOf(com.kei.pulse.model.BannerPlacement.Anchor.CENTRE)

    private val hideRunnable = Runnable { visible.targetState = false; main.postDelayed(removeRunnable, ANIM_MS + 50L) }
    private val removeRunnable = Runnable { remove() }

    /**
     * Show [next] in [settings]' theme at [spot] (px from the top-left; see [com.kei.pulse.model.BannerPlacement]).
     * Returns false if it can't be drawn (no overlay permission), so the caller can fall back to a toast.
     */
    fun show(next: SwitchBanner, settings: AppSettings, spot: com.kei.pulse.model.BannerPlacement.Spot): Boolean {
        if (!PerformanceOverlay.hasPermission(context)) return false
        val wm = windowManager ?: return false
        main.post {
            main.removeCallbacks(hideRunnable)
            main.removeCallbacks(removeRunnable)
            banner.value = next
            themeSettings.value = settings
            anchor.value = spot.anchor
            val current = host
            if (current == null) {
                val newHost = OverlayViewHost(context)
                newHost.setContent {
                    PulseTheme(settings = themeSettings.value) {
                        val reduceMotion = remember { animationsOff() }
                        AnimatedVisibility(
                            visibleState = visible,
                            enter = if (reduceMotion) fadeIn(tween(0)) else slideInVertically(tween(ANIM_MS)) { -it } + fadeIn(tween(ANIM_MS)),
                            exit = if (reduceMotion) fadeOut(tween(0)) else slideOutVertically(tween(ANIM_MS)) { -it } + fadeOut(tween(ANIM_MS)),
                        ) {
                            // The window is the banner's widest; a narrower card sits on the placement's anchor edge
                            // (centred, or hugging the corner it was given), so every banner lands where it was placed.
                            val align = when (anchor.value) {
                                com.kei.pulse.model.BannerPlacement.Anchor.START -> Alignment.TopStart
                                com.kei.pulse.model.BannerPlacement.Anchor.CENTRE -> Alignment.TopCenter
                                com.kei.pulse.model.BannerPlacement.Anchor.END -> Alignment.TopEnd
                            }
                            Box(Modifier.fillMaxWidth(), contentAlignment = align) {
                                SwitchBannerCard(banner.value)
                            }
                        }
                    }
                }
                val lp = WindowManager.LayoutParams(
                    (MAX_WIDTH_DP * context.resources.displayMetrics.density).toInt(),
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = spot.x
                    y = spot.y
                }
                val attached = runCatching { wm.addView(newHost.composeView, lp) }
                if (attached.isFailure) {
                    newHost.onDestroyed()
                    com.kei.pulse.data.PulseLog.e(TAG, "banner attach failed: ${next.title}", attached.exceptionOrNull())
                    return@post
                }
                newHost.onResumed()
                host = newHost
            } else {
                (current.composeView.layoutParams as? WindowManager.LayoutParams)?.let { lp ->
                    if (lp.x != spot.x || lp.y != spot.y) {
                        lp.x = spot.x
                        lp.y = spot.y
                        runCatching { wm.updateViewLayout(current.composeView, lp) }
                    }
                }
            }
            visible.targetState = true
            main.postDelayed(hideRunnable, SHOW_MS)
            com.kei.pulse.data.PulseLog.d(TAG, "show \"${next.title}\" / \"${next.detail}\" at ${spot.x},${spot.y}")
        }
        return true
    }

    /** Take the banner down now (service stopping). */
    fun dismiss() {
        main.post {
            main.removeCallbacks(hideRunnable)
            main.removeCallbacks(removeRunnable)
            remove()
        }
    }

    private fun remove() {
        host?.let { h ->
            runCatching { windowManager?.removeView(h.composeView) }
            h.onDestroyed()
        }
        host = null
        visible.targetState = false
    }

    private fun animationsOff(): Boolean = runCatching {
        android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)

    companion object {
        private const val TAG = "PulseBanner"

        /**
         * The banner's widest (its card is 300 dp up to this) and its height: what placement keeps clear of the
         * overlay. 360, not 440: reserving 440 left no room beside a Detailed panel on the Retroid Pocket Nova's
         * 4:3 screen, so the banner dropped to mid-screen (2026-11-26); real banners are about 300 dp.
         */
        const val MAX_WIDTH_DP = 360
        const val HEIGHT_DP = 60

        /** How long a banner stays up. */
        const val SHOW_MS = 2_500L

        private const val ANIM_MS = 260
    }
}
