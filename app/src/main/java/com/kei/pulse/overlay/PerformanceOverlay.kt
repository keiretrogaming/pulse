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
import android.view.View
import android.view.WindowManager
import androidx.core.content.getSystemService
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.OverlayAnchor
import com.kei.pulse.model.OverlayPlacement
import com.kei.pulse.model.OverlayPreset
import com.kei.pulse.ui.theme.PulseTheme
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Owns the floating OSD window. All WindowManager operations are marshalled to the main thread
 * (the watcher feeds it from Dispatchers.IO). Adding a TYPE_APPLICATION_OVERLAY window changes no
 * display config, so it's safe over translation-layer games (unlike the removed per-app render scale).
 *
 * Every layout wraps its content and sits at its group's place ([OverlayPlacement]: a picked spot or where it was
 * dragged). While unlocked it is being MOVED: it can be dragged, and a second small window (the move bar) takes the
 * controller so the D-pad nudges it and A / B lock it again. Locked, the overlay is fully tap-through and never focusable.
 */
class PerformanceOverlay(private val context: Context) {

    private val windowManager = context.getSystemService<WindowManager>()
    private val main = Handler(Looper.getMainLooper())

    private val statsFlow = MutableStateFlow(OverlayStats())
    private val configFlow = MutableStateFlow(OverlayConfig())

    private var host: OverlayViewHost? = null
    // The window's root (wraps host's ComposeView so the window gets the width it needs: see WrapWideRoot).
    private var hostRoot: WrapWideRoot? = null
    private var params: WindowManager.LayoutParams? = null

    @Volatile
    var isShowing = false
        private set

    // Rate-limits the attach-failure breadcrumb: show() is retried every poll tick while the OSD should be
    // visible, so an unlogged-edge guard is what keeps a persistent failure from flooding the log.
    private var attachFailureLogged = false

    private var themeSettings: AppSettings = AppSettings()
    private var onPlaced: ((OverlayPlacement.Group, OverlayPlacement.Spot) -> Unit)? = null
    private var onLockToggled: ((locked: Boolean) -> Unit)? = null

    /**
     * Called (main thread) after this adds a window (the overlay or its move bar). Android stacks same-type windows by the
     * order they were added, so the new one sits above the Quick Access bar; the service tells the bar to come back on top.
     */
    var onWindowAdded: (() -> Unit)? = null

    // Where each layout group sits right now (main thread). Held here, not read from the config, so a drag is never pulled
    // back by a config pushed before it was saved (see OverlayPlacement.adopt).
    private val spots = HashMap<OverlayPlacement.Group, OverlayPlacement.Spot>()
    private var lastPushedSpots: Map<OverlayPlacement.Group, OverlayPlacement.Spot> = emptyMap()

    // The move bar (only while unlocked) and its controller state. Main thread.
    private var moveHost: OverlayViewHost? = null
    private var moveRoot: WrapWideRoot? = null
    private var moveParams: WindowManager.LayoutParams? = null
    private var hatX = 0
    private var hatY = 0
    private val keysDown = HashSet<Int>()

    /** Push a fresh stats snapshot (thread-safe; collected by the overlay composition). */
    fun update(stats: OverlayStats) {
        statsFlow.value = stats
    }

