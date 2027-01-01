package com.kei.pulse.data

import com.kei.pulse.root.RootSupport
import kotlin.math.roundToInt

/**
 * Resolution / render-scale control via `wm size` + `wm density`, run as root through
 * PServer. Fully reversible (`wm size reset` / `wm density reset`) and cannot harm the
 * hardware — worst case the UI looks wrong until reset or reboot. Lowering resolution is a
 * real performance lever on the GPU (fewer pixels to render).
 */
class DisplayController(
    private val run: (String) -> Result<String?> = RootSupport::runRootCommandResult,
) {
    private fun root(command: String): String? = run(command).getOrNull()

    data class DisplaySpec(val width: Int, val height: Int, val density: Int)

    fun readNative(): DisplaySpec? {
        val sizeOut = root("wm size") ?: return null
        val densOut = root("wm density").orEmpty()
        val size = Regex("Physical size:\\s*(\\d+)x(\\d+)").find(sizeOut) ?: return null
        val w = size.groupValues[1].toIntOrNull() ?: return null
        val h = size.groupValues[2].toIntOrNull() ?: return null
        val d = Regex("Physical density:\\s*(\\d+)").find(densOut)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        return DisplaySpec(w, h, d)
    }

    /**
     * The scale the screen REALLY runs at, in percent (100 = native), or null when it can't be read. Android keeps a changed
     * size through a reboot (checked on the Thor, 2026-12-21), so PULSE must read it instead of remembering it: the chip used
     * to go back to "Native" on a 75 % screen (GitHub #41). `wm size` prints the changed size on its SECOND line and a root
     * call returns only the first, hence the `tr`.
     */
    fun readScale(): Int? {
        val out = root("wm size | tr '\\n' ' '") ?: return null
        val native = longSide("Physical", out) ?: return null
        val now = longSide("Override", out) ?: return 100
        return (now * 100f / native).roundToInt()
    }

    private fun longSide(kind: String, out: String): Int? =
        Regex("$kind size:\\s*(\\d+)x(\\d+)").find(out)?.let { m ->
            maxOf(m.groupValues[1].toIntOrNull() ?: 0, m.groupValues[2].toIntOrNull() ?: 0).takeIf { it > 0 }
        }

    /**
     * percent >= 100 resets to native. Aspect ratio is preserved (both axes scaled).
     *
     * Returns whether the root command actually RAN: the call's own Result, never its text. `wm size` prints nothing when
     * it worked, which PServer hands back as "" and AYANEO's helper as null, so judging by the text said "The render
     * scale didn't change" on the AYANEO after changing it (2026-12-21 review).
     */
    fun applyScale(native: DisplaySpec, percent: Int): Boolean {
        if (percent >= 100) return reset()
        val w = (native.width.toLong() * percent / 100).toInt()
        val h = (native.height.toLong() * percent / 100).toInt()
        val d = if (native.density > 0) (native.density.toLong() * percent / 100).toInt() else 0
        val cmd = buildString {
            append("wm size ${w}x${h}")
            if (d > 0) append("; wm density $d")
        }
        val ok = run(cmd).isSuccess
        if (!ok) PulseLog.e(TAG, "render scale $percent% (${w}x$h d=$d) did not apply — the root call failed")
        else PulseLog.i(TAG, "render scale applied percent=$percent size=${w}x$h density=$d")
        return ok
    }

    fun reset(): Boolean {
        val ok = run("wm size reset; wm density reset").isSuccess
        if (!ok) PulseLog.e(TAG, "render scale reset did not apply — the root call failed")
        else PulseLog.i(TAG, "render scale reset to native")
        return ok
    }

    companion object {
        private const val TAG = "PulseDisplay"

        /** Offered render scales (percent of native). 100 = native. */
        val SCALES = listOf(100, 85, 75, 67, 50)
    }
}
