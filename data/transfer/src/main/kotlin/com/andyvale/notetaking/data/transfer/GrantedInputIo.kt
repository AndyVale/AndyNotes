package com.andyvale.notetaking.data.transfer

import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import android.provider.OpenableColumns
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** A local timeout is a retryable failure. Cancellation by the caller still propagates. */
internal suspend fun <T : Any> providerOperation(timeoutMillis: Long = 60_000, operation: suspend () -> T): T =
    withTimeoutOrNull(timeoutMillis) { operation() } ?: throw ImportRejected(ImportProblem.PROVIDER_TIMEOUT)

internal data class GrantedInput(val uri:Uri,val name:String?,val prefix:ByteArray)

/** Application-owned, one-lane provider I/O; cancellation closes descriptors even during a blocked read. */
internal class GrantedInputIo(context:Context) {
    private val resolver=context.applicationContext.contentResolver
    private val worker=ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,ArrayBlockingQueue(1),{ task ->
        Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);task.run() },"document-provider").apply { isDaemon=true }
    }).apply { allowCoreThreadTimeOut(true) }
    internal suspend fun <T : Any> run(operation:(CancellationSignal,()->Unit,(Closeable)->Unit)->T):T = providerOperation {
        suspendCancellableCoroutine { continuation ->
            val cancellation=CancellationSignal()
            val resources=ArrayList<Closeable>()
            fun close() { synchronized(resources) { resources.toList() }.asReversed().forEach { runCatching { it.close() } } }
            continuation.invokeOnCancellation {
                try { cancellation.cancel() } finally { close() }
            }
            val active={ if(!continuation.isActive)throw java.util.concurrent.CancellationException() }
            val track:(Closeable)->Unit={ resource -> synchronized(resources) { resources.add(resource) };if(!continuation.isActive)resource.close() }
            try {
                worker.execute {
                    try {
                        val result=try { active();operation(cancellation,active,track) } finally { close() }
                        if(continuation.isActive)continuation.resume(result)
                    } catch(error:Exception) { if(continuation.isActive)continuation.resumeWithException(error) }
                }
            } catch(error:java.util.concurrent.RejectedExecutionException) { continuation.resumeWithException(java.io.IOException("The selected provider is still busy.",error)) }
        }
    }
    // A wildcard typed open can lose its signal in DocumentsProvider. Open the
    // selected raw asset directly and retain the client until the stream closes.
    private fun <T> readAsset(
        uri: Uri,
        cancellation: CancellationSignal,
        track: (Closeable) -> Unit,
        read: (InputStream) -> T,
    ): T = checkNotNull(resolver.acquireUnstableContentProviderClient(uri)).use { client ->
        cancellation.throwIfCanceled()
        checkNotNull(client.openAssetFile(uri, "r", cancellation)).use { descriptor ->
            track(descriptor)
            cancellation.throwIfCanceled()
            descriptor.createInputStream().use { input ->
                track(input)
                read(input)
            }
        }
    }

    suspend fun inspect(token: String, readPrefix: Boolean = true): GrantedInput = run { cancellation,active,track ->
        val uri = Uri.parse(token)
        requireInput(uri.scheme == "content", ImportProblem.PICKER)
        val name=resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null,cancellation)?.use { cursor ->
            track(cursor);if(cursor.moveToFirst())cursor.getString(0) else null
        }
        active()
        if (!readPrefix) return@run GrantedInput(uri, name, byteArrayOf())
        val prefix = readAsset(uri, cancellation, track) { input ->
            val bytes=ByteArray(5);var count=0
            while(count<bytes.size) { active();val read=input.read(bytes,count,bytes.size-count);if(read<0)break;count+=read }
            bytes.copyOf(count)
        }
        GrantedInput(uri,name,prefix)
    }
    suspend fun readImage(token: String, limit: Int): ByteArray = run { cancellation, active, track ->
        val uri = Uri.parse(token)
        requireInput(uri.scheme == "content" && !uri.authority.isNullOrBlank(), ImportProblem.PICKER)
        readAsset(uri, cancellation, track) { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                active()
                val count = input.read(buffer)
                if (count < 0) break
                requireInput(count <= limit - output.size(), ImportProblem.INPUT_SIZE)
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
    }

    suspend fun copy(input:GrantedInput,destination:File):String = run { cancellation,active,track ->
        val digest=MessageDigest.getInstance("SHA-256")
        readAsset(input.uri, cancellation, track) { source ->
            active()
            FileOutputStream(destination).use { output ->
                track(output);val buffer=ByteArray(65536);var bytes=0L
                while(true) {
                    active();val count=source.read(buffer);if(count<0)break
                    bytes += count
                    requireInput(bytes <= 64L * 1024 * 1024, ImportProblem.INPUT_SIZE)
                    output.write(buffer,0,count);digest.update(buffer,0,count)
                }
                output.fd.sync()
            }
        }
        digest.digest().hex()
    }
}
