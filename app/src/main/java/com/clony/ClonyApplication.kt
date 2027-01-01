package com.clony

import android.app.Application
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.webkit.CookieManager
import android.webkit.WebView
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.clony.proxyengine.NekoProxyEngine
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.app.BActivityThread
import top.niunaijun.blackbox.fake.service.IWindowSessionProxy
import top.niunaijun.blackbox.app.configuration.AppLifecycleCallback
import top.niunaijun.blackbox.app.configuration.ClientConfiguration
import top.niunaijun.blackbox.utils.VirtualRuntimeTrace
import top.niunaijun.blackbox.utils.SimpleCrashFix
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.utils.Theme
import java.security.MessageDigest
import java.util.Collections
import java.util.WeakHashMap

private const val TRACE_TAG = "ClonyTrace"

/**
 * Virtual apps run in Clony-owned processes, so Android otherwise gives all of
 * them the same WebView data/cache directory. WebView requires a distinct
 * directory for each process. Set the suffix before the virtual Application is
 * created (and before it can construct a WebView).
 */
private object VirtualWebViewDataDirectoryCompat {
    private const val TAG = "ClonyWebView"
    private const val HEX = "0123456789abcdef"

    fun configure(
        packageName: String?,
        processName: String?,
        userId: Int,
        virtualProcessId: Int,
        context: Context?
    ) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.P) return
        if (packageName.isNullOrBlank()) return

        val processIdentity = if (virtualProcessId >= 0) {
            "b$virtualProcessId"
        } else {
            "pid${android.os.Process.myPid()}"
        }
        val identity = "$packageName\u0000${processName.orEmpty()}\u0000$userId\u0000$processIdentity"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(identity.toByteArray(Charsets.UTF_8))
        val suffix = buildString {
            append("clony_u").append(userId).append('_')
            digest.take(12).forEach { value ->
                val byte = value.toInt() and 0xff
                append(HEX[byte ushr 4])
                append(HEX[byte and 0x0f])
            }
        }

        runCatching { WebView.setDataDirectorySuffix(suffix) }
            .onSuccess {
                Log.i(
                    TAG,
                    "Set WebView data directory for $packageName process=${processName.orEmpty()} " +
                        "user=$userId virtualProcess=$processIdentity"
                )
            }
            .onFailure { error -> Log.w(TAG, "Could not set WebView data directory for $packageName", error) }

        runCatching {
            val connectivity = context?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val network = connectivity?.activeNetwork
            val capabilities = network?.let(connectivity::getNetworkCapabilities)
            val dnsServers = network?.let { connectivity?.getLinkProperties(it)?.dnsServers }
            Log.i(
                TAG,
                "Clone network package=$packageName active=${network != null} " +
                    "internet=${capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)} " +
                    "dnsCount=${dnsServers?.size ?: -1}"
            )
        }.onFailure { error -> Log.w(TAG, "Could not inspect clone network for $packageName", error) }
    }
}

private fun logVirtualActivity(event: String, activity: Activity) {
    VirtualRuntimeTrace.activity(event, activity, BActivityThread.getUserId())
    Log.i(
        TRACE_TAG,
        "virtualActivity=" + event +
            " package=" + activity.packageName +
            " class=" + activity.javaClass.name +
            " taskId=" + activity.taskId +
            " processId=" + android.os.Process.myPid() +
            " intentAction=" + activity.intent?.action +
            " intentComponent=" + activity.intent?.component +
            " intentFlags=0x" + Integer.toHexString(activity.intent?.flags ?: 0) +
            " finishing=" + activity.isFinishing +
            " changingConfig=" + activity.isChangingConfigurations +
            " elapsedMs=" + SystemClock.elapsedRealtime()
    )
}

private object RecaptchaWebCompatibility {
    private val layoutListeners = WeakHashMap<Activity, ViewTreeObserver.OnGlobalLayoutListener>()
    private val captchaFocusListeners = WeakHashMap<Activity, Pair<ViewTreeObserver, ViewTreeObserver.OnGlobalFocusChangeListener>>()
    private val captchaFocusFields = WeakHashMap<Activity, EditText>()
    private val lastCaptchaImeVisibleAt = WeakHashMap<Activity, Long>()
    private val lastCaptchaImeWasVisible = WeakHashMap<Activity, Boolean>()
    private val lastCaptchaFieldFocusedAt = WeakHashMap<Activity, Long>()
    private val focusRecoveryStartedAt = WeakHashMap<Activity, Long>()
    private val focusRecoveryAttempts = WeakHashMap<Activity, Int>()
    private val configuredWebViews: MutableSet<WebView> =
        Collections.newSetFromMap(WeakHashMap<WebView, Boolean>())

