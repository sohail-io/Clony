package top.niunaijun.blackbox.app;

import android.app.Activity;
import android.app.AppComponentFactory;
import android.app.Application;
import android.app.Instrumentation;
import android.app.Service;
import android.app.job.JobService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentProvider;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ServiceInfo;
import android.content.res.Resources;
import android.os.Binder;
import android.os.Build;
import android.os.ConditionVariable;
import android.os.Handler;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.StrictMode;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.webkit.WebView;

import java.io.File;
import java.lang.reflect.Method;
import java.security.Security;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import black.android.app.ActivityThreadAppBindDataContext;
import black.android.app.BRActivity;
import black.android.app.BRActivityManagerNative;
import black.android.app.BRActivityThread;
import black.android.app.BRActivityThreadActivityClientRecord;
import black.android.app.BRActivityThreadAppBindData;
import black.android.app.BRActivityThreadNMR1;
import black.android.app.BRActivityThreadProviderClientRecordP;
import black.android.app.BRActivityThreadQ;
import black.android.app.BRContextImpl;
import black.android.content.BRContentProviderHolderOreo;
import black.android.app.BRLoadedApk;
import black.android.app.BRService;
import black.android.app.LoadedApk;
import black.android.content.BRBroadcastReceiver;
import black.android.content.res.BRAssetManager;
import black.android.graphics.BRCompatibility;
import black.android.security.net.config.BRNetworkSecurityConfigProvider;
import black.com.android.internal.content.BRReferrerIntent;
import black.dalvik.system.BRVMRuntime;
import com.clony.proxyengine.NekoProxyEngine;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.configuration.AppLifecycleCallback;
import top.niunaijun.blackbox.app.dispatcher.AppServiceDispatcher;
import top.niunaijun.blackbox.core.CrashHandler;
import top.niunaijun.blackbox.core.IBActivityThread;
import top.niunaijun.blackbox.core.IOCore;
import top.niunaijun.blackbox.core.NativeCore;
import top.niunaijun.blackbox.core.CloneFingerprintStore;
import top.niunaijun.blackbox.core.CloneDeviceModelStore;
import top.niunaijun.blackbox.core.CloneBuildPropsStore;
import top.niunaijun.blackbox.core.CloneNetworkIdentityStore;
import top.niunaijun.blackbox.core.CloneSimTimeZone;
import top.niunaijun.blackbox.core.env.VirtualRuntime;
import top.niunaijun.blackbox.core.system.user.BUserHandle;
import top.niunaijun.blackbox.entity.AppConfig;
import top.niunaijun.blackbox.entity.am.ReceiverData;
import top.niunaijun.blackbox.utils.VirtualRuntimeTrace;
import top.niunaijun.blackbox.utils.PackedLayoutResources;
import top.niunaijun.blackbox.utils.VirtualCloneDiagnostics;

import top.niunaijun.blackbox.fake.delegate.AppInstrumentation;
import top.niunaijun.blackbox.fake.delegate.ContentProviderDelegate;
import top.niunaijun.blackbox.fake.frameworks.BLocationManager;

import top.niunaijun.blackbox.fake.hook.HookManager;
import top.niunaijun.blackbox.fake.service.HCallbackProxy;
import top.niunaijun.blackbox.fake.service.VirtualDeviceIdentity;
import top.niunaijun.blackbox.utils.Reflector;
import top.niunaijun.blackbox.utils.SafeContextWrapper;
import top.niunaijun.blackbox.utils.GlobalContextWrapper;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.ActivityManagerCompat;
import top.niunaijun.blackbox.utils.compat.BuildCompat;
import top.niunaijun.blackbox.utils.compat.ContextCompat;
import top.niunaijun.blackbox.utils.compat.StrictModeCompat;
import top.niunaijun.blackbox.core.system.JarManager;


public class BActivityThread extends IBActivityThread.Stub {
    public static final String TAG = "BActivityThread";

    private static BActivityThread sBActivityThread;
    private AppBindData mBoundApplication;
    private volatile PackageInfo mBoundPackageInfo;
    private Application mInitialApplication;
    private AppConfig mAppConfig;
    private int mLastKnownUserId;
    private boolean mHasLastKnownUserId;
    private final List<ProviderInfo> mProviders = new ArrayList<>();
    private final Handler mH = BlackBoxCore.get().getHandler();
    private static final Object mConfigLock = new Object();
    private static final ThreadLocal<Set<String>> sProvidersBeingInstalled = new ThreadLocal<>();

    public static boolean isThreadInit() {
        return sBActivityThread != null;
    }

    public static BActivityThread currentActivityThread() {
        if (sBActivityThread == null) {
            synchronized (BActivityThread.class) {
                if (sBActivityThread == null) {
                    sBActivityThread = new BActivityThread();
                }
            }
        }
        return sBActivityThread;
    }

    public static AppConfig getAppConfig() {
        synchronized (mConfigLock) {
            return currentActivityThread().mAppConfig;
        }
    }

    public static List<ProviderInfo> getProviders() {
        return currentActivityThread().mProviders;
    }

    /**
     * Returns the package metadata already used to bind this virtual process.
     * This is a last-resort self-query fallback if the virtual package service
     * temporarily cannot resolve the running package for its virtual user.
     */
    public static PackageInfo getBoundPackageInfo(String packageName) {
        PackageInfo boundPackageInfo = currentActivityThread().mBoundPackageInfo;
        if (boundPackageInfo == null || !TextUtils.equals(packageName, boundPackageInfo.packageName)) {
            return null;
        }

        Parcel parcel = Parcel.obtain();
        try {
            boundPackageInfo.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            return PackageInfo.CREATOR.createFromParcel(parcel);
        } finally {
            parcel.recycle();
        }
    }

    public static String getAppProcessName() {
        if (getAppConfig() != null) {
            return getAppConfig().processName;
        } else if (currentActivityThread().mBoundApplication != null) {
            return currentActivityThread().mBoundApplication.processName;
        } else {
            return null;
        }
    }

    public static String getAppPackageName() {
        if (getAppConfig() != null) {
            return getAppConfig().packageName;
        } else if (currentActivityThread().mInitialApplication != null) {
            return currentActivityThread().mInitialApplication.getPackageName();
        } else {
            return null;
        }
    }

    public static Application getApplication() {
        return currentActivityThread().mInitialApplication;
    }

    /**
     * Returns the virtual package class loader even while Application is still
     * being created. Some packages broadcast from Application.attachBaseContext,
     * before mInitialApplication has been assigned.
     */
    public static ClassLoader getApplicationClassLoader() {
        BActivityThread thread = currentActivityThread();
        Application application = thread.mInitialApplication;
        if (application != null) {
            return application.getClassLoader();
        }

        AppBindData boundApplication = thread.mBoundApplication;
        if (boundApplication != null && boundApplication.info != null) {
            try {
                ClassLoader classLoader = BRLoadedApk.get(boundApplication.info).getClassLoader();
                if (classLoader != null) {
                    return classLoader;
                }
            } catch (Throwable ignored) {
                // Fall through to the host loader if virtual package setup is incomplete.
            }
        }

        Context context = BlackBoxCore.getContext();
        return context != null ? context.getClassLoader() : BActivityThread.class.getClassLoader();
    }

    public static int getAppPid() {
        return getAppConfig() == null ? -1 : getAppConfig().bpid;
    }

    public static int getBUid() {
        return getAppConfig() == null ? BUserHandle.AID_APP_START : getAppConfig().buid;
    }

    public static int getBAppId() {
        return BUserHandle.getAppId(getBUid());
    }

    public static int getCallingBUid() {
        return getAppConfig() == null ? BlackBoxCore.getHostUid() : getAppConfig().callingBUid;
    }

    public static int getUid() {
        return getAppConfig() == null ? -1 : getAppConfig().uid;
    }

    public static int getUserId() {
        synchronized (mConfigLock) {
            BActivityThread thread = currentActivityThread();
            if (thread.mAppConfig != null) {
                return thread.mAppConfig.userId;
            }
            return thread.mHasLastKnownUserId ? thread.mLastKnownUserId : 0;
        }
    }

    // A failed native install may have changed process-wide state. Never reuse it.
    private boolean proxySetupFailed;

