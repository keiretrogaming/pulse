package com.kei.pulse.appwatch

/**
 * Pure classification of whether a foreground package is a "neutral" system surface — one PULSE never
 * tunes and never draws the OSD over (PULSE itself, systemui, any Settings app, a home launcher, an IME).
 *
 * Extracted from [ForegroundAppMonitorService.isNeutralForeground] so the package-name rules are unit
 * testable (the service method also short-circuits on the stateful `uiInForeground`, which stays there).
 * This is the guard behind two leaks fixed historically: the OSD popping up / the global-default AutoTDP
 * binding over a Settings screen instead of treating it as Android UI.
 */
object ForegroundClassifier {

    /**
     * A Settings surface. Covers AOSP Settings and its search activity (`com.android.settings`,
     * `com.android.settings.intelligence`) AND the **vendor** Settings apps the AYN/Retroid devices ship,
     * which are NOT under the AOSP prefix — the Odin's is `com.odin.settings` (class `com.ro.settings.*`),
     * and the sibling devices use the same `*.settings` vendor convention. Matching the `.settings` suffix
     * neutralizes all of them without needing each device's exact package hard-coded.
     */
    fun isSettingsPackage(pkg: String): Boolean =
        pkg.startsWith("com.android.settings") || pkg.endsWith(".settings")

    /** `android.view.Display.DEFAULT_DISPLAY` — the main panel, where games run. Inlined so this stays JVM-pure. */
    const val MAIN_DISPLAY_ID = 0

    /**
     * Whether PULSE's own resumed UI, shown on display [uiDisplayId], hides the screen the game is on — the
     * service's `uiInForeground` short-circuit (every foreground reads neutral, so no OSD, no Quick Access combo,
     * no global-default bind). True only on the MAIN display. 2026-11-15, Thor: PULSE open on Screen-2 (display
     * 4) left Subnautica on the main panel reading `neutral=true` for the whole session. A null (unreadable)
     * display keeps the old rule. Single-screen devices always show PULSE on display 0, so they are unchanged.
     */
    fun uiCoversForeground(uiDisplayId: Int?): Boolean = uiDisplayId == null || uiDisplayId == MAIN_DISPLAY_ID

    /**
     * Root command printing the MAIN display's top resumed activity as ONE line (PServer returns only the first
     * stdout line). Dual-panel devices only: UsageEvents carry no display, so an app resumed on the Thor's
     * Screen-2 (PULSE itself, a guide, Discord) read as the new foreground and ended the main-screen game's
     * session (2026-11-15). `dumpsys` lists displays in any order; the range ends at the next display header.
     */
    const val MAIN_DISPLAY_TOP_CMD =
        "dumpsys activity activities 2>/dev/null | sed -n '/^Display #0/,/^Display #[1-9]/p' | grep -m1 topResumedActivity"

    private val TOP_RESUMED = Regex("""topResumedActivity=ActivityRecord\{\S+ u\d+ ([^/\s}]+)/""")

    /** The package in a `topResumedActivity=ActivityRecord{… u0 pkg/cls …}` line; null when absent/unparseable. */
    fun parseTopResumedPackage(line: String?): String? =
        line?.let { TOP_RESUMED.find(it)?.groupValues?.get(1) }

    /**
     * True if [pkg] is a neutral system surface given the dynamically-resolved [homePackages] / [imePackages]
     * sets and the app's own [selfPackage]. [systemUiPackages] is the static shell set (systemui, etc.).
     */
    /**
     * [hasLauncherEntry] is the PRINCIPLED half of the rule: a package the user cannot launch from a
     * launcher is a system surface, not an app to tune. The named sets above are a denylist of surfaces
     * that had already bitten — `com.android.settings.intelligence`, then `com.odin.settings`, then (found
     * by the first field use of Share diagnostics) `com.android.intentresolver`, the Android share sheet,
     * which PULSE bound AutoTDP to and drew the OSD over on every share action device-wide. The permission
     * dialog and the package installer were the same gap. None of them has a launcher entry, so this one
     * rule covers them and the next unknown one without naming any. The named sets stay: Settings, home
     * screens and keyboards DO have launcher / home entries and still need them.
     *
     * Defaults to true (= "tunable, as before") so an unknown answer can never widen neutrality by accident.
     *
     * [homeIsGameEnvironment] narrows ONLY the home clause: a home app that Android classes as a GAME is a game
     * environment, not a launcher. DroidDeck (2026-11-14) runs Steam + Proton inside its own app and is commonly
     * set as the HOME app, so its PC games read as "home" and PULSE hid the OSD and the Quick Access bar over
     * them. Defaults to false (= the old "every home is neutral"), and it never touches any other clause.
     */
    fun isNeutralPackage(
        pkg: String,
        selfPackage: String,
        systemUiPackages: Set<String>,
        homePackages: Set<String>,
        imePackages: Set<String>,
        hasLauncherEntry: Boolean = true,
        homeIsGameEnvironment: Boolean = false,
    ): Boolean =
        pkg == selfPackage ||
            pkg in systemUiPackages ||
            isSettingsPackage(pkg) ||
            (pkg in homePackages && !homeIsGameEnvironment) ||
            pkg in imePackages ||
            !hasLauncherEntry

    /**
     * True when a resumed activity is the home screen of a device's SECOND built-in panel. On the AYN Thor
     * a wake can deliver Screen-2's `…SecondaryHomeActivity` RESUMED event AFTER the main-screen game's, so
     * "the latest resumed package" read as the launcher, the watcher classified the foreground as neutral,
     * and AutoTDP + the OSD silently unbound mid-game. That activity never represents the main screen's
     * foreground, so the foreground read skips it (dual-panel devices only — the caller gates).
     *
     * Matches the classes the system resolves for `CATEGORY_SECONDARY_HOME` ([knownSecondaryHomeClasses])
     * and, as a fallback when that lookup is empty, the vendor naming convention captured on the Thor.
     */
    fun isSecondaryHomeActivity(className: String?, knownSecondaryHomeClasses: Set<String>): Boolean {
        if (className.isNullOrEmpty()) return false
        return className in knownSecondaryHomeClasses || className.contains("SecondaryHome")
    }

    /**
     * True for the panel the Quick Settings tile opens: it is drawn over whatever is in front, like the pull-down it came
     * from, so resuming it is not a change of foreground app. (Read as PULSE's own UI it ended the game's session.)
     */
    fun isTilePanelActivity(className: String?): Boolean = className == TILE_PANEL_ACTIVITY

    private const val TILE_PANEL_ACTIVITY = "com.kei.pulse.TileControlActivity"
}
