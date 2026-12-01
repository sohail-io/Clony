package com.clony

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.webkit.WebView
import android.webkit.TracingConfig
import android.webkit.TracingController
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.io.OutputStream
import java.util.concurrent.Executors

/** One developer-armed capture scoped to a single copy. Only aggregate codes go to disk. */
internal object WebViewNetworkDiagnostics {
    private const val MAX_BYTES = 4 * 1024 * 1024
    private val writer = Executors.newSingleThreadExecutor()
    private val statusLine = Regex("""^HTTP/\S+\s+(\d{3})\b""", RegexOption.IGNORE_CASE)

    fun onResume(host: Context, packageName: String, userId: Int) {
        if (Build.VERSION.SDK_INT < 28 ||
            host.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        val stem = "web-net-${packageName}-${userId}"
        val marker = File(host.cacheDir, "$stem.once")
        val imageCapture = File(host.cacheDir, "$stem.images.once").delete()
        if (!imageCapture && !marker.delete()) return
        val report = File(host.cacheDir, "$stem.summary")
        fun status(message: String) { runCatching { report.writeText(message) } }

        try {
            val controller = TracingController.getInstance()
            if (controller.isTracing) {
                status("already_tracing")
                return
            }
            val categories = if (imageCapture) arrayOf("netlog", "devtools.timeline") else arrayOf("netlog")
            controller.start(TracingConfig.Builder().addCategories(*categories)
                .setTracingMode(TracingConfig.RECORD_CONTINUOUSLY).build())
            status("recording")
            val handler = Handler(Looper.getMainLooper())
            val windows = linkedSetOf<String>()
            val defaults = java.util.IdentityHashMap<Context, Boolean>()
            if (imageCapture && Build.VERSION.SDK_INT >= 29) {
                for (delay in listOf(1000L, 8000L, 15000L, 22000L)) handler.postDelayed({
                    val sample = runCatching { visibleWebViews(defaults) }.getOrDefault("view_inspection_unavailable")
                    if (windows.add(sample)) Log.i("ClonyImageLoad", sample)
                }, delay)
            }
            handler.postDelayed({
                val windowReport = windows.joinToString("\n")
                val stopFailed = java.util.concurrent.atomic.AtomicBoolean()
                val sink = if (imageCapture) {
                    val input = PipedInputStream(64 * 1024)
                    val output = PipedOutputStream(input)
                    Thread({
                        val summary = runCatching { input.use { ImageLoadTrace().read(it) } }
                            .getOrElse { "unreadable_trace ${it.javaClass.simpleName}" }
                        if (!stopFailed.get()) status("$windowReport\n$summary")
                    }, "Clony-image-trace-reader").start()
                    output
                } else object : OutputStream() {
                    val buffer = ByteArrayOutputStream()
                    var overflow = false
                    override fun write(b: Int) {
                        if (buffer.size() < MAX_BYTES) buffer.write(b) else overflow = true
                    }
                    override fun write(bytes: ByteArray, offset: Int, length: Int) {
                        if (!overflow && length <= MAX_BYTES - buffer.size()) buffer.write(bytes, offset, length)
                        else overflow = true
                    }
                    override fun close() {
                        if (overflow) status("trace_too_large")
                        else status(runCatching { summarize(JSONObject(buffer.toString("UTF-8")).getJSONArray("traceEvents")) }
                            .getOrElse { "unreadable_trace" })
                    }
                }
                try {
                    if (!controller.stop(sink, writer)) {
                        stopFailed.set(true)
                        if (imageCapture) sink.close()
                        status("trace_stopped_elsewhere")
                    }
                } catch (e: RuntimeException) {
                    stopFailed.set(true)
                    if (imageCapture) sink.close()
                    status("stop_failed ${e.javaClass.simpleName}")
                }
            }, if (imageCapture) 25000L else 60000L)
        } catch (e: RuntimeException) { status("start_failed ${e.javaClass.simpleName}") }
    }

    @androidx.annotation.RequiresApi(29)
    private fun visibleWebViews(defaults: MutableMap<Context, Boolean>): String {
        val settings = mutableListOf<String>()
        fun visit(view: View) {
            if (!view.isShown) return
            if (view is WebView) {
                val s = view.settings
                val ctx = view.context
                val internet = ctx.checkPermission(android.Manifest.permission.INTERNET,
                    android.os.Process.myPid(), android.os.Process.myUid()) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
                // A blank, unattached control distinguishes the context default from a per-view policy.
                val defaultBlocked = defaults.getOrPut(ctx) {
                    val control = WebView(ctx)
                    try { control.settings.blockNetworkLoads } finally { control.destroy() }
                }
                settings += "context_internet=$internet default_block_network=$defaultBlocked images_auto=${s.loadsImagesAutomatically} block_images=${s.blockNetworkImage} " +
                    "block_network=${s.blockNetworkLoads} javascript=${s.javaScriptEnabled} storage=${s.domStorageEnabled}"
            } else if (view is ViewGroup) {
                for (i in 0 until view.childCount) visit(view.getChildAt(i))
            }
        }
        WindowInspector.getGlobalWindowViews().forEach(::visit)
        return "visible_webviews=${settings.size} " + settings.joinToString(" | ")
    }

    private fun summarize(events: JSONArray): String {
        val errors = sortedMapOf<Int, Int>()
        val statuses = sortedMapOf<Int, Int>()
        var networkEvents = 0
        fun count(map: MutableMap<Int, Int>, code: Int) { map[code] = (map[code] ?: 0) + 1 }
        for (i in 0 until events.length()) {
            val event = events.optJSONObject(i) ?: continue
            if (!event.optString("cat").split(',').contains("netlog")) continue
            networkEvents++
            val args = event.optJSONObject("args") ?: continue
            val params = args.optJSONObject("params") ?: args
            val error = params.optInt("net_error")
            if (error < 0) count(errors, error)
            var code = params.optInt("status_code")
            if (code == 0) {
                val headers = params.opt("headers")
                val first = when (headers) {
                    is JSONArray -> headers.optString(0)
                    is String -> headers.substringBefore('\n')
                    else -> ""
                }
                code = statusLine.find(first)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            }
            if (code in 100..599) count(statuses, code)
        }
        return "network_events=$networkEvents net_errors=$errors http_status_events=$statuses"
    }
}
