package top.niunaijun.blackbox.core.system.am;

import android.annotation.SuppressLint;
import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.IBinder;
import android.os.RemoteException;
import android.util.Log;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.IEmpty;
import top.niunaijun.blackbox.core.system.BProcessManagerService;
import top.niunaijun.blackbox.core.system.ProcessRecord;
import top.niunaijun.blackbox.core.system.pm.BPackageManagerService;
import top.niunaijun.blackbox.entity.UnbindRecord;
import top.niunaijun.blackbox.entity.am.RunningServiceInfo;
import top.niunaijun.blackbox.proxy.ProxyManifest;
import top.niunaijun.blackbox.proxy.record.ProxyServiceRecord;


@SuppressLint("NewApi")
public class ActiveServices {
    public static final String TAG = "ActiveServices";
    private static final String CHROMIUM_NATIVE_ONLY_SERVICE_PREFIX =
            "org.chromium.content.app.NativeOnlySandboxedProcessService";
    private static final String CHROMIUM_JAVA_SANDBOX_SERVICE_PREFIX =
            "org.chromium.content.app.SandboxedProcessService";

    private final Map<ServiceKey, RunningServiceRecord> mRunningServiceRecords = new HashMap<>();
    private final Map<IBinder, RunningServiceRecord> mRunningTokens = new HashMap<>();
    private final Map<IBinder, ConnectedServiceRecord> mConnectedServices = new HashMap<>();

    public ComponentName startService(Intent intent, String resolvedType, boolean requireForeground, int userId) {
        ResolveInfo resolveInfo = resolveService(intent, resolvedType, userId);
        if (resolveInfo == null)
            return null;

        ServiceInfo serviceInfo = resolveInfo.serviceInfo;
        ProcessRecord processRecord = BProcessManagerService.get().startProcessLocked(serviceInfo.packageName, serviceInfo.processName, userId, -1, Binder.getCallingPid());

        if (processRecord == null) {
            throw new RuntimeException("Unable to create " + serviceInfo.name);
        }

        RunningServiceRecord runningServiceRecord = getOrCreateRunningServiceRecord(intent);
        runningServiceRecord.mServiceInfo = serviceInfo;

        runningServiceRecord.getAndIncrementStartId();
        final Intent stubServiceIntent = createStubServiceIntent(
                intent, serviceInfo, processRecord, runningServiceRecord, null);
        try {
            ComponentName proxyService = BlackBoxCore.getContext().startService(stubServiceIntent);
            if (proxyService == null) {
                Log.e(TAG, "service_start_dispatch_failed package=" + serviceInfo.packageName
                        + " service=" + serviceInfo.name + " process=" + serviceInfo.processName
                        + " userId=" + userId + " reason=host_proxy_not_started");
                onServiceDestroy(stubServiceIntent, userId);
                return null;
            }
            Log.i(TAG, "service_start_dispatched package=" + serviceInfo.packageName
                    + " service=" + serviceInfo.name + " process=" + serviceInfo.processName
                    + " userId=" + userId + " proxy=" + proxyService.flattenToShortString());
        } catch (Throwable error) {
            Log.e(TAG, "service_start_dispatch_failed package=" + serviceInfo.packageName
                    + " service=" + serviceInfo.name + " process=" + serviceInfo.processName
                    + " userId=" + userId, error);
            onServiceDestroy(stubServiceIntent, userId);
            return null;
        }
        return new ComponentName(serviceInfo.packageName, serviceInfo.name);
    }

    public int stopService(Intent intent, String resolvedType, int userId) {
        return stopService(intent, resolvedType, userId, null);
    }

    private int stopService(Intent intent, String resolvedType, int userId, String processInstanceName) {

        synchronized (mRunningServiceRecords) {
            RunningServiceRecord runningServiceRecord = findRunningServiceRecord(intent, processInstanceName);
            if (runningServiceRecord == null) {
                return 0;
            }
            if (runningServiceRecord.mBindCount.get() > 0) {
                Log.d(TAG, "There are also connections");
                return 0;
            }
            runningServiceRecord.mStartId.set(0);
            ResolveInfo resolveInfo = resolveService(intent, resolvedType, userId);
            if (resolveInfo == null)
                return 0;
            ServiceInfo serviceInfo = resolveInfo.serviceInfo;
            boolean isolatedProcess = (serviceInfo.flags & ServiceInfo.FLAG_ISOLATED_PROCESS) != 0;
            String isolatedInstance = isolatedProcess ? processInstanceName : null;
            ProcessRecord processRecord = BProcessManagerService.get().startProcessLocked(
                    serviceInfo.packageName, serviceInfo.processName, userId, -1,
                    Binder.getCallingPid(), isolatedInstance);
            if (processRecord == null) {
                return 0;
            }
            try {
                processRecord.bActivityThread.stopService(intent);
            } catch (RemoteException ignored) {
            }
        }
        return 0;
    }

