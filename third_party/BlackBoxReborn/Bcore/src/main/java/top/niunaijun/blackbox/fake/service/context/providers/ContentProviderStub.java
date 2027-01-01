package top.niunaijun.blackbox.fake.service.context.providers;

import android.accounts.Account;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.IInterface;
import android.os.Build;
import android.net.Uri;

import java.lang.reflect.Method;
import java.lang.reflect.Field;
import java.util.List;

import org.json.JSONObject;

import black.android.content.BRAttributionSource;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.fake.hook.ClassInvocationStub;
import top.niunaijun.blackbox.utils.compat.ContextCompat;
import top.niunaijun.blackbox.utils.Slog;
import android.os.Bundle;
import top.niunaijun.blackbox.utils.AttributionSourceUtils;
import top.niunaijun.blackbox.fake.delegate.AppInstrumentation;
import top.niunaijun.blackbox.fake.frameworks.BAccountManager;


public class ContentProviderStub extends ClassInvocationStub implements BContentProvider {
    public static final String TAG = "ContentProviderStub";
    private IInterface mBase;
    private String mAppPkg;
    private String mProviderAuthorities;
    private boolean mEmptySetupWizardPartnerConfig;

    public IInterface wrapper(final IInterface contentProviderProxy, final String appPkg) {
        return wrapper(contentProviderProxy, appPkg, null);
    }

    public IInterface wrapper(final IInterface contentProviderProxy, final String appPkg,
            final String providerAuthorities) {
        return wrapper(contentProviderProxy, appPkg, providerAuthorities, false);
    }

    public IInterface wrapper(final IInterface contentProviderProxy, final String appPkg,
            final String providerAuthorities, boolean emptySetupWizardPartnerConfig) {
        mBase = contentProviderProxy;
        mAppPkg = appPkg;
        mProviderAuthorities = providerAuthorities;
        mEmptySetupWizardPartnerConfig = emptySetupWizardPartnerConfig;
        injectHook();
        return (IInterface) getProxyInvocation();
    }

