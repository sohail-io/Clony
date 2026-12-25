package top.niunaijun.blackbox.core.system.pm;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PackageParser;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Binder;
import android.os.RemoteException;
import android.text.TextUtils;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.VirtualActivityResolver;
import top.niunaijun.blackbox.core.GmsCore;
import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.core.system.BProcessManagerService;
import top.niunaijun.blackbox.core.system.ISystemService;
import top.niunaijun.blackbox.core.system.ProcessRecord;
import top.niunaijun.blackbox.core.system.am.BActivityManagerService;
import top.niunaijun.blackbox.core.system.user.BUserHandle;
import top.niunaijun.blackbox.core.system.user.BUserInfo;
import top.niunaijun.blackbox.core.system.user.BUserManagerService;
import top.niunaijun.blackbox.core.system.pm.installer.CopyExecutor;
import top.niunaijun.blackbox.entity.pm.InstallOption;
import top.niunaijun.blackbox.entity.pm.InstalledPackageRequest;
import top.niunaijun.blackbox.entity.pm.InstallResult;
import top.niunaijun.blackbox.entity.pm.InstalledPackage;
import top.niunaijun.blackbox.utils.AbiUtils;
import top.niunaijun.blackbox.utils.FileUtils;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.PackageParserCompat;


import static android.content.pm.PackageManager.MATCH_DIRECT_BOOT_UNAWARE;



public class BPackageManagerService extends IBPackageManagerService.Stub implements ISystemService {
    public static final String TAG = "BPackageManagerService";
    public static BPackageManagerService sService = new BPackageManagerService();
    private final Settings mSettings = new Settings();
    private final ComponentResolver mComponentResolver;
    private static final BUserManagerService sUserManager = BUserManagerService.get();
    private final List<PackageMonitor> mPackageMonitors = new ArrayList<>();

    final Map<String, BPackageSettings> mPackages = mSettings.mPackages;
    final Object mInstallLock = new Object();

    public static BPackageManagerService get() {
        return sService;
    }

    public BPackageManagerService() {
        mComponentResolver = new ComponentResolver();
        IntentFilter filter = new IntentFilter();
        filter.addAction("android.intent.action.PACKAGE_ADDED");
        filter.addAction("android.intent.action.PACKAGE_REMOVED");
        filter.addDataScheme("package");
        BlackBoxCore.getContext()
                .registerReceiver(mPackageChangedHandler, filter);
    }

