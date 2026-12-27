package com.andyvale.notetaking.engine.pdf

import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import java.io.DataOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock

/** Native handles never cross IPC. One serialized PDFium owner in each isolated process. */
internal object PdfNative {
    init { System.loadLibrary("note_pdf") }
    external fun inspect(fd: Int): DoubleArray
    external fun inspectFormula(fd: Int): DoubleArray
    external fun prepareReader(fd: Int): Boolean
    external fun closeReader()
    external fun text(page: Int): DoubleArray
    external fun render(fd: Int, page: Int, bitmap: Bitmap, transparent: Boolean, session: Boolean)
    external fun export(fd: Int, request: Int, output: Int)
    external fun compose(fd: Int, request: Int, output: Int)
    external fun mergeBackgrounds(request:Int,output:Int)
}

abstract class PdfWorkerService : Service() {
    protected abstract val writer: Boolean
    private val gate = ReentrantLock()
    private val activeId = AtomicLong(0)
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var ownerUid = -1

    override fun onCreate() {
        super.onCreate()
        ownerUid = packageManager.getApplicationInfo(packageName, 0).uid
    }

    private fun checkCaller() {
        if (Binder.getCallingUid() != ownerUid) throw SecurityException("Private PDF worker")
    }

    private val binder = object : IPdfWorker.Stub() {
        override fun cancel(requestId: Long) {
            checkCaller()
            // Terminate only this sandbox, never the host or the other PDF worker.
            if (activeId.compareAndSet(requestId, 0)) Process.killProcess(Process.myPid())
        }

        override fun execute(
            requestId: Long, operation: Int, input: ParcelFileDescriptor,
            output: ParcelFileDescriptor?, request: ParcelFileDescriptor?, page: Int,
            width: Int, height: Int,
        ): Bundle {
            checkCaller()
            input.use { source -> output.use { target -> request.use { overlay ->
                if (!gate.tryLock()) return report("BUSY", 0)
                val started = android.os.SystemClock.elapsedRealtime()
                activeId.set(requestId)
                val watchdog = Runnable {
                    if (activeId.compareAndSet(requestId, 0)) Process.killProcess(Process.myPid())
                }
                main.postDelayed(watchdog, 30_000)
                try {
                    if ((operation == PdfOperation.EXPORT.code || operation == PdfOperation.COMPOSE.code || operation == PdfOperation.MERGE_BACKGROUNDS.code) != writer) return report("INVALID", 0)
                    val direct = operation == PdfOperation.EDITOR_BITMAP.code
                    if (!direct && target == null) return report("INVALID", 0)
                    fun destination() = requireNotNull(target)
                    var image: Bitmap? = null
                    var reused = false
                    val job = worker.submit<String> {
                        try {
                            check(Looper.myLooper() != Looper.getMainLooper())
                            if (direct || operation == PdfOperation.TEXT.code) {
                                reused = PdfNative.prepareReader(source.fd)
                            } else if (!writer) PdfNative.closeReader()
                            when (operation) {
                                PdfOperation.INSPECT.code -> writeNumbers(destination(), PdfNative.inspect(source.fd))
                                PdfOperation.INSPECT_FORMULA.code -> writeNumbers(destination(),PdfNative.inspectFormula(source.fd))
                                PdfOperation.TEXT.code -> writeNumbers(destination(), PdfNative.text(page))
                                PdfOperation.EDITOR_BITMAP.code, PdfOperation.RENDER.code, PdfOperation.RENDER_TRANSPARENT.code -> {
                                    require(width in 1..2048 && height in 1..2048) { "LIMIT" }
                                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                                    try {
                                        PdfNative.render(source.fd, page, bitmap, operation == PdfOperation.RENDER_TRANSPARENT.code, direct)
                                        if (direct) image = bitmap.asShared()
                                        else ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.dup(destination().fileDescriptor)).use {
                                            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                                            it.flush()
                                        }
                                    } finally { bitmap.recycle() }
                                }
                                PdfOperation.MERGE_BACKGROUNDS.code -> {
                                    PdfNative.mergeBackgrounds(requireNotNull(overlay).fd,destination().fd)
                                }
                                PdfOperation.COMPOSE.code -> {
                                    requireNotNull(overlay) { "INVALID" }
                                    PdfNative.compose(source.fd,overlay.fd,destination().fd)
                                }
                                PdfOperation.EXPORT.code -> {
                                    requireNotNull(overlay) { "INVALID" }
                                    PdfNative.export(source.fd, overlay.fd, destination().fd)
                                }
                                else -> return@submit "INVALID"
                            }
                            "OK"
                        } catch (error: IllegalArgumentException) {
                            error.message.takeIf { it in FAILURE_CODES } ?: "INVALID"
                        } catch (_: java.io.IOException) { "IO" }
                    }
                    val status = job.get(29, TimeUnit.SECONDS)
                    return report(status, android.os.SystemClock.elapsedRealtime() - started).apply {
                        putBoolean("reused", reused)
                        image?.let { putParcelable("bitmap", it) }
                    }
                } catch (_: java.util.concurrent.TimeoutException) {
                    Process.killProcess(Process.myPid())
                    return report("TIMEOUT", 0)
                } catch (_: java.util.concurrent.ExecutionException) {
                    return report("WORKER", 0)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return report("WORKER", 0)
                } finally {
                    activeId.compareAndSet(requestId, 0)
                    main.removeCallbacks(watchdog)
                    gate.unlock()
                }
            } } }
        }
    }

    private fun writeNumbers(output: ParcelFileDescriptor, numbers: DoubleArray) {
        require(numbers.size <= 100_000) { "LIMIT" }
        val stream = ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.dup(output.fileDescriptor))
        DataOutputStream(stream.buffered()).use {
            it.writeInt(numbers.size)
            numbers.forEach(it::writeDouble)
        }
    }

    private fun report(status: String, elapsed: Long) = Bundle().apply {
        putString("status", status)
        putInt("pid", Process.myPid())
        putInt("uid", Process.myUid())
        putLong("elapsedMillis", elapsed)
    }
    override fun onBind(intent: Intent?): IBinder = binder
    override fun onDestroy() {
        // Native state belongs to the executor thread and is destroyed when it exits.
        worker.shutdownNow()
        super.onDestroy()
    }

    private companion object {
        val FAILURE_CODES = setOf("INVALID", "ENCRYPTED", "FORMS", "LIMIT", "UNSUPPORTED", "IO")
    }
}
class PdfReadService : PdfWorkerService() { override val writer = false }
class PdfWriteService : PdfWorkerService() { override val writer = true }
