package com.kei.pulse.model

/**
 * Which PC game a container app (DroidDeck, GameNative, Winlator — anything running Windows games under Wine/Proton)
 * is running right now. Android sees every game inside such an app as ONE package, so without this every game shared
 * one AutoTDP knee memory: a light game's low clocks became the next heavy game's starting point (field 2026-11-21,
 * Portal: Megabonk then Queen's Domain inside DroidDeck, one memory record).
 *
 * The game is named by the process list, read once per check through the root helper (an app cannot see another
 * app's processes): a Steam launch carries `SteamLaunch AppId=<n>` in its reaper's arguments; otherwise the game's own
 * `.exe` is the first one that isn't Wine/Steam plumbing. Nothing found = null = the package alone (today's key).
 */
object GameIdentity {
    /**
     * One line (the root helper returns only the first stdout line): every Steam AppId token and every `.exe` name in
     * the process list, de-duplicated and sorted. ~40 ms on the Portal with ~830 processes. Read-only.
     */
    const val COMMAND = "ps -A -o ARGS | grep -oiE 'SteamLaunch AppId=[0-9]+|[^\\\\/ ]+\\.exe' | sort -u | tr '\\n' ' '"

    private val STEAM = Regex("""SteamLaunch AppId=(\d+)""")

    /** Wine, Proton, Steam and crash-reporter executables — never the game itself (compared lower-case). */
    private val PLUMBING = setOf(
        "wineboot.exe", "explorer.exe", "lsass.exe", "plugplay.exe", "rpcss.exe", "services.exe", "steam.exe",
        "svchost.exe", "tabtip.exe", "winedevice.exe", "conhost.exe", "start.exe", "cmd.exe", "rundll32.exe",
        "wineconsole.exe", "winemenubuilder.exe", "winhandler.exe", "unitycrashhandler64.exe", "unitycrashhandler32.exe",
        "crashreportclient.exe", "steamwebhelper.exe", "steamerrorreporter.exe", "steamservice.exe",
        "gameoverlayui.exe", "msiexec.exe", "regedit.exe", "taskmgr.exe", "control.exe", "dllhost.exe",
        "mscorsvw.exe", "ngen.exe", "iexplore.exe", "notepad.exe", "winecfg.exe", "wmplayer.exe",
    )

    /** The game id in [processLine] (`steam:<appid>` or `exe:<name>`), or null when no game is running. */
    fun parse(processLine: String?): String? {
        if (processLine.isNullOrBlank()) return null
        STEAM.find(processLine)?.let { return "steam:${it.groupValues[1]}" }
        return processLine.split(' ')
            .asSequence()
            .map { it.trim().lowercase() }
            .filter { it.endsWith(".exe") && it.length > 4 && !it.startsWith("[") && it !in PLUMBING }
            .sorted()
            .firstOrNull()
            ?.let { "exe:$it" }
    }

    /** Apps that run PC games inside themselves: one Android package for the menus and for every game. */
    fun isContainer(pkg: String): Boolean =
        pkg == "com.droiddeck.launcher" || pkg == "app.gamenative" || pkg.contains("winlator", ignoreCase = true)

    /**
     * May AutoTDP switch idle cores off now? The user's [setting], except on a device that waits for the game
     * ([DeviceProfile.parksOnlyWithPcGame]) while [pkg] runs PC games and none is running ([gameId] null).
     */
    fun mayPark(setting: Boolean, onlyWithPcGame: Boolean, pkg: String, gameId: String?): Boolean =
        setting && !(onlyWithPcGame && isContainer(pkg) && gameId == null)

    /** The knee-memory "package" for [pkg] running [gameId] — unchanged for an app with no game identity. */
    fun scoped(pkg: String, gameId: String?): String = if (gameId == null) pkg else "$pkg#$gameId"
}