    private final BroadcastReceiver mPackageChangedHandler = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (!TextUtils.isEmpty(action)) {
                if ("android.intent.action.PACKAGE_ADDED".equals(action) || "android.intent.action.PACKAGE_REMOVED".equals(action)) {
                    mSettings.scanPackage();
                }
            }
        }
    };

    @Override
    public ApplicationInfo getApplicationInfo(String packageName, int flags, int userId) {
        if (!sUserManager.exists(userId)) return null;
        if (Objects.equals(packageName, BlackBoxCore.getHostPkg())) {
            try {
                return BlackBoxCore.getPackageManager().getApplicationInfo(packageName, flags);
            } catch (PackageManager.NameNotFoundException e) {
                e.printStackTrace();
            }
            return null;
        }
        flags = updateFlags(flags, userId);
        
        synchronized (mPackages) {
            
            BPackageSettings ps = mPackages.get(packageName);
            if (ps != null) {
                BPackage p = ps.pkg;
                return PackageManagerCompat.generateApplicationInfo(p, flags, ps.readUserState(userId), userId);
            }
        }
        return null;
    }

    @Override
    public ResolveInfo resolveService(Intent intent, int flags, String resolvedType, int userId) {
        if (!sUserManager.exists(userId)) return null;
        List<ResolveInfo> query = queryIntentServicesInternal(
                intent, resolvedType, flags, userId);
        if (query != null) {
            if (query.size() >= 1) {
                
                
                return query.get(0);
            }
        }
        return null;
    }

    private List<ResolveInfo> queryIntentServicesInternal(Intent intent, String resolvedType, int flags, int userId) {
        ComponentName comp = intent.getComponent();
        if (comp == null) {
            if (intent.getSelector() != null) {
                intent = intent.getSelector();
                comp = intent.getComponent();
            }
        }
        if (comp != null) {
            final List<ResolveInfo> list = new ArrayList<>(1);
            final ServiceInfo si = getServiceInfo(comp, flags, userId);
            if (hasUsableServiceInfo(si)) {
                
                
                
                
                final ResolveInfo ri = new ResolveInfo();
                ri.serviceInfo = si;
                list.add(ri);
            }
            return list;
        }

        
        List<ResolveInfo> matches;
        synchronized (mPackages) {
            String pkgName = intent.getPackage();
            if (pkgName != null) {
                BPackageSettings bPackageSettings = mPackages.get(pkgName);
                if (bPackageSettings != null) {
                    final BPackage pkg = bPackageSettings.pkg;
                    matches = mComponentResolver.queryServices(intent, resolvedType, flags, pkg.services, userId);
                } else {
                    matches = Collections.emptyList();
                }
            } else {
                matches = mComponentResolver.queryServices(intent, resolvedType, flags, userId);
            }
        }
        if (matches != null && !matches.isEmpty()) {
            List<ResolveInfo> usable = usableServiceResults(matches);
            if (!usable.isEmpty()) return usable;
        }

        // Public PackageInfo imports don't contain manifest service filters. Use
        // Android only to discover Google component names; always return virtual
        // ServiceInfo, and only for packages installed in the requested user.
        List<ResolveInfo> discovered = new ArrayList<>();
        for (ResolveInfo host : BlackBoxCore.getPackageManager().queryIntentServices(
                intent, flags | PackageManager.GET_RESOLVED_FILTER)) {
            ServiceInfo source = host.serviceInfo;
            if (!hasUsableServiceInfo(source) || !GmsCore.isGoogleService(source.packageName)) continue;
            ServiceInfo virtual = getServiceInfo(new ComponentName(source.packageName, source.name), flags, userId);
            if (!hasUsableServiceInfo(virtual)) continue;
            ResolveInfo resolved = new ResolveInfo(host);
            resolved.serviceInfo = virtual;
            discovered.add(resolved);
        }
        String requestedPackage = intent.getPackage();
        boolean canRouteDynamicGmsAction = intent.getComponent() == null
                && (requestedPackage == null || GmsCore.GMS_PKG.equals(requestedPackage));
        if (discovered.isEmpty()
                && canRouteDynamicGmsAction
                && isGoogleDynamicServiceAction(intent.getAction())) {
            // GMS uses dynamically dispatched API actions that are not all
            // published as manifest intent filters (for example
            // com.google.android.gms.gservices.START). Bind those actions to
            // the virtual broker component, keeping the original action so
            // GMS can dispatch it inside this virtual user.
            ServiceInfo virtualBroker = getServiceInfo(new ComponentName(
                    GmsCore.GMS_PKG, GmsCore.GMS_PKG + ".chimera.GmsApiService"), flags, userId);
            if (hasUsableServiceInfo(virtualBroker)) {
                ResolveInfo broker = new ResolveInfo();
                broker.serviceInfo = virtualBroker;
                discovered.add(broker);
                Slog.i(TAG, "Resolved virtual GMS broker for implicit action="
                        + intent.getAction() + " userId=" + userId);
            }
        }
        return discovered;
    }

    private static List<ResolveInfo> usableServiceResults(List<ResolveInfo> results) {
        List<ResolveInfo> usable = new ArrayList<>(results.size());
        for (ResolveInfo result : results) {
            if (result != null && hasUsableServiceInfo(result.serviceInfo)) {
                usable.add(result);
            }
        }
        return usable;
    }

    private static boolean hasUsableServiceInfo(ServiceInfo serviceInfo) {
        return serviceInfo != null && serviceInfo.applicationInfo != null;
    }

    private static boolean isGoogleDynamicServiceAction(String action) {
        return action != null
                && action.startsWith("com.google.android.gms.")
                && action.endsWith(".START");
    }

    @Override
    public ResolveInfo resolveActivity(Intent intent, int flags, String resolvedType, int userId) {
        if (!sUserManager.exists(userId)) return null;
        List<ResolveInfo> resolves = queryIntentActivities(intent, resolvedType, flags, userId);
        return chooseBestActivity(intent, resolvedType, flags, resolves);
    }

    @Override
    public ProviderInfo resolveContentProvider(String authority, int flags, int userId) {
        if (!sUserManager.exists(userId)) return null;
        return mComponentResolver.queryProvider(authority, flags, userId);
    }

    @Override
    public ResolveInfo resolveIntent(Intent intent, String resolvedType, int flags, int userId) {
        if (!sUserManager.exists(userId)) return null;
        List<ResolveInfo> resolves = queryIntentActivities(intent, resolvedType, flags, userId);
        return chooseBestActivity(intent, resolvedType, flags, resolves);
    }

    private ResolveInfo chooseBestActivity(Intent intent, String resolvedType,
                                           int flags, List<ResolveInfo> query) {
        if (query != null) {
            final int N = query.size();
            if (N == 1) {
                return query.get(0);
            } else if (N > 1) {
                
                
                ResolveInfo r0 = query.get(0);
                ResolveInfo r1 = query.get(1);
                
                
                if (r0.priority != r1.priority
                        || r0.preferredOrder != r1.preferredOrder
                        || r0.isDefault != r1.isDefault) {
                    return query.get(0);
                }
            }
        }
        return null;
    }

    private List<ResolveInfo> queryIntentActivities(Intent intent,
                                                    String resolvedType, int flags, int userId) {
        ComponentName comp = intent.getComponent();
        if (comp == null) {
            if (intent.getSelector() != null) {
                intent = intent.getSelector();
                comp = intent.getComponent();
            }
        }

        if (comp != null) {
            final List<ResolveInfo> list = new ArrayList<>(1);
            ActivityInfo ai = getActivity(comp, flags, userId);
            if (ai == null) {
                ai = resolveInstalledVirtualActivity(comp, flags, userId);
            }
            if (ai != null) {
                final ResolveInfo ri = new ResolveInfo();
                ri.activityInfo = ai;
                list.add(ri);
                return list;
            }
        }

        
        List<ResolveInfo> matches;
        synchronized (mPackages) {
            matches = mComponentResolver.queryActivities(intent, resolvedType, flags, userId);
        }
        if (matches != null && !matches.isEmpty()) return matches;
        List<ResolveInfo> discovered = new ArrayList<>();
        for (ResolveInfo host : BlackBoxCore.getPackageManager().queryIntentActivities(intent,
                flags | PackageManager.GET_RESOLVED_FILTER)) {
            ActivityInfo source = host.activityInfo;
            if (source == null || !GmsCore.isGoogleService(source.packageName)) continue;
            ActivityInfo virtual = getActivity(new ComponentName(source.packageName, source.name), flags, userId);
            if (virtual == null) continue;
            ResolveInfo resolved = new ResolveInfo(host);
            resolved.activityInfo = virtual;
            discovered.add(resolved);
        }
        return discovered;
    }

    /**
     * Older clone records can lack a component added by an app update. Discover only the exact
     * component from the host package manager, then bind it to this virtual user's application
     * metadata so it is launched by the clone process rather than Android's host resolver.
     */
    private ActivityInfo resolveInstalledVirtualActivity(ComponentName component, int flags,
                                                         int userId) {
        String packageName = component.getPackageName();
        if (!isInstalled(packageName, userId)) return null;

        ApplicationInfo virtualApplication = getApplicationInfo(packageName, flags, userId);
        if (virtualApplication == null) return null;
        try {
            ActivityInfo hostActivity = BlackBoxCore.getPackageManager()
                    .getActivityInfo(component, flags);
            ActivityInfo virtualActivity = VirtualActivityResolver.attachVirtualApplication(
                    hostActivity, virtualApplication);
            if (virtualActivity != null) {
                Slog.w(TAG, "Resolved missing clone activity from installed package metadata: "
                        + component.flattenToShortString() + " userId=" + userId);
            }
            return virtualActivity;
        } catch (PackageManager.NameNotFoundException missing) {
            return null;
        }
    }

    @Override
    public List<ResolveInfo> queryIntentServices(
            Intent intent, int flags, int userId) {
        final String resolvedType = intent.resolveTypeIfNeeded(BlackBoxCore.getContext().getContentResolver());
        return this.queryIntentServicesInternal(intent, resolvedType, flags, userId);
    }

    private ActivityInfo getActivity(ComponentName component, int flags,
                                     int userId) {
        flags = updateFlags(flags, userId);
        synchronized (mPackages) {
            BPackage.Activity a = mComponentResolver.getActivity(component);

            if (a != null) {
                BPackageSettings ps = mSettings.mPackages.get(component.getPackageName());
                if (ps == null) return null;
                return PackageManagerCompat.generateActivityInfo(a, flags, ps.readUserState(userId), userId);
            }
        }
        return null;
    }

    @Override
    public PackageInfo getPackageInfo(String packageName, int flags, int userId) {
        if (!sUserManager.exists(userId)) return null;
        if (Objects.equals(packageName, BlackBoxCore.getHostPkg())) {
            try {
                return BlackBoxCore.getPackageManager().getPackageInfo(packageName, flags);
            } catch (PackageManager.NameNotFoundException e) {
                e.printStackTrace();
            }
            return null;
        }

        flags = updateFlags(flags, userId);
        BPackageSettings ps = null;
        
        synchronized (mPackages) {
            
            ps = mPackages.get(packageName);
        }
        if (ps != null) {
            return PackageManagerCompat.generatePackageInfo(ps, flags, ps.readUserState(userId), userId);
        }
        return null;
    }

    @Override
    public ServiceInfo getServiceInfo(ComponentName component, int flags, int userId) {
        if (userId != BUserHandle.USER_ALL && !sUserManager.exists(userId)) return null;
        synchronized (mPackages) {
            BPackage.Service s = mComponentResolver.getService(component);
            if (s != null) {
                BPackageSettings ps = mPackages.get(component.getPackageName());
                if (ps == null) return null;
                return PackageManagerCompat.generateServiceInfo(
                        s, flags, ps.readUserState(userId), userId);
            }
        }
        return null;
    }

    @Override
    public ActivityInfo getReceiverInfo(ComponentName component, int flags, int userId) {
        if (!sUserManager.exists(userId)) return null;
        synchronized (mPackages) {
            BPackage.Activity a = mComponentResolver.getReceiver(component);
            if (a != null) {
                BPackageSettings ps = mPackages.get(component.getPackageName());
                if (ps == null) return null;
                return PackageManagerCompat.generateActivityInfo(
                        a, flags, ps.readUserState(userId), userId);
            }
        }
        return null;
    }

    @Override
    public ActivityInfo getActivityInfo(ComponentName component, int flags, int userId) {
        if (!sUserManager.exists(userId)) return null;
        flags = updateFlags(flags, userId);
        synchronized (mPackages) {
            BPackage.Activity a = mComponentResolver.getActivity(component);

            if (a != null) {
                BPackageSettings ps = mPackages.get(component.getPackageName());
                if (ps == null) return null;
                return PackageManagerCompat.generateActivityInfo(
                        a, flags, ps.readUserState(userId), userId);
            }
        }
        return null;
    }

    @Override
    public ProviderInfo getProviderInfo(ComponentName component, int flags, int userId) {
        if (!sUserManager.exists(userId)) return null;
        synchronized (mPackages) {
            BPackage.Provider p = mComponentResolver.getProvider(component);
            if (p != null) {
                BPackageSettings ps = mPackages.get(component.getPackageName());
                if (ps == null) return null;
                return PackageManagerCompat.generateProviderInfo(
                        p, flags, ps.readUserState(userId), userId);
            }
        }
        return null;
    }

    @Override
    public List<ApplicationInfo> getInstalledApplications(int flags, int userId) {
        return getInstalledApplicationsListInternal(flags, userId, Binder.getCallingUid());
    }

    @Override
    public List<PackageInfo> getInstalledPackages(int flags, int userId) {
        final int callingUid = Binder.getCallingUid();



        if (!sUserManager.exists(userId)) return Collections.emptyList();

        
        synchronized (mPackages) {
            ArrayList<PackageInfo> list;
            list = new ArrayList<>(mPackages.size());
            for (BPackageSettings ps : mPackages.values()) {






                PackageInfo pi = getPackageInfo(ps.pkg.packageName, flags, userId);
                if (pi != null) {
                    list.add(pi);
                }
            }
            return new ArrayList<>(list);
        }
    }

    private List<ApplicationInfo> getInstalledApplicationsListInternal(int flags, int userId,
                                                                       int callingUid) {
        if (!sUserManager.exists(userId)) return Collections.emptyList();

        
        synchronized (mPackages) {
            ArrayList<ApplicationInfo> list;
            list = new ArrayList<>(mPackages.size());
            Collection<BPackageSettings> packageSettings = mPackages.values();
            for (BPackageSettings ps : packageSettings) {








                ApplicationInfo ai = PackageManagerCompat.generateApplicationInfo(ps.pkg, flags,
                        ps.readUserState(userId), userId);
                if (ai != null) {
                    list.add(ai);
                }
            }
            return list;
        }
    }

    @Override
    public List<ResolveInfo> queryIntentActivities(Intent intent, int flags, String resolvedType, int userId) throws RemoteException {
        if (!sUserManager.exists(userId)) return Collections.emptyList();
        final String pkgName = intent.getPackage();
        ComponentName comp = intent.getComponent();
        if (comp == null) {
            if (intent.getSelector() != null) {
                intent = intent.getSelector();
                comp = intent.getComponent();
            }
        }

        if (comp != null) {
            final List<ResolveInfo> list = new ArrayList<>(1);
            final ActivityInfo ai = getActivityInfo(comp, flags, userId);
            if (ai != null) {
                
                
                
                
                final ResolveInfo ri = new ResolveInfo();
                ri.activityInfo = ai;
                list.add(ri);
            }
            return list;
        }

        
        List<ResolveInfo> result;
        synchronized (mPackages) {
            if (pkgName != null) {
                BPackageSettings bPackageSettings = mPackages.get(pkgName);
                result = null;
                if (bPackageSettings != null) {
                    final BPackage pkg = bPackageSettings.pkg;

                    result = mComponentResolver.queryActivities(
                            intent, resolvedType, flags, pkg.activities, userId);
                }
                if (result == null || result.size() == 0) {
                    
                    
                    if (result == null) {
                        result = new ArrayList<>();
                    }
                }
                return result;
            }
        }
        return Collections.emptyList();
    }

    @Override
    public List<ResolveInfo> queryBroadcastReceivers(Intent intent, int flags, String resolvedType, int userId) throws RemoteException {
        if (!sUserManager.exists(userId)) return Collections.emptyList();

        ComponentName comp = intent.getComponent();
        if (comp == null) {
            if (intent.getSelector() != null) {
                intent = intent.getSelector();
                comp = intent.getComponent();
            }
        }
        if (comp != null) {
            final List<ResolveInfo> list = new ArrayList<>(1);
            final ActivityInfo ai = getReceiverInfo(comp, flags, userId);
            if (ai != null) {
                
                
                
                
                ResolveInfo ri = new ResolveInfo();
                ri.activityInfo = ai;
                list.add(ri);
            }
            return list;
        }

        
        synchronized (mPackages) {
            String pkgName = intent.getPackage();
            BPackageSettings bPackageSettings = mPackages.get(pkgName);
            if (bPackageSettings != null) {
                final BPackage pkg = bPackageSettings.pkg;
                return mComponentResolver.queryReceivers(
                        intent, resolvedType, flags, pkg.receivers, userId);
            } else {
                return mComponentResolver.queryReceivers(intent, resolvedType, flags, userId);
            }
        }
    }

    @Override
    public List<ProviderInfo> queryContentProviders(String processName, int uid, int flags, int userId) throws RemoteException {
        if (!sUserManager.exists(userId)) return Collections.emptyList();

        List<ProviderInfo> providers = new ArrayList<>();
        if (TextUtils.isEmpty(processName))
            return providers;
        providers.addAll(mComponentResolver.queryProviders(processName, null, flags, userId));
        return providers;
    }

    @Override
    public InstallResult installPackageAsUser(String file, InstallOption option, int userId) {
        synchronized (mInstallLock) {
            return installPackageAsUserLocked(file, option, userId);
        }
    }

    @Override
    public void uninstallPackageAsUser(String packageName, int userId) throws RemoteException {
        synchronized (mInstallLock) {
            synchronized (mPackages) {
                BPackageSettings ps = mPackages.get(packageName);
                if (ps == null)
                    return;

                if (!isInstalled(packageName, userId)) {
                    return;
                }
                boolean removeApp = ps.getUserState().size() <= 1;
                if (!stopPackageProcesses(packageName, userId)) {
                    Slog.e(TAG, "Aborting uninstall because package processes did not stop: " +
                            packageName + " userId=" + userId);
                    return;
                }
                int i = BPackageInstallerService.get().uninstallPackageAsUser(ps, removeApp, userId);
                if (i < 0) {
                    
                }

                if (removeApp) {
                    mSettings.removePackage(packageName);
                    mComponentResolver.removeAllComponents(ps.pkg);
                } else {
                    ps.removeUser(userId);
                    ps.save();
                }
                onPackageUninstalled(packageName, removeApp, userId);
            }
        }
    }

    @Override
    public void uninstallPackage(String packageName) {
        synchronized (mInstallLock) {
            synchronized (mPackages) {
                BPackageSettings ps = mPackages.get(packageName);
                if (ps == null)
                    return;
                if (!BProcessManagerService.get().killAllByPackageName(packageName)) {
                    Slog.e(TAG, "Aborting uninstall because package processes did not stop: " + packageName);
                    return;
                }
                    for (Integer userId : ps.getUserIds()) {
                        int i = BPackageInstallerService.get().uninstallPackageAsUser(ps, true, userId);
                        if (i < 0) {
                            continue;
                        }
                        onPackageUninstalled(packageName, true, userId);
                    }
                mSettings.removePackage(packageName);
                mComponentResolver.removeAllComponents(ps.pkg);
            }
        }
    }

    @Override
    public void clearPackage(String packageName, int userId) {
        if (!isInstalled(packageName, userId)) {
            return;
        }
        if (!stopPackageProcesses(packageName, userId)) {
            Slog.e(TAG, "Aborting clear because package processes did not stop: " +
                    packageName + " userId=" + userId);
            return;
        }
        BPackageSettings ps = mPackages.get(packageName);
        if (ps == null)
            return;
        int i = BPackageInstallerService.get().clearPackage(ps, userId);
    }

    @Override
    public void stopPackage(String packageName, int userId) {
        stopPackageProcesses(packageName, userId);
    }

    @Override
    public boolean stopProcessesForRestart(String packageName, int userId) {
        // Keep the task so the browser can restore its saved tabs on relaunch.
        return BProcessManagerService.get().killPackageAsUser(packageName, userId);
    }

    private boolean stopPackageProcesses(String packageName, int userId) {
        BActivityManagerService.get().finishPackageActivities(packageName, userId);
        return BProcessManagerService.get().killPackageAsUser(packageName, userId);
    }

    @Override
    public void deleteUser(int userId) throws RemoteException {
        synchronized (mPackages) {
            for (BPackageSettings ps : mPackages.values()) {
                uninstallPackageAsUser(ps.pkg.packageName, userId);
            }
        }
    }

    @Override
    public boolean isInstalled(String packageName, int userId) {
        if (!sUserManager.exists(userId)) return false;
        synchronized (mPackages) {
            BPackageSettings ps = mPackages.get(packageName);
            if (ps == null)
                return false;
            return ps.getInstalled(userId);
        }
    }

    @Override
    public List<InstalledPackage> getInstalledPackagesAsUser(int userId) {
        if (!sUserManager.exists(userId)) return Collections.emptyList();
        synchronized (mPackages) {
            List<InstalledPackage> installedPackages = new ArrayList<>();
            for (BPackageSettings ps : mPackages.values()) {
                if (ps.getInstalled(userId) && !GmsCore.isGoogleAppOrService(ps.pkg.packageName)) {
                    InstalledPackage installedPackage = new InstalledPackage();
                    installedPackage.userId = userId;
                    installedPackage.packageName = ps.pkg.packageName;
                    installedPackages.add(installedPackage);
                }
            }
            return installedPackages;
        }
    }

    @Override
    public String[] getPackagesForUid(int uid, int userId) throws RemoteException {
        if (!sUserManager.exists(userId)) return new String[]{};
        synchronized (mPackages) {
            List<String> packages = new ArrayList<>();
            for (BPackageSettings ps : mPackages.values()) {
                String packageName = ps.pkg.packageName;
                if (ps.getInstalled(userId) && getAppId(packageName) == uid) {
                    packages.add(packageName);
                }
            }
            if (packages.isEmpty()) {
                ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(getCallingPid());
                if (processByPid != null) {
                    packages.add(processByPid.getPackageName());
                }
            }
            return packages.toArray(new String[]{});
        }
    }

    private InstallResult installPackageAsUserLocked(String file, InstallOption option, int userId) {
        long l = System.currentTimeMillis();
        InstallResult result = new InstallResult();
        File apkFile = null;
        try {
            if (!sUserManager.exists(userId)) {
                sUserManager.createUser(userId);
            }
            String installedPackageName = InstalledPackageRequest.decode(file);
            if (installedPackageName != null) {
                return installInstalledPackageLocked(installedPackageName, option, userId, result);
            }
            if (option.isFlag(InstallOption.FLAG_URI_FILE)) {
                apkFile = new File(BEnvironment.getCacheDir(), UUID.randomUUID().toString() + ".apk");
                InputStream inputStream = BlackBoxCore.getContext().getContentResolver().openInputStream(Uri.parse(file));
                FileUtils.copyFile(inputStream, apkFile);
            } else {
                apkFile = new File(file);
            }



            PackageInfo packageArchiveInfo = BlackBoxCore.getPackageManager().getPackageArchiveInfo(apkFile.getAbsolutePath(), 0);
            if (packageArchiveInfo == null) {
                return result.installError("getPackageArchiveInfo error.Please check whether APK is normal.");
            }

            
            String packageName = packageArchiveInfo.packageName;
            String hostPackageName = BlackBoxCore.getHostPkg();
            if (packageName.equals(hostPackageName)) {
                return result.installError("Cannot clone BlackBox app from within BlackBox. This would create infinite recursion and is not allowed for security reasons.");
            }
            
            
            if (packageName.contains("blackbox") || packageName.contains("niunaijun") || 
                packageName.contains("vspace") || packageName.contains("virtual")) {
                
                Slog.w(TAG, "Installing potentially BlackBox-related app: " + packageName + ". Proceed with caution.");
            }

            boolean support = AbiUtils.isSupport(apkFile);
            if (!support) {
                String msg = packageArchiveInfo.applicationInfo.loadLabel(BlackBoxCore.getPackageManager()) + "[" + packageArchiveInfo.packageName + "]";
                return result.installError(packageArchiveInfo.packageName,
                        msg + "\n" + (BlackBoxCore.is64Bit() ? "The box does not support 32-bit Application" : "The box does not support 64-bit Application"));
            }
            PackageParser.Package aPackage = parserApk(apkFile.getAbsolutePath());
            if (aPackage == null) {
                return result.installError("parser apk error.");
            }
            result.packageName = aPackage.packageName;

            if (option.isFlag(InstallOption.FLAG_SYSTEM)) {
                aPackage.applicationInfo = BlackBoxCore.getPackageManager().getPackageInfo(aPackage.packageName, 0).applicationInfo;
            }
            BPackageSettings bPackageSettings = mSettings.getPackageLPw(aPackage.packageName, aPackage, option);

            
            if (!stopPackageProcesses(aPackage.packageName, userId)) {
                return result.installError(aPackage.packageName,
                        "Existing package processes did not stop; the package was not replaced.");
            }

            int i = BPackageInstallerService.get().installPackageAsUser(bPackageSettings, userId);
            if (i < 0) {
                return result.installError("install apk error.");
            }
            synchronized (mPackages) {
                bPackageSettings.setInstalled(true, userId);
                bPackageSettings.save();
            }
            mComponentResolver.removeAllComponents(bPackageSettings.pkg);
            mComponentResolver.addAllComponents(bPackageSettings.pkg);
            mSettings.scanPackage(aPackage.packageName);
            onPackageInstalled(bPackageSettings.pkg.packageName, userId);
            return result;
        } catch (Throwable t) {
            t.printStackTrace();
            String detail = t.getMessage();
            String message = "Virtual package install failed: " + t.getClass().getSimpleName()
                    + (detail == null || detail.isEmpty() ? "" : ": " + detail);
            result.installError(result.packageName, message);
        } finally {
            if (apkFile != null && option.isFlag(InstallOption.FLAG_URI_FILE)) {
                FileUtils.deleteDir(apkFile);
            }
            Slog.d(TAG, "install finish: " + (System.currentTimeMillis() - l) + "ms");
        }
        return result;
    }

    private InstallResult installInstalledPackageLocked(String packageName, InstallOption option,
                                                         int userId, InstallResult result) {
        try {
            if (packageName.equals(BlackBoxCore.getHostPkg())) {
                return result.installError(packageName, "Cannot clone the Clony host app.");
            }

            int packageFlags = PackageManager.GET_ACTIVITIES
                    | PackageManager.GET_SERVICES
                    | PackageManager.GET_RECEIVERS
                    | PackageManager.GET_PROVIDERS
                    | PackageManager.GET_PERMISSIONS
                    | PackageManager.GET_INSTRUMENTATION
                    | PackageManager.GET_META_DATA
                    | PackageManager.GET_CONFIGURATIONS
                    | PackageManager.GET_SIGNING_CERTIFICATES
                    | PackageManager.GET_SHARED_LIBRARY_FILES;
            PackageManager packageManager = BlackBoxCore.getPackageManager();
            PackageInfo packageInfo = packageManager.getPackageInfo(packageName, packageFlags);
            ApplicationInfo applicationInfo = packageInfo.applicationInfo;
            if (applicationInfo == null || TextUtils.isEmpty(applicationInfo.sourceDir)) {
                return result.installError(packageName,
                        "Android did not provide the installed app's base APK path.");
            }

            File baseApk = new File(applicationInfo.sourceDir);
            if (!baseApk.isFile() || !baseApk.canRead()) {
                return result.installError(packageName,
                        "The installed app's base APK is not readable: " + baseApk);
            }

            String[] splitNames = applicationInfo.splitNames != null
                    ? applicationInfo.splitNames : packageInfo.splitNames;
            String[] sourceSplitPaths = applicationInfo.splitSourceDirs;
            if (sourceSplitPaths == null) sourceSplitPaths = new String[0];
            if (sourceSplitPaths.length > 0 && splitNames != null
                    && splitNames.length != sourceSplitPaths.length) {
                return result.installError(packageName,
                        "Android returned mismatched split APK names and paths.");
            }
            if (splitNames == null) splitNames = new String[0];
            if (sourceSplitPaths.length != splitNames.length) {
                return result.installError(packageName,
                        "Android did not provide a path for every installed split APK.");
            }

            List<File> apkFiles = new ArrayList<>(sourceSplitPaths.length + 1);
            apkFiles.add(baseApk);
            for (String splitPath : sourceSplitPaths) {
                File splitApk = new File(splitPath);
                if (!splitApk.isFile() || !splitApk.canRead()) {
                    return result.installError(packageName,
                            "An installed split APK is not readable: " + splitApk);
                }
                apkFiles.add(splitApk);
            }
            if (!AbiUtils.isSupport(apkFiles)) {
                String label = applicationInfo.loadLabel(packageManager).toString();
                return result.installError(packageName, label + "[" + packageName + "]\n"
                        + (BlackBoxCore.is64Bit()
                        ? "The box does not support 32-bit Application"
                        : "The box does not support 64-bit Application"));
            }

            BPackageSettings existing = mPackages.get(packageName);
            if (existing != null && !existing.getInstalled(userId)
                    && existing.installOption.flags == option.flags
                    && existing.pkg.mVersionCode == packageInfo.versionCode
                    && Objects.equals(existing.pkg.mVersionName, packageInfo.versionName)
                    && Arrays.equals(existing.pkg.splitNames, splitNames)
                    && hasCompleteApkSet(existing.pkg, apkFiles)) {
                // APKs and native libraries are shared by every virtual user.
                // Adding a copy must not delete/recreate those files beneath
                // processes that already have the package loaded.
                int status = new top.niunaijun.blackbox.core.system.pm.installer.CreateUserExecutor()
                        .exec(existing, option, userId);
                if (status != 0) {
                    return result.installError(packageName, "create copy data error.");
                }
                result.packageName = packageName;
                synchronized (mPackages) {
                    existing.setInstalled(true, userId);
                    existing.save();
                }
                onPackageInstalled(packageName, userId);
                return result;
            }

            Intent launcherIntent = new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setPackage(packageName);
            List<ResolveInfo> entryPointFilters = new ArrayList<>();
            entryPointFilters.addAll(packageManager.queryIntentActivities(
                    launcherIntent, PackageManager.GET_RESOLVED_FILTER));
            Intent infoIntent = new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_INFO)
                    .setPackage(packageName);
            entryPointFilters.addAll(packageManager.queryIntentActivities(
                    infoIntent, PackageManager.GET_RESOLVED_FILTER));

            BPackage packageModel = new BPackage(packageInfo, splitNames,
                    sourceSplitPaths, entryPointFilters);
            result.packageName = packageName;
            BPackageSettings packageSettings = mSettings.getPackageLPw(packageName, packageModel, option);
            // A real code replacement affects all copies, not only the target
            // user. Stop every reader before the installer removes shared APKs.
            if (existing != null) {
                for (int installedUserId : existing.getUserIds()) {
                    if (!stopPackageProcesses(packageName, installedUserId)) {
                        return result.installError(packageName,
                                "Existing clone processes did not stop; the shared APK was not replaced.");
                    }
                }
            }
            if (!stopPackageProcesses(packageName, userId)) {
                return result.installError(packageName,
                        "Existing clone processes did not stop; the shared APK was not replaced.");
            }

            int installStatus = BPackageInstallerService.get()
                    .installPackageAsUser(packageSettings, userId);
            if (installStatus == CopyExecutor.ERROR_NO_SPACE) {
                return result.installError(packageName,
                        "Not enough free device storage to copy this app. Free storage and retry.");
            }
            if (installStatus < 0) {
                return result.installError(packageName, "install apk error.");
            }
            synchronized (mPackages) {
                packageSettings.setInstalled(true, userId);
                packageSettings.save();
            }
            mComponentResolver.removeAllComponents(packageSettings.pkg);
            mComponentResolver.addAllComponents(packageSettings.pkg);
            mSettings.scanPackage(packageName);
            onPackageInstalled(packageName, userId);
            return result;
        } catch (PackageManager.NameNotFoundException e) {
            return result.installError(packageName, "App is not installed on the host device.");
        } catch (Throwable t) {
            String detail = t.getMessage();
            String message = "Virtual package install failed: " + t.getClass().getSimpleName()
                    + (detail == null || detail.isEmpty() ? "" : ": " + detail);
            return result.installError(packageName, message);
        }
    }

    private static boolean hasCompleteApkSet(BPackage pkg, List<File> sourceApks) {
        String[] splits = pkg.splitCodePaths == null ? new String[0] : pkg.splitCodePaths;
        if (sourceApks.size() != splits.length + 1 || pkg.baseCodePath == null) {
            return false;
        }
        for (int i = 0; i < sourceApks.size(); i++) {
            String path = i == 0 ? pkg.baseCodePath : splits[i - 1];
            if (path == null) return false;
            File copiedApk = new File(path);
            if (!copiedApk.isFile() || copiedApk.length() != sourceApks.get(i).length()) {
                return false;
            }
        }
        return true;
    }

    private PackageParser.Package parserApk(String file) {
        // Android 14+ (API 33+): PackageParser is removed. Use PackageParserFix.
        if (top.niunaijun.blackbox.utils.compat.PackageParserFix.needsFix()) {
            return parserApkCompat(file);
        }
        try {
            PackageParser parser = PackageParserCompat.createParser(new File(file));
            PackageParser.Package aPackage = PackageParserCompat.parsePackage(parser, new File(file), 0);
            PackageParserCompat.collectCertificates(parser, aPackage, 0);
            return aPackage;
        } catch (Throwable t) {
            t.printStackTrace();
        }
        return null;
    }

    /**
     * API 33+ replacement using pure reflection — avoids all PackageParser
     * inner classes (Activity, Service, etc.) which are also removed in API 34+.
     */
    private PackageParser.Package parserApkCompat(String file) {
        try {
            android.content.pm.PackageInfo pi =
                top.niunaijun.blackbox.utils.compat.PackageParserFix.parseApk(
                    BlackBoxCore.getContext(), file);
            if (pi == null) return null;

            // Instantiate PackageParser.Package via reflection (still exists as stub in API 33/34)
            Class<?> pkgClass = Class.forName("android.content.pm.PackageParser$Package");
            java.lang.reflect.Constructor<?> ctor = pkgClass.getDeclaredConstructor(String.class);
            ctor.setAccessible(true);
            PackageParser.Package pkg = (PackageParser.Package) ctor.newInstance(pi.packageName);

            // applicationInfo
            pkg.applicationInfo = pi.applicationInfo;

            // mSignatures — set via reflection (field may be private)
            android.content.pm.Signature[] sigs =
                top.niunaijun.blackbox.utils.compat.PackageParserFix.getSignatures(pi);
            try {
                java.lang.reflect.Field sigField = pkgClass.getDeclaredField("mSignatures");
                sigField.setAccessible(true);
                sigField.set(pkg, sigs);
            } catch (Exception e) {
                Slog.w(TAG, "mSignatures field not found: " + e.getMessage());
            }

            // requestedPermissions
            if (pi.requestedPermissions != null) {
                for (String perm : pi.requestedPermissions) {
                    pkg.requestedPermissions.add(perm);
                }
            }

            // Components via BPackageManagerService helper using PackageInfo directly
            // We inject them via the BPackage path which accepts PackageInfo on API 33+
            Slog.d(TAG, "parserApkCompat OK: " + pi.packageName + " sigs=" + sigs.length);
            return pkg;
        } catch (Throwable t) {
            Slog.e(TAG, "parserApkCompat failed: " + t.getMessage());
            t.printStackTrace();
            return null;
        }
    }

    static String fixProcessName(String defProcessName, String processName) {
        if (processName == null) {
            return defProcessName;
        }
        return processName;
    }

    
    private int updateFlags(int flags, int userId) {
        if ((flags & (PackageManager.MATCH_DIRECT_BOOT_UNAWARE
                | PackageManager.MATCH_DIRECT_BOOT_AWARE)) != 0) {
            
            
            
        } else {
            
            flags |= PackageManager.MATCH_DIRECT_BOOT_AWARE | MATCH_DIRECT_BOOT_UNAWARE;
        }
        return flags;
    }

    public int getAppId(String packageName) {
        BPackageSettings bPackageSettings = mPackages.get(packageName);
        if (bPackageSettings != null)
            return bPackageSettings.appId;
        return -1;
    }

    Settings getSettings() {
        return mSettings;
    }

    public void addPackageMonitor(PackageMonitor monitor) {
        mPackageMonitors.add(monitor);
    }

    public void removePackageMonitor(PackageMonitor monitor) {
        mPackageMonitors.remove(monitor);
    }

    void onPackageUninstalled(String packageName, boolean isRemove, int userId) {
        for (PackageMonitor packageMonitor : mPackageMonitors) {
            packageMonitor.onPackageUninstalled(packageName, isRemove, userId);
        }
        Slog.d(TAG, "onPackageUninstalled: " + packageName + ", userId: " + userId);
    }

    void onPackageInstalled(String packageName, int userId) {
        for (PackageMonitor packageMonitor : mPackageMonitors) {
            packageMonitor.onPackageInstalled(packageName, userId);
        }
        Slog.d(TAG, "onPackageInstalled: " + packageName + ", userId: " + userId);
    }

    public BPackageSettings getBPackageSetting(String packageName) {
        return mPackages.get(packageName);
    }

    public List<BPackageSettings> getBPackageSettings() {
        return new ArrayList<>(mPackages.values());
    }

    @Override
    public void systemReady() {
        mSettings.scanPackage();
        for (BPackageSettings value : mPackages.values()) {
            mComponentResolver.removeAllComponents(value.pkg);
            mComponentResolver.addAllComponents(value.pkg);
        }
    }
}
