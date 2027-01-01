package com.kei.pulse.model

import com.kei.pulse.data.FanController

/**
 * How this firmware exposes a **per-app frame-rate cap**. The two generations use DIFFERENT syntax for the
 * same capability — the long-held belief that "Android 13 has no per-app cap" was a syntax error, not a
 * missing feature (`cmd game -h` on the A13 RP6 lists `set --mode [2|3] --fps [30|45|60|90|120]`; what A13
 * rejects is the A14+ `--mode 4` form). Both are hardware-proven; see [com.kei.pulse.data.FrameLimiter]
 * for the exact commands.
 */
enum class CapMechanism {
    /** A15 / Odin: `cmd game set --mode 4 --fps N <pkg>`; reply echoes `fps-override: N`. */
    GAME_MODE_CUSTOM,

    /** A13 / Thor + RP6: the `game_overlay` game-mode INTERVENTION (a `device_config` entry + mode 2). */
    GAME_MODE_OVERLAY,

    /** Unmatched hardware — PULSE never issues a speculative cap it can't prove clears. */
    NONE,
}

/**
 * The AutoTDP controller changes of the 2026-11-21 plan ("match stock smoothness, beat stock power"). Each is a
 * separate hypothesis, switched on per device through [DeviceProfile.controllerRails] once its own A/B proves it —
 * a device without a rail runs the 1.20 controller on that path, byte for byte (the golden replays pin it).
 */
enum class ControllerRail {
    /** B3: raise/trim only the CPU clusters AutoTDP actually writes; an unwritten one is pinned at its floor. */
    RAISE_WRITTEN_ONLY,

    /** B4: the late-frame rail — late presents over the bias's budget stop the harvest and undo/raise. */
    LATE_FRAME,

    /** B5: remember each game's knee (learned floors + good caps) across sessions; decay only on evidence. */
    KNEE_MEMORY,

    /** B6: fps-regret judged on raw fps against a healthy anchor (only if B4-B5 still miss). */
    RAW_REGRET,

    /**
     * Thor field (2026-11-21): when the bias thermal ceiling's trims cannot cool the chip — the heat is in clusters
     * AutoTDP never caps (Queen's Domain pegged the Thor's perf + prime cores while the ceiling starved the 3 LITTLE
     * cores to 672 MHz and the GPU to 295 MHz: 33.5 fps vs stock 36) — give the trimmed clocks back and leave that heat
     * to the device's own thermal protection for a while. The 90 C hard trip is untouched. Thor only (by model, not
     * SoC: the RP6 shares the chip and doesn't throttle).
     */
    THERMAL_STANDDOWN,

    /**
     * Thor field (2026-11-21): every cap step lands on a DIFFERENT real clock. The Thor's GPU has 9 levels, so a 5 % step
     * often rounded to the same one (40 and 45 % are both 295 MHz); the raise was a hardware no-op, the stall latch called
     * the GPU content-capped, and Megabonk sat at 45 fps with the GPU 99 % busy. The Retroid Pocket Nova (same Adreno 740
     * table) showed the identical stall on 2026-11-22 (Thronefall: 40 -> 45 % = 295 MHz, GPU 97-99 % busy, 47-51 fps), so
     * it is the whole SD 8 Gen 2 row's: a property of the GPU's level table, not of one device.
     */
    LEVEL_STEPS,

    /**
     * Odin chip (2026-11-22): the harvest never takes the written main cluster below 55 % (the thermal trims still
     * may). Sweeps put the knee there on three games: Thronefall (Odin) 55 % 5.18 W 0.6 late/min vs 45 % 5.07 W 8.1 and
     * 35 % 4.99 W 30.0 (stock clocks 5.41 W 5.0); Queen's Domain (Portal) 55 % 8.58 W 1.9 vs 45 % 8.53 W 5.0; Megabonk
     * (11-17) 51 -> 44 % = -0.19 W for 82 -> 59 % at target. Below ~55 % the work spills onto the prime, so the last steps
     * save ~0.1 W and cost the late frames (the Thronefall A/B sat at ~1.26 GHz: 23 vs 3.3 late/min vs stock).
     */
    MAIN_FLOOR,

