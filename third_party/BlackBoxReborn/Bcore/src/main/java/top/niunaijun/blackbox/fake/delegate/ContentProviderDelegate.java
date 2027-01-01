package top.niunaijun.blackbox.fake.delegate;

import android.net.Uri;
import android.os.Build;
import android.os.IInterface;
import android.util.ArrayMap;
import android.util.Log;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.Map;

import black.android.app.BRActivityThread;
import black.android.app.BRActivityThreadProviderClientRecordJB;
import black.android.app.BRActivityThreadProviderClientRecordP;
import black.android.app.BRIActivityManagerContentProviderHolder;
import black.android.content.BRContentProviderHolderOreo;
import black.android.providers.BRSettingsContentProviderHolder;
import black.android.providers.BRSettingsGlobal;
import black.android.providers.BRSettingsNameValueCache;
import black.android.providers.BRSettingsNameValueCacheOreo;
import black.android.providers.BRSettingsSecure;
import black.android.providers.BRSettingsSystem;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.service.context.providers.BContentProvider;
import top.niunaijun.blackbox.fake.service.context.providers.ContentProviderStub;
import top.niunaijun.blackbox.fake.service.context.providers.SystemProviderStub;
import top.niunaijun.blackbox.utils.compat.BuildCompat;


public class ContentProviderDelegate {
    public static final String TAG = "ContentProviderDelegate";

    public static void update(Object holder, String auth) {
        update(holder, auth, false);
    }

    public static void update(Object holder, String auth, boolean emptySetupWizardPartnerConfig) {
        IInterface iInterface;
        if (BuildCompat.isOreo()) {
            iInterface = BRContentProviderHolderOreo.get(holder).provider();
        } else {
            iInterface = BRIActivityManagerContentProviderHolder.get(holder).provider();
        }

        boolean setupWizardProvider = "com.google.android.setupwizard.partner".equals(auth);
        if (iInterface instanceof Proxy) {
            InvocationHandler handler = Proxy.getInvocationHandler(iInterface);
            if ((handler instanceof ContentProviderStub || handler instanceof SystemProviderStub)
                    && !setupWizardProvider) {
                return;
            }
        }
        if (setupWizardProvider) {
            Log.i(TAG, "Wrapping SetupWizard provider interface="
                    + (iInterface == null ? "null" : iInterface.getClass().getName())
                    + " proxy=" + (iInterface instanceof Proxy)
                    + " hostPackage=" + BlackBoxCore.getHostPkg());
        }
        IInterface bContentProvider;
        switch (auth) {
            case "media":
            case "telephony":
            case "settings":
                bContentProvider = new SystemProviderStub().wrapper(iInterface, BlackBoxCore.getHostPkg());
                break;
            default:
                bContentProvider = new ContentProviderStub().wrapper(iInterface,
                        BlackBoxCore.getHostPkg(), auth, emptySetupWizardPartnerConfig);
                break;
        }
        if (BuildCompat.isOreo()) {
            BRContentProviderHolderOreo.get(holder)._set_provider(bContentProvider);
        } else {
            BRIActivityManagerContentProviderHolder.get(holder)._set_provider(bContentProvider);
        }
    }

    public static void init() {
        clearSettingProvider();

        BlackBoxCore.getContext().getContentResolver().call(Uri.parse("content://settings"), "", null, null);
        Object activityThread = BlackBoxCore.mainThread();
        ArrayMap<Object, Object> map = (ArrayMap<Object, Object>) BRActivityThread.get(activityThread).mProviderMap();
        for (Map.Entry<Object, Object> entry : ((Map<Object, Object>) map).entrySet()) {
            Object value = entry.getValue();
            String[] mNames = BRActivityThreadProviderClientRecordP.get(value).mNames();
            String providerName = mNames != null && mNames.length > 0
                    ? mNames[0] : getAuthorityFromProviderRecord(value);
            if (providerName == null || providerName.isEmpty()) continue;
            final IInterface iInterface = BRActivityThreadProviderClientRecordP.get(value).mProvider();
            if (iInterface != null && !(iInterface instanceof Proxy)) {
                BContentProvider stub = "settings".equals(providerName)
                        ? new SystemProviderStub() : new ContentProviderStub();
                String callerPackage = "settings".equals(providerName)
                        ? BlackBoxCore.getHostPkg() : getVirtualProviderCallerPackage();
                BRActivityThreadProviderClientRecordP.get(value)._set_mProvider(stub.wrapper(iInterface, callerPackage));
                if (mNames != null && mNames.length > 0) {
                    BRActivityThreadProviderClientRecordP.get(value)._set_mNames(new String[]{providerName});
                }
                if ("com.facebook.katana".equals(BActivityThread.getAppPackageName())
                        && providerName.toLowerCase().contains("dedup")) {
                    top.niunaijun.blackbox.utils.Slog.i(TAG, "Facebook provider wrapper installed authority="
                            + providerName + " callerPackage=" + callerPackage);
                }
            }
        }
    }

    private static String getAuthorityFromProviderRecord(Object record) {
        try {
            Object holder = BRActivityThreadProviderClientRecordJB.get(record).mHolder();
            if (holder != null) {
                android.content.pm.ProviderInfo info = BRContentProviderHolderOreo.get(holder).info();
                return info == null ? null : info.authority;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String getVirtualProviderCallerPackage() {
        String virtualPackage = BActivityThread.getAppPackageName();
        return "com.facebook.katana".equals(virtualPackage)
                ? virtualPackage : BlackBoxCore.getHostPkg();
    }

    public static void clearSettingProvider() {
        Object cache;
        cache = BRSettingsSystem.get().sNameValueCache();
        if (cache != null) {
            clearContentProvider(cache);
        }
        cache = BRSettingsSecure.get().sNameValueCache();
        if (cache != null) {
            clearContentProvider(cache);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1 && BRSettingsGlobal.getRealClass() != null) {
            cache = BRSettingsGlobal.get().sNameValueCache();
            if (cache != null) {
                clearContentProvider(cache);
            }
        }
    }

    private static void clearContentProvider(Object cache) {
        if (BuildCompat.isOreo()) {
            Object holder = BRSettingsNameValueCacheOreo.get(cache).mProviderHolder();
            if (holder != null) {
                BRSettingsContentProviderHolder.get(holder)._set_mContentProvider(null);
            }
        } else {
            BRSettingsNameValueCache.get(cache)._set_mContentProvider(null);
        }
    }
}
