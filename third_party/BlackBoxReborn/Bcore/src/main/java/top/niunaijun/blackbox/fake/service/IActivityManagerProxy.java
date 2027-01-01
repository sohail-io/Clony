package top.niunaijun.blackbox.fake.service;

import android.Manifest;
import android.app.ActivityManager;
import android.app.IServiceConnection;
import android.content.ComponentName;
import android.content.Context;
import android.content.IIntentReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.PackageInfo;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Binder;
import android.os.Bundle;
import android.util.Log;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Objects;

import black.android.app.BRActivityManagerNative;
import black.android.app.BRActivityManagerOreo;
import black.android.app.BRIActivityManagerContentProviderHolder;
import black.android.app.BRLoadedApkReceiverDispatcher;
import black.android.app.BRLoadedApkReceiverDispatcherInnerReceiver;
import black.android.app.BRLoadedApkServiceDispatcher;
import black.android.app.BRLoadedApkServiceDispatcherInnerConnection;
import black.android.content.BRContentProviderHolderOreo;
import black.android.content.BRContentProviderNative;
import black.android.content.pm.BRUserInfo;
import black.android.util.BRSingleton;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.app.dispatcher.AppServiceDispatcher;
import top.niunaijun.blackbox.core.env.AppSystemEnv;
import top.niunaijun.blackbox.core.system.accounts.BAccountManagerService;
import top.niunaijun.blackbox.entity.AppConfig;
import top.niunaijun.blackbox.entity.am.RunningAppProcessInfo;
import top.niunaijun.blackbox.entity.am.RunningServiceInfo;
import top.niunaijun.blackbox.fake.delegate.ContentProviderDelegate;
import top.niunaijun.blackbox.fake.delegate.InnerReceiverDelegate;
import top.niunaijun.blackbox.fake.delegate.ServiceConnectionDelegate;
import top.niunaijun.blackbox.fake.frameworks.BActivityManager;
import top.niunaijun.blackbox.fake.frameworks.BLocationManager;
import top.niunaijun.blackbox.fake.frameworks.BPackageManager;
import top.niunaijun.blackbox.fake.hook.ClassInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.fake.hook.ScanClass;
import top.niunaijun.blackbox.fake.service.base.PkgMethodProxy;
import top.niunaijun.blackbox.fake.service.context.providers.ContentProviderStub;
import top.niunaijun.blackbox.proxy.ProxyManifest;
import top.niunaijun.blackbox.proxy.record.ProxyBroadcastRecord;
import top.niunaijun.blackbox.proxy.record.ProxyPendingRecord;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.HostRuntimePermissions;
import top.niunaijun.blackbox.utils.Reflector;
import top.niunaijun.blackbox.utils.compat.ActivityManagerCompat;
import top.niunaijun.blackbox.utils.compat.BundleCompat;
import top.niunaijun.blackbox.utils.compat.BuildCompat;
import top.niunaijun.blackbox.utils.compat.ParceledListSliceCompat;
import top.niunaijun.blackbox.utils.compat.TaskDescriptionCompat;
import top.niunaijun.blackbox.utils.Slog;

import static android.content.Context.RECEIVER_EXPORTED;
import static android.content.Context.RECEIVER_NOT_EXPORTED;
import static android.content.pm.PackageManager.GET_META_DATA;
import static android.content.pm.PackageManager.PERMISSION_GRANTED;


@ScanClass(ActivityManagerCommonProxy.class)
public class IActivityManagerProxy extends ClassInvocationStub {
    public static final String TAG = "ActivityManagerStub";
    private static final String SETUPWIZARD_PARTNER_AUTHORITY =
            "com.google.android.setupwizard.partner";

    @Override
    protected Object getWho() {
        Object iActivityManager = null;
        if (BuildCompat.isOreo()) {
            iActivityManager = BRActivityManagerOreo.get().IActivityManagerSingleton();
        } else if (BuildCompat.isL()) {
            iActivityManager = BRActivityManagerNative.get().gDefault();
        }
        return BRSingleton.get(iActivityManager).get();
    }

    @Override
    protected void inject(Object base, Object proxy) {
        Object iActivityManager = null;
        if (BuildCompat.isOreo()) {
            iActivityManager = BRActivityManagerOreo.get().IActivityManagerSingleton();
        } else if (BuildCompat.isL()) {
            iActivityManager = BRActivityManagerNative.get().gDefault();
        }
        BRSingleton.get(iActivityManager)._set_mInstance(proxy);
    }