    /**
     * Odin chip (2026-11-23, Queen's Domain heavy city, dev sweep with the GPU free, host-graded): the written main
     * cluster stays at or under 70 % — every raise path stops there — unless its own cores are truly maxed out (>= 90 %
     * busy at the cap). Main 100 % (free up to 3.53 GHz): 75 % at 60 / 130 late/min; 70 %: 100 % / 1.9; 63 %: 100 % / 5.6;
     * 55 %: 100 % / 8.1 — at the same ~12 W. The top clocks ARE stock's Queen's stutter, and the late rail's raise-on-
     * lateness walked into them. MAIN_FLOOR's twin.
     */
    MAIN_CEILING,

    /**
     * Odin chip (2026-11-23, user decision): the bias's watt limit (Efficient 11 / Balanced 12.5 / Smooth 14 W) is a
     * TARGET the controller works toward while frames stay on time. Over it, one trim per step (never the pinned prime,
     * never below a learned floor or MAIN_FLOOR), each judged by the late rail like a harvest trim — late frames undo it
     * and learn the floor. With nothing left to try smoothly it holds and reports it (the overlay shows what the scene
     * needs); the fps target is never changed. Replaces the at-target exemption that let a heavy city float to 18-20 W
     * on Efficient (Odin, Queen's Domain) while the app still showed "11 W".
     */
    POWER_TARGET,

    /**
     * Odin chip (2026-11-23): at Android's own thermal status CRITICAL or worse, AutoTDP HOLDS — no raise, no cut — and
     * the overlay says "COOLING". In Queen's heavy city PULSE's sensors read 81-86 C while the hottest zones read 103-105 C
     * and Android reported EMERGENCY (the 90 C trip never fired). A first version CUT like that trip and the draw rose
     * 12-13 -> 14.5-16.7 W (the work moved onto the never-capped prime, the hottest cores). SEVERE: the other rules decide.
     */
    ANDROID_THERMAL,

    /**
     * Odin chip (2026-11-24, user-approved plan "heat-aware AutoTDP"): the bias watt limit HELD, the way laptop chips hold
     * theirs (Intel PL1/PL2/Tau, AMD STAPM) — on a slow average of the draw ([com.kei.pulse.model.ThermalBudget]) with a
     * burst allowance while that average is under the limit — and lowered while Android reports CRITICAL or forecasts
     * severe heat (Linux IPA's idea). Replaces POWER_TARGET's soft rule when on. Portal, Queen's heavy city vs true stock:
     * the soft 11 W target let a 17 W scene heat-soak to CRITICAL ~70 % of the time (fan floor 100 %, leakage) — 17.05 W
     * vs stock's 16.41 W.
     */
    THERMAL_BUDGET,

    /**
     * AYANEO Pocket FIT Elite only (2026-12-29, owner's choice): its prime cores sat at their limit all the time in Queen's
     * Domain, 13 W against the Odin's 9. An adaptive limit for them, beside the controller ([PrimeLimiter]), which ignores
     * this rail. Not for the Odin 3 and Portal: there the prime moves freely, and a prime limit saved nothing (2026-11-22).
     */
    PRIME_LIMIT,
    ;

    companion object {
        /** `A,B` / `none` / blank -> a set; unknown names are dropped (an override file can't break a session). */
        fun parseList(text: String?): Set<ControllerRail> =
            text.orEmpty().split(',', ' ', '\n').mapNotNull { n -> entries.firstOrNull { it.name == n.trim().uppercase() } }.toSet()

        /** The `rails=` session-header token: names in declaration order, or `none`. */
        fun label(rails: Set<ControllerRail>): String =
            entries.filter { it in rails }.joinToString(",") { it.name }.ifEmpty { "none" }
    }
}

