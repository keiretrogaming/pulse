package com.kei.pulse.appwatch

import android.os.Binder
import android.os.Parcel
import com.kei.pulse.root.HostShell
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * An AYN Odin 3 on the PC, for running PULSE's real background service: it answers as the firmware's `PServerBinder`, so
 * every command goes through all of PULSE's own code and is then really run by a shell on files under [root].
 * Clocks, GPU levels and governors are the ones read off an Odin 3 (2026-12-10). Like the real one:
 *  - only the first 242 characters of an inline command run, and only the first line of the answer comes back;
 *  - setting the fan mode throws the fan speed to 50 % and gives the fan power, with the screen off too;
 *  - the fan loses its power when the screen goes off, and gets it back when it comes on;
 *  - a cluster whose cores are all switched off has no clock files.
 */
class PretendOdin(private val root: File) : Binder() {

    val commands = CopyOnWriteArrayList<String>()

    /** False = the handheld refuses to lift an fps limit. */
    @Volatile var liftsFpsLimits = true

    /** The GPU always runs at the top speed it is allowed. */
    @Volatile var gpuAtItsLimit = false

    /** How busy each core is, 0-100. */
    @Volatile var coreLoad = List(8) { 20 }

    private val here = HostShell.shPath(root)
    @Volatile private var switchedOff = false
    private var jiffies = 0L
    private val busyJiffies = LongArray(8)

    init {
        for ((id, cores, steps) in listOf(Triple(0, "0 1 2 3 4 5", MAIN_STEPS), Triple(6, "6 7", PRIME_STEPS))) {
            val dir = "$CPU/cpufreq/policy$id"
            set("$dir/affected_cpus", cores)
            set("$dir/related_cpus", cores)
            set("$dir/scaling_available_frequencies", steps.joinToString(" "))
            set("$dir/cpuinfo_max_freq", steps.last())
            set("$dir/scaling_max_freq", steps.last())
            set("$dir/scaling_min_freq", steps.first())
            set("$dir/scaling_cur_freq", steps[4])
            set("$dir/scaling_governor", "walt")
            set("$dir/scaling_available_governors", "walt conservative powersave performance schedutil")
        }
        for (cpu in 0..7) set("$CPU/cpu$cpu/online", 1)
        set("$CPU/possible", "0-7")
        set("$CPU/online", "0-7")
        set("$GPU/gpu_available_frequencies", GPU_MHZ.joinToString(" ") { "${it}000000" })
        set("$GPU/max_pwrlevel", 0)
        set("$GPU/min_pwrlevel", GPU_MHZ.lastIndex)
        set("$GPU/gpuclk", 443_000_000)
        set("$GPU/gpu_busy_percentage", "30 %")
        set("/sys/class/thermal/thermal_zone0/type", "cpu-0-0")
        set("/sys/class/thermal/thermal_zone1/type", "gpuss-0")
        temperatures(cpu = 45, gpu = 42)
        set("$FAN/duty", 12_000)
        set("$FAN/period", 50_000)
        set("$FAN/speed", 0)
        set("$FAN/state", 1)
        set("/sys/class/power_supply/battery/capacity", 80)
        set("/sys/class/power_supply/battery/status", "Discharging")
        set("/sys/class/power_supply/battery/current_now", -1_500_000)
        set("/sys/class/power_supply/battery/voltage_now", 4_000_000)
        file("/proc/stat").parentFile!!.mkdirs()
        setSetting("fan_mode", 4)
        framesPerSecond(60)
    }

    // ---- What the test sets and reads.

    fun file(path: String) = File(root, path.removePrefix("/"))
    // One at a time with the commands, or a file could be read half written.
    fun get(path: String): String? = synchronized(this) { file(path).takeIf { it.isFile }?.readText()?.trim() }
    fun set(path: String, value: Any) = synchronized(this) { file(path).run { parentFile!!.mkdirs(); writeText("$value\n") } }

    fun setting(key: String): String? = get("/settings/$key")
    fun setSetting(key: String, value: Any) = set("/settings/$key", value)

    fun temperatures(cpu: Int, gpu: Int) {
        set("/sys/class/thermal/thermal_zone0/temp", cpu * 1000)
        set("/sys/class/thermal/thermal_zone1/temp", gpu * 1000)
    }

    /** The fps limit set for [pkg], or null. */
    fun fpsLimit(pkg: String): Int? = get("/fps-limit/$pkg")?.toInt()

