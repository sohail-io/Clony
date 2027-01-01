package top.niunaijun.blackbox.core;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.core.network.CloneProxyConfig;
import top.niunaijun.blackbox.core.network.CloneProxyStore;
import top.niunaijun.blackbox.entity.am.RunningAppProcessInfo;
import top.niunaijun.blackbox.entity.pm.InstallResult;
import top.niunaijun.blackbox.utils.FileUtils;
import top.niunaijun.blackbox.utils.Slog;


public class GmsCore {
    private static final String TAG = "GmsCore";

    private static final HashSet<String> GOOGLE_APP = new HashSet<>();
    private static final HashSet<String> GOOGLE_SERVICE = new HashSet<>();
    public static final String GMS_PKG = "com.google.android.gms";
    public static final String GSF_PKG = "com.google.android.gsf";
    public static final String VENDING_PKG = "com.android.vending";
    /** Reserved virtual user whose Google services state survives clone deletion. */
    public static final int GOOGLE_RUNTIME_USER_ID = 10000;
    private static final int LEGACY_GOOGLE_RUNTIME_USER_ID = 1;
    private static final String GOOGLE_RUNTIME_MIGRATION_MARKER =
            "google-runtime-data-migrated-to-user-10000";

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

    public static boolean canCoalesceServiceProcess(String packageName) {
        return GMS_PKG.equals(packageName) || GSF_PKG.equals(packageName);
    }

    public static boolean isGoogleAppOrService(String str) {
        return GOOGLE_APP.contains(str) || GOOGLE_SERVICE.contains(str);
    }

    public static int nextCloneUserId(Collection<Integer> occupiedUserIds) {
        int candidate = 1;
        while (candidate == GOOGLE_RUNTIME_USER_ID
                || (occupiedUserIds != null && occupiedUserIds.contains(candidate))) {
            candidate++;
        }
        return candidate;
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
        return installGoogleSignInServices(userId, null);
    }

    /**
     * Install the Google auth runtime and give its network-facing packages the
     * same proxy route as the clone that is starting sign-in. Google account
     * preflight performs device check-in from GMS before it shows the account UI.
     */
    public static InstallResult installGoogleSignInServices(int userId, String sourcePackage) {
        BlackBoxCore blackBoxCore = BlackBoxCore.get();
        if (!blackBoxCore.isSupportGms()) {
            return new InstallResult().installError(GMS_PKG,
                    "Google Play services is not installed on this device.");
        }

        InstallResult migrationResult = migrateLegacyGoogleRuntimeData(blackBoxCore);
        if (!migrationResult.success) {
            return migrationResult;
        }

        // Google account setup depends on more than GMS and GSF. In particular,
        // Android 15's add-account flow queries the SetupWizard partner provider
        // before check-in, and GSF login supplies the account bridge used by GMS.
        // Install the same companion service set used by installGApps so those
        // providers and services exist in the virtual user.
        Set<String> authServices = new HashSet<>(GOOGLE_SERVICE);
        blackBoxCore.createUser(GOOGLE_RUNTIME_USER_ID);

        Slog.i(TAG, "Preparing persistent virtual Google runtime for userId="
                + GOOGLE_RUNTIME_USER_ID);
        InstallResult runtimeResult = installPackages(authServices, GOOGLE_RUNTIME_USER_ID);
        if (!runtimeResult.success) {
            Slog.w(TAG, "Persistent virtual Google runtime preparation failed: "
                    + runtimeResult.msg);
            return runtimeResult;
        }
        InstallResult result = runtimeResult;
        if (userId != GOOGLE_RUNTIME_USER_ID) {
            Slog.i(TAG, "Preparing virtual Google sign-in services for userId=" + userId);
            result = installPackages(authServices, userId);
            Slog.i(TAG, "Virtual Google sign-in service preparation finished for userId=" + userId
                    + ", success=" + result.success + ", message=" + result.msg);
        }
        if (!result.success) {
            return result;
        }
        if (sourcePackage != null && !sourcePackage.isEmpty()) {
            try {
                syncGoogleRuntimeProxy(sourcePackage, userId, authServices);
            } catch (Throwable error) {
                Slog.e(TAG, "Could not apply clone network route to Google sign-in services", error);
                return new InstallResult().installError(GMS_PKG,
                        "Couldn't prepare Google sign-in network access for this copy.");
            }
        }
        return result;
    }