/**
 * Per-device hardware invariants as DATA — the single source for facts that used to live as scattered
 * `ro.soc.model` string checks. Every row is pinned by `DeviceProfilesTest`, and the test also asserts the
 * consumers ([PerAppConfig.fpsTargetsFor], `AutoTuneController.appliesOdinPowerTuning`) agree with the table,
 * so a device fact can't silently drift between call sites. The recurring field-bug class this kills:
 * an assumption that's true on the Odin but false on the Thor/RP6 baked into imperative code.
 */
data class DeviceProfile(
    val name: String,
    /**
     * The `fan_mode` PULSE hands the fan to when RELEASING management (the managed→unmanaged edge).
     * Vendor Smart everywhere today — the adaptive, thermally safe mode the rest of PULSE also restores
     * (game-exit snapshot, Custom-stop, revert-to-stock). NOT a claim about the vendor's boot default
     * (the Thor reportedly boots Sport — unverified; PULSE never touches a fan it wasn't managing).
     */
    val fanReleaseMode: Int,
    /**
     * The prime cluster ignores a lower `scaling_max` mid-game (vendor floor): capping it sheds no heat or
     * power — only parking does, and thermal trims must skip it. True on the Odin's Q8; the SD 8 Gen 2's
     * prime genuinely scales (595→3187 MHz confirmed by log).
     *
     * **Caveat (2026-11-14) — the claim is UNPROVEN:** it was formed while AutoTDP's prime max write never
     * reached the hardware at all (PServer ran only the first ~256 bytes of the joined command, so only the
     * prime MIN write landed). It no longer gates the cap path: AutoTDP writes a CPU max only to the first
     * cluster on every device ([com.kei.pulse.data.AutoTuneController.autoTdpMaxWriteIds]). Re-measure in 1.21.
     */
    val primeIsVendorFloored: Boolean,
    /** Odin-tuned watt cap + prime-walled settle apply (tight ~13–14 W chassis, vendor-floored prime). */
    val appliesOdinPowerTuning: Boolean,
    /** Which per-app fps-cap syntax this firmware speaks ([CapMechanism]). */
    val capMechanism: CapMechanism,
    /**
     * FALLBACK panel modes, used only when the live `Display.supportedModes` read is unavailable (a null
     * context in unit tests / legacy construction). The real grid always comes from the hardware — this
     * table exists so an unreadable panel degrades to something conservative rather than to an empty chip
     * row. Never treat it as the authority: it is exactly the kind of hand-written device fact that has
     * been wrong twice (`SD8GEN2` claimed a 90 Hz mode the RP6 does not have).
     */
    val panelRates: List<Int>,
    /** The AutoTDP [ControllerRail]s this device runs (each added only after its own on-device A/B). */
    val controllerRails: Set<ControllerRail> = emptySet(),
    /**
     * [CapMechanism.GAME_MODE_OVERLAY] only: also send the A13 shell override `cmd game set --mode 2 --fps N` (and clear
     * with `cmd game reset` first). An app's own `game_mode_config` can forbid the overlay fps (DroidDeck does:
     * `allowGameFpsOverride=false`, so the overlay cap is silently ignored). Set and clear proven on the AYN Thor
     * (2026-11-21) and the Retroid Pocket Nova (2026-11-22: `frameRateOverride {uid=10130 frameRateHz=60.0}` after the
     * set, `mFrameRateOverrides=[]` after the reset).
     */
    val a13ShellFpsOverride: Boolean = false,
    /**
     * AutoTDP writes the first CPU cluster's `scaling_max` (false = no CPU cluster at all: the GPU ceiling, prime
     * parking and the fps cap remain). Thor A/Bs vs stock clocks (2026-11-22): the SD 8 Gen 2's LITTLE cluster runs
     * DroidDeck's Wine threads at its 2016 MHz max under stock, and ANY cap there (even 75 %) doubled Coffee Talk's
     * late frames (11.8 vs 5.1/min) for no watt saving (4.39 vs 4.35 W); left alone, Coffee Talk (5.3 vs 4.8/min,
     * 4.46 vs 4.45 W) and Thronefall (45.6 vs 42.0/min, 9.23 vs 9.24 W) both matched stock.
     */
    val autoTdpWritesCpuMax: Boolean = true,
    /**
     * Caps MEASURED not to pace on this device even though a panel mode divides them — never offered or sent. Each entry
     * needs an on-device measurement with the clocks free (see [POCKET_FIT_ELITE]); the grid itself stays derived.
     */
    val unpacedCaps: Set<Int> = emptySet(),
    /**
     * Whether the vendor's own mode switch changes the CPU governor under a running AutoTDP session, so PULSE puts the
     * session's governor back on drift ([GovernorHold]). True only where it was measured: AYANEO's mode button sets
     * powersave/performance/schedutil/WALT (2026-11-27); AYN's modes leave the governor alone (Odin, measured twice).
     */
    val holdsSessionGovernor: Boolean = false,
    /**
     * The vendor keeps its own performance modes in a file PULSE can read ([AyaneoModes]), so between games the clocks go
     * back to the vendor's CURRENT mode (its CPU caps and governor, left writable so its mode button works) instead of to
     * PULSE's capture. AYANEO only (2026-12-04); AYN's modes only raise floors and keep no such file.
     */
    val followsVendorModes: Boolean = false,
    /**
     * Between games, while PULSE is on, the CPU runs `walt` where the vendor's mode would put `schedutil`
     * ([GovernorHold.betweenGames]); with PULSE off or closed the vendor's own governor comes back. AYANEO only (the
     * owner's choice, 2026-12-21): the AYN and Retroid devices run walt from the factory.
     */
    val waltBetweenGames: Boolean = false,
    /**
     * The vendor's display service leaves Qualcomm's CPU floor stuck at the top, and restarting the perf2 HAL clears it
     * ([StuckFloor]). AYANEO Pocket FIT Elite only (video-mode panel, 2026-11-30); no AYN or Retroid row may ever restart a
     * vendor service — the Odin 3 runs the same service on a command-mode panel and never hits the leak.
     */
    val clearsStuckVendorFloor: Boolean = false,
    /**
     * AutoTDP may switch the idle prime cores off inside an app that runs PC games only while one runs
     * ([GameIdentity.mayPark]). Wine asks once, at its start, which cores there are, and keeps every game process to them:
     * Queen's Domain, started while DroidDeck's quiet menu had cores 6-7 off, stayed on 0-5 for good (2026-12-29: main cores
     * at 100 %, 15-19 W, 90 C). AYANEO only so far (the owner's choice); every device has the same rule and the same risk.
     */
    val parksOnlyWithPcGame: Boolean = false,
    /**
     * The vendor's performance mode writes its own, lower CPU and GPU limits when apps switch, sometimes in the moment PULSE
     * has the files open for its own ([VendorModeLimits]). Retroid Pocket Duo Lite Plus only (2026-12-22); AYN's modes only
     * raise floors.
     */
    val vendorModeLowersLimits: Boolean = false,
    /**
     * AAA / Max leaves the CPU limits read-only ([VendorModeLimits.locksCpu]), because the maker's app was seen writing its
     * own lower ones into the open files: the Duo Lite Plus (2026-12-22, 1497 / 2073 / 2150 of 1843 / 2400 / 2803 MHz) and the
     * Odin 3 Portal (2026-12-26, fw .259: 3072 / 4089 of 3532 / 4320 MHz about 6 s into a game, at 64 C with nothing cooling).
     */
    val fullSpeedLocksCpu: Boolean = false,
    /**
     * The governor AAA / Max sets ([GovernorController.OPTIONS] label). "Balanced" on the Duo Lite Plus (the user's choice,
     * 2026-12-26): the CPU may go up to full speed but is not held there. Everywhere else Performance, see PowerTierTest.
     */
    val maxTierGovernor: String? = PowerTier.MAX.governorLabel,
) {
    /** The governor a preset [tier] sets on this device; null = it sets none (Custom). */
    fun governorLabel(tier: PowerTier): String? = if (tier == PowerTier.MAX) maxTierGovernor else tier.governorLabel
}