    fun show(
        settings: AppSettings,
        config: OverlayConfig,
        onPlaced: (OverlayPlacement.Group, OverlayPlacement.Spot) -> Unit = { _, _ -> },
        onLockToggled: (locked: Boolean) -> Unit = {},
    ) {
        themeSettings = settings
        configFlow.value = config
        this.onPlaced = onPlaced
        this.onLockToggled = onLockToggled
        main.post {
            // A fresh show takes the saved places as they are.
            spots[OverlayPlacement.Group.COMPACT] = config.compactSpot
            spots[OverlayPlacement.Group.PANEL] = config.panelSpot
            lastPushedSpots = mapOf(
                OverlayPlacement.Group.COMPACT to config.compactSpot,
                OverlayPlacement.Group.PANEL to config.panelSpot,
            )
            if (host != null) {
                reapply(config)
                return@post
            }
            if (!hasPermission(context)) return@post
            val wm = windowManager ?: return@post
            val newHost = OverlayViewHost(context)
            val root = wideRoot(newHost)
            root.visibility = visibilityNow()
            val lp = newParams(config)
            newHost.setContent {
                PulseTheme(settings = themeSettings) {
                    OverlayContent(statsFlow = statsFlow, configFlow = configFlow)
                }
            }
            // A failed attach used to be COMPLETELY silent while the watcher's `PulseOsd show` breadcrumb —
            // logged off the DECISION, upstream of here — still said the OSD was shown. A log that asserts a
            // false success is worse than one that says nothing, so the failure is now recorded at the only
            // place that knows it happened.
            val attach = runCatching { wm.addView(root, lp) }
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
            root.onTouch = { action, x, y -> onDragTouch(action, x, y) }
            root.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                if (v.width > 0 && v.height > 0) drawnSize[configFlow.value.preset] = v.width to v.height
                positionMoveBar()
            }
            newHost.onResumed()
            host = newHost
            hostRoot = root
            params = lp
            isShowing = true
            syncMoveBar(configFlow.value)
            onWindowAdded?.invoke()
        }
    }

    // The overlay's last drawn size per layout (px), so the switch banner can keep clear of it even in the moment
    // it is shown again, before it has been measured (a game starting shows both at once).
    private val drawnSize = java.util.concurrent.ConcurrentHashMap<OverlayPreset, Pair<Int, Int>>()

    /** The screen width in px the overlay lays out against. */
    fun screenWidthPx(): Int =
        windowManager?.maximumWindowMetrics?.bounds?.width() ?: context.resources.displayMetrics.widthPixels

    private fun screenHeightPx(): Int =
        windowManager?.maximumWindowMetrics?.bounds?.height() ?: context.resources.displayMetrics.heightPixels

    /** A window root around [h]'s ComposeView that lets the window be as wide as its content (see [WrapWideRoot]). */
    private fun wideRoot(h: OverlayViewHost): WrapWideRoot = WrapWideRoot(context) { screenWidthPx() }.apply {
        // Compose looks for its lifecycle from the window's ROOT view, so the owners go here too.
        setViewTreeLifecycleOwner(h)
        setViewTreeViewModelStoreOwner(h)
        setViewTreeSavedStateRegistryOwner(h)
        addView(
            h.composeView,
            android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
    }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).roundToInt()

    private fun edgeMarginPx(): Int = dp(EDGE_MARGIN_DP)

    /**
     * Where the on-screen display is, or is about to be, for [settings] (px): its last drawn size, or an estimate
     * before it has ever drawn in this process. Null when the overlay is off. Used to keep the switch banner off it.
     */
    fun plannedBoxPx(settings: AppSettings): com.kei.pulse.model.BannerPlacement.Box? {
        if (!settings.overlayEnabled || !hasPermission(context)) return null
        val preset = settings.overlayPreset
        val density = context.resources.displayMetrics.density
        val scale = com.kei.pulse.model.OverlayScale.of(settings, preset) / 100f
        val screenW = screenWidthPx()
        val screenH = screenHeightPx()
        val spot = OverlayPlacement.of(settings, preset)
        val drawn = drawnSize[preset]
        // Compact at the top centre before it has drawn: the whole top strip, as before it could move.
        if (preset == OverlayPreset.COMPACT && drawn == null && spot.anchor == OverlayAnchor.TOP) {
            return com.kei.pulse.model.BannerPlacement.Box(0, 0, screenW, (ESTIMATE_COMPACT_DP * scale * density).toInt())
        }
        val (w, h) = drawn ?: when (preset) {
            OverlayPreset.COMPACT -> (ESTIMATE_COMPACT_W_DP * scale * density).toInt() to (ESTIMATE_COMPACT_DP * scale * density).toInt()
            OverlayPreset.DETAILED -> (ESTIMATE_DETAILED_W_DP * scale * density).toInt() to (ESTIMATE_DETAILED_H_DP * scale * density).toInt()
            OverlayPreset.FULL -> (ESTIMATE_FULL_W_DP * scale * density).toInt() to (ESTIMATE_FULL_H_DP * scale * density).toInt()
        }
        val (x, y) = OverlayPlacement.topLeft(spot, w, h, screenW, screenH, edgeMarginPx())
        // The VISIBLE card: every layout's window has a 6 dp room (scaled with the layout size) around it, and the
        // banner lines up with what the user sees (a banner level with the window's top sat 6 dp too high).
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
            hostRoot?.visibility = visibilityNow()
            moveRoot?.visibility = visibilityNow()
        }
    }

    private fun visibilityNow(): Int = if (covered) View.INVISIBLE else View.VISIBLE

    fun hide() {
        main.post {
            removeMoveBar()
            hostRoot?.let { r -> runCatching { windowManager?.removeView(r) } }
            host?.onDestroyed()
            host = null
            hostRoot = null
            params = null
            isShowing = false
        }
    }

    /** A config from the saved settings (layout, size, opacity, items, places) or the service's lock state. */
    fun setConfig(config: OverlayConfig) {
        configFlow.value = config
        main.post {
            for (group in OverlayPlacement.Group.entries) {
                val incoming = config.spotOf(group)
                val current = spots[group] ?: incoming
                spots[group] = OverlayPlacement.adopt(current, lastPushedSpots[group], incoming)
            }
            lastPushedSpots = OverlayPlacement.Group.entries.associateWith { config.spotOf(it) }
            reapply(config)
        }
    }

    /** The overlay's own change (lock, layout): never touches the places. */
    private fun setOwnConfig(config: OverlayConfig) {
        configFlow.value = config
        main.post { reapply(config) }
    }

    fun toggleLock() {
        val locked = !configFlow.value.locked
        setOwnConfig(configFlow.value.copy(locked = locked))
        // Tell the owner so its lock state (and notification text) tracks the in-overlay button —
        // otherwise the service's copy goes stale and the next config push reverts the user's tap.
        onLockToggled?.invoke(locked)
    }

    /**
     * End moving from outside (the Quick Access bar opening): its window sits below the move bar, so while the move
     * bar was up it kept the controller and the D-pad still moved the overlay instead of the menu (user, Portal).
     */
    fun endMoving() {
        main.post { lock() }
    }

    /** Done moving (A, B, the Done button, or the idle timeout). */
    private fun lock() {
        if (!configFlow.value.locked) toggleLock()
    }

    /** The current layout's group back to its default spot (Compact top centre, a panel top-left). */
    private fun resetPosition() {
        val group = OverlayPlacement.groupOf(configFlow.value.preset)
        val spot = OverlayPlacement.Spot(OverlayPlacement.defaultAnchor(group))
        spots[group] = spot
        reapply(configFlow.value)
        onPlaced?.invoke(group, spot)
    }

    /** Main thread. Moves the overlay by ([dx], [dy]) px (the D-pad); a picked spot becomes a dragged one where it is. */
    private fun moveByNow(dx: Float, dy: Float) {
        val (x0, y0) = currentTopLeft() ?: return
        placeAt(x0 + dx.roundToInt(), y0 + dy.roundToInt())
    }

    /** Main thread. The overlay's top-left on screen now (px), or null when it is not showing. */
    private fun currentTopLeft(): Pair<Int, Int>? {
        val view = hostRoot ?: return null
        val group = OverlayPlacement.groupOf(configFlow.value.preset)
        val current = spots[group] ?: configFlow.value.spotOf(group)
        return OverlayPlacement.topLeft(current, view.width, view.height, screenWidthPx(), screenHeightPx(), edgeMarginPx())
    }

    /** Main thread. Puts the overlay's top-left at ([x], [y]) on screen as a dragged place, kept fully on screen. */
    private fun placeAt(x: Int, y: Int) {
        val lp = params ?: return
        val view = hostRoot ?: return
        val group = OverlayPlacement.groupOf(configFlow.value.preset)
        // Clamped to the screen so the overlay can't be dragged fully off-edge (and that off-screen X/Y then saved,
        // stranding it invisible). FLAG_LAYOUT_NO_LIMITS means nothing else bounds it.
        val (cx, cy) = OverlayPlacement.clamp(x, y, view.width, view.height, screenWidthPx(), screenHeightPx())
        val spot = OverlayPlacement.Spot(OverlayAnchor.CUSTOM, cx, cy)
        if (spots[group] == spot) return
        spots[group] = spot
        applyGeometry(lp, configFlow.value)
        runCatching { windowManager?.updateViewLayout(view, lp) }
        onPlaced?.invoke(group, spot)
        positionMoveBar()
        rearmIdleLock()
    }

    // A finger drag, in SCREEN coordinates: where it went down and where the overlay was then. Main thread.
    private var dragDownX = 0f
    private var dragDownY = 0f
    private var dragStart: Pair<Int, Int>? = null
    private var dragging = false

    /**
     * Touches on the unlocked overlay (a locked one gets none: it is not touchable). The overlay follows the finger by
     * the distance it moved on SCREEN since it went down, so moving the window can't feed back into the drag (the jitter
     * of a drag measured inside the window). A touch that never moves past the touch slop moves nothing, so a tap can't
     * turn a picked spot into a dragged one.
     */
    private fun onDragTouch(action: Int, rawX: Float, rawY: Float) {
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                dragDownX = rawX
                dragDownY = rawY
                dragStart = currentTopLeft()
                dragging = false
                rearmIdleLock()
            }
            MotionEvent.ACTION_MOVE -> {
                val start = dragStart ?: return
                val dx = rawX - dragDownX
                val dy = rawY - dragDownY
                if (!dragging && abs(dx) < touchSlop && abs(dy) < touchSlop) return
                dragging = true
                placeAt(start.first + dx.roundToInt(), start.second + dy.roundToInt())
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragStart = null
                dragging = false
            }
        }
    }

    private val touchSlop by lazy { android.view.ViewConfiguration.get(context).scaledTouchSlop }

    /** Re-apply geometry + flags to the live window (preset change, lock toggle, a new place, or re-show). */
    private fun reapply(config: OverlayConfig) {
        val lp = params ?: return
        applyGeometry(lp, config)
        runCatching { windowManager?.updateViewLayout(hostRoot, lp) }
        syncMoveBar(config)
        positionMoveBar()
    }

    private fun newParams(config: OverlayConfig) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        overlayType(),
        flagsFor(config.locked),
        PixelFormat.TRANSLUCENT,
    ).also { applyGeometry(it, config) }

    /** Every layout wraps its content at its group's place: a picked spot from its own edges, a dragged one top-left. */
    private fun applyGeometry(lp: WindowManager.LayoutParams, config: OverlayConfig) {
        lp.flags = flagsFor(config.locked)
        lp.width = WindowManager.LayoutParams.WRAP_CONTENT
        lp.height = WindowManager.LayoutParams.WRAP_CONTENT
        val group = OverlayPlacement.groupOf(config.preset)
        val spot = spots[group] ?: config.spotOf(group)
        val g = OverlayPlacement.gravity(spot, edgeMarginPx())
        lp.gravity = when (g.v) {
            OverlayPlacement.V.TOP -> Gravity.TOP
            OverlayPlacement.V.BOTTOM -> Gravity.BOTTOM
        } or when (g.h) {
            OverlayPlacement.H.START -> Gravity.START
            OverlayPlacement.H.CENTER -> Gravity.CENTER_HORIZONTAL
            OverlayPlacement.H.END -> Gravity.END
        }
        if (spot.anchor == OverlayAnchor.CUSTOM) {
            // Its size is unknown before the first draw: kept on screen by its corner, as before.
            lp.x = g.x.coerceIn(0, (screenWidthPx() - 1).coerceAtLeast(0))
            lp.y = g.y.coerceIn(0, (screenHeightPx() - 1).coerceAtLeast(0))
        } else {
            lp.x = g.x
            lp.y = g.y
        }
    }

    private fun flagsFor(locked: Boolean): Int {
        val base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        // Locked = fully tap-through (never steals game input). Unlocked = only the overlay is
        // touchable for drag; touches elsewhere still pass through to the game.
        return if (locked) {
            base or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            base or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        }
    }

    // ── The move bar ─────────────────────────────────────────────────────────────────────────────────────────

    private val idleLock = Runnable {
        if (moveHost != null) {
            com.kei.pulse.data.PulseLog.i(TAG, "move: locked after ${IDLE_LOCK_MS / 1000} s without input")
            lock()
        }
    }

    private fun rearmIdleLock() {
        main.removeCallbacks(idleLock)
        if (moveHost != null) main.postDelayed(idleLock, IDLE_LOCK_MS)
    }

    /** Main thread. The bar is up exactly while the overlay is shown and unlocked. */
    private fun syncMoveBar(config: OverlayConfig) {
        val want = !config.locked && host != null
        if (want && moveHost == null) addMoveBar() else if (!want && moveHost != null) removeMoveBar()
    }

    private fun addMoveBar() {
        val wm = windowManager ?: return
        val bar = OverlayViewHost(context)
        val root = wideRoot(bar)
        root.visibility = visibilityNow()
        bar.setContent {
            PulseTheme(settings = themeSettings) {
                OverlayMoveBar(
                    onReset = { main.post { resetPosition(); rearmIdleLock() } },
                    onDone = { main.post { lock() } },
                )
            }
        }
        bar.composeView.isFocusableInTouchMode = true
        bar.composeView.setOnKeyListener { _, keyCode, event -> onMoveKey(keyCode, event) }
        bar.composeView.setOnGenericMotionListener { _, event -> onMoveHat(event) }
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> positionMoveBar() }
        // Focusable (it takes the controller while moving) but NOT touch-modal: a touch outside it still reaches the
        // overlay (to drag it) or the game.
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(MOVE_BAR_GAP_DP)
        }
        val attach = runCatching { wm.addView(root, lp) }
        if (attach.isFailure) {
            bar.onDestroyed()
            com.kei.pulse.data.PulseLog.e(TAG, "move bar attach FAILED — locking the overlay again", attach.exceptionOrNull())
            lock()
            return
        }
        bar.onResumed()
        moveHost = bar
        moveRoot = root
        moveParams = lp
        onWindowAdded?.invoke()
        hatX = 0
        hatY = 0
        keysDown.clear()
        runCatching { bar.composeView.requestFocus() }
        com.kei.pulse.data.PulseLog.i(TAG, "move: started (${configFlow.value.preset})")
        positionMoveBar()
        rearmIdleLock()
    }

    private fun removeMoveBar() {
        main.removeCallbacks(idleLock)
        main.removeCallbacks(hatRepeat)
        hatX = 0
        hatY = 0
        keysDown.clear()
        val bar = moveHost ?: return
        runCatching { bar.composeView.clearFocus() }
        moveRoot?.let { r -> runCatching { windowManager?.removeView(r) } }
        bar.onDestroyed()
        moveHost = null
        moveRoot = null
        moveParams = null
        val group = OverlayPlacement.groupOf(configFlow.value.preset)
        com.kei.pulse.data.PulseLog.i(TAG, "move: done (${configFlow.value.preset} at ${spots[group]})")
    }

    /** Main thread. The bar sits just below the overlay, or just above it when the overlay is in the lower half. */
    private fun positionMoveBar() {
        val bar = moveRoot ?: return
        val lp = moveParams ?: return
        val view = hostRoot ?: return
        val group = OverlayPlacement.groupOf(configFlow.value.preset)
        val spot = spots[group] ?: return
        val screenW = screenWidthPx()
        val screenH = screenHeightPx()
        val (x, y) = OverlayPlacement.topLeft(spot, view.width, view.height, screenW, screenH, edgeMarginPx())
        val below = y + view.height / 2 < screenH / 2
        val gap = dp(MOVE_BAR_GAP_DP)
        val gravity = (if (below) Gravity.TOP else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL
        val newY = if (below) y + view.height + gap else screenH - y + gap
        // Centred under the overlay, kept on screen once the bar's width is known.
        val half = ((screenW - bar.width) / 2).coerceAtLeast(0)
        val newX = (x + view.width / 2 - screenW / 2).coerceIn(-half, half)
        if (lp.gravity == gravity && lp.x == newX && lp.y == newY) return
        lp.gravity = gravity
        lp.x = newX
        lp.y = newY
        runCatching { windowManager?.updateViewLayout(bar, lp) }
    }

    private fun nudge(dxDp: Int, dyDp: Int) = moveByNow(dp(dxDp).toFloat(), dp(dyDp).toFloat())

    private val hatRepeat = object : Runnable {
        override fun run() {
            if (moveHost == null || (hatX == 0 && hatY == 0)) return
            nudge(hatX * NUDGE_DP, hatY * NUDGE_DP)
            main.postDelayed(this, HAT_REPEAT_MS)
        }
    }

    /**
     * The controller while moving: D-pad nudges (held = keeps moving), A / B / Back finish, X resets. A button acts on its release, and only if this window saw it pressed: the A that chose "Move overlay"
     * in the Quick Access bar is released here, and must not end the move it just started.
     */
    private fun onMoveKey(keyCode: Int, event: KeyEvent): Boolean {
        val nudgeBy = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> 0 to -NUDGE_DP
            KeyEvent.KEYCODE_DPAD_DOWN -> 0 to NUDGE_DP
            KeyEvent.KEYCODE_DPAD_LEFT -> -NUDGE_DP to 0
            KeyEvent.KEYCODE_DPAD_RIGHT -> NUDGE_DP to 0
            else -> null
        }
        if (nudgeBy != null) {
            if (event.action == KeyEvent.ACTION_DOWN) nudge(nudgeBy.first, nudgeBy.second)
            return true
        }
        val handled = keyCode in DONE_KEYS || keyCode == KeyEvent.KEYCODE_BUTTON_X
        if (!handled) return false
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) keysDown += keyCode
            KeyEvent.ACTION_UP -> if (keysDown.remove(keyCode)) {
                if (keyCode == KeyEvent.KEYCODE_BUTTON_X) {
                    resetPosition()
                    rearmIdleLock()
                } else {
                    lock()
                }
            }
        }
        return true
    }

    /** These handhelds send the D-pad as a HAT axis (not key codes): edge-detected, repeating while held. */
    private fun onMoveHat(event: MotionEvent): Boolean {
        if (event.action != MotionEvent.ACTION_MOVE) return false
        val x = event.getAxisValue(MotionEvent.AXIS_HAT_X).roundToInt().coerceIn(-1, 1)
        val y = event.getAxisValue(MotionEvent.AXIS_HAT_Y).roundToInt().coerceIn(-1, 1)
        if (x == hatX && y == hatY) return true
        hatX = x
        hatY = y
        main.removeCallbacks(hatRepeat)
        if (x != 0 || y != 0) {
            nudge(x * NUDGE_DP, y * NUDGE_DP)
            main.postDelayed(hatRepeat, HAT_REPEAT_DELAY_MS)
        }
        return true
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
        // The room every layout draws around its card (OverlayContent), at 100 %.
        private const val PANEL_MARGIN_DP = 6

        private const val ESTIMATE_COMPACT_DP = 48
        private const val ESTIMATE_COMPACT_W_DP = 600
        private const val ESTIMATE_DETAILED_W_DP = 270
        private const val ESTIMATE_DETAILED_H_DP = 230
        private const val ESTIMATE_FULL_W_DP = 300
        private const val ESTIMATE_FULL_H_DP = 370

        /** A corner spot's distance from the side edge (the window's own room adds 6 dp more). */
        private const val EDGE_MARGIN_DP = 10

        /** One D-pad step while moving, and how fast a held D-pad keeps moving it. */
        private const val NUDGE_DP = 8
        private const val HAT_REPEAT_DELAY_MS = 350L
        private const val HAT_REPEAT_MS = 60L

        /** The move bar's gap from the overlay. */
        private const val MOVE_BAR_GAP_DP = 10

        /** Moving ends by itself after this long without input, so the game never stays without its controller. */
        private const val IDLE_LOCK_MS = 60_000L

        private val DONE_KEYS = setOf(
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE,
        )
    }
}
