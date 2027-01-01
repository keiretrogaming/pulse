package com.kei.pulse.data

import com.kei.pulse.model.CapMechanism
import com.kei.pulse.root.RootSupport

/**
 * A real per‑app frame‑rate cap for AutoTDP targets, via Android's Game Mode plumbing. The cap holds the
 * panel at its maximum mode (lowest scanout latency) while limiting the app's rate — which clock‑trimming
 * alone cannot do — and is the mechanism behind
 * [com.kei.pulse.model.FpsEnforcementPlan]'s divisor law.
 *
 * Two firmware generations expose the SAME capability with DIFFERENT syntax (see [CapMechanism]):
 *  - **A15 / Odin ([CapMechanism.GAME_MODE_CUSTOM])**: `cmd game set --mode 4 --fps N <pkg>`; the reply
 *    echoes `fps-override: N`. The override drives panel mode selection itself (a 40 cap lifts 60→120 Hz).
 *  - **A13 / Thor + RP6 ([CapMechanism.GAME_MODE_OVERLAY])**: no mode 4 — the cap is a game‑mode
 *    INTERVENTION: `device_config put game_overlay <pkg> 'mode=2,fps=N'` (that config entry is what makes
 *    mode 2 "supported"; a bare `cmd game mode` refuses a package without one) then
 *    `cmd game mode performance <pkg>`. Clearing reverses the order: `cmd game mode standard` FIRST, then
 *    `device_config delete game_overlay`.
 *    **Plus the shell override `cmd game set --mode 2 --fps N <pkg>` ([overrideCommand]) — 2026-11-21, Thor,
 *    DroidDeck:** an app whose own `game_mode_config` says `allowGameFpsOverride=false` (DroidDeck 0.7.1, which
 *    also handles performance/battery mode itself) has the `game_overlay` fps IGNORED — the entry is written,
 *    `dumpsys game` lists no modes, no frameRateOverride, and the game ran 113-120 fps under a 60 cap. The shell
 *    override is not bound by that flag: it registered `Fps:30` / `Fps:40`, SurfaceFlinger set
 *    `frameRateOverride {uid=… 30.0}` and Megabonk paced a flat 30.0; `cmd game reset <pkg>` removed it (modes
 *    empty, no override) — so the clear now starts with that reset. A non-game refuses the override ("Game mode: 2
 *    not supported") and is not cappable on A13 at all; that refusal is logged as a warning, not a failed cap.
 *
 * **The cap is PERSISTENT SYSTEM STATE and it outlives PULSE.** A cap that fails to clear leaves the game
 * frame‑limited forever, and the app that notices ("why is my game stuck at 60?") is not PULSE. That is not
 * hypothetical: a 2026‑07‑11 dev build wrote an A13 cap and shipped `cmd game set --mode 1` as its clear —
 * INVALID syntax on A13 — so the intervention survived a rollback and pinned GameNative to 60 for thirteen
 * days while this file logged `Invalid game mode: 1` at **INFO** on every attempt and the error scan
 * reported "0 errors". Hence: every command shape is pure and test‑pinned, every reply is captured (not
 * just the first), and a refusal is classified as a refusal.
 *
 * All shell goes through [RootSupport] (PServer root); every command here is short (no inline‑length risk)
 * and issued one per call so a single failure can't hide the rest.
 */
object FrameLimiter {

    /** The exact root commands that cap [pkg] at [fps] — pure and test‑pinned (the executable spec). */
    fun capCommands(mechanism: CapMechanism, pkg: String, fps: Int): List<String> {
        val safe = pkg.shellSafe()
        if (safe.isBlank() || fps <= 0) return emptyList()
        return when (mechanism) {
            CapMechanism.GAME_MODE_CUSTOM -> listOf("cmd game set --mode 4 --fps $fps $safe")
            CapMechanism.GAME_MODE_OVERLAY -> listOf(
                "device_config put game_overlay $safe 'mode=2,fps=$fps'",
                "cmd game mode performance $safe",
            )
            CapMechanism.NONE -> emptyList()
        }
    }