    public boolean initProcess(AppConfig appConfig) {
        synchronized (mConfigLock) {
            if (appConfig == null || appConfig.packageName == null || appConfig.processName == null) {
                throw new IllegalArgumentException("Missing virtual process configuration");
            }
            if (this.mAppConfig != null && (!this.mAppConfig.packageName.equals(appConfig.packageName)
                    || !this.mAppConfig.processName.equals(appConfig.processName)
                    || this.mAppConfig.userId != appConfig.userId || this.mAppConfig.bpid != appConfig.bpid)) {
                
                throw new RuntimeException("reject init process: " + appConfig.processName + ", this process is : " + this.mAppConfig.processName);
            }
            if (this.mAppConfig != null) {
                return true;
            }
            if (proxySetupFailed) return false;
            CloneNetworkIdentityStore.Options feedIdentity = CloneNetworkIdentityStore.read(
                    BlackBoxCore.getContext(), appConfig.packageName, appConfig.userId);
            String simulatedTimeZone = CloneSimTimeZone.apply(feedIdentity);
            if (simulatedTimeZone != null) {
                Log.i("ClonyCloneIdentity", "event=sim_profile_timezone_applied package="
                        + appConfig.packageName + " userId=" + appConfig.userId
                        + " country=" + feedIdentity.simCountryIso.toUpperCase(java.util.Locale.ROOT)
                        + " time_zone=" + simulatedTimeZone);
            }
            long proxyConfigureStarted = SystemClock.elapsedRealtime();
            Log.i("ClonyCloneProxy", "event=proxy_configure_begin package=" + appConfig.packageName
                    + " userId=" + appConfig.userId + " type=" + appConfig.proxyType);
            int nativeProxyType = 0;
            int nativeProxyPort = 0;
            String nativeProxyHost = "";
            byte[] nativeProxyUser = new byte[0];
            byte[] nativeProxyPassword = new byte[0];
            if (appConfig.proxyType != 0) {
                try {
                    nativeProxyPort = NekoProxyEngine.start(
                            BlackBoxCore.getContext(),
                            appConfig.proxyType,
                            appConfig.proxyHost,
                            appConfig.proxyPort,
                            appConfig.proxyUser,
                            appConfig.proxyPassword);
                    nativeProxyType = 1;
                    nativeProxyHost = "127.0.0.1";
                } catch (Throwable error) {
                    android.util.Log.e("ClonyCloneProxy", "event=proxy_configure result=failure"
                            + " stage=sing_box_start package=" + appConfig.packageName
                            + " userId=" + appConfig.userId
                            + " elapsed_ms=" + (SystemClock.elapsedRealtime() - proxyConfigureStarted)
                            + " endpoint_or_credentials_logged=false", error);
                    proxySetupFailed = true;
                    return false;
                }
            }
            // These apps use local Android IPC during startup. Their network stacks
            // can use proxied TCP with Internet datagram sockets disabled.
            boolean relayUdp = nativeProxyType == 1
                    && !"com.zhiliaoapp.musically".equals(appConfig.packageName)
                    && !"com.ss.android.ugc.trill".equals(appConfig.packageName)
                    && !"com.android.chrome".equals(appConfig.packageName);
            boolean isInstagramOnAndroid15OrLater = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM
                    && "com.instagram.android".equals(appConfig.packageName);
            boolean isInstagramOnAndroid16 = Build.VERSION.SDK_INT >= 36
                    && "com.instagram.android".equals(appConfig.packageName);
            // The bundled ARM64 inline hooks corrupt Instagram's UDP syscall stubs on
            // Android 15. Use its SOCKS TCP fallback; remote DNS remains enabled on API 35.
            if (isInstagramOnAndroid15OrLater) {
                relayUdp = false;
            }
            // Android 16's Conscrypt uses RAND_need_entropy during Instagram startup.
            // Disable native DNS hooks there while keeping TCP connections proxied.
            boolean remoteDnsEnabled = !isInstagramOnAndroid16;
            boolean deferProxyHookInstall = Build.VERSION.SDK_INT == Build.VERSION_CODES.VANILLA_ICE_CREAM
                    && ("com.instagram.android".equals(appConfig.packageName)
                    || "com.facebook.katana".equals(appConfig.packageName));
            int status;
            try {
                status = NativeCore.configureProxy(nativeProxyType, nativeProxyHost, nativeProxyPort,
                        nativeProxyUser, nativeProxyPassword, relayUdp, remoteDnsEnabled,
                        deferProxyHookInstall,
                        Build.VERSION.SDK_INT == Build.VERSION_CODES.VANILLA_ICE_CREAM
                                && "com.google.android.gms".equals(appConfig.packageName));
            } catch (RuntimeException | LinkageError failure) {
                Log.e("ClonyCloneProxy", "event=proxy_configure stage=jni exception="
                        + failure.getClass().getName());
                status = -1;
            }
            if (status != 0) {
                android.util.Log.e("ClonyCloneProxy", "event=proxy_configure result=failure"
                        + (status > 0 ? " native_error=" + status : " stage=jni")
                        + " package=" + appConfig.packageName + " userId=" + appConfig.userId
                        + " elapsed_ms=" + (SystemClock.elapsedRealtime() - proxyConfigureStarted)
                        + " endpoint_or_credentials_logged=false");
                proxySetupFailed = true;
                if (nativeProxyType != 0) NekoProxyEngine.stopAfterFailedSetup();
                return false;
            }
            android.util.Log.i("ClonyCloneProxy", "event=proxy_configure result=success"
                    + " package=" + appConfig.packageName + " userId=" + appConfig.userId
                    + " transport=" + (appConfig.proxyType == 0 ? "direct" : "sing_box_local_socks")
                    + " hooks_deferred=" + deferProxyHookInstall
                    + " elapsed_ms=" + (SystemClock.elapsedRealtime() - proxyConfigureStarted)
                    + " endpoint_or_credentials_logged=false");
            int locationPattern = BLocationManager.get().getPattern(appConfig.userId, appConfig.packageName);
            Log.i("ClonyCloneIdentity", "event=clone_feed_identity_loaded package=" + appConfig.packageName
                    + " userId=" + appConfig.userId
                    + " proxy_region_enabled=" + feedIdentity.matchProxyRegion
                    + " proxy_country=" + (feedIdentity.matchProxyRegion ? feedIdentity.proxyCountryIso : "none")
                    + " location_pattern=" + locationPattern
                    + " location_override_enabled=" + (locationPattern == BLocationManager.OWN_MODE)
                    + " coordinates_logged=false");
            this.mLastKnownUserId = appConfig.userId;
            this.mHasLastKnownUserId = true;
            this.mAppConfig = appConfig;
            IBinder iBinder = appConfig.token;
            if (iBinder == null || !iBinder.isBinderAlive()) {
                mAppConfig = null;
                throw new IllegalStateException("Virtual process owner is unavailable");
            }
            try {
                iBinder.linkToDeath(new DeathRecipient() {
                    @Override
                    public void binderDied() {
                        synchronized (mConfigLock) {
                            iBinder.unlinkToDeath(this, 0);
                            int lastKnownUserId = mAppConfig == null ? mLastKnownUserId : mAppConfig.userId;
                            mAppConfig = null;
                            Slog.w(TAG, "Virtual process owner died; retaining virtual user ID="
                                    + lastKnownUserId + " for activity routing");
                        }
                    }
                }, 0);
            } catch (RemoteException e) {
                mAppConfig = null;
                throw new IllegalStateException("Virtual process owner died during initialization", e);
            }
        }
        return true;
    }

    public boolean isInit() {
        return mBoundApplication != null;
    }

    public Service createService(ServiceInfo serviceInfo, IBinder token, Intent serviceIntent) {
        if (!BActivityThread.currentActivityThread().isInit()) {
            BActivityThread.currentActivityThread().bindApplication(serviceInfo.packageName, serviceInfo.processName);
        }
        Object loadedApk = mBoundApplication.info;
        ClassLoader classLoader = BRLoadedApk.get(loadedApk).getClassLoader();
        Service service;
        try {
            AppComponentFactory componentFactory = ensureDeclaredAppComponentFactory(
                    loadedApk, serviceInfo.applicationInfo);
            ensureGoogleCheckinChimeraConfig(serviceInfo, serviceIntent, classLoader);
            if (componentFactory != null
                    && componentFactory.getClass() != AppComponentFactory.class) {
                service = componentFactory.instantiateService(
                        classLoader, serviceInfo.name, serviceIntent);
                if (service == null) {
                    throw new IllegalStateException("AppComponentFactory returned no service for "
                            + serviceInfo.name);
                }
                Slog.i(TAG, "Created virtual service through AppComponentFactory package="
                        + serviceInfo.packageName + " service=" + serviceInfo.name
                        + " factory=" + componentFactory.getClass().getName());
            } else {
                service = (Service) classLoader.loadClass(serviceInfo.name).newInstance();
            }
        } catch (ClassNotFoundException e) {
            
            if (serviceInfo.name.contains("google.android.gms") || 
                serviceInfo.name.contains("google.android.location")) {
                Slog.w(TAG, "Google Play Services class not found, skipping: " + serviceInfo.name);
                return null;
            }
            e.printStackTrace();
            Slog.e(TAG, "Unable to instantiate service " + serviceInfo.name
                    + ": " + e.toString());
            return null;
        } catch (Exception e) {
            e.printStackTrace();
            Slog.e(TAG, "Unable to instantiate service " + serviceInfo.name
                    + ": " + e.toString());
            return null;
        }

        try {
            Context context = BlackBoxCore.getContext().createPackageContext(
                    serviceInfo.packageName,
                    Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY
            );
            BRContextImpl.get(context).setOuterContext(service);
            BRService.get(service).attach(
                    context,
                    BlackBoxCore.mainThread(),
                    serviceInfo.name,
                    token,
                    mInitialApplication,
                    BRActivityManagerNative.get().getDefault()
            );
            ContextCompat.fix(context);
            service.onCreate();
            return service;
        } catch (Exception e) {
            
            if (serviceInfo.name.contains("google.android.gms") || 
                serviceInfo.name.contains("google.android.location")) {
                Slog.w(TAG, "Google Play Services service creation failed, skipping: " + serviceInfo.name);
                return null;
            }
            Slog.w(TAG, "Service creation failed, but continuing: " + serviceInfo.name + " - " + e.getMessage());
            return null;
        }
    }

