package top.niunaijun.blackbox.fake.service;

import android.os.IBinder;
import android.util.Log;

import java.lang.reflect.Method;

import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.utils.AttributionSourceUtils;

/** Makes camera-service identity arguments match the host UID used for Binder IPC. */
public final class ICameraServiceProxy extends BinderInvocationStub {
    private static final String TAG = "ICameraServiceProxy";
    private static final String SERVICE_NAME = "media.camera";

    public ICameraServiceProxy() {
        super(BRServiceManager.get().getService(SERVICE_NAME));
    }

    @Override
    protected Object getWho() {
        try {
            IBinder binder = BRServiceManager.get().getService(SERVICE_NAME);
            if (binder == null) {
                Log.w(TAG, "Camera service binder is unavailable");
                return null;
            }
            Class<?> stub = Class.forName("android.hardware.ICameraService$Stub");
            Method asInterface = stub.getDeclaredMethod("asInterface", IBinder.class);
            asInterface.setAccessible(true);
            return asInterface.invoke(null, binder);
        } catch (Throwable error) {
            Log.w(TAG, "Could not create camera service interface", error);
            return null;
        }
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(SERVICE_NAME);
        Log.i(TAG, "Camera service proxy installed");
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @ProxyMethod("connectDevice")
    public static final class ConnectDevice extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (args == null) return method.invoke(who, args);

            int cloneUid = BActivityThread.getBUid();
            int hostUid = BlackBoxCore.getHostUid();
            boolean uidRewritten = false;
            for (int i = 0; i < args.length; i++) {
                if (args[i] instanceof Integer && ((Integer) args[i]) == cloneUid) {
                    args[i] = hostUid;
                    uidRewritten = true;
                }
            }

            String clonePackage = BActivityThread.getAppPackageName();
            String hostPackage = BlackBoxCore.getHostPkg();
            boolean packageRewritten = false;
            if (clonePackage != null && !clonePackage.equals(hostPackage)) {
                for (int i = 0; i < args.length; i++) {
                    if (clonePackage.equals(args[i])) {
                        args[i] = hostPackage;
                        packageRewritten = true;
                    }
                }
            }
            AttributionSourceUtils.fixAttributionSourceInArgs(args);

            if (uidRewritten || packageRewritten) {
                Log.i(TAG, "connectDevice identity aligned with Binder caller"
                        + " cloneUid=" + cloneUid + " hostUid=" + hostUid
                        + " packageRewritten=" + packageRewritten);
            }
            return method.invoke(who, args);
        }
    }
}
