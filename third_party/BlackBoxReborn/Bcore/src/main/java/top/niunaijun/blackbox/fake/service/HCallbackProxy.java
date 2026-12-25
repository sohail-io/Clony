package top.niunaijun.blackbox.fake.service;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ServiceInfo;
import android.os.Handler;
import android.os.IBinder;
import android.os.Message;
import android.os.Bundle;
import android.os.Build;
import android.util.Log;

import androidx.annotation.NonNull;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import black.android.app.ActivityThreadActivityClientRecordContext;
import black.android.app.BRActivityClient;
import black.android.app.BRActivityClientActivityClientControllerSingleton;
import black.android.app.BRActivityManagerNative;
import black.android.app.BRActivityThread;
import black.android.app.BRActivityThreadActivityClientRecord;
import black.android.app.BRActivityThreadCreateServiceData;
import black.android.app.BRResultInfo;
import black.android.app.BRIActivityManager;
import black.android.app.servertransaction.BRActivityResultItem;
import black.android.app.servertransaction.BRClientTransaction;
import black.android.app.servertransaction.BRLaunchActivityItem;
import black.android.app.servertransaction.LaunchActivityItemContext;
import black.android.os.BRHandler;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.IInjectHook;
import top.niunaijun.blackbox.proxy.ProxyManifest;
import top.niunaijun.blackbox.proxy.record.ProxyActivityRecord;
import top.niunaijun.blackbox.utils.PersistableUriGrant;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.BuildCompat;
import top.niunaijun.blackbox.utils.compat.BundleCompat;



public class HCallbackProxy implements IInjectHook, Handler.Callback {
    public static final String TAG = "HCallbackStub";
    private static final String AVATAR_FLOW_TAG = "AvatarFlowTrace";
    // ActivityThread.H message numbers used by Android 9 through Android 16.
    // Reading the corresponding hidden H fields is blocked for Clony's target SDK.
    private static final int EXECUTE_TRANSACTION = 159;
    private static final int CREATE_SERVICE = 114;
    private static final int LAUNCH_ACTIVITY = 100;
    private Handler.Callback mOtherCallback;
    private AtomicBoolean mBeing = new AtomicBoolean(false);

    private Handler.Callback getHCallback() {
        return BRHandler.get(getH()).mCallback();
    }

    private Handler getH() {
        Object currentActivityThread = BlackBoxCore.mainThread();
        return BRActivityThread.get(currentActivityThread).mH();
    }

    @Override
    public void injectHook() {
        mOtherCallback = getHCallback();
        if (mOtherCallback != null && (mOtherCallback == this || mOtherCallback.getClass().getName().equals(this.getClass().getName()))) {
            mOtherCallback = null;
        }
        BRHandler.get(getH())._set_mCallback(this);
    }

    @Override
    public boolean isBadEnv() {
        Handler.Callback hCallback = getHCallback();
        return hCallback != null && hCallback != this;
    }

    @Override
    public boolean handleMessage(@NonNull Message msg) {
        if (!mBeing.getAndSet(true)) {
            try {
                if (BuildCompat.isPie()) {
                    if (msg.what == EXECUTE_TRANSACTION) {
                        preserveActivityResultUris(msg.obj);
                        if (handleLaunchActivity(msg.obj)) {
                            getH().sendMessageAtFrontOfQueue(Message.obtain(msg));
                            return true;
                        }
                    }
                } else {
                    if (msg.what == LAUNCH_ACTIVITY) {
                        if (handleLaunchActivity(msg.obj)) {
                            getH().sendMessageAtFrontOfQueue(Message.obtain(msg));
                            return true;
                        }
                    }
                }
                if (msg.what == CREATE_SERVICE) {
                    return handleCreateService(msg.obj);
                }
                if (mOtherCallback != null) {
                    return mOtherCallback.handleMessage(msg);
                }
                return false;
            } finally {
                mBeing.set(false);
            }
        }
        return false;
    }

    private Object getLaunchActivityItem(Object clientTransaction) {
        List<Object> mActivityCallbacks = BRClientTransaction.get(clientTransaction).mActivityCallbacks();

        if (mActivityCallbacks == null) {
            Slog.e(TAG, "mActivityCallbacks is null for clientTransaction: " + clientTransaction);
            return null;
        }

        for (Object obj : mActivityCallbacks) {
            if (BRLaunchActivityItem.getRealClass().getName().equals(obj.getClass().getCanonicalName())) {
                return obj;
            }
        }
        return null;
    }

