package com.kei.pulse.data

import android.content.Context
import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.model.FloorPlan
import com.kei.pulse.model.PowerTier
import com.kei.pulse.model.ProfileStateResolver
import com.kei.pulse.root.PerformanceCommandBuilder
import com.kei.pulse.root.RootCommandRunner
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild

/**
 * PULSE's real apply code against a pretend Retroid Pocket Duo Lite Plus, whose maker's app writes its performance mode's
 * limits into every clock file it is allowed to (it is not root). 2026-12-22, Loop Hero on AAA / Max: the CPU ran at
 * 1497 / 2073 / 2150 of 1843 / 2400 / 2803 MHz, as AAA / Max left the CPU files writable. The Odin 3 Portal's does it too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DuoFullSpeedTest {

    private class Handheld {
        val steps = mapOf(
            0 to listOf(300_000, 1_497_600, 1_843_200),
            3 to listOf(500_000, 2_073_600, 2_400_000),
            7 to listOf(600_000, 2_150_400, 2_457_600, 2_803_200),
        )
        val maker = mapOf(0 to 1_497_600, 3 to 2_073_600, 7 to 2_150_400)
        val files = steps.map { (id, s) -> max(id) to s.last() }.toMap().toMutableMap()
        val writable = files.keys.toMutableSet()
        var scripts = 0
        /** Runs once, at the first limit read after a script. */
        var afterScript: (() -> Unit)? = null

        fun max(id: Int) = "/cpu/policy$id/scaling_max_freq"
        fun limits() = steps.keys.associateWith { files.getValue(max(it)) }

        /** The maker's app: only what its permissions allow. */
        fun makerWrites() = maker.forEach { (id, khz) -> if (max(id) in writable) files[max(id)] = khz }

        fun run(script: String) {
            scripts++
            for (line in script.lines()) {
                val w = line.trim().split(' ')
                if (w[0] == "chmod" && w[2] in files) { if (w[1] == "444") writable -= w[2] else writable += w[2] }
                if (w[0] == "echo" && w.last() in files) {
                    val id = steps.keys.first { max(it) == w.last() }
                    files[w.last()] = steps.getValue(id).last { it <= w[1].toInt() }
                }
            }
        }

        fun read(path: String): String? {
            if (path in files && scripts > 0) afterScript?.let { afterScript = null; it() }
            val id = path.substringAfter("policy", "").substringBefore('/').toIntOrNull() ?: return null
            return when (path.substringAfterLast('/')) {
                "scaling_max_freq" -> files[path].toString()
                "scaling_available_frequencies" -> steps.getValue(id).joinToString(" ")
                "cpuinfo_max_freq" -> steps.getValue(id).last().toString()
                "scaling_min_freq" -> steps.getValue(id).first().toString()
                else -> null
            }
        }
    }

    private val context: Context = RuntimeEnvironment.getApplication()
    private val device = Handheld()
    private val storage = ProfileStorage(context)
    private val full = mapOf(0 to 1_843_200, 3 to 2_400_000, 7 to 2_803_200)

    private var governor: String? = null

    private fun repository(soc: String = "CQ7790S", model: String = "Retroid Pocket Duo Lite Plus"): PerformanceRepository {
        ShadowBuild.setModel(model)
        val reader = PrivilegedSysfsReader(device::read)
        return PerformanceRepository(
            detector = CpuPolicyDetector(
                fileSystem = object : SysfsFileSystem {
                    override fun listPolicyDirectories(root: String) = device.steps.keys.map { "/cpu/policy$it" }
                },
                privilegedReader = reader,
            ),
            bundledProfileProvider = BundledProfileProvider(
                readProfileJson = { null },
                socDetector = object : SocDetector() { override fun detectSocModel() = soc },
            ),
            profileStorage = storage,
            commandBuilder = PerformanceCommandBuilder(),
            rootCommandRunner = object : RootCommandRunner(context) {
                override val isAvailable = true
                override suspend fun executeScript(script: String): Result<String?> { device.run(script); return Result.success(null) }
            },
            governorController = object : GovernorController() {
                override fun setGovernor(policies: List<CpuPolicyInfo>, option: GovernorOption): String? {
                    governor = option.label
                    return option.candidates.first()
                }
            },
            settingsStorage = SettingsStorage(context),
        )
    }

    /** The clusters are cached for the whole process: other tests must not see this pretend device's. */
    @Before @After fun forgetClusters() = PerformanceRepository::class.java.getDeclaredField("processCachedPolicies").run {
        isAccessible = true
        set(null, emptyList<CpuPolicyInfo>())
    }

    private suspend fun PerformanceRepository.custom(values: Map<Int, Int>) =
        applyRawValues(values, ProfileStateResolver.MANUAL_PROFILE_ID, FloorPlan.Apply.Release)

    @Test fun `AAA Max keeps the Duo's CPU at full speed`() = runBlocking {
        repository().applyTier(PowerTier.MAX).getOrThrow()
        device.makerWrites()
        assertEquals(full, device.limits())
    }

    @Test fun `AAA Max on the Duo can go up to full speed but is not pinned there`() = runBlocking {
        repository().applyTier(PowerTier.MAX).getOrThrow()
        assertEquals("Balanced", governor)
    }

    @Test fun `AAA Max pins the Portal's CPU at full speed and AYN's mode can't lower it`() = runBlocking {
        // 2026-12-26: AYN's app lowered them to 3072 / 4089 of 3532 / 4320 MHz about six seconds into a game
        val portal = repository(soc = "CQ8725S", model = "Odin3 Portal")
        portal.applyTier(PowerTier.MAX).getOrThrow()
        device.makerWrites()
        assertEquals(full, device.limits())
        assertEquals("Performance", governor)
        assertEquals("no extra writes there", 1, device.scripts)
        portal.applyHandBack(full, FloorPlan.Apply.Release).getOrThrow()
        device.makerWrites()
        assertEquals("handed back, the limits are AYN's again", device.maker, device.limits())
    }

    @Test fun `handing the clocks back leaves the CPU to Retroid's mode, also after AAA Max`() = runBlocking {
        val repo = repository()
        repo.applyTier(PowerTier.MAX).getOrThrow()
        repo.applyHandBack(full, FloorPlan.Apply.Release).getOrThrow()
        device.makerWrites()
        assertEquals(device.maker, device.limits())
    }

    private suspend fun PerformanceRepository.powerTarget(percent: Int) =
        applyPowerTarget(currentPolicies(), percent, cpuOnly = false, floors = FloorPlan.Apply.Release).getOrThrow()

    @Test fun `Power Target at 100 percent is not slower than below it where the maker lowers the limits`() = runBlocking {
        // 2026-12-26, Duo: 98 % ran 1843 / 2361 / 2803 MHz, 100 % ran Retroid's 1497 / 2073 / 2150
        for ((soc, model) in listOf("CQ7790S" to "Retroid Pocket Duo Lite Plus", "CQ8725S" to "Odin3 Portal")) {
            forgetClusters()
            val repo = repository(soc, model)
            repo.powerTarget(98)
            device.makerWrites()
            val at98 = device.limits()
            repo.powerTarget(100)
            device.makerWrites()
            assertEquals(model, full, device.limits())
            assertTrue(model, at98.all { (id, khz) -> khz <= device.limits().getValue(id) })
            repo.applyHandBack(full, FloorPlan.Apply.Release).getOrThrow()
            device.makerWrites()
            assertEquals("$model: handed back, the limits are the maker's again", device.maker, device.limits())
        }
    }

    @Test fun `Power Target at 100 percent leaves the CPU files to the system on every other device`() = runBlocking {
        for ((soc, model) in listOf("CQ8725S" to "Odin3", "QCS8550" to "AYN Thor", "SM8750P" to "Pocket FIT Elite")) {
            forgetClusters()
            repository(soc, model).powerTarget(100)
            assertEquals(model, device.files.keys, device.writable)
        }
    }

    @Test fun `every other device's AAA Max still leaves the CPU files to the system`() = runBlocking {
        for ((soc, model) in listOf("CQ8725S" to "Odin3", "QCS8550" to "AYN Thor", "SM8750P" to "Pocket FIT Elite")) {
            forgetClusters()
            device.scripts = 0
            repository(soc, model).applyTier(PowerTier.MAX).getOrThrow()
            assertEquals(model, device.files.keys, device.writable)
            assertEquals(model, 1, device.scripts)
            assertEquals(model, "Performance", governor)
        }
    }

    @Test fun `a newer apply is neither written over nor saved over`() = runBlocking {
        val exit = repository()
        val screen = repository()
        exit.currentPolicies()
        // a game exit puts full speed back; while it reads its limits, a lower mode is picked in the app
        device.afterScript = { runBlocking { screen.custom(device.maker).getOrThrow() } }
        exit.custom(full).getOrThrow()
        assertEquals(device.maker, device.limits())
        assertEquals(device.maker, storage.lastValues.first())
    }

    @Test fun `a saved limit between two clock steps is not written again`() = runBlocking {
        repository().custom(full + (7 to 2_500_000)).getOrThrow()
        assertEquals(2_457_600, device.limits()[7])
        assertEquals(1, device.scripts)
    }
}
