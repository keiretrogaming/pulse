package com.kei.pulse.root

/**
 * The one place a root command leaves PULSE ([RootSupport] sends everything through it, in turn and with a time limit). A
 * seam only so a test can stand in for the handheld; the app always uses [DefaultRootTransport].
 */
fun interface RootTransport {
    fun executeAsRoot(command: String): Result<String?>
}

/** The real thing: AYN's / Retroid's PServer, else AYANEO's xsu. Looked up per call, as before the seam. */
object DefaultRootTransport : RootTransport {
    override fun executeAsRoot(command: String): Result<String?> = RootExec().executeAsRoot(command)
}
