package top.niunaijun.blackbox.fake.service;

import android.os.IInterface;
import android.os.SystemClock;
import android.view.WindowManager;

import java.lang.reflect.Method;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;



public class IWindowSessionProxy extends BinderInvocationStub {
    public static final String TAG = "WindowSessionStub";
    private static final int TYPE_IME = 1 << 3;
    private static volatile long instagramCaptchaFocusedAt;

    private IInterface mSession;

    public IWindowSessionProxy(IInterface session) {
        super(session.asBinder());
        mSession = session;
    }

    public static void markInstagramCaptchaFieldFocused() {
        instagramCaptchaFocusedAt = SystemClock.uptimeMillis();
        android.util.Log.i("CaptchaImeGuard", "Marked Instagram CAPTCHA input focus");
    }

    @Override
    protected Object getWho() {
        return mSession;
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {

    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object getProxyInvocation() {
        return super.getProxyInvocation();
    }

    @ProxyMethod("addToDisplay")
    public static class AddToDisplay extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            for (Object arg : args) {
                if (arg == null) {
                    continue;
                }
                if (arg instanceof WindowManager.LayoutParams) {
                    WindowManager.LayoutParams lp = (WindowManager.LayoutParams) arg;
                    lp.packageName = BlackBoxCore.getHostPkg();
                    if (BlackBoxCore.get().isDisableFlagSecure()) {
                        lp.flags &= ~WindowManager.LayoutParams.FLAG_SECURE;
                    }
                }
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("addToDisplayAsUser")
    public static class AddToDisplayAsUser extends AddToDisplay {
    }

    @ProxyMethod("relayout")
    public static class Relayout extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            for (Object arg : args) {
                if (arg == null) {
                    continue;
                }
                if (arg instanceof WindowManager.LayoutParams) {
                    WindowManager.LayoutParams lp = (WindowManager.LayoutParams) arg;
                    if (BlackBoxCore.get().isDisableFlagSecure()) {
                        lp.flags &= ~WindowManager.LayoutParams.FLAG_SECURE;
                    }
                }
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("hideInsets")
    public static class HideInsets extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            long focusedAt = instagramCaptchaFocusedAt;
            android.util.Log.i("CaptchaImeGuard", "hideInsets package=" + BActivityThread.getAppPackageName() +
                    " ageMs=" + (focusedAt == 0L ? -1L : SystemClock.uptimeMillis() - focusedAt) +
                    " arg1=" + (args != null && args.length > 1 ? args[1] : "missing") +
                    " signature=" + method.toGenericString());
            if ("com.instagram.android".equals(BActivityThread.getAppPackageName()) &&
                    focusedAt != 0L && SystemClock.uptimeMillis() - focusedAt <= 2_000L &&
                    args != null && args.length > 1 && args[1] instanceof Integer &&
                    ((((Integer) args[1]) & TYPE_IME) != 0)) {
                android.util.Log.i("CaptchaImeGuard", "Suppressed Instagram CAPTCHA IME hide through hideInsets");
                Class<?> returnType = method.getReturnType();
                if (returnType == void.class || !returnType.isPrimitive()) return null;
                if (returnType == boolean.class) return false;
                if (returnType == long.class) return 0L;
                if (returnType == float.class) return 0F;
                if (returnType == double.class) return 0D;
                if (returnType == char.class) return '\0';
                if (returnType == byte.class) return (byte) 0;
                if (returnType == short.class) return (short) 0;
                return 0;
            }
            return method.invoke(who, args);
        }
    }
}