    public Intent bindService(Intent intent, final IBinder binder, String resolvedType, int userId) {
        return bindService(intent, binder, resolvedType, userId, null);
    }

    public Intent bindService(Intent intent, final IBinder binder, String resolvedType, int userId,
                              String processInstanceName) {
        ResolveInfo resolveInfo = resolveService(intent, resolvedType, userId);
        if (resolveInfo == null)
            return intent;
        ServiceInfo serviceInfo = resolveInfo.serviceInfo;
        boolean isolatedProcess = (serviceInfo.flags & ServiceInfo.FLAG_ISOLATED_PROCESS) != 0;
        String isolatedInstance = isolatedProcess ? processInstanceName : null;
        if (processInstanceName != null) {
            Log.i(TAG, "service_instance_route package=" + serviceInfo.packageName
                    + " isolated=" + isolatedProcess
                    + " instance=" + processInstanceName
                    + " result=" + (isolatedInstance == null ? "shared" : "separate_process"));
        }
        ProcessRecord processRecord = BProcessManagerService.get().startProcessLocked(
                serviceInfo.packageName,
                serviceInfo.processName,
                userId,
                -1, Binder.getCallingPid(), isolatedInstance);

        if (processRecord == null) {
            throw new RuntimeException("Unable to create " + serviceInfo.name);
        }

        RunningServiceRecord runningServiceRecord;
        synchronized (mRunningServiceRecords) {
            runningServiceRecord = getOrCreateRunningServiceRecord(intent, isolatedInstance);
            runningServiceRecord.mServiceInfo = serviceInfo;

            if (binder != null) {
                ConnectedServiceRecord connectedService = mConnectedServices.get(binder);
                boolean isBound = false;
                if (connectedService != null) {
                    isBound = true;
                } else {
                    connectedService = new ConnectedServiceRecord();
                    try {
                        binder.linkToDeath(new IBinder.DeathRecipient() {
                            @Override
                            public void binderDied() {
                                binder.unlinkToDeath(this, 0);
                                mConnectedServices.remove(binder);
                            }
                        }, 0);
                    } catch (RemoteException e) {
                        e.printStackTrace();
                    }
                    connectedService.mIBinder = binder;
                    connectedService.mIntent = intent;
                    connectedService.mInstanceName = isolatedInstance;
                    mConnectedServices.put(binder, connectedService);
                }

                if (!isBound) {
                    runningServiceRecord.incrementBindCountAndGet();
                }
                runningServiceRecord.mConnectedServiceRecord = connectedService;
            }
        }
        return createStubServiceIntent(intent, serviceInfo, processRecord, runningServiceRecord, isolatedInstance);
    }

    public void unbindService(IBinder binder, int userId) {
        ConnectedServiceRecord connectedService = mConnectedServices.get(binder);
        if (connectedService == null) {
            return;
        }
        RunningServiceRecord runningServiceRecord = getOrCreateRunningServiceRecord(
                connectedService.mIntent, connectedService.mInstanceName);
        runningServiceRecord.mConnectedServiceRecord = null;
        runningServiceRecord.mBindCount.decrementAndGet();
        mConnectedServices.remove(binder);
    }

    public void stopServiceToken(ComponentName className, IBinder token, int userId) {
        RunningServiceRecord runningServiceByToken = findRunningServiceByToken(token);
        if (runningServiceByToken != null) {
            stopService(runningServiceByToken.mIntent, null, userId, runningServiceByToken.mInstanceName);
        }
    }

    public void onStartCommand(Intent proxyIntent, int userId) {
    }

