package com.andyvale.notetaking.engine.pdf

import android.graphics.Bitmap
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

enum class PdfOperation(val code: Int) { INSPECT(1), TEXT(2), RENDER(3), EXPORT(4), RENDER_TRANSPARENT(5), COMPOSE(6), INSPECT_FORMULA(7), MERGE_BACKGROUNDS(8), EDITOR_BITMAP(9) }

data class PdfWorkerReport(val status: String, val pid: Int, val uid: Int, val elapsedMillis: Long,
    val bitmap: Bitmap? = null, val reused: Boolean = false)

/**
 * Isolated PDF backend. Callers own all descriptors and staged files.
 * Input must be seekable, output private/disposable. Failed output must never be published.
 * Editor previews return as immutable shared bitmaps. Other results use output descriptors.
 * No native parser runs in the host process, including for metadata inspection.
 */
class PdfBackend(context: Context) : Closeable {
    private val context = context.applicationContext
    private fun executor() = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(1))
    private val read = executor()
    private val write = executor()

    // Bindings are acquired under the read gate. Only idle connections can be
    // released by the editor or timer. All binding state lives on the main thread.
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var idle: Binding? = null
    private var generation = 0L
    private val expire = Runnable { idle?.unbind(); idle = null }

    fun releaseReader() {
        main.post {
            generation++
            main.removeCallbacks(expire)
            expire.run()
        }
    }

    private inner class Binding : ServiceConnection {
        val connected = CompletableDeferred<IPdfWorker>()
        val created = generation
        var bound = false
        var disconnected = false
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            connected.complete(IPdfWorker.Stub.asInterface(service))
        }
        override fun onServiceDisconnected(name: ComponentName) = unavailable()
        override fun onBindingDied(name: ComponentName) = unavailable()
        override fun onNullBinding(name: ComponentName) = unavailable()
        private fun unavailable() {
            disconnected = true
            connected.completeExceptionally(java.io.IOException("PDF worker unavailable"))
            if (idle === this) expire.run()
        }
        fun unbind() {
            if (bound) context.unbindService(this)
            bound = false
        }
    }

    suspend fun renderPage(input: ParcelFileDescriptor, page: Int, width: Int, height: Int): PdfWorkerReport =
        withTimeout(32_000) {
            readGate.withLock { execute(PdfOperation.EDITOR_BITMAP, input, null, null, page, width, height) }
        }

    suspend fun run(
        operation: PdfOperation, input: ParcelFileDescriptor, output: ParcelFileDescriptor,
        request: ParcelFileDescriptor? = null, page: Int = 0, width: Int = 1000, height: Int = 1000,
    ): PdfWorkerReport = withTimeout(32_000) {
        val writing=operation==PdfOperation.EXPORT || operation==PdfOperation.COMPOSE || operation==PdfOperation.MERGE_BACKGROUNDS
        (if(writing)writeGate else readGate).withLock { execute(operation,input,output,request,page,width,height) }
    }

    private suspend fun execute(
        operation: PdfOperation, input: ParcelFileDescriptor, output: ParcelFileDescriptor?,
        request: ParcelFileDescriptor? = null, page: Int = 0, width: Int = 1000, height: Int = 1000,
    ): PdfWorkerReport = withTimeout(32_000) {
        val id = ids.getAndIncrement()
        val persistent = operation == PdfOperation.EDITOR_BITMAP || operation == PdfOperation.TEXT
        val writing = operation == PdfOperation.EXPORT || operation == PdfOperation.COMPOSE || operation == PdfOperation.MERGE_BACKGROUNDS
        var binding: Binding? = null
        var retain = false
        try {
            val connection = withContext(Dispatchers.Main.immediate) {
                val cached = if (persistent) idle else null
                if (cached != null) {
                    main.removeCallbacks(expire)
                    idle = null
                    binding = cached
                    cached
                } else {
                    val service = if (writing) PdfWriteService::class.java else PdfReadService::class.java
                    Binding().also {
                        binding = it
                        it.bound = context.bindService(Intent(context, service), it, Context.BIND_AUTO_CREATE)
                        check(it.bound) { "PDF worker unavailable" }
                    }
                }
            }
            val worker = connection.connected.await()
            val report = suspendCancellableCoroutine<PdfWorkerReport> { continuation ->
                continuation.invokeOnCancellation { runCatching { worker.cancel(id) } }
                try {
                    (if (writing) write else read).execute {
                        try {
                            if (continuation.isActive) {
                                val result = worker.execute(id, operation.code, input, output, request, page, width, height)
                                continuation.resume(PdfWorkerReport(
                                    result.getString("status") ?: "WORKER", result.getInt("pid"),
                                    result.getInt("uid"), result.getLong("elapsedMillis"),
                                    result.getParcelable("bitmap", Bitmap::class.java), result.getBoolean("reused"),
                                ))
                            }
                        } catch (error: Exception) {
                            if (continuation.isActive) continuation.resumeWithException(java.io.IOException("PDF worker failed", error))
                        }
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    continuation.resume(PdfWorkerReport("BUSY", 0, 0, 0))
                }
            }
            retain = persistent && report.status == "OK" && worker.asBinder().isBinderAlive
            report
        } finally {
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                if (retain && !read.isShutdown && binding?.created == generation && binding?.disconnected == false) {
                    idle = binding
                    main.postDelayed(expire, 30_000)
                } else binding?.unbind()
            }
        }
    }
    override fun close() { read.shutdownNow(); write.shutdownNow(); releaseReader() }
    private companion object { val ids = AtomicLong(1);val readGate=Mutex();val writeGate=Mutex() }
}
