package com.andyvale.notetaking.engine.text

import android.app.Application
import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import java.io.DataOutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Non-exported same-UID worker. Neither WebView startup nor JS work runs on the editor main loop. */
class OfflineMathService:Service() {
    private val worker=ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,ArrayBlockingQueue(1))
    private val deadlines=Executors.newSingleThreadScheduledExecutor()
    private val active=AtomicLong()
    private fun checkCaller() { if(Binder.getCallingUid()!=applicationInfo.uid)throw SecurityException("Private math worker") }
    override fun onCreate() {
        super.onCreate()
        check(Application.getProcessName()=="$packageName:math") { "Math worker requires its private process" }
    }
    private inner class RenderTask(val id:Long,val source:String,val display:Boolean,val output:ParcelFileDescriptor):Runnable {
        override fun run() {
            active.set(id)
            val watchdog=deadlines.schedule({ if(active.compareAndSet(id,0))Process.killProcess(Process.myPid()) },19,TimeUnit.SECONDS)
            try {
                DataOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(output)).use { stream ->
                    val svg=try { OfflineMathRuntime.render(this@OfflineMathService,source,display).toByteArray(Charsets.UTF_8).also {
                        require(it.size<=FormulaSvg.MAX_BYTES)
                    } } catch(_:Exception) { null }
                    stream.writeInt(0x4d415431);stream.writeBoolean(svg!=null)
                    if(svg!=null) { stream.writeInt(svg.size);stream.write(svg) }
                }
            } catch(_:java.io.IOException) { /* A canceled reader owns its pipe; no source is logged. */ }
            finally { active.compareAndSet(id,0);watchdog.cancel(false) }
        }
    }
    private val binder=object:IOfflineMathWorker.Stub() {
        override fun render(requestId:Long,source:String?,display:Boolean):ParcelFileDescriptor {
            checkCaller();require(requestId>0 && source!=null && source.length<=8192)
            val pipe=ParcelFileDescriptor.createReliablePipe()
            try { worker.execute(RenderTask(requestId,source,display,pipe[1])) }
            catch(error:java.util.concurrent.RejectedExecutionException) { pipe.forEach { it.close() };throw IllegalStateException("Math worker busy",error) }
            return pipe[0]
        }
        override fun blockedRequests():Long { checkCaller();return OfflineMathRuntime.blockedResourceRequests }
        override fun injectionProbe():Boolean { checkCaller();return OfflineMathRuntime.injectionProbe() }
        override fun workerPid():Int { checkCaller();return Process.myPid() }
        override fun cancel(requestId:Long) {
            checkCaller()
            if(active.compareAndSet(requestId,0))Process.killProcess(Process.myPid())
            worker.queue.filterIsInstance<RenderTask>().filter { it.id==requestId }.forEach {
                if(worker.remove(it))it.output.close()
            }
        }
    }
    override fun onBind(intent:Intent?):IBinder=binder
    override fun onDestroy() {
        worker.shutdownNow().filterIsInstance<RenderTask>().forEach { it.output.close() }
        deadlines.shutdownNow();OfflineMathRuntime.close();super.onDestroy()
    }
}