    @Override
    public boolean isBadEnv() {
        return getProxyInvocation() != getWho();
    }

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
        addMethodHook(new PkgMethodProxy("getAppStartMode"));
        addMethodHook(new PkgMethodProxy("setAppLockedVerifying"));
        addMethodHook(new PkgMethodProxy("reportJunkFromApp"));
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        try {
            return super.invoke(proxy, method, args);
        } catch (Throwable error) {
            // Preserve the service's actual result and failure. Returning generic defaults here
            // can unbox null for primitive AIDL results, while replaying an exception can run a
            // request twice. Callers that can recover must handle their own specific failure.
            Slog.e(TAG, "ActivityManager call failed: " + method.getName(), error);
            throw error;
        }
    }

    @ProxyMethod("getContentProvider")
    public static class GetContentProvider extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int authIndex = getAuthIndex();
            Object auth = args[authIndex];
            Object content = null;

            if (auth instanceof String) {
                if (ProxyManifest.isProxy((String) auth)) {
                    return method.invoke(who, args);
                }

                String authority = (String) auth;
                String providerAuthority = resolveGoogleProviderAuthority(authority);
                if (!providerAuthority.equals(authority)) {
                    args[authIndex] = providerAuthority;
                    Slog.i(TAG, "Mapped legacy Google provider authority=" + authority
                            + " to=" + providerAuthority);
                }
                boolean googleProviderAuthority = providerAuthority.contains("com.google.android.gms")
                        || authority.contains("com.android.vending")
                        || authority.contains("com.google.android.gsf")
                        || SETUPWIZARD_PARTNER_AUTHORITY.equals(authority)
                        || "com.google.settings".equals(authority);
                ProviderInfo virtualGoogleProvider = googleProviderAuthority
                        ? BlackBoxCore.getBPackageManager().resolveContentProvider(
                                providerAuthority, GET_META_DATA, BActivityThread.getUserId())
                        : null;
                if (googleProviderAuthority && virtualGoogleProvider == null) {
                    // Some GMS authorities are omitted from the virtual authority
                    // index even though their provider is present in the package.
                    // Find it from the virtual package's provider list and resolve
                    // it by component, still inside the selected virtual user.
                    String[] googlePackages = {"com.google.android.gms", "com.google.android.gsf",
                            "com.android.vending", "com.google.android.partnersetup"};
                    for (String packageName : googlePackages) {
                        if (!BlackBoxCore.get().isInstalled(packageName, BActivityThread.getUserId())) {
                            continue;
                        }
                        PackageInfo packageInfo = BlackBoxCore.getBPackageManager().getPackageInfo(
                                packageName, PackageManager.GET_PROVIDERS | GET_META_DATA,
                                BActivityThread.getUserId());
                        if (packageInfo == null || packageInfo.providers == null) continue;
                        for (ProviderInfo provider : packageInfo.providers) {
                            if (!containsAuthority(provider.authority, providerAuthority)) continue;
                            ProviderInfo componentInfo = BlackBoxCore.getBPackageManager().getProviderInfo(
                                    new ComponentName(packageName, provider.name), GET_META_DATA,
                                    BActivityThread.getUserId());
                            virtualGoogleProvider = componentInfo != null ? componentInfo : provider;
                            Slog.i(TAG, "Resolved Google provider by virtual package list authority="
                                    + authority + " package=" + packageName + " component="
                                    + provider.name);
                            break;
                        }
                        if (virtualGoogleProvider != null) break;
                    }
                }

                if (shouldUseSetupWizardPartnerProviderFallback(authority,
                        virtualGoogleProvider != null, hostHasSetupWizardPartnerProvider())) {
                    return getSetupWizardPartnerProviderFallback(who, method, args, authIndex,
                            authority);
                }

                if (BuildCompat.isQ()) {
                    args[1] = BlackBoxCore.getHostPkg();
                }

                boolean useRealProvider = auth.equals("settings")
                        || auth.equals("media")
                        || auth.equals("telephony")
                        || auth.equals("com.huawei.android.launcher.settings")
                        || auth.equals("com.hihonor.android.launcher.settings")
                        || (googleProviderAuthority && virtualGoogleProvider == null);
                if (useRealProvider) {
                    if (auth.equals("com.google.android.setupwizard.partner")) {
                        Slog.i(TAG, "SetupWizard provider requested through getContentProvider");
                    }
                    if (auth.equals("media")) {
                        int userIndex = getUserIndex();
                        if (userIndex >= 0 && userIndex < args.length
                                && args[userIndex] instanceof Integer) {
                            int requestedUserId = (Integer) args[userIndex];
                            int hostUserId = BlackBoxCore.getHostUserId();
                            if (requestedUserId != hostUserId) {
                                args[userIndex] = hostUserId;
                                Slog.d(TAG, "Routing media provider from virtual user "
                                        + requestedUserId + " to host user " + hostUserId);
                            }
                        }
                    }
                    content = method.invoke(who, args);
                    ContentProviderDelegate.update(content, (String) auth);
                    return content;
                } else {
                    ProviderInfo providerInfo = virtualGoogleProvider != null
                            ? virtualGoogleProvider
                            : BlackBoxCore.getBPackageManager().resolveContentProvider(
                                    providerAuthority, GET_META_DATA, BActivityThread.getUserId());
                    if (providerInfo == null) {
                        return null;
                    }

                    if (BActivityThread.isProviderBeingInstalled(providerInfo)) {
                        // A Google provider can query its own authority from onCreate().
                        // Its virtual binder is not published yet, so installing it again
                        // here recursively re-enters onCreate() until the process fails.
                        // Use the device provider for this startup-time self-query.
                        int userIndex = getUserIndex();
                        if (userIndex >= 0 && userIndex < args.length) {
                            args[userIndex] = BlackBoxCore.getHostUserId();
                        }
                        Slog.i(TAG, "Using host provider for startup self-query authority="
                                + authority + " package=" + providerInfo.packageName);
                        content = method.invoke(who, args);
                        ContentProviderDelegate.update(content, authority);
                        return content;
                    }

                    if (googleProviderAuthority) {
                        Slog.d(TAG, "Routing Google provider authority=" + authority
                                + " to virtual package=" + providerInfo.packageName
                                + " userId=" + BActivityThread.getUserId());
                    }

                    IBinder providerBinder = null;
                    int providerBpid = -1;
                    if (BActivityThread.getAppPid() != -1) {
                        AppConfig appConfig = BlackBoxCore.getBActivityManager()
                                .initProcess(
                                        providerInfo.packageName,
                                        providerInfo.processName,
                                        BActivityThread.getUserId());
                        if (appConfig == null) {
                            Slog.e(TAG, "Could not start virtual provider process package="
                                    + providerInfo.packageName + " authority=" + authority
                                    + " userId=" + BActivityThread.getUserId());
                            return null;
                        }
                        providerBpid = appConfig.bpid;
                        if (appConfig.bpid != BActivityThread.getAppPid()) {
                            providerBinder = BlackBoxCore.getBActivityManager()
                                    .acquireContentProviderClient(providerInfo);
                        } else {
                            // A provider in this app process is already attached
                            // to the local ActivityThread. Acquire its binder from
                            // that thread instead of returning a null holder.
                            providerBinder = BActivityThread.currentActivityThread()
                                    .acquireContentProviderClient(providerInfo);
                        }
                        args[authIndex] = ProxyManifest.getProxyAuthorities(appConfig.bpid);
                        args[getUserIndex()] = BlackBoxCore.getHostUserId();
                    }
                    if (providerBinder == null) {
                        return null;
                    }

                    content = method.invoke(who, args);
                    Reflector.with(content).field("info").set(providerInfo);
                    Reflector.with(content)
                            .field("provider")
                            .set(
                                    new ContentProviderStub()
                                            .wrapper(
                                                    BRContentProviderNative.get().asInterface(providerBinder),
                                                    providerInfo.packageName,
                                                    providerInfo.authority));
                    if (providerBpid == BActivityThread.getAppPid()
                            && "com.google.android.gm".equals(providerInfo.packageName)) {
                        // Gmail can query its own SAPI provider from a background cursor loader.
                        // The proxy provider shares the clone process, so ActivityManager returns
                        // a local holder without a ContentProviderConnection. Mark that holder as
                        // local to keep API 35 from calling refContentProvider(null, ...).
                        Reflector.with(content).field("noReleaseNeeded").set(true);
                        Slog.i(TAG, "Using local Gmail provider holder authority="
                                + providerInfo.authority);
                    }
                }

                return content;
            }
            return method.invoke(who, args);
        }

        private static boolean containsAuthority(String authorityList, String authority) {
            if (authorityList == null || authority == null) return false;
            for (String candidate : authorityList.split(";")) {
                if (authority.equals(candidate)) return true;
            }
            return false;
        }

        public static boolean shouldUseSetupWizardPartnerProviderFallback(String authority,
                boolean virtualProviderAvailable, boolean hostProviderAvailable) {
            return SETUPWIZARD_PARTNER_AUTHORITY.equals(authority)
                    && !virtualProviderAvailable && !hostProviderAvailable;
        }

        private static boolean hostHasSetupWizardPartnerProvider() {
            try {
                Context context = BlackBoxCore.getContext();
                return context != null && context.getPackageManager()
                        .resolveContentProvider(SETUPWIZARD_PARTNER_AUTHORITY, 0) != null;
            } catch (Throwable error) {
                Slog.w(TAG, "Could not check the device SetupWizard partner provider", error);
                return false;
            }
        }

        private static Object getSetupWizardPartnerProviderFallback(Object who, Method method,
                Object[] args, int authorityIndex, String requestedAuthority) throws Throwable {
            Object[] fallbackArgs = setupWizardFallbackArguments(
                    args, authorityIndex, BlackBoxCore.getHostPkg());
            Object holder = method.invoke(who, fallbackArgs);
            if (holder == null) return null;

            ProviderInfo settingsProvider = (ProviderInfo) Reflector.with(holder).field("info").get();
            if (settingsProvider == null) return holder;
            ProviderInfo partnerProvider = new ProviderInfo(settingsProvider);
            partnerProvider.authority = requestedAuthority;
            Reflector.with(holder).field("info").set(partnerProvider);
            IInterface emptyProvider = createEmptySetupWizardPartnerProvider();
            if (BuildCompat.isOreo()) {
                BRContentProviderHolderOreo.get(holder)._set_provider(emptyProvider);
            } else {
                BRIActivityManagerContentProviderHolder.get(holder)._set_provider(emptyProvider);
            }
            Slog.i(TAG, "Using local empty SetupWizard partner config provider");
            return holder;
        }

        public static IInterface createEmptySetupWizardPartnerProvider() {
            try {
                Class<?> providerInterface = Class.forName("android.content.IContentProvider");
                IBinder binder = new Binder();
                Object provider = java.lang.reflect.Proxy.newProxyInstance(
                        providerInterface.getClassLoader(), new Class<?>[]{providerInterface},
                        (proxy, method, args) -> {
                            String methodName = method.getName();
                            if ("asBinder".equals(methodName)) return binder;
                            if ("call".equals(methodName)) return new Bundle();
                            Class<?> returnType = method.getReturnType();
                            if (returnType == void.class) return null;
                            if (returnType == boolean.class) return false;
                            if (returnType == byte.class) return (byte) 0;
                            if (returnType == short.class) return (short) 0;
                            if (returnType == int.class) return 0;
                            if (returnType == long.class) return 0L;
                            if (returnType == float.class) return 0f;
                            if (returnType == double.class) return 0d;
                            if (returnType == char.class) return '\0';
                            if (returnType.isArray()) {
                                return Array.newInstance(returnType.getComponentType(), 0);
                            }
                            return null;
                        });
                return (IInterface) provider;
            } catch (Throwable error) {
                throw new IllegalStateException(
                        "Could not create local SetupWizard partner config provider", error);
            }
        }

        public static Object[] setupWizardFallbackArguments(Object[] args, int authorityIndex,
                String hostPackage) {
            if (args == null || authorityIndex < 0 || authorityIndex >= args.length) {
                return args;
            }
            Object[] fallbackArgs = args.clone();
            if (BuildCompat.isQ() && fallbackArgs.length > 1 && hostPackage != null) {
                // The virtual GMS package name cannot pass the host Binder UID's
                // package check when the Settings provider is acquired directly.
                fallbackArgs[1] = hostPackage;
            }
            fallbackArgs[authorityIndex] = "settings";
            return fallbackArgs;
        }

        /** Maps pre-privacy GSF aliases to the actual provider authorities in newer GSF APKs. */
        private static String resolveGoogleProviderAuthority(String authority) {
            String providerClassSuffix;
            if ("com.google.settings".equals(authority)) {
                providerClassSuffix = ".settings.GoogleSettingsProvider";
            } else if ("com.google.android.gsf.gservices".equals(authority)) {
                providerClassSuffix = ".gservices.GservicesProvider";
            } else {
                return authority;
            }

            PackageInfo packageInfo = BlackBoxCore.getBPackageManager().getPackageInfo(
                    "com.google.android.gsf", PackageManager.GET_PROVIDERS | GET_META_DATA,
                    BActivityThread.getUserId());
            if (packageInfo == null || packageInfo.providers == null) return authority;
            for (ProviderInfo provider : packageInfo.providers) {
                if (provider.name == null || !provider.name.endsWith(providerClassSuffix)
                        || provider.authority == null || provider.authority.isEmpty()) continue;
                String candidate = provider.authority.split(";")[0];
                // When Play services owns this authority, GSF advertises a disabled
                // placeholder. Keep the real name for the normal per-user lookup.
                return candidate.endsWith(".do.not.use") ? authority : candidate;
            }
            return authority;
        }

        protected int getAuthIndex() {
            
            if (BuildCompat.isQ()) {
                return 2;
            } else {
                return 1;
            }
        }

        protected int getUserIndex() {
            return getAuthIndex() + 1;
        }
    }

    @ProxyMethod("getContentProviderExternal")
    public static class GetContentProviderExternal extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return acquireExternalSetupWizardProvider(who, method, args);
        }
    }

    @ProxyMethod("getContentProviderExternalUnchecked")
    public static class GetContentProviderExternalUnchecked extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return acquireExternalSetupWizardProvider(who, method, args);
        }
    }

    private static Object acquireExternalSetupWizardProvider(Object who, Method method,
            Object[] args) throws Throwable {
        if (args == null || args.length < 2 || !(args[0] instanceof String)) {
            return method.invoke(who, args);
        }

        String authority = (String) args[0];
        boolean setupWizardProvider = SETUPWIZARD_PARTNER_AUTHORITY.equals(authority);
        if (!setupWizardProvider) {
            return method.invoke(who, args);
        }

        int requestedUserId = args[1] instanceof Integer ? (Integer) args[1] : -1;
        int hostUserId = BlackBoxCore.getHostUserId();
        if (requestedUserId != hostUserId) {
            args[1] = hostUserId;
        }

        if (!GetContentProvider.hostHasSetupWizardPartnerProvider()) {
            return GetContentProvider.getSetupWizardPartnerProviderFallback(
                    who, method, args, 0, authority);
        }

        Object content = method.invoke(who, args);
        Slog.i(TAG, "SetupWizard provider requested through " + method.getName()
                + " userId=" + requestedUserId + " hostUserId=" + hostUserId
                + " holder=" + (content == null ? "null" : content.getClass().getName()));
        if (content != null) {
            ContentProviderDelegate.update(content, authority);
        }
        return content;
    }

    @ProxyMethod("startService")
    public static class StartService extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = (Intent) args[1];
            String resolvedType = (String) args[2];
            int callerUserId = BActivityThread.getUserId();
            boolean googleCheckin = isGoogleCheckinRequestFromGms(
                    intent, BActivityThread.getAppPackageName());
            // Run check-in in the clone that started the account flow. GMS/GSF
            // storage is already shared through the reserved runtime dataDir; the
            // virtual service itself still needs the requesting clone's user context.
            int userId = resolveServiceUserId(intent, BActivityThread.getAppPackageName(), callerUserId);
            ResolveInfo resolveInfo = BlackBoxCore.getBPackageManager()
                    .resolveService(intent, 0, resolvedType, userId);
            if (resolveInfo == null) {
                if (googleCheckin) {
                    ComponentName component = intent.getComponent();
                    Slog.e(TAG, "google_checkin_service_start route=blocked_unresolved_virtual"
                            + " callerUserId=" + callerUserId + " userId=" + userId
                            + " action=" + intent.getAction()
                            + " component=" + component);
                    // A failed virtual lookup must not silently start a device-wide
                    // Google check-in service with the clone's request.
                    return null;
                }
                return method.invoke(who, args);
            }

            if (googleCheckin) {
                ensureGoogleCheckinIsolationBinder(intent);
                Slog.i(TAG, "google_checkin_service_start route=virtual userId=" + userId
                        + " callerUserId=" + callerUserId
                        + " action=" + intent.getAction()
                        + " component=" + resolveInfo.serviceInfo.name
                        + " categories=" + intent.getCategories()
                        + " chimeraBinder=" + hasChimeraIsolationBinder(intent)
                        + " extras=" + (intent.getExtras() == null ? null
                        : intent.getExtras().keySet()));
            }

            int requireForegroundIndex = getRequireForeground();
            boolean requireForeground = false;
            if (requireForegroundIndex != -1) {
                requireForeground = (boolean) args[requireForegroundIndex];
            }
            Object result = BlackBoxCore.getBActivityManager()
                    .startService(intent, resolvedType, requireForeground, userId);
            if (googleCheckin) {
                Slog.i(TAG, "google_checkin_service_start route=virtual_dispatch_complete"
                        + " callerUserId=" + callerUserId + " userId=" + userId
                        + " result=" + result);
            }
            return result;
        }

        public static boolean isGoogleCheckinStart(Intent intent) {
            return intent != null
                    && "com.google.android.gms.checkin.CHECKIN_START_ACTION".equals(intent.getAction());
        }

        private static boolean hasChimeraIsolationBinder(Intent intent) {
            try {
                return intent != null && intent.getExtras() != null
                        && intent.getExtras().containsKey("__chimera_isolation_binder");
            } catch (Throwable ignored) {
                return false;
            }
        }

        private static void ensureGoogleCheckinIsolationBinder(Intent intent) {
            if (hasChimeraIsolationBinder(intent)) {
                return;
            }
            try {
                // GMS builds the targeted CheckinIntentOperation intent without its
                // process-local Chimera config provider binder. The virtual service
                // path must forward this binder explicitly for the factory to load
                // the isolated operation implementation.
                ClassLoader classLoader = BActivityThread.getApplicationClassLoader();
                // The DEX descriptor is "Lagmf;": its leading L marks an object
                // type, so the actual default-package Java class name is "agmf".
                Class<?> helperClass = Class.forName("agmf", true, classLoader);
                Field binderField = helperClass.getDeclaredField("a");
                binderField.setAccessible(true);
                Object provider = binderField.get(null);
                IBinder binder = provider instanceof IBinder
                        ? (IBinder) provider
                        : provider instanceof IInterface ? ((IInterface) provider).asBinder() : null;
                if (binder == null && provider != null) {
                    try {
                        Method asBinder = provider.getClass().getMethod("asBinder");
                        Object value = asBinder.invoke(provider);
                        if (value instanceof IBinder) binder = (IBinder) value;
                    } catch (NoSuchMethodException ignored) {
                        // Report the provider type below; older GMS builds may expose a Binder directly.
                    }
                }
                if (binder == null) {
                    Slog.e(TAG, "google_checkin_chimera_binder unavailable; unexpected provider type="
                            + (provider == null ? "null" : provider.getClass().getName()));
                    return;
                }
                Bundle extras = intent.getExtras();
                if (extras == null) {
                    extras = new Bundle();
                }
                BundleCompat.putBinder(extras, "__chimera_isolation_binder", binder);
                intent.replaceExtras(extras);
                Slog.i(TAG, "google_checkin_chimera_binder attached from GMS process provider type="
                        + provider.getClass().getName());
            } catch (Throwable error) {
                Slog.e(TAG, "google_checkin_chimera_binder attachment failed", error);
            }
        }

        public static boolean isGoogleCheckinRequestFromGms(Intent intent, String callerPackage) {
            return isGoogleCheckinStart(intent)
                    && top.niunaijun.blackbox.core.GmsCore.GMS_PKG.equals(callerPackage);
        }

        public static int resolveServiceUserId(Intent intent, String callerPackage,
                                               int callerUserId) {
            return callerUserId;
        }

        public int getRequireForeground() {
            if (BuildCompat.isOreo()) {
                return 3;
            }
            return -1;
        }
    }

    @ProxyMethod("stopService")
    public static class StopService extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                Intent intent = (Intent) args[1];
                String resolvedType = (String) args[2];
                
                                        
                        if (intent != null && intent.getComponent() != null) {
                            String servicePackage = intent.getComponent().getPackageName();
                            String currentPackage = BActivityThread.getAppPackageName();

                            
                            if (!servicePackage.equals(currentPackage)) {
                                Slog.w(TAG, "StopService: Attempting to stop service from different package: " +
                                        servicePackage + " (current: " + currentPackage + "), returning false");
                                return false;
                            }
                        }
                
                return BlackBoxCore.getBActivityManager().stopService(intent, resolvedType, BActivityThread.getUserId());
            } catch (SecurityException e) {
                Slog.w(TAG, "StopService: SecurityException caught, returning false", e);
                return false;
            } catch (Exception e) {
                Slog.e(TAG, "StopService: Error stopping service", e);
                return false;
            }
        }
    }

    @ProxyMethod("stopServiceToken")
    public static class StopServiceToken extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                ComponentName componentName = (ComponentName) args[0];
                IBinder token = (IBinder) args[1];
                
                                        
                        if (componentName != null) {
                            String servicePackage = componentName.getPackageName();
                            String currentPackage = BActivityThread.getAppPackageName();

                            
                            if (!servicePackage.equals(currentPackage)) {
                                Slog.w(TAG, "StopServiceToken: Attempting to stop service from different package: " +
                                        servicePackage + " (current: " + currentPackage + "), returning true");
                                return true;
                            }
                        }
                
                BlackBoxCore.getBActivityManager().stopServiceToken(componentName, token, BActivityThread.getUserId());
                return true;
            } catch (SecurityException e) {
                Slog.w(TAG, "StopServiceToken: SecurityException caught, returning true", e);
                return true;
            } catch (Exception e) {
                Slog.e(TAG, "StopServiceToken: Error stopping service token", e);
                return true;
            }
        }
    }

    @ProxyMethod("setActivityLocusContext")
    public static class SetActivityLocusContext extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                                        
                        if (args != null && args.length >= 2) {
                            String targetPackage = (String) args[1];
                            String currentPackage = BActivityThread.getAppPackageName();

                            
                            if (targetPackage != null && !targetPackage.equals(currentPackage)) {
                                Slog.w(TAG, "SetActivityLocusContext: Attempting to set locus context for different package: " +
                                        targetPackage + " (current: " + currentPackage + "), returning success");
                                return null; 
                            }
                        }
                
                
                return method.invoke(who, args);
            } catch (SecurityException e) {
                Slog.w(TAG, "SetActivityLocusContext: SecurityException caught, returning success", e);
                return null; 
            } catch (Exception e) {
                Slog.e(TAG, "SetActivityLocusContext: Error setting locus context", e);
                return null; 
            }
        }
    }

    public static Object BindServiceCommon(Object who, Method method, Object[] args, int callingPackageIndex,
                                           int instanceNameIndex) throws Throwable {
        Intent intent = (Intent) args[2];
        if (intent == null) return method.invoke(who, args);
        String resolvedType = (String) args[3];
        IServiceConnection connection = (IServiceConnection) args[4];
        boolean googleSignIn = "com.google.android.gms.auth.api.signin.service.START".equals(intent.getAction());
        ComponentName requested = intent.getComponent();
        String requestedPackage = requested == null ? intent.getPackage() : requested.getPackageName();
        if (requestedPackage == null && isGoogleDynamicServiceAction(intent.getAction())) {
            // GSF and GMS clients often bind their broker actions without setting
            // a package. Keep those requests inside the current virtual user.
            requestedPackage = "com.google.android.gms";
        }
        int userId = intent.getIntExtra("_B_|_UserId", BActivityThread.getUserId());
        boolean virtualGoogle = "com.google.android.gms".equals(requestedPackage)
                && BlackBoxCore.get().isInstalled(requestedPackage, userId);
        try {
            ResolveInfo resolved = BlackBoxCore.getBPackageManager().resolveService(intent, 0, resolvedType, userId);
            if (resolved == null && virtualGoogle && isGoogleDynamicServiceAction(intent.getAction())) {
                // Some GMS broker actions carry a hidden/implicit component that
                // the guest package index cannot resolve. Re-resolve the original
                // action against the virtual GMS package so the package service
                // can map it to its installed virtual GmsApiService component.
                Intent brokerIntent = new Intent(intent);
                brokerIntent.setComponent(null);
                brokerIntent.setPackage("com.google.android.gms");
                resolved = BlackBoxCore.getBPackageManager().resolveService(
                        brokerIntent, 0, resolvedType, userId);
            }
            if (resolved == null && virtualGoogle) {
                throw new IllegalStateException("Virtual Google service could not be resolved");
            }
            if (resolved == null && !AppSystemEnv.isOpenPackage(intent.getComponent())
                    && !"com.google.android.gms".equals(requestedPackage)) {
                return method.invoke(who, args);
            }
            Intent target = new Intent(intent);
            if (resolved != null) target.setComponent(new ComponentName(resolved.serviceInfo.packageName, resolved.serviceInfo.name));
            String instanceName = instanceNameIndex >= 0 && args[instanceNameIndex] instanceof String
                    ? (String) args[instanceNameIndex] : null;
            Intent proxyIntent = instanceName == null
                    ? BlackBoxCore.getBActivityManager().bindService(target,
                    connection == null ? null : connection.asBinder(), resolvedType, userId)
                    : BlackBoxCore.getBActivityManager().bindServiceWithInstance(target,
                    connection == null ? null : connection.asBinder(), resolvedType, userId, instanceName);
            boolean virtualRoute = proxyIntent != null && proxyIntent.getComponent() != null
                    && BlackBoxCore.getHostPkg().equals(proxyIntent.getComponent().getPackageName());
            if (virtualGoogle && !virtualRoute) throw new IllegalStateException("Virtual Google service binding failed");
            if (proxyIntent == null) throw new IllegalStateException("Service binding returned no intent");
            if (connection != null) {
                IServiceConnection proxy = ServiceConnectionDelegate.createProxy(connection, target, virtualRoute);
                args[4] = proxy;
                WeakReference<?> dispatcher = BRLoadedApkServiceDispatcherInnerConnection.get(connection).mDispatcher();
                if (dispatcher != null && dispatcher.get() != null) {
                    BRLoadedApkServiceDispatcher.get(dispatcher.get())._set_mConnection(proxy);
                }
            }
            if (virtualRoute) {
                int flagsIndex = getFlagsIndex(args);
                if (flagsIndex >= 0) args[flagsIndex] = MethodParameterUtils.toInt(args[flagsIndex]) & ~Context.BIND_EXTERNAL_SERVICE;
                if (instanceNameIndex >= 0 && args[instanceNameIndex] instanceof String) {
                    args[instanceNameIndex] = null;
                    ComponentName targetComponent = target.getComponent();
                    Slog.i(TAG, "service_bind_virtual_instance package="
                            + (targetComponent == null ? "unknown" : targetComponent.getPackageName())
                            + " instance=" + instanceName + " result=instance_identity_forwarded");
                }
            }
            args[callingPackageIndex] = BlackBoxCore.getHostPkg();
            args[2] = proxyIntent;
            Slog.i(TAG, "service_bind route=" + (virtualRoute ? "virtual" : "host") + " userId=" + userId
                    + " component=" + target.getComponent() + " action=" + target.getAction());
            Object result = method.invoke(who, args);
            if (googleSignIn && result instanceof Integer && (Integer) result <= 0) {
                top.niunaijun.blackbox.utils.SimpleCrashFix.cancelGoogleSignIn("Google service binding rejected");
            }
            return result;
        } catch (Throwable error) {
            Slog.e(TAG, "service_bind_failed userId=" + userId + " action=" + intent.getAction(), error);
            if (connection != null) BlackBoxCore.getBActivityManager().unbindService(connection.asBinder(), userId);
            if (googleSignIn) top.niunaijun.blackbox.utils.SimpleCrashFix.cancelGoogleSignIn("Google service binding failed");
            // Replaying the original bind here would escape to host Google services.
            return 0;
        }
    }

    private static boolean isGoogleDynamicServiceAction(String action) {
        return action != null
                && action.startsWith("com.google.android.gms.")
                && action.endsWith(".START");
    }

    private static int getFlagsIndex(Object[] args) {
        
        for (int i = 5; i < args.length; i++) {
            Object arg = args[i];
            if (arg instanceof Integer || arg instanceof Long) {
                return i;
            }
        }
        return -1;
    }
    @ProxyMethod("bindService")
    public static class BindService extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BindServiceCommon(who, method, args, 6, -1);
        }

        @Override
        protected boolean isEnable() {
            return BlackBoxCore.get().isBlackProcess() || BlackBoxCore.get().isServerProcess();
        }
    }

    
    @ProxyMethod("bindServiceInstance")
    public static class bindServiceInstance extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BindServiceCommon(who, method, args, 7, 6);
        }

        @Override
        protected boolean isEnable() {
            return BlackBoxCore.get().isBlackProcess() || BlackBoxCore.get().isServerProcess();
        }
    }

    
    @ProxyMethod("bindIsolatedService")
    public static class BindIsolatedService extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BindServiceCommon(who, method, args, 7, 6);
        }

        @Override
        protected boolean isEnable() {
            return BlackBoxCore.get().isBlackProcess() || BlackBoxCore.get().isServerProcess();
        }
    }

    @ProxyMethod("unbindService")
    public static class UnbindService extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IServiceConnection iServiceConnection = (IServiceConnection) args[0];
            if (iServiceConnection == null) {
                return method.invoke(who, args);
            }
            BlackBoxCore.getBActivityManager().unbindService(iServiceConnection.asBinder(), BActivityThread.getUserId());
            ServiceConnectionDelegate delegate = ServiceConnectionDelegate.getDelegate(iServiceConnection.asBinder());
            if (delegate != null) {
                args[0] = delegate;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getRunningAppProcesses")
    public static class GetRunningAppProcesses extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            RunningAppProcessInfo runningAppProcesses = BActivityManager.get().getRunningAppProcesses(BActivityThread.getAppPackageName(), BActivityThread.getUserId());
            if (runningAppProcesses == null) {
                return new ArrayList<>();
            }
            return runningAppProcesses.mAppProcessInfoList;
        }
    }

    @ProxyMethod("getServices")
    public static class GetServices extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            RunningServiceInfo runningServices = BActivityManager.get().getRunningServices(BActivityThread.getAppPackageName(), BActivityThread.getUserId());
            if (runningServices == null) {
                return new ArrayList<>();
            }
            return runningServices.mRunningServiceInfoList;
        }
    }

    @ProxyMethod("getIntentSender")
    public static class GetIntentSender extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int type = (int) args[0];
            Intent[] intents = (Intent[]) args[getIntentsIndex(args)];
            MethodParameterUtils.replaceFirstAppPkg(args);

            for (int i = 0; i < intents.length; i++) {
                Intent intent = intents[i];
                switch (type) {
                    case ActivityManagerCompat.INTENT_SENDER_ACTIVITY:
                        Intent shadow = new Intent();
                        shadow.setComponent(new ComponentName(BlackBoxCore.getHostPkg(), ProxyManifest.getProxyPendingActivity(BActivityThread.getAppPid())));
                        ProxyPendingRecord.saveStub(shadow, intent, BActivityThread.getUserId());
                        intents[i] = shadow;
                        break;
                }
            }
            IInterface invoke = (IInterface) method.invoke(who, args);
            if (invoke != null) {
                String[] packagesForUid = BPackageManager.get().getPackagesForUid(BActivityThread.getCallingBUid());
                if (packagesForUid.length < 1) {
                    packagesForUid = new String[]{BlackBoxCore.getHostPkg()};
                }
                BlackBoxCore.getBActivityManager().getIntentSender(invoke.asBinder(), packagesForUid[0], BActivityThread.getCallingBUid());
            }
            return invoke;
        }

        private int getIntentsIndex(Object[] args) {
            for (int i = 0; i < args.length; i++) {
                if (args[i] instanceof Intent[]) {
                    return i;
                }
            }
            if (BuildCompat.isR()) {
                return 6;
            } else {
                return 5;
            }
        }
    }

    @ProxyMethod("getPackageForIntentSender")
    public static class getPackageForIntentSender extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IInterface invoke = (IInterface) args[0];
            return BlackBoxCore.getBActivityManager().getPackageForIntentSender(invoke.asBinder());
        }
    }

    @ProxyMethod("getUidForIntentSender")
    public static class getUidForIntentSender extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IInterface invoke = (IInterface) args[0];
            return BlackBoxCore.getBActivityManager().getUidForIntentSender(invoke.asBinder());
        }
    }

    @ProxyMethod("getIntentSenderWithSourceToken")
    public static class GetIntentSenderWithSourceToken extends GetIntentSender {
    }

    @ProxyMethod("getIntentSenderWithFeature")
    public static class GetIntentSenderWithFeature extends GetIntentSender {
    }

    @ProxyMethod("broadcastIntentWithFeature")
    public static class BroadcastIntentWithFeature extends BroadcastIntent {
    }

    @ProxyMethod("broadcastIntent")
    public static class BroadcastIntent extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int intentIndex = getIntentIndex(args);
            Intent intent = (Intent) args[intentIndex];
            String resolvedType = (String) args[intentIndex + 1];
            int sourceUserId = BActivityThread.getUserId();
            if (isGoogleCheckinCompletion(intent,
                    BActivityThread.getAppPackageName())) {
                Slog.i(TAG, "google_checkin_complete_broadcast userId="
                        + sourceUserId + " extras="
                        + (intent.getExtras() == null ? null : intent.getExtras().keySet()));
                AppServiceDispatcher.get().onGoogleCheckinCompleted(sourceUserId);
            }
            Intent proxyIntent = BlackBoxCore.getBActivityManager()
                    .sendBroadcast(intent, resolvedType, sourceUserId);
            if (proxyIntent != null) {
                proxyIntent.setExtrasClassLoader(BActivityThread.getApplicationClassLoader());
                ProxyBroadcastRecord.saveStub(proxyIntent, intent, sourceUserId);
                args[intentIndex] = proxyIntent;
            }

            // Clones are virtual users. Android only knows Clony's real user, so forwarding
            // USER_ALL or a virtual user ID to ActivityManager triggers a cross-user denial.
            // The proxy broadcast is delivered in the host user and routed back to this clone.
            int userIndex = args.length - 1;
            if (userIndex >= 0 && args[userIndex] instanceof Integer) {
                args[userIndex] = rewriteBroadcastUser((Integer) args[userIndex], hostUserId());
            }
            for (int i = 0; i < args.length; i++) {
                if (args[i] instanceof String[]) args[i] = null;
            }
            return method.invoke(who, args);
        }

        public static boolean isGoogleCheckinCompletion(Intent intent, String callerPackage) {
            return intent != null
                    && "com.google.android.gms".equals(callerPackage)
                    && "com.google.android.checkin.CHECKIN_COMPLETE".equals(intent.getAction());
        }

        public static int hostUserId() {
            return BlackBoxCore.getContext().getApplicationInfo().uid / 100000;
        }

        public static int rewriteBroadcastUser(int requestedUser, int hostUser) {
            return hostUser;
        }

        int getIntentIndex(Object[] args) {
            for (int i = 0; i < args.length; i++) {
                Object arg = args[i];
                if (arg instanceof Intent) {
                    return i;
                }
            }
            return 1;
        }
    }

    @ProxyMethod("unregisterReceiver")
    public static class unregisterReceiver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("finishReceiver")
    public static class finishReceiver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("publishService")
    public static class PublishService extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("peekService")
    public static class PeekService extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceLastAppPkg(args);
            Intent intent = (Intent) args[0];
            String resolvedType = (String) args[1];
            IBinder peek = BlackBoxCore.getBActivityManager().peekService(intent, resolvedType, BActivityThread.getUserId());
            return peek;
        }
    }

    
    @ProxyMethod("sendIntentSender")
    public static class SendIntentSender extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!shouldDispatchGoogleIntentSenderToHost(BActivityThread.getAppPackageName())) {
                return 0;
            }
            Slog.i(TAG, "google_intent_sender_dispatch caller="
                    + BActivityThread.getAppPackageName() + " userId="
                    + BActivityThread.getUserId() + " argCount="
                    + (args == null ? 0 : args.length));
            return method.invoke(who, args);
        }

        public static boolean shouldDispatchGoogleIntentSenderToHost(String callerPackage) {
            return top.niunaijun.blackbox.core.GmsCore.GMS_PKG.equals(callerPackage);
        }
    }

    
    @ProxyMethod("registerReceiverWithFeature")
    public static class RegisterReceiverWithFeature extends MethodHook{
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            addVirtualAccountChangedAction(args);
            MethodParameterUtils.replaceFirstAppPkg(args);
            int receiverIndex = getReceiverIndex();
            if (args[receiverIndex] != null) {
                IIntentReceiver intentReceiver = (IIntentReceiver) args[receiverIndex];
                IIntentReceiver proxy = InnerReceiverDelegate.createProxy(intentReceiver);

                WeakReference<?> weakReference = BRLoadedApkReceiverDispatcherInnerReceiver.get(intentReceiver).mDispatcher();
                if (weakReference != null) {
                    BRLoadedApkReceiverDispatcher.get(weakReference.get())._set_mIIntentReceiver(proxy);
                }

                args[receiverIndex] = proxy;
            }
            
            if (args[getPermissionIndex()] != null) {
                args[getPermissionIndex()] = null;
            }

            if (BuildCompat.isU()) {
                int flagsIndex = args.length - 1;
                int flags = (int)args[flagsIndex];
                if((flags & RECEIVER_NOT_EXPORTED) == 0 && (flags & RECEIVER_EXPORTED) == 0){
                    flags |= RECEIVER_NOT_EXPORTED;
                }
                args[flagsIndex] = flags;
            }

            return CloneHardwareIdentityHooks.virtualizeBatteryIntent(
                    (Intent) method.invoke(who, args));
        }

        public int getReceiverIndex() {
            if (BuildCompat.isS()) {
                return 4;
            }
            return 3;
        }

        public int getPermissionIndex() {
            if (BuildCompat.isS()) {
                return 6;
            }
            return 5;
        }
    }

    
    @ProxyMethod("registerReceiver")
    public static class RegisterReceiver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            addVirtualAccountChangedAction(args);
            MethodParameterUtils.replaceFirstAppPkg(args);
            int receiverIndex = 2;
            if (args[receiverIndex] != null) {
                IIntentReceiver intentReceiver = (IIntentReceiver) args[receiverIndex];
                IIntentReceiver proxy = InnerReceiverDelegate.createProxy(intentReceiver);

                WeakReference<?> weakReference = BRLoadedApkReceiverDispatcherInnerReceiver.get(intentReceiver).mDispatcher();
                if (weakReference != null) {
                    BRLoadedApkReceiverDispatcher.get(weakReference.get())._set_mIIntentReceiver(proxy);
                }

                args[receiverIndex] = proxy;
            }
            int permissionIndex = 4;
            
            if (args[permissionIndex] != null) {
                args[permissionIndex] = null;
            }
            return CloneHardwareIdentityHooks.virtualizeBatteryIntent(
                    (Intent) method.invoke(who, args));
        }
    }

    private static void addVirtualAccountChangedAction(Object[] args) {
        for (int i = 0; i < args.length; i++) {
            if (!(args[i] instanceof IntentFilter)) continue;
            IntentFilter filter = (IntentFilter) args[i];
            if (!filter.hasAction("android.accounts.action.VISIBLE_ACCOUNTS_CHANGED")
                    || filter.hasAction(BAccountManagerService.ACTION_VIRTUAL_ACCOUNTS_CHANGED)) {
                continue;
            }
            IntentFilter virtualFilter = new IntentFilter(filter);
            virtualFilter.addAction(BAccountManagerService.ACTION_VIRTUAL_ACCOUNTS_CHANGED);
            args[i] = virtualFilter;
        }
    }

    @ProxyMethod("grantUriPermission")
    public static class GrantUriPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (isVirtualChromeAssistContentUri(args)) {
                Slog.i(TAG, "Skipping host URI grant for virtual Chrome assist content");
                return null;
            }
            MethodParameterUtils.replaceLastUid(args);
            return method.invoke(who, args);
        }

        private static boolean isVirtualChromeAssistContentUri(Object[] args) {
            if (!"com.android.chrome".equals(BActivityThread.getAppPackageName()) || args == null) {
                return false;
            }
            for (Object arg : args) {
                if (arg instanceof Uri) {
                    Uri uri = (Uri) arg;
                    if ("content".equals(uri.getScheme())
                            && "com.android.chrome.PageContentProvider".equals(uri.getAuthority())) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    @ProxyMethod("setServiceForeground")
    public static class setServiceForeground extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            
            
            for (int i = args.length - 1; i >= 0; i--) {
                if (args[i] instanceof Integer) {
                    args[i] = 0; 
                    break;
                }
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getHistoricalProcessExitReasons")
    public static class getHistoricalProcessExitReasons extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return ParceledListSliceCompat.create(new ArrayList<>());
        }
    }

    @ProxyMethod("getCurrentUser")
    public static class getCurrentUser extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Object blackBox = BRUserInfo.get()._new(BActivityThread.getUserId(), "BlackBox", BRUserInfo.get().FLAG_PRIMARY());
            return blackBox;
        }
    }

    // Android checks the Linux UID when deciding whether a new WebView can use the network.
    // Check the guest manifest first, then let Android decide for the UID that owns this process.
    private static Object checkInternetPermission(Object who, Method method, Object[] args)
            throws Throwable {
        AppConfig config = BActivityThread.getAppConfig();
        if (config == null || args.length < 3 || !(args[1] instanceof Integer)
                || !(args[2] instanceof Integer) || (int) args[1] != android.os.Process.myPid()
                || (int) args[2] != android.os.Process.myUid()) {
            return method.invoke(who, args);
        }
        android.content.pm.PackageInfo guest = BlackBoxCore.getBPackageManager().getPackageInfo(
                config.packageName, PackageManager.GET_PERMISSIONS, config.userId);
        if (guest == null || guest.requestedPermissions == null
                || !java.util.Arrays.asList(guest.requestedPermissions).contains(Manifest.permission.INTERNET)) {
            return PackageManager.PERMISSION_DENIED;
        }
        args[2] = BlackBoxCore.getHostUid();
        return method.invoke(who, args);
    }

    @ProxyMethod("checkPermission")
    public static class checkPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (Manifest.permission.INTERNET.equals(args[0])) {
                return checkInternetPermission(who, method, args);
            }
            MethodParameterUtils.replaceLastUid(args);
            String permission = (String) args[0];
            String virtualPackage = BActivityThread.getAppPackageName();
            if ("android.permission.READ_DEVICE_CONFIG".equals(permission)
                    && ("com.google.android.gsf".equals(virtualPackage)
                    || "com.google.android.gms".equals(virtualPackage))) {
                return PackageManager.PERMISSION_GRANTED;
            }
            if (shouldGrantVirtualBackupPermission(permission, virtualPackage)) {
                Slog.i(TAG, "virtual_permission_granted permission=android.permission.BACKUP"
                        + " package=" + virtualPackage + " userId=" + BActivityThread.getUserId());
                return PackageManager.PERMISSION_GRANTED;
            }
            if (HostRuntimePermissions.isSmsPermission(permission)
                    && !HostRuntimePermissions.isSmsPermissionRequestedByCurrentClone(permission)) {
                return PackageManager.PERMISSION_DENIED;
            }
            if (HostRuntimePermissions.isHostRuntimePermission(permission)) {
                args[0] = HostRuntimePermissions.getHostPermission(permission);
                if (args.length > 2 && args[1] instanceof Integer
                        && ((Integer) args[1]) == android.os.Process.myPid()) {
                    args[2] = BlackBoxCore.getHostUid();
                }
                return method.invoke(who, args);
            }
            if ((Manifest.permission.ACCESS_FINE_LOCATION.equals(permission)
                    || Manifest.permission.ACCESS_COARSE_LOCATION.equals(permission))
                    && args.length > 1
                    && MethodParameterUtils.toInt(args[1]) == android.os.Process.myPid()
                    && BActivityThread.getAppPackageName() != null
                    && BLocationManager.isFakeLocationEnable()) {
                Slog.i(TAG, "Granting virtual location permission for configured mock package="
                        + BActivityThread.getAppPackageName() + " userId=" + BActivityThread.getUserId());
                return PackageManager.PERMISSION_GRANTED;
            }
            AppConfig config = BActivityThread.getAppConfig();
            int checkedUid = args.length > 2 ? MethodParameterUtils.toInt(args[2]) : -1;
            if (shouldGrantVirtualAccountManagerPermission(permission,
                    config == null ? null : config.packageName, checkedUid,
                    BlackBoxCore.getHostUid())) {
                Slog.i(TAG, "virtual_permission_granted permission=" + permission
                        + " package=" + config.packageName + " userId=" + config.userId);
                return PackageManager.PERMISSION_GRANTED;
            }
            if (isAudioPermission(permission)) {
                Slog.d(TAG, "ActivityManager checkPermission: Granting audio permission: " + permission);
                return PackageManager.PERMISSION_GRANTED;
            }

            
            if (isStorageOrMediaPermission(permission)) {
                Slog.d(TAG, "ActivityManager checkPermission: Granting storage/media permission: " + permission);
                return PackageManager.PERMISSION_GRANTED;
            }
            
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("checkPermissionForDevice")
    public static class CheckPermissionForDevice extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (Manifest.permission.INTERNET.equals(args[0])) {
                return checkInternetPermission(who, method, args);
            }
            String permission = (String) args[0];
            String virtualPackage = BActivityThread.getAppPackageName();
            if ("android.permission.READ_DEVICE_CONFIG".equals(permission)
                    && ("com.google.android.gsf".equals(virtualPackage)
                    || "com.google.android.gms".equals(virtualPackage))) {
                return PackageManager.PERMISSION_GRANTED;
            }
            if (shouldGrantVirtualBackupPermission(permission, virtualPackage)) {
                Slog.i(TAG, "virtual_permission_granted permission=android.permission.BACKUP"
                        + " package=" + virtualPackage + " userId=" + BActivityThread.getUserId());
                return PackageManager.PERMISSION_GRANTED;
            }
            if (HostRuntimePermissions.isSmsPermission(permission)
                    && !HostRuntimePermissions.isSmsPermissionRequestedByCurrentClone(permission)) {
                return PackageManager.PERMISSION_DENIED;
            }
            int uidIndex = args.length > 2 && args[2] instanceof Integer ? 2 : -1;
            if (uidIndex >= 0 && args[uidIndex].equals(BlackBoxCore.getBUid())) {
                args[uidIndex] = BlackBoxCore.getHostUid();
            }
            if (HostRuntimePermissions.isHostRuntimePermission(permission)
                    && args.length > 2 && args[1] instanceof Integer
                    && ((Integer) args[1]) == android.os.Process.myPid()) {
                args[2] = BlackBoxCore.getHostUid();
            }
            if (HostRuntimePermissions.isHostRuntimePermission(permission)) {
                args[0] = HostRuntimePermissions.getHostPermission(permission);
                return method.invoke(who, args);
            }
            int checkedUid = uidIndex < 0 ? -1 : MethodParameterUtils.toInt(args[uidIndex]);
            AppConfig config = BActivityThread.getAppConfig();
            if (shouldGrantVirtualAccountManagerPermission(permission,
                    config == null ? null : config.packageName, checkedUid,
                    BlackBoxCore.getHostUid())) {
                Slog.i(TAG, "virtual_permission_granted permission=" + permission
                        + " package=" + config.packageName + " userId=" + config.userId);
                return PackageManager.PERMISSION_GRANTED;
            }
            return method.invoke(who, args);
        }
    }

    public static boolean shouldGrantVirtualAccountManagerPermission(String permission,
            String virtualPackage, int checkedUid, int expectedUid) {
        return Manifest.permission.ACCOUNT_MANAGER.equals(permission)
                && "com.google.android.gms".equals(virtualPackage)
                && checkedUid == expectedUid;
    }

    public static boolean shouldGrantVirtualBackupPermission(String permission,
            String virtualPackage) {
        return "android.permission.BACKUP".equals(permission)
                && "com.google.android.gms".equals(virtualPackage);
    }

    
    private static boolean isAudioPermission(String permission) {
        if (permission == null) return false;
        return permission.equals(Manifest.permission.RECORD_AUDIO)
                || permission.equals(Manifest.permission.CAPTURE_AUDIO_OUTPUT)
                || permission.equals(Manifest.permission.MODIFY_AUDIO_SETTINGS)
                || permission.equals("android.permission.FOREGROUND_SERVICE_MICROPHONE")
                || permission.equals("android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION")
                || permission.equals("android.permission.FOREGROUND_SERVICE_CAMERA")
                || permission.equals("android.permission.FOREGROUND_SERVICE_LOCATION")
                || permission.equals("android.permission.FOREGROUND_SERVICE_HEALTH")
                || permission.equals("android.permission.FOREGROUND_SERVICE_DATA_SYNC")
                || permission.equals("android.permission.FOREGROUND_SERVICE_SPECIAL_USE")
                || permission.equals("android.permission.FOREGROUND_SERVICE_SYSTEM_EXEMPTED")
                || permission.equals("android.permission.FOREGROUND_SERVICE_PHONE_CALL")
                || permission.equals("android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE");
    }

    @ProxyMethod("checkUriPermission")
    public static class checkUriPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return PERMISSION_GRANTED;
        }
    }

    
    private static boolean isStorageOrMediaPermission(String permission) {
        if (permission == null) return false;
        if (permission.equals(Manifest.permission.READ_EXTERNAL_STORAGE)
                || permission.equals(Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
            return true;
        }
        if (permission.equals(Manifest.permission.READ_MEDIA_AUDIO)
                || permission.equals(Manifest.permission.READ_MEDIA_VIDEO)
                || permission.equals(Manifest.permission.READ_MEDIA_IMAGES)
                || permission.equals("android.permission.READ_MEDIA_VISUAL")
                || permission.equals("android.permission.READ_MEDIA_AURAL")
                || permission.equals(Manifest.permission.ACCESS_MEDIA_LOCATION)) {
            return true;
        }
        if (permission.equals("android.permission.READ_MEDIA_AUDIO_USER_SELECTED")
                || permission.equals("android.permission.READ_MEDIA_VIDEO_USER_SELECTED")
                || permission.equals("android.permission.READ_MEDIA_IMAGES_USER_SELECTED")
                || permission.equals("android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
                || permission.equals("android.permission.READ_MEDIA_AURAL_USER_SELECTED")) {
                return true;
        }
        return false;
    }

    
    @ProxyMethod("setTaskDescription")
    public static class SetTaskDescription extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ActivityManager.TaskDescription td = (ActivityManager.TaskDescription) args[1];
            args[1] = TaskDescriptionCompat.fix(td);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("setRequestedOrientation")
    public static class setRequestedOrientation extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(who, args);
            } catch (Throwable e) {
                e.printStackTrace();
            }
            return 0;
        }
    }

    @ProxyMethod("registerUidObserver")
    public static class registerUidObserver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }

    @ProxyMethod("unregisterUidObserver")
    public static class unregisterUidObserver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }

    @ProxyMethod("updateConfiguration")
    public static class updateConfiguration extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }
}
