package com.kei.pulse.appwatch

import android.content.Intent
import com.kei.pulse.data.FanController
import com.kei.pulse.data.RealSysfsFileSystem
import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.sleep.SleepProfileMonitorService
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/**
 * The handheld is switched off and on, or PULSE is updated. Android's own message goes to PULSE the way its manifest asks
 * for it, and the background service runs again only if PULSE then asks Android to start it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [RestartAndUpdateTest.TheOdinsClockFolders::class])
class RestartAndUpdateTest {

    /** After a restart PULSE lists the clock folders afresh: these, not the PC's. */
    @Implements(RealSysfsFileSystem::class)
    class TheOdinsClockFolders {
        @Implementation fun listPolicyDirectories(root: String): List<String> = odin!!.clusterFolders()

        companion object { var odin: PretendOdin? = null }
    }

    @get:Rule val folder = TemporaryFolder()
    private lateinit var pulse: RealService
    private val odin get() = pulse.odin

    @Before fun ready() {
        pulse = RealService(folder.root)
        TheOdinsClockFolders.odin = odin
        pulse.setCustomLimits(mapOf(0 to 2_400_000, 6 to 3_513_600, CpuPolicyInfo.GPU_POLICY_ID to 900_000))
        pulse.now {
            pulse.settings.persistApplyLastProfileOnBoot(true)
            pulse.settings.persistManagedFanMode(FanController.CUSTOM)
            pulse.settings.persistFanSmartEnabled(true)
            pulse.settings.persistFanTargetTemp(70)
        }
        odin.temperatures(cpu = 56, gpu = 52)
    }

    @After fun done() {
        if (::pulse.isInitialized) pulse.close()
        TheOdinsClockFolders.odin = null
    }

    private fun limits() = "${odin.maxClock(0)}/${odin.maxClock(6)} GPU ${odin.gpuLimitMhz}"

    private fun fanDriven() {
        pulse.start()
        pulse.waitFor("PULSE drives the fan") { odin.fanMode == FanController.CUSTOM && odin.fanPercent <= 25 }
        pulse.askedToStart() // whatever was asked before now doesn't count
    }

    private fun fanFollowsHeatAgain() {
        pulse.waitFor("PULSE asks Android to start it") { pulse.askedToStart() }
        pulse.start()
        odin.temperatures(cpu = 88, gpu = 52)
        pulse.waitFor("a hot chip speeds the fan up") { odin.fanMode == FanController.CUSTOM && odin.fanPercent >= 60 }
    }

    @Test fun `after a restart your limits and your fan are back`() {
        fanDriven()
        pulse.kill()
        odin.restart()
        assertEquals("the restart forgot the limits", "3532800/4320000 GPU 1100", limits())
        pulse.app.sendBroadcast(Intent(Intent.ACTION_BOOT_COMPLETED))
        pulse.waitFor("your limits") { limits() == "2400000/3513600 GPU 900" }
        fanFollowsHeatAgain()
    }

    @Test fun `after an update PULSE takes the fan it was driving back`() {
        fanDriven()
        pulse.kill()
        assertEquals("nobody drives the fan now", FanController.CUSTOM, odin.fanMode)
        pulse.app.sendBroadcast(Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        fanFollowsHeatAgain()
    }

    @Test fun `after a restart or an update your sleep profile works without opening PULSE`() {
        val profiles = pulse.container().repository
        pulse.now {
            profiles.createUserProfile("Night", mapOf(0 to 1_152_000, 6 to 1_958_400, CpuPolicyInfo.GPU_POLICY_ID to 525_000))
            val night = profiles.observeState().first().displayProfiles.single { it.name == "Night" }
            pulse.settings.persistSleepProfile(enabled = true, profileId = night.id)
        }
        for (news in listOf(Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_BOOT_COMPLETED)) {
            if (news == Intent.ACTION_BOOT_COMPLETED) odin.restart()
            pulse.app.sendBroadcast(Intent(news))
            pulse.waitFor("PULSE asks Android to start its sleep part after $news") { pulse.askedToStart(SleepProfileMonitorService::class.java) }
        }
        pulse.waitFor("your own limits after the restart") { limits() == "2400000/3513600 GPU 900" }
        pulse.startSleepMonitor()
        pulse.screen(on = false)
        pulse.waitFor("the sleep profile") { limits() == "1152000/1958400 GPU 525" }
        pulse.screen(on = true)
        pulse.waitFor("your own limits") { limits() == "2400000/3513600 GPU 900" }
    }

    @Test fun `with PULSE switched off a restart changes nothing on the handheld`() {
        pulse.now { pulse.settings.persistPulseEnabled(false) }
        pulse.start()
        pulse.waitFor("the handheld's own limits and fan") { limits() == "3532800/4320000 GPU 1100" && odin.fanMode == FanController.SMART }
        pulse.waitFor("PULSE has noted that") { pulse.now { pulse.settings.stockHandBackDone() } }
        pulse.kill()
        odin.setSetting("fan_mode", FanController.SPORT) // picked on the handheld's own fan button
        odin.restart()
        pulse.askedToStart()
        pulse.app.sendBroadcast(Intent(Intent.ACTION_BOOT_COMPLETED))
        pulse.pass(3_000)
        if (pulse.askedToStart()) pulse.start()
        pulse.pass(4_000)
        assertEquals("3532800/4320000 GPU 1100, fan ${FanController.SPORT}", "${limits()}, fan ${odin.fanMode}")
    }
}
