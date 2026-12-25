package top.niunaijun.blackbox.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.FragmentController;
import android.content.Intent;
import android.os.Bundle;
import android.os.Parcel;
import android.util.Log;
import top.niunaijun.blackbox.utils.FrameworkServiceCache;
import java.util.ArrayList;
import java.lang.reflect.Method;

/** Deliver a reused activity's intent without hidden ActivityThread entry points. */
public final class VirtualNewIntentDispatcher {
    private static final String TAG = "VirtualNewIntentDispatcher";

    private VirtualNewIntentDispatcher() { }

    public static void deliver(Activity activity, Intent intent, Instrumentation instrumentation) {
        if (activity == null || intent == null || instrumentation == null) {
            throw new IllegalArgumentException("New-intent delivery requires an activity, intent and instrumentation");
        }
        Intent delivered = new Intent(intent);
        ClassLoader guestLoader = activity.getClass().getClassLoader();
        delivered.setExtrasClassLoader(guestLoader);
        boolean outlookActivity = "com.microsoft.office.outlook".equals(activity.getPackageName());
        if (outlookActivity) {
            delivered = rehydrateIntent(delivered, guestLoader);
            // Outlook's reused CentralActivity reads the latest launch data through
            // getIntent() while routing message opens. ActivityThread leaves the
            // previous launch intent in place unless the app calls setIntent itself.
            activity.setIntent(delivered);
        }
        try {
            // Match ActivityThread's delivery ordering. Platform fragments must
            // accept transactions again before the guest's onNewIntent runs.
            FragmentController fragments = (FragmentController) FrameworkServiceCache.get(
                    activity, "android.app.FragmentController");
            fragments.noteStateNotSaved();
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Cannot prepare activity for new intent", error);
        }
        prepareSupportFragmentsForNewIntent(activity);
        // The public API also dispatches ComponentCaller-aware onNewIntent on
        // current Android. It does not require a hidden ReferrerIntent constructor.
        instrumentation.callActivityOnNewIntent(activity, delivered);
    }

    public static void prepareOutlookConversationLaunch(Activity activity) {
        if (activity == null || !"com.microsoft.office.outlook".equals(activity.getPackageName())) {
            return;
        }
        Intent launch = activity.getIntent();
        if (launch == null || !"com.microsoft.office.outlook.action.OPEN_CONVERSATION".equals(
                launch.getAction())) {
            return;
        }
        activity.setIntent(rehydrateIntent(new Intent(launch), activity.getClassLoader()));
    }

    private static void prepareSupportFragmentsForNewIntent(Activity activity) {
        try {
            Method getter = activity.getClass().getMethod("getSupportFragmentManager");
            Object manager = getter.invoke(activity);
            Method isStateSaved = manager.getClass().getMethod("isStateSaved");
            if (!Boolean.TRUE.equals(isStateSaved.invoke(manager))) return;

            Class<?> managerType = manager.getClass();
            while (managerType != null) {
                try {
                    Method noteStateNotSaved = managerType.getDeclaredMethod("noteStateNotSaved");
                    noteStateNotSaved.setAccessible(true);
                    noteStateNotSaved.invoke(manager);
                    Log.i(TAG, "Cleared saved AndroidX fragment state before reused activity intent");
                    return;
                } catch (NoSuchMethodException ignored) {
                    managerType = managerType.getSuperclass();
                }
            }
        } catch (NoSuchMethodException ignored) {
            // The activity does not use AndroidX fragments.
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w(TAG, "Could not prepare AndroidX fragments for reused activity intent",
                    error);
        }
    }

    private static Intent rehydrateIntent(Intent intent, ClassLoader guestLoader) {
        Parcel parcel = Parcel.obtain();
        try {
            // On Android 15, Bundle values can cache the boot class loader before
            // setExtrasClassLoader is applied. A parcel round trip creates fresh
            // lazy values that use Outlook's loader when the activity reads them.
            intent.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            Intent refreshed = Intent.CREATOR.createFromParcel(parcel);
            refreshed.setExtrasClassLoader(guestLoader);
            prepareNestedBundleLoaders(refreshed.getExtras(), guestLoader, 0);
            return refreshed;
        } catch (Throwable ignored) {
            intent.setExtrasClassLoader(guestLoader);
            return intent;
        } finally {
            parcel.recycle();
        }
    }

    private static void prepareNestedBundleLoaders(Bundle bundle, ClassLoader guestLoader, int depth) {
        if (bundle == null || depth > 8) return;
        bundle.setClassLoader(guestLoader);
        for (String key : new ArrayList<>(bundle.keySet())) {
            try {
                Object value = bundle.get(key);
                if (value instanceof Bundle) {
                    prepareNestedBundleLoaders((Bundle) value, guestLoader, depth + 1);
                } else if (value instanceof Intent) {
                    Intent nestedIntent = (Intent) value;
                    nestedIntent.setExtrasClassLoader(guestLoader);
                    prepareNestedBundleLoaders(nestedIntent.getExtras(), guestLoader, depth + 1);
                } else if (value instanceof ArrayList<?>) {
                    for (Object item : (ArrayList<?>) value) {
                        if (item instanceof Bundle) {
                            prepareNestedBundleLoaders((Bundle) item, guestLoader, depth + 1);
                        } else if (item instanceof Intent) {
                            Intent nestedIntent = (Intent) item;
                            nestedIntent.setExtrasClassLoader(guestLoader);
                            prepareNestedBundleLoaders(nestedIntent.getExtras(), guestLoader, depth + 1);
                        }
                    }
                }
            } catch (Throwable error) {
                Log.w(TAG, "Could not prepare nested Outlook intent extra loader for key=" + key
                        + " error=" + error.getClass().getSimpleName());
            }
        }
    }
}
