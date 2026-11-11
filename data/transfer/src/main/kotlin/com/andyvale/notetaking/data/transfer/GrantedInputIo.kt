package com.andyvale.notetaking.data.transfer

import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import android.provider.OpenableColumns
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout

internal data class GrantedInput(val uri:Uri,val name:String?,val prefix:ByteArray)

/** Application-owned, one-lane provider I/O; cancellation closes descriptors even during a blocked read. */
internal class GrantedInputIo(context:Context) {
    private val resolver=context.applicationContext.contentResolver
    private val worker=ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,ArrayBlockingQueue(1),{ task ->
        Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);task.run() },"xopp-input").apply { isDaemon=true }
    }).apply { allowCoreThreadTimeOut(true) }
    internal suspend fun <T> run(operation:(CancellationSignal,()->Unit,(Closeable)->Unit)->T):T = withTimeout(60000) {
        suspendCancellableCoroutine { continuation ->
            val cancellation=CancellationSignal()
            val resources=ArrayList<Closeable>()
            fun close() { synchronized(resources) { resources.toList() }.asReversed().forEach { runCatching { it.close() } } }
            continuation.invokeOnCancellation { cancellation.cancel();close() }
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
    suspend fun inspect(token:String):GrantedInput = run { cancellation,active,track ->
        val uri=Uri.parse(token);require(uri.scheme=="content") { "Choose documents using the file picker." }
        val name=resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null,cancellation)?.use { cursor ->
            track(cursor);if(cursor.moveToFirst())cursor.getString(0) else null
        }
        active()
        val descriptor=requireNotNull(resolver.openAssetFileDescriptor(uri,"r",cancellation));track(descriptor)
        val prefix=descriptor.createInputStream().use { input ->
            track(input);val bytes=ByteArray(5);var count=0
            while(count<bytes.size) { active();val read=input.read(bytes,count,bytes.size-count);if(read<0)break;count+=read }
            bytes.copyOf(count)
        }
        GrantedInput(uri,name,prefix)
    }
    suspend fun copy(input:GrantedInput,destination:File):String = run { cancellation,active,track ->
        val descriptor=requireNotNull(resolver.openAssetFileDescriptor(input.uri,"r",cancellation));track(descriptor)
        val digest=MessageDigest.getInstance("SHA-256")
        descriptor.createInputStream().use { source ->
            track(source)
            FileOutputStream(destination).use { output ->
                track(output);val buffer=ByteArray(65536);var bytes=0L
                while(true) {
                    active();val count=source.read(buffer);if(count<0)break
                    bytes+=count;require(bytes<=64L*1024*1024) { "An input exceeds the 64 MiB import limit." }
                    output.write(buffer,0,count);digest.update(buffer,0,count)
                }
                output.fd.sync()
            }
        }
        digest.digest().hex()
    }
}
