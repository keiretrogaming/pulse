package com.kei.pulse.model

/**
 * The Device page's root reads, all in ONE root call: a script that reads fixed files (a `*` may stand for one
 * unknown path part, like the UFS controller's address) and system properties, and prints every value on one
 * framed line (PServer hands back only the first line on some firmware). Read-only by construction: the only
 * commands it can emit are the shell's `read` builtin, `getprop` and `od`/`tr` on a file, and [script] refuses any path,
 * property name or text outside a plain-character set, so no entry can smuggle in another command. Pure;
 * `DeviceBatchTest` holds it.
 */
object DeviceBatch {
    sealed class Entry {
        /** A file; `*` matches one path part (the first match is read). */
        data class File(val path: String) : Entry()
        data class Prop(val name: String) : Entry()

        /** A binary file's first 128 bytes as hex (a display's EDID). */
        data class Hex(val path: String) : Entry()

        /**
         * Every text among the files [path] matches that starts with [prefix], each as "text=hex;" where the hex is the
         * 4-byte file `phandle` beside it (the device tree's own number for that entry).
         */
        data class Match(val path: String, val prefix: String) : Entry()
    }

    private const val HEAD = "DB"
    private const val SEP = "|#|"
    private const val TAIL = "END"

    private val SAFE_PATH = Regex("^/[A-Za-z0-9_./*:,-]+$")
    private val SAFE_PROP = Regex("^[A-Za-z0-9_.-]+$")
    private val SAFE_TEXT = Regex("^[A-Za-z0-9_. -]+$")

    fun isSafe(e: Entry): Boolean = when (e) {
        is Entry.File -> safePath(e.path)
        is Entry.Prop -> SAFE_PROP.matches(e.name)
        is Entry.Hex -> safePath(e.path)
        is Entry.Match -> safePath(e.path) && SAFE_TEXT.matches(e.prefix)
    }

    private fun safePath(path: String) = SAFE_PATH.matches(path) && !path.contains("..")

    /** The script, or null if any entry is not a plain path / property name. */
    fun script(entries: List<Entry>): String? {
        if (entries.isEmpty() || !entries.all(::isSafe)) return null
        return buildString {
            append("print -nr -- '").append(HEAD).append("'\n")
            for (e in entries) {
                when (e) {
                    is Entry.File -> append("v=; for f in ").append(e.path).append("; do read -r v < \"\$f\"; break; done 2>/dev/null\n")
                    is Entry.Prop -> append("v=\$(getprop ").append(e.name).append(" 2>/dev/null)\n")
                    is Entry.Hex -> append("v=; for f in ").append(e.path)
                        .append("; do v=\$(od -An -v -tx1 -N128 \"\$f\" | tr -d ' \\n'); break; done 2>/dev/null\n")
                    is Entry.Match -> append("v=; for f in ").append(e.path).append("; do n=; read -r n < \"\$f\"; case \"\$n\" in '")
                        .append(e.prefix)
                        .append("'*) v=\"\$v\$n=\$(od -An -v -tx1 -N4 \"\${f%/*}/phandle\" | tr -d ' \\n');\";; esac; done 2>/dev/null\n")
                }
                append("print -nr -- \"").append(SEP).append("\$v\"\n")
            }
            append("echo '").append(SEP).append(TAIL).append("'\n")
        }
    }

    /** One value per entry (blank = null) from a well-framed reply, else null (the whole read failed). */
    fun parse(reply: String?, count: Int): List<String?>? {
        val line = reply?.lineSequence()?.firstOrNull()?.trim() ?: return null
        val parts = line.split(SEP)
        if (parts.size != count + 2 || parts.first() != HEAD || parts.last() != TAIL) return null
        return parts.subList(1, count + 1).map { it.trim().takeIf { v -> v.isNotEmpty() } }
    }
}