    private void preserveActivityResultUris(Object clientTransaction) {
        try {
            List<Object> callbacks = BRClientTransaction.get(clientTransaction).mActivityCallbacks();
            if (callbacks == null) return;
            String receiverName = "unknown";
            try {
                IBinder activityToken = BRClientTransaction.get(clientTransaction).mActivityToken();
                Activity receiver = activityToken == null
                        ? null : BActivityThread.getActivityByToken(activityToken);
                if (receiver != null) {
                    receiverName = receiver.getClass().getName();
                }
            } catch (Throwable ignored) {
                // Keep URI-grant preservation independent from optional trace metadata.
            }
            Class<?> resultItemClass = BRActivityResultItem.getRealClass();
            for (Object callback : callbacks) {
                if (callback == null || !resultItemClass.isInstance(callback)) continue;
                List<?> results = BRActivityResultItem.get(callback).mResultInfoList();
                if (results == null) continue;
                for (Object result : results) {
                    if (result == null) continue;
                    black.android.app.ResultInfoContext resultInfo = BRResultInfo.get(result);
                    Integer resultCode = resultInfo.mResultCode();
                    Intent data = resultInfo.mData();
                    if (isGoogleAccountResultActivity(receiverName)) {
                        Slog.i("GoogleAccountResultTrace", "receiver=" + receiverName
                                + " resultCode=" + resultCode
                                + " hasData=" + (data != null));
                    }
                    if (isAvatarFlowActivity(receiverName)) {
                        String uriScheme = data == null || data.getData() == null
                                ? "none" : data.getData().getScheme();
                        Slog.i(AVATAR_FLOW_TAG, "activity result receiver=" + receiverName
                                + " resultCode=" + resultCode + " hasData=" + (data != null)
                                + " uriScheme=" + uriScheme);
                    }
                    if (Integer.valueOf(Activity.RESULT_OK).equals(resultCode)) {
                        PersistableUriGrant.preserve(data);
                    }
                }
            }
        } catch (Throwable error) {
            Slog.w(TAG, "Could not preserve URI access from an activity result", error);
        }
    }

    private static boolean isAvatarFlowActivity(String activityName) {
        return activityName != null && (activityName.contains(".profile.avatar.")
                || activityName.contains(".profile.business.ur."));
    }

    private static boolean isGoogleAccountResultActivity(String activityName) {
        return activityName != null
                && ((activityName.startsWith("com.google.android.gms.")
                        && activityName.contains(".auth.uiflows.addaccount."))
                    || activityName.startsWith("com.google.android.gm."));
    }

    private boolean handleLaunchActivity(Object client) {
        Object r;
        if (BuildCompat.isPie()) {
            
            r = getLaunchActivityItem(client);
        } else {
            
            r = client;
        }
        if (r == null)
            return false;

        // Android 14+ sends the caller controller in each LaunchActivityItem and caches it
        // during ClientTransaction.preExecute(), before this Handler callback. Replace the
        // cached value immediately with a proxy that maps caller identity back into the guest.
        if (BuildCompat.isTiramisu()) {
            installActivityClientController(r);
        }

        Intent intent;
        IBinder token;
        if (BuildCompat.isPie()) {
            intent = BRLaunchActivityItem.get(r).mIntent();
            token = BRClientTransaction.get(client).mActivityToken();
        } else {
            ActivityThreadActivityClientRecordContext clientRecordContext = BRActivityThreadActivityClientRecord.get(r);
            intent = clientRecordContext.intent();
            token = clientRecordContext.token();
        }

        if (intent == null)
            return false;

        ProxyActivityRecord stubRecord = ProxyActivityRecord.create(intent);
        ActivityInfo activityInfo = stubRecord.mActivityInfo;
        if (activityInfo != null) {
            if (BActivityThread.getAppConfig() == null) {
                BlackBoxCore.getBActivityManager().restartProcess(activityInfo.packageName, activityInfo.processName, stubRecord.mUserId);

                Intent launchIntentForPackage = BlackBoxCore.getBPackageManager().getLaunchIntentForPackage(activityInfo.packageName, stubRecord.mUserId);
                intent.setExtrasClassLoader(this.getClass().getClassLoader());
                ProxyActivityRecord.saveStub(intent, launchIntentForPackage, stubRecord.mActivityInfo, stubRecord.mActivityRecord, stubRecord.mUserId);
                if (BuildCompat.isPie()) {
                    LaunchActivityItemContext launchActivityItemContext = BRLaunchActivityItem.get(r);
                    launchActivityItemContext._set_mIntent(intent);
                    launchActivityItemContext._set_mInfo(activityInfo);
                } else {
                    ActivityThreadActivityClientRecordContext clientRecordContext = BRActivityThreadActivityClientRecord.get(r);
                    clientRecordContext._set_intent(intent);
                    clientRecordContext._set_activityInfo(activityInfo);
                }
                return true;
            }
            
            if (!BActivityThread.currentActivityThread().isInit()) {
                BActivityThread.currentActivityThread().bindApplication(activityInfo.packageName,
                        activityInfo.processName);
                return true;
            }

            if (stubRecord.mTarget == null) {
                Slog.e(TAG, "Virtual activity target could not be recovered; package="
                        + activityInfo.packageName + ", userId=" + stubRecord.mUserId);
                if (top.niunaijun.blackbox.core.GmsCore.isGoogleService(activityInfo.packageName)) {
                    top.niunaijun.blackbox.utils.SimpleCrashFix.cancelGoogleSignIn(
                            "Virtual Google activity target could not be recovered");
                }
                return false;
            }

            if (stubRecord.mTarget != null && stubRecord.mActivityRecord != null) {
                BundleCompat.putBinder(stubRecord.mTarget, ProxyActivityRecord.EXTRA_ACTIVITY_RECORD,
                        stubRecord.mActivityRecord);
            }
            setVirtualTargetIntentClassLoader(stubRecord.mTarget);

            int taskId = BRIActivityManager.get(BRActivityManagerNative.get().getDefault())
                    .getTaskForActivity(token, false);
            BlackBoxCore.getBActivityManager().onActivityCreated(taskId, token, stubRecord.mActivityRecord);

            if(BuildCompat.isTiramisu()){
                LaunchActivityItemContext launchActivityItemContext = BRLaunchActivityItem.get(r);
                launchActivityItemContext._set_mIntent(stubRecord.mTarget);
                launchActivityItemContext._set_mInfo(activityInfo);
            } else if (BuildCompat.isS()) {
                Object record = BRActivityThread.get(BlackBoxCore.mainThread()).getLaunchingActivity(token);
                ActivityThreadActivityClientRecordContext clientRecordContext = BRActivityThreadActivityClientRecord.get(record);
                clientRecordContext._set_intent(stubRecord.mTarget);
                clientRecordContext._set_activityInfo(activityInfo);
                clientRecordContext._set_packageInfo(BActivityThread.currentActivityThread().getPackageInfo());

                checkActivityClient();
            } else if (BuildCompat.isPie()) {
                LaunchActivityItemContext launchActivityItemContext = BRLaunchActivityItem.get(r);
                launchActivityItemContext._set_mIntent(stubRecord.mTarget);
                launchActivityItemContext._set_mInfo(activityInfo);
            } else {
                ActivityThreadActivityClientRecordContext clientRecordContext = BRActivityThreadActivityClientRecord.get(r);
                clientRecordContext._set_intent(stubRecord.mTarget);
                clientRecordContext._set_activityInfo(activityInfo);
            }
        }
        return false;
    }

