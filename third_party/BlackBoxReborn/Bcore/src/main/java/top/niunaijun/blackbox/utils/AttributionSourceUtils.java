package top.niunaijun.blackbox.utils;

import black.android.content.BRAttributionSource;
import black.android.content.BRAttributionSourceState;
import black.android.content.AttributionSourceStateContext;
import android.os.Bundle;
import android.os.Parcelable;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.utils.Slog;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;


public class AttributionSourceUtils {
    private static final String TAG = "AttributionSourceUtils";

    /**
     * Rebuilds public AttributionSource values before a provider Binder call.
     * Virtual app processes share the host UID, so Android rejects a parcelled
     * source that still names the virtual UID. Bundles are common provider
     * arguments and need the same rewrite as direct method parameters.
     */
    public static boolean rewriteAttributionSourcesForHost(Object[] args) {
        if (args == null || android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) {
            return false;
        }
        boolean[] rewritten = {false};
        for (int i = 0; i < args.length; i++) {
            args[i] = rewriteProviderValue(args[i], rewritten, 0);
        }
        return rewritten[0];
    }

    private static Object rewriteProviderValue(Object value, boolean[] rewritten, int depth) {
        if (value == null || depth > 8) return value;
        if ("android.content.AttributionSource".equals(value.getClass().getName())) {
            try {
                rewritten[0] = true;
                return createHostAttributionSource(value, depth);
            } catch (Throwable error) {
                Slog.w(TAG, "Could not rebuild provider AttributionSource: " + error.getMessage());
                return value;
            }
        }
        if (value instanceof Bundle) {
            Bundle bundle = (Bundle) value;
            for (String key : bundle.keySet()) {
                Object original;
                try {
                    original = bundle.get(key);
                } catch (Throwable ignored) {
                    continue;
                }
                Object replacement = rewriteProviderValue(original, rewritten, depth + 1);
                if (replacement != original && replacement instanceof Parcelable) {
                    bundle.putParcelable(key, (Parcelable) replacement);
                } else if (replacement != original) {
                    putBundleValue(bundle, key, replacement);
                }
            }
            return value;
        }
        if (value instanceof Object[]) {
            Object[] values = (Object[]) value;
            for (int i = 0; i < values.length; i++) {
                values[i] = rewriteProviderValue(values[i], rewritten, depth + 1);
            }
            return value;
        }
        if (value instanceof List<?>) {
            List<?> values = (List<?>) value;
            for (int i = 0; i < values.size(); i++) {
                Object original = values.get(i);
                Object replacement = rewriteProviderValue(original, rewritten, depth + 1);
                if (replacement != original) {
                    try {
                        ((List<Object>) values).set(i, replacement);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        return value;
    }

    private static Object createHostAttributionSource(Object source, int depth) throws Exception {
        if (depth > 8) return null;
        Class<?> sourceClass = source.getClass();
        Class<?> builderClass = Class.forName(sourceClass.getName() + "$Builder");
        Constructor<?> constructor = builderClass.getConstructor(int.class);
        Object builder = constructor.newInstance(BlackBoxCore.getHostUid());
        builderClass.getMethod("setPackageName", String.class)
                .invoke(builder, BlackBoxCore.getHostPkg());
        try {
            Object tag = sourceClass.getMethod("getAttributionTag").invoke(source);
            if (tag instanceof String) {
                builderClass.getMethod("setAttributionTag", String.class).invoke(builder, tag);
            }
        } catch (NoSuchMethodException ignored) {
        }
        try {
            Object next = sourceClass.getMethod("getNext").invoke(source);
            if (next != null) {
                Method setNext = builderClass.getMethod("setNext", sourceClass);
                setNext.invoke(builder, createHostAttributionSource(next, depth + 1));
            }
        } catch (NoSuchMethodException ignored) {
        }
        return builderClass.getMethod("build").invoke(builder);
    }

    private static void putBundleValue(Bundle bundle, String key, Object value) {
        if (value instanceof Bundle) bundle.putBundle(key, (Bundle) value);
        else if (value instanceof String) bundle.putString(key, (String) value);
        else if (value instanceof Integer) bundle.putInt(key, (Integer) value);
        else if (value instanceof Boolean) bundle.putBoolean(key, (Boolean) value);
        else if (value instanceof Long) bundle.putLong(key, (Long) value);
        else if (value instanceof Parcelable) bundle.putParcelable(key, (Parcelable) value);
    }

    
    public static void fixAttributionSourceInArgs(Object[] args) {
        if (args == null) return;
        
        for (int i = 0; i < args.length; i++) {
            Object arg = args[i];
            if (arg != null && arg.getClass().getName().contains("AttributionSource")) {
                try {
                    fixAttributionSourceUid(arg);
                    Slog.d(TAG, "Fixed AttributionSource UID in method arguments");
                } catch (Exception e) {
                    Slog.w(TAG, "Failed to fix AttributionSource in args: " + e.getMessage());
                }
            }
        }
        
        
        for (int i = 0; i < args.length; i++) {
            Object arg = args[i];
            if (arg != null && arg.getClass().getName().contains("Bundle")) {
                try {
                    fixAttributionSourceInBundle(arg);
                } catch (Exception e) {
                    Slog.w(TAG, "Failed to fix AttributionSource in Bundle: " + e.getMessage());
                }
            }
        }
    }

    
    public static void fixAttributionSourceUid(Object attributionSource) {
        try {
            if (attributionSource == null) return;
            
            Class<?> attributionSourceClass = attributionSource.getClass();
            
            
            String[] uidFieldNames = {"mUid", "uid", "mCallingUid", "callingUid", "mSourceUid", "sourceUid"};
            
            for (String fieldName : uidFieldNames) {
                try {
                    java.lang.reflect.Field uidField = attributionSourceClass.getDeclaredField(fieldName);
                    uidField.setAccessible(true);
                    uidField.set(attributionSource, BlackBoxCore.getHostUid());
                    Slog.d(TAG, "Fixed AttributionSource UID via field: " + fieldName);
                    break;
                } catch (NoSuchFieldException e) {
                    
                }
            }
            
            
            try {
                java.lang.reflect.Method setUidMethod = attributionSourceClass.getDeclaredMethod("setUid", int.class);
                setUidMethod.setAccessible(true);
                setUidMethod.invoke(attributionSource, BlackBoxCore.getHostUid());
                Slog.d(TAG, "Fixed AttributionSource UID via setter method");
            } catch (Exception e) {
                
            }
            
            
            String[] packageFieldNames = {"mPackageName", "packageName", "mSourcePackage", "sourcePackage"};
            String sourcePackage = "com.facebook.katana".equals(BActivityThread.getAppPackageName())
                    ? "com.facebook.katana" : BlackBoxCore.getHostPkg();
            
            for (String fieldName : packageFieldNames) {
                try {
                    java.lang.reflect.Field packageField = attributionSourceClass.getDeclaredField(fieldName);
                    packageField.setAccessible(true);
                    packageField.set(attributionSource, sourcePackage);
                    Slog.d(TAG, "Fixed AttributionSource package name via field: " + fieldName);
                    break;
                } catch (NoSuchFieldException e) {
                    
                }
            }
            if ("com.facebook.katana".equals(BActivityThread.getAppPackageName())) {
                setAttributionSourcePackageInChain(attributionSource, "com.facebook.katana", 0);
            }
            
        } catch (Exception e) {
            Slog.w(TAG, "Error fixing AttributionSource UID: " + e.getMessage());
        }
    }

    private static void setAttributionSourcePackageInChain(Object source, String packageName, int depth) {
        if (source == null || depth > 4) return;
        try {
            Object state = BRAttributionSource.get(source).mAttributionSourceState();
            if (state != null) {
                AttributionSourceStateContext stateContext = BRAttributionSourceState.get(state);
                stateContext._set_packageName(packageName);
            }
            setAttributionSourcePackageInChain(BRAttributionSource.get(source).getNext(), packageName, depth + 1);
        } catch (Throwable error) {
            Slog.w(TAG, "Could not set Facebook AttributionSource package: " + error.getMessage());
        }
    }

    
    public static void fixAttributionSourceInBundle(Object bundle) {
        try {
            if (bundle == null) return;
            
            
            java.lang.reflect.Method keySetMethod = bundle.getClass().getMethod("keySet");
            java.util.Set<String> keys = (java.util.Set<String>) keySetMethod.invoke(bundle);
            
            for (String key : keys) {
                try {
                    java.lang.reflect.Method getMethod = bundle.getClass().getMethod("get", String.class);
                    Object value = getMethod.invoke(bundle, key);
                    
                    if (value != null && value.getClass().getName().contains("AttributionSource")) {
                        fixAttributionSourceUid(value);
                        Slog.d(TAG, "Fixed AttributionSource UID in Bundle key: " + key);
                    }
                } catch (Exception e) {
                    
                }
            }
        } catch (Exception e) {
            Slog.w(TAG, "Error fixing AttributionSource in Bundle: " + e.getMessage());
        }
    }

    
    public static Object createSafeAttributionSource() {
        try {
            
            Class<?> attributionSourceClass = Class.forName("android.content.AttributionSource");
            
            
            Object attributionSource = null;
            
            try {
                
                java.lang.reflect.Constructor<?> constructor = attributionSourceClass.getDeclaredConstructor(int.class, String.class);
                constructor.setAccessible(true);
                attributionSource = constructor.newInstance(BlackBoxCore.getHostUid(), BlackBoxCore.getHostPkg());
            } catch (Exception e) {
                try {
                    
                    java.lang.reflect.Constructor<?> constructor = attributionSourceClass.getDeclaredConstructor();
                    constructor.setAccessible(true);
                    attributionSource = constructor.newInstance();
                    
                    
                    fixAttributionSourceUid(attributionSource);
                } catch (Exception e2) {
                    Slog.w(TAG, "Could not create safe AttributionSource: " + e2.getMessage());
                    return null;
                }
            }
            
            return attributionSource;
        } catch (Exception e) {
            Slog.w(TAG, "Error creating safe AttributionSource: " + e.getMessage());
            return null;
        }
    }

    
    public static boolean validateAttributionSource(Object attributionSource) {
        try {
            if (attributionSource == null) return false;
            
            
            Class<?> attributionSourceClass = attributionSource.getClass();
            String[] uidFieldNames = {"mUid", "uid", "mCallingUid", "callingUid", "mSourceUid", "sourceUid"};
            
            for (String fieldName : uidFieldNames) {
                try {
                    java.lang.reflect.Field uidField = attributionSourceClass.getDeclaredField(fieldName);
                    uidField.setAccessible(true);
                    Object uidValue = uidField.get(attributionSource);
                    if (uidValue instanceof Integer) {
                        int uid = (Integer) uidValue;
                        if (uid > 0) {
                            Slog.d(TAG, "AttributionSource UID validation passed: " + uid);
                            return true;
                        }
                    }
                } catch (Exception e) {
                    
                }
            }
            
            
            Slog.w(TAG, "AttributionSource validation failed, attempting to fix");
            fixAttributionSourceUid(attributionSource);
            return true;
            
        } catch (Exception e) {
            Slog.w(TAG, "Error validating AttributionSource: " + e.getMessage());
            return false;
        }
    }
}
