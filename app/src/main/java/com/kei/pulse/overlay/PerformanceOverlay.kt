package com.kei.pulse.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.core.content.getSystemService
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.OverlayPreset
import com.kei.pulse.ui.theme.PulseTheme
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Owns the floating OSD window. All WindowManager operations are marshalled to the main thread
 * (the watcher feeds it from Dispatchers.IO). Adding a TYPE_APPLICATION_OVERLAY window changes no
 * display config, so it's safe over translation-layer games (unlike the removed per-app render scale).
 */
class PerformanceOverlay(private val context: Context) {

    private val windowManager = context.getSystemService<WindowManager>()
    private val main = Handler(Looper.getMainLooper())

    private val statsFlow = MutableStateFlow(OverlayStats())
    private val configFlow = MutableStateFlow(OverlayConfig())

    private var host: OverlayViewHost? = null
    private var params: WindowManager.LayoutParams? = null

    @Volatile
    var isShowing = false
        private set

    // Rate-limits the attach-failure breadcrumb: show() is retried every poll tick while the OSD should be
    // visible, so an unlogged-edge guard is what keeps a persistent failure from flooding the log.
    private var attachFailureLogged = false

    private var themeSettings: AppSettings = AppSettings()
    private var onMoved: ((x: Int, y: Int) -> Unit)? = null
    private var onPresetCycled: ((OverlayPreset) -> Unit)? = null
    private var onLockToggled: ((locked: Boolean) -> Unit)? = null
    // Last floating-panel position (Detailed/Full). Held separately so it survives a trip through docked
    // Compact (which pins to 0,0) and is restored when the user cycles back to a floating layout.
    private var floatX = 0
    private var floatY = 0

    /** Push a fresh stats snapshot (thread-safe; collected by the overlay composition). */
    fun update(stats: OverlayStats) {
        statsFlow.value = stats
    }