    fun attach(activity: Activity, packageName: String, userId: Int) {
        val decorView = activity.window?.decorView ?: return
        Log.i("ClonyWebView", "Attach compatibility package=$packageName activity=${activity.javaClass.name}")
        if (!layoutListeners.containsKey(activity)) {
            val listener = ViewTreeObserver.OnGlobalLayoutListener {
                configureVisibleWebViews(decorView, packageName, userId)
                recordCaptchaImeVisibility(activity, decorView, packageName)
                installCaptchaFocusRecovery(activity, decorView, packageName)
            }
            layoutListeners[activity] = listener
            decorView.viewTreeObserver.addOnGlobalLayoutListener(listener)
        }
        configureVisibleWebViews(decorView, packageName, userId)
        recordCaptchaImeVisibility(activity, decorView, packageName)
        installCaptchaFocusRecovery(activity, decorView, packageName)
    }

    fun detach(activity: Activity) {
        val layoutListener = layoutListeners.remove(activity)
        val focusListener = captchaFocusListeners.remove(activity)
        captchaFocusFields.remove(activity)
        if (layoutListener == null && focusListener == null) return
        val observer = activity.window?.decorView?.viewTreeObserver
        if (observer?.isAlive == true) {
            layoutListener?.let(observer::removeOnGlobalLayoutListener)
        }
        focusListener?.let { (registeredObserver, listener) ->
            if (registeredObserver.isAlive) registeredObserver.removeOnGlobalFocusChangeListener(listener)
        }
        lastCaptchaImeVisibleAt.remove(activity)
        lastCaptchaImeWasVisible.remove(activity)
        lastCaptchaFieldFocusedAt.remove(activity)
        focusRecoveryStartedAt.remove(activity)
        focusRecoveryAttempts.remove(activity)
    }

    private fun recordCaptchaImeVisibility(activity: Activity, root: View, packageName: String) {
        if (packageName != "com.instagram.android" || findCaptchaCodeField(root) == null) return
        val now = SystemClock.uptimeMillis()
        val visible = ViewCompat.getRootWindowInsets(root)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        val wasVisible = lastCaptchaImeWasVisible[activity] == true
        if (visible) {
            lastCaptchaImeVisibleAt[activity] = now
        } else if (wasVisible && now - (lastCaptchaImeVisibleAt[activity] ?: 0L) <= 700L) {
            val lastFocused = lastCaptchaFieldFocusedAt[activity] ?: 0L
            if (now - lastFocused in 0L..1_500L) {
                findCaptchaCodeField(root)?.let { field ->
                    recoverCaptchaInput(activity, root, field, 500L)
                }
            }
        }
        lastCaptchaImeWasVisible[activity] = visible
    }

    private fun installCaptchaFocusRecovery(activity: Activity, root: View, packageName: String) {
        if (packageName != "com.instagram.android") return
        val field = findCaptchaCodeField(root) ?: return
        if (captchaFocusFields[activity] === field && captchaFocusListeners.containsKey(activity)) return
        val observer = root.viewTreeObserver
        if (!observer.isAlive) return

        captchaFocusListeners.remove(activity)?.let { (oldObserver, oldListener) ->
            if (oldObserver.isAlive) oldObserver.removeOnGlobalFocusChangeListener(oldListener)
        }

        val listener = ViewTreeObserver.OnGlobalFocusChangeListener { oldFocus, newFocus ->
            val now = SystemClock.uptimeMillis()
            if (newFocus === field) {
                lastCaptchaFieldFocusedAt[activity] = now
                IWindowSessionProxy.markInstagramCaptchaFieldFocused()
                return@OnGlobalFocusChangeListener
            }
            if (oldFocus !== field || now - (lastCaptchaFieldFocusedAt[activity] ?: 0L) !in 0L..1_500L) {
                return@OnGlobalFocusChangeListener
            }
            if ((newFocus is EditText && newFocus !== field) || newFocus?.isClickable == true) {
                return@OnGlobalFocusChangeListener
            }
            if (field.isAttachedToWindow) field.requestFocus()
        }
        observer.addOnGlobalFocusChangeListener(listener)
        captchaFocusListeners[activity] = observer to listener
        captchaFocusFields[activity] = field
        Log.i("ClonyWebView", "Installed CAPTCHA input focus monitor activity=${activity.javaClass.name}")
    }

