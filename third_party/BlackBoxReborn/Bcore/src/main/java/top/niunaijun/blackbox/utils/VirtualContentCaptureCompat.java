package top.niunaijun.blackbox.utils;

import android.app.Activity;
import android.os.Build;
import android.util.Log;
import android.view.View;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Prevents host-UID virtual apps from sending guest package names to ContentCapture. */
public final class VirtualContentCaptureCompat {
    private static final String TAG = "VirtualContentCapture";

    private VirtualContentCaptureCompat() {
    }

    public static void disableForVirtualActivity(Activity activity, int userId) {
        if (activity == null || Build.VERSION.SDK_INT < 29) return;

        String packageName = activity.getPackageName();
        try {
            View decor = activity.getWindow().getDecorView();
            Field importanceField = View.class.getField("IMPORTANT_FOR_CONTENT_CAPTURE_NO");
            Method setImportance = View.class.getMethod(
                    "setImportantForContentCapture", int.class);
            setImportance.invoke(decor, importanceField.getInt(null));

            // This switch was added after the per-view ContentCapture API. Keep both
            // guards so older Android releases never resolve the newer method.
            if (Build.VERSION.SDK_INT >= 34) {
                Object manager = activity.getSystemService("content_capture");
                if (manager != null) {
                    manager.getClass()
                            .getMethod("setContentCaptureEnabled", boolean.class)
                            .invoke(manager, false);
                }
            }
            Log.d(TAG, "disabled guest content capture package=" + packageName
                    + " userId=" + userId + " sdk=" + Build.VERSION.SDK_INT);
        } catch (Throwable error) {
            Log.w(TAG, "could not disable guest content capture package=" + packageName
                    + " userId=" + userId + " error=" + error.getClass().getSimpleName());
        }
    }
}
