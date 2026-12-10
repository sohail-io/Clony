package top.niunaijun.blackbox.fake.service;

import android.content.Context;

import java.lang.reflect.Method;

import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.utils.FrameworkServiceCache;
import top.niunaijun.blackbox.utils.Slog;

/** Keeps guest Safety Center checks from reaching the host's privileged service. */
public final class ISafetyCenterManagerProxy extends BinderInvocationStub {
    private static final String TAG = "SafetyCenterManagerStub";
    private static final String SERVICE_NAME = "safety_center";
    private static final String SERVICE_INTERFACE = "android.safetycenter.ISafetyCenterManager";
    private static volatile Object sSafetyCenterInterface;

    private Object safetyCenterManager;

    public ISafetyCenterManagerProxy() {
        super(BRServiceManager.get().getService(SERVICE_NAME));
    }

    @Override
    protected Object getWho() {
        Context context = BlackBoxCore.getContext();
        if (context == null) return null;
        safetyCenterManager = context.getSystemService(SERVICE_NAME);
        if (safetyCenterManager == null) return null;
        try {
            return FrameworkServiceCache.get(safetyCenterManager, SERVICE_INTERFACE);
        } catch (ReflectiveOperationException error) {
            Slog.w(TAG, "Safety Center interface is unavailable: "
                    + error.getClass().getSimpleName());
            return null;
        }
    }

    @Override
    protected void inject(Object base, Object proxy) {
        sSafetyCenterInterface = proxy;
        replaceSystemService(SERVICE_NAME);
        if (!installForContext(BlackBoxCore.getContext())) {
            Slog.w(TAG, "Safety Center proxy could not be applied to the host context");
        }
    }

    /** Installs the proxy into each guest Context's cached SafetyCenterManager. */
    public static boolean installForContext(Context context) {
        Object service = sSafetyCenterInterface;
        if (context == null || service == null) return false;
        Object manager = context.getSystemService(SERVICE_NAME);
        if (manager == null) {
            Slog.w(TAG, "Safety Center manager is unavailable for context package="
                    + context.getPackageName());
            return false;
        }
        try {
            FrameworkServiceCache.set(manager, SERVICE_INTERFACE, service);
            if (FrameworkServiceCache.get(manager, SERVICE_INTERFACE) == service) {
                Slog.i(TAG, "Safety Center proxy installed for context package="
                        + context.getPackageName());
                return true;
            }
        } catch (ReflectiveOperationException | RuntimeException error) {
            Slog.w(TAG, "Could not install Safety Center proxy for context package="
                    + context.getPackageName() + ": " + error.getClass().getSimpleName());
        }
        return false;
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @ProxyMethod("isSafetyCenterEnabled")
    public static class IsSafetyCenterEnabled extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) {
            // A virtual app cannot hold the host's Safety Center status permissions.
            Slog.d(TAG, "Returning Safety Center disabled for virtual package="
                    + top.niunaijun.blackbox.app.BActivityThread.getAppPackageName());
            return false;
        }
    }
}
