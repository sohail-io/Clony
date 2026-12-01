package top.niunaijun.blackbox.fake.service;

import android.content.Context;

import java.lang.reflect.Method;
import java.util.Collections;

import black.android.content.pm.BRICrossProfileAppsStub;
import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;

public final class ICrossProfileAppsProxy extends BinderInvocationStub {
    public ICrossProfileAppsProxy() {
        super(BRServiceManager.get().getService(Context.CROSS_PROFILE_APPS_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRICrossProfileAppsStub.get().asInterface(
                BRServiceManager.get().getService(Context.CROSS_PROFILE_APPS_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.CROSS_PROFILE_APPS_SERVICE);
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("getTargetUserProfiles".equals(method.getName()) && args != null && args.length == 1
                && args[0] instanceof String && args[0].equals(BActivityThread.getAppPackageName())) {
            // Virtual copies aren't Android user profiles and cannot be profile-switch targets.
            return Collections.emptyList();
        }
        return super.invoke(proxy, method, args);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }
}