    private static void ensureGoogleCheckinChimeraConfig(ServiceInfo serviceInfo,
                                                          Intent serviceIntent,
                                                          ClassLoader classLoader) {
        if (serviceInfo == null || serviceIntent == null || classLoader == null
                || !top.niunaijun.blackbox.core.GmsCore.GMS_PKG.equals(serviceInfo.packageName)
                || !"com.google.android.gms.chimera.GmsIntentOperationService"
                        .equals(serviceInfo.name)
                || !"com.google.android.gms.checkin.CHECKIN_START_ACTION"
                        .equals(serviceIntent.getAction())) {
            return;
        }
        try {
            Object binder = serviceIntent.getExtras() == null ? null
                    : serviceIntent.getExtras().get("__chimera_isolation_binder");
            if (!(binder instanceof IBinder)) {
                Slog.w(TAG, "Google check-in Chimera config skipped: isolation binder missing");
                return;
            }

            // GMS's component factory imports this binder only in an OS-isolated
            // process. Virtual services run inside TikViral's regular process, so
            // load the same config explicitly before Chimera resolves check-in.
            Class<?> helperClass = Class.forName("agmf", true, classLoader);
            Method applyConfig = helperClass.getDeclaredMethod("a", Intent.class);
            applyConfig.setAccessible(true);
            Object result = applyConfig.invoke(null, serviceIntent);
            Slog.i(TAG, "Google check-in Chimera config applied=" + Boolean.TRUE.equals(result));
        } catch (Throwable error) {
            Slog.e(TAG, "Google check-in Chimera config initialization failed", error);
        }
    }

    public JobService createJobService(ServiceInfo serviceInfo) {
        if (!BActivityThread.currentActivityThread().isInit()) {
            BActivityThread.currentActivityThread().bindApplication(serviceInfo.packageName, serviceInfo.processName);
        }
        ClassLoader classLoader = BRLoadedApk.get(mBoundApplication.info).getClassLoader();
        JobService service;
        try {
            service = (JobService) classLoader.loadClass(serviceInfo.name).newInstance();
        } catch (ClassNotFoundException e) {
            
            if (serviceInfo.name.contains("google.android.gms") || 
                serviceInfo.name.contains("google.android.location")) {
                Slog.w(TAG, "Google Play Services JobService class not found, skipping: " + serviceInfo.name);
                return null;
            }
            e.printStackTrace();
            Slog.e(TAG, "Unable to create JobService " + serviceInfo.name
                    + ": " + e.toString());
            return null;
        } catch (Exception e) {
            e.printStackTrace();
            Slog.e(TAG, "Unable to create JobService " + serviceInfo.name
                    + ": " + e.toString());
            return null;
        }

        try {
            Context context = BlackBoxCore.getContext().createPackageContext(
                    serviceInfo.packageName,
                    Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY
            );
            BRContextImpl.get(context).setOuterContext(service);
            BRService.get(service).attach(
                    context,
                    BlackBoxCore.mainThread(),
                    serviceInfo.name,
                    BActivityThread.currentActivityThread().getActivityThread(),
                    mInitialApplication,
                    BRActivityManagerNative.get().getDefault()
            );
            ContextCompat.fix(context);
            service.onCreate();
            service.onBind(null);
            return service;
        } catch (Exception e) {
            
            if (serviceInfo.name.contains("google.android.gms") || 
                serviceInfo.name.contains("google.android.location")) {
                Slog.w(TAG, "Google Play Services JobService creation failed, skipping: " + serviceInfo.name);
                return null;
            }
            Slog.w(TAG, "JobService creation failed, but continuing: " + serviceInfo.name + " - " + e.getMessage());
            return null;
        }
    }