    @Override
    protected Object getWho() {
        return mBase;
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {

    }

    @Override
    protected void onBindMethod() {

    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName())) {
            return method.invoke(mBase, args);
        }
        
        
        String methodName = method.getName();
        if (mEmptySetupWizardPartnerConfig && "call".equals(methodName)) {
            return new Bundle();
        }
        rewriteLegacyGoogleProviderUris(args);
        if (!"call".equals(methodName)) {
            rewriteProviderCallerPackage(args, BActivityThread.getAppPackageName(), mAppPkg);
        }
        if (!fixProviderAttribution(args)) {
            AttributionSourceUtils.fixAttributionSourceInArgs(args);
        }
        
        
        methodName = method.getName();
        if (methodName.equals("query") || methodName.equals("insert") || 
            methodName.equals("update") || methodName.equals("delete") || 
            methodName.equals("bulkInsert") || methodName.equals("call")) {
            
            
            try {
                Object result = method.invoke(mBase, args);
                if ("query".equals(methodName) && isGmailSapiQuery(args) && result == null) {
                    return buildGmailSapiFallbackCursor(args);
                }
                return result;
            } catch (Throwable e) {
                
                Throwable cause = e.getCause();
                if ("query".equals(methodName) && isGmailSapiQuery(args)) {
                    Slog.w(TAG, "Gmail SAPI query failed; returning a local account or empty cursor");
                    return buildGmailSapiFallbackCursor(args);
                }
                if (isFacebookPushDedupAccessFailure(cause)) {
                    Slog.w(TAG, "Skipping denied Facebook push-dedup housekeeping method=" + methodName
                            + "; clone process remains active");
                    return getSafeDefaultValue(methodName);
                } else if (isUidMismatchError(cause)) {
                    Slog.w(TAG, "UID mismatch in ContentProvider " + methodName
                            + " provider=" + mAppPkg + ", returning safe default: "
                            + cause.getMessage());
                    return getSafeDefaultValue(methodName, method.getReturnType());
                } else if (cause instanceof RuntimeException) {
                    String message = cause.getMessage();
                    if (message != null && (message.contains("uid") || message.contains("permission"))) {
                        Slog.w(TAG, "Permission/UID error in ContentProvider call, returning safe default: " + message);
                        return getSafeDefaultValue(methodName, method.getReturnType());
                    }
                }
                
                
                if (methodName.equals("call")) {
                    Slog.w(TAG, "Error in call method, returning safe default: " + e.getMessage());
                    return getSafeDefaultValue(methodName, method.getReturnType());
                }
                
                throw e.getCause();
            }
        }
        
        
        try {
            return method.invoke(mBase, args);
        } catch (Throwable e) {
            
            Throwable cause = e.getCause();
            if (isUidMismatchError(cause)) {
                Slog.w(TAG, "UID mismatch in ContentProvider " + methodName
                        + " provider=" + mAppPkg + ", returning safe default: "
                        + cause.getMessage());
                return getSafeDefaultValue(methodName, method.getReturnType());
            }
            throw e.getCause();
        }
    }

    private boolean isGmailSapiQuery(Object[] args) {
        if (!"com.google.android.gm".equals(mAppPkg) || args == null) return false;
        for (Object arg : args) {
            if (arg instanceof Uri) {
                return "com.google.android.gm.sapi".equals(((Uri) arg).getAuthority());
            }
        }
        return false;
    }

    /**
     * Gmail's SAPI account route normally converts the virtual AccountManager account into
     * com.android.mail.providers.Account rows. In a cloned process its internal provider can
     * return null, which leaves Gmail's inbox controller without a selected account. Supply the
     * same account model for that route and an empty cursor for unavailable SAPI mailbox data.
     */
    private Cursor buildGmailSapiFallbackCursor(Object[] args) throws Exception {
        Uri uri = null;
        String[] projection = null;
        if (args != null) {
            for (Object arg : args) {
                if (arg instanceof Uri) uri = (Uri) arg;
                else if (arg instanceof String[]) projection = (String[]) arg;
            }
        }
        if (uri == null || !"com.google.android.gm.sapi".equals(uri.getAuthority())) return null;

        List<String> segments = uri.getPathSegments();
        if (segments.size() >= 2 && "account".equals(segments.get(1))
                && "com.google".equals(uri.getQueryParameter("account_type"))) {
            Account[] accounts = BAccountManager.get().getAccountsAsUser("com.google");
            Account matchingAccount = null;
            if (accounts != null) {
                for (Account account : accounts) {
                    if (account != null && segments.get(0).equals(account.name)) {
                        matchingAccount = account;
                        break;
                    }
                }
            }
            if (matchingAccount != null) {
                ClassLoader appLoader = BActivityThread.getApplicationClassLoader();
                Object gmailAccount = AppInstrumentation.buildGmailAccountFromVirtualAccount(
                        appLoader, new Account[]{matchingAccount});
                if (gmailAccount != null) {
                    Method serialize = gmailAccount.getClass().getDeclaredMethod("d");
                    serialize.setAccessible(true);
                    JSONObject values = (JSONObject) serialize.invoke(gmailAccount);
                    if (projection == null) projection = getGmailAccountProjection(appLoader);
                    MatrixCursor cursor = new MatrixCursor(projection, 1);
                    Object[] row = new Object[projection.length];
                    for (int i = 0; i < projection.length; i++) {
                        Object value = values.opt(projection[i]);
                        row[i] = value == JSONObject.NULL ? null : value;
                    }
                    cursor.addRow(row);
                    Slog.i(TAG, "Supplied Gmail SAPI account cursor rows=1");
                    return cursor;
                }
            }
        }

        if (projection == null) projection = getGmailAccountProjection(
                BActivityThread.getApplicationClassLoader());
        Slog.i(TAG, "Supplied empty Gmail SAPI cursor for unavailable mailbox data");
        return new MatrixCursor(projection);
    }

    private String[] getGmailAccountProjection(ClassLoader appLoader) throws Exception {
        Class<?> projectionClass;
        try {
            projectionClass = Class.forName("kej", true, appLoader);
        } catch (ClassNotFoundException ignored) {
            projectionClass = Class.forName("defpackage.kej", true, appLoader);
        }
        Field projectionField = projectionClass.getDeclaredField("e");
        projectionField.setAccessible(true);
        Object projection = projectionField.get(null);
        if (projection instanceof String[]) return (String[]) projection;
        throw new IllegalStateException("Gmail account projection is unavailable");
    }

    /**
     * Newer GSF builds keep the legacy provider component but expose its authority under a
     * privacy-safe name. ActivityManager lookup is routed by the new authority, while GMS still
     * sends legacy URIs. Normalize those URIs before they reach ContentProvider.Transport, which
     * rejects a URI whose authority differs from the provider's declared authority.
     */
    private void rewriteLegacyGoogleProviderUris(Object[] args) {
        if (!"com.google.android.gsf".equals(mAppPkg) || args == null
                || mProviderAuthorities == null) {
            return;
        }

        String canonicalAuthority = null;
        for (String candidate : mProviderAuthorities.split(";")) {
            String value = candidate.trim();
            if (!value.isEmpty() && !"com.google.android.gsf.gservices".equals(value)
                    && !"com.google.settings".equals(value)) {
                canonicalAuthority = value;
                break;
            }
        }
        if (canonicalAuthority == null) return;

        for (int i = 0; i < args.length; i++) {
            if (!(args[i] instanceof Uri)) continue;
            Uri uri = (Uri) args[i];
            String authority = uri.getAuthority();
            if (!"com.google.android.gsf.gservices".equals(authority)
                    && !"com.google.settings".equals(authority)) {
                continue;
            }
            args[i] = uri.buildUpon().authority(canonicalAuthority).build();
            Slog.i(TAG, "Mapped legacy Google provider URI authority=" + authority
                    + " to=" + canonicalAuthority + " package=" + mAppPkg);
        }
    }

    /**
     * Content providers invoked from a virtual app run through Clony's host
     * process. Binder therefore sees the host UID, while AttributionSource can
     * still carry the virtual UID. On Android 12+, rebuild that direct source
     * with the host identity instead of relying on hidden-field mutation.
     */
    private boolean fixProviderAttribution(Object[] args) {
        if (args == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return false;
        }
        boolean replaced = AttributionSourceUtils.rewriteAttributionSourcesForHost(args);
        if (replaced) {
            Slog.d(TAG, "Rebuilt provider AttributionSource values with host identity"
                    + " provider=" + mAppPkg);
        }
        return replaced;
    }

    private Object getSafeDefaultValue(String methodName) {
        switch (methodName) {
            case "query":
                return null; 
            case "insert":
                return null; 
            case "update":
            case "delete":
                return 0; 
            case "bulkInsert":
                return 0; 
            case "call":
                return new Bundle(); 
            case "getType":
                return null; 
            case "openFile":
                return null; 
            case "openAssetFile":
                return null; 
            default:
                return null; 
        }
    }

    /**
     * Provider IPC methods carry the caller package in their first String argument. Other
     * String arguments are provider data (SQL selections, sort order, file modes, and so on)
     * and must pass through unchanged.
     */
    public static boolean rewriteProviderCallerPackage(Object[] args, String virtualPackage,
                                                        String hostPackage) {
        if (args == null || args.length == 0 || !(args[0] instanceof String)
                || virtualPackage == null || hostPackage == null
                || !virtualPackage.equals(args[0])) {
            return false;
        }
        args[0] = hostPackage;
        return true;
    }

    private boolean isFacebookPushDedupAccessFailure(Throwable error) {
        if (!(error instanceof SecurityException)
                || !"com.facebook.katana".equals(BActivityThread.getAppPackageName())) {
            return false;
        }
        String message = error.getMessage();
        String hostPackage = BlackBoxCore.getHostPkg();
        boolean knownCloneCaller = message != null
                && ((hostPackage != null && message.contains("Called by: " + hostPackage))
                || message.contains("Called by: com.facebook.katana"));
        return message != null
                && message.contains("Component access not allowed")
                && message.contains("com.facebook.messaging.push.dedup.provider.ClientMessagePushDedupInfoProvider$Impl")
                && knownCloneCaller;
    }

    private boolean isUidMismatchError(Throwable error) {
        if (error == null) return false;
        
        String message = error.getMessage();
        if (message == null) return false;
        
        
        return message.contains("Calling uid") && 
               message.contains("doesn't match source uid") ||
               message.contains("uid") && 
               message.contains("permission") ||
               message.contains("SecurityException") ||
               message.contains("UID mismatch");
    }
    
    
    private Object getSafeDefaultValue(String methodName, Class<?> returnType) {
        if (returnType == null) {
            return getSafeDefaultValue(methodName);
        }
        
        
        if (returnType == String.class) {
            return "true"; 
        } else if (returnType == int.class || returnType == Integer.class) {
            return 1; 
        } else if (returnType == long.class || returnType == Long.class) {
            return 1L; 
        } else if (returnType == float.class || returnType == Float.class) {
            return 1.0f; 
        } else if (returnType == boolean.class || returnType == Boolean.class) {
            return true; 
        } else if (returnType == Bundle.class) {
            return new Bundle(); 
        }
        
        
        return getSafeDefaultValue(methodName);
    }

    
    private void fixAttributionSourceUid(Object attributionSource) {
        try {
            if (attributionSource == null) return;
            
            Class<?> attributionSourceClass = attributionSource.getClass();
            
            
            try {
                java.lang.reflect.Field uidField = attributionSourceClass.getDeclaredField("mUid");
                uidField.setAccessible(true);
                uidField.set(attributionSource, BlackBoxCore.getHostUid());
                Slog.d(TAG, "Fixed AttributionSource UID via field access");
            } catch (NoSuchFieldException e) {
                
                try {
                    java.lang.reflect.Field uidField = attributionSourceClass.getDeclaredField("uid");
                    uidField.setAccessible(true);
                    uidField.set(attributionSource, BlackBoxCore.getHostUid());
                    Slog.d(TAG, "Fixed AttributionSource UID via alternative field");
                } catch (NoSuchFieldException e2) {
                    
                    try {
                        java.lang.reflect.Method setUidMethod = attributionSourceClass.getDeclaredMethod("setUid", int.class);
                        setUidMethod.setAccessible(true);
                        setUidMethod.invoke(attributionSource, BlackBoxCore.getHostUid());
                        Slog.d(TAG, "Fixed AttributionSource UID via setter method");
                    } catch (Exception e3) {
                        Slog.w(TAG, "Could not fix AttributionSource UID: " + e3.getMessage());
                    }
                }
            }
            
            
            try {
                java.lang.reflect.Field packageField = attributionSourceClass.getDeclaredField("mPackageName");
                packageField.setAccessible(true);
                packageField.set(attributionSource, mAppPkg);
                Slog.d(TAG, "Fixed AttributionSource package name");
            } catch (Exception e) {
                
            }
            
        } catch (Exception e) {
            Slog.w(TAG, "Error fixing AttributionSource UID: " + e.getMessage());
        }
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }
}