    public void onServiceDestroy(Intent proxyIntent, int userId) {
        if (proxyIntent == null)
            return;
        ProxyServiceRecord proxyServiceRecord = ProxyServiceRecord.create(proxyIntent);
        String processInstanceName = proxyServiceRecord.mInstanceName;
        if (proxyServiceRecord.mServiceIntent != null) {
            proxyIntent = proxyServiceRecord.mServiceIntent;
        }
        RunningServiceRecord remove = mRunningServiceRecords.remove(new ServiceKey(proxyIntent, processInstanceName));
        if (remove != null) {
            mRunningTokens.remove(remove);
            mConnectedServices.values().removeIf(connection ->
                    new Intent.FilterComparison(connection.mIntent).equals(new Intent.FilterComparison(remove.mIntent))
                            && Objects.equals(connection.mInstanceName, remove.mInstanceName));
        }
    }

    public UnbindRecord onServiceUnbind(Intent proxyIntent, int userId) throws RemoteException {
        if (proxyIntent == null)
            return null;
        ProxyServiceRecord proxyServiceRecord = ProxyServiceRecord.create(proxyIntent);
        ComponentName component = proxyServiceRecord.mServiceIntent.getComponent();

        RunningServiceRecord runningServiceRecord = findRunningServiceRecord(
                proxyServiceRecord.mServiceIntent, proxyServiceRecord.mInstanceName);
        if (runningServiceRecord == null)
            return null;
        UnbindRecord record = new UnbindRecord();
        record.setComponentName(component);
        record.setBindCount(runningServiceRecord.mBindCount.get());
        record.setStartId(runningServiceRecord.mStartId.get());
        return record;
    }

    private Intent createStubServiceIntent(Intent targetIntent, ServiceInfo serviceInfo, ProcessRecord processRecord,
                                           RunningServiceRecord runningServiceRecord, String processInstanceName) {
        Intent stub = new Intent();
        ComponentName stubComp = new ComponentName(BlackBoxCore.getHostPkg(), ProxyManifest.getProxyService(processRecord.bpid));
        stub.setComponent(stubComp);
        stub.setAction(UUID.randomUUID().toString());
        ProxyServiceRecord.saveStub(stub, targetIntent, serviceInfo, runningServiceRecord, processRecord.userId,
                runningServiceRecord.mStartId.get(), processInstanceName);
        stub.putExtra(top.niunaijun.blackbox.entity.AppConfig.KEY, processRecord.getClientConfig().toBundle());
        return stub;
    }

    private RunningServiceRecord getOrCreateRunningServiceRecord(Intent intent) {
        return getOrCreateRunningServiceRecord(intent, null);
    }

    private RunningServiceRecord getOrCreateRunningServiceRecord(Intent intent, String processInstanceName) {
        RunningServiceRecord runningServiceRecord = findRunningServiceRecord(intent, processInstanceName);
        if (runningServiceRecord == null) {
            runningServiceRecord = new RunningServiceRecord(processInstanceName);
            runningServiceRecord.mIntent = intent;
            mRunningServiceRecords.put(new ServiceKey(intent, processInstanceName), runningServiceRecord);
            mRunningTokens.put(runningServiceRecord, runningServiceRecord);
        }
        return runningServiceRecord;
    }

    private RunningServiceRecord findRunningServiceRecord(Intent intent) {
        return findRunningServiceRecord(intent, null);
    }

    private RunningServiceRecord findRunningServiceRecord(Intent intent, String processInstanceName) {
        return mRunningServiceRecords.get(new ServiceKey(intent, processInstanceName));
    }

    private RunningServiceRecord findRunningServiceByToken(IBinder token) {
        return mRunningTokens.get(token);
    }