    public void bindApplication(final String packageName, final String processName) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            handleBindApplication(packageName, processName);
            return;
        }
        final ConditionVariable ready = new ConditionVariable();
        final java.util.concurrent.atomic.AtomicReference<Throwable> failure = new java.util.concurrent.atomic.AtomicReference<>();
        final java.util.concurrent.atomic.AtomicBoolean expired = new java.util.concurrent.atomic.AtomicBoolean();
        BlackBoxCore.get().getHandler().post(() -> {
            try {
                if (!expired.get()) handleBindApplication(packageName, processName);
            } catch (Throwable error) {
                failure.set(error);
            } finally {
                ready.open();
            }
        });
        // GSF's first virtual provider attach can take longer while it loads
        // Google Services Framework on newer Android builds. Timing out after
        // 10 seconds leaves account check-in without the provider, even though
        // GSF finishes startup shortly afterward.
        long startupTimeoutMs = "com.google.android.gsf".equals(packageName) ? 30000L : 10000L;
        if (!ready.block(startupTimeoutMs)) {
            expired.set(true);
            throw new IllegalStateException("Virtual application startup timed out: " + packageName);
        }
        if (failure.get() != null) {
            throw new IllegalStateException("Virtual application startup failed: " + packageName, failure.get());
        }
    }
    

    public synchronized void handleBindApplication(String packageName, String processName) {
        if (isInit())
            return;
        VirtualRuntimeTrace.event("bind_start", packageName, processName, getUserId());
        try {
            CrashHandler.create();
        } catch (Throwable ignored) {
        }

        PackageInfo packageInfo = BlackBoxCore.getBPackageManager().getPackageInfo(packageName, PackageManager.GET_PROVIDERS, BActivityThread.getUserId());
        if (packageInfo == null || packageInfo.applicationInfo == null) {
            VirtualRuntimeTrace.failure("bind_metadata_missing", packageName, processName,
                    getUserId(), new IllegalStateException("Virtual package metadata unavailable"));
            throw new IllegalStateException("Missing virtual package metadata: " + packageName
                    + " userId=" + getUserId());
        }
        mBoundPackageInfo = packageInfo;
        ApplicationInfo applicationInfo = packageInfo.applicationInfo;
        if (packageInfo.providers == null) {
            packageInfo.providers = new ProviderInfo[]{};
        }
        mProviders.addAll(Arrays.asList(packageInfo.providers));

        Object boundApplication = BRActivityThread.get(BlackBoxCore.mainThread()).mBoundApplication();

        Context packageContext = createPackageContext(applicationInfo);
        Object loadedApk = BRContextImpl.get(packageContext).mPackageInfo();
        BRLoadedApk.get(loadedApk)._set_mSecurityViolation(false);
        
        BRLoadedApk.get(loadedApk)._set_mApplicationInfo(applicationInfo);
        ensureGsfProviderClassLoader(packageName, loadedApk, applicationInfo);
        ensureSplitApkAssets(packageContext, applicationInfo);
        if (top.niunaijun.blackbox.core.GmsCore.GMS_PKG.equals(packageName)) {
            try {
                ensureDeclaredAppComponentFactory(loadedApk, applicationInfo);
            } catch (Exception error) {
                Slog.e(TAG, "Could not initialize Google Play services AppComponentFactory", error);
                throw new IllegalStateException(
                        "Google Play services AppComponentFactory could not be initialized", error);
            }
        }
        PackedLayoutResources.install(packageContext, loadedApk, applicationInfo.sourceDir);

        int targetSdkVersion = applicationInfo.targetSdkVersion;
        if (targetSdkVersion < Build.VERSION_CODES.GINGERBREAD) {
            StrictMode.ThreadPolicy newPolicy = new StrictMode.ThreadPolicy.Builder(StrictMode.getThreadPolicy()).permitNetwork().build();
            StrictMode.setThreadPolicy(newPolicy);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            if (targetSdkVersion < Build.VERSION_CODES.N) {
                StrictModeCompat.disableDeathOnFileUriExposure();
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WebView.setDataDirectorySuffix(getUserId() + ":" + packageName + ":" + processName);
            VirtualRuntimeTrace.event("webview_data_directory_configured", packageName,
                    processName, getUserId());
        }

        VirtualRuntime.setupRuntime(processName, applicationInfo);

        BRVMRuntime.get(BRVMRuntime.get().getRuntime()).setTargetSdkVersion(applicationInfo.targetSdkVersion);
        if (BuildCompat.isS()) {
            BRCompatibility.get().setTargetSdkVersion(applicationInfo.targetSdkVersion);
        }

        NativeCore.init(Build.VERSION.SDK_INT);
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.VANILLA_ICE_CREAM
                && "com.instagram.android".equals(packageName)) {
            boolean maskedSme = NativeCore.maskUnsupportedSmeCpuFeatures(true);
            Slog.i(TAG, "API35 Instagram SME capability guard applied=" + maskedSme
                    + " package=" + packageName + " process=" + processName);
        }
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.VANILLA_ICE_CREAM
                && "com.facebook.katana".equals(packageName)) {
            boolean maskedSve = NativeCore.maskUnsupportedSveCpuFeatures(true);
            boolean maskedSme = NativeCore.maskUnsupportedSmeCpuFeatures(true);
            Slog.i(TAG, "API35 Facebook SVE/SME capability guard applied="
                    + (maskedSve && maskedSme) + " sve=" + maskedSve + " sme=" + maskedSme
                    + " package=" + packageName + " process=" + processName);
        }
        boolean hiddenApiAccessEnabled = NativeCore.disableHiddenApi();
        if (hiddenApiAccessEnabled) {
            Slog.i(TAG, "profile-crop-native-hooks hidden API access enabled package=" + packageName
                    + " userId=" + getUserId());
        } else {
            Slog.w(TAG, "profile-crop-native-hooks hidden API access unavailable package=" + packageName
                    + " userId=" + getUserId());
        }
        String buildFingerprint = CloneFingerprintStore.read(
                BlackBoxCore.getContext(), packageName, getUserId());
        boolean fingerprintApplied = NativeCore.setBuildFingerprint(buildFingerprint);
        if (!fingerprintApplied) {
            Slog.w(TAG, "Could not apply the virtual build fingerprint for " + packageName);
        }
        String deviceModel = CloneDeviceModelStore.read(
                BlackBoxCore.getContext(), packageName, getUserId());
        if (deviceModel != null && !deviceModel.isEmpty()
                && !NativeCore.setDeviceModel(deviceModel)) {
            Slog.w(TAG, "Could not apply the virtual device model for " + packageName);
        }
        String[] buildPropNames = CloneBuildPropsStore.propertyNames();
        String[] buildPropValues = CloneBuildPropsStore.read(
                BlackBoxCore.getContext(), packageName, getUserId());
        int serialIndex = Arrays.asList(buildPropNames).indexOf("serial");
        if (serialIndex >= 0 && serialIndex < buildPropValues.length
                && (buildPropValues[serialIndex] == null || buildPropValues[serialIndex].isEmpty())) {
            buildPropValues[serialIndex] = VirtualDeviceIdentity.getSerial(
                    BlackBoxCore.getContext(), packageName, getUserId());
        }
        boolean buildPropsApplied = NativeCore.applyBuildProps(buildPropNames, buildPropValues);
        if (!buildPropsApplied) {
            Slog.w(TAG, "Could not apply virtual build properties for " + packageName);
        }
        assert packageContext != null;
        IOCore.get().enableRedirect(packageContext);

        AppBindData bindData = new AppBindData();
        bindData.appInfo = applicationInfo;
        bindData.processName = processName;
        bindData.info = loadedApk;
        bindData.providers = mProviders;

        ActivityThreadAppBindDataContext activityThreadAppBindData = BRActivityThreadAppBindData.get(boundApplication);
        activityThreadAppBindData._set_instrumentationName(new ComponentName(bindData.appInfo.packageName, Instrumentation.class.getName()));
        activityThreadAppBindData._set_appInfo(bindData.appInfo);
        activityThreadAppBindData._set_info(bindData.info);
        activityThreadAppBindData._set_processName(bindData.processName);
        activityThreadAppBindData._set_providers(bindData.providers);

        mBoundApplication = bindData;
        if (top.niunaijun.blackbox.core.GmsCore.GMS_PKG.equals(packageName)) {
            // Do this before the Google Application or service code can create a
            // StatsManager from a separate ContextImpl with an empty statsd binder.
            top.niunaijun.blackbox.utils.compat.GoogleStatsCompat.installGlobalFallback();
        }

        
        if (BRNetworkSecurityConfigProvider.getRealClass() != null) {
            Security.removeProvider("AndroidNSSP");
            BRNetworkSecurityConfigProvider.get().install(packageContext);
        }
        Application application;
        try {
            onBeforeCreateApplication(packageName, processName, packageContext);
            
            
            try {
                if ("com.facebook.katana".equals(packageName)) {
                    application = createApplicationThroughComponentFactory(
                            loadedApk, applicationInfo, packageContext);
                } else {
                    application = BRLoadedApk.get(loadedApk).makeApplication(false, null);
                }
            } catch (Exception makeAppException) {
                VirtualRuntimeTrace.failureOnce("application_create_primary_failed", packageName,
                        processName, getUserId(), makeAppException);
                Slog.e(TAG, "Failed to makeApplication, trying fallback approach", makeAppException);
                application = null;
            }
            
            
            if (application == null) {
                Slog.w(TAG, "makeApplication returned null, attempting fallback creation");
                
                
                try {
                    application = BRLoadedApk.get(loadedApk).makeApplication(true, null);
                } catch (Exception e) {
                    Slog.e(TAG, "Fallback makeApplication also failed", e);
                }
                
                
                if (application == null) {
                    Slog.w(TAG, "Both LoadedApk creation attempts failed; creating an Application fallback");
                    application = createApplicationWithFallback(applicationInfo);
                }

                if (application == null) {
                    throw new RuntimeException("Unable to makeApplication - all fallback attempts failed");
                }
            }
            
            if (application == null) {
                Slog.e(TAG, "makeApplication application Error! All attempts failed");
                throw new RuntimeException("Unable to create application - all creation methods failed");
            }

            VirtualRuntimeTrace.registerActivityCallbacks(application, getUserId());

            if (BuildCompat.isU()
                    && !top.niunaijun.blackbox.fake.service.ICredentialManagerProxy
                    .installForContext(application)) {
                Slog.e(TAG, "CredentialManager proxy could not be applied to clone context package="
                        + packageName + " userId=" + getUserId());
            }
            if (BuildCompat.isU()) {
                top.niunaijun.blackbox.fake.service.ILocaleManagerProxy.installForContext(application);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                top.niunaijun.blackbox.fake.service.ISafetyCenterManagerProxy
                        .installForContext(application);
            }
            
            mInitialApplication = application;
            // The manual fallback path does not populate LoadedApk.mApplication like
            // LoadedApk.makeApplication() does. ContextImpl.getApplicationContext()
            // reads this field on Android 17, so keep it in sync with the thread.
            BRLoadedApk.get(loadedApk)._set_mApplication(application);
            BRActivityThread.get(BlackBoxCore.mainThread())._set_mInitialApplication(mInitialApplication);
            ContextCompat.fix((Context) BRActivityThread.get(BlackBoxCore.mainThread()).getSystemContext());
            ContextCompat.fix(mInitialApplication);
            top.niunaijun.blackbox.utils.GoogleDeviceConfigPermissionContext.install(
                    mInitialApplication, packageName);
            IOCore.get().exposeVirtualExternalDirs(mInitialApplication, packageName);
            installProviders(mInitialApplication, bindData.processName, bindData.providers);

            onBeforeApplicationOnCreate(packageName, processName, application);
            AppInstrumentation.get().callApplicationOnCreate(application);
            onAfterApplicationOnCreate(packageName, processName, application);

            if (packageName.equals(processName)) {
                VirtualCloneDiagnostics.start(application, packageName, processName,
                        getUserId(), buildFingerprint, fingerprintApplied, mAppConfig);
            }

            HookManager.get().checkEnv(HCallbackProxy.class);
            VirtualRuntimeTrace.event("bind_complete", packageName, processName, getUserId());
        } catch (Exception e) {
            VirtualRuntimeTrace.failure("bind_application_failed", packageName, processName,
                    getUserId(), e);
            Slog.e(TAG, "Critical error in handleBindApplication", e);
            throw new RuntimeException("Unable to makeApplication", e);
        }
    }

    private AppComponentFactory ensureDeclaredAppComponentFactory(
            Object loadedApk, ApplicationInfo appInfo) throws Exception {
        AppComponentFactory factory = BRLoadedApk.get(loadedApk).mAppComponentFactory();
        String factoryClassName = appInfo == null ? null : appInfo.appComponentFactory;
        if (factoryClassName == null || factoryClassName.isEmpty()) {
            return factory;
        }
        if (factory != null && factoryClassName.equals(factory.getClass().getName())) {
            return factory;
        }

        ClassLoader classLoader = BRLoadedApk.get(loadedApk).getClassLoader();
        if (classLoader == null) {
            throw new IllegalStateException("Declared AppComponentFactory class loader is unavailable for "
                    + (appInfo == null ? "unknown package" : appInfo.packageName));
        }
        Object instance = classLoader.loadClass(factoryClassName).getDeclaredConstructor().newInstance();
        if (!(instance instanceof AppComponentFactory)) {
            throw new IllegalStateException("Declared AppComponentFactory has the wrong type: "
                    + factoryClassName);
        }
        factory = (AppComponentFactory) instance;
        BRLoadedApk.get(loadedApk)._set_mAppComponentFactory(factory);
        Slog.i(TAG, "Loaded declared AppComponentFactory package="
                + (appInfo == null ? "unknown" : appInfo.packageName)
                + " factory=" + factory.getClass().getName());
        return factory;
    }

    private Application createApplicationThroughComponentFactory(
            Object loadedApk, ApplicationInfo appInfo, Context packageContext) throws Exception {
        AppComponentFactory factory = ensureDeclaredAppComponentFactory(loadedApk, appInfo);
        if (factory == null) {
            throw new IllegalStateException("Facebook AppComponentFactory name is unavailable");
        }
        ClassLoader classLoader = BRLoadedApk.get(loadedApk).getClassLoader();
        if (classLoader == null) {
            throw new IllegalStateException("Facebook LoadedApk class loader is unavailable");
        }
        Application application = factory.instantiateApplication(classLoader, appInfo.className);
        Method attach = Application.class.getDeclaredMethod("attach", Context.class);
        attach.setAccessible(true);
        attach.invoke(application, packageContext);
        Slog.i(TAG, "Facebook Application created through AppComponentFactory factory="
                + factory.getClass().getName() + " application=" + application.getClass().getName());
        return application;
    }
    
    
    private void initializeJarEnvironment() {
        try {
            Slog.d(TAG, "Initializing JAR environment for DEX loading");
            
            
            JarManager jarManager = JarManager.getInstance();
            if (!jarManager.isReady()) {
                Slog.d(TAG, "JarManager not ready, initializing synchronously");
                jarManager.initializeSync();
            }
            
            
            File emptyJar = jarManager.getEmptyJar();
            if (emptyJar == null || !emptyJar.exists()) {
                Slog.w(TAG, "Empty JAR not available, attempting to recreate");
                jarManager.clearCache();
                jarManager.initializeSync();
                emptyJar = jarManager.getEmptyJar();
            }
            
            if (emptyJar != null && emptyJar.exists()) {
                Slog.d(TAG, "Empty JAR verified: " + emptyJar.getAbsolutePath());
            } else {
                Slog.w(TAG, "Empty JAR still not available after retry");
            }
            
        } catch (Exception e) {
            Slog.e(TAG, "Error initializing JAR environment", e);
        }
    }
    
    
    private Application createApplicationWithFallback(android.content.pm.ApplicationInfo appInfo) {
        try {
            
            Application application = createApplication(appInfo);
            if (application != null) {
                Slog.d(TAG, "Application created successfully: " + appInfo.className);
                return application;
            }
        } catch (Exception e) {
            Slog.w(TAG, "Failed to create application normally: " + e.getMessage());
        }

        // A declared component factory may initialize app-owned state while creating
        // the Application. Do not silently bypass it with Class.newInstance(); for
        // apps such as Facebook, the factory must also create the later Activities.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                && !TextUtils.isEmpty(appInfo.appComponentFactory)) {
            Slog.e(TAG, "Skipping manual Application fallback because the declared AppComponentFactory "
                    + "could not create " + appInfo.className + ": " + appInfo.appComponentFactory);
            return null;
        }
        
        try {
            
            Slog.d(TAG, "Attempting fallback application creation");
            ClassLoader classLoader = getClassLoader(appInfo);
            if (classLoader == null) {
                Slog.w(TAG, "ClassLoader is null, using system class loader");
                classLoader = ClassLoader.getSystemClassLoader();
            }
            
            Class<?> appClass = classLoader.loadClass(appInfo.className);
            Application application = (Application) appClass.newInstance();
            
            
            ensureApplicationBaseContext(application, appInfo);
            
            Slog.d(TAG, "Fallback application creation successful");
            return application;
            
        } catch (Exception e) {
            Slog.e(TAG, "Fallback application creation failed: " + e.getMessage());
            
            
            try {
                Slog.d(TAG, "Creating minimal application wrapper");
                Application wrapper = new Application() {
                    @Override
                    public void onCreate() {
                        super.onCreate();
                        Slog.d(TAG, "Minimal application wrapper onCreate called");
                    }
                };
                
                
                ensureApplicationBaseContext(wrapper, appInfo);
                
                return wrapper;
            } catch (Exception wrapperException) {
                Slog.e(TAG, "Failed to create minimal application wrapper", wrapperException);
                return null;
            }
        }
    }
    
    
    private void installContentProvidersWithFallback(Application application, Object data) {
        try {
            List<android.content.pm.ProviderInfo> providers = getProviderInfoList(data);
            if (providers == null || providers.isEmpty()) {
                Slog.d(TAG, "No content providers to install");
                return;
            }
            
            Slog.d(TAG, "Installing " + providers.size() + " content providers");
            
            for (android.content.pm.ProviderInfo providerInfo : providers) {
                try {
                    installContentProvider(application, providerInfo);
                    Slog.d(TAG, "Successfully installed provider: " + providerInfo.name);
                } catch (Exception e) {
                    Slog.w(TAG, "Failed to install provider " + providerInfo.name + ": " + e.getMessage());
                    
                }
            }
            
        } catch (Exception e) {
            Slog.e(TAG, "Error installing content providers", e);
        }
    }
    
    
    private android.content.pm.ApplicationInfo getApplicationInfo(Object data) {
        try {
            
            if (data != null) {
                try {
                    
                    Method getInfoMethod = data.getClass().getMethod("getInfo");
                    ApplicationInfo appInfo = (ApplicationInfo) getInfoMethod.invoke(data);
                    if (appInfo != null) {
                        return appInfo;
                    }
                } catch (Exception e) {
                    Slog.w(TAG, "Error getting info from custom data object: " + e.getMessage());
                }
            }
            
            
            String packageName = BlackBoxCore.getAppPackageName();
            if (packageName != null) {
                PackageInfo packageInfo = BlackBoxCore.getBPackageManager().getPackageInfo(packageName, 0, getUserId());
                return packageInfo.applicationInfo;
            }
            
            return null;
        } catch (Exception e) {
            Slog.e(TAG, "Error getting application info", e);
            return null;
        }
    }
    
    
    private ClassLoader getClassLoader(android.content.pm.ApplicationInfo appInfo) {
        try {
            // Reuse LoadedApk's class loader when normal Application creation
            // fails. It already includes the virtual app's native libraries and
            // all installed split APKs.
            if (mBoundApplication != null && mBoundApplication.info != null) {
                ClassLoader loadedApkClassLoader = BRLoadedApk.get(mBoundApplication.info).getClassLoader();
                if (loadedApkClassLoader != null) {
                    return loadedApkClassLoader;
                }
            }
            
            String sourceDir = appInfo.sourceDir;
            if (sourceDir != null) {
                StringBuilder dexPath = new StringBuilder(sourceDir);
                if (appInfo.splitSourceDirs != null) {
                    for (String splitSourceDir : appInfo.splitSourceDirs) {
                        if (splitSourceDir != null && !splitSourceDir.isEmpty()) {
                            dexPath.append(java.io.File.pathSeparator).append(splitSourceDir);
                        }
                    }
                }
                return new dalvik.system.PathClassLoader(
                        dexPath.toString(), appInfo.nativeLibraryDir, ClassLoader.getSystemClassLoader());
            }
            
            
            return ClassLoader.getSystemClassLoader();
        } catch (Exception e) {
            Slog.w(TAG, "Error getting class loader: " + e.getMessage());
            return ClassLoader.getSystemClassLoader();
        }
    }

    
    private Application createApplication(android.content.pm.ApplicationInfo appInfo) {
        try {
            ClassLoader classLoader = getClassLoader(appInfo);
            Context packageContext = createPackageContext(appInfo);
            if (packageContext == null) {
                packageContext = createFallbackContext(appInfo.packageName);
            }
            if (packageContext == null) {
                throw new IllegalStateException("No package context for " + appInfo.packageName);
            }

            String applicationClassName = TextUtils.isEmpty(appInfo.className)
                    ? Application.class.getName() : appInfo.className;
            Application application = AppInstrumentation.get().newApplication(
                    classLoader, applicationClassName, packageContext);
            if (application == null) {
                throw new IllegalStateException("Instrumentation returned no Application for "
                        + appInfo.packageName);
            }
            return application;
        } catch (Exception e) {
            Slog.e(TAG, "Error creating application through its component factory: "
                    + appInfo.className, e);
            return null;
        }
    }
    
    
    private void ensureApplicationBaseContext(Application application, android.content.pm.ApplicationInfo appInfo) {
        try {
            
            if (application.getBaseContext() != null) {
                Slog.d(TAG, "Application already has base context: " + appInfo.className);
                return;
            }
            
            
            Context packageContext = createPackageContext(appInfo);
            if (packageContext == null) {
                Slog.w(TAG, "Could not create package context for application: " + appInfo.className + ", using fallback");
                
                packageContext = createFallbackContext(appInfo.packageName);
            }
            
            
            if (packageContext == null) {
                Slog.e(TAG, "Failed to create any context for application: " + appInfo.className);
                return;
            }
            
            
            Method attachBaseContext = ContextWrapper.class.getDeclaredMethod("attachBaseContext", Context.class);
            attachBaseContext.setAccessible(true);
            attachBaseContext.invoke(application, packageContext);
            if (application.getBaseContext() == null) {
                throw new IllegalStateException("Application base context is still null after attachment");
            }
            Slog.d(TAG, "Successfully attached base context to application: " + appInfo.className);
            
        } catch (Exception e) {
            Slog.e(TAG, "Error ensuring application base context for " + appInfo.className, e);
            throw new IllegalStateException("Unable to attach base context to " + appInfo.className, e);
        }
    }
    
    
    private Context createFallbackContext(String packageName) {
        try {
            Context baseContext = BlackBoxCore.getContext();
            if (baseContext == null) {
                Slog.e(TAG, "BlackBoxCore.getContext() is null, cannot create fallback context");
                return null;
            }
            
            
            return new ContextWrapper(baseContext) {
                @Override
                public String getPackageName() {
                    return packageName;
                }
                
                @Override
                public android.content.pm.PackageManager getPackageManager() {
                    try {
                        return baseContext.getPackageManager();
                    } catch (Exception e) {
                        Slog.w(TAG, "Error getting package manager from base context: " + e.getMessage());
                        return null;
                    }
                }
                
                @Override
                public android.content.res.Resources getResources() {
                    try {
                        return baseContext.getResources();
                    } catch (Exception e) {
                        Slog.w(TAG, "Error getting resources from base context: " + e.getMessage());
                        try {
                            return android.content.res.Resources.getSystem();
                        } catch (Exception e2) {
                            Slog.e(TAG, "Error getting system resources: " + e2.getMessage());
                            return null;
                        }
                    }
                }
                
                @Override
                public ClassLoader getClassLoader() {
                    try {
                        return baseContext.getClassLoader();
                    } catch (Exception e) {
                        Slog.w(TAG, "Error getting class loader from base context: " + e.getMessage());
                        try {
                            return ClassLoader.getSystemClassLoader();
                        } catch (Exception e2) {
                            Slog.e(TAG, "Error getting system class loader: " + e2.getMessage());
                            return null;
                        }
                    }
                }
                
                @Override
                public Context getApplicationContext() {
                    try {
                        return baseContext.getApplicationContext();
                    } catch (Exception e) {
                        Slog.w(TAG, "Error getting application context from base context: " + e.getMessage());
                        return this;
                    }
                }
            };
        } catch (Exception e) {
            Slog.e(TAG, "Failed to create fallback context for " + packageName + ": " + e.getMessage());
            return null;
        }
    }
    
    
    private List<android.content.pm.ProviderInfo> getProviderInfoList(Object data) {
        try {
            
            if (data != null) {
                try {
                    
                    Method getProvidersMethod = data.getClass().getMethod("getProviders");
                    List<ProviderInfo> providers = (List<ProviderInfo>) getProvidersMethod.invoke(data);
                    if (providers != null) {
                        return providers;
                    }
                } catch (Exception e) {
                    Slog.w(TAG, "Error getting providers from custom data object: " + e.getMessage());
                }
            }
            
            
            return new ArrayList<>();
        } catch (Exception e) {
            Slog.e(TAG, "Error getting provider info list", e);
            return new ArrayList<>();
        }
    }
    
    
    private void installContentProvider(Application application, android.content.pm.ProviderInfo providerInfo) {
        try {

            if (application == null) {
                Slog.w(TAG, "Application is null, cannot install content provider: " + providerInfo.name);
                return;
            }

            // Skip known anti-virtual-environment detection providers.
            // These providers detect the sandbox and call System.exit() to kill the app.
            // By skipping them, the app continues to run normally.
            if (providerInfo.name != null && isAntiDetectProvider(providerInfo.name)) {
                Slog.w(TAG, "Skipping anti-detect ContentProvider: " + providerInfo.name);
                return;
            }

            ClassLoader classLoader = application.getClassLoader();
            if (classLoader == null) {
                Slog.w(TAG, "Application class loader is null, using system class loader for: " + providerInfo.name);
                classLoader = ClassLoader.getSystemClassLoader();
            }

            android.content.ContentProvider provider = (android.content.ContentProvider) classLoader
                .loadClass(providerInfo.name).newInstance();

            provider.attachInfo(application, providerInfo);

            Slog.d(TAG, "Content provider installed: " + providerInfo.name);

        } catch (Exception e) {
            Slog.e(TAG, "Error installing content provider " + providerInfo.name, e);
        }
    }

    /**
     * Check if a ContentProvider is a known anti-virtual-environment detector.
     * These providers detect sandboxed environments and force-kill the app.
     */
    private static boolean isAntiDetectProvider(String className) {
        String lower = className.toLowerCase();
        // Meituan Hades anti-cheat
        return lower.contains("hades")
                || lower.contains("ztuni")
                // Douyin/TikTok security
                || lower.contains("securityguard")
                || lower.contains("avdetector")
                // Common detection patterns
                || lower.contains("virtualdetect")
                || lower.contains("sandboxdetect")
                || lower.contains("emulatordetect")
                || lower.contains("fridadetect")
                || lower.contains("hookdetect")
                || lower.contains("xposeddetect")
                || lower.contains("magiskdetect");
    }
    
    
    private void setApplication(Application application) {
        try {
            mInitialApplication = application;
            BRActivityThread.get(BlackBoxCore.mainThread())._set_mInitialApplication(application);
            Slog.d(TAG, "Application set in ActivityThread successfully");
        } catch (Exception e) {
            Slog.e(TAG, "Error setting application in ActivityThread", e);
        }
    }

    private void handleSecurityException(SecurityException se, String packageName, String processName, Context packageContext) {
        Slog.w(TAG, "Handling SecurityException for " + packageName);
        
        
        try {
                            Application basicApp = createMinimalApplication(packageContext, packageName);
            if (basicApp != null) {
                mInitialApplication = basicApp;
                BRActivityThread.get(BlackBoxCore.mainThread())._set_mInitialApplication(mInitialApplication);
                ContextCompat.fix(mInitialApplication);
                
                
                Slog.w(TAG, "Created basic application, skipping problematic operations");
                return;
            }
        } catch (Exception e) {
            Slog.e(TAG, "Failed to create basic application after SecurityException: " + e.getMessage());
        }
        
        
        throw new RuntimeException("Unable to handle SecurityException", se);
    }

    private void installProvidersWithErrorHandling(Context context, String processName, List<ProviderInfo> providers) {
        long origId = Binder.clearCallingIdentity();
        try {
            for (ProviderInfo providerInfo : providers) {
                try {
                    if (processName.equals(providerInfo.processName) ||
                            providerInfo.processName.equals(context.getPackageName()) || providerInfo.multiprocess) {
                        installProvider(BlackBoxCore.mainThread(), context, providerInfo, null);
                    }
                } catch (SecurityException se) {
                    Slog.w(TAG, "SecurityException installing provider " + providerInfo.name + ": " + se.getMessage());
                    
                } catch (Throwable t) {
                    Slog.w(TAG, "Error installing provider " + providerInfo.name + ": " + t.getMessage());
                    
                }
            }
        } finally {
            Binder.restoreCallingIdentity(origId);
            try {
                ContentProviderDelegate.init();
            } catch (Exception e) {
                Slog.w(TAG, "Error initializing ContentProviderDelegate: " + e.getMessage());
            }
        }
    }

    public static Context createPackageContext(ApplicationInfo info) {
        try {
            return BlackBoxCore.getContext().createPackageContext(info.packageName,
                    Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY);
        } catch (Exception e) {
            e.printStackTrace();
        }
        return null;
    }

    /**
     * A package context can be created from the base APK before the virtual
     * LoadedApk's ApplicationInfo is installed. Add every copied split to the
     * same AssetManager before the cloned Application is created so layouts,
     * drawables, and other resources packaged in splits remain resolvable.
     */
    private static void ensureSplitApkAssets(Context packageContext, ApplicationInfo info) {
        if (packageContext == null || info == null || info.splitSourceDirs == null
                || info.splitSourceDirs.length == 0) {
            return;
        }
        try {
            android.content.res.AssetManager assets = packageContext.getAssets();
            int added = 0;
            for (String splitPath : info.splitSourceDirs) {
                if (splitPath == null || splitPath.isEmpty() || !new File(splitPath).isFile()) {
                    Slog.w(TAG, "Skipping unavailable split resource APK for "
                            + info.packageName + ": " + splitPath);
                    continue;
                }
                Integer cookie = BRAssetManager.get(assets).addAssetPath(splitPath);
                if (cookie != null && cookie != 0) {
                    added++;
                } else {
                    Slog.w(TAG, "Could not add split resource APK for "
                            + info.packageName + ": " + splitPath);
                }
            }
            if (added > 0) {
                Slog.i(TAG, "Added " + added + " split resource APKs for " + info.packageName);
            }
        } catch (Throwable error) {
            Slog.w(TAG, "Could not add split resource APKs for " + info.packageName
                    + ": " + error.getClass().getSimpleName());
        }
    }

    /**
     * API 35 can create the virtual GSF LoadedApk with an empty dex path even
     * though its copied base APK contains GservicesProvider. Install an explicit
     * loader for the virtual APK before ActivityThread attaches its providers.
     */
    private static void ensureGsfProviderClassLoader(String packageName, Object loadedApk,
                                                       ApplicationInfo applicationInfo) {
        if (!"com.google.android.gsf".equals(packageName)
                || applicationInfo == null || TextUtils.isEmpty(applicationInfo.sourceDir)) {
            return;
        }
        StringBuilder codePath = new StringBuilder(applicationInfo.sourceDir);
        if (applicationInfo.splitSourceDirs != null) {
            for (String splitPath : applicationInfo.splitSourceDirs) {
                if (!TextUtils.isEmpty(splitPath)) {
                    codePath.append(File.pathSeparator).append(splitPath);
                }
            }
        }

        ClassLoader classLoader = new dalvik.system.PathClassLoader(
                codePath.toString(), applicationInfo.nativeLibraryDir,
                ClassLoader.getSystemClassLoader());
        try {
            classLoader.loadClass("com.google.android.gsf.gservices.GservicesProvider");
            Reflector.with(loadedApk).field("mClassLoader").set(classLoader);
            Slog.i(TAG, "Installed virtual GSF provider class loader sourceDir="
                    + applicationInfo.sourceDir + " splitCount="
                    + (applicationInfo.splitSourceDirs == null
                    ? 0 : applicationInfo.splitSourceDirs.length));
        } catch (Throwable error) {
            Slog.e(TAG, "Could not load virtual GSF provider from "
                    + applicationInfo.sourceDir, error);
        }
    }

    
    private static Context createMinimalPackageContext(ApplicationInfo info) {
        try {
            
            Context baseContext = BlackBoxCore.getContext();
            
            
            try {
                Context packageContext = baseContext.createPackageContext(info.packageName, 0);
                if (packageContext != null) {
                    Slog.d(TAG, "Successfully created package context with minimal flags for " + info.packageName);
                    return packageContext;
                }
            } catch (Exception e) {
                Slog.w(TAG, "Failed to create package context with minimal flags for " + info.packageName + ": " + e.getMessage());
            }
            
            
            try {
                Context packageContext = baseContext.createPackageContext(info.packageName, Context.CONTEXT_IGNORE_SECURITY);
                if (packageContext != null) {
                    Slog.d(TAG, "Successfully created package context with ignore security for " + info.packageName);
                    return packageContext;
                }
            } catch (Exception e) {
                Slog.w(TAG, "Failed to create package context with ignore security for " + info.packageName + ": " + e.getMessage());
            }
            
            
            try {
                Context packageContext = baseContext.createPackageContext(info.packageName, Context.CONTEXT_INCLUDE_CODE);
                if (packageContext != null) {
                    Slog.d(TAG, "Successfully created package context with include code for " + info.packageName);
                    return packageContext;
                }
            } catch (Exception e) {
                Slog.w(TAG, "Failed to create package context with include code for " + info.packageName + ": " + e.getMessage());
            }
            
        } catch (Exception e) {
            Slog.e(TAG, "Failed to create minimal package context for " + info.packageName + ": " + e.getMessage());
        }
        
        
        Slog.w(TAG, "Using base context as fallback for " + info.packageName);
        return createWrappedBaseContext(info.packageName);
    }

    
    private static Context createWrappedBaseContext(String packageName) {
        try {
            Context baseContext = BlackBoxCore.getContext();
            
            
            return new ContextWrapper(baseContext) {
                @Override
                public String getPackageName() {
                    return packageName;
                }
                
                @Override
                public PackageManager getPackageManager() {
                    return baseContext.getPackageManager();
                }
                
                @Override
                public Resources getResources() {
                    return baseContext.getResources();
                }
                
                @Override
                public ClassLoader getClassLoader() {
                    return baseContext.getClassLoader();
                }
                
                @Override
                public Context getApplicationContext() {
                    return baseContext.getApplicationContext();
                }
            };
        } catch (Exception e) {
            Slog.e(TAG, "Failed to create wrapped base context for " + packageName + ": " + e.getMessage());
            
            return BlackBoxCore.getContext();
        }
    }

    private void installProviders(Context context, String processName, List<ProviderInfo> provider) {
        long origId = Binder.clearCallingIdentity();
        try {
            for (ProviderInfo providerInfo : provider) {
                try {
                    // Skip known anti-virtual-environment detection providers.
                    if (providerInfo.name != null && isAntiDetectProvider(providerInfo.name)) {
                        Slog.w(TAG, "Skipping anti-detect ContentProvider: " + providerInfo.name);
                        continue;
                    }
                    if (processName.equals(providerInfo.processName) ||
                            providerInfo.processName.equals(context.getPackageName()) || providerInfo.multiprocess) {
                        installProvider(BlackBoxCore.mainThread(), context, providerInfo, null);
                    }
                } catch (Throwable ignored) {
                }
            }
        } finally {
            Binder.restoreCallingIdentity(origId);
            ContentProviderDelegate.init();
        }
    }

    public Object getPackageInfo() {
        return mBoundApplication.info;
    }

    public static Object installProvider(Object mainThread, Context context, ProviderInfo providerInfo, Object holder) throws Throwable {
        Method installProvider = Reflector.findMethodByFirstName(mainThread.getClass(), "installProvider");
        if (installProvider == null) {
            return null;
        }

        String providerKey = providerKey(providerInfo);
        Set<String> installing = sProvidersBeingInstalled.get();
        if (installing == null) {
            installing = new HashSet<>();
            sProvidersBeingInstalled.set(installing);
        }
        boolean firstInstallOnThread = installing.add(providerKey);
        try {
            installProvider.setAccessible(true);
            return installProvider.invoke(mainThread, context, holder, providerInfo, false, true, true);
        } finally {
            if (firstInstallOnThread) {
                installing.remove(providerKey);
                if (installing.isEmpty()) sProvidersBeingInstalled.remove();
            }
        }
    }

    public static boolean isProviderBeingInstalled(ProviderInfo providerInfo) {
        Set<String> installing = sProvidersBeingInstalled.get();
        return providerInfo != null && installing != null && installing.contains(providerKey(providerInfo));
    }

    private static String providerKey(ProviderInfo providerInfo) {
        if (providerInfo == null) return "<unknown-provider>";
        return String.valueOf(providerInfo.packageName) + "/" + String.valueOf(providerInfo.name);
    }



    @Override
    public IBinder getActivityThread() {
        return BRActivityThread.get(BlackBoxCore.mainThread()).getApplicationThread();
    }

    @Override
    public void bindApplication() {
        if (!isInit()) {
            bindApplication(getAppPackageName(), getAppProcessName());
        }
    }

    @Override
    public void stopService(Intent intent) {
        AppServiceDispatcher.get().stopService(intent);
    }

    @Override
    public void restartJobService(String selfId) throws RemoteException {

    }

    @Override
    public IBinder acquireContentProviderClient(ProviderInfo providerInfo) throws RemoteException {
        if (!isInit()) {
            bindApplication(BActivityThread.getAppConfig().packageName, BActivityThread.getAppConfig().processName);
        }

        if (isProviderBeingInstalled(providerInfo)) {
            Slog.d(TAG, "Skipping recursive acquisition while virtual provider initializes: "
                    + providerInfo.authority);
            return null;
        }

        IBinder providerBinder = findInstalledProvider(providerInfo.authority);
        if (providerBinder != null) {
            return providerBinder;
        }

        // Providers in a virtual app process are already attached to this
        // ActivityThread. Resolving them again through the host Context loops
        // back through getContentProvider and can return null for same-process
        // Google providers such as GSF's gservices provider.
        if (mInitialApplication != null && mBoundApplication != null
                && (providerInfo.multiprocess
                || providerInfo.processName.equals(mBoundApplication.processName))) {
            long originalIdentity = Binder.clearCallingIdentity();
            try {
                Object holder = installProvider(
                        BlackBoxCore.mainThread(), mInitialApplication, providerInfo, null);
                if (holder != null) {
                    IInterface provider = BRContentProviderHolderOreo.get(holder).provider();
                    if (provider != null) {
                        return provider.asBinder();
                    }
                }
                providerBinder = findInstalledProvider(providerInfo.authority);
                if (providerBinder != null) {
                    return providerBinder;
                }
            } catch (Throwable error) {
                Slog.e(TAG, "Could not install virtual content provider "
                        + providerInfo.authority + " in " + mBoundApplication.processName, error);
            } finally {
                Binder.restoreCallingIdentity(originalIdentity);
            }
        }
        return null;
    }

    private IBinder findInstalledProvider(String authorityList) {
        if (authorityList == null || authorityList.isEmpty()) {
            return null;
        }
        try {
            Map<?, ?> providerMap = BRActivityThread.get(BlackBoxCore.mainThread()).mProviderMap();
            if (providerMap == null || providerMap.isEmpty()) {
                return null;
            }
            for (Object record : providerMap.values()) {
                if (record == null) {
                    continue;
                }
                String[] authorities = BRActivityThreadProviderClientRecordP.get(record).mNames();
                IInterface provider = BRActivityThreadProviderClientRecordP.get(record).mProvider();
                if (authorities == null || provider == null) {
                    continue;
                }
                for (String authority : authorityList.split(";")) {
                    for (String installedAuthority : authorities) {
                        if (authority.equals(installedAuthority)) {
                            return provider.asBinder();
                        }
                    }
                }
            }
        } catch (Throwable error) {
            Slog.w(TAG, "Could not inspect installed virtual content providers", error);
        }
        return null;
    }

    @Override
    public IBinder peekService(Intent intent) {
        return AppServiceDispatcher.get().peekService(intent);
    }

    @Override
    public void finishActivity(final IBinder token) {
        mH.post(() -> {
            Map<IBinder, Object> activities = BRActivityThread.get(BlackBoxCore.mainThread()).mActivities();
            if (activities.isEmpty())
                return;
            Object clientRecord = activities.get(token);
            if (clientRecord == null)
                return;
            Activity activity = getActivityByToken(token);

            while (activity.getParent() != null) {
                activity = activity.getParent();
            }

            int resultCode = BRActivity.get(activity).mResultCode();
            Intent resultData = BRActivity.get(activity).mResultData();
            ActivityManagerCompat.finishActivity(token, resultCode, resultData);
            BRActivity.get(activity)._set_mFinished(true);
        });
    }

    @Override
    public void handleNewIntent(final IBinder token, final Intent intent) {
        mH.post(() -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // Current ActivityThread.handleNewIntent takes an ActivityClientRecord,
                // not the IBinder accepted by the old mirror. Hidden lookups can also
                // be filtered entirely, which used to silently drop CLEAR_TOP intents.
                Activity activity = getActivityByToken(token);
                if (activity == null) {
                    Slog.w(TAG, "new_intent delivery skipped: activity no longer exists");
                    return;
                }
                VirtualNewIntentDispatcher.deliver(activity, intent, AppInstrumentation.get());
                Slog.i(TAG, "new_intent delivered via public instrumentation activity="
                        + activity.getClass().getName() + " userId=" + getUserId());
                return;
            }
            Intent newIntent;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                newIntent = BRReferrerIntent.get()._new(intent, BlackBoxCore.getHostPkg());
            } else {
                newIntent = intent;
            }
            Object mainThread = BlackBoxCore.mainThread();
            if (BRActivityThread.get(BlackBoxCore.mainThread())._check_performNewIntents(null, null) != null) {
                BRActivityThread.get(mainThread).performNewIntents(
                        token,
                        Collections.singletonList(newIntent)
                );
            } else if (BRActivityThreadNMR1.get(mainThread)._check_performNewIntents(null, null, false) != null) {
                BRActivityThreadNMR1.get(mainThread).performNewIntents(
                        token,
                        Collections.singletonList(newIntent),
                        true);
            } else if (BRActivityThreadQ.get(mainThread)._check_handleNewIntent(null, null) != null) {
                BRActivityThreadQ.get(mainThread).handleNewIntent(token, Collections.singletonList(newIntent));
            }
        });
    }

    @Override
    public void scheduleReceiver(ReceiverData data) throws RemoteException {
        if (!isInit()) {
            bindApplication();
        }
        mH.post(() -> {
            BroadcastReceiver mReceiver = null;
            Intent intent = data.intent;
            ActivityInfo activityInfo = data.activityInfo;
            BroadcastReceiver.PendingResult pendingResult = data.data.build();

            try {
                Context baseContext = mInitialApplication.getBaseContext();
                ClassLoader classLoader = baseContext.getClassLoader();
                intent.setExtrasClassLoader(classLoader);

                mReceiver = (BroadcastReceiver) classLoader.loadClass(activityInfo.name).newInstance();
                BRBroadcastReceiver.get(mReceiver).setPendingResult(pendingResult);
                mReceiver.onReceive(baseContext, intent);
                BroadcastReceiver.PendingResult finish = BRBroadcastReceiver.get(mReceiver).getPendingResult();
                if (finish != null) {
                    finish.finish();
                }
                BlackBoxCore.getBActivityManager().finishBroadcast(data.data);
            } catch (Throwable throwable) {
                throwable.printStackTrace();
                Slog.e(TAG,
                        "Error receiving broadcast " + intent
                                + " in " + mReceiver);
            }
        });
    }

    public static Activity getActivityByToken(IBinder token) {
        Map<IBinder, Object> iBinderObjectMap =
                BRActivityThread.get(BlackBoxCore.mainThread()).mActivities();
        return BRActivityThreadActivityClientRecord.get(iBinderObjectMap.get(token)).activity();
    }

    private void onBeforeCreateApplication(String packageName, String processName, Context context) {
        for (AppLifecycleCallback appLifecycleCallback : BlackBoxCore.get().getAppLifecycleCallbacks()) {
            appLifecycleCallback.beforeCreateApplication(packageName, processName, context, BActivityThread.getUserId());
        }
    }

    private void onBeforeApplicationOnCreate(String packageName, String processName, Application application) {
        for (AppLifecycleCallback appLifecycleCallback : BlackBoxCore.get().getAppLifecycleCallbacks()) {
            appLifecycleCallback.beforeApplicationOnCreate(packageName, processName, application, BActivityThread.getUserId());
        }
    }

    private void onAfterApplicationOnCreate(String packageName, String processName, Application application) {
        for (AppLifecycleCallback appLifecycleCallback : BlackBoxCore.get().getAppLifecycleCallbacks()) {
            appLifecycleCallback.afterApplicationOnCreate(packageName, processName, application, BActivityThread.getUserId());
        }
    }

    
    public static void ensureActivityContext(Activity activity) {
        if (activity == null) {
            return;
        }
        
        try {
            
            Context currentContext = activity.getBaseContext();
            if (currentContext != null) {
                Slog.d(TAG, "Activity already has context: " + activity.getClass().getName());
                return;
            }
            
            Slog.w(TAG, "Activity has null context, ensuring valid context: " + activity.getClass().getName());
            
            
            Context validContext = null;
            try {
                validContext = getApplication();
                if (validContext == null) {
                    validContext = BlackBoxCore.getContext();
                }
            } catch (Exception e) {
                Slog.w(TAG, "Could not get application context: " + e.getMessage());
                validContext = BlackBoxCore.getContext();
            }
            
            if (validContext != null) {
                
                try {
                    Context packageContext = validContext.createPackageContext(
                        activity.getPackageName(),
                        Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY
                    );
                    
                    
                    java.lang.reflect.Method attachBaseContext = Activity.class.getDeclaredMethod("attachBaseContext", Context.class);
                    attachBaseContext.setAccessible(true);
                    attachBaseContext.invoke(activity, packageContext);
                    Slog.d(TAG, "Successfully attached package context to activity: " + activity.getClass().getName());
                } catch (Exception e) {
                    Slog.w(TAG, "Could not attach base context to activity: " + e.getMessage());
                }
            }
        } catch (Exception e) {
            Slog.e(TAG, "Error ensuring activity context: " + e.getMessage());
        }
    }

    
    public static void hookActivityThread() {
        try {
            
            Object activityThread = BlackBoxCore.mainThread();
            if (activityThread != null) {
                
                Instrumentation instrumentation = BRActivityThread.get(activityThread).mInstrumentation();
                if (instrumentation != null) {
                    Slog.d(TAG, "Found ActivityThread instrumentation, ensuring it's our AppInstrumentation");
                    
                    
                    if (!(instrumentation instanceof AppInstrumentation)) {
                        Slog.w(TAG, "ActivityThread instrumentation is not our AppInstrumentation, attempting to replace");
                        
                        
                        try {
                            AppInstrumentation appInstrumentation = AppInstrumentation.get();
                            appInstrumentation.injectHook();
                            Slog.d(TAG, "Successfully replaced ActivityThread instrumentation with AppInstrumentation");
                        } catch (Exception e) {
                            Slog.w(TAG, "Could not replace ActivityThread instrumentation: " + e.getMessage());
                        }
                    } else {
                        Slog.d(TAG, "ActivityThread instrumentation is already our AppInstrumentation");
                    }
                } else {
                    Slog.w(TAG, "ActivityThread instrumentation is null");
                }
            } else {
                Slog.w(TAG, "ActivityThread is null");
            }
        } catch (Exception e) {
            Slog.e(TAG, "Error hooking ActivityThread: " + e.getMessage());
        }
    }

    
    private Application createMinimalApplication(Context packageContext, String packageName) {
        try {
            Slog.d(TAG, "Creating minimal application for " + packageName);
            
            
            Application app = new Application() {
                @Override
                public void onCreate() {
                    super.onCreate();
                    Slog.d(TAG, "Minimal application onCreate called for " + packageName);
                }
                
                @Override
                public String getPackageName() {
                    return packageName;
                }
                
                @Override
                public Context getApplicationContext() {
                    return this;
                }
            };
            
            
            if (packageContext != null) {
                try {
                    Method attachBaseContext = Application.class.getDeclaredMethod("attachBaseContext", Context.class);
                    attachBaseContext.setAccessible(true);
                    attachBaseContext.invoke(app, packageContext);
                    Slog.d(TAG, "Successfully attached base context to minimal application for " + packageName);
                } catch (Exception e) {
                    Slog.w(TAG, "Could not attach base context to minimal application: " + e.getMessage());
                }
            } else {
                Slog.w(TAG, "Package context is null, cannot attach base context to minimal application");
            }
            
            Slog.d(TAG, "Minimal application created successfully for " + packageName);
            return app;
        } catch (Exception e) {
            Slog.e(TAG, "Error creating minimal application for " + packageName, e);
            return null;
        }
    }

    public static class AppBindData {
        String processName;
        ApplicationInfo appInfo;
        List<ProviderInfo> providers;
        Object info;
    }
}
