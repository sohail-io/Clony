package top.niunaijun.blackbox.utils;

import android.content.pm.PackageInfo;
import android.os.Build;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;

/** Runtime permissions backed by the real host UID, never by a synthetic grant. */
public final class HostRuntimePermissions {
    private HostRuntimePermissions() { }

    public static boolean isCaptureOrMediaPermission(String permission) {
        if (permission == null) return false;
        switch (permission) {
            case "android.permission.CAMERA":
            case "android.permission.RECORD_AUDIO":
            case "android.permission.READ_EXTERNAL_STORAGE":
            case "android.permission.WRITE_EXTERNAL_STORAGE":
            case "android.permission.READ_MEDIA_IMAGES":
            case "android.permission.READ_MEDIA_VIDEO":
            case "android.permission.READ_MEDIA_AUDIO":
            case "android.permission.READ_MEDIA_VISUAL_USER_SELECTED":
            case "android.permission.ACCESS_MEDIA_LOCATION":
                return true;
            default:
                return false;
        }
    }

    public static boolean isSmsPermission(String permission) {
        return "android.permission.READ_SMS".equals(permission)
                || "android.permission.RECEIVE_SMS".equals(permission)
                || "android.permission.SEND_SMS".equals(permission);
    }

    public static boolean isHostRuntimePermission(String permission) {
        return isCaptureOrMediaPermission(permission) || isSmsPermission(permission);
    }

    /** SMS access is exposed only when the running guest declared that permission. */
    public static boolean isSmsPermissionRequestedByCurrentClone(String permission) {
        if (!isSmsPermission(permission)) return true;
        String packageName = BActivityThread.getAppPackageName();
        if (packageName == null) return false;
        PackageInfo packageInfo = BActivityThread.getBoundPackageInfo(packageName);
        if (packageInfo == null || packageInfo.requestedPermissions == null) return false;
        for (String requestedPermission : packageInfo.requestedPermissions) {
            if (permission.equals(requestedPermission)) return true;
        }
        return false;
    }

    public static boolean hasUnrequestedSmsPermission(Object[] args) {
        if (args == null) return false;
        for (Object arg : args) {
            if (arg instanceof String && isSmsPermission((String) arg)
                    && !isSmsPermissionRequestedByCurrentClone((String) arg)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Newer cloned apps can check granular media permissions that the host
     * cannot request because Clony intentionally targets API 28. On Android
     * 13+, map those checks to the legacy permission that Clony requests from
     * the user. This keeps the result tied to the user's real host grant.
     */
    public static String getHostPermission(String permission) {
        if (permission == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return permission;
        }
        if (BlackBoxCore.getContext().getApplicationInfo().targetSdkVersion
                >= Build.VERSION_CODES.TIRAMISU) {
            return permission;
        }
        switch (permission) {
            case "android.permission.READ_MEDIA_IMAGES":
            case "android.permission.READ_MEDIA_VIDEO":
            case "android.permission.READ_MEDIA_VISUAL_USER_SELECTED":
                return "android.permission.READ_EXTERNAL_STORAGE";
            default:
                return permission;
        }
    }

    public static boolean rewriteCurrentClonePackage(Object[] args) {
        return rewritePackage(args, BActivityThread.getAppPackageName(), BlackBoxCore.getHostPkg());
    }

    /** Does not call PackageManager: this is also used from PackageManager's own hooks. */
    public static boolean rewritePackage(Object[] args, String virtualPackage, String hostPackage) {
        if (args == null || virtualPackage == null || hostPackage == null
                || virtualPackage.equals(hostPackage)) return false;
        for (int i = 0; i < args.length; i++) {
            if (virtualPackage.equals(args[i])) {
                args[i] = hostPackage;
                return true;
            }
        }
        return false;
    }
}
