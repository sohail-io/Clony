package top.niunaijun.blackbox.app.dispatcher;

import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.IBinder;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.entity.ServiceRecord;
import top.niunaijun.blackbox.entity.AppConfig;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.entity.UnbindRecord;
import top.niunaijun.blackbox.proxy.record.ProxyServiceRecord;

import static android.app.Service.START_NOT_STICKY;



public class AppServiceDispatcher {
    public static final String TAG = "AppServiceDispatcher";

    private static final String GMS_INTENT_OPERATION_SERVICE =
            "com.google.android.gms.chimera.GmsIntentOperationService";
    private static final String CHIMERA_NEW_MODULE_ACTION =
            "com.google.android.chimera.IntentOperation.NEW_MODULE";

    private static final AppServiceDispatcher sServiceDispatcher = new AppServiceDispatcher();

    private final Map<Intent.FilterComparison, ServiceRecord> mService = new ConcurrentHashMap<>();
    private final Map<Integer, PendingGoogleCheckin> mPendingGoogleCheckins =
            new ConcurrentHashMap<>();
    private final Set<Integer> mGoogleIntentOperationModuleReadyUsers =
            ConcurrentHashMap.newKeySet();

    public static AppServiceDispatcher get() {
        return sServiceDispatcher;
    }

    private final Handler mHandler = BlackBoxCore.get().getHandler();

