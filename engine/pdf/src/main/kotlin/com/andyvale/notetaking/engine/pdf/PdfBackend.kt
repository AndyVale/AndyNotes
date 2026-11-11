package com.andyvale.notetaking.engine.pdf

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.Closeable
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class PdfOperation(val code: Int) { INSPECT(1), TEXT(2), RENDER(3), EXPORT(4), RENDER_TRANSPARENT(5), COMPOSE(6), INSPECT_FORMULA(7), MERGE_BACKGROUNDS(8) }

data class PdfWorkerReport(val status: String, val pid: Int, val uid: Int, val elapsedMillis: Long)

/**
 * On-device backend proof boundary. Callers own all descriptors and staged files.
 * Input must be seekable, output private/disposable. Failed output must never be published.
 * Results travel through output descriptors; Binder replies contain no document text.
 * No native parser runs in the host process, including for metadata inspection.
 */
class PdfBackend(context: Context) : Closeable {
    private val context = context.applicationContext
    private fun executor() = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(1))
    private val read = executor()
    private val write = executor()

    suspend fun run(
        operation: PdfOperation, input: ParcelFileDescriptor, output: ParcelFileDescriptor,
        request: ParcelFileDescriptor? = null, page: Int = 0, width: Int = 1000, height: Int = 1000,
    ): PdfWorkerReport = withTimeout(32_000) {
        val writing=operation==PdfOperation.EXPORT || operation==PdfOperation.COMPOSE || operation==PdfOperation.MERGE_BACKGROUNDS
        (if(writing)writeGate else readGate).withLock { execute(operation,input,output,request,page,width,height) }
    }

    private suspend fun execute(
        operation: PdfOperation, input: ParcelFileDescriptor, output: ParcelFileDescriptor,
        request: ParcelFileDescriptor? = null, page: Int = 0, width: Int = 1000, height: Int = 1000,
    ): PdfWorkerReport = withTimeout(32_000) {
        val id = ids.getAndIncrement()
        val connected = CompletableDeferred<IPdfWorker>()
        var remote: IPdfWorker? = null
        var bound = false
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                remote = IPdfWorker.Stub.asInterface(service)
                connected.complete(requireNotNull(remote))
            }
            override fun onServiceDisconnected(name: ComponentName) {
                connected.completeExceptionally(java.io.IOException("PDF worker disconnected"))
            }
            override fun onBindingDied(name: ComponentName) {
                connected.completeExceptionally(java.io.IOException("PDF worker unavailable"))
            }
            override fun onNullBinding(name: ComponentName) {
                connected.completeExceptionally(java.io.IOException("PDF worker unavailable"))
            }
        }
        try {
            withContext(Dispatchers.Main.immediate) {
                val service = if (operation == PdfOperation.EXPORT || operation == PdfOperation.COMPOSE || operation == PdfOperation.MERGE_BACKGROUNDS) PdfWriteService::class.java else PdfReadService::class.java
                bound = context.bindService(Intent(context, service), connection, Context.BIND_AUTO_CREATE)
                check(bound) { "PDF worker unavailable" }
            }
            val worker = connected.await()
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { runCatching { worker.cancel(id) } }
                try {
                    (if (operation == PdfOperation.EXPORT || operation == PdfOperation.COMPOSE || operation == PdfOperation.MERGE_BACKGROUNDS) write else read).execute {
                        try {
                            if (continuation.isActive) {
                                val result = worker.execute(id, operation.code, input, output, request, page, width, height)
                                continuation.resume(PdfWorkerReport(
                                    result.getString("status") ?: "WORKER", result.getInt("pid"),
                                    result.getInt("uid"), result.getLong("elapsedMillis"),
                                ))
                            }
                        } catch (error: android.os.RemoteException) {
                            if (continuation.isActive) continuation.resumeWithException(java.io.IOException("PDF worker failed", error))
                        }
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    continuation.resume(PdfWorkerReport("BUSY", 0, 0, 0))
                }
            }
        } finally {
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                if (bound) context.unbindService(connection)
            }
        }
    }
    override fun close() { read.shutdownNow(); write.shutdownNow() }
    private companion object { val ids = AtomicLong(1);val readGate=Mutex();val writeGate=Mutex() }
}
