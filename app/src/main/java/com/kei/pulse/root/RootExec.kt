package com.kei.pulse.root

import android.annotation.SuppressLint
import android.os.IBinder
import android.os.Parcel
import java.nio.charset.Charset

@SuppressLint("DiscouragedPrivateApi", "PrivateApi")
class RootExec {

    private val binder: IBinder?
    var pServerAvailable: Boolean = false
        private set

    init {
        binder = runCatching {
            val serviceManager = Class.forName("android.os.ServiceManager")
            val getService = serviceManager.getDeclaredMethod("getService", String::class.java)
            val rawBinder = getService.invoke(serviceManager, "PServerBinder") as IBinder
            pServerAvailable = true
            rawBinder
        }.getOrDefault(null)
    }

    /** The backend [ExecutionMethodStore.method] resolves to now; null = nothing can run commands. */
    private val backend: RootBackendKind?
        get() = pickBackend(ExecutionMethodStore.method, pServerAvailable, XsuRoot.available, SuRoot.available)

    /**
     * True when SOME root backend can run commands: AYN's PServer, AYANEO's own xsu helper ([XsuRoot]) or a
     * user-granted `su` ([SuRoot]). Gate root work on this; [pServerAvailable] names PServer specifically.
     */
    val rootAvailable: Boolean
        get() = backend != null

    /** True when commands go through a user-granted `su`. */
    val usingSu: Boolean
        get() = backend == RootBackendKind.SU

    fun executeAsRoot(cmd: String): Result<String?> {
        when (backend) {
            RootBackendKind.XSU -> return XsuRoot.execute(cmd)
            RootBackendKind.SU -> return SuRoot.execute(cmd)
            RootBackendKind.PSERVER -> Unit
            null -> return Result.failure(IllegalStateException("no way to run privileged commands"))
        }
        val binder = binder ?: return Result.failure(IllegalStateException("PServer not available"))

        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeStringArray(arrayOf(cmd, "1"))
            binder.transact(0, data, reply, 0)
            Result.success(decodeReply(reply))
        } catch (throwable: Throwable) {
            Result.failure(throwable)
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun decodeReply(reply: Parcel): String? {
        return reply.createByteArray()
            ?.toString(Charset.defaultCharset())
            ?.trim()
            ?.let { value -> if (value == "null") null else value }
    }
}
