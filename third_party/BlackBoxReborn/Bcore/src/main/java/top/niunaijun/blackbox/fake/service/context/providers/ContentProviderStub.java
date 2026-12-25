package top.niunaijun.blackbox.fake.service.context.providers;

import android.os.IInterface;
import android.os.Build;
import android.net.Uri;

import java.lang.reflect.Method;

import black.android.content.BRAttributionSource;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.fake.hook.ClassInvocationStub;
import top.niunaijun.blackbox.utils.compat.ContextCompat;
import top.niunaijun.blackbox.utils.Slog;
import android.os.Bundle;
import top.niunaijun.blackbox.utils.AttributionSourceUtils;


public class ContentProviderStub extends ClassInvocationStub implements BContentProvider {
    public static final String TAG = "ContentProviderStub";
    private IInterface mBase;
    private String mAppPkg;
    private String mProviderAuthorities;

    public IInterface wrapper(final IInterface contentProviderProxy, final String appPkg) {
        return wrapper(contentProviderProxy, appPkg, null);
    }

    public IInterface wrapper(final IInterface contentProviderProxy, final String appPkg,
            final String providerAuthorities) {
        mBase = contentProviderProxy;
        mAppPkg = appPkg;
        mProviderAuthorities = providerAuthorities;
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
        rewriteLegacyGoogleProviderUris(args);
        if (!"call".equals(methodName)) {
            
            if (args != null && args.length > 0) {
                for (int i = 0; i < args.length; i++) {
                    Object arg = args[i];
                    if (arg instanceof String) {
                        String strArg = (String) arg;
                        
                        if (!isSystemProviderAuthority(strArg)) {
                            
                            args[i] = mAppPkg;
                        }
                    }
                }
                
            }
        }
        if (!fixProviderAttribution(args)) {
            AttributionSourceUtils.fixAttributionSourceInArgs(args);
        }
        
        
        methodName = method.getName();
        if (methodName.equals("query") || methodName.equals("insert") || 
            methodName.equals("update") || methodName.equals("delete") || 
            methodName.equals("bulkInsert") || methodName.equals("call")) {
            
            
            try {
                return method.invoke(mBase, args);
            } catch (Throwable e) {
                
                Throwable cause = e.getCause();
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

    private boolean isSystemProviderAuthority(String authority) {
        if (authority == null) return false;
        
        
        return authority.equals("settings") || 
               authority.equals("settings_global") || 
               authority.equals("settings_system") || 
               authority.equals("settings_secure") ||
               authority.equals("media") ||
               authority.equals("telephony") ||
               authority.startsWith("android.provider.Settings");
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
