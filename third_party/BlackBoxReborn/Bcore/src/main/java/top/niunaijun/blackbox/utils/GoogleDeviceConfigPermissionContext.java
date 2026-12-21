package top.niunaijun.blackbox.utils;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.PackageManager;
import android.os.Build;

import java.lang.reflect.Field;

/** Grants Google's Android 14 DeviceConfig read through the virtual app context. */
public final class GoogleDeviceConfigPermissionContext extends ContextWrapper {
    private static final String TAG = "GoogleDeviceConfigPermission";
    private static final String READ_DEVICE_CONFIG = "android.permission.READ_DEVICE_CONFIG";
    private final String packageName;

    private GoogleDeviceConfigPermissionContext(Context base, String packageName) {
        super(base);
        this.packageName = packageName;
    }

    public static void install(Application application, String packageName) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                || application == null
                || !("com.google.android.gsf".equals(packageName)
                || "com.google.android.gms".equals(packageName))) {
            return;
        }
        try {
            Context base = application.getBaseContext();
            if (base == null || base instanceof GoogleDeviceConfigPermissionContext) {
                return;
            }
            Field baseField = ContextWrapper.class.getDeclaredField("mBase");
            baseField.setAccessible(true);
            baseField.set(application, new GoogleDeviceConfigPermissionContext(base, packageName));
            Slog.d(TAG, "Installed DeviceConfig permission context package=" + packageName);
        } catch (Throwable error) {
            Slog.w(TAG, "Could not install DeviceConfig permission context package=" + packageName,
                    error);
        }
    }

    private boolean grantsDeviceConfig(String permission) {
        return READ_DEVICE_CONFIG.equals(permission)
                && ("com.google.android.gsf".equals(packageName)
                || "com.google.android.gms".equals(packageName));
    }

    @Override
    public int checkCallingOrSelfPermission(String permission) {
        if (grantsDeviceConfig(permission)) {
            return PackageManager.PERMISSION_GRANTED;
        }
        return super.checkCallingOrSelfPermission(permission);
    }

    @Override
    public int checkCallingPermission(String permission) {
        return grantsDeviceConfig(permission)
                ? PackageManager.PERMISSION_GRANTED
                : super.checkCallingPermission(permission);
    }

    @Override
    public int checkSelfPermission(String permission) {
        return grantsDeviceConfig(permission)
                ? PackageManager.PERMISSION_GRANTED
                : super.checkSelfPermission(permission);
    }

    @Override
    public int checkPermission(String permission, int pid, int uid) {
        return grantsDeviceConfig(permission)
                ? PackageManager.PERMISSION_GRANTED
                : super.checkPermission(permission, pid, uid);
    }
}