    public IBinder onBind(Intent proxyIntent) {
        ProxyServiceRecord serviceRecord = ProxyServiceRecord.create(proxyIntent);
        Intent intent = serviceRecord.mServiceIntent;
        ServiceInfo serviceInfo = serviceRecord.mServiceInfo;

        if (intent == null || serviceInfo == null)
            return null;



        Service service = getOrCreateService(serviceRecord);
        if (service == null)
            return null;
        intent.setExtrasClassLoader(service.getClassLoader());

        ServiceRecord record = findRecord(intent);
        record.incrementAndGetBindCount(intent);
        if (record.hasBinder(intent)) {
            if (record.isRebind()) {
                service.onRebind(intent);
                record.setRebind(false);
            }
            return record.getBinder(intent);
        }

        try {
            IBinder iBinder = service.onBind(intent);
            record.addBinder(intent, iBinder);
            return iBinder;
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return null;
    }

    public int onStartCommand(Intent proxyIntent, int flags, int startId) {
        ProxyServiceRecord stubRecord = ProxyServiceRecord.create(proxyIntent);
        if (stubRecord.mServiceIntent == null || stubRecord.mServiceInfo == null) {
            return START_NOT_STICKY;
        }

        boolean googleCheckin = isGoogleCheckinStart(stubRecord.mServiceIntent);
        boolean googleIntentOperationModuleReady = isGoogleIntentOperationModuleReady(
                stubRecord.mServiceInfo, stubRecord.mServiceIntent);
        if (googleIntentOperationModuleReady) {
            mGoogleIntentOperationModuleReadyUsers.add(stubRecord.mUserId);
            Slog.i(TAG, "Google check-in proxy event=module_ready userId="
                    + stubRecord.mUserId);
        }
        if (googleCheckin) {
            Slog.i(TAG, "Google check-in proxy event=delivery userId=" + stubRecord.mUserId
                    + " service=" + stubRecord.mServiceInfo.name
                    + " action=" + stubRecord.mServiceIntent.getAction()
                    + " categories=" + stubRecord.mServiceIntent.getCategories()
                    + " chimeraBinder=" + hasChimeraIsolationBinder(stubRecord.mServiceIntent)
                    + " extras=" + (stubRecord.mServiceIntent.getExtras() == null ? null
                    : stubRecord.mServiceIntent.getExtras().keySet()));
        }

        Service service = getOrCreateService(stubRecord);
        if (service == null) {
            if (googleCheckin) {
                Slog.e(TAG, "Google check-in proxy event=service_unavailable userId="
                        + stubRecord.mUserId + " service=" + stubRecord.mServiceInfo.name);
            }
            return START_NOT_STICKY;
        }
        stubRecord.mServiceIntent.setExtrasClassLoader(service.getClassLoader());
        ServiceRecord record = findRecord(stubRecord.mServiceIntent);
        synchronized (record) {
            record.setStartId(stubRecord.mStartId);
            record.setProxyIntent(proxyIntent, stubRecord.mUserId);
        }
        logInstagramServiceEvent("start", stubRecord.mServiceIntent, stubRecord.mStartId);
        try {
            int i = service.onStartCommand(stubRecord.mServiceIntent, flags, stubRecord.mStartId);
            if (googleCheckin) {
                Slog.i(TAG, "Google check-in proxy event=service_returned userId="
                        + stubRecord.mUserId + " service=" + stubRecord.mServiceInfo.name
                        + " result=" + i);
                if (i == Service.START_REDELIVER_INTENT) {
                    rememberGoogleCheckin(stubRecord.mServiceIntent, stubRecord.mUserId);
                    if (mGoogleIntentOperationModuleReadyUsers.contains(stubRecord.mUserId)) {
                        retryPendingGoogleCheckin(stubRecord.mUserId);
                    }
                }
            }
            BlackBoxCore.getBActivityManager().onStartCommand(proxyIntent, stubRecord.mUserId);
            if (googleIntentOperationModuleReady) {
                retryPendingGoogleCheckin(stubRecord.mUserId);
            }
            return i;
        } catch (Throwable e) {
            if (googleCheckin) {
                Slog.e(TAG, "Google check-in proxy event=service_exception userId="
                        + stubRecord.mUserId + " service=" + stubRecord.mServiceInfo.name, e);
            }
            e.printStackTrace();
        }
        return START_NOT_STICKY;
    }

    private PendingGoogleCheckin rememberGoogleCheckin(Intent intent, int userId) {
        PendingGoogleCheckin existing = mPendingGoogleCheckins.get(userId);
        if (existing != null) {
            return existing;
        }
        PendingGoogleCheckin pending = new PendingGoogleCheckin(new Intent(intent), userId);
        PendingGoogleCheckin raced = mPendingGoogleCheckins.putIfAbsent(userId, pending);
        if (raced != null) {
            return raced;
        }
        pending.expiration = () -> mPendingGoogleCheckins.remove(userId, pending);
        mHandler.postDelayed(pending.expiration, 9000L);
        return pending;
    }

    private static boolean isGoogleIntentOperationModuleReady(ServiceInfo serviceInfo,
                                                               Intent intent) {
        return serviceInfo != null && intent != null
                && GMS_INTENT_OPERATION_SERVICE.equals(serviceInfo.name)
                && CHIMERA_NEW_MODULE_ACTION.equals(intent.getAction());
    }

    private void retryPendingGoogleCheckin(int userId) {
        PendingGoogleCheckin pending = mPendingGoogleCheckins.get(userId);
        if (pending == null || !pending.markRetried()) {
            return;
        }
        mHandler.post(() -> {
            if (mPendingGoogleCheckins.get(userId) != pending) {
                return;
            }
            try {
                Slog.i(TAG, "Google check-in proxy event=retry_after_module_ready userId="
                        + userId);
                BlackBoxCore.getBActivityManager().startService(
                        new Intent(pending.intent), null, false, userId);
            } catch (Throwable error) {
                Slog.e(TAG, "Google check-in proxy event=retry_failed userId=" + userId,
                        error);
            }
        });
    }

    public void onGoogleCheckinCompleted(int userId) {
        PendingGoogleCheckin pending = mPendingGoogleCheckins.remove(userId);
        if (pending != null && pending.expiration != null) {
            mHandler.removeCallbacks(pending.expiration);
            Slog.i(TAG, "Google check-in proxy event=retry_cancelled userId=" + userId);
        }
    }

    private static final class PendingGoogleCheckin {
        final Intent intent;
        final int userId;
        Runnable expiration;
        private boolean retried;

        PendingGoogleCheckin(Intent intent, int userId) {
            this.intent = intent;
            this.userId = userId;
        }

        synchronized boolean markRetried() {
            if (retried) return false;
            retried = true;
            return true;
        }
    }

    private static boolean isGoogleCheckinStart(Intent intent) {
        return intent != null
                && "com.google.android.gms".equals(BActivityThread.getAppPackageName())
                && "com.google.android.gms.checkin.CHECKIN_START_ACTION".equals(intent.getAction());
    }

    private static boolean hasChimeraIsolationBinder(Intent intent) {
        try {
            return intent != null && intent.getExtras() != null
                    && intent.getExtras().containsKey("__chimera_isolation_binder");
        } catch (Throwable ignored) {
            return false;
        }
    }

    public void onDestroy() {
        if (mService.size() > 0) {
            for (ServiceRecord record : mService.values()) {
                try {
                    record.getService().onDestroy();
                } catch (Throwable e) {
                    e.printStackTrace();
                }
            }
        }
        mService.clear();

    }

    public void onConfigurationChanged(Configuration newConfig) {
        if (mService.size() > 0) {
            for (ServiceRecord record : mService.values()) {
                try {
                    record.getService().onConfigurationChanged(newConfig);
                } catch (Throwable e) {
                    e.printStackTrace();
                }
            }
        }

    }

    public void onLowMemory() {
        if (mService.size() > 0) {
            for (ServiceRecord record : mService.values()) {
                try {
                    record.getService().onLowMemory();
                } catch (Throwable e) {
                    e.printStackTrace();
                }
            }
        }

    }

    public void onTrimMemory(int level) {
        if (mService.size() > 0) {
            for (ServiceRecord record : mService.values()) {
                try {
                    record.getService().onTrimMemory(level);
                } catch (Throwable e) {
                    e.printStackTrace();
                }
            }
        }
        
    }

    public boolean onUnbind(Intent proxyIntent) {
        ProxyServiceRecord stubRecord = ProxyServiceRecord.create(proxyIntent);
        if (stubRecord.mServiceIntent == null || stubRecord.mServiceInfo == null) {
            return false;
        }
        Intent intent = stubRecord.mServiceIntent;

        try {
            UnbindRecord unbindRecord = BlackBoxCore.getBActivityManager().onServiceUnbind(proxyIntent, BlackBoxCore.getUserId());
            if (unbindRecord == null)
                return false;

            Service service = getOrCreateService(stubRecord);
            if (service == null)
                return false;

            stubRecord.mServiceIntent.setExtrasClassLoader(service.getClassLoader());

            ServiceRecord record = findRecord(intent);

            boolean destroy = unbindRecord.getStartId() == 0;
            if (destroy || record.decreaseConnectionCount(intent)) {
                boolean b = service.onUnbind(intent);
                if (destroy) {
                    destroyService(intent, record, proxyIntent, BlackBoxCore.getUserId());
                }
                record.setRebind(true);

            }
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return false;
    }

    public IBinder peekService(Intent intent) {
        ServiceRecord record = findRecord(intent);
        if (record == null) {
            return null;
        }
        return record.getBinder(intent);
    }

    public void stopService(Intent intent) {
        if (intent == null)
            return;
        ServiceRecord record = findRecord(intent);
        if (record == null)
            return;
        if (record.getService() != null) {
            boolean destroy = record.getStartId() > 0;
            try {
                if (destroy) {
                    final int stoppedStartId = record.getStartId();
                    synchronized (record) {
                        record.setStartId(0);
                    }
                    logInstagramServiceEvent("stop-scheduled", intent, stoppedStartId);
                    mHandler.post(() -> {
                        // A new start may arrive before this queued destroy runs.
                        // In that case keep this same service instance alive; a
                        // stale onDestroy followed by WorkManager's onStartCommand
                        // leaves LifecycleService in DESTROYED state and crashes
                        // Instagram after a media upload completes.
                        if (record.getStartId() != 0) {
                            logInstagramServiceEvent("stop-cancelled-after-restart", intent,
                                    record.getStartId());
                            return;
                        }
                        Intent latestProxyIntent = record.getProxyIntent();
                        destroyService(intent, record, latestProxyIntent, record.getUserId());
                    });
                }
            } catch (Throwable e) {
                e.printStackTrace();
            }
        }
    }

    private ServiceRecord findRecord(Intent intent) {
        return mService.get(new Intent.FilterComparison(intent));
    }

    private boolean destroyService(Intent serviceIntent, ServiceRecord expectedRecord,
                                   Intent serverIntent, int userId) {
        Intent.FilterComparison key = new Intent.FilterComparison(serviceIntent);
        synchronized (expectedRecord) {
            // The service is only eligible for destruction after the latest start
            // was stopped. Serialize this check with onStartCommand's start-ID write.
            if (expectedRecord.getStartId() != 0 || !mService.remove(key, expectedRecord)) {
                return false;
            }
        }
        logInstagramServiceEvent("destroy", serviceIntent, expectedRecord.getStartId());
        try {
            expectedRecord.getService().onDestroy();
        } catch (Throwable error) {
            Slog.w(TAG, "Virtual service onDestroy failed: " + serviceIntent, error);
        } finally {
            if (serverIntent != null) {
                BlackBoxCore.getBActivityManager().onServiceDestroy(serverIntent, userId);
            }
        }
        return true;
    }

    private static void logInstagramServiceEvent(String event, Intent intent, int startId) {
        if ("com.instagram.android".equals(BActivityThread.getAppPackageName())) {
            Slog.i(TAG, "Instagram service event=" + event + " component="
                    + (intent == null ? "unknown" : intent.getComponent())
                    + " startId=" + startId);
        }
    }

    private Service getOrCreateService(ProxyServiceRecord proxyServiceRecord) {
        Intent intent = proxyServiceRecord.mServiceIntent;
        ServiceInfo serviceInfo = proxyServiceRecord.mServiceInfo;
        IBinder token = proxyServiceRecord.mToken;

        ServiceRecord record = findRecord(intent);
        if (record != null && record.getService() != null) {
            return record.getService();
        }
        Service service;
        try {
            BActivityThread thread = BlackBoxCore.currentActivityThread();
            AppConfig config = BActivityThread.getAppConfig();
            if (config == null) {
                AppConfig expected = proxyServiceRecord.mAppConfig;
                if (expected != null) validateServiceConfig(expected, serviceInfo, proxyServiceRecord.mUserId);
                // Android may recreate a bound service without first invoking our
                // provider. Restore through the server so its PID/slot record is
                // refreshed too; never attach a stale owner token locally.
                if (expected != null && expected.processInstanceName != null) {
                    BlackBoxCore.getBActivityManager().restartProcessWithInstance(serviceInfo.packageName,
                            serviceInfo.processName, proxyServiceRecord.mUserId, expected.processInstanceName);
                } else {
                    BlackBoxCore.getBActivityManager().restartProcess(serviceInfo.packageName,
                            serviceInfo.processName, proxyServiceRecord.mUserId);
                }
                config = BActivityThread.getAppConfig();
            }
            validateServiceConfig(config, serviceInfo, proxyServiceRecord.mUserId);
            service = thread.createService(serviceInfo, token, intent);
            if (service == null) throw new IllegalStateException("Virtual service creation returned null");
        } catch (Throwable error) {
            Slog.e(TAG, "service_start_failed package=" + serviceInfo.packageName
                    + " process=" + serviceInfo.processName + " userId=" + proxyServiceRecord.mUserId, error);
            mService.remove(new Intent.FilterComparison(intent));
            BlackBoxCore.getBActivityManager().onServiceDestroy(makeProxyIntent(proxyServiceRecord), proxyServiceRecord.mUserId);
            return null; // Android delivers onNullBinding, rather than leaving a pending bind.
        }
        record = new ServiceRecord();
        record.setService(service);
        mService.put(new Intent.FilterComparison(intent), record);
        return service;
    }
    private static Intent makeProxyIntent(ProxyServiceRecord record) {
        Intent intent = new Intent();
        ProxyServiceRecord.saveStub(intent, record.mServiceIntent, record.mServiceInfo,
                record.mToken, record.mUserId, record.mStartId, record.mInstanceName);
        return intent;
    }

    public static void validateServiceConfig(AppConfig config, ServiceInfo service, int userId) {
        if (config == null || service == null || config.userId != userId
                || !java.util.Objects.equals(config.packageName, service.packageName)) {
            throw new IllegalStateException("Service process configuration does not match its virtual package/user"
                    + ": expected package=" + (service == null ? "null" : service.packageName)
                    + " process=" + (service == null ? "null" : service.processName)
                    + " userId=" + userId
                    + ", actual package=" + (config == null ? "null" : config.packageName)
                    + " process=" + (config == null ? "null" : config.processName)
                    + " userId=" + (config == null ? "null" : config.userId)
                    + " bpid=" + (config == null ? "null" : config.bpid));
        }
        if (!java.util.Objects.equals(config.processName, service.processName)) {
            if (top.niunaijun.blackbox.core.GmsCore.canCoalesceServiceProcess(service.packageName)) {
                // GMS/GSF keep sibling service processes in the same package and
                // virtual user. Reuse this loaded package context instead of
                // dropping account preflight when a sibling slot is already bound.
                Slog.w(TAG, "service_process_coalesced package=" + service.packageName
                        + " expectedProcess=" + service.processName
                        + " actualProcess=" + config.processName
                        + " userId=" + userId);
                return;
            }
            throw new IllegalStateException("Service process configuration does not match its virtual process"
                    + ": expected package=" + service.packageName
                    + " process=" + service.processName
                    + " userId=" + userId
                    + ", actual package=" + config.packageName
                    + " process=" + config.processName
                    + " userId=" + config.userId
                    + " bpid=" + config.bpid);
        }
    }

}
