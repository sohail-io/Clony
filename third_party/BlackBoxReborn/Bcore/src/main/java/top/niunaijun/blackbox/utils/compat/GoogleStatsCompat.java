package top.niunaijun.blackbox.utils.compat;

import android.app.Application;
import android.content.Context;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Binder;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Array;
import java.lang.reflect.Proxy;
import java.util.Map;

import black.android.app.BRStatsManager;
import black.android.app.StatsManagerContext;
import top.niunaijun.blackbox.core.GmsCore;
import top.niunaijun.blackbox.app.BActivityThread;

/** Keeps optional statsd telemetry from crashing virtual Google Play services. */
public final class GoogleStatsCompat {
    private static final String TAG = "GoogleStatsCompat";
    private static final String STATSD_SERVICE = "stats";
    private static final String STATS_MANAGER_SERVICE = "statsmanager";
    private static final Object LOCK = new Object();
    private static Binder sStatsBinder;
    private static IInterface sStatsService;

    private GoogleStatsCompat() {
    }

    public static void install(Application app) {
        install((Context) app);
    }

    public static void install(Context context) {
        if (context == null || !GmsCore.GMS_PKG.equals(BActivityThread.getAppPackageName())) {
            return;
        }
        try {
            installGlobalFallback();
            Object statsManager = context.getSystemService(STATSD_SERVICE);
            if (statsManager == null) {
                Log.w(TAG, "StatsManager unavailable to virtual Google services");
                return;
            }
            StatsManagerContext statsBridge = BRStatsManager.get(statsManager);
            statsBridge._set_mStatsManagerService(sStatsService);
            Log.i(TAG, "Installed virtual stats fallback for Google services context="
                    + context.getClass().getName() + " contextId="
                    + System.identityHashCode(context) + " statsId="
                    + System.identityHashCode(statsManager));
        } catch (Throwable error) {
            Log.w(TAG, "Could not install virtual stats fallback", error);
        }
    }

    /**
     * StatsManager instances created by other Google service contexts read this
     * process-wide cache. Install the fallback before the guest application starts
     * so none of those instances can retain a null statsd binder.
     */
    public static void installGlobalFallback() {
        if (!GmsCore.GMS_PKG.equals(BActivityThread.getAppPackageName())) return;
        try {
            ensureFallbackService();
            Class<?> serviceManager = Class.forName("android.os.ServiceManager");
            Field cacheField = serviceManager.getDeclaredField("sCache");
            cacheField.setAccessible(true);
            Object cache = cacheField.get(null);
            if (!(cache instanceof Map)) {
                throw new IllegalStateException("ServiceManager.sCache is not a Map: "
                        + (cache == null ? "null" : cache.getClass().getName()));
            }
            synchronized (LOCK) {
                Map<String, IBinder> services = (Map<String, IBinder>) cache;
                // StatsManager resolves IStatsManagerService through the "statsmanager"
                // service registerer on Android 14+, while older platform code also reads
                // the "stats" entry. Keep both names mapped to the virtual no-op binder so
                // a StatsManager created by a later GMS service context cannot cache null.
                services.put(STATS_MANAGER_SERVICE, sStatsBinder);
                services.put(STATSD_SERVICE, sStatsBinder);
            }
            Log.i(TAG, "Installed process-wide stats fallback before Google service startup"
                    + " services=" + STATSD_SERVICE + "," + STATS_MANAGER_SERVICE);
        } catch (Throwable error) {
            Log.w(TAG, "Could not install process-wide stats fallback", error);
        }
    }

    private static void ensureFallbackService() throws Exception {
        synchronized (LOCK) {
            if (sStatsService != null && sStatsBinder != null) return;
            Class<?> serviceInterface = Class.forName("android.os.IStatsManagerService");
            Binder binder = new Binder();
            IInterface noOpService = (IInterface) Proxy.newProxyInstance(
                    serviceInterface.getClassLoader(), new Class<?>[]{serviceInterface},
                    (proxy, method, args) -> {
                        if ("asBinder".equals(method.getName())) return binder;
                        if ("equals".equals(method.getName())) return proxy == args[0];
                        if ("hashCode".equals(method.getName())) {
                            return System.identityHashCode(proxy);
                        }
                        if ("toString".equals(method.getName())) {
                            return "VirtualStatsManagerService";
                        }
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
            binder.attachInterface(noOpService, serviceInterface.getName());
            sStatsBinder = binder;
            sStatsService = noOpService;
        }
    }
}