    private fun isCaptchaImeVisible(root: View): Boolean =
        ViewCompat.getRootWindowInsets(root)?.isVisible(WindowInsetsCompat.Type.ime()) == true

    private fun recoverCaptchaInput(activity: Activity, root: View, field: EditText, delayMs: Long) {
        val now = SystemClock.uptimeMillis()
        val lastFocused = lastCaptchaFieldFocusedAt[activity] ?: return
        if (now - lastFocused !in 0L..1_500L) return

        var windowStart = focusRecoveryStartedAt[activity] ?: 0L
        var attempts = focusRecoveryAttempts[activity] ?: 0
        if (now - windowStart > 2_000L) {
            windowStart = now
            attempts = 0
        }
        if (attempts >= 1) return
        focusRecoveryStartedAt[activity] = windowStart
        focusRecoveryAttempts[activity] = attempts + 1

        field.postDelayed({
            if (activity.isFinishing || activity.isDestroyed || !field.isAttachedToWindow ||
                isCaptchaImeVisible(root)) return@postDelayed
            val anotherFocusedInput = findFocusedEditText(root)
            if (anotherFocusedInput != null && anotherFocusedInput !== field) return@postDelayed
            field.requestFocus()
            val inputMethodManager = activity.getSystemService(Context.INPUT_METHOD_SERVICE)
                as? InputMethodManager
            inputMethodManager?.showSoftInput(field, InputMethodManager.SHOW_FORCED)
            Log.i("ClonyWebView", "Restored Instagram CAPTCHA input focus after keyboard dismissal")
        }, delayMs)
    }

