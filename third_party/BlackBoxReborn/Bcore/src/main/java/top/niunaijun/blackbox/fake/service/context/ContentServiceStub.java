package top.niunaijun.blackbox.fake.service.context;

import java.lang.reflect.Method;

import android.accounts.Account;
import android.util.Log;

import black.android.content.BRIContentServiceStub;
import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;


public class ContentServiceStub extends BinderInvocationStub {
    private static final String TAG = "ContentServiceStub";

    public static boolean shouldIgnoreHostSyncSettingsWrite(String callerPackage,
                                                             Account account) {
        return "com.google.android.gms".equals(callerPackage)
                || ("com.google.android.gm".equals(callerPackage)
                && account != null && "com.google".equals(account.type));
    }

    public ContentServiceStub() {
        super(BRServiceManager.get().getService("content"));
    }

    @Override
    protected Object getWho() {
        return BRIContentServiceStub.get().asInterface(BRServiceManager.get().getService("content"));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService("content");
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @ProxyMethod("registerContentObserver")
    public static class RegisterContentObserver extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }

    @ProxyMethod("notifyChange")
    public static class NotifyChange extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }

    @ProxyMethod("getMasterSyncAutomatically")
    public static class GetMasterSyncAutomatically extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if ("com.google.android.gm".equals(BActivityThread.getAppPackageName())) {
                // Gmail checks the device sync setting while finishing account setup.
                // Its virtual process cannot read the host user's sync settings, so
                // report the clone's sync state instead of letting the host check crash it.
                return true;
            }
            if ("com.microsoft.office.outlook".equals(BActivityThread.getAppPackageName())) {
                // Outlook's Settings screen reads the device-wide sync flag, which
                // ordinary cloned apps cannot access with READ_SYNC_SETTINGS. Keep
                // this query virtual and report sync as disabled for the clone.
                return false;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getMasterSyncAutomaticallyAsUser")
    public static class GetMasterSyncAutomaticallyAsUser extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if ("com.google.android.gm".equals(BActivityThread.getAppPackageName())) {
                return true;
            }
            if ("com.microsoft.office.outlook".equals(BActivityThread.getAppPackageName())) {
                return false;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getIsSyncable")
    public static class GetIsSyncable extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if ("com.google.android.gm".equals(BActivityThread.getAppPackageName())) {
                return 1;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getIsSyncableAsUser")
    public static class GetIsSyncableAsUser extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if ("com.google.android.gm".equals(BActivityThread.getAppPackageName())) {
                return 1;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getSyncAutomatically")
    public static class GetSyncAutomatically extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if ("com.google.android.gm".equals(BActivityThread.getAppPackageName())) {
                return true;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getSyncAutomaticallyAsUser")
    public static class GetSyncAutomaticallyAsUser extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if ("com.google.android.gm".equals(BActivityThread.getAppPackageName())) {
                return true;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("removePeriodicSync")
    public static class RemovePeriodicSync extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if ("com.google.android.gms".equals(BActivityThread.getAppPackageName())) {
                Log.i(TAG, "Ignoring virtual GMS request to remove host periodic sync settings");
                return null;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("setIsSyncable")
    public static class SetIsSyncable extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (shouldIgnoreHostSyncSettingsWrite(BActivityThread.getAppPackageName(),
                    (Account) args[0])) {
                Log.i(TAG, "Ignoring virtual request to change host syncability");
                return null;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("setIsSyncableAsUser")
    public static class SetIsSyncableAsUser extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (shouldIgnoreHostSyncSettingsWrite(BActivityThread.getAppPackageName(),
                    (Account) args[0])) {
                Log.i(TAG, "Ignoring virtual request to change host syncability");
                return null;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("setSyncAutomatically")
    public static class SetSyncAutomatically extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (shouldIgnoreHostSyncSettingsWrite(BActivityThread.getAppPackageName(),
                    (Account) args[0])) {
                Log.i(TAG, "Ignoring virtual request to change host automatic sync settings");
                return null;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("setSyncAutomaticallyAsUser")
    public static class SetSyncAutomaticallyAsUser extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (shouldIgnoreHostSyncSettingsWrite(BActivityThread.getAppPackageName(),
                    (Account) args[0])) {
                Log.i(TAG, "Ignoring virtual request to change host automatic sync settings");
                return null;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("addPeriodicSync")
    public static class AddPeriodicSync extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String callerPackage = BActivityThread.getAppPackageName();
            if ("com.google.android.gms".equals(callerPackage)
                    || shouldIgnoreHostSyncSettingsWrite(callerPackage, (Account) args[0])) {
                Log.i(TAG, "Ignoring virtual request to add host periodic sync settings");
                return null;
            }
            return method.invoke(who, args);
        }
    }
}
