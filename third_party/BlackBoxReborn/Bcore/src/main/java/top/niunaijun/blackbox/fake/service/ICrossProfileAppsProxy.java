package top.niunaijun.blackbox.fake.service;

import android.content.Context;
import android.os.IBinder;
import android.util.Log;

import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collections;

import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;

public final class ICrossProfileAppsProxy extends BinderInvocationStub {
    public ICrossProfileAppsProxy() {
        super(BRServiceManager.get().getService(Context.CROSS_PROFILE_APPS_SERVICE));
    }

    @Override
    protected Object getWho() {
        try {
            // ICrossProfileApps.Stub.asInterface is blocked by Android's hidden-API
            // policy on some devices. The framework only needs an implementation of
            // this interface from queryLocalInterface(), so provide a local shim and
            // let this invocation handler return safe defaults for virtual clones.
            Class<?> serviceInterface = Class.forName("android.content.pm.ICrossProfileApps");
            return Proxy.newProxyInstance(serviceInterface.getClassLoader(),
                    new Class<?>[]{serviceInterface}, (proxy, method, args) -> {
                        if ("asBinder".equals(method.getName())) {
                            return (IBinder) this;
                        }
                        if ("toString".equals(method.getName())) {
                            return "ClonyCrossProfileAppsLocalInterface";
                        }
                        if ("hashCode".equals(method.getName())) {
                            return System.identityHashCode(proxy);
                        }
                        if ("equals".equals(method.getName())) {
                            return proxy == (args == null ? null : args[0]);
                        }
                        return defaultValue(method.getReturnType());
                    });
        } catch (Throwable error) {
            Log.e("ClonyCrossProfileApps", "Could not create local interface shim", error);
            return null;
        }
    }

    private static Object defaultValue(Class<?> type) {
        if (type == Void.TYPE) return null;
        if (type == Boolean.TYPE) return false;
        if (type == Byte.TYPE) return (byte) 0;
        if (type == Short.TYPE) return (short) 0;
        if (type == Integer.TYPE) return 0;
        if (type == Long.TYPE) return 0L;
        if (type == Float.TYPE) return 0f;
        if (type == Double.TYPE) return 0d;
        if (type == Character.TYPE) return '\0';
        if (type.isArray()) return Array.newInstance(type.getComponentType(), 0);
        if (java.util.Collection.class.isAssignableFrom(type)) return Collections.emptyList();
        return null;
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.CROSS_PROFILE_APPS_SERVICE);
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("canInteractAcrossProfiles".equals(method.getName())) {
            // A virtual clone is not installed in an Android user profile, so it has no
            // cross-profile access. Do not pass its package name to the platform service,
            // which validates it against Clony's real Linux UID.
            Log.i("ClonyCrossProfileApps", "canInteractAcrossProfiles=false virtualPackage=" +
                    BActivityThread.getAppPackageName());
            return false;
        }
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