    /**
     * The proxy Activity's launch Intent has only host classes in its class path.
     * Set the virtual APK loader after recovering the target and immediately before
     * handing that Intent to ActivityThread, so guest Parcelables can be unmarshalled.
     */
    private static void setVirtualTargetIntentClassLoader(Intent intent) {
        if (intent == null) return;
        ClassLoader classLoader = BActivityThread.getApplicationClassLoader();
        if (classLoader == null) return;
        intent.setExtrasClassLoader(classLoader);
        Slog.i(TAG, "Set virtual activity Intent loader=" + classLoader
                + " target=" + intent.getComponent()
                + " intentId=" + System.identityHashCode(intent));
    }

    private void installActivityClientController(Object launchActivityItem) {
        try {
            LaunchActivityItemContext item = BRLaunchActivityItem.get(launchActivityItem);
            Object controller = item.mActivityClientController();
            if (controller == null) return;
            Object proxy = IActivityClientProxy.wrapController(controller);
            if (proxy == controller) {
                Slog.w(TAG, "Activity client controller proxy was unavailable");
                return;
            }
            item._set_mActivityClientController(proxy);
            Object cached = BRActivityClient.get().setActivityClientController(proxy);
            Slog.i(TAG, "Virtual activity caller controller installed; replaced cached=" +
                    (cached == controller));
        } catch (Throwable error) {
            Slog.e(TAG, "Unable to install virtual activity caller controller", error);
        }
    }

    private boolean handleCreateService(Object data) {
        if (BActivityThread.getAppConfig() != null) {
            String appPackageName = BActivityThread.getAppPackageName();
            assert appPackageName != null;

            ServiceInfo serviceInfo = BRActivityThreadCreateServiceData.get(data).info();
            if (!serviceInfo.name.equals(ProxyManifest.getProxyService(BActivityThread.getAppPid()))
                    && !serviceInfo.name.equals(ProxyManifest.getProxyJobService(BActivityThread.getAppPid()))) {
                Slog.d(TAG, "handleCreateService: " + data);
                Intent intent = new Intent();
                intent.setComponent(new ComponentName(appPackageName, serviceInfo.name));
                BlackBoxCore.getBActivityManager().startService(intent, null, false, BActivityThread.getUserId());
                return true;
            }
        }
        return false;
    }

    private void checkActivityClient() {
        try {
            Object activityClientController = BRActivityClient.get().getActivityClientController();
            if (!(activityClientController instanceof Proxy)) {
                IActivityClientProxy iActivityClientProxy = new IActivityClientProxy(activityClientController);
                iActivityClientProxy.onlyProxy(true);
                iActivityClientProxy.injectHook();
                Object instance = BRActivityClient.get().getInstance();
                Object o = BRActivityClient.get(instance).INTERFACE_SINGLETON();
                BRActivityClientActivityClientControllerSingleton.get(o)._set_mKnownInstance(iActivityClientProxy.getProxyInvocation());
            }
        } catch (Throwable t) {
            t.printStackTrace();
        }
    }
}
