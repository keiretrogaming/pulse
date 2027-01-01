package com.kei.pulse.ui.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.OverlayElement
import com.kei.pulse.model.OverlayPreset
import com.kei.pulse.model.OverlayScale
import com.kei.pulse.model.PowerTier
import com.kei.pulse.model.PulseThemeId
import com.kei.pulse.overlay.OverlayBody
import com.kei.pulse.overlay.OverlayConfig
import com.kei.pulse.overlay.QuickAccessNavIntent
import com.kei.pulse.ui.theme.PulseTheme
import com.kei.pulse.ui.v2.SettingsCategory
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * No label may be cut off at the real handheld size (832 × 468 dp, the Odin 3 and Portal; the Quick Access bar
 * at the width the overlay really gives it, and at its minimum). A text "doesn't fit" when its layout overflowed:
 * broken past its line limit ("QUIC" for QUICK ACCESS, "Efficie" for Efficient), or ellipsized.
 *
 * Runs in the normal suite (not only with -Ppulse.shots=1): the shots at 1280 × 720 dp never saw the device size,
 * and that is how clipped labels reached the Odin.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = ShotScreens.DEVICE_QUALIFIERS)
class TextFitTest {
    @get:Rule val rule = createComposeRule()

    /** Every text on screen that is cut off (see [isCutOff]). */
    private fun ComposeContentTestRule.clippedTexts(): List<String> =
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = true)
            .mapNotNull { node ->
                val results = mutableListOf<TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
                results.firstOrNull()?.takeIf { isCutOff(it) }?.layoutInput?.text?.text
            }
            .distinct()

    /** The layout of every text on screen. */
    private fun ComposeContentTestRule.textLayouts(): List<TextLayoutResult> =
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = true)
            .mapNotNull { node ->
                val results = mutableListOf<TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
                results.firstOrNull()
            }

    /**
     * Cut off = lines dropped past the line limit ("QUIC" for QUICK ACCESS), an ellipsis, or a word broken in the
     * middle to wrap ("Efficie" / "nt"). `didOverflowWidth` is NOT used: Compose lays text out at the full
     * available width and then sizes the box to the text, so that flag is set on almost every label.
     */
    private fun isCutOff(r: TextLayoutResult): Boolean {
        if (r.didOverflowHeight) return true
        if (r.lineCount > 0 && r.isLineEllipsized(r.lineCount - 1)) return true
        val text = r.layoutInput.text.text
        for (line in 0 until r.lineCount - 1) {
            val end = r.getLineEnd(line)
            if (end in 1 until text.length && text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit()) return true
        }
        return false
    }

    /**
     * Detailed overlay: the avg / low stats beside the big fps number must end at least [TRACE_GAP] before the
     * fps trace. On the Thor (Cyberpunk, 2026-11-25) "low 54" ran straight into the trace: the line had been
     * shrunk to fit its column, so nothing counted as cut off. Measured where the GLYPHS end (node position +
     * the line's right edge), which also catches a value spilling past its own box.
     */
    private fun ComposeContentTestRule.fpsStatsTouchingTrace(): List<String> {
        val trace = onAllNodesWithTag("osd-fps-trace", useUnmergedTree = true).fetchSemanticsNodes()
        if (trace.isEmpty()) return listOf("no fps trace drawn")
        val traceLeft = trace.first().positionInRoot.x
        val traceTop = trace.first().positionInRoot.y
        val traceBottom = traceTop + trace.first().size.height
        val gap = with(density) { TRACE_GAP.toPx() }
        val stats = onAllNodes(
            hasAnyAncestor(hasTestTag("osd-fps-stats")) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        if (stats.isEmpty()) return listOf("no fps stats found")
        return stats.mapNotNull { node ->
            val results = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            val r = results.firstOrNull() ?: return@mapNotNull null
            // A stat on its own line under the trace (Eclipse) can't run into it.
            if (node.positionInRoot.y >= traceBottom || node.positionInRoot.y + node.size.height <= traceTop) return@mapNotNull null
            val right = node.positionInRoot.x + (0 until r.lineCount).maxOf { r.getLineRight(it) }
            if (right > traceLeft - gap) {
                val dp = with(density) { (traceLeft - right).toDp() }
                "\"${r.layoutInput.text.text}\" ends $dp from the fps trace (needs $TRACE_GAP)"
            } else {
                null
            }
        }
    }

    private fun step(ms: Long = 300) = rule.mainClock.advanceTimeBy(ms)

    /**
     * Change the test's state and let the UI catch up. A write made on the test side reaches the composition only
     * once the snapshot change is announced; without that, the next check reads the PREVIOUS layout (it did: the
     * "Detailed" check was measuring the Compact bar).
     */
    private fun switchTo(ms: Long = 500, change: () -> Unit) {
        rule.runOnUiThread {
            change()
            Snapshot.sendApplyNotifications()
        }
        step(ms)
    }

    private fun assertAllFit(clipped: List<String>) =
        assertTrue("Cut-off labels:\n" + clipped.joinToString("\n"), clipped.isEmpty())

    // ── Quick Access bar ──────────────────────────────────────────────────────────────────────────────────

    private fun quickAccess(theme: PulseThemeId) {
        rule.mainClock.autoAdvance = false
        val nav = MutableSharedFlow<QuickAccessNavIntent>(extraBufferCapacity = 16)
        // The Odin / Portal width, the narrowest the bar gets, the first wide-layout width, and the widest.
        val widths = listOf(ShotScreens.odinPanelWidth, ShotScreens.minPanelWidth, com.kei.pulse.overlay.QA_COMPACT_WIDTH, ShotScreens.maxPanelWidth)
        val variants = listOf(
            "AutoTDP" to AppSettings(themeId = theme, autoTdpDefaultEnabled = true, quickAccessEnabled = true),
            // Custom tier + the Detailed overlay, so the Overlay tab shows its Size row.
            "Custom" to AppSettings(
                themeId = theme, autoTdpDefaultEnabled = false, activeTierLabel = PowerTier.CUSTOM.label,
                quickAccessEnabled = true, overlayPreset = OverlayPreset.DETAILED,
            ),
        )
        var state by mutableStateOf(0)
        rule.setContent {
            val w = widths[state / variants.size]
            val (_, settings) = variants[state % variants.size]
            key(state) { ShotScreens.QuickAccessBar(settings, w, nav) }
        }
        val clipped = mutableListOf<String>()
        for (s in 0 until widths.size * variants.size) {
            switchTo { state = s }
            val where = "${widths[s / variants.size]} ${variants[s % variants.size].first}"
            repeat(5) { tab ->
                if (tab > 0) {
                    nav.tryEmit(QuickAccessNavIntent.TAB_NEXT)
                    step()
                }
                clipped += rule.clippedTexts().map { "$where tab $tab: \"$it\"" }
            }
        }
        assertAllFit(clipped.distinct())
    }

    /** D-pad down to the last row: the list is at its end, so the "more below" hint must be gone (it used to
     *  stay over the last row: the focused row scrolled into view a few pixels short of the bottom). */
    @Test fun quickAccessHintGoneAtLastRow() {
        rule.mainClock.autoAdvance = false
        // The bar reopens on the last tab used (process-wide); this is about the first, longest one.
        com.kei.pulse.overlay.QuickAccessMemory.lastTab = 0
        val nav = MutableSharedFlow<QuickAccessNavIntent>(extraBufferCapacity = 64)
        rule.setContent {
            ShotScreens.QuickAccessBar(AppSettings(themeId = PulseThemeId.ADASTRA, autoTdpDefaultEnabled = true, quickAccessEnabled = true), ShotScreens.odinPanelWidth, nav)
        }
        step(600)
        assertTrue("the hint should show at the top", rule.onAllNodesWithContentDescription("More below").fetchSemanticsNodes().isNotEmpty())
        repeat(15) {
            nav.tryEmit(QuickAccessNavIntent.DOWN)
            step(250)
        }
        step(1_000)
        assertTrue("the hint is still showing at the last row", rule.onAllNodesWithContentDescription("More below").fetchSemanticsNodes().isEmpty())
    }

    // Every page at Android's largest font size, in every theme.
    @Test fun tuneLargestFontSignal() { RuntimeEnvironment.setFontScale(1.3f); tune(PulseThemeId.SIGNAL) }
    @Test fun fanPageLargestFontSignal() { RuntimeEnvironment.setFontScale(1.3f); fanPage(PulseThemeId.SIGNAL) }
    @Test fun settingsLargestFontSignal() { RuntimeEnvironment.setFontScale(1.3f); settings(PulseThemeId.SIGNAL) }
    @Test fun gamesLargestFontSignal() { RuntimeEnvironment.setFontScale(1.3f); games(PulseThemeId.SIGNAL) }
    @Test fun tuneLargestFontCrimson() { RuntimeEnvironment.setFontScale(1.3f); tune(PulseThemeId.CRIMSON) }
    @Test fun fanPageLargestFontCrimson() { RuntimeEnvironment.setFontScale(1.3f); fanPage(PulseThemeId.CRIMSON) }
    @Test fun settingsLargestFontCrimson() { RuntimeEnvironment.setFontScale(1.3f); settings(PulseThemeId.CRIMSON) }
    @Test fun gamesLargestFontCrimson() { RuntimeEnvironment.setFontScale(1.3f); games(PulseThemeId.CRIMSON) }
    @Test fun tuneLargestFontCyberpunk() { RuntimeEnvironment.setFontScale(1.3f); tune(PulseThemeId.CYBERPUNK) }
    @Test fun fanPageLargestFontCyberpunk() { RuntimeEnvironment.setFontScale(1.3f); fanPage(PulseThemeId.CYBERPUNK) }
    @Test fun settingsLargestFontCyberpunk() { RuntimeEnvironment.setFontScale(1.3f); settings(PulseThemeId.CYBERPUNK) }
    @Test fun gamesLargestFontCyberpunk() { RuntimeEnvironment.setFontScale(1.3f); games(PulseThemeId.CYBERPUNK) }
    @Test fun tuneLargestFontRonin() { RuntimeEnvironment.setFontScale(1.3f); tune(PulseThemeId.RONIN) }
    @Test fun fanPageLargestFontRonin() { RuntimeEnvironment.setFontScale(1.3f); fanPage(PulseThemeId.RONIN) }
    @Test fun settingsLargestFontRonin() { RuntimeEnvironment.setFontScale(1.3f); settings(PulseThemeId.RONIN) }
    @Test fun gamesLargestFontRonin() { RuntimeEnvironment.setFontScale(1.3f); games(PulseThemeId.RONIN) }
    @Test fun tuneLargestFontAdAstra() { RuntimeEnvironment.setFontScale(1.3f); tune(PulseThemeId.ADASTRA) }
    @Test fun fanPageLargestFontAdAstra() { RuntimeEnvironment.setFontScale(1.3f); fanPage(PulseThemeId.ADASTRA) }
    @Test fun settingsLargestFontAdAstra() { RuntimeEnvironment.setFontScale(1.3f); settings(PulseThemeId.ADASTRA) }
    @Test fun gamesLargestFontAdAstra() { RuntimeEnvironment.setFontScale(1.3f); games(PulseThemeId.ADASTRA) }
    @Test fun tuneLargestFontEclipse() { RuntimeEnvironment.setFontScale(1.3f); tune(PulseThemeId.ECLIPSE) }

    /**
     * 1.5: the largest text size the Odin 3 and Portal offer (Android 15; the Thor and Nova on Android 13 stop at 1.3). The
     * side rail broke "Settings" into "Setting" / "s" there, and the link state at its foot was cut off by the screen's
     * edge (Odin 3, 2026-12-02). Every theme: each rail label on one line, nothing cut, the foot inside the screen.
     */
    // Every page at 1.5, the largest text the Odin 3 and Portal offer, in every theme.
    @Test fun tuneFont15Signal() { RuntimeEnvironment.setFontScale(1.5f); tune(PulseThemeId.SIGNAL) }
    @Test fun fanPageFont15Signal() { RuntimeEnvironment.setFontScale(1.5f); fanPage(PulseThemeId.SIGNAL) }
    @Test fun settingsFont15Signal() { RuntimeEnvironment.setFontScale(1.5f); settings(PulseThemeId.SIGNAL) }
    @Test fun gamesFont15Signal() { RuntimeEnvironment.setFontScale(1.5f); games(PulseThemeId.SIGNAL) }
    @Test fun tuneFont15Crimson() { RuntimeEnvironment.setFontScale(1.5f); tune(PulseThemeId.CRIMSON) }
    @Test fun fanPageFont15Crimson() { RuntimeEnvironment.setFontScale(1.5f); fanPage(PulseThemeId.CRIMSON) }
    @Test fun settingsFont15Crimson() { RuntimeEnvironment.setFontScale(1.5f); settings(PulseThemeId.CRIMSON) }
    @Test fun gamesFont15Crimson() { RuntimeEnvironment.setFontScale(1.5f); games(PulseThemeId.CRIMSON) }
    @Test fun tuneFont15Cyberpunk() { RuntimeEnvironment.setFontScale(1.5f); tune(PulseThemeId.CYBERPUNK) }
    @Test fun fanPageFont15Cyberpunk() { RuntimeEnvironment.setFontScale(1.5f); fanPage(PulseThemeId.CYBERPUNK) }
    @Test fun settingsFont15Cyberpunk() { RuntimeEnvironment.setFontScale(1.5f); settings(PulseThemeId.CYBERPUNK) }
    @Test fun gamesFont15Cyberpunk() { RuntimeEnvironment.setFontScale(1.5f); games(PulseThemeId.CYBERPUNK) }
    @Test fun tuneFont15Ronin() { RuntimeEnvironment.setFontScale(1.5f); tune(PulseThemeId.RONIN) }
    @Test fun fanPageFont15Ronin() { RuntimeEnvironment.setFontScale(1.5f); fanPage(PulseThemeId.RONIN) }
    @Test fun settingsFont15Ronin() { RuntimeEnvironment.setFontScale(1.5f); settings(PulseThemeId.RONIN) }
    @Test fun gamesFont15Ronin() { RuntimeEnvironment.setFontScale(1.5f); games(PulseThemeId.RONIN) }
    @Test fun tuneFont15AdAstra() { RuntimeEnvironment.setFontScale(1.5f); tune(PulseThemeId.ADASTRA) }
    @Test fun fanPageFont15AdAstra() { RuntimeEnvironment.setFontScale(1.5f); fanPage(PulseThemeId.ADASTRA) }
    @Test fun settingsFont15AdAstra() { RuntimeEnvironment.setFontScale(1.5f); settings(PulseThemeId.ADASTRA) }
    @Test fun gamesFont15AdAstra() { RuntimeEnvironment.setFontScale(1.5f); games(PulseThemeId.ADASTRA) }
    @Test fun tuneFont15Eclipse() { RuntimeEnvironment.setFontScale(1.5f); tune(PulseThemeId.ECLIPSE) }
    @Test fun fanPageFont15Eclipse() { RuntimeEnvironment.setFontScale(1.5f); fanPage(PulseThemeId.ECLIPSE) }
    @Test fun settingsFont15Eclipse() { RuntimeEnvironment.setFontScale(1.5f); settings(PulseThemeId.ECLIPSE) }
    @Test fun gamesFont15Eclipse() { RuntimeEnvironment.setFontScale(1.5f); games(PulseThemeId.ECLIPSE) }

    /** The storage tile's last line (when the chip was made), at its longest, in every theme and text size. */
    @Test fun storageTileKeepsItsLastLine() = storageTile(1f, 1.3f, 1.5f, dateAtNormalSize = true)

    /** The Retroid Pocket Nova; its Android 13 stops at 1.3. */
    @Test @Config(qualifiers = ControllerPagesTest.NOVA) fun storageTileKeepsItsLastLineNova() = storageTile(1f, 1.3f, dateAtNormalSize = false)

    private fun storageTile(vararg scales: Float, dateAtNormalSize: Boolean) {
        rule.mainClock.autoAdvance = false
        val fixed = com.kei.pulse.model.DeviceSpecs.Fixed(
            model = "Odin3", socModel = "CQ8725S", ufsSpec = "0x0400", ufsLifeA = "0x01", ufsLifeB = "0x01", ufsEol = "0x01",
            ufsMade = "0x0923",
        )
        var look by mutableStateOf(PulseThemeId.entries.first() to 1f)
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, look.second)) {
                key(look) { ShotScreens.DeviceInfo(AppSettings(themeId = look.first), fixed) }
            }
        }
        val problems = mutableListOf<String>()
        for (t in PulseThemeId.entries) for (scale in scales) {
            switchTo(1_500) { look = t to scale }
            val foot = rule.textLayouts().filter { it.layoutInput.text.text.startsWith("Made ") }
            if (foot.isEmpty()) problems += "$t $scale: no line"
            if (dateAtNormalSize && scale == 1f && foot.none { "Made in September 2023" in it.layoutInput.text.text }) problems += "$t: no date"
            problems += foot.filter { isCutOff(it) }.map { "$t $scale: \"${it.layoutInput.text.text}\"" }
        }
        assertAllFit(problems)
    }

    @Test fun railHoldsAtTheOdinsLargestFont() {
        rule.mainClock.autoAdvance = false
        var theme by mutableStateOf(PulseThemeId.entries.first())
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, 1.5f)) {
                key(theme) { ShotScreens.Tune(AppSettings(themeId = theme), true, PowerTier.BALANCED) }
            }
        }
        val problems = mutableListOf<String>()
        val screenHeight = rule.onRoot().fetchSemanticsNode().size.height
        for (t in PulseThemeId.entries) {
            switchTo(1_500) { theme = t }
            for (label in listOf("Tune", "Games", "Settings", "Device", "LINKED")) {
                val node = rule.onAllNodesWithText(label, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull { it.positionInRoot.x < 200f }
                if (node == null) { problems += "$t: no \"$label\" on the rail"; continue }
                val results = mutableListOf<TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
                val r = results.first()
                if (r.lineCount != 1 || isCutOff(r)) problems += "$t: \"$label\" ${r.lineCount} lines"
                if (node.positionInRoot.y + node.size.height > screenHeight) problems += "$t: \"$label\" below the screen"
            }
        }
        assertAllFit(problems.distinct())
    }
    @Test fun fanPageLargestFontEclipse() { RuntimeEnvironment.setFontScale(1.3f); fanPage(PulseThemeId.ECLIPSE) }
    @Test fun settingsLargestFontEclipse() { RuntimeEnvironment.setFontScale(1.3f); settings(PulseThemeId.ECLIPSE) }
    @Test fun gamesLargestFontEclipse() { RuntimeEnvironment.setFontScale(1.3f); games(PulseThemeId.ECLIPSE) }

    /** Quick Access at Android's larger font sizes, at the narrowest the bar gets: titles lost a word, "Close" broke in two. */
    @Test fun quickAccessAtALargeFont() = quickAccessFont(1.15f)
    @Test fun quickAccessAtTheLargestFont() = quickAccessFont(1.3f)
    /**
     * 1.5 only on the screens that offer it: the Odin 3 / Portal and the Pocket FIT (Android 15 and 16). The narrowest
     * panel (280 dp) is the Retroid Pocket Nova's, whose Android 13 stops at 1.3, so it is held to 1.3 above.
     */
    @Test fun quickAccessAtTheOdinsLargestFont() = quickAccessFont(1.5f, listOf(ShotScreens.odinPanelWidth, ShotScreens.panelWidthAt(374f)))

    private fun quickAccessFont(fontScale: Float, widths: List<Dp> = listOf(ShotScreens.minPanelWidth, ShotScreens.odinPanelWidth)) {
        rule.mainClock.autoAdvance = false
        com.kei.pulse.overlay.QuickAccessMemory.lastTab = 0
        val nav = MutableSharedFlow<QuickAccessNavIntent>(extraBufferCapacity = 16)
        var width by mutableStateOf(ShotScreens.minPanelWidth)
        var theme by mutableStateOf(PulseThemeId.entries.first())
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                key(width, theme) {
                    ShotScreens.QuickAccessBar(AppSettings(themeId = theme, autoTdpDefaultEnabled = true, quickAccessEnabled = true, managedFanMode = com.kei.pulse.data.FanController.CUSTOM), width, nav)
                }
            }
        }
        val problems = mutableListOf<String>()
        for (t in PulseThemeId.entries) for (w in widths) {
            com.kei.pulse.overlay.QuickAccessMemory.lastTab = 0
            switchTo { width = w; theme = t }
            repeat(5) { tab ->
                if (tab > 0) {
                    nav.tryEmit(QuickAccessNavIntent.TAB_NEXT)
                    step()
                }
                for (r in rule.textLayouts()) {
                    val text = r.layoutInput.text.text
                    if (r.lineCount > 0 && r.isLineEllipsized(r.lineCount - 1)) problems += "$t $w tab $tab: \"$text\" ellipsized"
                    // One-word labels (a name of two words may wrap).
                    if (text.contains(' ') && text != "QUICK ACCESS") continue
                    val need = r.multiParagraph.maxIntrinsicWidth
                    if (r.lineCount > 1 || need > r.size.width + 1f) problems += "$t $w tab $tab: \"$text\" needs ${need.toInt()} px, has ${r.size.width}, ${r.lineCount} lines"
                }
            }
        }
        assertAllFit(problems.distinct())
    }

    /**
     * Fan tab, Custom fan on the curve: the offset row is "Curve offset" (the Fan page's name for it) on one line.
     * It read "Cooler ⟷ Quieter" with − making it quieter and + cooler, the opposite way round, and wrapped onto
     * two lines (Odin 3, 2026-11-25).
     */
    @Test
    fun quickAccessFanOffsetRow() {
        rule.mainClock.autoAdvance = false
        // The bar reopens on the last tab used (process-wide); start from the first one, so one step is Fan.
        com.kei.pulse.overlay.QuickAccessMemory.lastTab = 0
        val nav = MutableSharedFlow<QuickAccessNavIntent>(extraBufferCapacity = 16)
        rule.setContent {
            ShotScreens.QuickAccessBar(
                AppSettings(
                    themeId = PulseThemeId.ADASTRA,
                    quickAccessEnabled = true,
                    managedFanMode = com.kei.pulse.data.FanController.CUSTOM,
                    fanSmartEnabled = false,
                    fanBias = -20,
                ),
                ShotScreens.odinPanelWidth,
                nav,
            )
        }
        step(500)
        nav.tryEmit(QuickAccessNavIntent.TAB_NEXT)
        step(600)
        val texts = rule.textLayouts().map { it.layoutInput.text.text to it.lineCount }
        assertTrue("the old reversed label is still shown", texts.none { it.first.contains("Cooler ⟷ Quieter") })
        val row = texts.filter { it.first == "Curve offset" }
        assertTrue("no Curve offset row: ${texts.map { it.first }}", row.size == 1)
        assertTrue("Curve offset wraps onto ${row.first().second} lines", row.first().second == 1)
        assertTrue("the value is the offset", texts.any { it.first == "-20" })
        assertTrue("the caption says which button is which", texts.any { it.first == "− quieter · + cooler" && it.second == 1 })
    }

    /**
     * Temperatures say °C. A bare "28°" in the Quick Access header and "58°" in the overlay could be read as
     * Fahrenheit (Odin 3, 2026-11-25); the main app already wrote "°C".
     */
    @Test
    fun temperaturesSayCelsius() {
        rule.mainClock.autoAdvance = false
        val bareDegrees = Regex("""\d+\s*°$""")
        var state by mutableStateOf(0)
        val nav = MutableSharedFlow<QuickAccessNavIntent>(extraBufferCapacity = 4)
        rule.setContent {
            key(state) {
                when (state) {
                    0 -> ShotScreens.QuickAccessBar(AppSettings(themeId = PulseThemeId.ADASTRA, quickAccessEnabled = true), ShotScreens.odinPanelWidth, nav)
                    else -> {
                        val preset = OverlayPreset.entries[state - 1]
                        PulseTheme(settings = AppSettings(themeId = PulseThemeId.ADASTRA)) {
                            OverlayBody(
                                ShotScreens.osdStats(59f, hot = true),
                                OverlayConfig(preset, 90, true, if (preset == OverlayPreset.COMPACT) preset.elements else OverlayElement.entries.toSet(), 100, 100),
                            )
                        }
                    }
                }
            }
        }
        val problems = mutableListOf<String>()
        for (i in 0..OverlayPreset.entries.size) {
            switchTo { state = i }
            val where = if (i == 0) "Quick Access" else OverlayPreset.entries[i - 1].name
            val texts = rule.textLayouts().map { it.layoutInput.text.text }
            texts.filter { bareDegrees.matches(it) }.forEach { problems += "$where: \"$it\" has no C" }
            if (texts.none { it.contains("°C") }) problems += "$where: no °C at all"
        }
        assertTrue("Temperatures without a unit:\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    /** The Overlay tab names Compact / Detailed / Full "Layout", as Settings does (it said "Density"). */
    @Test
    fun quickAccessOverlayTabSaysLayout() {
        rule.mainClock.autoAdvance = false
        com.kei.pulse.overlay.QuickAccessMemory.lastTab = com.kei.pulse.overlay.QuickAccessTab.OVERLAY.ordinal
        val nav = MutableSharedFlow<QuickAccessNavIntent>(extraBufferCapacity = 4)
        rule.setContent {
            ShotScreens.QuickAccessBar(AppSettings(themeId = PulseThemeId.ADASTRA, quickAccessEnabled = true), ShotScreens.odinPanelWidth, nav)
        }
        step(600)
        val texts = rule.textLayouts().map { it.layoutInput.text.text }
        assertTrue("not on the Overlay tab: $texts", texts.contains("Show overlay"))
        assertTrue("still says Density: $texts", texts.none { it.equals("Density", ignoreCase = true) })
        assertTrue("no Layout label: $texts", texts.any { it.equals("Layout", ignoreCase = true) })
    }

    /** The game-start / exit banner: its title and detail fit on one line each, in every theme. */
    @Test
    fun switchBannerFitsInEveryTheme() {
        rule.mainClock.autoAdvance = false
        val banners = listOf(
            com.kei.pulse.model.SwitchBanner.autoTdpEntry("Coffee Talk Tokyo", com.kei.pulse.model.AutoTdpBias.BALANCED, 120),
            com.kei.pulse.model.SwitchBanner.profileEntry("Subnautica", listOf("Power Saving", "Fan Smart", "120Hz")),
            com.kei.pulse.model.SwitchBanner.exit(globalAutoTdp = false, tierLabel = "Power Saving"),
            com.kei.pulse.model.SwitchBanner.fanReapplied("Custom"),
        )
        var state by mutableStateOf(0)
        rule.setContent {
            key(state) {
                val theme = PulseThemeId.entries[state / banners.size]
                PulseTheme(settings = AppSettings(themeId = theme)) {
                    Box(Modifier.fillMaxSize().background(Color(0xFF15121A))) {
                        com.kei.pulse.overlay.SwitchBannerCard(banners[state % banners.size], Modifier.align(Alignment.TopCenter))
                    }
                }
            }
        }
        val problems = mutableListOf<String>()
        for (i in 0 until PulseThemeId.entries.size * banners.size) {
            switchTo { state = i }
            val where = "${PulseThemeId.entries[i / banners.size]} \"${banners[i % banners.size].title}\""
            if (rule.onAllNodesWithTag("switch-banner").fetchSemanticsNodes().size != 1) problems += "$where: no banner"
            problems += rule.clippedTexts().map { "$where: \"$it\"" }
        }
        assertAllFit(problems.distinct())
    }

    @Test fun quickAccessSignal() = quickAccess(PulseThemeId.SIGNAL)
    @Test fun quickAccessCrimson() = quickAccess(PulseThemeId.CRIMSON)
    @Test fun quickAccessCyberpunk() = quickAccess(PulseThemeId.CYBERPUNK)
    @Test fun quickAccessRonin() = quickAccess(PulseThemeId.RONIN)
    @Test fun quickAccessAdAstra() = quickAccess(PulseThemeId.ADASTRA)
    @Test fun quickAccessEclipse() = quickAccess(PulseThemeId.ECLIPSE)

    // ── Tune screen (AutoTDP on, a tier, the fan editor open) ─────────────────────────────────────────────

    private fun tune(theme: PulseThemeId) {
        rule.mainClock.autoAdvance = false
        var autoTdp by mutableStateOf(true)
        rule.setContent {
            key(autoTdp) {
                ShotScreens.Tune(AppSettings(themeId = theme), autoTdp, if (autoTdp) PowerTier.BALANCED else PowerTier.CUSTOM)
            }
        }
        val clipped = mutableListOf<String>()
        step(3_000)
        clipped += rule.clippedTexts().map { "AutoTDP: \"$it\"" }
        // The interface scales to the screen: the side column (CPU · GPU) is beside the hero, not below the fold.
        val mainCores = rule.onAllNodesWithText("Main cores", substring = true).fetchSemanticsNodes().firstOrNull()
        // Unclipped position: boundsInRoot is clipped to what is visible, so a card scrolled off screen reads as empty.
        val bottom = mainCores?.let { with(rule.density) { (it.positionInRoot.y + it.size.height).toDp() } }
        if (bottom == null || bottom > SCREEN_HEIGHT) clipped += "the CPU · GPU card is off screen (bottom $bottom)"
        // The Mode row is even: every tile the same size, whatever its text.
        val tiles = rule.onAllNodesWithTag("mode-tile").fetchSemanticsNodes().map { it.size }
        if (tiles.size != 5) clipped += "${tiles.size} mode tiles"
        // (a pixel of width either way is the row dividing its width by five)
        if (tiles.map { it.height }.distinct().size > 1 || tiles.maxOf { it.width } - tiles.minOf { it.width } > 1) {
            clipped += "mode tiles differ in size $tiles"
        }
        // "AAA / Max" is one name: it must not break at the slash ("AAA /" over "Max" on the Thor, 2026-11-25).
        val maxTitle = rule.textLayouts().filter { it.layoutInput.text.text.replace('\u00A0', ' ') == PowerTier.MAX.label }
        if (maxTitle.size != 1) clipped += "${maxTitle.size} \"${PowerTier.MAX.label}\" titles"
        maxTitle.filter { it.lineCount != 1 }.forEach { clipped += "\"${PowerTier.MAX.label}\" takes ${it.lineCount} lines" }
        // The Fan card's Edit opens the full-width Fan page (the editor was crammed into the side column:
        // "COOL" broke as "COO" / "L" on the Odin 3, 2026-11-25).
        rule.onAllNodesWithText("Edit")[0].performClick()
        step(1_000)
        if (rule.onAllNodesWithTag("fan-page").fetchSemanticsNodes().size != 1) clipped += "Edit did not open the Fan page"
        clipped += rule.clippedTexts().map { "fan page: \"$it\"" }
        switchTo(3_000) { autoTdp = false }
        clipped += rule.clippedTexts().map { "Custom tier: \"$it\"" }
        assertAllFit(clipped.distinct())
    }

    @Test fun tuneSignal() = tune(PulseThemeId.SIGNAL)
    @Test fun tuneCrimson() = tune(PulseThemeId.CRIMSON)
    @Test fun tuneCyberpunk() = tune(PulseThemeId.CYBERPUNK)
    @Test fun tuneRonin() = tune(PulseThemeId.RONIN)
    @Test fun tuneAdAstra() = tune(PulseThemeId.ADASTRA)
    @Test fun tuneEclipse() = tune(PulseThemeId.ECLIPSE)

    // ── Fan page (Custom curve, Custom holding a temperature, a device mode; full and Screen-2 width) ─────────

    private fun fanPage(theme: PulseThemeId) {
        rule.mainClock.autoAdvance = false
        val custom = com.kei.pulse.data.FanController.CUSTOM
        val smart = com.kei.pulse.data.FanController.SMART
        // (mode, hold, width)
        val states = listOf(
            Triple(custom, false, null),
            Triple(custom, true, null),
            Triple(smart, false, null),
            Triple(custom, false, 580.dp),
            Triple(custom, true, 580.dp),
        )
        var state by mutableStateOf(0)
        rule.setContent {
            key(state) {
                val (mode, hold, width) = states[state]
                ShotScreens.FanPage(ShotScreens.settingsFor(theme), mode, hold, width)
            }
        }
        val clipped = mutableListOf<String>()
        states.forEachIndexed { i, (mode, hold, width) ->
            switchTo(1_000) { state = i }
            val where = (if (mode == custom) (if (hold) "hold" else "curve") else "Smart") + (width?.let { " at $it" } ?: "")
            if (rule.onAllNodesWithTag("fan-page").fetchSemanticsNodes().size != 1) clipped += "$where: no Fan page"
            clipped += rule.clippedTexts().map { "$where: \"$it\"" }
        }
        assertAllFit(clipped.distinct())
    }

    @Test fun fanPageSignal() = fanPage(PulseThemeId.SIGNAL)
    @Test fun fanPageCrimson() = fanPage(PulseThemeId.CRIMSON)
    @Test fun fanPageCyberpunk() = fanPage(PulseThemeId.CYBERPUNK)
    @Test fun fanPageRonin() = fanPage(PulseThemeId.RONIN)
    @Test fun fanPageAdAstra() = fanPage(PulseThemeId.ADASTRA)
    @Test fun fanPageEclipse() = fanPage(PulseThemeId.ECLIPSE)

    // ── Settings (every category) ─────────────────────────────────────────────────────────────────────────

    private fun settings(theme: PulseThemeId) {
        rule.mainClock.autoAdvance = false
        var category by mutableStateOf(SettingsCategory.entries.first())
        val settings = ShotScreens.settingsFor(theme)
        rule.setContent { key(category) { ShotScreens.Settings(settings, category) } }
        val clipped = mutableListOf<String>()
        for (c in SettingsCategory.entries) {
            switchTo(600) { category = c }
            clipped += rule.clippedTexts().map { "${c.name}: \"$it\"" }
            if (c == SettingsCategory.APPEARANCE) {
                val cards = rule.onAllNodesWithTag("theme-card").fetchSemanticsNodes().map { it.boundsInRoot.size }
                if (cards.size != PulseThemeId.entries.size) clipped += "APPEARANCE: ${cards.size} theme cards"
                if (cards.distinct().size > 1) clipped += "APPEARANCE: theme cards differ in size $cards"
            }
        }
        assertAllFit(clipped.distinct())
    }

    @Test fun settingsSignal() = settings(PulseThemeId.SIGNAL)
    @Test fun settingsCrimson() = settings(PulseThemeId.CRIMSON)
    @Test fun settingsCyberpunk() = settings(PulseThemeId.CYBERPUNK)
    @Test fun settingsRonin() = settings(PulseThemeId.RONIN)
    @Test fun settingsAdAstra() = settings(PulseThemeId.ADASTRA)
    @Test fun settingsEclipse() = settings(PulseThemeId.ECLIPSE)

    // ── Games (per-app profiles) ──────────────────────────────────────────────────────────────────────────

    private fun games(theme: PulseThemeId) {
        ShotScreens.installFakeGames()
        rule.mainClock.autoAdvance = false
        rule.setContent { ShotScreens.Games(AppSettings(themeId = theme)) }
        repeat(6) {
            Thread.sleep(150)
            step(200)
        }
        assertAllFit(rule.clippedTexts().map { "Games: \"$it\"" })
    }

    /**
     * A game's settings window: the fan heading says "FAN" (it said "FAN (ODIN)" on every device, the Retroid
     * Pocket Nova included), and a "more below" hint shows while options sit below the fold: cut off at a heading
     * with no hint, the window looked broken (Nova, 2026-11-26).
     */
    @Test
    fun gameWindowNamesTheFanPlainlyAndHintsAtMore() {
        ShotScreens.installFakeGames()
        rule.mainClock.autoAdvance = false
        rule.setContent { ShotScreens.Games(AppSettings(themeId = PulseThemeId.RONIN)) }
        repeat(6) {
            Thread.sleep(150)
            step(200)
        }
        rule.onAllNodesWithText("Subnautica")[0].performClick()
        step(800)
        val texts = rule.textLayouts().map { it.layoutInput.text.text }
        assertTrue("the window didn't open: $texts", texts.any { it == "PROFILE" })
        assertTrue("still says FAN (ODIN)", texts.none { it.contains("(ODIN)") })
        assertTrue("no FAN heading: $texts", texts.any { it == "FAN" })
        assertTrue(
            "no more-below hint in the window",
            rule.onAllNodesWithContentDescription("More below").fetchSemanticsNodes().isNotEmpty(),
        )
    }

    @Test fun gamesSignal() = games(PulseThemeId.SIGNAL)
    @Test fun gamesCyberpunk() = games(PulseThemeId.CYBERPUNK)
    @Test fun gamesRonin() = games(PulseThemeId.RONIN)
    @Test fun gamesAdAstra() = games(PulseThemeId.ADASTRA)
    @Test fun gamesEclipse() = games(PulseThemeId.ECLIPSE)

    // ── In-game overlay (Compact, Detailed, Full) ─────────────────────────────────────────────────────────

    /**
     * Every layout's text fits, and every layout fits the 468 dp screen height: the overlay can be dragged
     * anywhere but not above the top edge, so a taller Full panel has its bottom cut off (Ad Astra's was).
     * Locked must leave [OSD_HEIGHT_SLACK] to spare; unlocked adds the drag controls and only has to fit.
     */
    private fun overlay(theme: PulseThemeId) {
        rule.mainClock.autoAdvance = false
        val all = OverlayElement.entries.toSet()
        val states = listOf(
            OsdCase(OverlayPreset.COMPACT, true, 100, presetOnly = true),
            OsdCase(OverlayPreset.DETAILED, true, 100),
            // The preset's own elements and no AutoTDP note: the panel at its narrowest (the Thor's was narrower
            // than the hot fixture's, whose long note widens it).
            OsdCase(OverlayPreset.DETAILED, true, 100, presetOnly = true),
            OsdCase(OverlayPreset.DETAILED, true, 100, presetOnly = true, hot = false),
            // The game ignores the picked fps: Detailed gains the note.
            OsdCase(OverlayPreset.DETAILED, true, 100, presetOnly = true, hot = false, runsAt = 60),
            OsdCase(OverlayPreset.DETAILED, true, 100, hot = false, runsAt = 60),
            OsdCase(OverlayPreset.FULL, true, 100, hot = false, runsAt = 60),
            OsdCase(OverlayPreset.FULL, true, 100),
            OsdCase(OverlayPreset.FULL, false, 100),
            OsdCase(OverlayPreset.FULL, true, OverlayScale.MIN),
        )
        var state by mutableStateOf(0)
        rule.setContent {
            PulseTheme(settings = AppSettings(themeId = theme)) {
                Box(Modifier.fillMaxSize().background(Color(0xFF15121A))) {
                    Box(
                        Modifier
                            .align(Alignment.TopStart)
                            .wrapContentHeight(align = Alignment.Top, unbounded = true)
                            .testTag("osd"),
                    ) {
                        key(state) {
                            val (preset, locked, size, presetOnly, hot, runsAt) = states[state]
                            OverlayBody(
                                ShotScreens.osdStats(59f, hot = hot, targetFps = if (runsAt == null) 60 else 40, runsAt = runsAt),
                                OverlayConfig(preset, 90, locked, if (presetOnly) preset.elements else all, size, size),
                            )
                        }
                    }
                }
            }
        }
        val problems = mutableListOf<String>()
        val fullHeights = mutableMapOf<Int, Float>()
        states.forEachIndexed { i, (preset, locked, size, presetOnly, hot, runsAt) ->
            switchTo { state = i }
            val own = (if (presetOnly && preset != OverlayPreset.COMPACT) " (preset elements)" else "") + (if (hot) "" else " cool") + (if (runsAt == null) "" else " not holding")
            val where = "${preset.name}$own${if (locked) "" else " unlocked"}${if (size != 100) " at $size%" else ""}"
            problems += rule.clippedTexts().map { "$where: \"$it\"" }
            if (preset == OverlayPreset.DETAILED) problems += rule.fpsStatsTouchingTrace().map { "$where: $it" }
            val bounds = rule.onNodeWithTag("osd").getBoundsInRoot()
            val width = bounds.right - bounds.left
            // Guard against reading a stale layout: the Compact bar is ~500 dp wide, the panels at most ~312 dp.
            assertTrue("$where measured the wrong layout ($width wide)", (preset == OverlayPreset.COMPACT) == (width > 400.dp))
            val height = bounds.bottom - bounds.top
            val limit = if (locked) SCREEN_HEIGHT - OSD_HEIGHT_SLACK else SCREEN_HEIGHT
            if (height > limit) problems += "$where: $height tall, more than $limit"
            if (preset == OverlayPreset.FULL && locked && runsAt == null) fullHeights[size] = height.value
        }
        // The size setting really shrinks the panel (to about its percent; the 6 dp window margin scales too).
        val full = fullHeights.getValue(100)
        val small = fullHeights.getValue(OverlayScale.MIN)
        if (small > full * (OverlayScale.MIN + 3) / 100f || small < full * (OverlayScale.MIN - 3) / 100f) {
            problems += "FULL at ${OverlayScale.MIN}%: $small dp tall vs $full at 100%"
        }
        assertAllFit(problems.distinct())
    }

    @Test fun overlaySignal() = overlay(PulseThemeId.SIGNAL)
    @Test fun overlayCrimson() = overlay(PulseThemeId.CRIMSON)
    @Test fun overlayCyberpunk() = overlay(PulseThemeId.CYBERPUNK)
    @Test fun overlayRonin() = overlay(PulseThemeId.RONIN)
    @Test fun overlayAdAstra() = overlay(PulseThemeId.ADASTRA)
    @Test fun overlayEclipse() = overlay(PulseThemeId.ECLIPSE)

    /**
     * Eclipse's rows have fixed slots (so its lines never change length), which must hold the widest real values: a
     * text wider than its slot is cut off without an ellipsis, which [isCutOff] can't see.
     */
    @Test fun eclipseOverlaySlotsHoldTheWidestValues() = overlaySlots(1f, listOf(PulseThemeId.ECLIPSE))

    /** Android's larger font sizes: at the largest, the units fell out of their slots ("734" without MHz, 2026-12-01). Every theme. */
    @Test fun overlayHoldsAtLargeFont() = overlaySlots(1.15f)
    @Test fun overlayHoldsAtLargestFont() = overlaySlots(1.3f)
    @Test fun overlayHoldsAtTheOdinsLargestFont() = overlaySlots(1.5f)

    /** The narrowest screen (Nova), where the Compact bar has the least room: it cut "THERMAL", in some themes at the normal font. */
    @Test @Config(qualifiers = "w640dp-h480dp-land-xhdpi") fun overlayHoldsNova() = overlaySlots(1f)
    @Test @Config(qualifiers = "w640dp-h480dp-land-xhdpi") fun overlayHoldsAtLargestFontNova() = overlaySlots(1.3f)

    private fun overlaySlots(fontScale: Float, themes: List<PulseThemeId> = PulseThemeId.entries) {
        rule.mainClock.autoAdvance = false
        val base = ShotScreens.osdStats(119f, hot = true)
        val widest = base.copy(
            telemetry = base.telemetry.copy(
                gpuLoadPercent = 100, cpuLoadPercent = 100, gpuMhz = 1100, cpuClocksMhz = mapOf(0 to 4470), gpuTempC = 100, cpuTempC = 100,
                ramUsedMb = 15_900, ramUsedPercent = 100,
            ),
            fps = base.fps?.copy(fps = 120f, avgFps = 119.9f, onePercentLowFps = 118f, frameTimeMs = 100.8f),
            powerDrawW = 28.8f,
            minutesLeft = 1_439,
            sessionElapsedMs = 36_000_000L,
            autoTdp = base.autoTdp?.copy(learned = false, learningPercent = 100, primeParked = true, biasLabel = "Efficient", targetFps = 120),
        )
        var preset by mutableStateOf(OverlayPreset.DETAILED)
        var theme by mutableStateOf(themes.first())
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                PulseTheme(settings = AppSettings(themeId = theme)) {
                    Box(Modifier.fillMaxSize()) {
                        key(preset, theme) {
                            val els = if (preset == OverlayPreset.COMPACT) preset.elements else OverlayElement.entries.toSet()
                            OverlayBody(widest, OverlayConfig(preset, 100, true, els, 100, 100))
                        }
                    }
                }
            }
        }
        val problems = mutableListOf<String>()
        for (t in themes) for (which in listOf(OverlayPreset.DETAILED, OverlayPreset.FULL, OverlayPreset.COMPACT)) {
            switchTo { preset = which; theme = t }
            val where = "${t.name} ${which.name}"
            problems += rule.clippedTexts().map { "$where: \"$it\"" }
            for (r in rule.textLayouts()) {
                val need = r.multiParagraph.maxIntrinsicWidth
                if (r.lineCount == 1 && need > r.size.width + 1f) problems += "$where: \"${r.layoutInput.text.text}\" needs ${need.toInt()} px, has ${r.size.width}"
            }
            // Nothing runs off the screen either.
            for (node in rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes()) {
                val right = node.boundsInRoot.right
                if (node.positionInRoot.x < 0f || right > rule.onRoot().fetchSemanticsNode().size.width) problems += "$where: off screen at $right"
            }
        }
        assertAllFit(problems.distinct())
    }

    private data class OsdCase(
        val preset: OverlayPreset,
        val locked: Boolean,
        val size: Int,
        val presetOnly: Boolean = false,
        val hot: Boolean = true,
        val runsAt: Int? = null,
    )

    private companion object {
        val SCREEN_HEIGHT = 468.dp
        val OSD_HEIGHT_SLACK = 12.dp
        val TRACE_GAP = 8.dp
    }
}