object DeviceProfiles {

    /** AYN Odin 3 — Dragonwing Q8 (`CQ8725S`), Adreno 830, 60/120 Hz panel. All rows hardware-verified. */
    val ODIN3 = DeviceProfile(
        name = "AYN Odin 3 (Dragonwing Q8)",
        fanReleaseMode = FanController.SMART,
        primeIsVendorFloored = true,
        appliesOdinPowerTuning = true,
        capMechanism = CapMechanism.GAME_MODE_CUSTOM,
        panelRates = listOf(60, 120),
        // THERMAL_STANDDOWN (2026-11-22, Portal, Queen's Domain heavy city): the 82 C ceiling and the 11 W power ceiling
        // cut the main cluster the game was bound on to 1.15 GHz (past MAIN_FLOOR) for -1.1 W and no cooling — 68 % at
        // target vs stock's 99 %. Under the rail neither ceiling cuts a domain that carries the game (AutoTuneOdinHeatTest).
        controllerRails = setOf(
            ControllerRail.RAISE_WRITTEN_ONLY, ControllerRail.LATE_FRAME, ControllerRail.KNEE_MEMORY, ControllerRail.MAIN_FLOOR,
            ControllerRail.THERMAL_STANDDOWN,
            // ANDROID_THERMAL (2026-11-23, Odin heavy city: Android EMERGENCY while PULSE's sensors read 81-86 C) —
            // AutoTunePowerTargetTest. THERMAL_BUDGET (2026-11-24) replaces POWER_TARGET's soft rule: the Portal's heavy city
            // heat-soaked into CRITICAL ~70 % of the time under it (17.05 W vs true stock's 16.41 W) — the limit is now HELD
            // on a slow average with a burst allowance, and lowered at CRITICAL (AutoTuneThermalBudgetTest, ClosedLoopHeatSimTest)
            ControllerRail.ANDROID_THERMAL, ControllerRail.THERMAL_BUDGET,
            // MAIN_CEILING (2026-11-23, Queen's heavy-city sweep: main 100 % = stock's stutter, 70 % = 1.9 late/min)
            ControllerRail.MAIN_CEILING,
        ),
    )

