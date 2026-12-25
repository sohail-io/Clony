package top.niunaijun.blackbox.fake.service;

import android.content.pm.PackageManager;

import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.service.base.ValueMethodProxy;
import top.niunaijun.blackbox.utils.HostRuntimePermissions;
import top.niunaijun.blackbox.utils.FrameworkServiceCache;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.ContextCompat;
import top.niunaijun.blackbox.utils.compat.BuildCompat;
import java.lang.reflect.Method;
import java.lang.reflect.Constructor;


public class IPermissionManagerProxy extends BinderInvocationStub {
    public static final String TAG = "IPermissionManagerProxy";

    private static final String P = "permissionmgr";
    private static final String SERVICE_INTERFACE = "android.permission.IPermissionManager";
    private Object frameworkPermissionManager;

    public IPermissionManagerProxy() {
        super(BRServiceManager.get().getService(P));
    }

    @Override
    protected Object getWho() {
        // Let framework code create its own Binder interface. Calling the hidden
        // IPermissionManager.Stub.asInterface() directly is blocked on Android 17.
        try {
            frameworkPermissionManager = BlackBoxCore.getContext().getSystemService("permission");
            Object service = FrameworkServiceCache.get(frameworkPermissionManager, SERVICE_INTERFACE);
            Slog.i(TAG, "Permission manager interface acquired from framework cache: "
                    + service.getClass().getName());
            return service;
        } catch (Exception error) {
            Slog.e(TAG, "Framework permission manager interface is unavailable", error);
            return null;
        }
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService("permissionmgr");
        // PermissionManager also retains an instance field; updating only the
        // ActivityThread static cache misses rationale and permission flag calls.
        try {
            FrameworkServiceCache.set(frameworkPermissionManager, SERVICE_INTERFACE, proxyInvocation);
            FrameworkServiceCache.set(Class.forName("android.app.ActivityThread"),
                    SERVICE_INTERFACE, proxyInvocation);
            Slog.i(TAG, "Permission manager proxy installed in framework caches");
        } catch (Exception error) {
            throw new IllegalStateException("Unable to update framework permission caches", error);
        }
    }

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
        addMethodHook(new ValueMethodProxy("addPermissionAsync", true));
        addMethodHook(new ValueMethodProxy("addPermission", true));
        addMethodHook(new ValueMethodProxy("performDexOpt", true));
        addMethodHook(new ValueMethodProxy("performDexOptIfNeeded", false));
        addMethodHook(new ValueMethodProxy("performDexOptSecondary", true));
        addMethodHook(new ValueMethodProxy("addOnPermissionsChangeListener", 0));
        addMethodHook(new ValueMethodProxy("removeOnPermissionsChangeListener", 0));
        addMethodHook(new ValueMethodProxy("checkDeviceIdentifierAccess", false));
        // On modern Android these queries moved out of IPackageManager. Query
        // the package owning the real UID so a clone cannot inherit the source
        // app's grants or denial flags, and permission requests remain requestable.
        addMethodHook(new HostPackageQuery("checkPermission"));
        addMethodHook(new HostPackageQuery("getPermissionFlags"));
        addMethodHook(new HostPackageQuery("getPermissionRequestState"));
        addMethodHook(new HostPackageQuery("shouldShowRequestPermissionRationale"));
        addMethodHook(new RegisterAttributionSource());
        if (BuildCompat.isOreo()) {
            addMethodHook(new ValueMethodProxy("notifyDexLoad", 0));
            addMethodHook(new ValueMethodProxy("notifyPackageUse", 0));
            addMethodHook(new ValueMethodProxy("setInstantAppCookie", false));
            addMethodHook(new ValueMethodProxy("isInstantApp", false));
        }
    }

    public static class HostPackageQuery extends MethodHook {
        private final String methodName;

        public HostPackageQuery(String methodName) {
            this.methodName = methodName;
        }

        @Override
        protected String getMethodName() {
            return methodName;
        }

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if ("checkPermission".equals(methodName)
                    && args != null && args.length > 0
                    && "android.permission.BACKUP".equals(args[0])
                    && "com.google.android.gms".equals(BActivityThread.getAppPackageName())) {
                Slog.i(TAG, "virtual_permission_granted permission=android.permission.BACKUP"
                        + " package=com.google.android.gms userId=" + BActivityThread.getUserId());
                return PackageManager.PERMISSION_GRANTED;
            }
            if ("checkPermission".equals(methodName)
                    && HostRuntimePermissions.hasUnrequestedSmsPermission(args)) {
                return PackageManager.PERMISSION_DENIED;
            }
            if (args != null && args.length > 0 && args[0] instanceof String
                    && HostRuntimePermissions.isCaptureOrMediaPermission((String) args[0])) {
                args[0] = HostRuntimePermissions.getHostPermission((String) args[0]);
            }
            HostRuntimePermissions.rewriteCurrentClonePackage(args);
            return method.invoke(who, args);
        }
    }

    public static class RegisterAttributionSource extends MethodHook {
        @Override
        protected String getMethodName() {
            return "registerAttributionSource";
        }

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (shouldUseHostOwnedAttributionToken(BActivityThread.getAppPackageName())) {
                Slog.i(TAG, "virtual_attribution_registration_skipped package="
                        + BActivityThread.getAppPackageName() + " hostUid=" + BlackBoxCore.getHostUid());
                return method.getReturnType() == void.class ? null : new android.os.Binder();
            }
            rewriteAttributionSourcesForHost(args);
            return method.invoke(who, args);
        }
    }

    public static boolean shouldUseHostOwnedAttributionToken(String packageName) {
        return BuildCompat.isS() && "com.google.android.gms".equals(packageName);
    }

    public static void rewriteAttributionSourcesForHost(Object[] args) {
        if (!BuildCompat.isS() || args == null) return;
        for (int i = 0; i < args.length; i++) {
            Object arg = args[i];
            if (arg != null && "android.content.AttributionSourceState".equals(arg.getClass().getName())) {
                Slog.w(TAG, "AttributionSourceState is hidden on this Android release; registration uses the host token");
            } else if (arg != null
                    && "android.content.AttributionSource".equals(arg.getClass().getName())) {
                try {
                    args[i] = createHostAttributionSource(arg);
                    Slog.i(TAG, "virtual_attribution_source_rewritten hostUid=" + BlackBoxCore.getHostUid());
                } catch (Throwable error) {
                    Slog.w(TAG, "Could not rebuild virtual attribution source; fixing its state", error);
                    ContextCompat.fixAttributionSourceState(arg, BlackBoxCore.getHostUid());
                }
            }
        }
    }

    private static Object createHostAttributionSource(Object source) throws Exception {
        Class<?> sourceClass = source.getClass();
        Class<?> builderClass = Class.forName(sourceClass.getName() + "$Builder");
        Constructor<?> constructor = builderClass.getConstructor(int.class);
        Object builder = constructor.newInstance(BlackBoxCore.getHostUid());
        builderClass.getMethod("setPackageName", String.class)
                .invoke(builder, BlackBoxCore.getHostPkg());

        Object attributionTag = sourceClass.getMethod("getAttributionTag").invoke(source);
        if (attributionTag instanceof String) {
            builderClass.getMethod("setAttributionTag", String.class).invoke(builder, attributionTag);
        }
        try {
            Object token = sourceClass.getMethod("getToken").invoke(source);
            if (token instanceof android.os.IBinder) {
                builderClass.getMethod("setToken", android.os.IBinder.class).invoke(builder, token);
            }
        } catch (NoSuchMethodException ignored) {
        }

        Object next = sourceClass.getMethod("getNext").invoke(source);
        if (next != null) {
            builderClass.getMethod("setNext", sourceClass)
                    .invoke(builder, createHostAttributionSource(next));
        }
        return builderClass.getMethod("build").invoke(builder);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

}
