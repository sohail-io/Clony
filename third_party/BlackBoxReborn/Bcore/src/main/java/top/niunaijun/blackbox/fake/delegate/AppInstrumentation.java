package top.niunaijun.blackbox.fake.delegate;

import android.app.Activity;
import android.app.Application;
import android.app.AppComponentFactory;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.os.Bundle;
import android.os.Build;
import android.os.IBinder;
import android.os.Parcel;
import android.os.PersistableBundle;
import android.view.View;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.lang.reflect.Array;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import black.android.app.BRActivity;
import black.android.app.BRActivityThread;
import black.android.app.BRApplication;
import black.android.app.BRContextImpl;
import black.android.app.BRLoadedApk;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.app.CloneStaticTextOverlay;
import top.niunaijun.blackbox.app.VirtualNewIntentDispatcher;
import top.niunaijun.blackbox.core.NativeCore;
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
    private static final String GOOGLE_ADD_ACCOUNT_CONTROLLER =
            "com.google.android.gms.auth.uiflows.addaccount.AddAccountController";
    private static final String OUTLOOK_INTERACTIVE_AUTH_ACTIVITY =
            "com.microsoft.office.outlook.ui.InteractiveAuthActivity";
    private static final String OUTLOOK_OAUTH_ACTIVITY =
            "com.microsoft.office.outlook.ui.onboarding.oauth.OAuthActivity";
    private static final String OUTLOOK_COMPOSE_ACTIVITY =
            "com.microsoft.office.outlook.compose.ComposeActivityWithFragmentAffinity";
    private static final String OUTLOOK_ONEAUTH_NAVIGATION_ACTIVITY =
            "com.microsoft.authentication.internal.OneAuthNavigationActivity";
    private static final String OUTLOOK_AUTH_PARAMETERS_CLASS =
            "com.microsoft.office.outlook.models.AuthParameters";
    private static final String OUTLOOK_AUTH_HELP_CONTEXT_CLASS =
            "com.microsoft.office.outlook.olmcore.managers.telemetry.loginflow.AuthHelpTelemetryContext";
    private static final String OUTLOOK_COMPOSE_INITIAL_DATA_CLASS =
            "com.microsoft.office.outlook.compose.InitialData";
    private static final String OUTLOOK_ONEAUTH_TRANSACTION_CLASS =
            "com.microsoft.authentication.internal.OneAuthTransaction";
    private static final String GOOGLE_SIGN_IN_HUB_ACTIVITY =
            "com.google.android.gms.auth.api.signin.internal.SignInHubActivity";
    private static final String GOOGLE_SIGN_IN_CONFIGURATION_CLASS =
            "com.google.android.gms.auth.api.signin.internal.SignInConfiguration";

    private static final Map<String, AppComponentFactory> APP_COMPONENT_FACTORIES =
            new ConcurrentHashMap<>();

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

    private static void prepareInstagramActivityState(Activity activity, Bundle savedState) {
        if (Build.VERSION.SDK_INT != Build.VERSION_CODES.VANILLA_ICE_CREAM
                || activity == null || !"com.instagram.android".equals(activity.getPackageName())) return;
        // Use the exact loader that created this Activity. Some apps load feature
        // classes through a runtime loader that differs from the Application loader.
        ClassLoader activityLoader = activity.getClass().getClassLoader();
        ClassLoader appClassLoader = canLoadInstagramParcelable(activityLoader)
                ? activityLoader : BActivityThread.getApplicationClassLoader();
        if (!canLoadInstagramParcelable(appClassLoader)) {
            Log.e(TAG, "Instagram app loader cannot resolve MediaCaptureConfig; guestLoader="
                    + loaderName(BActivityThread.getApplicationClassLoader()) + " activityLoader="
                    + loaderName(activityLoader));
        } else {
            Log.i(TAG, "Instagram Parcelable loader=" + loaderName(appClassLoader));
        }
        setInstagramBundleClassLoader(savedState, appClassLoader);
        Intent intent = activity.getIntent();
        if (intent != null) {
            // Keep the original, lazily parcelled Intent extras intact. Replacing
            // them with getExtras()' copy can lose the loader attached to mExtras.
            setIntentExtrasClassLoader(intent, appClassLoader);
        }
    }

    private static boolean canLoadInstagramParcelable(ClassLoader classLoader) {
        if (classLoader == null) return false;
        try {
            Class.forName("com.instagram.model.creation.MediaCaptureConfig", false, classLoader);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String loaderName(ClassLoader classLoader) {
        return classLoader == null ? "null" : classLoader.toString();
    }

    private static void setInstagramBundleClassLoader(Bundle bundle, ClassLoader classLoader) {
        if (bundle == null || classLoader == null) return;
        bundle.setClassLoader(classLoader);
    }

    private static void setIntentExtrasClassLoader(Intent intent, ClassLoader classLoader) {
        if (intent == null || classLoader == null) return;
        intent.setExtrasClassLoader(classLoader);
        // Verify/update Intent.mExtras itself. getExtras() returns a Bundle copy,
        // so it cannot verify the loader on Android 15's lazily parcelled values.
        try {
            Field extrasField = Intent.class.getDeclaredField("mExtras");
            extrasField.setAccessible(true);
            Object internalExtras = extrasField.get(intent);
            if (internalExtras instanceof Bundle) {
                Bundle bundle = (Bundle) internalExtras;
                bundle.setClassLoader(classLoader);
                Log.i(TAG, "API35 internal Intent extras loader="
                        + bundle.getClassLoader() + " intent=" + intent.getComponent()
                        + " intentId=" + System.identityHashCode(intent)
                        + " extrasId=" + System.identityHashCode(bundle));
            } else {
                Log.w(TAG, "API35 Intent has no Bundle mExtras; value=" + internalExtras);
            }
        } catch (Throwable error) {
            Log.w(TAG, "API35 could not access Intent.mExtras; public loader applied", error);
        }
    }

    private static void logInstagramIntentLoader(Activity activity, String stage) {
        if (Build.VERSION.SDK_INT != Build.VERSION_CODES.VANILLA_ICE_CREAM
                || activity == null || !"com.instagram.android".equals(activity.getPackageName())) return;
        Intent intent = activity.getIntent();
        ClassLoader activityLoader = activity.getClass().getClassLoader();
        ClassLoader parcelableLoader = canLoadInstagramParcelable(activityLoader)
                ? activityLoader : BActivityThread.getApplicationClassLoader();
        if (intent != null && parcelableLoader != null) {
            setIntentExtrasClassLoader(intent, parcelableLoader);
        }
        Bundle extras = intent == null ? null : intent.getExtras();
        Log.i(TAG, "Instagram intent loader stage=" + stage + " activity="
                + activity.getClass().getName() + " activityLoader="
                + activity.getClass().getClassLoader() + " extrasLoader="
                + (extras == null ? "<none>" : extras.getClassLoader())
                + " intentId=" + (intent == null ? "null" : System.identityHashCode(intent))
                + " extrasCopyId=" + (extras == null ? "null" : System.identityHashCode(extras)));
        try {
            Class<?> configClass = Class.forName(
                    "com.instagram.model.creation.MediaCaptureConfig", false,
                    activity.getClass().getClassLoader());
            Log.i(TAG, "Instagram MediaCaptureConfig resolves loader="
                    + configClass.getClassLoader());
        } catch (Throwable error) {
            Log.e(TAG, "Instagram MediaCaptureConfig class probe failed", error);
        }
        // checkActivity() and diagnostics may inspect extras before Instagram's
        // onCreate. Reapply on the original Intent immediately before delegation.
        if (intent != null && parcelableLoader != null) {
            setIntentExtrasClassLoader(intent, parcelableLoader);
        }
    }

    private static void rehydrateInstagramIntentForApi35(Activity activity) {
        if (Build.VERSION.SDK_INT != Build.VERSION_CODES.VANILLA_ICE_CREAM
                || activity == null || !"com.instagram.android".equals(activity.getPackageName())) return;
        Intent original = activity.getIntent();
        ClassLoader loader = activity.getClass().getClassLoader();
        if (original == null || !canLoadInstagramParcelable(loader)) return;

        Parcel parcel = Parcel.obtain();
        try {
            // AOSP API 35 Bundle lazily caches each Parcel value's class loader when
            // it first unparcels. Reassigning the outer Bundle loader later is too
            // late. Re-parcel the untouched payload to create fresh LazyValues, then
            // set the guest loader before any extra is read from the new Intent.
            original.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            Intent refreshed = Intent.CREATOR.createFromParcel(parcel);
            setIntentExtrasClassLoader(refreshed, loader);
            activity.setIntent(refreshed);
            Log.i(TAG, "API35 rehydrated activity Intent oldId="
                    + System.identityHashCode(original) + " newId="
                    + System.identityHashCode(refreshed) + " activity="
                    + activity.getClass().getName());
        } catch (Throwable error) {
            Log.e(TAG, "API35 failed to rehydrate Instagram activity Intent", error);
            // Keep the existing Activity Intent usable if rehydration cannot run.
            setIntentExtrasClassLoader(original, loader);
        } finally {
            parcel.recycle();
        }
    }

    private static boolean canLoadFacebookParcelable(ClassLoader classLoader) {
        if (classLoader == null) return false;
        try {
            Class.forName("com.facebook.quickpromotion.model.QuickPromotionDefinition",
                    false, classLoader);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void logFacebookImmersiveRoute(Activity activity, Intent intent) {
        if (activity == null || intent == null
                || !"com.facebook.katana.immersiveactivity.ImmersiveActivity".equals(
                activity.getClass().getName())) return;
        android.net.Uri data = intent.getData();
        Bundle extras = intent.getExtras();
        String extraKeys;
        try {
            extraKeys = extras == null ? "[]"
                    : new java.util.ArrayList<>(extras.keySet()).toString();
        } catch (Throwable error) {
            extraKeys = "<unavailable:" + error.getClass().getSimpleName() + ">";
        }
        Log.i(TAG, "Facebook immersive route action=" + intent.getAction()
                + " dataScheme=" + (data == null ? "<none>" : data.getScheme())
                + " dataHost=" + (data == null ? "<none>" : data.getHost())
                + " dataPath=" + (data == null ? "<none>" : data.getPath())
                + " extraKeys=" + extraKeys
                + " flags=0x" + Integer.toHexString(intent.getFlags()));
    }

    private static void prepareFacebookIntentForApi35(Activity activity) {
        if (Build.VERSION.SDK_INT != Build.VERSION_CODES.VANILLA_ICE_CREAM
                || activity == null || !"com.facebook.katana".equals(activity.getPackageName())) return;
        Intent original = activity.getIntent();
        ClassLoader activityLoader = activity.getClass().getClassLoader();
        ClassLoader appLoader = BActivityThread.getApplicationClassLoader();
        ClassLoader loader = canLoadFacebookParcelable(activityLoader) ? activityLoader
                : canLoadFacebookParcelable(appLoader) ? appLoader : activityLoader;
        if (original == null || loader == null) return;
        logFacebookImmersiveRoute(activity, original);

        Parcel parcel = Parcel.obtain();
        try {
            // API 35 may have already created lazy Intent-extra values with the
            // boot loader. Recreate the untouched Intent payload so its Parcelable
            // values are first resolved with Facebook's virtual app loader.
            original.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            Intent refreshed = Intent.CREATOR.createFromParcel(parcel);
            refreshed.setExtrasClassLoader(loader);
            activity.setIntent(refreshed);
            Log.i(TAG, "API35 Facebook intent extras loader=" + loader
                    + " parcelableResolved=" + canLoadFacebookParcelable(loader)
                    + " oldIntentId=" + System.identityHashCode(original)
                    + " newIntentId=" + System.identityHashCode(refreshed)
                    + " activity=" + activity.getClass().getName());
        } catch (Throwable error) {
            // Keep the original login flow available if rehydration itself fails.
            original.setExtrasClassLoader(loader);
            Log.e(TAG, "API35 failed to rehydrate Facebook activity Intent; applied loader"
                    + " directly activity=" + activity.getClass().getName(), error);
        } finally {
            parcel.recycle();
        }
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
        if ("com.google.android.gms".equals(BActivityThread.getAppPackageName())) {
            top.niunaijun.blackbox.fake.service.IGrammaticalInflectionManagerProxy
                    .installForContext(activity);
            top.niunaijun.blackbox.fake.service.IGrammaticalInflectionManagerProxy
                    .installForContext(activity.getApplicationContext());
        }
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

    private static void prepareOutlookAuthIntent(Activity activity) {
        if (activity == null) return;
        String expectedParcelable = outlookIntentParcelableClassName(activity.getClass().getName());
        if (expectedParcelable == null) return;
        Intent original = activity.getIntent();
        if (original == null) return;

        ClassLoader loader = activity.getClass().getClassLoader();
        if (!canLoadClass(loader, expectedParcelable)) {
            loader = BActivityThread.getApplicationClassLoader();
        }
        if (!canLoadClass(loader, expectedParcelable)) {
            Log.e(TAG, "Outlook activity loader cannot resolve " + expectedParcelable
                    + "; activity=" + activity.getClass().getName() + " activityLoader="
                    + loaderName(activity.getClass().getClassLoader())
                    + " appLoader=" + loaderName(BActivityThread.getApplicationClassLoader()));
            return;
        }

        Parcel parcel = Parcel.obtain();
        try {
            // The auth Parcelable can already be a lazy Bundle value holding the boot loader.
            // Recreate the untouched Intent payload before Outlook reads that value, then set
            // the guest loader on the fresh Bundle.
            original.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            Intent refreshed = Intent.CREATOR.createFromParcel(parcel);
            refreshed.setExtrasClassLoader(loader);
            activity.setIntent(refreshed);
            Log.i(TAG, "Rehydrated Outlook auth Intent activity=" + activity.getClass().getName()
                    + " parcelable=" + expectedParcelable + " loader=" + loaderName(loader)
                    + " oldIntentId=" + System.identityHashCode(original)
                    + " newIntentId=" + System.identityHashCode(refreshed));
        } catch (Throwable error) {
            original.setExtrasClassLoader(loader);
            Log.e(TAG, "Could not rehydrate Outlook auth Intent for "
                    + activity.getClass().getName() + "; applied guest loader", error);
        } finally {
            parcel.recycle();
        }
    }

    private static String outlookIntentParcelableClassName(String activityName) {
        if (OUTLOOK_INTERACTIVE_AUTH_ACTIVITY.equals(activityName)) {
            return OUTLOOK_AUTH_PARAMETERS_CLASS;
        }
        if (OUTLOOK_OAUTH_ACTIVITY.equals(activityName)) {
            return OUTLOOK_AUTH_HELP_CONTEXT_CLASS;
        }
        if (OUTLOOK_COMPOSE_ACTIVITY.equals(activityName)) {
            return OUTLOOK_COMPOSE_INITIAL_DATA_CLASS;
        }
        if (OUTLOOK_ONEAUTH_NAVIGATION_ACTIVITY.equals(activityName)) {
            return OUTLOOK_ONEAUTH_TRANSACTION_CLASS;
        }
        return null;
    }

    private static boolean canLoadClass(ClassLoader classLoader, String className) {
        if (classLoader == null || className == null) return false;
        try {
            Class.forName(className, false, classLoader);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void prepareGoogleSignInHubIntent(Activity activity, Bundle state) {
        if (activity == null
                || !GOOGLE_SIGN_IN_HUB_ACTIVITY.equals(activity.getClass().getName())) {
            return;
        }
        Intent original = activity.getIntent();
        if (original == null) return;

        ClassLoader activityLoader = activity.getClass().getClassLoader();
        ClassLoader threadLoader = Thread.currentThread().getContextClassLoader();
        ClassLoader appLoader = BActivityThread.getApplicationClassLoader();
        ClassLoader parcelableLoader = canLoadClass(activityLoader, GOOGLE_SIGN_IN_CONFIGURATION_CLASS)
                ? activityLoader
                : canLoadClass(threadLoader, GOOGLE_SIGN_IN_CONFIGURATION_CLASS) ? threadLoader
                : canLoadClass(appLoader, GOOGLE_SIGN_IN_CONFIGURATION_CLASS) ? appLoader : null;
        if (parcelableLoader == null) {
            Log.e(TAG, "Google SignInHubActivity loaders cannot resolve SignInConfiguration; activityLoader="
                    + loaderName(activityLoader) + " threadLoader=" + loaderName(threadLoader)
                    + " appLoader=" + loaderName(appLoader));
            return;
        }

        Parcel parcel = Parcel.obtain();
        try {
            // Play services reads SignInConfiguration during MAM onCreate. Recreate
            // the lazy extras before that read so they use the activity's guest loader.
            original.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            Intent refreshed = Intent.CREATOR.createFromParcel(parcel);
            setIntentExtrasClassLoader(refreshed, parcelableLoader);
            activity.setIntent(refreshed);
            if (state != null) state.setClassLoader(parcelableLoader);
            Log.i(TAG, "Rehydrated Google SignInHub Intent loader=" + loaderName(parcelableLoader)
                    + " oldIntentId=" + System.identityHashCode(original)
                    + " newIntentId=" + System.identityHashCode(refreshed));
        } catch (Throwable error) {
            setIntentExtrasClassLoader(original, parcelableLoader);
            if (state != null) state.setClassLoader(parcelableLoader);
            Log.e(TAG, "Could not rehydrate Google SignInHub Intent; applied guest loader", error);
        } finally {
            parcel.recycle();
        }
    }

    private static void prepareGoogleAccountActivityIntent(Activity activity, Bundle state) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                || activity == null
                || !"com.google.android.gms".equals(activity.getPackageName())
                || (!activity.getClass().getName().contains(".auth.uiflows.addaccount.")
                && !activity.getClass().getName().contains(".auth.uiflows.minutemaid."))) {
            return;
        }

        Intent original = activity.getIntent();
        if (original == null) return;
        ClassLoader activityLoader = activity.getClass().getClassLoader();
        ClassLoader appLoader = BActivityThread.getApplicationClassLoader();
        ClassLoader threadLoader = Thread.currentThread().getContextClassLoader();
        ClassLoader parcelableLoader = canLoadGoogleAddAccountController(activityLoader)
                ? activityLoader
                : canLoadGoogleAddAccountController(threadLoader) ? threadLoader
                : appLoader != null ? appLoader : activityLoader;
        if (parcelableLoader == null) return;

        Log.i(TAG, "Google account Parcelable loader activity=" + activity.getClass().getName()
                + " activityLoader=" + loaderName(activityLoader)
                + " threadLoader=" + loaderName(threadLoader)
                + " appLoader=" + loaderName(appLoader)
                + " selectedLoader=" + loaderName(parcelableLoader)
                + " resolvesController=" + canLoadGoogleAddAccountController(parcelableLoader));

        Parcel parcel = Parcel.obtain();
        try {
            // Lazily parcelled extras can retain their original loader. Rebuild the
            // Intent before Play services reads its dynamic-module Parcelable.
            original.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            Intent refreshed = Intent.CREATOR.createFromParcel(parcel);
            setIntentExtrasClassLoader(refreshed, parcelableLoader);
            activity.setIntent(refreshed);
            if (state != null) state.setClassLoader(parcelableLoader);
            Log.i(TAG, "Rehydrated Google account Intent oldId="
                    + System.identityHashCode(original) + " newId="
                    + System.identityHashCode(refreshed));
        } catch (Throwable error) {
            Log.e(TAG, "Failed to rehydrate Google account Intent", error);
            setIntentExtrasClassLoader(original, parcelableLoader);
            if (state != null) state.setClassLoader(parcelableLoader);
        } finally {
            parcel.recycle();
        }
    }

    private static boolean canLoadGoogleAddAccountController(ClassLoader classLoader) {
        if (classLoader == null) return false;
        try {
            Class.forName(GOOGLE_ADD_ACCOUNT_CONTROLLER, false, classLoader);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void prepareGmailWelcomeIntent(Activity activity, Bundle state) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM
                || activity == null
                || !"com.google.android.gm".equals(activity.getPackageName())
                || !"com.google.android.gm.welcome.SetupAddressesActivity"
                        .equals(activity.getClass().getName())) {
            return;
        }

        Intent original = activity.getIntent();
        if (original == null) return;
        ClassLoader activityLoader = activity.getClass().getClassLoader();
        ClassLoader appLoader = BActivityThread.getApplicationClassLoader();
        ClassLoader parcelableLoader = canLoadClass(activityLoader,
                "com.google.android.gm.welcome.WelcomeTourState")
                ? activityLoader
                : canLoadClass(appLoader, "com.google.android.gm.welcome.WelcomeTourState")
                        ? appLoader : activityLoader;
        if (parcelableLoader == null) return;

        Parcel parcel = Parcel.obtain();
        try {
            // Gmail's first-run flow passes WelcomeTourState in a lazy Intent extra.
            // On Android 15 it can retain the boot loader unless recreated before
            // SetupAddressesActivity inflates its fragment.
            original.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            Intent refreshed = Intent.CREATOR.createFromParcel(parcel);
            setIntentExtrasClassLoader(refreshed, parcelableLoader);
            activity.setIntent(refreshed);
            if (state != null) state.setClassLoader(parcelableLoader);
            Log.i(TAG, "Rehydrated Gmail setup Intent loader=" + loaderName(parcelableLoader)
                    + " resolvesWelcomeTourState=" + canLoadClass(parcelableLoader,
                            "com.google.android.gm.welcome.WelcomeTourState")
                    + " oldIntentId=" + System.identityHashCode(original)
                    + " newIntentId=" + System.identityHashCode(refreshed));
        } catch (Throwable error) {
            setIntentExtrasClassLoader(original, parcelableLoader);
            if (state != null) state.setClassLoader(parcelableLoader);
            Log.e(TAG, "Could not rehydrate Gmail setup Intent", error);
        } finally {
            parcel.recycle();
        }
    }

    @Override
    public Application newApplication(ClassLoader cl, String className, Context context) throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        ContextCompat.fix(context);
        Application application = instantiateWithPackageFactory(cl, className, context);
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.VANILLA_ICE_CREAM
                && context != null
                && ("com.instagram.android".equals(context.getPackageName())
                || "com.facebook.katana".equals(context.getPackageName()))) {
            boolean activated = NativeCore.activateDeferredProxyHooks();
            Log.i("ClonyCloneProxy", "event=deferred_proxy_hooks_activated result="
                    + (activated ? "success" : "failure") + " stage=after_application_attach"
                    + " package=" + context.getPackageName());
            if (!activated) {
                throw new IllegalStateException("Could not activate proxy hooks after API 35 Application attach"
                        + " for " + context.getPackageName());
            }
        }
        return application;
    }

    private Application instantiateWithPackageFactory(ClassLoader classLoader, String className,
                                                        Context context)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || context == null) {
            return super.newApplication(classLoader, className, context);
        }
        Object loadedApk = BRContextImpl.get(context).mPackageInfo();
        AppComponentFactory factory = loadedApk == null
                ? null : BRLoadedApk.get(loadedApk).getAppFactory();
        if (factory == null || factory.getClass() == AppComponentFactory.class) {
            return super.newApplication(classLoader, className, context);
        }

        Application application = factory.instantiateApplication(classLoader, className);
        if (application == null) {
            throw new InstantiationException("AppComponentFactory returned no Application for "
                    + context.getPackageName());
        }
        BRApplication.get(application).attach(context);
        APP_COMPONENT_FACTORIES.put(context.getPackageName(), factory);
        Log.i(TAG, "Initialized package AppComponentFactory package=" + context.getPackageName()
                + " factory=" + factory.getClass().getName());
        return application;
    }

    @Override
    public void callActivityOnCreate(Activity activity, Bundle icicle, PersistableBundle persistentState) {
        VirtualNewIntentDispatcher.prepareOutlookConversationLaunch(activity);
        prepareOutlookAuthIntent(activity);
        prepareGoogleSignInHubIntent(activity, icicle);
        prepareGmailWelcomeIntent(activity, icicle);
        prepareGuestClassLoader(activity, icicle);
        prepareGoogleAccountActivityIntent(activity, icicle);
        prepareFacebookIntentForApi35(activity);
        prepareInstagramActivityState(activity, icicle);
        checkActivity(activity);
        rehydrateInstagramIntentForApi35(activity);
        logInstagramIntentLoader(activity, "before-onCreate-persistable");
        super.callActivityOnCreate(activity, icicle, persistentState);
        if ("com.instagram.android".equals(activity.getPackageName())) {
            PackedLayoutResources.installForActivity(activity);
        }
        CloneStaticTextOverlay.attach(activity);
    }

    @Override
    public void callActivityOnCreate(Activity activity, Bundle icicle) {
        VirtualNewIntentDispatcher.prepareOutlookConversationLaunch(activity);
        prepareOutlookAuthIntent(activity);
        prepareGoogleSignInHubIntent(activity, icicle);
        prepareGmailWelcomeIntent(activity, icicle);
        prepareGuestClassLoader(activity, icicle);
        prepareGoogleAccountActivityIntent(activity, icicle);
        prepareFacebookIntentForApi35(activity);
        prepareInstagramActivityState(activity, icicle);
        checkActivity(activity);
        rehydrateInstagramIntentForApi35(activity);
        logInstagramIntentLoader(activity, "before-onCreate");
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
        installGoogleStatsFallback(app);
        checkHCallback();
        super.callApplicationOnCreate(app);
        PackedLayoutResources.installForApplication(app);
    }

    private static void installGoogleStatsFallback(Application app) {
        if (app == null || !"com.google.android.gms".equals(BActivityThread.getAppPackageName())) {
            return;
        }
        try {
            Object statsManager = app.getSystemService("stats");
            if (statsManager == null) {
                Log.w("GoogleStatsCompat", "StatsManager unavailable to virtual Google services");
                return;
            }
            black.android.app.StatsManagerContext statsBridge =
                    black.android.app.BRStatsManager.get(statsManager);
            if (statsBridge.mStatsManagerService() != null) return;

            Class<?> serviceInterface = Class.forName("android.os.IStatsManagerService");
            Object noOpService = Proxy.newProxyInstance(
                    serviceInterface.getClassLoader(),
                    new Class<?>[]{serviceInterface},
                    (proxy, method, args) -> {
                        Class<?> returnType = method.getReturnType();
                        if (returnType == void.class) return null;
                        if (returnType == boolean.class) return false;
                        if (returnType == byte.class) return (byte) 0;
                        if (returnType == short.class) return (short) 0;
                        if (returnType == int.class) return 0;
                        if (returnType == long.class) return 0L;
                        if (returnType == float.class) return 0f;
                        if (returnType == double.class) return 0d;
                        if (returnType == char.class) return '\0';
                        if (returnType.isArray()) {
                            return Array.newInstance(returnType.getComponentType(), 0);
                        }
                        return null;
                    });
            statsBridge._set_mStatsManagerService(noOpService);
            Log.i("GoogleStatsCompat", "Installed virtual stats fallback for Google services");
        } catch (Throwable error) {
            Log.w("GoogleStatsCompat", "Could not install virtual stats fallback", error);
        }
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
        // API 35 may route Clony's proxy stub through the cloned APK's factory.
        // Load only our own proxy stubs from Clony's loader; guest activities keep
        // the original virtual loader and factory path.
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.VANILLA_ICE_CREAM
                && className != null
                && className.startsWith("top.niunaijun.blackbox.proxy.")) {
            // getApplication() is the virtual Instagram Application after binding;
            // getContext() remains Clony's host context and owns the proxy classes.
            ClassLoader hostLoader = BlackBoxCore.getContext() == null ? null
                    : BlackBoxCore.getContext().getClassLoader();
            if (hostLoader != null) cl = hostLoader;
        }
        boolean instagramActivity = className != null
                && (className.startsWith("instagram.") || className.startsWith("com.instagram."));
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.VANILLA_ICE_CREAM
                && instagramActivity) {
            Log.i(TAG, "API35 newActivity before class=" + className + " intentId="
                    + System.identityHashCode(intent) + " intent="
                    + (intent == null ? "null" : intent.getComponent())
                    + " loader=" + loaderName(cl));
        }
        if (intent != null && (instagramActivity || "com.instagram.android".equals(
                intent.getComponent() == null ? null : intent.getComponent().getPackageName()))) {
            ClassLoader extrasLoader = canLoadInstagramParcelable(cl)
                    ? cl : BActivityThread.getApplicationClassLoader();
            setIntentExtrasClassLoader(intent, extrasLoader);
        }
        try {
            String packageName = intent == null || intent.getComponent() == null
                    ? null : intent.getComponent().getPackageName();
            AppComponentFactory packageFactory = packageName == null
                    || className == null
                    || className.startsWith("top.niunaijun.blackbox.proxy.")
                    ? null : APP_COMPONENT_FACTORIES.get(packageName);
            Activity activity = packageFactory == null
                    ? super.newActivity(cl, className, intent)
                    : packageFactory.instantiateActivity(cl, className, intent);
            if (packageFactory != null) {
                Log.i(TAG, "Using initialized package AppComponentFactory package=" + packageName
                        + " factory=" + packageFactory.getClass().getName());
            }
            if (intent != null && instagramActivity) {
                ClassLoader activityLoader = activity.getClass().getClassLoader();
                if (canLoadInstagramParcelable(activityLoader)) {
                    setIntentExtrasClassLoader(intent, activityLoader);
                }
                if (Build.VERSION.SDK_INT == Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                    Log.i(TAG, "API35 newActivity after class=" + className + " intentId="
                            + System.identityHashCode(intent) + " activityId="
                            + System.identityHashCode(activity) + " loader="
                            + loaderName(activityLoader));
                }
            }
            return activity;
        } catch (ClassNotFoundException e) {
            return mBaseInstrumentation.newActivity(cl, className, intent);
        }
    }
}
