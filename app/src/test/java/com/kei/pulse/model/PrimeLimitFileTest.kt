package com.kei.pulse.model

import com.kei.pulse.root.HostShell
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The scripts run in a real shell on a file that works like the kernel's: it shows the lower of the limit written last and heat's. */
class PrimeLimitFileTest {

    @get:Rule val folder = TemporaryFolder()
    private val file by lazy { File(folder.root, "scaling_max_freq") }
    private val path get() = HostShell.shPath(file)
    private var written = TOP
    private var heat = TOP
    private var rootWorks = true
    private var saved = emptySet<Int>()

    /** What the cores may really reach. */
    private val inForce get() = minOf(written, heat)

    private fun pulse() = PrimeLimitFile(saved, { saved = it }) { script -> if (rootWorks) shell(script) else null }

    private fun shell(script: String): String {
        file.writeText("$inForce\n")
        // Every write counts, also one of the clock that is there already.
        val seen = HostShell.run(script.replace("> $path", "> $path.new"), folder.root).stdout
        val new = File("${file.path}.new")
        if (!new.exists()) return seen.lines().first()
        written = new.readText().trim().toInt()
        new.delete()
        return "${seen.substringBefore(' ')} $inForce"
    }

    private fun PrimeLimitFile.holdFor(steps: Int, khz: Int) = repeat(steps) { hold(path, khz)?.let(::shell) }

    @Test fun `set, changed both ways and taken off`() {
        val pulse = pulse()
        for (khz in listOf(3_072_000, 2_649_600, 3_513_600)) {
            assertNotNull(pulse.hold(path, khz))
            assertEquals(khz, inForce)
        }
        pulse.free(path, TOP)
        assertEquals(TOP, inForce)
        assertEquals(emptySet<Int>(), saved)
    }

    @Test fun `a PULSE that was killed and started again raises and removes the old limit`() {
        pulse().hold(path, 2_649_600)
        pulse().hold(path, 3_072_000)
        assertEquals(3_072_000, inForce)
        pulse().free(path, TOP)
        assertEquals(TOP, inForce)
    }

    @Test fun `taken off while heat hides it, it is gone once the cores cool`() {
        val pulse = pulse()
        pulse.hold(path, 3_072_000)
        heat = 2_246_400
        pulse.free(path, TOP)
        assertEquals("not forgotten", setOf(3_072_000), saved)
        heat = TOP
        pulse.free(path, TOP)
        assertEquals(TOP, inForce)
        assertEquals(emptySet<Int>(), saved)
    }

    @Test fun `raised while heat hides it, the higher limit is in force once the cores cool`() {
        val pulse = pulse()
        pulse.hold(path, 2_649_600)
        heat = 2_246_400
        pulse.holdFor(3, 3_283_200)
        assertEquals(2_246_400, inForce)
        heat = TOP
        pulse.holdFor(1, 3_283_200)
        assertEquals(3_283_200, inForce)
    }

    @Test fun `a game that ends while heat hides the limit leaves nothing behind`() {
        val pulse = pulse()
        pulse.hold(path, 3_072_000)
        heat = 2_246_400
        pulse.free(path, TOP, last = true)
        assertEquals("the heat's own limit stays", 2_246_400, inForce)
        heat = TOP
        assertEquals(TOP, inForce)
        assertEquals(emptySet<Int>(), saved)
    }

    /** 3.28 GHz was PULSE's own limit earlier in this game. Now the handheld's heat protection writes it. */
    @Test fun `heat protection that picks a clock PULSE used before is not raised`() {
        val pulse = pulse()
        pulse.holdFor(2, 3_283_200)
        pulse.holdFor(2, 3_801_600)
        written = 3_283_200
        pulse.holdFor(5, 3_801_600)
        assertEquals(3_283_200, inForce)
    }

    @Test fun `a lower clock that is not PULSE's stays, and is not claimed`() {
        written = 2_246_400
        val pulse = pulse()
        assertNull(pulse.hold(path, 3_072_000))
        pulse.free(path, TOP, last = true)
        assertEquals(2_246_400, inForce)
    }

    @Test fun `a failed root call is tried again`() {
        val pulse = pulse()
        rootWorks = false
        assertNull(pulse.hold(path, 3_072_000))
        rootWorks = true
        assertNotNull(pulse.hold(path, 3_072_000))
        assertEquals(3_072_000, inForce)
        rootWorks = false
        pulse.free(path, TOP, last = true)
        assertEquals(setOf(3_072_000), saved)
        rootWorks = true
        pulse.free(path, TOP)
        assertEquals(TOP, inForce)
    }

    private companion object { const val TOP = 4_320_000 }
}
