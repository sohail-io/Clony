package top.niunaijun.blackbox.fake.service;

import android.annotation.TargetApi;
import android.content.Context;
import android.os.Build;
import android.util.Log;

import java.lang.reflect.Method;

import black.android.app.usage.BRIStorageStatsManagerStub;
import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.utils.MethodParameterUtils;


@TargetApi(Build.VERSION_CODES.O)
public class IStorageStatsManagerProxy extends BinderInvocationStub {
    private static final String TAG = "IStorageStatsManagerProxy";

    public IStorageStatsManagerProxy() {
        super(BRServiceManager.get().getService(Context.STORAGE_STATS_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRIStorageStatsManagerStub.get().asInterface(BRServiceManager.get().getService(Context.STORAGE_STATS_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.STORAGE_STATS_SERVICE);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        MethodParameterUtils.replaceFirstAppPkg(args);
        // The virtual process reports its synthetic UID, but Android's storage
        // stats service sees Clony's real UID on Binder. For self queries, map
        // only the requested virtual UID to that host UID so API 35 treats this
        // as an own-app query and does not throw PACKAGE_USAGE_STATS.
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.VANILLA_ICE_CREAM
                && "queryStatsForUid".equals(method.getName()) && args != null && args.length > 1
                && args[1] instanceof Integer) {
            int virtualUid = BActivityThread.getUid();
            int requestedUid = (Integer) args[1];
            if (virtualUid >= 0 && requestedUid == virtualUid) {
                int hostUid = BlackBoxCore.getHostUid();
                args[1] = hostUid;
                Log.d(TAG, "Mapped cloned app self storage stats query to host UID");
            }
        }
        return super.invoke(proxy, method, args);
    }
}
