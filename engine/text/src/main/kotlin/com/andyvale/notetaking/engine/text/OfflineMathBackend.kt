package com.andyvale.notetaking.engine.text

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import java.io.DataInputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Bounded app-private pipe transport; no renderer object, URI, file path or JS bridge enters the host. */
internal object OfflineMathBackend {
    private const val ERROR="The formula is invalid, unsupported, or exceeds a safe limit. Edit its source or use Plain text."
    private val main=Handler(Looper.getMainLooper())
    private val ids=AtomicLong()
    private class Binding(val app:Context) {
        val ready=CompletableFuture<IOfflineMathWorker>()
        @Volatile var bound=false
        @Volatile var dead=false
        lateinit var connection:ServiceConnection
    }
    @Volatile private var binding:Binding?=null
    private fun dispose(value:Binding) {
        value.dead=true
        main.post { if(value.bound) { value.app.unbindService(value.connection);value.bound=false } }
    }
    private fun remote(context:Context):IOfflineMathWorker {
        check(Looper.myLooper()!=Looper.getMainLooper())
        var current=binding
        if(current==null || current.dead) {
            current=Binding(context.applicationContext);binding=current
            val created=current
            created.connection=object:ServiceConnection {
                override fun onServiceConnected(name:ComponentName,binder:IBinder) {
                    if(name.packageName!=created.app.packageName || name.className!=OfflineMathService::class.java.name) {
                        created.ready.completeExceptionally(SecurityException("Private math worker"));dispose(created);return
                    }
                    created.ready.complete(IOfflineMathWorker.Stub.asInterface(binder))
                }
                override fun onServiceDisconnected(name:ComponentName) { dispose(created);created.ready.completeExceptionally(IllegalStateException(ERROR)) }
                override fun onBindingDied(name:ComponentName) { dispose(created);created.ready.completeExceptionally(IllegalStateException(ERROR)) }
                override fun onNullBinding(name:ComponentName) { dispose(created);created.ready.completeExceptionally(IllegalStateException(ERROR)) }
            }
            main.post {
                if(!created.dead) {
                    try {
                        created.bound=created.app.bindService(Intent(created.app,OfflineMathService::class.java),created.connection,Context.BIND_AUTO_CREATE)
                        if(!created.bound) { created.dead=true;created.ready.completeExceptionally(IllegalStateException(ERROR)) }
                    } catch(_:RuntimeException) { created.dead=true;created.ready.completeExceptionally(IllegalStateException(ERROR)) }
                }
            }
        }
        try { return current.ready.get(15,TimeUnit.SECONDS) }
        catch(error:java.util.concurrent.TimeoutException) { dispose(current);if(binding===current)binding=null;throw error }
    }
    @Synchronized fun render(context:Context,source:String,display:Boolean):String {
        check(Looper.myLooper()!=Looper.getMainLooper()) { "Render formulas outside the input thread." }
        require(source.length<=8192) { ERROR }
        val id=ids.incrementAndGet();var worker:IOfflineMathWorker?=null
        try {
            worker=remote(context)
            val pipe=worker.render(id,source,display)
            val input=ParcelFileDescriptor.AutoCloseInputStream(pipe)
            val poll=android.system.StructPollfd().apply { fd=pipe.fileDescriptor;events=(android.system.OsConstants.POLLIN or android.system.OsConstants.POLLHUP).toShort() }
            val deadline=android.os.SystemClock.elapsedRealtime()+20000
            val interruptible=object:java.io.InputStream() {
                private fun ready() {
                    while(true) {
                        if(Thread.currentThread().isInterrupted)throw InterruptedException()
                        if(android.os.SystemClock.elapsedRealtime()>deadline)throw java.io.IOException("Math worker deadline")
                        if(android.system.Os.poll(arrayOf(poll),100)>0)return
                    }
                }
                override fun read():Int { ready();return input.read() }
                override fun read(bytes:ByteArray,offset:Int,length:Int):Int { if(length==0)return 0;ready();return input.read(bytes,offset,length) }
                override fun close()=input.close()
            }
            DataInputStream(interruptible).use { stream ->
                require(stream.readInt()==0x4d415431 && stream.readBoolean()) { ERROR }
                val length=stream.readInt();require(length in 1..FormulaSvg.MAX_BYTES) { ERROR }
                val bytes=ByteArray(length);stream.readFully(bytes)
                require(stream.read()==-1) { ERROR }
                return bytes.decodeToString(throwOnInvalidSequence=true)
            }
        } catch(error:InterruptedException) {
            worker?.let { try { it.cancel(id) } catch(_:android.os.RemoteException) { } };Thread.currentThread().interrupt();throw error
        } catch(_:android.os.RemoteException) {
            binding?.let(::dispose);binding=null;throw IllegalArgumentException(ERROR)
        } catch(_:java.io.IOException) {
            worker?.let { try { it.cancel(id) } catch(_:android.os.RemoteException) { } }
            throw IllegalArgumentException(ERROR)
        } catch(_:Exception) { throw IllegalArgumentException(ERROR) }
    }
    internal fun blockedRequests(context:Context)=remote(context).blockedRequests()
    internal fun injectionProbe(context:Context)=remote(context).injectionProbe()
    internal fun workerPid(context:Context)=remote(context).workerPid()
    internal fun close() { binding?.let(::dispose);binding=null }
}
