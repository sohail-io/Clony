package top.niunaijun.blackbox.fake.delegate;

import android.accounts.Account;
import android.app.Activity;
import android.app.Application;
import android.app.AppComponentFactory;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.content.pm.ActivityInfo;
import android.os.Bundle;
import android.os.Build;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.PersistableBundle;
import android.view.View;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Constructor;
import java.lang.reflect.Proxy;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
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
import top.niunaijun.blackbox.fake.frameworks.BAccountManager;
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
import top.niunaijun.blackbox.utils.compat.GoogleStatsCompat;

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
    private static final String GMAIL_MAIL_ACTIVITY =
            "com.google.android.gm.ui.MailActivityGmail";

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
            boolean hasPendingChanges = refreshed.hasExtra("pending-changes");
            boolean hasTourState = refreshed.hasExtra("tour-state");
            int tourAccountCount = getGmailWelcomeAccountCount(refreshed);
            Account[] storedGoogleAccounts = BAccountManager.get().getAccountsAsUser("com.google");
            boolean hasStoredGoogleAccount = storedGoogleAccounts != null
                    && storedGoogleAccounts.length > 0;
            if (shouldReloadEmptyGmailWelcomeState(hasPendingChanges, hasTourState,
                    tourAccountCount, hasStoredGoogleAccount)) {
                // Gmail's cache provider can still be empty when the add-account flow returns,
                // even though the virtual AccountManager has committed the Google account.
                // Build the small welcome snapshot directly so the setup adapter can render
                // the committed account and let its normal completion path open the inbox.
                Parcelable recoveredState = buildGmailWelcomeState(parcelableLoader,
                        storedGoogleAccounts, getGmailWelcomeStateFlag(refreshed, parcelableLoader));
                if (recoveredState != null) {
                    refreshed.putExtra("tour-state", recoveredState);
                    int recoveredCount = getGmailWelcomeAccountCount(refreshed);
                    Log.i(TAG, "Recovered Gmail setup snapshot accounts=" + recoveredCount
                            + " stored=" + storedGoogleAccounts.length);
                } else {
                    refreshed.removeExtra("tour-state");
                    Log.w(TAG, "Could not build Gmail setup snapshot; requesting cache reload");
                }
                if (state != null) {
                    state.remove("pending-changes");
                    state.remove("android:fragments");
                    state.remove("android:support:fragments");
                }
                Log.i(TAG, "Reloading empty Gmail setup state because an account is available"
                        + " savedActivityState=" + (state != null));
            }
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

    private static Parcelable buildGmailWelcomeState(ClassLoader classLoader, Account[] accounts,
                                                       boolean keepWelcomeFlag) {
        if (classLoader == null || accounts == null || accounts.length == 0) return null;
        try {
            Class<?> stateClass = Class.forName(
                    "com.google.android.gm.welcome.WelcomeTourState", true, classLoader);
            Class<?> accountStateClass = Class.forName(
                    "com.google.android.gm.welcome.WelcomeTourState$AccountState", true,
                    classLoader);
            ArrayList<Object> entries = new ArrayList<>();
            // Gmail can return an empty account-cache snapshot while its provider loader is
            // still refreshing. Keep the committed virtual accounts in the welcome state.
            for (Account account : accounts) {
                entries.add(buildGmailWelcomeAccountState(classLoader, account));
            }

            Object accountStates = Array.newInstance(accountStateClass, entries.size());
            for (int index = 0; index < entries.size(); index++) {
                Array.set(accountStates, index, entries.get(index));
            }

            Constructor<?> stateConstructor = stateClass.getDeclaredConstructor(
                    boolean.class, accountStates.getClass());
            stateConstructor.setAccessible(true);
            Log.i(TAG, "Built Gmail setup snapshot accountCount=" + entries.size());
            return (Parcelable) stateConstructor.newInstance(keepWelcomeFlag, accountStates);
        } catch (Throwable error) {
            Log.e(TAG, "Could not create Gmail setup snapshot from saved accounts", error);
            return null;
        }
    }

    private static Object buildGmailWelcomeAccountState(ClassLoader classLoader, Account account)
            throws Exception {
        Class<?> accountStateClass = Class.forName(
                "com.google.android.gm.welcome.WelcomeTourState$AccountState", true,
                classLoader);
        Constructor<?> constructor = accountStateClass.getDeclaredConstructor(
                String.class, Account.class, String.class, int.class, int.class);
        constructor.setAccessible(true);
        String label = account.name;
        String storedLabel = BAccountManager.get().getUserData(account, "displayName");
        if (storedLabel != null && !storedLabel.trim().isEmpty()) label = storedLabel;
        return constructor.newInstance(account.name, account, label, 0, -1);
    }

    private static boolean getGmailWelcomeStateFlag(Intent intent, ClassLoader classLoader) {
        if (intent == null || !intent.hasExtra("tour-state")) return false;
        try {
            setIntentExtrasClassLoader(intent, classLoader);
            Object tourState = intent.getParcelableExtra("tour-state");
            if (tourState == null) return false;
            Field welcomeFlag = tourState.getClass().getDeclaredField("a");
            welcomeFlag.setAccessible(true);
            return welcomeFlag.getBoolean(tourState);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean shouldReloadEmptyGmailWelcomeState(boolean hasPendingChanges,
                                                              boolean hasTourState,
                                                              int tourAccountCount,
                                                              boolean hasStoredGoogleAccount) {
        return !hasPendingChanges && hasTourState && tourAccountCount == 0
                && hasStoredGoogleAccount;
    }

    private static int getGmailWelcomeAccountCount(Intent intent) {
        if (intent == null || !intent.hasExtra("tour-state")) return -1;
        try {
            Object tourState = intent.getParcelableExtra("tour-state");
            if (tourState == null) return -1;
            Field accountStates = tourState.getClass().getDeclaredField("b");
            accountStates.setAccessible(true);
            Object value = accountStates.get(tourState);
            if (value instanceof Collection) return ((Collection<?>) value).size();
            if (value != null && value.getClass().isArray()) return Array.getLength(value);
        } catch (Throwable ignored) {
            // Leave the supplied snapshot untouched when its implementation is unavailable.
        }
        return -1;
    }

    public static boolean shouldRestoreGmailSetupAccounts(int visibleAccountCount,
                                                           int storedAccountCount) {
        return visibleAccountCount == 0 && storedAccountCount > 0;
    }

    private static void preserveGmailSetupAccounts(Activity activity) {
        if (activity == null || !"com.google.android.gm".equals(activity.getPackageName())
                || !"com.google.android.gm.welcome.SetupAddressesActivity"
                        .equals(activity.getClass().getName())) {
            return;
        }
        Intent intent = activity.getIntent();
        ClassLoader classLoader = activity.getClass().getClassLoader();
        if (intent == null || classLoader == null || !intent.hasExtra("tour-state")) return;

        try {
            setIntentExtrasClassLoader(intent, classLoader);
            android.app.FragmentManager fragmentManager = activity.getFragmentManager();
            fragmentManager.executePendingTransactions();
            for (android.app.Fragment fragment : fragmentManager.getFragments()) {
                if (!"com.google.android.gm.welcome.SetupAddressesFragment"
                        .equals(fragment.getClass().getName())) continue;

                Field adapterField = findField(fragment.getClass(), "a");
                Object adapter = adapterField.get(fragment);
                if (adapter == null) return;
                Field itemsField = findField(adapter.getClass(), "c");
                java.lang.reflect.Method getCount = adapter.getClass().getMethod("getCount");
                java.lang.reflect.Method notifyDataSetChanged = adapter.getClass()
                        .getMethod("notifyDataSetChanged");
                java.lang.reflect.Method registerObserver = adapter.getClass()
                        .getMethod("registerDataSetObserver", android.database.DataSetObserver.class);
                android.database.DataSetObserver observer = new android.database.DataSetObserver() {
                    private boolean restoring;

                    @Override
                    public void onChanged() {
                        if (restoring) return;
                        try {
                            int visibleCount = ((Number) getCount.invoke(adapter)).intValue();
                            Account[] storedAccounts = BAccountManager.get()
                                    .getAccountsAsUser("com.google");
                            int storedCount = storedAccounts == null ? 0 : storedAccounts.length;
                            if (!shouldRestoreGmailSetupAccounts(visibleCount,
                                    storedCount)) return;
                            ArrayList<Object> currentAccounts = new ArrayList<>();
                            for (Account account : storedAccounts) {
                                if (account != null && "com.google".equals(account.type)) {
                                    currentAccounts.add(buildGmailWelcomeAccountState(
                                            classLoader, account));
                                }
                            }
                            if (currentAccounts.isEmpty()) return;
                            Object itemsValue = itemsField.get(adapter);
                            if (!(itemsValue instanceof List)) return;
                            restoring = true;
                            ((List<Object>) itemsValue).addAll(currentAccounts);
                            notifyDataSetChanged.invoke(adapter);
                            Log.i(TAG, "Restored Gmail setup rows after empty account refresh count="
                                    + currentAccounts.size());
                        } catch (Throwable error) {
                            Log.w(TAG, "Could not restore saved Gmail setup rows", error);
                        } finally {
                            restoring = false;
                        }
                    }
                };
                registerObserver.invoke(adapter, observer);
                observer.onChanged();
                Log.i(TAG, "Watching Gmail setup account list for saved virtual accounts");
                return;
            }
        } catch (Throwable error) {
            Log.w(TAG, "Could not attach Gmail setup account recovery", error);
        }
    }

    /**
     * Gmail's account picker can refresh to an empty list in a cloned process even after
     * AccountManager and Gmail's cached account provider have recovered the virtual account.
     * MailActivityGmail only creates its inbox controller for the provider URI saved as
     * MailAppProvider.lastViewedAccount, so seed that value from the validated cache before
     * Gmail's own onResume reads it.
     */
    private static void ensureGmailInboxAccount(Activity activity) {
        if (activity == null || !"com.google.android.gm".equals(activity.getPackageName())
                || !GMAIL_MAIL_ACTIVITY.equals(activity.getClass().getName())) {
            return;
        }
        try {
            Log.i(TAG, "Starting Gmail inbox account recovery");
            ClassLoader classLoader = activity.getClass().getClassLoader();
            if (classLoader == null) return;

            Class<?> accountUtils = loadGmailRuntimeClass(classLoader, "iwj");
            java.lang.reflect.Method getAccountCacheUri = accountUtils.getDeclaredMethod("c");
            getAccountCacheUri.setAccessible(true);
            Uri accountCacheUri = (Uri) getAccountCacheUri.invoke(null);
            if (accountCacheUri == null) return;

            ArrayList<Uri> cachedAccountUris = new ArrayList<>();
            Uri firstGoogleAccountUri = null;
            Uri matchedGoogleAccountUri = null;
            Account[] virtualAccounts = BAccountManager.get().getAccountsAsUser("com.google");
            int accountCacheRowCount = 0;
            try (Cursor cursor = activity.getContentResolver().query(accountCacheUri,
                    new String[]{"accountUri", "accountManagerName", "type"},
                    null, null, null)) {
                if (cursor == null) return;
                int accountUriColumn = cursor.getColumnIndex("accountUri");
                int accountNameColumn = cursor.getColumnIndex("accountManagerName");
                int typeColumn = cursor.getColumnIndex("type");
                if (accountUriColumn < 0 || accountNameColumn < 0 || typeColumn < 0) return;

                while (cursor.moveToNext()) {
                    accountCacheRowCount++;
                    String accountUriValue = cursor.getString(accountUriColumn);
                    if (accountUriValue == null) continue;
                    Uri accountUri = Uri.parse(accountUriValue);
                    cachedAccountUris.add(accountUri);

                    if (!"com.google".equals(cursor.getString(typeColumn))) continue;
                    if (firstGoogleAccountUri == null) firstGoogleAccountUri = accountUri;

                    String accountManagerName = cursor.getString(accountNameColumn);
                    if (matchedGoogleAccountUri == null && accountManagerName != null
                            && virtualAccounts != null) {
                        for (Account virtualAccount : virtualAccounts) {
                            if (virtualAccount != null
                                    && accountManagerName.equals(virtualAccount.name)) {
                                matchedGoogleAccountUri = accountUri;
                                break;
                            }
                        }
                    }
                }
            }
            Log.i(TAG, "Gmail account cache rows=" + accountCacheRowCount
                    + " virtual_google_accounts="
                    + (virtualAccounts == null ? 0 : virtualAccounts.length));

            Class<?> mailAppProviderClass = loadGmailRuntimeClass(classLoader, "kee");
            Field providerField = mailAppProviderClass.getDeclaredField("c");
            providerField.setAccessible(true);
            Object provider = providerField.get(null);
            if (provider == null) {
                Log.i(TAG, "Gmail account provider is not initialized yet");
                return;
            }

            Object loadedGoogleAccount = null;
            boolean seededGoogleAccount = false;
            if (firstGoogleAccountUri == null) {
                loadedGoogleAccount = buildGmailAccountFromVirtualAccount(
                        classLoader, virtualAccounts);
                if (loadedGoogleAccount != null) {
                    Field accountUriField = findField(loadedGoogleAccount.getClass(), "l");
                    Uri accountUri = (Uri) accountUriField.get(loadedGoogleAccount);
                    if (accountUri != null) {
                        Class<?> accountCacheEntryClass = loadGmailRuntimeClass(classLoader, "mkp");
                        Object accountCacheEntry = accountCacheEntryClass
                                .getDeclaredConstructor().newInstance();
                        findField(accountCacheEntryClass, "a").set(accountCacheEntry,
                                loadedGoogleAccount);
                        java.lang.reflect.Method addAccount = mailAppProviderClass
                                .getDeclaredMethod("r", Uri.class, accountCacheEntryClass);
                        addAccount.setAccessible(true);
                        addAccount.invoke(provider, accountUri, accountCacheEntry);
                        cachedAccountUris.add(accountUri);
                        firstGoogleAccountUri = accountUri;
                        matchedGoogleAccountUri = accountUri;
                        seededGoogleAccount = true;
                        Log.i(TAG, "Seeded Gmail account cache from a virtual Google account");
                    }
                }
            }
            Log.i(TAG, "Gmail account row available="
                    + (firstGoogleAccountUri != null));

            java.lang.reflect.Method getLastViewedAccount = mailAppProviderClass
                    .getDeclaredMethod("h");
            getLastViewedAccount.setAccessible(true);
            Uri lastViewedAccountUri = (Uri) getLastViewedAccount.invoke(provider);
            if (!seededGoogleAccount && lastViewedAccountUri != null
                    && cachedAccountUris.contains(lastViewedAccountUri)) {
                return;
            }

            Uri selectedAccountUri = matchedGoogleAccountUri != null
                    ? matchedGoogleAccountUri : firstGoogleAccountUri;
            if (selectedAccountUri == null) {
                Log.i(TAG, "No Gmail account provider row was available for inbox selection");
                return;
            }

            java.lang.reflect.Method setLastViewedAccount = mailAppProviderClass
                    .getDeclaredMethod("p", Uri.class);
            setLastViewedAccount.setAccessible(true);
            setLastViewedAccount.invoke(provider, selectedAccountUri);
            java.lang.reflect.Method notifyAccountChange = mailAppProviderClass
                    .getDeclaredMethod("l");
            notifyAccountChange.setAccessible(true);
            notifyAccountChange.invoke(null);
            Log.i(TAG, "Selected a cached Google account for the Gmail inbox");
        } catch (Throwable error) {
            Log.w(TAG, "Could not select the cached Gmail inbox account", error);
        }
    }

    public static Object buildGmailAccountFromVirtualAccount(ClassLoader classLoader,
                                                              Account[] virtualAccounts)
            throws Exception {
        if (virtualAccounts == null || virtualAccounts.length == 0) return null;

        Class<?> accountUriFactoryClass = loadGmailRuntimeClass(classLoader, "tjf");
        java.lang.reflect.Method getSapiAccountUri = accountUriFactoryClass
                .getDeclaredMethod("a", Account.class);
        getSapiAccountUri.setAccessible(true);

        Class<?> accountUriBuilderClass = loadGmailRuntimeClass(classLoader, "kxd");
        java.lang.reflect.Method buildAccountPath = accountUriBuilderClass
                .getDeclaredMethod("d", Account.class, String[].class);
        buildAccountPath.setAccessible(true);
        java.lang.reflect.Method buildRecentLabelsUri = accountUriBuilderClass
                .getDeclaredMethod("c", Account.class);
        buildRecentLabelsUri.setAccessible(true);

        Class<?> gmailAccountClass = Class.forName(
                "com.android.mail.providers.Account", true, classLoader);
        Constructor<?> accountConstructor = gmailAccountClass.getDeclaredConstructor(
                org.json.JSONObject.class);
        accountConstructor.setAccessible(true);

        for (Account virtualAccount : virtualAccounts) {
            if (virtualAccount == null || !"com.google".equals(virtualAccount.type)) continue;
            Uri sapiAccountUri = (Uri) getSapiAccountUri.invoke(null, virtualAccount);
            if (sapiAccountUri == null) continue;

            Uri folderListUri = (Uri) buildAccountPath.invoke(null, virtualAccount,
                    new String[]{"labels"});
            Uri recentFolderListUri = (Uri) buildRecentLabelsUri.invoke(null, virtualAccount);
            org.json.JSONObject values = new org.json.JSONObject();
            values.put("name", virtualAccount.name);
            values.put("type", virtualAccount.type);
            values.put("senderName", BAccountManager.get().getUserData(
                    virtualAccount, "displayName"));
            values.put("accountManagerName", virtualAccount.name);
            values.put("accountId", virtualAccount.name);
            values.put("providerVersion", 5);
            values.put("accountUri", sapiAccountUri.toString());
            values.put("capabilities", 0L);
            values.put("folderListUri", folderListUri.toString());
            values.put("fullFolderListUri", folderListUri.toString());
            values.put("allFolderListUri", folderListUri.toString());
            values.put("searchUri", ((Uri) buildAccountPath.invoke(null, virtualAccount,
                    new String[]{"searchConversations"})).toString());
            values.put("accountFromAddresses", virtualAccount.name);
            values.put("recentFolderListUri", recentFolderListUri.toString());
            values.put("defaultRecentFolderListUri", recentFolderListUri.toString());
            values.put("syncStatus", 0);
            values.put("mimeType", "");
            values.put("enableMessageTransforms", 0);
            values.put("syncAuthority", "com.google.android.gm");
            values.put("settingsFragmentClass", "");
            values.put("securityHold", 0);
            values.put("drawerAddress", virtualAccount.name);
            return accountConstructor.newInstance(values);
        }
        return null;
    }

    private static Class<?> loadGmailRuntimeClass(ClassLoader classLoader, String className)
            throws ClassNotFoundException {
        try {
            return Class.forName(className, true, classLoader);
        } catch (ClassNotFoundException ignored) {
            return Class.forName("defpackage." + className, true, classLoader);
        }
    }

    private static Field findField(Class<?> owner, String fieldName) throws NoSuchFieldException {
        Class<?> current = owner;
        while (current != null) {
            try {
                Field field = current.getDeclaredField(fieldName);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            }
        }
        throw new NoSuchFieldException(fieldName);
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
        preserveGmailSetupAccounts(activity);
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
        preserveGmailSetupAccounts(activity);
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
        GoogleStatsCompat.install(app);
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

    @Override
    public void callActivityOnResume(Activity activity) {
        ensureGmailInboxAccount(activity);
        super.callActivityOnResume(activity);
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
