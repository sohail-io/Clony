package top.niunaijun.blackbox.core;


import android.util.Log;

import androidx.annotation.Keep;

import java.io.File;
import java.util.List;

import dalvik.system.DexFile;
import top.niunaijun.blackbox.utils.compat.DexFileCompat;

import top.niunaijun.blackbox.core.system.JarManager;
import top.niunaijun.blackbox.utils.Slog;


public class NativeCore {
    public static final String TAG = "NativeCore";
    private static final String DEFAULT_OS_VERSION = System.getProperty("os.version");

    static {

        System.loadLibrary("blackbox");
    }

    public static native void init(int apiLevel);

    /** Masks SME HWCAP2 bits for an app running on API 35 emulators that over-report them. */
    public static native boolean maskUnsupportedSmeCpuFeatures(boolean enabled);

    /** Masks SVE HWCAP bits for a cloned app on API 35 when the virtual CPU traps SVE instructions. */
    public static native boolean maskUnsupportedSveCpuFeatures(boolean enabled);

    public static native void enableIO();


    public static native void addIORule(String targetPath, String relocatePath);

    public static native void removeIORule(String targetPath);

    public static native void hideXposed();

    public static native boolean disableHiddenApi();

    public static native boolean disableResourceLoading();

    public static native int probeProxy(int type, String host, int port, byte[] username, byte[] password);
    /** Side-effect-free build capability check. Zero means supported. */
    public static native int cloneProxySupportError();
    /** Returns zero on success or the failure code supplied by native setup. */
    public static native int configureProxy(
            int type, String host, int port, byte[] username, byte[] password,
            boolean socksUdpRelayEnabled, boolean remoteDnsEnabled, boolean deferHookInstall,
            boolean useNearBranches);

    /** Installs a previously configured proxy after an app's API 35 Application attaches. */
    public static native boolean activateDeferredProxyHooks();

    /** Applies the virtual copy's build fingerprint to Android's property and Build APIs. */
    public static native boolean setBuildFingerprint(String fingerprint);

    /** Applies an explicitly configured virtual device model to Android's property and Build APIs. */
    public static native boolean setDeviceModel(String model);

    /** Hides common CPU and GPU vendor/model identifiers for the active virtual copy. */
    public static native boolean setHideCpuGpuInfo(boolean hide);

    /** Hides SIM and mobile operator identity properties for the active virtual copy. */
    public static native boolean setHideSimOperatorInfo(boolean hide);

    /** Supplies the active virtual copy's SIM identity to property-backed Android telephony APIs. */
    public static native boolean setSimOperatorIdentity(
            boolean enabled, int phoneCount, String carrierName, String countryIso, String operatorCode);

    private static native boolean setBuildPropsNative(String[] propertyNames, String[] values);

    /** Applies per-copy Android build properties and Java-visible OS/build version values. */
    public static boolean applyBuildProps(String[] propertyNames, String[] values) {
        if (propertyNames == null || values == null || propertyNames.length != values.length) {
            return false;
        }
        String osVersion = null;
        for (int index = 0; index < propertyNames.length; index++) {
            if ("osVersion".equals(propertyNames[index])) {
                osVersion = values[index];
                break;
            }
        }
        try {
            String version = osVersion == null || osVersion.isEmpty() ? DEFAULT_OS_VERSION : osVersion;
            if (version == null || version.isEmpty()) {
                System.clearProperty("os.version");
            } else {
                System.setProperty("os.version", version);
            }
        } catch (SecurityException error) {
            Log.w(TAG, "Could not apply virtual OS version", error);
        }
        return setBuildPropsNative(propertyNames, values);
    }

    /** Narrow service-cache access, plus read-only Activity FragmentController access. */
    public static native Object getFrameworkService(Object manager, String interfaceName);
    public static native boolean setFrameworkService(Object manager, String interfaceName, Object service);

    // ART Offset Verifier tools — see tools/art-offset-verifier/
    public static native long getArtMethodPtr(java.lang.reflect.Method method);
    public static native int readNativeInt(long address);