    /** AYN Odin 3 Portal: an [ODIN3] in every rule but one. The Odin 3 (fw .187) kept its AAA / Max limits where checked. */
    val ODIN3_PORTAL = ODIN3.copy(name = "AYN Odin 3 Portal (Dragonwing Q8)", fullSpeedLocksCpu = true)

    /**
     * AYN Thor + Retroid Pocket 6 + Retroid Pocket Nova — SD 8 Gen 2 (`QCS8550`), Adreno 740, Android 13. The MAIN panels
     * report exactly `{60, 120}` (RP6 measured 2026-07-24 via `Display.supportedModes`) — there is no 90 Hz
     * mode on either, contrary to every earlier note in this project.
     */
    // Controller rails (Phase 4, 2026-11-22, Retroid Pocket Nova, Thronefall in DroidDeck, EFFICIENT 60, 12 x 90 s
    // host-graded vs the Custom tier): the 1.20 controller harvested the busy GPU to 295-348 MHz (88-95 % busy) — 74 % at
    // target, 111 late/min vs stock 22, p10 57.5 vs 59.4, -0.07 W (n.s.); the Odin rails held 100 % vs 99.7, late 27 vs
    // 25 (n.s.), p10 equal, +0.02 W (n.s.). Stock smoothness at stock power, where the old controller lost both ways.
    val SD8GEN2 = DeviceProfile(
        name = "SD 8 Gen 2 (AYN Thor / Retroid Pocket 6 / Retroid Pocket Nova)",
        fanReleaseMode = FanController.SMART,
        primeIsVendorFloored = false,
        appliesOdinPowerTuning = false,
        capMechanism = CapMechanism.GAME_MODE_OVERLAY,
        panelRates = listOf(60, 120),
        controllerRails = setOf(
            ControllerRail.RAISE_WRITTEN_ONLY, ControllerRail.LATE_FRAME, ControllerRail.KNEE_MEMORY, ControllerRail.LEVEL_STEPS,
        ),
        a13ShellFpsOverride = true,
        autoTdpWritesCpuMax = false,
    )

