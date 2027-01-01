package com.kei.pulse.model

/**
 * Master off means hands off. With PULSE's master switch off, nothing PULSE starts may write the clocks: the boot
 * "apply last profile" and the sleep profile (apply at screen-off, restore at wake) both did in 2.0.5, because they
 * checked only their own switch (found in the 2026-12-21 reviews of Codex's 2.0.6 work). Pure, so the rule is tested.
 */
object MasterGate {

    /**
     * Re-apply the last applied clocks at boot: only on a real boot, with the setting on and PULSE on, and not when AutoTDP is
     * the mode: it starts each game from open clocks.
     */
    fun bootApplies(isBoot: Boolean, settings: AppSettings): Boolean =
        isBoot && settings.pulseEnabled && settings.applyLastProfileOnBoot && !settings.autoTdpDefaultEnabled

    /** Run the sleep-profile monitor (it writes clocks at screen-off and wake). */
    fun sleepMonitorRuns(settings: AppSettings): Boolean =
        settings.pulseEnabled && settings.sleepProfileEnabled

    /** Apply the sleep profile at screen-off. */
    fun sleepApplies(settings: AppSettings): Boolean =
        sleepMonitorRuns(settings) && settings.sleepProfileId != null

    /** Write a fan mode the user just picked? While PULSE is off it is only saved: nothing would drive or hand back the fan. */
    fun pickReachesDevice(settings: AppSettings): Boolean = settings.pulseEnabled

    /** Put the pre-sleep clocks back at wake. */
    fun wakeRestores(settings: AppSettings): Boolean = sleepMonitorRuns(settings)
}