    fun maxClock(cluster: Int): Int? = get("$CPU/cpufreq/policy$cluster/scaling_max_freq")?.toInt()
    fun governor(cluster: Int): String? = get("$CPU/cpufreq/policy$cluster/scaling_governor")
    val gpuLimitMhz: Int get() = GPU_MHZ[get("$GPU/max_pwrlevel")!!.toInt()]
    fun minClock(cluster: Int): Int? = get("$CPU/cpufreq/policy$cluster/scaling_min_freq")?.toInt()
    val gpuFloorMhz: Int get() = GPU_MHZ[get("$GPU/min_pwrlevel")!!.toInt()]
    val coresOn: List<Int> get() = (0..7).filter { get("$CPU/cpu$it/online") == "1" }
    val fanMode: Int? get() = setting("fan_mode")?.toInt()
    val fanPercent: Int get() = get("$FAN/duty")!!.toInt() * 100 / 50_000

    fun switchCores(cores: List<Int>, on: Boolean) = synchronized(this) {
        cores.forEach { set("$CPU/cpu$it/online", if (on) 1 else 0) }
        kernel()
    }

    val fanHasPower: Boolean get() = get("$FAN/state") == "1"

    /** The firmware's own fan service, when the screen goes off or comes on. */
    fun screen(on: Boolean) = synchronized(this) {
        if (!on) set("$FAN/duty", 0)
        set("$FAN/state", if (on) 1 else 0)
    }

    /** Off and on again: clocks, governors and cores are the firmware's own, the saved settings (the fan mode is one) stay. */
    fun restart() = synchronized(this) {
        switchCores((0..7).toList(), on = true)
        for ((id, steps) in listOf(0 to MAIN_STEPS, 6 to PRIME_STEPS)) {
            set("$CPU/cpufreq/policy$id/scaling_max_freq", steps.last())
            set("$CPU/cpufreq/policy$id/scaling_min_freq", steps.first())
            set("$CPU/cpufreq/policy$id/scaling_governor", "walt")
        }
        set("$GPU/max_pwrlevel", 0)
        set("$GPU/min_pwrlevel", GPU_MHZ.lastIndex)
        set("$FAN/duty", 25_000)
    }

    /** The programs running on the handheld, as `ps` lists them. */
    fun running(programs: String) = set("/running", programs)

    /** What the battery gives, in watts. */
    fun draw(watts: Int) = set("/sys/class/power_supply/battery/current_now", -watts * 1_000_000 / 4) // at 4 V

    /** What the screen reports: [fps] evenly paced frames a second on a 60 Hz panel. */
    fun framesPerSecond(fps: Int) = set(
        "/timestats",
        "totalFrames = $fps\ndisplayRefreshRate = 60 fps\npresentToPresent histogram is as below:\n" +
            "${1000 / fps}ms=$fps\nlayerName = SurfaceView[game]#1\ntotalFrames = $fps\naverageFPS = $fps.000",
    )

    /** The test is over: nothing answers any more. */
    fun switchOff() {
        switchedOff = true
        services().remove(SERVICE)
        shell.end()
    }

