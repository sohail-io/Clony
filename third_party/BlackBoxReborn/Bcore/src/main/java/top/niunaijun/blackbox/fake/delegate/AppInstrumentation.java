package top.niunaijun.blackbox.fake.delegate;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.os.Bundle;
import android.os.IBinder;
import android.os.PersistableBundle;
import android.view.View;
import android.util.Log;

import java.lang.reflect.Field;

import black.android.app.BRActivity;
import black.android.app.BRActivityThread;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.app.CloneStaticTextOverlay;
import top.niunaijun.blackbox.fake.hook.HookManager;
import top.niunaijun.blackbox.fake.hook.IInjectHook;
import top.niunaijun.blackbox.fake.service.HCallbackProxy;
import top.niunaijun.blackbox.fake.service.IActivityClientProxy;
import top.niunaijun.blackbox.proxy.record.ProxyActivityRecord;
import top.niunaijun.blackbox.utils.HackAppUtils;
import top.niunaijun.blackbox.utils.PackedLayoutResources;
import top.niunaijun.blackbox.utils.compat.ActivityCompat;
import top.niunaijun.blackbox.utils.compat.ActivityManagerCompat;
import top.niunaijun.blackbox.utils.compat.BundleCompat;
import top.niunaijun.blackbox.utils.compat.ContextCompat;

public final class AppInstrumentation extends BaseInstrumentationDelegate implements IInjectHook {

    private static final String TAG = AppInstrumentation.class.getSimpleName();

    private static AppInstrumentation sAppInstrumentation;

    public static AppInstrumentation get() {
        if (sAppInstrumentation == null) {
            synchronized (AppInstrumentation.class) {
                if (sAppInstrumentation == null) {
                    sAppInstrumentation = new AppInstrumentation();
                }
            }
        }
        return sAppInstrumentation;
    }

    public AppInstrumentation() {
    }