    private fun findFocusedEditText(view: View): EditText? {
        if (view is EditText && view.hasFocus()) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findFocusedEditText(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private fun findCaptchaCodeField(view: View): EditText? {
        if (view is EditText && view.hint?.toString()?.contains("code from the image", true) == true) {
            return view
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findCaptchaCodeField(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private fun configureVisibleWebViews(root: View, packageName: String, userId: Int) {
        var configuredCount = 0

        fun visit(view: View) {
            if (view is WebView) {
                if (configuredWebViews.add(view)) {
                    runCatching {
                        view.settings.javaScriptEnabled = true
                        view.settings.domStorageEnabled = true
                        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
                        configuredCount++
                    }.onFailure { error ->
                        configuredWebViews.remove(view)
                        Log.w("ClonyWebView", "Could not configure reCAPTCHA WebView for $packageName", error)
                    }
                }
            } else if (view is ViewGroup) {
                for (index in 0 until view.childCount) visit(view.getChildAt(index))
            }
        }

        visit(root)
        if (configuredCount > 0) {
            Log.i(
                "ClonyWebView",
                "Enabled interactive reCAPTCHA WebView compatibility package=$packageName userId=$userId " +
                    "webViews=$configuredCount"
            )
        }
    }
}

// Chrome normally finishes this activity after its continuation comes to the front.
// If that handoff stalls, finish the completed screen so ActivityStack can recover the browser task.
private fun watchChromeFirstRunCompletion(activity: Activity): () -> Unit {
    val preferences = activity.getSharedPreferences("com.android.chrome_preferences", Context.MODE_PRIVATE)
    val view = activity.window.decorView
    val finishIfCompleted = Runnable {
        if (!activity.isFinishing && !activity.isDestroyed && activity.hasWindowFocus() &&
            preferences.getBoolean("first_run_flow", false)) {
            Log.i(TRACE_TAG, "Finishing completed Chrome first-run screen")
            activity.finish()
        }
    }
    val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "first_run_flow") {
            view.removeCallbacks(finishIfCompleted)
            view.postDelayed(finishIfCompleted, 1000)
        }
    }
    preferences.registerOnSharedPreferenceChangeListener(listener)
    if (preferences.getBoolean("first_run_flow", false)) view.postDelayed(finishIfCompleted, 1000)
    return {
        preferences.unregisterOnSharedPreferenceChangeListener(listener)
        view.removeCallbacks(finishIfCompleted)
    }
}

internal fun isTikTokWebViewProcess(packageName: String?, processName: String?): Boolean =
    processName == packageName &&
        (packageName == "com.zhiliaoapp.musically" || packageName == "com.ss.android.ugc.trill")

class ClonyApplication : io.nekohasekai.sagernet.SagerNet() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // This browser is a host diagnostic, never a virtual app process.
        if (process == base.packageName + ":privacy_check") return
        val runtime = BlackBoxCore.get()
        runtime.onBeforeMainApplicationAttach(this, base)
        runtime.doAttachBaseContext(base, object : ClientConfiguration() {
            override fun getHostPackageName(): String = base.packageName

            override fun isHideRoot(): Boolean = false

            override fun isEnableDaemonService(): Boolean = false

            override fun isUseVpnNetwork(): Boolean = false

            override fun isDisableFlagSecure(): Boolean = false

            override fun getLogSenderChatId(): String = ""
        })
        runtime.onAfterMainApplicationAttach(this, base)
        runtime.addAppLifecycleCallback(object : AppLifecycleCallback() {
            override fun beforeMainLaunchApk(packageName: String, userid: Int) {
                Log.i(TRACE_TAG, "runtimeLaunch stage=beforeMainLaunch package=" + packageName + " userId=" + userid)
            }

            override fun beforeCreateApplication(
                packageName: String?,
                processName: String?,
                context: Context?,
                userId: Int
            ) {
                VirtualWebViewDataDirectoryCompat.configure(
                    packageName,
                    processName,
                    userId,
                    BActivityThread.getAppPid(),
                    context
                )
                Log.i(TRACE_TAG, "virtualApp stage=beforeCreate package=" + packageName +
                    " process=" + processName + " userId=" + userId)
            }

            override fun beforeApplicationOnCreate(
                packageName: String?,
                processName: String?,
                application: Application?,
                userId: Int
            ) {
                val tikTokWebViewProcess = isTikTokWebViewProcess(packageName, processName)
                if (tikTokWebViewProcess) {
                    val port = NekoProxyEngine.getLocalPort()
                    val scope = "package=$packageName copy=$userId"
                    if (port > 0) {
                        try {
                            if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                                val proxy = ProxyConfig.Builder().addProxyRule("http://127.0.0.1:$port").build()
                                val started = SystemClock.elapsedRealtime()
                                Log.i("ClonyWebView", "event=webview_proxy result=requested $scope")
                                ProxyController.getInstance().setProxyOverride(proxy, { it.run() }) {
                                    val elapsed = SystemClock.elapsedRealtime() - started
                                    Log.i("ClonyWebView", "event=webview_proxy result=applied $scope elapsed_ms=$elapsed")
                                }
                            } else {
                                Log.w("ClonyWebView", "event=webview_proxy result=unsupported $scope")
                            }
                        } catch (error: RuntimeException) {
                            Log.w("ClonyWebView", "event=webview_proxy result=failed $scope error_type=${error.javaClass.simpleName}")
                        }
                    } else {
                        Log.i("ClonyWebView", "event=webview_proxy result=no_listener $scope")
                    }
                }
                val recaptchaWebCompatibilityPackage = packageName?.takeIf {
                    CloneRecaptchaWorkaroundStore.read(this@ClonyApplication, it, userId)
                }
                Log.i(TRACE_TAG, "virtualApp stage=beforeOnCreate package=" + packageName +
                    " process=" + processName + " userId=" + userId)
                val firstRunObservers = mutableMapOf<Activity, () -> Unit>()
                val gpsConnections = mutableMapOf<Activity, ServiceConnection>()
                fun releaseGps(activity: Activity) {
                    gpsConnections.remove(activity)?.let { this@ClonyApplication.unbindService(it) }
                }
                application?.registerActivityLifecycleCallbacks(object :
                    Application.ActivityLifecycleCallbacks {
                    override fun onActivityCreated(activity: Activity, state: android.os.Bundle?) {
                        recaptchaWebCompatibilityPackage?.let {
                            RecaptchaWebCompatibility.attach(activity, it, userId)
                        }
                    }
                    override fun onActivityStarted(activity: Activity) = Unit
                    override fun onActivityResumed(activity: Activity) {
                        if (tikTokWebViewProcess && packageName != null) {
                            WebViewNetworkDiagnostics.onResume(this@ClonyApplication, packageName, userId)
                        }
                        if (packageName == "com.android.chrome" && activity.javaClass.name ==
                            "org.chromium.chrome.browser.firstrun.FirstRunActivity" && activity !in firstRunObservers) {
                            firstRunObservers[activity] = watchChromeFirstRunCompletion(activity)
                        }
                        if (packageName != null && userId >= 0) {
                            // Clear a legacy BlackBox-only override so location requests reach
                            // Android's mock provider for this foreground copy.
                            CloneSpoofLocationStore.disableVirtualOverride(packageName, userId)
                            if (activity !in gpsConnections) {
                                val connection = object : ServiceConnection {
                                    override fun onServiceConnected(name: ComponentName, binder: IBinder) = Unit
                                    override fun onServiceDisconnected(name: ComponentName) = Unit
                                }
                                // A distinct binding per resumed activity also releases on guest process death.
                                val intent = Intent(this@ClonyApplication, MockGpsService::class.java)
                                    .setData(Uri.parse("clony-gps://activity/${java.util.UUID.randomUUID()}"))
                                    .putExtra("copyPackage", packageName)
                                    .putExtra("copyUser", userId)
                                try {
                                    if (this@ClonyApplication.bindService(
                                            intent, connection, Context.BIND_AUTO_CREATE
                                        )
                                    ) {
                                        gpsConnections[activity] = connection
                                    }
                                } catch (e: RuntimeException) {
                                    Log.w(TRACE_TAG, "Could not bind the copy's GPS session", e)
                                }
                            }
                        }
                        SimpleCrashFix.onVirtualActivityResumed(activity)
                        recaptchaWebCompatibilityPackage?.let {
                            RecaptchaWebCompatibility.attach(activity, it, userId)
                        }
                    }
                    override fun onActivityPaused(activity: Activity) {
                        firstRunObservers.remove(activity)?.invoke()
                        releaseGps(activity)
                        SimpleCrashFix.onVirtualActivityPaused(activity)
                    }
                    override fun onActivityStopped(activity: Activity) = Unit
                    override fun onActivitySaveInstanceState(
                        activity: Activity,
                        state: android.os.Bundle
                    ) = Unit
                    override fun onActivityDestroyed(activity: Activity) {
                        firstRunObservers.remove(activity)?.invoke()
                        releaseGps(activity)
                        RecaptchaWebCompatibility.detach(activity)
                        SimpleCrashFix.onVirtualActivityDestroyed(activity)
                    }
                })
            }

            override fun afterApplicationOnCreate(
                packageName: String?,
                processName: String?,
                application: Application?,
                userId: Int
            ) {
                Log.i(TRACE_TAG, "virtualApp stage=afterOnCreate package=" + packageName +
                    " process=" + processName + " userId=" + userId)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: android.os.Bundle?) =
                run {
                    attachRecaptchaCompatibilityToVirtualActivity(activity)
                    logVirtualActivity("onCreate", activity)
                }

            override fun onActivityStarted(activity: Activity) =
                logVirtualActivity("onStart", activity)

            override fun onActivityResumed(activity: Activity) {
                SimpleCrashFix.onVirtualActivityResumed(activity)
                attachRecaptchaCompatibilityToVirtualActivity(activity)
                logVirtualActivity("onResume", activity)
            }

            override fun onActivityPaused(activity: Activity) {
                SimpleCrashFix.onVirtualActivityPaused(activity)
                logVirtualActivity("onPause", activity)
            }

            override fun onActivityStopped(activity: Activity) =
                logVirtualActivity("onStop", activity)

            override fun onActivityDestroyed(activity: Activity) {
                SimpleCrashFix.onVirtualActivityDestroyed(activity)
                logVirtualActivity("onDestroy", activity)
            }
        })
    }

