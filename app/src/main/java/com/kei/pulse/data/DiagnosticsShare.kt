package com.kei.pulse.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import com.kei.pulse.BuildConfig
import com.kei.pulse.model.DiagnosticsBundle
import java.io.File

/**
 * Turns PULSE's on-device evidence into something a user can actually hand over.
 *
 * The black box, the crash records, and the self-diagnosis all wrote to app-private storage, which meant
 * retrieving any of it required a PC with `adb` and the `run-as` trick. In the field that reduced every bug
 * report to prose. This is the missing last mile: one button, straight into a share sheet, no storage
 * permission (the FileProvider is scoped to `filesDir/logs` alone).
 *
 * The message body repeats the build and device identity in PLAIN TEXT on purpose — attachments get stripped
 * by some chat clients, and even a screenshot of the message then answers "what version are you on?".
 */
object DiagnosticsShare {

    private const val AUTHORITY_SUFFIX = ".diagnostics"

    /**
     * A chooser Intent carrying the current diagnostics, or null when there is nothing to share (no crash
     * has occurred and detailed logging was never on) — callers should tell the user that rather than open
     * an empty share sheet.
     */
    fun buildIntent(context: Context): Intent? {
        val dir = PulseFileLogger.logDirIn(context.filesDir)
        val names = DiagnosticsBundle.filesToShare(dir.list()?.toList().orEmpty())
        if (names.isEmpty()) return null

        val uris = names.mapNotNull { name -> uriFor(context, File(dir, name)) }
        if (uris.isEmpty()) return null

        val send = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
            type = "text/plain"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_SUBJECT, "PULSE diagnostics — ${BuildConfig.VERSION_NAME} (${Build.MODEL})")
            putExtra(Intent.EXTRA_TEXT, summary(names))
            if (uris.size == 1) {
                putExtra(Intent.EXTRA_STREAM, uris.first())
            } else {
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            }
        }
        return Intent.createChooser(send, "Share PULSE diagnostics")
    }

    /** True when there is at least one log or crash file to hand over. */
    fun hasAnything(context: Context): Boolean =
        DiagnosticsBundle.filesToShare(
            PulseFileLogger.logDirIn(context.filesDir).list()?.toList().orEmpty(),
        ).isNotEmpty()

    private fun uriFor(context: Context, file: File): Uri? = runCatching {
        FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, file)
    }.getOrNull()

    private fun summary(names: List<String>): String = buildString {
        appendLine("PULSE ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")
        appendLine("Device: ${Build.MODEL} · SoC ${Build.SOC_MODEL} · Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        appendLine()
        appendLine("Attached (${names.size}):")
        names.forEach { appendLine("  $it") }
    }
}
