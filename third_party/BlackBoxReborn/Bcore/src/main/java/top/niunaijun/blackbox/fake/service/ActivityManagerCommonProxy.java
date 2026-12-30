package top.niunaijun.blackbox.fake.service;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;

import java.io.File;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.app.VirtualAccountActivityRouter;
import top.niunaijun.blackbox.app.VirtualActivityResolver;
import top.niunaijun.blackbox.core.system.am.ActivityStack;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.fake.provider.FileProviderHandler;
import top.niunaijun.blackbox.utils.ComponentUtils;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.BuildCompat;
import top.niunaijun.blackbox.utils.compat.StartActivityCompat;

import static android.content.pm.PackageManager.GET_META_DATA;


public class ActivityManagerCommonProxy {
    public static final String TAG = "CommonStub";

    @ProxyMethod("addApplicationStartInfoCompleteListener")
    public static class AddApplicationStartInfoCompleteListener extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) {
            // Virtual apps run under Clony's host UID, which cannot use this system-only
            // startup telemetry callback. The callback is informational and isn't needed
            // to launch the virtual app.
            Slog.d(TAG, "Skipping application start info listener for virtual package "
                    + BActivityThread.getAppPackageName());
            return null;
        }
    }

    @ProxyMethod("removeApplicationStartInfoCompleteListener")
    public static class RemoveApplicationStartInfoCompleteListener extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) {
            // Pair the suppressed registration above so ActivityManager doesn't forward a
            // later unregister call with the same host UID.
            Slog.d(TAG, "Skipping application start info listener removal for virtual package "
                    + BActivityThread.getAppPackageName());
            return null;
        }
    }

    @ProxyMethod("isBackgroundRestricted")
    public static class IsBackgroundRestricted extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            // The virtual app runs under Clony's real UID. Keep the package passed to
            // ActivityManager consistent with that UID or Android rejects the query.
            MethodParameterUtils.replaceFirstAppPkg(args);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("startActivity")
    public static class StartActivity extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String virtualCallingPackage = MethodParameterUtils.replaceFirstAppPkg(args);
            if (virtualCallingPackage != null
                    && virtualCallingPackage.equals(BActivityThread.getAppPackageName())) {
                Slog.d(TAG, "Rewrote virtual activity caller " + virtualCallingPackage
                        + " to host package " + BlackBoxCore.getHostPkg());
            }
            Intent intent = getIntent(args);
            Slog.d(TAG, "Hook in : " + intent);
            assert intent != null;
            setVirtualIntentExtrasClassLoader(intent);

            if (BActivityThread.getAppPackageName() != null) {
                Intent routedIntent = VirtualAccountActivityRouter.route(
                        BlackBoxCore.getContext(), intent, BActivityThread.getUserId());
                if (routedIntent != intent) {
                    for (int index = 0; index < args.length; index++) {
                        if (args[index] == intent) {
                            args[index] = routedIntent;
                            break;
                        }
                    }
                    intent = routedIntent;
                }
            }
            
            
            if (intent.getParcelableExtra("_B_|_target_") != null) {
                return method.invoke(who, args);
            }
            if (ComponentUtils.isRequestInstall(intent)) {
                File file = FileProviderHandler.convertFile(BActivityThread.getApplication(), intent.getData());
                
                
                if (file != null && file.exists()) {
                    try {
                        PackageInfo packageInfo = BlackBoxCore.getPackageManager().getPackageArchiveInfo(file.getAbsolutePath(), 0);
                        if (packageInfo != null) {
                            String packageName = packageInfo.packageName;
                            String hostPackageName = BlackBoxCore.getHostPkg();
                            if (packageName.equals(hostPackageName)) {
                                Slog.w(TAG, "Blocked attempt to install BlackBox app from within BlackBox: " + packageName);
                                
                                return 0;
                            }
                        }
                    } catch (Exception e) {
                        Slog.w(TAG, "Could not verify if this is BlackBox app: " + e.getMessage());
                    }
                }
                
                if (BlackBoxCore.get().requestInstallPackage(file, BActivityThread.getUserId())) {
                    return 0;
                }
                intent.setData(FileProviderHandler.convertFileUri(BActivityThread.getApplication(), intent.getData()));
                return method.invoke(who, args);
            }
            String dataString = intent.getDataString();
            if (dataString != null && dataString.equals("package:" + BActivityThread.getAppPackageName())) {
                intent.setData(Uri.parse("package:" + BlackBoxCore.getHostPkg()));
            }

            ResolveInfo resolveInfo = BlackBoxCore.getBPackageManager().resolveActivity(
                    intent,
                    GET_META_DATA,
                    StartActivityCompat.getResolvedType(args),
                    BActivityThread.getUserId());
            if (resolveInfo == null) {
                String origPackage = intent.getPackage();
                if (intent.getPackage() == null && intent.getComponent() == null) {
                    intent.setPackage(BActivityThread.getAppPackageName());
                } else {
                    origPackage = intent.getPackage();
                }
                resolveInfo = BlackBoxCore.getBPackageManager().resolveActivity(
                        intent,
                        GET_META_DATA,
                        StartActivityCompat.getResolvedType(args),
                        BActivityThread.getUserId());
                if (resolveInfo == null) {
                    intent.setPackage(origPackage);
                    ComponentName component = intent.getComponent();
                    String targetPackage = component == null ? intent.getPackage() : component.getPackageName();
                    if (top.niunaijun.blackbox.core.GmsCore.isGoogleService(targetPackage)
                            && BlackBoxCore.get().isInstalled(targetPackage, BActivityThread.getUserId())) {
                        top.niunaijun.blackbox.utils.SimpleCrashFix.cancelGoogleSignIn("Virtual Google activity could not be resolved");
                        return 0;
                    }
                    if (VirtualActivityResolver.targetsVirtualPackage(
                            intent, BActivityThread.getAppPackageName())) {
                        Slog.e(TAG, "Explicit clone activity is missing from virtual and installed "
                                + "package metadata: " + component.flattenToShortString()
                                + " userId=" + BActivityThread.getUserId());
                        throw VirtualActivityResolver.missingVirtualActivity(
                                intent, BActivityThread.getUserId());
                    }
                    Slog.w(TAG, "Delegating unresolved activity to Android; action="
                            + intent.getAction() + ", package=" + intent.getPackage()
                            + ", component=" + (component == null ? "<implicit>"
                            : component.flattenToShortString()));
                    return method.invoke(who, args);
                }
            }


            setVirtualIntentExtrasClassLoader(intent);
            intent.setComponent(new ComponentName(resolveInfo.activityInfo.packageName, resolveInfo.activityInfo.name));
            BlackBoxCore.getBActivityManager().startActivityAms(BActivityThread.getUserId(),
                    StartActivityCompat.getIntent(args),
                    StartActivityCompat.getResolvedType(args),
                    StartActivityCompat.getResultTo(args),
                    StartActivityCompat.getResultWho(args),
                    StartActivityCompat.getRequestCode(args),
                    StartActivityCompat.getFlags(args),
                    StartActivityCompat.getOptions(args));
            return 0;
        }

        private Intent getIntent(Object[] args) {
            int index;
            if (BuildCompat.isR()) {
                index = 3;
            } else {
                index = 2;
            }
            if (args[index] instanceof Intent) {
                return (Intent) args[index];
            }
            for (Object arg : args) {
                if (arg instanceof Intent) {
                    return (Intent) arg;
                }
            }
            return null;
        }
    }

    @ProxyMethod("startActivities")
    public static class StartActivities extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int index = getIntents();
            Intent[] intents = (Intent[]) args[index++];
            String[] resolvedTypes = (String[]) args[index++];
            IBinder resultTo = (IBinder) args[index++];
            Bundle options = (Bundle) args[index];
            
            if (!ComponentUtils.isSelf(intents)) {
                return method.invoke(who, args);
            }

            for (Intent intent : intents) {
                setVirtualIntentExtrasClassLoader(intent);
            }
            return BlackBoxCore.getBActivityManager().startActivities(BActivityThread.getUserId(),
                    intents, resolvedTypes, resultTo, options);
        }

        public int getIntents() {
            if (BuildCompat.isR()) {
                return 3;
            }
            return 2;
        }
    }

    /**
     * ActivityManager's Binder interface belongs to the host process, but virtual
     * activities may carry Parcelable extras defined only in the cloned APK. Keep
     * those extras bound to the virtual app loader before any hook reads them.
     */
    private static void setVirtualIntentExtrasClassLoader(Intent intent) {
        if (Build.VERSION.SDK_INT != Build.VERSION_CODES.VANILLA_ICE_CREAM || intent == null) return;
        ClassLoader classLoader = BActivityThread.getApplicationClassLoader();
        if (classLoader == null) {
            classLoader = ActivityManagerCommonProxy.class.getClassLoader();
        }
        intent.setExtrasClassLoader(classLoader);
        Slog.i(TAG, "API35 activity Intent extras loader=" + classLoader
                + " intentId=" + System.identityHashCode(intent)
                + " component=" + intent.getComponent());
    }

    @ProxyMethod("startIntentSenderForResult")
    public static class StartIntentSenderForResult extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("activityResumed")
    public static class ActivityResumed extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BlackBoxCore.getBActivityManager().onActivityResumed((IBinder) args[0]);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("activityDestroyed")
    public static class ActivityDestroyed extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BlackBoxCore.getBActivityManager().onActivityDestroyed((IBinder) args[0]);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("finishActivity")
    public static class FinishActivity extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BlackBoxCore.getBActivityManager().onFinishActivity((IBinder) args[0]);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getAppTasks")
    public static class GetAppTasks extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String virtualPackage = MethodParameterUtils.replaceFirstAppPkg(args);
            Object result = method.invoke(who, args);
            if (virtualPackage == null
                    || !virtualPackage.equals(BActivityThread.getAppPackageName())
                    || !(result instanceof List)) {
                return result;
            }

            String hostPackage = BlackBoxCore.getHostPkg();
            if (hostPackage == null || hostPackage.equals(virtualPackage)) {
                return result;
            }

            List<?> appTasks = (List<?>) result;
            List<Object> wrappedTasks = new ArrayList<>(appTasks.size());
            for (Object appTask : appTasks) {
                wrappedTasks.add(wrapAppTaskForHost(appTask, virtualPackage, hostPackage));
            }
            Slog.d(TAG, "Wrapped " + wrappedTasks.size()
                    + " app task handles for virtual package " + virtualPackage);
            return wrappedTasks;
        }
    }

    private static Object wrapAppTaskForHost(final Object appTask,
                                             final String virtualPackage,
                                             final String hostPackage) {
        if (appTask == null) {
            return null;
        }

        Class<?>[] interfaces = appTask.getClass().getInterfaces();
        if (interfaces.length == 0) {
            return appTask;
        }

        InvocationHandler handler = new InvocationHandler() {
            @Override
            public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                if (method.getDeclaringClass() == Object.class) {
                    if ("equals".equals(method.getName())) {
                        return proxy == (args == null ? null : args[0]);
                    }
                    if ("hashCode".equals(method.getName())) {
                        return System.identityHashCode(proxy);
                    }
                    if ("toString".equals(method.getName())) {
                        return "VirtualAppTask(" + appTask + ")";
                    }
                }

                Object[] forwardedArgs = args == null ? null : args.clone();
                if (forwardedArgs != null) {
                    for (int i = 0; i < forwardedArgs.length; i++) {
                        if (virtualPackage.equals(forwardedArgs[i])) {
                            forwardedArgs[i] = hostPackage;
                        }
                    }
                }
                try {
                    return method.invoke(appTask, forwardedArgs);
                } catch (InvocationTargetException exception) {
                    throw exception.getCause();
                }
            }
        };

        try {
            return Proxy.newProxyInstance(appTask.getClass().getClassLoader(), interfaces, handler);
        } catch (IllegalArgumentException exception) {
            Slog.w(TAG, "Could not wrap an app task handle", exception);
            return appTask;
        }
    }

    @ProxyMethod("getCallingPackage")
    public static class getCallingPackage extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IBinder token = (IBinder) args[0];
            String caller = BlackBoxCore.getBActivityManager()
                    .getCallingPackage(token, BActivityThread.getUserId());
            if ("com.google.android.gms".equals(BActivityThread.getAppPackageName())) {
                Activity activity = null;
                try {
                    activity = BActivityThread.getActivityByToken(token);
                } catch (Throwable ignored) {
                    // ActivityThread can query the caller before its Activity record is attached.
                }
                String targetPackage = activity == null ? null : activity.getPackageName();
                String targetClass = activity == null ? null : activity.getClass().getName();
                String trustedCaller = ActivityStack.fallbackCallingPackage(
                        targetPackage, targetClass, caller);
                Slog.i(TAG, "google_account_get_calling_package target="
                        + (targetClass == null ? "unavailable" : targetClass)
                        + " tokenPresent=" + (token != null)
                        + " baseResult=" + caller + " result=" + trustedCaller);
                caller = trustedCaller;
            }
            return caller;
        }
    }

    @ProxyMethod("getCallingActivity")
    public static class getCallingActivity extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BlackBoxCore.getBActivityManager().getCallingActivity((IBinder) args[0], BActivityThread.getUserId());
        }
    }
}