    /**
     * The A13 shell override that caps an app even when its own game-mode config forbids fps overrides (see the class
     * doc; 2026-11-21 Thor experiment). Sent AFTER [capCommands] — the `game_overlay` entry is what makes mode 2
     * "supported" for an app with no config of its own. Null where the mechanism has no such step.
     */
    fun overrideCommand(mechanism: CapMechanism, pkg: String, fps: Int, shellOverride: Boolean = false): String? {
        val safe = pkg.shellSafe()
        if (!shellOverride || safe.isBlank() || fps <= 0) return null
        return if (mechanism == CapMechanism.GAME_MODE_OVERLAY) "cmd game set --mode 2 --fps $fps $safe" else null
    }

    /**
     * The exact root commands that drop the cap. A13 order matters: drop the shell override, deactivate, THEN
     * delete the config.
     */
    fun clearCommands(mechanism: CapMechanism, pkg: String, shellOverride: Boolean = false): List<String> {
        val safe = pkg.shellSafe()
        if (safe.isBlank()) return emptyList()
        return when (mechanism) {
            CapMechanism.GAME_MODE_CUSTOM -> listOf("cmd game set --mode 1 $safe")
            CapMechanism.GAME_MODE_OVERLAY -> listOfNotNull(
                "cmd game reset $safe".takeIf { shellOverride },
                "cmd game mode standard $safe",
                "device_config delete game_overlay $safe",
            )
            CapMechanism.NONE -> emptyList()
        }
    }

    /**
     * The fps the firmware acknowledged — token‑anchored on both reply shapes (A15 `fps-override: N`,
     * A13 `mode=2,fps=N`). Never a bare first‑number grab: the Odin's reply contains ``user `0``` and would
     * report a successfully‑applied 0.
     */
    fun parseAppliedFps(reply: String?): Int? {
        if (reply == null) return null
        return Regex("fps-override:\\s*(\\d+)").find(reply)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("\\bfps=(\\d+)").find(reply)?.groupValues?.get(1)?.toIntOrNull()
    }

    /**
     * Whether the firmware REFUSED the command, judged from its reply text.
     *
     * A blank/null reply is **not** a refusal: a successful `settings`/`device_config` write prints nothing,
     * and [RootSupport] already reports genuine PServer failures (health streak + a rate‑limited error). The
     * job here is the opposite miss — a reply that plainly says "no" being filed as success, which is what
     * hid the A13 clear bug.
     */
    fun isRejection(reply: String?): Boolean {
        val text = reply?.trim().orEmpty()
        if (text.isEmpty()) return false
        if (BENIGN.containsMatchIn(text)) return false
        return REJECTION.containsMatchIn(text)
    }

    /**
     * Cap [pkg] to [fps] (≤ 0 clears instead). Returns the acknowledgement text for [parseAppliedFps].
     * Every command's reply is inspected — on A13 the cap is only ACTIVATED by the second command, so
     * keeping just the first would make its failure invisible.
     */
    fun setCap(mechanism: CapMechanism, pkg: String, fps: Int, shellOverride: Boolean = false): String? {
        if (fps <= 0) {
            clear(mechanism, pkg, shellOverride)
            return null
        }
        val commands = capCommands(mechanism, pkg, fps)
        if (commands.isEmpty()) return null
        val replies = commands.map { it to RootSupport.runRootCommand(it) }.toMutableList()
        // Best effort: the shell override (A13) caps an app that forbids fps overrides; a non-game refuses it and the
        // app stays uncapped on this firmware whatever PULSE sends — a warning, not the whole cap "rejected".
        overrideCommand(mechanism, pkg, fps, shellOverride)?.let { cmd ->
            val reply = RootSupport.runRootCommand(cmd)
            if (isRejection(reply)) {
                PulseLog.w(TAG, "cap override pkg=$pkg fps=$fps refused → ${reply?.trim()?.take(80)} — not cappable on this firmware")
            } else {
                replies += cmd to reply
            }
        }
        val rejected = replies.firstOrNull { isRejection(it.second) }
        val applied = replies.firstNotNullOfOrNull { parseAppliedFps(it.second) }
        when {
            rejected != null -> PulseLog.e(
                TAG,
                "cap set pkg=$pkg fps=$fps REJECTED by [${rejected.first}] → ${rejected.second?.trim()?.take(80)} — game is UNCAPPED",
            )
            applied != null && applied != fps -> PulseLog.w(
                TAG,
                "cap set pkg=$pkg fps=$fps FLOORED to $applied by the firmware — the game will not pace at $fps",
            )
            else -> PulseLog.i(TAG, "cap set pkg=$pkg fps=$fps mech=$mechanism applied=${applied ?: "(silent)"}")
        }
        return replies.firstNotNullOfOrNull { it.second }
    }