    @Override
    public void injectHook() {
        try {
            Instrumentation mInstrumentation = getCurrInstrumentation();
            if (mInstrumentation == this || checkInstrumentation(mInstrumentation))
                return;
            mBaseInstrumentation = (Instrumentation) mInstrumentation;
            BRActivityThread.get(BlackBoxCore.mainThread())._set_mInstrumentation(this);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private Instrumentation getCurrInstrumentation() {
        Object currentActivityThread = BlackBoxCore.mainThread();
        return BRActivityThread.get(currentActivityThread).mInstrumentation();
    }

    @Override
    public boolean isBadEnv() {
        return !checkInstrumentation(getCurrInstrumentation());
    }

    private boolean checkInstrumentation(Instrumentation instrumentation) {
        if (instrumentation instanceof AppInstrumentation) {
            return true;
        }
        Class<?> clazz = instrumentation.getClass();
        if (Instrumentation.class.equals(clazz)) {
            return false;
        }
        do {
            assert clazz != null;
            Field[] fields = clazz.getDeclaredFields();
            for (Field field : fields) {
                if (Instrumentation.class.isAssignableFrom(field.getType())) {
                    field.setAccessible(true);
                    try {
                        Object obj = field.get(instrumentation);
                        if ((obj instanceof AppInstrumentation)) {
                            return true;
                        }
                    } catch (Exception e) {
                        return false;
                    }
                }
            }
            clazz = clazz.getSuperclass();
        } while (!Instrumentation.class.equals(clazz));
        return false;
    }

    private void checkHCallback() {
        HookManager.get().checkEnv(HCallbackProxy.class);
    }

    private void checkActivity(Activity activity) {
        Log.d(TAG, "callActivityOnCreate: " + activity.getClass().getName());
        Intent activityIntent = activity.getIntent();
        if (activityIntent != null) {
            IBinder activityRecord = BundleCompat.getBinder(activityIntent,
                    ProxyActivityRecord.EXTRA_ACTIVITY_RECORD);
            if (activityRecord != null) {
                activityIntent.removeExtra(ProxyActivityRecord.EXTRA_ACTIVITY_RECORD);
                int taskId = activity.getTaskId();
                IBinder activityToken = BRActivity.get(activity).mToken();
                BlackBoxCore.getBActivityManager().onActivityTaskIdResolved(taskId, activityToken,
                        activityRecord);
            }
        }
        HackAppUtils.enableQQLogOutput(activity.getPackageName(), activity.getClassLoader());
        checkHCallback();
        HookManager.get().checkEnv(IActivityClientProxy.class);
        ActivityInfo info = BRActivity.get(activity).mActivityInfo();
        ContextCompat.fix(activity);
        ActivityCompat.fix(activity);
        if ("com.instagram.android".equals(activity.getPackageName())) {
            disableInstagramContentCapture(activity);
        }
        if (top.niunaijun.blackbox.utils.compat.BuildCompat.isU()
                && "com.instagram.android".equals(activity.getPackageName())) {
            top.niunaijun.blackbox.fake.service.ICredentialManagerProxy.installForContext(activity);
        }
        if ("com.instagram.android".equals(activity.getPackageName())) {
            PackedLayoutResources.installForActivity(activity);
            Log.i("InstagramProfilePhoto", "activity create stage=created activity="
                    + activity.getClass().getName() + " resources="
                    + activity.getResources().getClass().getName());
        }
        if (info.theme != 0) {
            activity.getTheme().applyStyle(info.theme, true);
        }
        ActivityManagerCompat.setActivityOrientation(activity, info.screenOrientation);
    }

    private static void prepareGuestClassLoader(Activity activity, Bundle state) {
        if (activity == null) return;
        ClassLoader guestClassLoader = activity.getClassLoader();
        if (guestClassLoader == null) return;
        Intent intent = activity.getIntent();
        if (intent != null) intent.setExtrasClassLoader(guestClassLoader);
        if (state != null) state.setClassLoader(guestClassLoader);
    }

    @Override
    public Application newApplication(ClassLoader cl, String className, Context context) throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        ContextCompat.fix(context);

        return super.newApplication(cl, className, context);
    }

    @Override
    public void callActivityOnCreate(Activity activity, Bundle icicle, PersistableBundle persistentState) {
        prepareGuestClassLoader(activity, icicle);
        checkActivity(activity);
        super.callActivityOnCreate(activity, icicle, persistentState);
        if ("com.instagram.android".equals(activity.getPackageName())) {
            PackedLayoutResources.installForActivity(activity);
        }
        CloneStaticTextOverlay.attach(activity);
    }

    @Override
    public void callActivityOnCreate(Activity activity, Bundle icicle) {
        prepareGuestClassLoader(activity, icicle);
        checkActivity(activity);
        super.callActivityOnCreate(activity, icicle);
        if ("com.instagram.android".equals(activity.getPackageName())) {
            PackedLayoutResources.installForActivity(activity);
        }
        CloneStaticTextOverlay.attach(activity);
    }

    private static void disableInstagramContentCapture(Activity activity) {
        disableInstagramContentCapture(activity, activity.getWindow().getDecorView());
    }

    public static boolean disableInstagramContentCapture(android.content.Context context,
                                                          View decor) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q
                || context == null || !"com.instagram.android".equals(context.getPackageName())) {
            return false;
        }
        android.view.contentcapture.ContentCaptureManager manager = context.getSystemService(
                android.view.contentcapture.ContentCaptureManager.class);
        if (manager != null) manager.setContentCaptureEnabled(false);
        if (decor != null) decor.setImportantForContentCapture(
                View.IMPORTANT_FOR_CONTENT_CAPTURE_NO);
        boolean disabled = manager == null || !manager.isContentCaptureEnabled();
        Log.i("InstagramContentCapture", "disabled package=" + context.getPackageName()
                + " manager=" + disabled);
        return disabled;
    }

    @Override
    public void callApplicationOnCreate(Application app) {
        checkHCallback();
        super.callApplicationOnCreate(app);
        PackedLayoutResources.installForApplication(app);
    }

    @Override
    public void callActivityOnRestoreInstanceState(Activity activity, Bundle savedInstanceState) {
        prepareGuestClassLoader(activity, savedInstanceState);
        super.callActivityOnRestoreInstanceState(activity, savedInstanceState);
    }

    @Override
    public void callActivityOnRestoreInstanceState(Activity activity, Bundle savedInstanceState,
                                                    PersistableBundle persistentState) {
        prepareGuestClassLoader(activity, savedInstanceState);
        super.callActivityOnRestoreInstanceState(activity, savedInstanceState, persistentState);
    }

    @Override
    public void callActivityOnNewIntent(Activity activity, Intent intent) {
        if (activity != null && intent != null && activity.getClassLoader() != null) {
            intent.setExtrasClassLoader(activity.getClassLoader());
        }
        super.callActivityOnNewIntent(activity, intent);
    }

    public Activity newActivity(ClassLoader cl, String className, Intent intent) throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        try {
            return super.newActivity(cl, className, intent);
        } catch (ClassNotFoundException e) {
            return mBaseInstrumentation.newActivity(cl, className, intent);
        }
    }
}
