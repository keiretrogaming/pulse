package com.kei.pulse.root

import android.content.Context
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

open class RootCommandRunner(
    private val context: Context,
    private val rootExec: RootExec = RootExec(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {

    open val isAvailable: Boolean
        get() = rootExec.rootAvailable

    /**
     * A root FAILURE is a failed Result — it used to come back as `success(null)` (the null reply wrapped in
     * runCatching), so an apply during a root outage counted as applied. A throw writing the script file is
     * a failure too.
     */
    open suspend fun executeScript(script: String): Result<String?> = withContext(dispatcher) {
        runCatching {
            RootSupport.runGeneratedScriptResult(
                context = context,
                scriptName = "apply-frequencies.sh",
                scriptContents = script,
            )
        }.fold(onSuccess = { it }, onFailure = { Result.failure(it) })
    }
}