    private static InstallResult migrateLegacyGoogleRuntimeData(BlackBoxCore blackBoxCore) {
        File marker = new File(BEnvironment.getSystemDir(), GOOGLE_RUNTIME_MIGRATION_MARKER);
        if (marker.isFile()) return new InstallResult();

        try {
            for (top.niunaijun.blackbox.core.system.user.BUserInfo user
                    : blackBoxCore.getUsers()) {
                blackBoxCore.stopPackage(GMS_PKG, user.id);
                blackBoxCore.stopPackage(GSF_PKG, user.id);
            }

            for (String packageName : new String[]{GMS_PKG, GSF_PKG}) {
                copyDirectory(BEnvironment.getDataDir(packageName, LEGACY_GOOGLE_RUNTIME_USER_ID),
                        BEnvironment.getDataDir(packageName, GOOGLE_RUNTIME_USER_ID));
                copyDirectory(BEnvironment.getDeDataDir(packageName, LEGACY_GOOGLE_RUNTIME_USER_ID),
                        BEnvironment.getDeDataDir(packageName, GOOGLE_RUNTIME_USER_ID));
            }

            FileUtils.mkdirs(marker.getParentFile());
            FileUtils.writeToFile(new byte[]{1}, marker);
            Slog.i(TAG, "Migrated shared Google service data to reserved userId="
                    + GOOGLE_RUNTIME_USER_ID);
            return new InstallResult();
        } catch (Throwable error) {
            Slog.e(TAG, "Could not migrate shared Google service data to reserved userId="
                    + GOOGLE_RUNTIME_USER_ID, error);
            return new InstallResult().installError(GMS_PKG,
                    "Couldn't preserve Google sign-in state while preparing the runtime.");
        }
    }

    private static void copyDirectory(File source, File target) throws IOException {
        if (!source.exists()) return;
        if (source.isFile()) {
            FileUtils.mkdirs(target.getParentFile());
            FileUtils.copyFile(source, target);
            target.setLastModified(source.lastModified());
            return;
        }
        if (!source.isDirectory()) return;

        FileUtils.mkdirs(target);
        File[] children = source.listFiles();
        if (children == null) {
            throw new IOException("Couldn't read Google service data directory "
                    + source.getAbsolutePath());
        }
        for (File child : children) {
            copyDirectory(child, new File(target, child.getName()));
        }
        target.setLastModified(source.lastModified());
    }

    private static void syncGoogleRuntimeProxy(String sourcePackage, int sourceUserId,
                                               Set<String> googlePackages) {
        BlackBoxCore core = BlackBoxCore.get();
        CloneProxyConfig sourceProxy = CloneProxyStore.read(
                BlackBoxCore.getContext(), sourcePackage, sourceUserId);
        // Google auth packages are installed in each clone's virtual user. User 1
        // also keeps durable Google identity state, but its proxy belongs to copy 1.
        // Applying copy 2's direct route here would silently remove copy 1's proxy.
        int[] runtimeUsers = new int[]{sourceUserId};

        for (int runtimeUserId : runtimeUsers) {
            for (String packageName : googlePackages) {
                if (!core.isInstalled(packageName, runtimeUserId)) continue;
                CloneProxyConfig existing = CloneProxyStore.read(
                        BlackBoxCore.getContext(), packageName, runtimeUserId);
                if (sameProxy(existing, sourceProxy)) continue;
                CloneProxyStore.save(BlackBoxCore.getContext(), packageName, runtimeUserId,
                        sourceProxy);
                restartRunningPackage(packageName, runtimeUserId);
                Slog.i(TAG, "Applied clone proxy route to Google service package=" + packageName
                        + " userId=" + runtimeUserId + " type=" + sourceProxy.type);
            }
        }
    }

    private static boolean sameProxy(CloneProxyConfig first, CloneProxyConfig second) {
        return first.type == second.type
                && first.port == second.port
                && first.profileId == second.profileId
                && first.host.equals(second.host)
                && first.username.equals(second.username)
                && first.password.equals(second.password)
                && first.resolvedHost.equals(second.resolvedHost);
    }

    private static void restartRunningPackage(String packageName, int userId) {
        try {
            RunningAppProcessInfo running = BlackBoxCore.getBActivityManager()
                    .getRunningAppProcesses(packageName, userId);
            if (running == null || running.mAppProcessInfoList == null) return;
            for (android.app.ActivityManager.RunningAppProcessInfo process
                    : running.mAppProcessInfoList) {
                if (process.processName != null) {
                    BlackBoxCore.getBActivityManager().restartProcess(
                            packageName, process.processName, userId);
                }
            }
        } catch (Throwable error) {
            Slog.w(TAG, "Could not restart Google service after proxy change: " + packageName,
                    error);
        }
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
