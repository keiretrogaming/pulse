package com.kei.pulse.ui

import android.content.Context
import android.os.Looper
import com.kei.pulse.appwatch.GameSession
import com.kei.pulse.data.BundledProfileProvider
import com.kei.pulse.data.CpuPolicyDetector
import com.kei.pulse.data.GovernorController
import com.kei.pulse.data.GovernorOption
import com.kei.pulse.data.PerAppConfigStorage
import com.kei.pulse.data.PerformanceRepository
import com.kei.pulse.data.PrivilegedSysfsReader
import com.kei.pulse.data.ProfileStorage
import com.kei.pulse.data.RefreshRateController
import com.kei.pulse.data.SessionLock
import com.kei.pulse.data.SettingsStorage
import com.kei.pulse.data.SocDetector
import com.kei.pulse.data.SysfsFileSystem
import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.model.CustomTuning
import com.kei.pulse.model.FloorPlan
import com.kei.pulse.model.PerAppRestoreState
import com.kei.pulse.model.PowerTier
import com.kei.pulse.model.ProfileStateResolver
import com.kei.pulse.model.TilePlan
import com.kei.pulse.root.PerformanceCommandBuilder
import com.kei.pulse.root.RootCommandRunner
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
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

/**
 * The mode you picked, and your saved Custom setup, must survive PULSE going off and on, a Stock game, and any other setting
 * being saved meanwhile. 2026-12-26, four handhelds, 16 of 17 tries: Balanced, PULSE off, PULSE on -> Tune said Custom, and the
 * saved Custom Power Target and governor were overwritten with Balanced's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModeSurvivesTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val steps = mapOf(0 to listOf(300_000, 1_000_000, 1_500_000, 2_000_000), 6 to listOf(1_000_000, 2_000_000, 3_000_000, 4_000_000))
    private val files = steps.map { (id, s) -> "/cpu/policy$id/scaling_max_freq" to s.last() }.toMap().toMutableMap()
    private val settings = SettingsStorage(context)
    private val profiles = ProfileStorage(context)
    private val games = PerAppConfigStorage(context)
    private val custom = CustomTuning(
        powerTargetEnabled = true, powerTargetPercent = 70, powerTargetCpuOnly = true, gpuLocked = false,
        gpuFloorPercent = 0, cpuFloorPercent = 25, primeCoreBoostLimited = false, governorLabel = "Performance",
    )

    /** A handheld takes a while per read and write: news of the state BEFORE an apply reaches the screen after it. */
    @Volatile private var slowDevice = false

    /** Runs once, while the mode being applied sets its governor (the clocks are written, nothing is saved yet). */
    @Volatile private var duringApply: (() -> Unit)? = null

    /** Runs once, when limits have just been written. */
    @Volatile private var duringScript: (() -> Unit)? = null

    @Volatile private var governor: String? = null

    /** Every refresh rate command that reached the device. */
    private val refreshWrites = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val panel = RefreshRateController(root = { cmd -> refreshWrites += cmd; Result.success("") })

    /** The watcher with a game that has its own profile: it keeps it, and leaving it lands on the pick. */
    private val game = object : GameSession {
        @Volatile var on = false
        @Volatile var left = false
        val picks = java.util.concurrent.CopyOnWriteArrayList<TilePlan.Mode>()
        override fun running() = on
        override fun beingLeft() = left
        override suspend fun pick(mode: TilePlan.Mode): TilePlan.Outcome = SessionLock.mutex.withLock {
            picks += mode
            val tier = mode.tier
            settings.persistGlobalMode(autoTdp = tier == null, tierLabel = tier?.label)
            if (tier != null) {
                settings.persistAmbientTier(tier)
                games.retargetRestore { it.retargetedTo(tier) }
            } else {
                games.retargetRestore { it.retargetedToOpenClocks(repository.openClocks()) }
            }
            TilePlan.Outcome.GAME_KEEPS_OWN
        }
    }

    private val governors = object : GovernorController() {
        override fun setGovernor(policies: List<CpuPolicyInfo>, option: GovernorOption): String {
            if (slowDevice) Thread.sleep(250)
            governor = option.label
            duringApply?.let { duringApply = null; it() }
            return option.candidates.first()
        }
    }

    private val repository = PerformanceRepository(
        detector = CpuPolicyDetector(
            fileSystem = object : SysfsFileSystem {
                override fun listPolicyDirectories(root: String) = steps.keys.map { "/cpu/policy$it" }
            },
            privilegedReader = PrivilegedSysfsReader { path ->
                if (slowDevice) Thread.sleep(35)
                val id = path.substringAfter("policy", "").substringBefore('/').toIntOrNull()
                when (path.substringAfterLast('/')) {
                    "scaling_max_freq" -> files[path]?.toString()
                    "scaling_available_frequencies" -> steps[id]?.joinToString(" ")
                    "cpuinfo_max_freq" -> steps[id]?.last()?.toString()
                    "scaling_min_freq" -> steps[id]?.first()?.toString()
                    else -> null
                }
            },
        ),
        bundledProfileProvider = BundledProfileProvider(
            readProfileJson = { null },
            socDetector = object : SocDetector() { override fun detectSocModel() = "CQ8725S" },
        ),
        profileStorage = profiles,
        commandBuilder = PerformanceCommandBuilder(),
        rootCommandRunner = object : RootCommandRunner(context) {
            override val isAvailable = true
            override suspend fun executeScript(script: String): Result<String?> {
                for (line in script.lines()) {
                    val w = line.trim().split(' ')
                    if (w[0] == "echo" && w.last() in files) files[w.last()] = w[1].toInt()
                }
                duringScript?.let { duringScript = null; it() }
                return Result.success(null)
            }
        },
        governorController = governors,
        settingsStorage = settings,
    )

    /** The clusters are cached for the whole process: other tests must not see this pretend device's. */
    @Before @After fun forgetClusters() = PerformanceRepository::class.java.getDeclaredField("processCachedPolicies").run {
        isAccessible = true
        set(null, emptyList<CpuPolicyInfo>())
    }

    private fun settle(ms: Long = 700) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun screenIn(mode: PowerTier): TunerViewModel {
        runBlocking {
            // the saved settings outlive a test: no AutoTDP or half-left game from the one before
            settings.persistAutoTdpDefaultEnabled(false)
            games.persistRestoreState(null)
            settings.persistPulseEnabled(true)
            settings.persistCustomTuning(custom)
            settings.persistAmbientTier(mode)
        }
        return TunerViewModel(repository, settings, games, panel, governors, game).also { settle() }
    }

    private fun assertKept(mode: PowerTier, screen: TunerViewModel) = runBlocking {
        assertEquals("shown", mode, screen.activeTier.value)
        assertEquals("saved", mode.label, settings.settings.first().activeTierLabel)
        assertEquals("the saved Custom setup", custom, settings.customTuning.first())
    }

    @Test fun `every mode comes back after PULSE is off and on again, and Custom keeps its setup`() {
        for (mode in listOf(PowerTier.BALANCED, PowerTier.POWER_SAVING, PowerTier.MAX)) {
            val screen = screenIn(mode)
            slowDevice = true
            screen.setPulseEnabled(false)
            settle(300)
            runBlocking { repository.applyDisplayProfileById(ProfileStateResolver.STOCK_PROFILE_ID).getOrThrow() } // the hand-back
            settle(300)
            screen.setPulseEnabled(true)
            settle(1_800)
            slowDevice = false
            assertKept(mode, screen)
        }
    }

    @Test fun `a Stock game does not turn the mode outside games into Custom`() {
        val screen = screenIn(PowerTier.POWER_SAVING)
        runBlocking { repository.applyDisplayProfileById(ProfileStateResolver.STOCK_PROFILE_ID).getOrThrow() }
        settle(300)
        assertKept(PowerTier.POWER_SAVING, screen)
    }

    @Test fun `another setting saved while a mode is applied changes neither the mode nor Custom`() {
        val screen = screenIn(PowerTier.CUSTOM)
        duringApply = {
            runBlocking { settings.persistAutoTdpFpsTarget(40) }
            Thread.sleep(150) // the screen hears about it, with Custom still the saved mode
        }
        screen.applyTier(PowerTier.BALANCED)
        settle(1_000)
        assertTrue("the other setting was saved", duringApply == null)
        assertKept(PowerTier.BALANCED, screen)
        assertEquals("Balanced shows no Power Target", false, runBlocking { settings.settings.first().powerTargetEnabled })
    }

    /** 2026-12-26: Custom, then Balanced 0.3-2.2 s later ended on Custom 10 of 12 times, or on a mix of the two. */
    @Test fun `the mode picked last wins, however soon after Custom`() {
        val screen = screenIn(PowerTier.POWER_SAVING)
        runBlocking { profiles.persistCustomValues(mapOf(0 to 1_500_000, 6 to 3_000_000)) }
        screen.applyTier(PowerTier.BALANCED)
        settle()
        val balanced = files.toMap()
        slowDevice = true
        for (gapMs in listOf(0L, 150L, 400L, 900L)) {
            screen.applyTier(PowerTier.CUSTOM)
            settle(gapMs)
            screen.applyTier(PowerTier.BALANCED)
            settle(3_500)
            assertEquals("limits, $gapMs ms after Custom", balanced, files.toMap())
            assertEquals("governor, $gapMs ms after Custom", "Balanced", governor)
            assertKept(PowerTier.BALANCED, screen)
        }
    }

    @Test fun `AutoTDP picked right after Custom gets open clocks`() {
        val screen = screenIn(PowerTier.BALANCED)
        runBlocking { profiles.persistCustomValues(mapOf(0 to 1_500_000, 6 to 3_000_000)) }
        slowDevice = true
        for (gapMs in listOf(50L, 200L, 500L)) {
            screen.applyTier(PowerTier.CUSTOM)
            settle(gapMs)
            screen.setAutoTdpDefault(true)
            settle(3_000)
            assertEquals("$gapMs ms after Custom", steps.values.map { it.last() }, files.values.toList())
            assertEquals("the saved Custom setup", custom, runBlocking { settings.customTuning.first() })
        }
    }

    @Test fun `going back to Custom brings its setup back`() {
        val screen = screenIn(PowerTier.BALANCED)
        screen.applyTier(PowerTier.CUSTOM)
        settle(1_000)
        assertKept(PowerTier.CUSTOM, screen)
        assertEquals(true, screen.powerTargetEnabled.value)
    }

    // ---- A mode picked on PULSE's page right after leaving a game. The watcher puts the mode from before the game back a few
    // seconds later (ForegroundAppMonitorService.unbindBoundApp), and used to write it over the pick.

    /** What the watcher does when a game is left, with its own storage, repository and lock. */
    private fun leaveTheGame(takesMs: Long = 0) = Thread {
        runBlocking {
            SessionLock.mutex.withLock {
                val before = games.restoreState.first() ?: return@withLock
                Thread.sleep(takesMs)
                val picked = before.reapplyTierOrNull
                if (picked != null) {
                    repository.applyAmbientTier(picked).getOrThrow()
                } else {
                    repository.applyRawValues(before.values, before.appliedDisplayProfileId, floors = FloorPlan.Apply.Release).getOrThrow()
                    governor = before.governor
                }
                before.activeTierLabel?.let { settings.persistActiveTierLabel(it) }
                games.persistRestoreState(null)
            }
        }
    }

    /** PULSE's page, opened from a game that was entered with [before] as the mode. */
    private fun openedFromAGame(before: PowerTier): TunerViewModel {
        val screen = screenIn(before)
        screen.applyTier(before)
        settle(1_200)
        runBlocking {
            games.persistRestoreState(
                PerAppRestoreState(
                    values = steps.keys.associateWith { files.getValue("/cpu/policy$it/scaling_max_freq") },
                    appliedDisplayProfileId = ProfileStateResolver.MANUAL_PROFILE_ID,
                    activeTierLabel = before.label,
                    governor = "before the game",
                ),
            )
        }
        return screen
    }

    /** The limits [mode] sets, read from a run with no game anywhere near it. */
    private fun limitsOf(mode: PowerTier): Map<String, Int> {
        screenIn(mode).applyTier(mode)
        settle(1_200)
        return files.toMap()
    }

    @Test fun `a mode picked just before the game's old mode comes back stays picked`() {
        val powerSaving = limitsOf(PowerTier.POWER_SAVING)
        for (before in listOf(PowerTier.BALANCED, PowerTier.MAX, PowerTier.CUSTOM)) {
            val screen = openedFromAGame(before)
            screen.applyTier(PowerTier.POWER_SAVING)
            settle(900)
            leaveTheGame().apply { start(); join() }
            settle(500)
            assertEquals("limits, from ${before.label}", powerSaving, files.toMap())
            assertKept(PowerTier.POWER_SAVING, screen)
        }
    }

    @Test fun `a mode picked while the game's old mode is coming back wins too`() {
        val powerSaving = limitsOf(PowerTier.POWER_SAVING)
        for (before in listOf(PowerTier.BALANCED, PowerTier.MAX)) {
            val screen = openedFromAGame(before)
            val leaving = leaveTheGame(takesMs = 800).apply { start() }
            settle(200)
            screen.applyTier(PowerTier.POWER_SAVING)
            settle(2_500)
            leaving.join()
            assertEquals("limits, from ${before.label}", powerSaving, files.toMap())
            assertKept(PowerTier.POWER_SAVING, screen)
        }
    }

    @Test fun `leaving AutoTDP for a mode right after a game lands on that mode`() {
        val powerSaving = limitsOf(PowerTier.POWER_SAVING)
        val screen = openedFromAGame(PowerTier.BALANCED)
        runBlocking { settings.persistAutoTdpDefaultEnabled(true) }
        settle(200)
        screen.leaveAutoTdpForTier(PowerTier.POWER_SAVING)
        settle(900)
        leaveTheGame().apply { start(); join() }
        settle(500)
        assertEquals(powerSaving, files.toMap())
        assertKept(PowerTier.POWER_SAVING, screen)
        assertEquals("AutoTDP stays off", false, runBlocking { settings.settings.first().autoTdpDefaultEnabled })
    }

    @Test fun `AutoTDP switched on right after a game keeps the clocks open`() {
        val screen = openedFromAGame(PowerTier.POWER_SAVING)
        screen.setAutoTdpDefault(true)
        settle(900)
        leaveTheGame().apply { start(); join() }
        settle(500)
        assertEquals(steps.values.map { it.last() }, files.values.toList())
        assertEquals("the mode AutoTDP hands back to", PowerTier.POWER_SAVING.label, runBlocking { settings.settings.first().activeTierLabel })
    }

    @Test fun `a Power Target set right after a game stays set`() {
        val screen = openedFromAGame(PowerTier.CUSTOM)
        screen.setPowerTargetPercent(50)
        settle(900)
        val picked = files.toMap()
        assertTrue("the new target changed the limits", picked.values.any { it < 2_000_000 })
        leaveTheGame().apply { start(); join() }
        settle(500)
        assertEquals(picked, files.toMap())
        assertEquals(50, runBlocking { settings.settings.first().powerTargetPercent })
    }

    @Test fun `with no game left a moment ago nothing is kept for later`() {
        val screen = screenIn(PowerTier.BALANCED)
        screen.applyTier(PowerTier.MAX)
        settle(900)
        assertEquals(null, runBlocking { games.restoreState.first() })
    }

    @Test fun `manual limits applied right after a game stay`() {
        val screen = openedFromAGame(PowerTier.CUSTOM)
        val manual = steps.keys.associateWith { 1_000_000 }
        screen.applyCurrent(screen.state.value.copy(currentValues = manual))
        settle(900)
        leaveTheGame().apply { start(); join() }
        settle(500)
        assertEquals(listOf(1_000_000, 1_000_000), files.values.toList())
    }

    @Test fun `Custom handed back after a game keeps its prime boost limit`() {
        val screen = openedFromAGame(PowerTier.CUSTOM)
        runBlocking {
            profiles.persistCustomValues(steps.mapValues { it.value.last() })
            settings.persistCustomTuning(CustomTuning(primeCoreBoostLimited = true))
            repository.applyAmbientTier(PowerTier.CUSTOM).getOrThrow()
        }
        assertEquals(listOf(steps.getValue(0).last(), steps.getValue(6).let { it[it.size - 2] }), files.values.toList())
        assertEquals("switching it off gives the full clock back", steps.getValue(6).last(), runBlocking { profiles.customValues.first().getValue(6) })
        assertTrue(screen.state.value.policies.isNotEmpty())
    }

    // ---- A mode picked while the game is still running: PULSE on the Thor's second screen, or back in the game half a second
    // after the tap (2026-12-26). The pick was written over the game: Power Saving's governor and a 295 MHz GPU under AutoTDP.

    @Test fun `a mode picked while a game runs its own profile leaves the game alone and comes after it`() {
        val powerSaving = limitsOf(PowerTier.POWER_SAVING)
        for (before in listOf(PowerTier.BALANCED, PowerTier.CUSTOM)) {
            val screen = openedFromAGame(before)
            val inGame = files.toMap()
            governor = "the game's"
            game.on = true
            screen.applyTier(PowerTier.POWER_SAVING)
            settle(1_200)
            assertEquals("limits in the game, from ${before.label}", inGame, files.toMap())
            assertEquals("governor in the game", "the game's", governor)
            assertEquals("Power Saving is set. This game keeps its own profile.", screen.state.value.statusMessage)
            assertKept(PowerTier.POWER_SAVING, screen)
            game.on = false
            leaveTheGame().apply { start(); join() }
            settle(500)
            assertEquals("limits after the game", powerSaving, files.toMap())
            assertKept(PowerTier.POWER_SAVING, screen)
        }
    }

    @Test fun `AutoTDP picked while a game runs its own profile leaves the game alone`() {
        val screen = openedFromAGame(PowerTier.POWER_SAVING)
        val inGame = files.toMap()
        game.on = true
        screen.setAutoTdpDefault(true)
        settle(1_200)
        assertEquals(inGame, files.toMap())
        assertEquals(listOf(TilePlan.Mode.AUTO_TDP), game.picks.toList())
        assertEquals(true, screen.autoTdpDefault.value)
        game.on = false
        leaveTheGame().apply { start(); join() }
        settle(500)
        assertEquals("open clocks after it", steps.values.map { it.last() }, files.values.toList())
    }

    @Test fun `a game that starts while the pick waits for the watcher is left alone too`() {
        val screen = openedFromAGame(PowerTier.BALANCED)
        val inGame = files.toMap()
        val entering = Thread { runBlocking { SessionLock.mutex.withLock { Thread.sleep(600); game.on = true } } }.apply { start() }
        settle(150)
        screen.applyTier(PowerTier.POWER_SAVING)
        settle(2_000)
        entering.join()
        assertEquals(inGame, files.toMap())
        assertEquals(listOf(TilePlan.Mode.POWER_SAVING), game.picks.toList())
    }

    @Test fun `with the game just left the message is the usual one`() {
        val screen = openedFromAGame(PowerTier.BALANCED)
        game.on = true
        game.left = true
        screen.applyTier(PowerTier.POWER_SAVING)
        settle(900)
        assertEquals("Power Saving is on", screen.state.value.statusMessage)
    }

    // ---- The refresh rate had the same hole: the game's end wrote the old rate over the new one, and the page kept showing the pick.

    @Test fun `a refresh rate picked right after a game is the one the game's end sets`() {
        val screen = openedFromAGame(PowerTier.BALANCED)
        runBlocking { games.retargetRestore { it.copy(refreshRateHz = 120, refreshWasUnset = false) } }
        game.on = true
        game.left = true
        screen.setRefreshRate(60)
        settle()
        val after = runBlocking { games.restoreState.first() }!!
        assertEquals("after the game", 60, after.refreshRateHz)
        assertTrue("the Thor sets it too, instead of giving the panel back", after.refreshPicked)
        assertTrue("the game keeps its own until then: $refreshWrites", refreshWrites.none { "60" in it })
        assertEquals(60, screen.refreshRate.value)
        assertEquals("Refresh rate set to 60Hz", screen.state.value.statusMessage)
    }

    @Test fun `a refresh rate picked where the setting was never touched is not deleted by the game's end`() {
        val screen = openedFromAGame(PowerTier.BALANCED)
        runBlocking { games.retargetRestore { it.copy(refreshRateHz = null, refreshWasUnset = true) } }
        game.on = true
        screen.setRefreshRate(60)
        settle()
        assertEquals(60, runBlocking { games.restoreState.first() }!!.capturedRefreshOrUnset)
    }

    @Test fun `with no game a refresh rate is written at once`() {
        val screen = screenIn(PowerTier.BALANCED)
        screen.setRefreshRate(60)
        settle()
        assertTrue("$refreshWrites", refreshWrites.any { "peak_refresh_rate 60" in it })
        assertEquals(null, runBlocking { games.restoreState.first() })
    }

    @Test fun `a refresh rate or governor picked while the old state is coming back waits for it`() {
        val screen = openedFromAGame(PowerTier.CUSTOM)
        val leaving = leaveTheGame(takesMs = 900).apply { start() }
        settle(200)
        refreshWrites.clear()
        screen.setRefreshRate(60)
        screen.setGovernor(GovernorController.OPTIONS.last())
        settle(300)
        assertEquals("nothing is written into the hand-back", emptyList<String>(), refreshWrites.toList())
        settle(2_000)
        leaving.join()
        assertTrue("$refreshWrites", refreshWrites.any { "peak_refresh_rate 60" in it })
        assertEquals(GovernorController.OPTIONS.last().label, governor)
    }

    /** The watcher that was waiting for the lock got in between the limits and the note of where the game's end lands. */
    @Test fun `limits set by hand and saved setups are the landing before the watcher gets its turn`() {
        val screen = openedFromAGame(PowerTier.CUSTOM)
        var landing: PerAppRestoreState? = null
        var waiting: Thread? = null
        duringScript = {
            waiting = Thread { runBlocking { SessionLock.mutex.withLock { landing = games.restoreState.first() } } }.apply { start() }
            Thread.sleep(150)
        }
        screen.applyCurrent(screen.state.value.copy(currentValues = steps.keys.associateWith { 1_000_000 }))
        settle(1_200)
        waiting!!.join()
        assertEquals(PowerTier.CUSTOM.name, landing?.reapplyTier)
    }

    // ---- Messages

    @Test fun `each pick says one thing, and names the mode the way the tile does`() {
        val screen = screenIn(PowerTier.BALANCED)
        runBlocking { profiles.persistCustomValues(mapOf(0 to 1_500_000, 6 to 3_000_000)) }
        val said = mutableListOf<String>()
        fun pick(change: () -> Unit) {
            screen.consumeStatusMessage()
            change()
            val end = System.currentTimeMillis() + 1_500
            while (System.currentTimeMillis() < end) {
                shadowOf(Looper.getMainLooper()).idle()
                screen.state.value.statusMessage?.let { if (said.lastOrNull() != it) said += it }
            }
        }
        pick { screen.applyTier(PowerTier.CUSTOM) } // its Power Target is part of the pick, not news of its own
        pick { screen.applyTier(PowerTier.MAX) }
        pick { screen.setAutoTdpDefault(true) }
        assertEquals(listOf("Custom is on", "AAA / Max is on", "AutoTDP 60 fps is on"), said)
    }
}
