package com.kei.pulse.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.getSystemService
import com.kei.pulse.data.PulseLog
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.PerAppConfig
import com.kei.pulse.ui.theme.PulseTheme
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.roundToInt

/**
 * The Quick Access Bar overlay (EXPERIMENTAL). One overlay window with two states:
 *  - a small touchable HANDLE on the right edge (game keeps input), and
 *  - on tap, an EXPANDED right-docked panel that is FOCUSABLE so the controller's D-pad/A/B reach it
 *    (the game only loses input while it's open) with the game dimmed behind it.
 *
 * Reuses [OverlayViewHost]; all WindowManager ops are marshalled to the main thread (the watcher feeds it
 * from Dispatchers.IO). Width comes from the unit-tested [QuickAccess.widthPx].
 */
class QuickAccessOverlay(
    private val context: Context,
    /**
     * This DEVICE's AutoTDP fps-target options at construction — feeds the "Frame target" chips. NO
     * default: the grid is derived from the live panel ([PerAppConfig.fpsTargetsFor]), and any hardcoded
     * stand-in here would be a second, silently-wrong copy of a device fact. The grid can MOVE at runtime
     * (the Thor's vendor tile / dual-screen assistant switches its ceiling 120↔60), so the service keeps it
     * current through [updateFpsOptions].
     */
    initialFpsOptions: List<Int>,
) {

    private val windowManager = context.getSystemService<WindowManager>()
    private val main = Handler(Looper.getMainLooper())

    private val statsFlow = MutableStateFlow(OverlayStats())
    private val settingsFlow = MutableStateFlow(AppSettings())
    private val perAppFlow = MutableStateFlow<PerAppConfig?>(null)
    private val expandedFlow = MutableStateFlow(false)
    private val showHandleFlow = MutableStateFlow(true)
    // LIVE, not a constructor constant: 2026-11-15 on the Thor the bar froze the grid at first use (tile 120 →
    // 30/40/60/120); the dual-screen assistant then dropped the tile to 60, the user picked 40 and the engine —
    // which re-reads the ceiling — silently ran 30. A chip the engine can't honor must not be offered.
    private val fpsOptionsFlow = MutableStateFlow(initialFpsOptions)
    // Controller-nav intents from the window key listener → the panel's explicit cursor. Buffered so a key press
    // emits without a suspending collector (the panel subscribes while expanded).
    private val navIntents = MutableSharedFlow<QuickAccessNavIntent>(extraBufferCapacity = 32)

    private var host: OverlayViewHost? = null
    private var params: WindowManager.LayoutParams? = null
    private var actions: QuickAccessActions = QuickAccessActions { }
    // Edge guard for the attach-failure breadcrumb — show() is retried each tick while the bar should be up.
    private var attachFailureLogged = false
    // HAT-axis D-pad edge detection: these handhelds report the D-pad as ABS_HAT0X/Y (a MotionEvent axis),
    // NOT KEYCODE_DPAD — confirmed by getevent on the Odin (M7). The generic-motion listener translates the hat
    // to nav intents; these track the last quantized direction so a held press fires once and the centering
    // (0) event is ignored. Reset on each expand.
    private var lastHatX = 0
    private var lastHatY = 0
    // An expand requested before the window exists (the combo can fire ahead of the poll tick that calls
    // show()). Timestamped so a stale request can't pop the panel much later; honored by show().
    private var pendingExpandAtMs: Long? = null
    // The pending request's trigger, kept alongside the timestamp so the deferred open's breadcrumb
    // names the REAL source instead of lying with a placeholder.
    private var pendingExpandTrigger: String? = null

    @Volatile
    var isShowing = false
        private set

    /** Called (main thread) each time the bar opens. The service ends an overlay move then: see PerformanceOverlay.endMoving. */
    var onOpened: (() -> Unit)? = null

    fun update(stats: OverlayStats) { statsFlow.value = stats }
    fun updateSettings(settings: AppSettings) { settingsFlow.value = settings }
    /** The foreground game's per-app profile (null = none) — the Performance tab edits/reflects this. */
    fun updatePerApp(config: PerAppConfig?) { perAppFlow.value = config }
    /** Whether the floating handle is shown when collapsed (off = combo-only; window stays invisible). */
    fun updateShowHandle(show: Boolean) { showHandleFlow.value = show }
    /** The engine's current fps-target grid (same derivation as the session's snap); an empty grid is ignored. */
    fun updateFpsOptions(options: List<Int>) { if (options.isNotEmpty()) fpsOptionsFlow.value = options }

    /** Programmatic open/close/toggle — used by the controller-combo trigger. */
    fun open() = setExpanded(true, "combo")
    fun close(reason: String = "combo") = setExpanded(false, reason)
    fun toggle() = setExpanded(!expandedFlow.value, "combo")

    /** The panel is open over the game (not just its edge handle). */
    val isOpen: Boolean get() = expandedFlow.value

    fun show(settings: AppSettings, actions: QuickAccessActions) {
        this.actions = actions
        settingsFlow.value = settings
        main.post {
            if (host != null) return@post
            if (!hasPermission(context)) return@post
            val lp = newParams(expanded = false)
            val newHost = attachWindow(lp) ?: return@post
            host = newHost
            params = lp
            isShowing = true
            outranked = false
            // Honor a combo press that landed before the window existed (recent only — a stale request
            // must not pop the panel out of nowhere).
            val pending = pendingExpandAtMs
            val pendingTrigger = pendingExpandTrigger
            pendingExpandAtMs = null
            pendingExpandTrigger = null
            if (pending != null && System.currentTimeMillis() - pending <= PENDING_EXPAND_MAX_AGE_MS) {
                setExpanded(true, "${pendingTrigger ?: "combo"}-pending")
            }
        }
    }

    /**
     * Main thread. Builds the bar's window (content, controller listeners) and adds it with [lp]. Android stacks
     * same-type windows by the order they were added, so the new window sits above every PULSE window added before it.
     * Null when it could not attach.
     */
    private fun attachWindow(lp: WindowManager.LayoutParams): OverlayViewHost? {
        val wm = windowManager ?: return null
        val newHost = OverlayViewHost(context)
        newHost.setContent {
            // Collect (don't capture) the settings for the theme so a theme change reaches a shown bar.
            val themeSettings by settingsFlow.collectAsState()
            val fpsOptions by fpsOptionsFlow.collectAsState()
            PulseTheme(settings = themeSettings) {
                QuickAccessContent(
                    statsFlow = statsFlow,
                    settingsFlow = settingsFlow,
                    perAppFlow = perAppFlow,
                    expandedFlow = expandedFlow,
                    showHandleFlow = showHandleFlow,
                    navIntents = navIntents,
                    fpsOptions = fpsOptions,
                    onExpand = { setExpanded(true, "handle") },
                    onClose = { setExpanded(false, "close-button") },
                    onAction = { this.actions.dispatch(it) },
                )
            }
        }
        newHost.composeView.isFocusableInTouchMode = true
        // Controller nav: while expanded, translate D-pad / A / bumpers into nav intents at the VIEW level
        // (Compose's auto focus traversal is unreliable in a WindowManager overlay / touch mode) and consume
        // them so they don't leak to the game behind. B/back closes. While collapsed, pass everything through.
        newHost.composeView.setOnKeyListener { _, keyCode, event ->
            if (!expandedFlow.value) return@setOnKeyListener false
            val back = keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_BUTTON_B
            if (back) {
                if (event.action == KeyEvent.ACTION_UP) setExpanded(false, "b-button")
                return@setOnKeyListener true
            }
            val intent = navKeyIntent(keyCode) ?: return@setOnKeyListener false
            // LEFT/RIGHT fire on key-repeat too, so holding the D-pad keeps adjusting a slider/selector
            // (hold-to-adjust); the rest fire once per press for precise nav.
            val holdable = intent == QuickAccessNavIntent.LEFT || intent == QuickAccessNavIntent.RIGHT
            if (event.action == KeyEvent.ACTION_DOWN && (event.repeatCount == 0 || holdable)) navIntents.tryEmit(intent)
            true // consume DOWN and UP so a held button doesn't reach the game
        }
        // The D-pad arrives as a HAT-axis MotionEvent (ABS_HAT0X/Y) the key listener can't see (M7), so map it
        // here to the SAME nav intents. Edge-detected on the quantized hat value so each press fires once and
        // the centering event (back to 0) is ignored; only consume an event that actually moved the cursor.
        newHost.composeView.setOnGenericMotionListener listener@{ _, event ->
            if (!expandedFlow.value) return@listener false
            if (event.action != MotionEvent.ACTION_MOVE) return@listener false
            val x = event.getAxisValue(MotionEvent.AXIS_HAT_X).roundToInt().coerceIn(-1, 1)
            val y = event.getAxisValue(MotionEvent.AXIS_HAT_Y).roundToInt().coerceIn(-1, 1)
            var consumed = false
            if (x != lastHatX) {
                lastHatX = x
                when (x) {
                    -1 -> { navIntents.tryEmit(QuickAccessNavIntent.LEFT); consumed = true }
                    1 -> { navIntents.tryEmit(QuickAccessNavIntent.RIGHT); consumed = true }
                }
            }
            if (y != lastHatY) {
                lastHatY = y
                when (y) {
                    -1 -> { navIntents.tryEmit(QuickAccessNavIntent.UP); consumed = true }
                    1 -> { navIntents.tryEmit(QuickAccessNavIntent.DOWN); consumed = true }
                }
            }
            consumed
        }
        // Same silent-failure shape as the OSD: without this, a bar that never attached is
        // indistinguishable in a pulled log from a bar the user simply didn't open.
        val attach = runCatching { wm.addView(newHost.composeView, lp) }
        if (attach.isFailure) {
            newHost.onDestroyed()
            if (!attachFailureLogged) {
                attachFailureLogged = true
                PulseLog.e("PulseQA", "bar attach FAILED — handle not drawn", attach.exceptionOrNull())
            }
            return null
        }
        attachFailureLogged = false
        newHost.onResumed()
        return newHost
    }

    // Another PULSE window (the overlay, its move bar) was added after this one, so it sits ABOVE the bar: the Full
    // overlay, turned on from the open bar, drew over it undimmed (Thor, 2026-12-05). Main thread.
    private var outranked = false

    /**
     * Another PULSE window was just added above the bar. The bar comes back on top: at once if it is open, else when it
     * next opens (re-creating a closed bar for nothing would be wasted work on every game start).
     */
    fun outrankedBy() {
        main.post {
            if (host == null) return@post
            outranked = true
            if (expandedFlow.value) restack()
        }
    }

    /**
     * Main thread. Re-creates the bar's window on top of every other PULSE window. Nothing is lost: the panel is rebuilt
     * on every open anyway, its tab lives in [QuickAccessMemory], and everything else comes from the flows. The new
     * window is added before the old one goes, so no frame shows neither.
     */
    private fun restack() {
        if (!outranked) return
        val old = host ?: return
        val lp = params ?: return
        val copy = WindowManager.LayoutParams().apply { copyFrom(lp) }
        val fresh = attachWindow(copy) ?: return // keep the old window: covered beats gone
        outranked = false
        runCatching { windowManager?.removeView(old.composeView) }
        old.onDestroyed()
        host = fresh
        params = copy
        if (expandedFlow.value) {
            lastHatX = 0
            lastHatY = 0
            runCatching { fresh.composeView.requestFocus() }
        }
        PulseLog.i("PulseQA", "bar raised above a newer overlay window")
    }

    fun hide() {
        main.post {
            host?.let { h ->
                runCatching { windowManager?.removeView(h.composeView) }
                h.onDestroyed()
            }
            host = null
            params = null
            isShowing = false
            outranked = false
            if (expandedFlow.value) {
                PulseLog.i("PulseQA", "bar close reason=hidden")
            }
            expandedFlow.value = false
            pendingExpandAtMs = null
            pendingExpandTrigger = null
        }
    }

    private fun setExpanded(expanded: Boolean, trigger: String) {
        main.post {
            if (params == null) {
                // Window not created yet — the old silent return here made a fast combo press do NOTHING.
                // Record the intent; show() applies it as soon as the window exists.
                pendingExpandAtMs = if (expanded) System.currentTimeMillis() else null
                pendingExpandTrigger = if (expanded) trigger else null
                return@post
            }
            // One durable breadcrumb per REAL open/close transition (never per repeated request) — makes
            // "the bar didn't open / opened by itself" diagnosable from a pulled log.
            if (expandedFlow.value != expanded) {
                if (expanded) PulseLog.i("PulseQA", "bar open trigger=$trigger")
                else PulseLog.i("PulseQA", "bar close reason=$trigger")
                if (expanded) onOpened?.invoke()
            }
            // Opening: come back on top of any overlay window added since this one (it would cover the panel).
            if (expanded) restack()
            val lp = params ?: return@post
            expandedFlow.value = expanded
            applyGeometry(lp, expanded)
            runCatching { windowManager?.updateViewLayout(host?.composeView, lp) }
            // On expand the window becomes focusable; pull window focus to the view so the controller's D-pad
            // reaches the Compose focus system (the panel itself requests focus to its first control). On
            // collapse, hand focus back so the game gets its input.
            if (expanded) {
                lastHatX = 0; lastHatY = 0 // re-arm hat edge-detection so the first D-pad press registers
                runCatching { host?.composeView?.requestFocus() }
            } else {
                runCatching { host?.composeView?.clearFocus() }
            }
        }
    }

    /** Map a controller/D-pad keycode to a nav intent (bumpers switch tabs, D-pad moves, A activates). */
    private fun navKeyIntent(keyCode: Int): QuickAccessNavIntent? = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> QuickAccessNavIntent.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> QuickAccessNavIntent.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> QuickAccessNavIntent.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> QuickAccessNavIntent.RIGHT
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER -> QuickAccessNavIntent.ACTIVATE
        KeyEvent.KEYCODE_BUTTON_L1 -> QuickAccessNavIntent.TAB_PREV
        KeyEvent.KEYCODE_BUTTON_R1 -> QuickAccessNavIntent.TAB_NEXT
        else -> null
    }

    private fun newParams(expanded: Boolean) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        overlayType(),
        0,
        PixelFormat.TRANSLUCENT,
    ).also { applyGeometry(it, expanded) }

    private fun applyGeometry(lp: WindowManager.LayoutParams, expanded: Boolean) {
        val base = WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (expanded) {
            // Focusable (controller D-pad/A/B) + touchable; dim the game behind to focus the panel.
            lp.flags = base or WindowManager.LayoutParams.FLAG_DIM_BEHIND
            lp.dimAmount = 0.5f
            lp.gravity = Gravity.TOP or Gravity.END
            val screenW = windowManager?.maximumWindowMetrics?.bounds?.width() ?: 0
            lp.width = if (screenW > 0) {
                QuickAccess.widthPx(screenW, PANEL_FRACTION, panelMinPx(), panelMaxPx())
            } else {
                WindowManager.LayoutParams.WRAP_CONTENT
            }
            lp.height = WindowManager.LayoutParams.MATCH_PARENT
        } else {
            // Collapsed handle: only the handle is touchable; taps elsewhere pass to the game, which keeps focus.
            lp.flags = base or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            lp.dimAmount = 0f
            lp.gravity = Gravity.END or Gravity.CENTER_VERTICAL
            lp.width = WindowManager.LayoutParams.WRAP_CONTENT
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT
        }
    }

    private fun panelMinPx() = (PANEL_MIN_DP * context.resources.displayMetrics.density).toInt()
    private fun panelMaxPx() = (PANEL_MAX_DP * context.resources.displayMetrics.density).toInt()

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    companion object {
        const val PANEL_FRACTION = 0.37f
        const val PANEL_MIN_DP = 280
        const val PANEL_MAX_DP = 420
        private const val PENDING_EXPAND_MAX_AGE_MS = 3000L
        fun hasPermission(context: Context): Boolean = Settings.canDrawOverlays(context)
    }
}
