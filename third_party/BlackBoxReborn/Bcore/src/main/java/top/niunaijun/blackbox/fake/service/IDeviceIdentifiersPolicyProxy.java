package top.niunaijun.blackbox.fake.service;


import java.lang.reflect.Method;

import black.android.os.BRIDeviceIdentifiersPolicyServiceStub;
import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.CloneBuildPropsStore;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;


public class IDeviceIdentifiersPolicyProxy extends BinderInvocationStub {

    public IDeviceIdentifiersPolicyProxy() {
        super(BRServiceManager.get().getService("device_identifiers"));
    }

    @Override
    protected Object getWho() {
        return BRIDeviceIdentifiersPolicyServiceStub.get().asInterface(BRServiceManager.get().getService("device_identifiers"));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService("device_identifiers");
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @ProxyMethod("getSerialForPackage")
    public static class x extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = BActivityThread.getAppPackageName();
            int userId = BActivityThread.getUserId();
            String[] names = CloneBuildPropsStore.propertyNames();
            String[] values = CloneBuildPropsStore.read(BlackBoxCore.getContext(), packageName, userId);
            for (int index = 0; index < names.length && index < values.length; index++) {
                if ("serial".equals(names[index]) && values[index] != null && !values[index].isEmpty()) {
                    return values[index];
                }
            }
            return VirtualDeviceIdentity.getSerial(BlackBoxCore.getContext(), packageName, userId);
        }
    }
}
