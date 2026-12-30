package top.niunaijun.blackbox.fake.service;

import android.content.Context;
import android.os.Bundle;
import android.os.Process;

import java.lang.reflect.Method;
import java.util.ArrayList;

import black.android.content.pm.BRUserInfo;
import black.android.os.BRIUserManagerStub;
import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.utils.Slog;


public class IUserManagerProxy extends BinderInvocationStub {
    public static final String TAG = "IUserManagerProxy";
    public IUserManagerProxy() {
        super(BRServiceManager.get().getService(Context.USER_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRIUserManagerStub.get().asInterface(BRServiceManager.get().getService(Context.USER_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.USER_SERVICE);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @ProxyMethod("getApplicationRestrictions")
    public static class GetApplicationRestrictions extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            args[0] = BlackBoxCore.getHostPkg();
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getApplicationRestrictionsForUser")
    public static class GetApplicationRestrictionsForUser extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String requestedPackage = args != null && args.length > 0 && args[0] instanceof String
                    ? (String) args[0] : null;
            String virtualPackage = BActivityThread.getAppPackageName();
            if (shouldReturnEmptyVirtualRestrictions(requestedPackage, virtualPackage)) {
                Slog.i(TAG, "virtual_restrictions package=" + virtualPackage
                        + " userId=" + BActivityThread.getUserId() + " result=empty");
                return new Bundle();
            }
            return method.invoke(who, args);
        }
    }

    public static boolean shouldReturnEmptyVirtualRestrictions(String requestedPackage,
                                                               String virtualPackage) {
        return requestedPackage != null && requestedPackage.equals(virtualPackage);
    }

    public static boolean shouldReportMainUser(String virtualPackage) {
        return "com.google.android.gms".equals(virtualPackage);
    }

    @ProxyMethod("isMainUser")
    public static class IsMainUser extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String virtualPackage = BActivityThread.getAppPackageName();
            if (shouldReportMainUser(virtualPackage)) {
                Slog.i(TAG, "virtual_main_user package=" + virtualPackage
                        + " userId=" + BActivityThread.getUserId() + " result=true");
                return true;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getProfileParent")
    public static class GetProfileParent extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Object blackBox = BRUserInfo.get()._new(BActivityThread.getUserId(), "BlackBox", BRUserInfo.get().FLAG_PRIMARY());
            return blackBox;
        }
    }

    @ProxyMethod("getUserInfo")
    public static class GetUserInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String virtualPackage = BActivityThread.getAppPackageName();
            if (virtualPackage != null) {
                int requestedUserId = args != null && args.length > 0 && args[0] instanceof Integer
                        ? (Integer) args[0] : BActivityThread.getUserId();
                Slog.i(TAG, "virtual_user_info package=" + virtualPackage
                        + " requestedUserId=" + requestedUserId
                        + " virtualUserId=" + BActivityThread.getUserId());
                return BRUserInfo.get()._new(requestedUserId, "BlackBox",
                        BRUserInfo.get().FLAG_PRIMARY());
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("isUserOfType")
    public static class IsUserOfType extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String virtualPackage = BActivityThread.getAppPackageName();
            if (virtualPackage == null || args == null || args.length < 2
                    || !(args[0] instanceof Integer) || !(args[1] instanceof String)) {
                return method.invoke(who, args);
            }

            int requestedUserId = (Integer) args[0];
            String requestedType = (String) args[1];
            int hostUserId = Process.myUid() / 100000;
            boolean matches = requestedUserId == hostUserId
                    && "android.os.usertype.full.SYSTEM".equals(requestedType);
            Slog.i(TAG, "virtual_user_type package=" + virtualPackage
                    + " requestedUserId=" + requestedUserId
                    + " hostUserId=" + hostUserId
                    + " requestedType=" + requestedType
                    + " result=" + matches);
            return matches;
        }
    }

    @ProxyMethod("getSeedAccountOptions")
    public static class GetSeedAccountOptions extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String virtualPackage = BActivityThread.getAppPackageName();
            if (virtualPackage != null) {
                Slog.i(TAG, "virtual_seed_account_options package=" + virtualPackage
                        + " userId=" + BActivityThread.getUserId() + " result=empty");
                return null;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("isUserUnlocked")
    public static class IsUserUnlocked extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String virtualPackage = BActivityThread.getAppPackageName();
            if ("com.google.android.gsf".equals(virtualPackage)
                    || "com.google.android.gms".equals(virtualPackage)) {
                return true;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getUsers")
    public static class getUsers extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return new ArrayList<>();
        }
    }
}