    // ---- The firmware's side.

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        val answer = run(data.createStringArray()!!.first())
        reply?.writeByteArray(answer.toByteArray())
        return true
    }

    private fun run(command: String): String = synchronized(this) {
        check(!switchedOff) { "switched off" }
        commands += command
        // The most frequent reads, without starting a shell for each.
        CAT.matchEntire(command)?.let { return get(it.groupValues[1])?.lineSequence()?.first().orEmpty() }
        val scriptFile = command.removePrefix("sh ").takeIf { command.startsWith("sh ") }?.let(::File)?.takeIf { it.isFile }
        val text = scriptFile?.readText() ?: command.take(INLINE_CHARS)
        if ("/proc/stat" in text) passTime()
        val onThisPc = text.replace(Regex("(?<![\\w./])/(sys|proc|data/local|data/system)/"), Regex.escapeReplacement("$here/") + "$1/")
        val out = shell.run("LIFTS=$liftsFpsLimits\n$onThisPc")
        kernel()
        return out.lineSequence().first().trim()
    }

    /** Android's own commands. The root helpers PULSE leaves running (`setsid`) don't start here: it then does their work itself. */
    private val android = HostShell.ANDROID_SHIM + """
        mkdir -p "$here/settings" "$here/fps-limit" "$here/data/local/tmp"
        chmod() { :; }
        setsid() { :; }
        getprop() { echo; }
        wm() { :; }
        ps() { cat "$here/running" 2>/dev/null; }
        settings() {
          case "${'$'}1" in
            get) cat "$here/settings/${'$'}3" 2>/dev/null || echo null ;;
            put) echo "${'$'}4" > "$here/settings/${'$'}3"; [ "${'$'}3" = fan_mode ] && { echo 25000 > "$here$FAN/duty"; echo 1 > "$here$FAN/state"; } ;;
            delete) rm -f "$here/settings/${'$'}3" ;;
          esac
        }
        dumpsys() { case "${'$'}*" in *-dump*) cat "$here/timestats" ;; esac; }
        cmd() {
          [ "${'$'}1 ${'$'}2" = "game set" ] || return 0
          if [ "${'$'}4" = 4 ]; then
            echo "${'$'}6" > "$here/fps-limit/${'$'}7"
            echo "Set game mode for user \`0\` package \`${'$'}7\` to \`4\` fps-override: ${'$'}6"
          elif "${'$'}LIFTS"; then rm -f "$here/fps-limit/${'$'}5"
          else echo "Error: failed to set game mode"; fi
        }
    """.trimIndent() + "\n"

    /**
     * One shell for the whole test, each command in a subshell of its own. A new one per command took 0.2 s and held up the
     * tests running next to it (2026-12-28: ModeSurvivesTest counts in tenths of a second).
     */
    private inner class Shell {
        private val process = ProcessBuilder(HostShell.path!!).directory(root).redirectError(File(root, "shell-errors")).start()
        private val input = process.outputStream.bufferedWriter()
        private val output = process.inputStream.bufferedReader()

        init { input.write(android) }

        fun run(script: String): String {
            input.write("(\n$script\n) </dev/null\necho; echo $DONE\n")
            input.flush()
            return generateSequence { checkNotNull(output.readLine()) { "the shell ended at: $script" } }.takeWhile { it != DONE }.joinToString("\n")
        }

        fun end() { process.destroyForcibly() }
    }

    private val shell by lazy { Shell() }

    private fun kernel() {
        set("$CPU/online", coresOn.joinToString(","))
        val prime = file("$CPU/cpufreq/policy6")
        val hidden = file("/hidden-policy6")
        val primeOn = coresOn.any { it >= 6 }
        if (!primeOn && prime.exists()) check(prime.renameTo(hidden))
        if (primeOn && hidden.exists()) check(hidden.renameTo(prime))
        if (gpuAtItsLimit) set("$GPU/gpuclk", "${gpuLimitMhz}000000")
    }

    /** A second's worth of core time since the last look. */
    private fun passTime() {
        jiffies += 100
        val on = coresOn
        set(
            "/proc/stat",
            on.joinToString("\n") { cpu ->
                busyJiffies[cpu] += coreLoad[cpu].toLong()
                "cpu$cpu ${busyJiffies[cpu]} 0 0 ${jiffies - busyJiffies[cpu]} 0 0 0 0 0 0"
            },
        )
    }

    /** The clusters whose clock files exist right now. */
    fun clusterFolders(): List<String> =
        listOf(0, 6).map { "$CPU/cpufreq/policy$it" }.filter { file(it).isDirectory }

    /** From here on this is the handheld's root service. */
    fun switchOn() { services()[SERVICE] = entryFor(this) }

    companion object {
        const val CPU = "/sys/devices/system/cpu"
        const val GPU = "/sys/class/kgsl/kgsl-3d0"
        const val FAN = "/sys/class/gpio5_pwm2"
        const val INLINE_CHARS = 242
        private const val SERVICE = "PServerBinder"
        private const val DONE = "--- done ---"
        private val CAT = Regex("cat '?(/[^' |;>]+)'?(?: 2>/dev/null)?")

        val MAIN_STEPS = listOf(
            384000, 556800, 748800, 960000, 1152000, 1363200, 1555200, 1785600,
            1996800, 2227200, 2400000, 2745600, 2918400, 3072000, 3321600, 3532800,
        )
        val PRIME_STEPS = listOf(
            1017600, 1209600, 1401600, 1689600, 1958400, 2246400, 2438400, 2649600,
            2841600, 3072000, 3283200, 3513600, 3801600, 4089600, 4204800, 4320000,
        )
        val GPU_MHZ = listOf(1100, 1050, 967, 900, 832, 734, 660, 607, 525, 443, 389, 342, 222, 160)

        /** Android's list of system services, as Robolectric keeps it: its own `addService` does nothing. */
        @Suppress("UNCHECKED_CAST")
        private fun services(): MutableMap<String, Any> =
            Class.forName("org.robolectric.shadows.ShadowServiceManager").getDeclaredField("binderServices")
                .apply { isAccessible = true }.get(null) as MutableMap<String, Any>

        private fun entryFor(binder: Binder): Any {
            val type = Class.forName("org.robolectric.shadows.ShadowServiceManager\$BinderService")
            val make = type.declaredConstructors.single().apply { isAccessible = true }
            val entry = make.newInstance(null, null, make.parameterTypes[2].enumConstants[0], null)
            type.getDeclaredField("cachedBinder").apply { isAccessible = true }.set(entry, binder)
            return entry
        }
    }
}
