package com.andyvale.notetaking.engine.text

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.*
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** One packaged-code-only renderer. Source travels over a private message port, never JS/HTML interpolation. */
internal object OfflineMathRuntime {
    private const val ORIGIN="https://math.notetaking.invalid"
    private const val ERROR="The formula is invalid, unsupported, or exceeds a safe limit. Edit its source or use Plain text."
    private val main=Handler(Looper.getMainLooper())
    private val sequence=AtomicLong()
    private class State(var html:String?,val nonce:String) {
        val ready=CompletableFuture<Unit>()
        var view:WebView?=null
        var port:WebMessagePort?=null
        @Volatile var pending:Pair<Long,CompletableFuture<String>>?=null
        @Volatile var stopped=false
    }
    @Volatile private var state:State?=null
    private var blocked=AtomicLong()
    internal val blockedResourceRequests get()=blocked.get()
    private fun html(context:Context,nonce:String):String {
        val script=context.assets.open("math/runtime.js").bufferedReader().use { it.readText() }
        val manifest=context.assets.open("math/manifest.json").bufferedReader().use { JSONObject(it.readText()) }
        val digest=MessageDigest.getInstance("SHA-256").digest(script.toByteArray(Charsets.UTF_8))
        require(digest.joinToString("") { "%02x".format(it) }==manifest.getString("sha256")) { ERROR }
        require(!script.contains("</script",ignoreCase=true)) { ERROR }
        val csp="default-src 'none'; script-src 'sha256-${Base64.getEncoder().encodeToString(digest)}'; connect-src 'none'; img-src 'none'; style-src 'none'; font-src 'none'; frame-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none'"
        return "<!doctype html><meta charset=\"utf-8\"><meta name=\"math-bridge\" content=\"$nonce\"><meta http-equiv=\"Content-Security-Policy\" content=\"$csp\"><script>$script</script>"
    }
    private fun fail(s:State) {
        if(s.stopped)return
        s.stopped=true;s.ready.completeExceptionally(IllegalArgumentException(ERROR))
        s.pending?.second?.completeExceptionally(IllegalArgumentException(ERROR));s.pending=null
        main.post {
            s.port?.close();s.port=null
            s.view?.let { view -> view.webViewRenderProcess?.terminate();view.destroy() };s.view=null
        }
    }
    private fun start(context:Context,s:State) {
        check(Looper.myLooper()==Looper.getMainLooper())
        if(s.stopped)return
        val view=WebView(context.applicationContext);s.view=view
        view.isFocusable=false
        view.settings.apply {
            javaScriptEnabled=true;allowFileAccess=false;allowContentAccess=false
            blockNetworkLoads=true;blockNetworkImage=true;loadsImagesAutomatically=false
            domStorageEnabled=false;databaseEnabled=false;javaScriptCanOpenWindowsAutomatically=false
            mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW;setGeolocationEnabled(false)
            setSupportMultipleWindows(false);cacheMode=WebSettings.LOAD_NO_CACHE
        }
        view.webChromeClient=object:WebChromeClient() {
            override fun onConsoleMessage(message:ConsoleMessage):Boolean {
                return true // Never log formula source or parser details.
            }
            override fun onJsAlert(v:WebView?,url:String?,message:String?,result:JsResult):Boolean { result.cancel();fail(s);return true }
            override fun onJsConfirm(v:WebView?,url:String?,message:String?,result:JsResult):Boolean { result.cancel();fail(s);return true }
            override fun onJsPrompt(v:WebView?,url:String?,message:String?,default:String?,result:JsPromptResult):Boolean { result.cancel();fail(s);return true }
            override fun onPermissionRequest(request:PermissionRequest) { request.deny() }
        }
        view.webViewClient=object:WebViewClient() {
            override fun shouldOverrideUrlLoading(v:WebView?,request:WebResourceRequest?)=true
            override fun shouldInterceptRequest(v:WebView?,request:WebResourceRequest?):WebResourceResponse {
                if(request?.isForMainFrame==true && request.url.toString()=="$ORIGIN/" && request.method=="GET") {
                    val owned=s.html
                    if(owned!=null) {
                        s.html=null
                        return WebResourceResponse("text/html","UTF-8",200,"OK",mapOf("Cache-Control" to "no-store"),ByteArrayInputStream(owned.toByteArray(Charsets.UTF_8)))
                    }
                }
                blocked.incrementAndGet()
                return WebResourceResponse("text/plain","UTF-8",403,"Blocked",emptyMap(),ByteArrayInputStream(ByteArray(0)))
            }
            override fun onRenderProcessGone(v:WebView,detail:RenderProcessGoneDetail):Boolean { fail(s);return true }
            override fun onPageFinished(v:WebView,url:String?) {
                if(s.stopped || url!="$ORIGIN/" || s.port!=null) { if(url!="$ORIGIN/")fail(s);return }
                val channel=v.createWebMessageChannel();s.port=channel[0]
                channel[0].setWebMessageCallback(object:WebMessagePort.WebMessageCallback() {
                    override fun onMessage(port:WebMessagePort,message:WebMessage) {
                        if(s.stopped || state!==s)return
                        val raw=message.data ?: return fail(s)
                        if(raw.length>FormulaSvg.MAX_BYTES*2+65536)return fail(s)
                        try {
                            val response=JSONObject(raw)
                            if(response.optBoolean("ready") && response.optString("version")=="4.1.3") { s.ready.complete(Unit);return }
                            val current=s.pending ?: return
                            if(response.optLong("id",-1)!=current.first)return fail(s)
                            s.pending=null
                            if(response.has("svg"))current.second.complete(response.getString("svg"))
                            else current.second.completeExceptionally(IllegalArgumentException(ERROR))
                        } catch(_:Exception) { fail(s) }
                    }
                })
                v.postWebMessage(WebMessage("connect:${s.nonce}",arrayOf(channel[1])),Uri.parse(ORIGIN))
            }
        }
        view.loadUrl("$ORIGIN/")
    }
    /** Serialization bounds concurrent memory and prevents formula-state sharing between requests. */
    @Synchronized fun render(context:Context,source:String,display:Boolean):String {
        check(Looper.myLooper()!=Looper.getMainLooper()) { "Render formulas outside the input thread." }
        require(source.length<=8192) { ERROR }
        var current=state
        if(current==null || current.stopped) {
            val bytes=ByteArray(24).also { java.security.SecureRandom().nextBytes(it) }
            val nonce=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            current=State(html(context,nonce),nonce);state=current
            val created=current
            main.post { try { start(context,created) } catch(_:Exception) { fail(created) } }
        }
        val s=current
        try {
            s.ready.get(15,TimeUnit.SECONDS)
            val id=sequence.incrementAndGet();val result=CompletableFuture<String>();s.pending=id to result
            val request=JSONObject().put("id",id).put("source",source).put("display",display).toString()
            require(request.length<=32768) { ERROR }
            main.post { if(!s.stopped)s.port?.postMessage(WebMessage(request)) }
            return result.get(3,TimeUnit.SECONDS)
        } catch(_:java.util.concurrent.ExecutionException) { throw IllegalArgumentException(ERROR) }
        catch(interrupted:InterruptedException) {
            fail(s);Thread.currentThread().interrupt();throw IllegalArgumentException(ERROR,interrupted)
        } catch(_:Exception) { fail(s);throw IllegalArgumentException(ERROR) }
    }
    /** Fixed diagnostic only; no source-controlled code or arbitrary evaluation API. */
    internal fun injectionProbe():Boolean {
        check(Looper.myLooper()!=Looper.getMainLooper())
        val result=CompletableFuture<Boolean>();val current=state
        main.post { current?.view?.evaluateJavascript("globalThis.__noteInjection === true") { result.complete(it=="true") } ?: result.complete(false) }
        return result.get(3,TimeUnit.SECONDS)
    }
    internal fun close() { state?.let(::fail);state=null }
}