    private fun attachRecaptchaCompatibilityToVirtualActivity(activity: Activity) {
        val guestPackage = BActivityThread.getAppPackageName() ?: return
        if (guestPackage != "com.instagram.android") return
        val userId = BActivityThread.getUserId()
        if (CloneRecaptchaWorkaroundStore.read(this, guestPackage, userId)) {
            RecaptchaWebCompatibility.attach(activity, guestPackage, userId)
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (process == packageName + ":privacy_check") return
        if (isHostMainProcess()) {
            top.niunaijun.blackbox.core.CloneNetworkIdentityStore.repairDuplicateLines(this)
            DataStore.appTheme = Theme.BLACK
            DataStore.nightTheme = 1
            Theme.currentNightMode = 1
            Theme.applyNightTheme()
        }
        BlackBoxCore.get().doCreate()
        if (isHostMainProcess()) {
            CloneShortcutMigration.migratePinnedShortcuts(this)
        }
    }

    private fun isHostMainProcess(): Boolean {
        val currentProcessName = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            Application.getProcessName()
        } else {
            runCatching {
                java.io.File("/proc/self/cmdline").readBytes()
                    .takeWhile { it != 0.toByte() }
                    .toByteArray()
                    .toString(Charsets.UTF_8)
            }.getOrNull()
        }
        return currentProcessName == packageName
    }
}
