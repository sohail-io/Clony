package top.niunaijun.blackbox.fake.service;

import android.content.Context;
import android.os.LocaleList;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.utils.FrameworkServiceCache;
import top.niunaijun.blackbox.utils.Slog;

/** Keeps cloned app locale lookups inside their virtual package identity. */
public final class ILocaleManagerProxy extends BinderInvocationStub {
    private static final String TAG = "LocaleManagerStub";
    private static final String SERVICE_NAME = Context.LOCALE_SERVICE;
    private static final String SERVICE_INTERFACE = "android.app.ILocaleManager";
    private static volatile Object sLocaleManagerInterface;

    public ILocaleManagerProxy() {
        super(BRServiceManager.get().getService(SERVICE_NAME));
    }

    @Override
    protected Object getWho() {
        Context context = BlackBoxCore.getContext();
        if (context == null) return null;
        Object manager = context.getSystemService(SERVICE_NAME);
        if (manager == null) {
            Slog.w(TAG, "LocaleManager service is unavailable");
            return null;
        }
        try {
            return FrameworkServiceCache.get(manager, SERVICE_INTERFACE);
        } catch (ReflectiveOperationException error) {
            Slog.w(TAG, "Could not read LocaleManager's cached service: "
                    + error.getClass().getSimpleName());
            return null;
        }
    }

    @Override
    protected void inject(Object base, Object proxy) {
        sLocaleManagerInterface = proxy;
        replaceSystemService(SERVICE_NAME);
        installForContext(BlackBoxCore.getContext());
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    public static void installForContext(Context context) {
        Object service = sLocaleManagerInterface;
        if (context == null || service == null) return;
        Object manager = context.getSystemService(SERVICE_NAME);
        if (manager == null) return;
        try {
            FrameworkServiceCache.set(manager, SERVICE_INTERFACE, service);
        } catch (ReflectiveOperationException error) {
            Slog.w(TAG, "Could not install LocaleManager proxy for context package="
                    + context.getPackageName() + ": " + error.getClass().getSimpleName());
        }
    }

    @ProxyMethod("getApplicationLocales")
    public static class GetApplicationLocales extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String virtualPackage = BActivityThread.getAppPackageName();
            if (args != null && args.length > 0 && args[0] instanceof String
                    && virtualPackage != null && virtualPackage.equals(args[0])) {
                return LocaleList.getEmptyLocaleList();
            }
            try {
                return method.invoke(who, args);
            } catch (InvocationTargetException error) {
                Throwable cause = error.getCause();
                if (cause instanceof SecurityException) {
                    Slog.w(TAG, "Denied app locale lookup; returning system default for package="
                            + (args != null && args.length > 0 ? args[0] : "unknown"));
                    return LocaleList.getEmptyLocaleList();
                }
                throw error;
            }
        }
    }

    @ProxyMethod("setApplicationLocales")
    public static class SetApplicationLocales extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String virtualPackage = BActivityThread.getAppPackageName();
            if (args != null && args.length > 0 && args[0] instanceof String
                    && virtualPackage != null && virtualPackage.equals(args[0])) {
                // The real LocaleManager checks CHANGE_CONFIGURATION against the
                // host process UID, so forwarding a guest package write crashes
                // apps that try to persist their own locale. Ignore guest locale
                // writes until the runtime has per-clone locale storage.
                return null;
            }
            try {
                return method.invoke(who, args);
            } catch (InvocationTargetException error) {
                throw error.getCause();
            }
        }
    }
}