    /**
     * Remove the cap (per‑mechanism; a no‑op on hardware with none). Returns true when every command ran and nothing
     * refused: a call that never reached the device used to count, and the cap was forgotten while still in force.
     *
     * A failed CLEAR is the worse of the two failures: the cap is per‑app and PERSISTENT, so it outlives the
     * session — and it outlives PULSE itself.
     */
    fun clear(
        mechanism: CapMechanism,
        pkg: String,
        shellOverride: Boolean = false,
        run: (String) -> Result<String?> = RootSupport::runRootCommandResult,
    ): Boolean {
        val commands = clearCommands(mechanism, pkg, shellOverride)
        if (commands.isEmpty()) return true
        val outcomes = commands.map { it to run(it) }
        outcomes.firstOrNull { it.second.isFailure }?.let { (cmd, _) ->
            PulseLog.e(TAG, "cap clear pkg=$pkg NOT SENT [$cmd] — the root call failed; it stays recorded and is cleared at the next start")
            return false
        }
        val rejected = outcomes.map { it.first to it.second.getOrNull() }.firstOrNull { isRejection(it.second) }
        if (rejected != null) {
            PulseLog.e(
                TAG,
                "cap clear pkg=$pkg REJECTED by [${rejected.first}] → ${rejected.second?.trim()?.take(80)} — the game MAY STAY frame-capped",
            )
            return false
        }
        PulseLog.i(TAG, "cap clear pkg=$pkg mech=$mechanism")
        return true
    }

    /** [needsSend]'s "the cap was cleared this session" value (a real cap is always > 0). */
    const val CLEARED = 0

    /**
     * Should the cap state [wanted] (an fps, or [CLEARED]) be sent, given what was already sent THIS session
     * ([sentThisSession]; null = nothing yet)? Only on a change. A live bias/park edit re-runs the whole
     * regulation and used to re-send the identical cap every time — and each send re-sets Android's game-mode
     * intervention, which made Nine Kings re-pace (~96 fps for a few seconds over a 60 cap) after a cap it
     * already had (Odin, 2026-11-14: the same cap sent twice 1.4 s apart). Session-scoped like the panel-rate
     * skip: every session start (and a deadman re-apply) sends for real. Pure + tested.
     */
    fun needsSend(sentThisSession: Int?, wanted: Int): Boolean = wanted != sentThisSession

    private fun String.shellSafe(): String = filter { it.isLetterOrDigit() || it == '.' || it == '_' }

    /**
     * "Failed to delete X from game_overlay" — the key was already absent, which is exactly the end state a
     * clear wants. Observed live on the Thor: `cmd game mode standard` removes the config itself, so the
     * paired `device_config delete` then finds nothing and says this on a clear that fully succeeded.
     * Checked BEFORE [REJECTION] so the generic `\bfailed\b` can't turn every game exit into a false alarm.
     * A failed *put* is untouched by this and stays a real failure — there the cap never landed.
     */
    private val BENIGN = Regex("failed to delete", RegexOption.IGNORE_CASE)

    /**
     * Refusal markers, word‑anchored so a package name that merely embeds one (`com.errorgames.x`) can't
     * trip it. Deliberately excludes anything that appears in a SUCCESS reply (`fps-override: N`,
     * `mode=2,fps=N`, blank).
     */
    private val REJECTION = Regex(
        // `exception` carries only a TRAILING boundary — the real reply is `…SecurityException:`, where a
        // leading \b would never match. It still can't fire on `com.exceptional.x`.
        "\\b(invalid|error|unsupported|failed|failure|denied)\\b|exception\\b|usage:|not supported|no such|not found",
        RegexOption.IGNORE_CASE,
    )

    private const val TAG = "PulseFrameCap"
}
