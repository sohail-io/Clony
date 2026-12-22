package top.niunaijun.blackbox.fake.service;

import android.content.Context;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

import black.android.app.BRIGrammaticalInflectionManagerStub;
import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.utils.FrameworkServiceCache;
import top.niunaijun.blackbox.utils.Slog;

/**
 * GMS reads the system grammatical gender while loading Settings configuration.
 * Its virtual AttributionSource UID cannot match the real Clony Binder caller UID,
 * so rewrite that source for this read-only system query before forwarding it.
 */
public final class IGrammaticalInflectionManagerProxy extends BinderInvocationStub {
    private static final String TAG = "IGrammaticalInflectionManagerProxy";
    private static final String SERVICE_NAME = "grammatical_inflection";
    private static final String SERVICE_INTERFACE = "android.app.IGrammaticalInflectionManager";
    private static volatile Object sServiceInterface;

    public IGrammaticalInflectionManagerProxy() {
        super(BRServiceManager.get().getService(SERVICE_NAME));
    }

    @Override
    protected Object getWho() {
        return BRIGrammaticalInflectionManagerStub.get().asInterface(
                BRServiceManager.get().getService(SERVICE_NAME));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        sServiceInterface = proxyInvocation;
        replaceSystemService(SERVICE_NAME);
    }

    /** Installs the proxy into a manager object that Android cached before Binder replacement. */
    public static boolean installForContext(Context context) {
        if (context == null) return false;
        Object manager = context.getSystemService(SERVICE_NAME);
        if (manager == null) {
            Slog.w(TAG, "Grammatical inflection manager unavailable for context package="
                    + context.getPackageName());
            return false;
        }
        try {
            Object serviceInterface = sServiceInterface;
            if (serviceInterface == null) {
                Object baseService = FrameworkServiceCache.get(manager, SERVICE_INTERFACE);
                if (baseService == null) {
                    Slog.w(TAG, "Grammatical inflection Binder unavailable for context package="
                            + context.getPackageName());
                    return false;
                }
                Class<?> interfaceClass = Class.forName(SERVICE_INTERFACE);
                serviceInterface = Proxy.newProxyInstance(interfaceClass.getClassLoader(),
                        new Class<?>[]{interfaceClass},
                        (proxy, method, args) -> invokeWithHostAttribution(baseService, method, args));
                sServiceInterface = serviceInterface;
                Slog.i(TAG, "Created context grammatical inflection proxy from cached Binder");
            }
            FrameworkServiceCache.set(manager, SERVICE_INTERFACE, serviceInterface);
            if (FrameworkServiceCache.get(manager, SERVICE_INTERFACE) == serviceInterface) {
                Slog.d(TAG, "Installed grammatical inflection proxy for context package="
                        + context.getPackageName());
                return true;
            }
        } catch (ReflectiveOperationException | RuntimeException error) {
            Slog.w(TAG, "Could not install grammatical inflection context proxy: "
                    + error.getClass().getSimpleName() + " manager=" + manager.getClass().getName()
                    + " message=" + error.getMessage());
        }
        return false;
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @ProxyMethod("peekSystemGrammaticalGenderByUserId")
    public static class PeekSystemGrammaticalGenderByUserId extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return invokeWithHostAttribution(who, method, args);
        }
    }

    @ProxyMethod("getSystemGrammaticalGender")
    public static class GetSystemGrammaticalGender extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return invokeWithHostAttribution(who, method, args);
        }
    }

    private static Object invokeWithHostAttribution(Object who, Method method, Object[] args)
            throws Throwable {
        if (BActivityThread.getAppPackageName() == null || args == null || args.length == 0
                || args[0] == null
                || !"android.content.AttributionSource".equals(args[0].getClass().getName())) {
            return method.invoke(who, args);
        }

        try {
            Class<?> builderClass = Class.forName("android.content.AttributionSource$Builder");
            Object builder = builderClass.getConstructor(int.class)
                    .newInstance(BlackBoxCore.getHostUid());
            builderClass.getMethod("setPackageName", String.class)
                    .invoke(builder, BlackBoxCore.getHostPkg());
            args[0] = builderClass.getMethod("build").invoke(builder);
            Slog.d(TAG, "Replaced grammatical inflection AttributionSource package="
                    + BActivityThread.getAppPackageName() + " method=" + method.getName());
            return method.invoke(who, args);
        } catch (InvocationTargetException error) {
            Throwable cause = error.getCause();
            if (cause instanceof SecurityException
                    && isAttributionMismatch((SecurityException) cause)) {
                Slog.w(TAG, "Returning unspecified grammatical gender after attribution mismatch"
                        + " package=" + BActivityThread.getAppPackageName());
                return 0;
            }
            throw cause == null ? error : cause;
        } catch (SecurityException error) {
            if (isAttributionMismatch(error)) {
                Slog.w(TAG, "Returning unspecified grammatical gender after attribution mismatch"
                        + " package=" + BActivityThread.getAppPackageName());
                return 0;
            }
            throw error;
        }
    }

    private static boolean isAttributionMismatch(SecurityException error) {
        String message = error.getMessage();
        return message != null && message.contains("doesn't match source uid");
    }
}