    /**
     * AYANEO Pocket FIT Elite — Snapdragon 8 Elite (`SM8750P`), Adreno 830, Android 16, 60/90/120/144 Hz panel. Root
     * comes through AYANEO's own helper ([com.kei.pulse.root.XsuRoot]), not PServer. Its CPU and GPU tables are
     * identical to the Odin's Dragonwing Q8 (recon 2026-11-26: policy0 384–3532 MHz x6, policy6 1017–4320 MHz x2,
     * kgsl 14 levels 160–1100 MHz), so it starts on the Odin chip's controller rails and power tuning; the frame cap is
     * the A15/A16 custom game mode (`cmd game set --fps`). Re-check the watt numbers against this chassis on-device.
     */
    val POCKET_FIT_ELITE = DeviceProfile(
        name = "AYANEO Pocket FIT Elite (Snapdragon 8 Elite)",
        fanReleaseMode = FanController.SMART,
        primeIsVendorFloored = false,
        appliesOdinPowerTuning = true,
        capMechanism = CapMechanism.GAME_MODE_CUSTOM,
        panelRates = listOf(60, 90, 120, 144),
        controllerRails = ODIN3.controllerRails + ControllerRail.PRIME_LIMIT,
        // Measured 2026-11-26 (Nine Kings, its own fps limit off, PULSE off so the clocks were free, the display's own
        // measured_fps): every cap held within ~1 fps at its panel mode (30/40/60/120 @120, 36/48/72/144 @144, 90 @90)
        // EXCEPT 45 @90 Hz: 39.7-43.4 over 15 s, while 30 @90 held 29.5 and the game rendered 89.5 uncapped at 90.
        unpacedCaps = setOf(45),
        holdsSessionGovernor = true,
        followsVendorModes = true,
        waltBetweenGames = true,
        clearsStuckVendorFloor = true,
        parksOnlyWithPcGame = true,
    )

    /** Unknown hardware: conservative — Smart release, no watt cap/settle, and NO cap writes at all. */
    val UNKNOWN = DeviceProfile(
        name = "Unknown device",
        fanReleaseMode = FanController.SMART,
        primeIsVendorFloored = false,
        appliesOdinPowerTuning = false,
        capMechanism = CapMechanism.NONE,
        panelRates = listOf(60),
    )

    /**
     * Retroid Pocket Duo Lite Plus (Dragonwing `CQ7790S`, two built-in screens, both fixed at 60 Hz). Unknown-hardware
     * clock rules (no watt cap, no settle, no clock table of another chip), plus Android's per-app fps cap
     * (`cmd game set --mode 4`): 30 held 29.95 fps on 9 Kings with both panels at 60 Hz (2026-12, Codex's C3 run). Both
     * screens are left to Android: PULSE writes no refresh setting there ([com.kei.pulse.data.RefreshRateController]).
     * Matched by the exact product model AND the chip, so another CQ7790S device stays [UNKNOWN].
     */
    val DUO_LITE_PLUS = UNKNOWN.copy(
        name = "Retroid Pocket Duo Lite Plus (Dragonwing CQ7790S)",
        capMechanism = CapMechanism.GAME_MODE_CUSTOM,
        vendorModeLowersLimits = true,
        fullSpeedLocksCpu = true,
        maxTierGovernor = PowerTier.BALANCED.governorLabel,
    )

