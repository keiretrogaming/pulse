package com.kei.pulse.model

/**
 * PULSE's prime limit ([PrimeLimiter]) in the cluster's max clock file. The file shows the LOWEST of everyone's limits: while
 * heat holds the cores lower, PULSE's own is not to be seen there, and it is back once they cool. So a limit counts as gone
 * only when the file was read back without it, and [mine] outlives the process: PULSE can be killed and started again in the
 * same game.
 *
 * A clock that is lower and not PULSE's own is never raised: heat protection or the user put it there.
 *
 * [run] runs a script on the device and gives back its first line (null = it failed). [remember] must have saved the clocks
 * when it returns.
 */
class PrimeLimitFile(remembered: Set<Int>, private val remember: (Set<Int>) -> Unit, private val run: (String) -> String?) {

    /** The clocks PULSE may still have in the file. */
    var mine = remembered
        private set(value) {
            if (field != value) remember(value)
            field = value
        }

    /** The clock that was read back as PULSE's limit in force; null = not known. */
    private var confirmed: Int? = null

    /**
     * Holds [path] at [khz]. The line it returns belongs into the script that sets AutoTDP's other limits again at every step;
     * null while PULSE's limit is not the one in force, then this is called again at the next step.
     */
    fun hold(path: String, khz: Int): String? {
        if (confirmed != khz) {
            confirmed = null
            val before = mine
            val lower = before.filter { it < khz }
            val there = change(path, khz, null, emptyList()).first ?: return null // only a look: nothing is saved for a write that won't be
            if (there > khz || there in lower) {
                mine = before + khz // saved first: PULSE may be killed right after the write
                val (was, now) = change(path, khz, "-gt $khz", lower)
                if (was == null || now != khz) return null
            } else if (there != khz || khz !in before) {
                return null
            }
            mine = setOf(khz)
            confirmed = khz
        }
        return "c=\$(cat $path 2>/dev/null); if [ \"\${c:-0}\" -gt $khz ]; then chmod 644 $path; echo $khz > $path; fi"
    }

    /**
     * Takes PULSE's limit off: [openKhz]. While heat hides it, nothing is written and it stays in [mine] for the next call,
     * unless this is the [last] one (the session ends): then [openKhz] goes in anyway, as AutoTDP does with its own limits.
     */
    fun free(path: String, openKhz: Int, last: Boolean = false) {
        confirmed = null
        if (mine.isEmpty()) return
        val top = mine.max()
        val (was, now) = change(path, openKhz, if (last) "-lt $top" else null, mine)
        if (was == null) return
        // Higher than anything PULSE set: someone has replaced it.
        if (was > top || (was in mine || last && was < top) && (now == openKhz || now !in mine)) mine = emptySet()
    }

    /** Writes [khz] if the clock there compares so or is one of [own]. Returns the clock before and after. */
    private fun change(path: String, khz: Int, compare: String?, own: Collection<Int>): Pair<Int?, Int?> {
        val tests = listOfNotNull(compare?.let { "[ \"\$c\" $it ]" }) + own.sorted().map { "[ \"\$c\" = $it ]" }
        val out = run(
            "c=\$(cat $path 2>/dev/null); c=\${c:-0}\n" +
                (if (tests.isEmpty()) "" else "if [ \"\$c\" != 0 ] && { ${tests.joinToString(" || ")}; }; then chmod 644 $path; echo $khz > $path; fi\n") +
                "echo \"\$c \$(cat $path 2>/dev/null)\"\n",
        )
        val clocks = out?.trim()?.split(" ")?.map { it.toIntOrNull()?.takeIf { khz -> khz > 0 } }.orEmpty()
        return clocks.getOrNull(0) to clocks.getOrNull(1)
    }
}