    @Keep
    public static int getCallingUid(int origCallingUid) {
        // Binder IPC is authenticated against the real process UID. Returning a clone's
        // virtual UID creates AttributionSources that disagree with the UID Android sees.
        return origCallingUid;
    }

    @Keep
    public static String redirectPath(String path) {
        return IOCore.get().redirectPath(path);
    }

    @Keep
    public static File redirectPath(File path) {
        return IOCore.get().redirectPath(path);
    }

    @Keep
    public static long[] loadEmptyDex() {
        try {
            File emptyJar = JarManager.getInstance().getEmptyJar();
            if (emptyJar == null) {
                Log.w(TAG, "Empty JAR not available, attempting sync initialization");
                JarManager.getInstance().initializeSync();
                emptyJar = JarManager.getInstance().getEmptyJar();
            }
            
            if (emptyJar == null || !emptyJar.exists()) {
                Log.e(TAG, "Empty JAR file not found or invalid");
                return new long[]{};
            }
            
            DexFile dexFile = new DexFile(emptyJar);
            List<Long> cookies = DexFileCompat.getCookies(dexFile);
            long[] longs = new long[cookies.size()];
            for (int i = 0; i < cookies.size(); i++) {
                longs[i] = cookies.get(i);
            }
            Log.d(TAG, "Successfully loaded empty DEX with " + cookies.size() + " cookies");
            return longs;
        } catch (Exception e) {
            Log.e(TAG, "Failed to load empty DEX", e);
        }
        return new long[]{};
    }
    
    
    private static long[] createFallbackEmptyDex() {
        try {
            Slog.d(TAG, "Creating fallback empty DEX");
            
            
            
            byte[] emptyDexBytes = createMinimalDexBytes();
            
            
            File tempDexFile = File.createTempFile("fallback_empty", ".dex");
            tempDexFile.deleteOnExit();
            
            java.io.FileOutputStream fos = new java.io.FileOutputStream(tempDexFile);
            fos.write(emptyDexBytes);
            fos.close();
            
            
            DexFile dexFile = new DexFile(tempDexFile);
            List<Long> cookies = DexFileCompat.getCookies(dexFile);
            
            if (cookies != null && !cookies.isEmpty()) {
                long[] longs = new long[cookies.size()];
                for (int i = 0; i < cookies.size(); i++) {
                    longs[i] = cookies.get(i);
                }
                
                Slog.d(TAG, "Successfully created fallback empty DEX with " + cookies.size() + " cookies");
                return longs;
            }
            
        } catch (Exception e) {
            Slog.e(TAG, "Error creating fallback empty DEX: " + e.getMessage());
        }
        
        
        Slog.w(TAG, "Returning empty DEX array as last resort");
        return new long[]{};
    }
    
    
    private static byte[] createMinimalDexBytes() {
        
        
        
        
        
        byte[] dexHeader = {
            'd', 'e', 'x', '\n',  
            0x30, 0x33, 0x35, 0x00,  
            0x00, 0x00, 0x00, 0x00,  
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,  
            0x00, 0x00, 0x00, 0x00,  
            0x70, 0x00, 0x00, 0x00,  
            0x00, 0x00, 0x00, 0x00,  
            0x00, 0x00, 0x00, 0x00,  
            0x00, 0x00, 0x00, 0x00,  
            0x00, 0x00, 0x00, 0x00,  
            0x00, 0x00, 0x00, 0x00,  
            0x00, 0x00, 0x00, 0x00,  
            0x00, 0x00, 0x00, 0x00,  
            0x00, 0x00, 0x00, 0x00,  
            0x00, 0x00, 0x00, 0x00,  
            0x00, 0x00, 0x00, 0x00,  
            0x00, 0x00, 0x00, 0x00,  
            0x00, 0x00, 0x00, 0x00,  
            0x00, 0x00, 0x00, 0x00,  
            0x00, 0x00, 0x00, 0x00,  
            0x00, 0x00, 0x00, 0x00,  
            0x00, 0x00, 0x00, 0x00,  
            0x00, 0x00, 0x00, 0x00,  
            0x00, 0x00, 0x00, 0x00   
        };
        
        return dexHeader;
    }
}
