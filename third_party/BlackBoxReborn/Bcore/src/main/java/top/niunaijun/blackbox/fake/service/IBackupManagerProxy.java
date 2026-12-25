package top.niunaijun.blackbox.fake.service;

import java.lang.reflect.Method;

import black.android.app.backup.BRIBackupManagerStub;
import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.utils.Slog;

/** Keeps virtual Google services from querying the host device's backup state. */
public class IBackupManagerProxy extends BinderInvocationStub {
    private static final String SERVICE_NAME = "backup";
    private static final String TAG = "IBackupManagerProxy";

    public IBackupManagerProxy() {
        super(BRServiceManager.get().getService(SERVICE_NAME));
    }

    @Override
    protected Object getWho() {
        return BRIBackupManagerStub.get().asInterface(
                BRServiceManager.get().getService(SERVICE_NAME));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(SERVICE_NAME);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @ProxyMethod("isBackupServiceActive")
    public static class IsBackupServiceActive extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if ("com.google.android.gms".equals(BActivityThread.getAppPackageName())) {
                Slog.i(TAG, "virtual_backup_state package=com.google.android.gms"
                        + " userId=" + BActivityThread.getUserId() + " result=inactive");
                return false;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getCurrentTransport")
    public static class GetCurrentTransport extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if ("com.google.android.gms".equals(BActivityThread.getAppPackageName())) {
                Slog.i(TAG, "virtual_backup_transport package=com.google.android.gms"
                        + " userId=" + BActivityThread.getUserId() + " result=none");
                return null;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getAvailableRestoreTokenForUser")
    public static class GetAvailableRestoreTokenForUser extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if ("com.google.android.gms".equals(BActivityThread.getAppPackageName())) {
                Slog.i(TAG, "virtual_backup_restore_token package=com.google.android.gms"
                        + " userId=" + BActivityThread.getUserId() + " result=none");
                return 0L;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getAvailableRestoreToken")
    public static class GetAvailableRestoreToken extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if ("com.google.android.gms".equals(BActivityThread.getAppPackageName())) {
                Slog.i(TAG, "virtual_backup_restore_token package=com.google.android.gms"
                        + " userId=" + BActivityThread.getUserId() + " result=none");
                return 0L;
            }
            return method.invoke(who, args);
        }
    }
}
