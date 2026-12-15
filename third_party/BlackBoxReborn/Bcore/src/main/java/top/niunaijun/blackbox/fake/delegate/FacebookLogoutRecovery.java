package top.niunaijun.blackbox.fake.delegate;

import android.app.Activity;
import android.content.Intent;
import android.util.Log;

import java.lang.ref.WeakReference;

import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.utils.VirtualRuntimeTrace;

/** Completes Facebook's local logout when the server has already revoked its session token. */
final class FacebookLogoutRecovery {
    private static final String TAG = "FacebookLogoutRecovery";
    private static final String FACEBOOK_PACKAGE = "com.facebook.katana";
    private static final String NO_AUTH_ACTION = "TIGON_RESPONSE_NO_AUTH";
    private static final String LOGOUT_ACTIVITY = "com.facebook.katana.LogoutActivity";
    private static final Object LOCK = new Object();
    private static WeakReference<Activity> sScheduledActivity = new WeakReference<>(null);

    private FacebookLogoutRecovery() {
    }

    static void onBroadcast(Intent intent) {
        if (intent == null || !NO_AUTH_ACTION.equals(intent.getAction())
                || !FACEBOOK_PACKAGE.equals(BActivityThread.getAppPackageName())) {
            return;
        }

        Activity activity = VirtualRuntimeTrace.getCurrentActivity();
        if (activity == null || !LOGOUT_ACTIVITY.equals(activity.getClass().getName())
                || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }

        synchronized (LOCK) {
            if (sScheduledActivity.get() == activity) return;
            sScheduledActivity = new WeakReference<>(activity);
        }

        Log.w(TAG, "Invalid Facebook session reported during LogoutActivity; completing local logout"
                + " for clone userId=" + BActivityThread.getUserId());
        activity.runOnUiThread(() -> returnToFacebookLogin(activity));
    }

    private static void returnToFacebookLogin(Activity logoutActivity) {
        if (logoutActivity.isFinishing() || logoutActivity.isDestroyed()) return;
        try {
            Intent launchIntent = logoutActivity.getPackageManager()
                    .getLaunchIntentForPackage(FACEBOOK_PACKAGE);
            if (launchIntent == null) {
                Log.e(TAG, "Facebook launcher activity unavailable; finishing LogoutActivity");
                logoutActivity.finish();
                return;
            }
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            logoutActivity.startActivity(launchIntent);
            logoutActivity.finish();
            Log.i(TAG, "Returned Facebook clone to its login entry after invalid-session logout");
        } catch (Throwable error) {
            Log.e(TAG, "Could not return Facebook clone to login after invalid-session logout", error);
            logoutActivity.finish();
        }
    }
}