    fun show(
        settings: AppSettings,
        config: OverlayConfig,
        onMoved: (x: Int, y: Int) -> Unit = { _, _ -> },
        onPresetCycled: (OverlayPreset) -> Unit = {},
        onLockToggled: (locked: Boolean) -> Unit = {},
    ) {
        themeSettings = settings
        configFlow.value = config
        floatX = settings.overlayPosX
        floatY = settings.overlayPosY
        this.onMoved = onMoved
        this.onPresetCycled = onPresetCycled
        this.onLockToggled = onLockToggled
        main.post {
            if (host != null) {
                reapply(config)
                return@post
            }
            if (!hasPermission(context)) return@post
            val wm = windowManager ?: return@post
            val newHost = OverlayViewHost(context)
            newHost.composeView.visibility = visibilityNow()
            val lp = newParams(config)
            newHost.setContent {
                PulseTheme(settings = themeSettings) {
                    OverlayContent(
                        statsFlow = statsFlow,
                        configFlow = configFlow,
                        onDrag = { dx, dy -> moveBy(dx, dy) },
                        onCyclePreset = { cyclePreset() },
                        onToggleLock = { toggleLock() },
                    )
                }
            }
            // A failed attach used to be COMPLETELY silent while the watcher's `PulseOsd show` breadcrumb —
            // logged off the DECISION, upstream of here — still said the OSD was shown. A log that asserts a
            // false success is worse than one that says nothing, so the failure is now recorded at the only
            // place that knows it happened.
            val attach = runCatching { wm.addView(newHost.composeView, lp) }
            if (attach.isFailure) {
                newHost.onDestroyed()
                if (!attachFailureLogged) {
                    attachFailureLogged = true
                    com.kei.pulse.data.PulseLog.e(
                        TAG,
                        "OSD attach FAILED — the overlay was decided-visible but never drew",
                        attach.exceptionOrNull(),
                    )
                }
                return@post
            }
            attachFailureLogged = false
            newHost.composeView.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                if (v.width > 0 && v.height > 0) drawnSize[configFlow.value.preset] = v.width to v.height
            }
            newHost.onResumed()
            host = newHost
            params = lp
            isShowing = true
        }
    }

    // The overlay's last drawn size per layout (px), so the switch banner can keep clear of it even in the moment
    // it is shown again, before it has been measured (a game starting shows both at once).
    private val drawnSize = java.util.concurrent.ConcurrentHashMap<OverlayPreset, Pair<Int, Int>>()

    /** The screen width in px the overlay lays out against. */
    fun screenWidthPx(): Int =
        windowManager?.maximumWindowMetrics?.bounds?.width() ?: context.resources.displayMetrics.widthPixels

    /**
     * Where the on-screen display is, or is about to be, for [settings] (px): its last drawn size, or an estimate
     * before it has ever drawn in this process. Null when the overlay is off. Used to keep the switch banner off it.
     */
    fun plannedBoxPx(settings: AppSettings): com.kei.pulse.model.BannerPlacement.Box? {
        if (!settings.overlayEnabled || !hasPermission(context)) return null
        val preset = settings.overlayPreset
        val density = context.resources.displayMetrics.density
        val scale = com.kei.pulse.model.OverlayScale.of(settings, preset) / 100f
        val (w, h) = drawnSize[preset] ?: when (preset) {
            OverlayPreset.COMPACT -> 0 to (ESTIMATE_COMPACT_DP * density).toInt()
            OverlayPreset.DETAILED -> (ESTIMATE_DETAILED_W_DP * scale * density).toInt() to (ESTIMATE_DETAILED_H_DP * scale * density).toInt()
            OverlayPreset.FULL -> (ESTIMATE_FULL_W_DP * scale * density).toInt() to (ESTIMATE_FULL_H_DP * scale * density).toInt()
        }
        val screenW = screenWidthPx()
        if (preset == OverlayPreset.COMPACT) return com.kei.pulse.model.BannerPlacement.Box(0, 0, screenW, h)
        val x = settings.overlayPosX.coerceIn(0, (screenW - 1).coerceAtLeast(0))
        val y = settings.overlayPosY.coerceAtLeast(0)
        // The panel's VISIBLE card: its window has a 6 dp margin (scaled with the layout size) around the card, and
        // the banner lines up with what the user sees (a banner level with the window's top sat 6 dp too high).
        val inset = (PANEL_MARGIN_DP * scale * density).toInt()
        return com.kei.pulse.model.BannerPlacement.Box(x + inset, y + inset, x + w - inset, y + h - inset)
    }

    // Out of sight for the moment (see [setCovered]). Main thread only.
    private var covered = false

    /**
     * Out of sight while PULSE's tile panel is open over the game: its numbers are the panel's own then, and it sat on
     * the panel's corner. The window itself stays, so nothing it averages starts over and it comes back as it was.
     */
    fun setCovered(covered: Boolean) {
        main.post {
            this.covered = covered
            host?.composeView?.visibility = visibilityNow()
        }
    }

    private fun visibilityNow(): Int = if (covered) View.INVISIBLE else View.VISIBLE

    fun hide() {
        main.post {
            host?.let { h ->
                runCatching { windowManager?.removeView(h.composeView) }
                h.onDestroyed()
            }
            host = null
            params = null
            isShowing = false
        }
    }

    fun setConfig(config: OverlayConfig) {
        configFlow.value = config
        main.post { reapply(config) }
    }

    fun toggleLock() {
        val locked = !configFlow.value.locked
        setConfig(configFlow.value.copy(locked = locked))
        // Tell the owner so its lock state (and notification text) tracks the in-overlay button —
        // otherwise the service's copy goes stale and the next config push reverts the user's tap.
        onLockToggled?.invoke(locked)
    }

    private fun cyclePreset() {
        val next = when (configFlow.value.preset) {
            OverlayPreset.COMPACT -> OverlayPreset.DETAILED
            OverlayPreset.DETAILED -> OverlayPreset.FULL
            OverlayPreset.FULL -> OverlayPreset.COMPACT
        }
        setConfig(configFlow.value.copy(preset = next))
        onPresetCycled?.invoke(next)
    }

    private fun moveBy(dx: Float, dy: Float) {
        main.post {
            // The docked Compact bar is pinned full-width to the top — not draggable.
            if (isDocked(configFlow.value)) return@post
            val lp = params ?: return@post
            // Clamp to the screen so the HUD can't be dragged fully off-edge (and that off-screen
            // X/Y then persisted, stranding it invisible with no reset). FLAG_LAYOUT_NO_LIMITS means
            // nothing else bounds it. View is measured by now (added + shown), so width/height are valid.
            val bounds = windowManager?.maximumWindowMetrics?.bounds
            val view = host?.composeView
            val maxX = bounds?.let { (it.width() - (view?.width ?: 0)).coerceAtLeast(0) }
            val maxY = bounds?.let { (it.height() - (view?.height ?: 0)).coerceAtLeast(0) }
            lp.x = (lp.x + dx.toInt()).coerceAtLeast(0).let { x -> maxX?.let { x.coerceAtMost(it) } ?: x }
            lp.y = (lp.y + dy.toInt()).coerceAtLeast(0).let { y -> maxY?.let { y.coerceAtMost(it) } ?: y }
            floatX = lp.x
            floatY = lp.y
            runCatching { windowManager?.updateViewLayout(host?.composeView, lp) }
            onMoved?.invoke(lp.x, lp.y)
        }
    }

    private fun isDocked(config: OverlayConfig) = config.preset == OverlayPreset.COMPACT

    /** Re-apply geometry + flags to the live window (preset change, lock toggle, or re-show). */
    private fun reapply(config: OverlayConfig) {
        val lp = params ?: return
        applyGeometry(lp, config)
        runCatching { windowManager?.updateViewLayout(host?.composeView, lp) }
    }

    private fun newParams(config: OverlayConfig) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        overlayType(),
        flagsFor(config.locked),
        PixelFormat.TRANSLUCENT,
    ).also { applyGeometry(it, config) }

    /**
     * Docked Compact = a full-width strip pinned to the very top of the screen (a system-bar style HUD).
     * Detailed/Full = a wrap-content floating panel at the saved [floatX]/[floatY], clamped on-screen.
     */
    private fun applyGeometry(lp: WindowManager.LayoutParams, config: OverlayConfig) {
        lp.flags = flagsFor(config.locked)
        if (isDocked(config)) {
            lp.width = WindowManager.LayoutParams.MATCH_PARENT
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT
            lp.gravity = Gravity.TOP
            lp.x = 0
            lp.y = 0
        } else {
            lp.width = WindowManager.LayoutParams.WRAP_CONTENT
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT
            lp.gravity = Gravity.TOP or Gravity.START
            val bounds = windowManager?.maximumWindowMetrics?.bounds
            lp.x = if (bounds != null) floatX.coerceIn(0, (bounds.width() - 1).coerceAtLeast(0)) else floatX.coerceAtLeast(0)
            lp.y = if (bounds != null) floatY.coerceIn(0, (bounds.height() - 1).coerceAtLeast(0)) else floatY.coerceAtLeast(0)
        }
    }

    private fun flagsFor(locked: Boolean): Int {
        val base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        // Locked = fully tap-through (never steals game input). Unlocked = only the overlay is
        // touchable for drag/controls; touches elsewhere still pass through to the game.
        return if (locked) {
            base or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            base or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        }
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    companion object {
        private const val TAG = "PulseOverlay"

        fun hasPermission(context: Context): Boolean = Settings.canDrawOverlays(context)

        // Size estimates (dp, at 100 %) for [plannedBoxPx] before a layout has drawn; measured from the renders.
        // The margin FloatingPanel draws around the Detailed / Full card (OverlayContent), at 100 %.
        private const val PANEL_MARGIN_DP = 6

        private const val ESTIMATE_COMPACT_DP = 48
        private const val ESTIMATE_DETAILED_W_DP = 270
        private const val ESTIMATE_DETAILED_H_DP = 230
        private const val ESTIMATE_FULL_W_DP = 300
        private const val ESTIMATE_FULL_H_DP = 370
    }
}
