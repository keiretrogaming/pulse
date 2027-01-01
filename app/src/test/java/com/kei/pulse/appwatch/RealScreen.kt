package com.kei.pulse.appwatch

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import com.kei.pulse.MainActivity

/**
 * PULSE's own screens on a [RealService]'s handheld, used the way a finger does: by the words on them. What a tap leads to is
 * PULSE's code all the way, down to the saved setting and the handheld's files.
 */
class RealScreen(private val rule: ComposeTestRule, private val pulse: RealService) {

    init { rule.mainClock.autoAdvance = false } // the background never stands still

    private var app: ActivityScenario<MainActivity>? = null

    /** PULSE's main screen. */
    fun openPulse() {
        pulse.listClusters()
        app = ActivityScenario.launch(MainActivity::class.java)
    }

    /** The user leaves PULSE. */
    fun close() {
        app?.close()
        app = null
    }

    /** Lets [ms] go by, on the screen and behind it. */
    fun pass(ms: Long) {
        val end = System.currentTimeMillis() + ms
        do {
            rule.mainClock.advanceTimeBy(50)
            pulse.pass(20)
        } while (System.currentTimeMillis() < end)
    }

    fun waitFor(what: String, seconds: Int = 40, done: () -> Boolean) = pulse.waitFor(what, seconds) {
        rule.mainClock.advanceTimeBy(50)
        done()
    }

    fun shows(node: SemanticsMatcher) = rule.onAllNodes(node).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    /** Taps the control saying [words]; when there are several the lowest one, or the [highest]. */
    fun tap(words: String, highest: Boolean = false) = tap(words, hasText(words) and hasClickAction(), highest)

    fun tapIcon(description: String) = tap(description, hasContentDescription(description) and hasClickAction())

    private fun tap(what: String, node: SemanticsMatcher, highest: Boolean = false) {
        waitFor("\"$what\" is on the screen") { shows(node) }
        pick(node, highest).performSemanticsAction(SemanticsActions.OnClick)
        pass(300)
    }

    /** Moves the slider whose range is [range] to [value] and lets go. */
    fun slide(range: ClosedFloatingPointRange<Float>, value: Float) {
        val slider = SemanticsMatcher("a slider over $range") { n ->
            n.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.range == range
        }
        waitFor("the slider is on the screen") { shows(slider) }
        pick(slider).performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
        pass(300)
    }

    private fun pick(node: SemanticsMatcher, highest: Boolean = false): SemanticsNodeInteraction {
        val all = rule.onAllNodes(node)
        val fromTheTop = all.fetchSemanticsNodes().withIndex().sortedBy { it.value.positionInRoot.y }
        return all[(if (highest) fromTheTop.first() else fromTheTop.last()).index]
    }
}