    public RunningServiceInfo getRunningServiceInfo(String callerPackage, int userId) {
        ActivityManager manager = (ActivityManager)
                BlackBoxCore.getContext().getSystemService(Context.ACTIVITY_SERVICE);
        List<ActivityManager.RunningServiceInfo> runningServices = manager.getRunningServices(Integer.MAX_VALUE);
        Map<Integer, ActivityManager.RunningServiceInfo> serviceInfoMap = new HashMap<>();
        for (ActivityManager.RunningServiceInfo runningService : runningServices) {
            serviceInfoMap.put(runningService.pid, runningService);
        }

        RunningServiceInfo info = new RunningServiceInfo();
        for (RunningServiceRecord value : mRunningServiceRecords.values()) {
            ServiceInfo serviceInfo = value.mServiceInfo;
            ProcessRecord processRecord = BProcessManagerService.get().findProcessRecord(
                    callerPackage, serviceInfo.processName, userId, value.mInstanceName);
            if (processRecord == null)
                continue;
            ActivityManager.RunningServiceInfo runningServiceInfo = serviceInfoMap.get(processRecord.pid);
            if (runningServiceInfo != null) {
                runningServiceInfo.process = processRecord.processName;
                runningServiceInfo.service = new ComponentName(serviceInfo.packageName, serviceInfo.name);
                info.mRunningServiceInfoList.add(runningServiceInfo);
            }
        }
        return info;
    }

    public IBinder peekService(Intent intent, String resolvedType, int userId) {
        ResolveInfo resolveInfo = resolveService(intent, resolvedType, userId);
        if (resolveInfo == null)
            return null;
        ProcessRecord processRecord =
                BProcessManagerService.get().findProcessRecord(resolveInfo.serviceInfo.packageName, resolveInfo.serviceInfo.processName, userId);
        if (processRecord == null)
            return null;
        try {
            return processRecord.bActivityThread.peekService(intent);
        } catch (RemoteException e) {
            e.printStackTrace();
        }
        return null;
    }

    private ResolveInfo resolveService(Intent intent, String resolvedType, int userId) {
        ResolveInfo resolved = BPackageManagerService.get().resolveService(intent, 0, resolvedType, userId);
        if (resolved == null || resolved.serviceInfo == null) return resolved;

        ServiceInfo nativeService = resolved.serviceInfo;
        String className = nativeService.name;
        if (className == null || !className.startsWith(CHROMIUM_NATIVE_ONLY_SERVICE_PREFIX)) {
            return resolved;
        }

        String serviceIndex = className.substring(CHROMIUM_NATIVE_ONLY_SERVICE_PREFIX.length());
        if (serviceIndex.isEmpty() || !serviceIndex.matches("\\d+")) return resolved;

        ComponentName javaFallback = new ComponentName(
                nativeService.packageName,
                CHROMIUM_JAVA_SANDBOX_SERVICE_PREFIX + serviceIndex
        );
        ServiceInfo fallbackInfo = BPackageManagerService.get().getServiceInfo(javaFallback, 0, userId);
        if (fallbackInfo == null) {
            Log.w(TAG, "Native-only Chromium service has no Java fallback package=" +
                    nativeService.packageName + " service=" + className);
            return resolved;
        }

        Log.i(TAG, "Using Java sandbox-service fallback for Chromium native-only service package=" +
                nativeService.packageName + " service=" + className);
        intent.setComponent(javaFallback);
        resolved.serviceInfo = fallbackInfo;
        return resolved;
    }

    public static class RunningServiceRecord extends IEmpty.Stub {
        final String mInstanceName;
        
        private final AtomicInteger mStartId = new AtomicInteger(1);
        private final AtomicInteger mBindCount = new AtomicInteger(0);
        
        private ConnectedServiceRecord mConnectedServiceRecord;

        private ServiceInfo mServiceInfo;
        private Intent mIntent;

        RunningServiceRecord(String instanceName) {
            mInstanceName = instanceName;
        }

        public int getAndIncrementStartId() {
            return mStartId.getAndIncrement();
        }

        public int decrementBindCountAndGet() {
            return mBindCount.decrementAndGet();
        }

        public int incrementBindCountAndGet() {
            return mBindCount.incrementAndGet();
        }
    }

    public static class ConnectedServiceRecord {
        private IBinder mIBinder;
        private Intent mIntent;
        private String mInstanceName;
    }

    private static final class ServiceKey {
        private final Intent.FilterComparison mIntent;
        private final String mInstanceName;

        ServiceKey(Intent intent, String instanceName) {
            mIntent = new Intent.FilterComparison(intent);
            mInstanceName = instanceName;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof ServiceKey)) return false;
            ServiceKey key = (ServiceKey) other;
            return mIntent.equals(key.mIntent) && Objects.equals(mInstanceName, key.mInstanceName);
        }

        @Override
        public int hashCode() {
            return Objects.hash(mIntent, mInstanceName);
        }
    }
}
