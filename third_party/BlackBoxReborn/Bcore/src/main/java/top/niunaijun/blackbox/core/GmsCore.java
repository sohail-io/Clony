package top.niunaijun.blackbox.core;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import java.util.HashSet;
import java.util.Set;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.entity.pm.InstallResult;
import top.niunaijun.blackbox.utils.Slog;


public class GmsCore {
    private static final String TAG = "GmsCore";

    private static final HashSet<String> GOOGLE_APP = new HashSet<>();
    private static final HashSet<String> GOOGLE_SERVICE = new HashSet<>();
    public static final String GMS_PKG = "com.google.android.gms";
    public static final String GSF_PKG = "com.google.android.gsf";
    public static final String VENDING_PKG = "com.android.vending";
    /** Virtual user whose Google services state survives individual clone deletion. */
    public static final int GOOGLE_RUNTIME_USER_ID = 1;

    static {
        GOOGLE_APP.add(VENDING_PKG);
        GOOGLE_APP.add("com.google.android.play.games");
        GOOGLE_APP.add("com.google.android.wearable.app");
        GOOGLE_APP.add("com.google.android.wearable.app.cn");

        
        GOOGLE_SERVICE.add(GMS_PKG);
        GOOGLE_SERVICE.add(GSF_PKG);
        GOOGLE_SERVICE.add("com.google.android.gsf.login");
        GOOGLE_SERVICE.add("com.google.android.backuptransport");
        GOOGLE_SERVICE.add("com.google.android.backup");
        GOOGLE_SERVICE.add("com.google.android.configupdater");
        GOOGLE_SERVICE.add("com.google.android.syncadapters.contacts");
        GOOGLE_SERVICE.add("com.google.android.feedback");
        GOOGLE_SERVICE.add("com.google.android.onetimeinitializer");
        GOOGLE_SERVICE.add("com.google.android.partnersetup");
        GOOGLE_SERVICE.add("com.google.android.setupwizard");
        GOOGLE_SERVICE.add("com.google.android.syncadapters.calendar");
    }

    public static boolean isGoogleService(String packageName) {
        return GOOGLE_SERVICE.contains(packageName);
    }

    public static boolean usesSharedRuntimeData(String packageName) {
        return GMS_PKG.equals(packageName) || GSF_PKG.equals(packageName);
    }

    public static boolean isGoogleAppOrService(String str) {
        return GOOGLE_APP.contains(str) || GOOGLE_SERVICE.contains(str);
    }

    private static InstallResult installPackages(Set<String> list, int userId) {
        BlackBoxCore blackBoxCore = BlackBoxCore.get();
        for (String packageName : list) {
            PackageInfo hostPackageInfo;
            try {
                hostPackageInfo = BlackBoxCore.getContext().getPackageManager()
                        .getPackageInfo(packageName, 0);
            } catch (PackageManager.NameNotFoundException e) {
                continue;
            }

            if (blackBoxCore.isInstalled(packageName, userId)) {
                PackageInfo virtualPackageInfo = BlackBoxCore.getBPackageManager()
                        .getPackageInfo(packageName, 0, userId);
                if (virtualPackageInfo != null
                        && virtualPackageInfo.versionCode >= hostPackageInfo.versionCode) {
                    continue;
                }
                Slog.i(TAG, "Updating virtual Google service " + packageName + " for userId="
                        + userId + " from version="
                        + (virtualPackageInfo == null ? "unknown" : virtualPackageInfo.versionCode)
                        + " to host version=" + hostPackageInfo.versionCode);
            }

            // Installed Google packages are often split APKs. The installed-package
            // path transfers the base and every split, unlike installPackageAsUser().
            InstallResult installResult = blackBoxCore.installInstalledPackageAsUser(packageName, userId);
            if (installResult == null) {
                return new InstallResult().installError(packageName,
                        "The virtual package service stopped while installing Google services.");
            }
            if (!installResult.success) {
                return installResult;
            }
        }
        return new InstallResult();
    }

    /**
     * Install the host's Google auth runtime inside one virtual user. Keeping GMS
     * virtual lets it validate the cloned caller through BlackBox's virtual PM,
     * instead of rejecting the cloned package name against Clony's Android UID.
     */
    public static InstallResult installGoogleSignInServices(int userId) {
        BlackBoxCore blackBoxCore = BlackBoxCore.get();
        if (!blackBoxCore.isSupportGms()) {
            return new InstallResult().installError(GMS_PKG,
                    "Google Play services is not installed on this device.");
        }

        Set<String> authServices = new HashSet<>();
        authServices.add(GMS_PKG);
        authServices.add(GSF_PKG);
        // Android 15's Google account preflight waits for the device check-in
        // and configuration services that the host runtime has at boot.
        authServices.add("com.google.android.configupdater");
        authServices.add("com.google.android.onetimeinitializer");
        blackBoxCore.createUser(GOOGLE_RUNTIME_USER_ID);
        Slog.i(TAG, "Preparing persistent virtual Google runtime for userId="
                + GOOGLE_RUNTIME_USER_ID);
        InstallResult runtimeResult = installPackages(authServices, GOOGLE_RUNTIME_USER_ID);
        if (!runtimeResult.success) {
            Slog.w(TAG, "Persistent virtual Google runtime preparation failed: "
                    + runtimeResult.msg);
            return runtimeResult;
        }
        if (userId == GOOGLE_RUNTIME_USER_ID) {
            return runtimeResult;
        }
        Slog.i(TAG, "Preparing virtual Google sign-in services for userId=" + userId);
        InstallResult result = installPackages(authServices, userId);
        Slog.i(TAG, "Virtual Google sign-in service preparation finished for userId=" + userId
                + ", success=" + result.success + ", message=" + result.msg);
        return result;
    }

    private static void uninstallPackages(Set<String> list, int userId) {
        BlackBoxCore blackBoxCore = BlackBoxCore.get();
        for (String packageName : list) {
            blackBoxCore.uninstallPackageAsUser(packageName, userId);
        }
    }

    public static InstallResult installGApps(int userId) {
        Set<String> googleApps = new HashSet<>();

        googleApps.addAll(GOOGLE_SERVICE);
        googleApps.addAll(GOOGLE_APP);

        InstallResult installResult = installPackages(googleApps, userId);
        if (!installResult.success) {
            uninstallGApps(userId);
            return installResult;
        }
        return installResult;
    }

    public static void uninstallGApps(int userId) {
        uninstallPackages(GOOGLE_SERVICE, userId);
        uninstallPackages(GOOGLE_APP, userId);
    }

    public static void remove(String packageName) {
        GOOGLE_SERVICE.remove(packageName);
        GOOGLE_APP.remove(packageName);
    }


    public static boolean isSupportGms() {
        try {
            BlackBoxCore.getPackageManager().getPackageInfo(GMS_PKG, 0);
            return true;
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        return false;
    }

    public static boolean isInstalledGoogleService(int userId) {
        return BlackBoxCore.get().isInstalled(GMS_PKG, userId);
    }
}