    /** Resolve by `ro.soc.model` (the gating key everywhere in PULSE); null/unknown ⇒ [UNKNOWN]. */
    fun forSoc(socModel: String?): DeviceProfile = forDevice(socModel) { android.os.Build.MODEL }

    /** [forSoc] with the product model given; it is read only for a chip two devices share (CQ8725S, CQ7790S). */
    fun forDevice(socModel: String?, productModel: () -> String?): DeviceProfile = when (socModel?.trim()?.uppercase()) {
        "CQ8725S" -> if (isOdin3Portal(runCatching(productModel).getOrNull())) ODIN3_PORTAL else ODIN3
        "QCS8550" -> SD8GEN2
        "SM8750P" -> POCKET_FIT_ELITE
        "CQ7790S" -> if (isDuoLitePlus(runCatching(productModel).getOrNull())) DUO_LITE_PLUS else UNKNOWN
        else -> UNKNOWN
    }

    /** The AYN Odin 3 Portal (`ro.product.model` "Odin3 Portal"). */
    fun isOdin3Portal(productModel: String?): Boolean = productModel?.trim().equals("Odin3 Portal", ignoreCase = true)

    /** The Retroid Pocket Duo Lite Plus (`ro.product.model`). */
    fun isDuoLitePlus(productModel: String?): Boolean =
        productModel?.trim().equals("Retroid Pocket Duo Lite Plus", ignoreCase = true)

    /**
     * Devices with a SECOND BUILT-IN panel (the Thor's "Screen-2"), keyed on `ro.product.model` — the SoC
     * can't distinguish the Thor from the RP6 (both QCS8550), so this is the table's first product-model
     * key. On such devices the GLOBAL `peak/min_refresh_rate` settings write makes the vendor framework
     * request an invalid mode on the second panel (it freezes; a suspend/resume can wedge both panels
     * until reboot), so [com.kei.pulse.data.RefreshRateController] routes them to the per-display
     * `cmd display set-user-preferred-display-mode` path. `startsWith` so an "AYN Thor Pro/Max" matches.
     * One of TWO detection prongs — the runtime "Screen-2" display-name check covers renamed models.
     */
    fun hasDualInternalDisplays(productModel: String?): Boolean =
        productModel?.trim()?.startsWith("AYN Thor", ignoreCase = true) == true

    /**
     * Controller rails a device gets by its PRODUCT model on top of its SoC row ([DeviceProfile.controllerRails]):
     * [ControllerRail.THERMAL_STANDDOWN] on the SD 8 Gen 2 units SEEN starving clocks at the bias ceiling — the AYN Thor
     * (Queen's Domain / Thronefall, 2026-11-21) and the Retroid Pocket Nova (Queen's Domain, 2026-11-22: 7-22 ceiling
     * trims per 90 s block against 12-17 lockout raises, the LITTLE cluster swinging 35-100 %, then the 81 %-busy GPU cut
     * to 295-475 MHz while the heat sat in the never-capped perf + prime at 84-94 %). Keyed on the model, not the SoC:
     * the RP6 is the user's report of a unit that runs cool, and has no on-device evidence either way.
     */
    fun modelRails(productModel: String?): Set<ControllerRail> =
        if (hasDualInternalDisplays(productModel) || isRetroidPocketNova(productModel)) setOf(ControllerRail.THERMAL_STANDDOWN)
        else emptySet()

    /** The Retroid Pocket Nova (`ro.product.model` "Retroid Pocket Nova"): an SD 8 Gen 2 unit, single panel. */
    fun isRetroidPocketNova(productModel: String?): Boolean =
        productModel?.trim()?.startsWith("Retroid Pocket Nova", ignoreCase = true) == true
}
