package top.niunaijun.blackbox.fake.service;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import black.android.telephony.BRTelephonyManager;
import black.android.os.BRServiceManager;
import black.com.android.internal.telephony.BRISubStub;
import android.os.IInterface;
import android.telephony.SubscriptionInfo;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.core.CloneNetworkIdentityStore;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;

/** Simulates the selected profile through SubscriptionManager and its telephony service. */
public class ISubProxy extends BinderInvocationStub {
    private static final String SERVICE_NAME = "isub";

    public ISubProxy() {
        super(BRServiceManager.get().getService(SERVICE_NAME));
    }

    @Override
    protected Object getWho() {
        return BRISubStub.get().asInterface(BRServiceManager.get().getService(SERVICE_NAME));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(SERVICE_NAME);
        if (BRTelephonyManager.get()._check_sISub() != null) {
            BRTelephonyManager.get()._set_sISub((IInterface) proxyInvocation);
        }
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        Object result = super.invoke(proxy, method, args);
        CloneNetworkIdentityStore.Options options = ITelephonyManagerProxy.identityOptions();
        if (ITelephonyManagerProxy.isCountryOnlyProfile(options)) {
            if (result instanceof SubscriptionInfo) {
                applyCountry((SubscriptionInfo) result, options.simCountryIso);
            } else if (result instanceof List<?>) {
                for (Object item : (List<?>) result) {
                    if (item instanceof SubscriptionInfo) applyCountry((SubscriptionInfo) item, options.simCountryIso);
                }
            }
            return result;
        }
        if (!ITelephonyManagerProxy.isSimProfileActive(options)) return result;
        if (isSubscriptionInfoList(method)) {
            SubscriptionInfo synthetic = applyProfile(null, options, method, args);
            if (synthetic != null) {
                android.util.Log.i("ISubProxy", "Provided simulated active subscription for "
                        + method.getName() + " with profile fields");
                return Collections.singletonList(synthetic);
            }
            android.util.Log.w("ISubProxy", "Could not provide a simulated active subscription for "
                    + method.getName());
            return Collections.emptyList();
        }
        if ("getActiveSubIdList".equals(method.getName()) && result instanceof int[]) {
            return new int[]{syntheticSubscriptionId(null, method, args)};
        }
        String methodName = method.getName().toLowerCase(java.util.Locale.ROOT);
        if (method.getReturnType() == String.class
                && (methodName.contains("subscriberid") || methodName.contains("imsi"))) {
            return VirtualDeviceIdentity.getProfileImsi(
                    BlackBoxCore.getContext(), BActivityThread.getAppPackageName(),
                    BActivityThread.getUserId(), options.simOperatorCode);
        }
        if (method.getReturnType() == String.class
                && (methodName.contains("iccserial") || methodName.contains("icc_id")
                || methodName.contains("iccid") || methodName.contains("simserialnumber"))) {
            return ITelephonyManagerProxy.simulatedIccid(options);
        }
        if (result instanceof SubscriptionInfo) {
            return applyProfile((SubscriptionInfo) result, options, method, args);
        }
        if (result == null && SubscriptionInfo.class.isAssignableFrom(method.getReturnType())) {
            return applyProfile(null, options, method, args);
        }
        if (result instanceof List<?>) {
            List<Object> rewritten = new ArrayList<>(((List<?>) result).size());
            for (Object item : (List<?>) result) {
                rewritten.add(item instanceof SubscriptionInfo
                        ? applyProfile((SubscriptionInfo) item, options, method, args)
                        : item);
            }
            return rewritten;
        }
        return result;
    }

    private static void applyCountry(SubscriptionInfo info, String iso) {
        try {
            setLegacyField(info, "mCountryIso", iso.toLowerCase(java.util.Locale.ROOT));
        } catch (ReflectiveOperationException | RuntimeException error) {
            android.util.Log.w("ISubProxy", "Could not set the SIM subscription country", error);
        }
    }

    private static SubscriptionInfo applyProfile(
            SubscriptionInfo info,
            CloneNetworkIdentityStore.Options options,
            Method sourceMethod,
            Object[] args
    ) {
        String iccid = ITelephonyManagerProxy.simulatedIccid(options);
        if (iccid == null) return null;
        String mcc = options.simOperatorCode.substring(0, 3);
        String mnc = options.simOperatorCode.substring(3);
        try {
            if (info == null && android.os.Build.VERSION.SDK_INT == 34) {
                return createSimulatedSubscriptionApi34(options,
                        syntheticSubscriptionId(null, sourceMethod, args),
                        syntheticSlotIndex(null, sourceMethod, args), iccid,
                        ITelephonyManagerProxy.simulatedPhoneNumber(options), mcc, mnc);
            }
            if (info == null && (android.os.Build.VERSION.SDK_INT == 35 || android.os.Build.VERSION.SDK_INT == 36)) {
                return createSimulatedSubscription(options, syntheticSubscriptionId(null, sourceMethod, args),
                        syntheticSlotIndex(null, sourceMethod, args), iccid,
                        ITelephonyManagerProxy.simulatedPhoneNumber(options));
            }
            Class<?> builderClass = Class.forName(SubscriptionInfo.class.getName() + "$Builder");
            Object builder = info == null
                    ? builderClass.getDeclaredConstructor().newInstance()
                    : newBuilderFromInfo(builderClass, info);
            invokeBuilder(builderClass, builder, "setId", int.class,
                    syntheticSubscriptionId(info, sourceMethod, args));
            invokeBuilder(builderClass, builder, "setIccId", String.class, iccid);
            invokeBuilder(builderClass, builder, "setSimSlotIndex", int.class,
                    syntheticSlotIndex(info, sourceMethod, args));
            invokeBuilder(builderClass, builder, "setDisplayName", CharSequence.class,
                    options.simCarrierName.trim());
            invokeBuilder(builderClass, builder, "setCarrierName", CharSequence.class,
                    options.simCarrierName.trim());
            invokeBuilder(builderClass, builder, "setNumber", String.class,
                    ITelephonyManagerProxy.simulatedPhoneNumber(options));
            invokeBuilder(builderClass, builder, "setMcc", String.class, mcc);
            invokeBuilder(builderClass, builder, "setMnc", String.class, mnc);
            invokeBuilder(builderClass, builder, "setCountryIso", String.class,
                    options.simCountryIso.trim());
            Method build = builderClass.getDeclaredMethod("build");
            build.setAccessible(true);
            return (SubscriptionInfo) build.invoke(builder);
        } catch (ReflectiveOperationException | RuntimeException error) {
            android.util.Log.w("ISubProxy", "Could not build the selected SIM subscription view",
                    error);
            if (info == null) {
                SubscriptionInfo legacy = createLegacySubscription(
                        options, syntheticSubscriptionId(null, sourceMethod, args),
                        syntheticSlotIndex(null, sourceMethod, args), iccid, mcc, mnc,
                        ITelephonyManagerProxy.simulatedPhoneNumber(options));
                if (legacy != null) return legacy;
            }
            return info == null ? null : applyProfileWithLegacyFields(info, options, iccid, mcc, mnc);
        }
    }

    /** API 34 has a different SubscriptionInfo parcel layout from API 35+. */
    private static SubscriptionInfo createSimulatedSubscriptionApi34(
            CloneNetworkIdentityStore.Options options, int id, int slot, String iccid,
            String number, String mcc, String mnc) throws ReflectiveOperationException {
        SubscriptionInfo partial = null;
        for (int layout = 0; layout < 3; layout++) {
            try {
                SubscriptionInfo result = createApi34SubscriptionLayout(
                        options, id, slot, iccid, number, mcc, mnc, layout);
                if (result != null && matchesSimProfile(result, options, id, slot, iccid)) {
                    android.util.Log.i("ISubProxy", "Using Android 14 subscription parcel layout " + layout);
                    return result;
                }
                if (result != null) {
                    android.util.Log.w("ISubProxy", "Android 14 subscription layout " + layout
                            + " did not preserve profile fields: country=" + result.getCountryIso()
                            + " mcc=" + result.getMccString() + " mnc=" + result.getMncString());
                    if (hasCoreSimIdentity(result, options, id, slot, iccid)) partial = result;
                }
            } catch (RuntimeException error) {
                android.util.Log.w("ISubProxy", "Android 14 subscription parcel layout "
                        + layout + " was rejected by this framework", error);
            }
        }
        if (partial != null) {
            android.util.Log.w("ISubProxy", "Using partial Android 14 subscription view; "
                    + "TelephonyManager still supplies the emulated country and operator codes");
            return partial;
        }
        throw new IllegalStateException("No compatible Android 14 subscription parcel layout");
    }

    private static SubscriptionInfo createApi34SubscriptionLayout(
            CloneNetworkIdentityStore.Options options, int id, int slot, String iccid,
            String number, String mcc, String mnc, int layout) {
        android.os.Parcel data = android.os.Parcel.obtain();
        android.graphics.Bitmap legacyIcon = null;
        try {
            String carrier = options.simCarrierName.trim();
            data.writeInt(id);
            data.writeString(iccid);
            data.writeInt(slot);
            android.text.TextUtils.writeToParcel(carrier, data, 0); // display name
            android.text.TextUtils.writeToParcel(carrier, data, 0); // carrier name
            data.writeInt(0); // display name source
            data.writeInt(0); // icon tint
            data.writeString(number == null ? "" : number);
            data.writeInt(0); // data roaming disabled
            if (layout == 0) {
                data.writeString(mcc);
                data.writeString(mnc);
            } else {
                // Some Android 14 vendor builds still use the pre-Android-14 integer MCC/MNC form.
                data.writeInt(Integer.parseInt(mcc));
                data.writeInt(Integer.parseInt(mnc));
            }
            data.writeString(options.simCountryIso.trim());
            if (layout == 2) {
                // Older SubscriptionInfo parcel readers require a bitmap immediately after country.
                legacyIcon = android.graphics.Bitmap.createBitmap(
                        1, 1, android.graphics.Bitmap.Config.ARGB_8888);
                legacyIcon.writeToParcel(data, 0);
            } else {
                data.writeBoolean(false); // not embedded
                data.writeTypedArray(null, 0); // native access rules
                data.writeString(iccid); // card string
                data.writeInt(-1); // card ID
                data.writeInt(-1); // invalid port index
                data.writeBoolean(false); // not opportunistic
                data.writeString(null); // null string marker is shared with readString8
                data.writeBoolean(false); // group enabled
                data.writeInt(-1); // unknown carrier ID
                data.writeInt(-1); // unset profile class
                data.writeInt(0); // local SIM subscription
                data.writeStringArray(new String[0]); // EHPLMNs
                data.writeStringArray(new String[0]); // HPLMNs
                data.writeString(""); // group owner
                data.writeTypedArray(null, 0); // carrier configuration access rules
                data.writeBoolean(true); // UICC applications enabled
                data.writeInt(0); // unknown usage setting
            }
            data.setDataPosition(0);
            return SubscriptionInfo.CREATOR.createFromParcel(data);
        } finally {
            if (legacyIcon != null) legacyIcon.recycle();
            data.recycle();
        }
    }

    private static boolean matchesSimProfile(SubscriptionInfo result,
            CloneNetworkIdentityStore.Options options, int id, int slot, String iccid) {
        boolean carrierMatches = options.simCarrierName.trim().contentEquals(result.getCarrierName());
        boolean operatorMatches = options.simOperatorCode.equals(
                result.getMccString() + result.getMncString());
        return hasCoreSimIdentity(result, options, id, slot, iccid)
                && options.simCountryIso.trim().equals(result.getCountryIso())
                && operatorMatches;
    }

    private static boolean hasCoreSimIdentity(SubscriptionInfo result,
            CloneNetworkIdentityStore.Options options, int id, int slot, String iccid) {
        boolean carrierMatches = options.simCarrierName.trim().contentEquals(result.getCarrierName());
        return id == result.getSubscriptionId()
                && slot == result.getSimSlotIndex()
                && carrierMatches
                && iccid.equals(result.getIccId());
    }

    // The local Parcelable layout is version-specific. Only use it for API 35/36,
    // where an app cannot rely on access to SubscriptionInfo.Builder.
    static SubscriptionInfo createSimulatedSubscription(CloneNetworkIdentityStore.Options options,
            int id, int slot, String iccid, String number) {
        android.os.Parcel data = android.os.Parcel.obtain();
        try {
            String carrier = options.simCarrierName.trim();
            data.writeInt(id);
            data.writeString(iccid);
            data.writeInt(slot);
            android.text.TextUtils.writeToParcel(carrier, data, 0); // display name
            android.text.TextUtils.writeToParcel(carrier, data, 0); // carrier name
            data.writeInt(0); // display name source
            data.writeInt(0); // icon tint
            data.writeString(number == null ? "" : number);
            data.writeInt(0); // roaming disabled
            data.writeString(options.simOperatorCode.substring(0, 3));
            data.writeString(options.simOperatorCode.substring(3));
            data.writeString(options.simCountryIso.trim());
            data.writeBoolean(false); // embedded
            data.writeTypedArray(null, 0); // native access rules
            data.writeString(""); // card string
            data.writeInt(-1); // card ID
            data.writeInt(0); // port
            data.writeBoolean(false); // opportunistic
            data.writeString(null); // null group UUID (same null encoding for UTF-8 and UTF-16)
            data.writeBoolean(false); // group disabled
            data.writeInt(-1); // unknown carrier ID
            data.writeInt(-1); // unset profile class
            data.writeInt(0); // local SIM
            data.writeStringArray(new String[0]); // equivalent home networks
            data.writeStringArray(new String[0]); // home networks
            data.writeString(""); // group owner
            data.writeTypedArray(null, 0); // carrier configuration access rules
            data.writeBoolean(true); // UICC applications enabled
            data.writeInt(0); // default usage
            data.writeBoolean(false); // satellite-only network
            data.writeInt(0); // service capabilities
            data.writeInt(0); // transfer status
            if (android.os.Build.VERSION.SDK_INT == 36) data.writeBoolean(false); // satellite emergency support
            data.setDataPosition(0);
            SubscriptionInfo result = SubscriptionInfo.CREATOR.createFromParcel(data);
            if (data.dataAvail() != 0 || id != result.getSubscriptionId() || slot != result.getSimSlotIndex()
                    || !options.simCountryIso.trim().equals(result.getCountryIso())
                    || !carrier.contentEquals(result.getCarrierName())
                    || !options.simOperatorCode.equals(result.getMccString() + result.getMncString())) {
                throw new IllegalStateException("Unexpected subscription parcel layout");
            }
            return result;
        } finally {
            data.recycle();
        }
    }

    private static Object newBuilderFromInfo(Class<?> builderClass, SubscriptionInfo info)
            throws ReflectiveOperationException {
        try {
            Constructor<?> copyConstructor = builderClass.getDeclaredConstructor(SubscriptionInfo.class);
            copyConstructor.setAccessible(true);
            return copyConstructor.newInstance(info);
        } catch (NoSuchMethodException unavailable) {
            return builderClass.getDeclaredConstructor().newInstance();
        }
    }

    /**
     * Some Android 14 vendor frameworks omit Builder's no-argument constructor. Fall back to
     * the deprecated public SubscriptionInfo constructor when it is available at runtime.
     */
    private static SubscriptionInfo createLegacySubscription(
            CloneNetworkIdentityStore.Options options, int id, int slot, String iccid,
            String mcc, String mnc, String number) {
        Constructor<?> selected = null;
        for (Constructor<?> constructor : SubscriptionInfo.class.getDeclaredConstructors()) {
            Class<?>[] types = constructor.getParameterTypes();
            if (types.length < 16 || !hasLegacySubscriptionPrefix(types)) continue;
            if (selected == null || types.length < selected.getParameterTypes().length) {
                selected = constructor;
            }
        }
        if (selected == null) {
            StringBuilder signatures = new StringBuilder();
            for (Constructor<?> constructor : SubscriptionInfo.class.getDeclaredConstructors()) {
                if (signatures.length() > 0) signatures.append(" | ");
                signatures.append(constructor.toGenericString());
            }
            android.util.Log.w("ISubProxy", "No compatible legacy SubscriptionInfo constructor; runtime="
                    + signatures);
            return null;
        }
        try {
            Class<?>[] types = selected.getParameterTypes();
            Object[] values = new Object[types.length];
            for (int i = 0; i < values.length; i++) values[i] = defaultValue(types[i]);
            String carrier = options.simCarrierName.trim();
            values[0] = id;
            values[1] = iccid;
            values[2] = slot;
            values[3] = carrier;
            values[4] = carrier;
            values[5] = 0; // default display name source
            values[6] = 0; // icon tint
            values[7] = number == null ? "" : number;
            values[8] = 0; // roaming disabled
            values[9] = null; // icon bitmap
            values[10] = mcc;
            values[11] = mnc;
            values[12] = options.simCountryIso.trim();
            values[13] = false; // embedded
            values[14] = null; // native access rules
            values[15] = ""; // card string
            selected.setAccessible(true);
            return (SubscriptionInfo) selected.newInstance(values);
        } catch (ReflectiveOperationException | RuntimeException error) {
            android.util.Log.w("ISubProxy", "Could not create legacy SIM subscription view", error);
            return null;
        }
    }

    private static boolean hasLegacySubscriptionPrefix(Class<?>[] types) {
        return types[0] == int.class
                && types[1] == String.class
                && types[2] == int.class
                && CharSequence.class.isAssignableFrom(types[3])
                && CharSequence.class.isAssignableFrom(types[4])
                && types[5] == int.class
                && types[6] == int.class
                && types[7] == String.class
                && types[8] == int.class
                && "android.graphics.Bitmap".equals(types[9].getName())
                && types[10] == String.class
                && types[11] == String.class
                && types[12] == String.class
                && types[13] == boolean.class
                && types[14].isArray()
                && types[15] == String.class;
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == char.class) return '\0';
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        return null;
    }

    private static void invokeBuilder(
            Class<?> builderClass, Object builder, String methodName, Class<?> parameterType,
            Object value) throws ReflectiveOperationException {
        Method setter = builderClass.getDeclaredMethod(methodName, parameterType);
        setter.setAccessible(true);
        setter.invoke(builder, value);
    }

    private static SubscriptionInfo applyProfileWithLegacyFields(
            SubscriptionInfo info,
            CloneNetworkIdentityStore.Options options,
            String iccid,
            String mcc,
            String mnc
    ) {
        try {
            setLegacyField(info, "mIccId", iccid);
            setLegacyField(info, "mCarrierName", options.simCarrierName.trim());
            setLegacyField(info, "mDisplayName", options.simCarrierName.trim());
            setLegacyField(info, "mNumber", ITelephonyManagerProxy.simulatedPhoneNumber(options));
            setLegacyField(info, "mCountryIso", options.simCountryIso.trim());
            setLegacyField(info, "mMcc", mcc);
            setLegacyField(info, "mMnc", mnc);
            return info;
        } catch (ReflectiveOperationException | RuntimeException error) {
            android.util.Log.w("ISubProxy", "Could not update legacy SIM subscription view", error);
            return null;
        }
    }

    private static void setLegacyField(Object target, String name, String value)
            throws ReflectiveOperationException {
        Class<?> current = target.getClass();
        while (current != null) {
            try {
                java.lang.reflect.Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                if (field.getType() == int.class || field.getType() == Integer.class) {
                    field.set(target, Integer.parseInt(value));
                } else {
                    field.set(target, value);
                }
                return;
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static int syntheticSubscriptionId(
            SubscriptionInfo info, Method sourceMethod, Object[] args) {
        if ("getActiveSubIdList".equals(sourceMethod.getName())) return 1;
        if (info != null && info.getSubscriptionId() >= 0) return info.getSubscriptionId();
        if ("getActiveSubscriptionInfo".equals(sourceMethod.getName())
                && args != null && args.length > 0 && args[0] instanceof Integer
                && (Integer) args[0] >= 0) {
            return (Integer) args[0];
        }
        return 1;
    }

    private static int syntheticSlotIndex(
            SubscriptionInfo info, Method sourceMethod, Object[] args) {
        if (info != null && info.getSimSlotIndex() >= 0) return info.getSimSlotIndex();
        if (sourceMethod.getName().contains("ForSimSlotIndex")
                && args != null && args.length > 0 && args[0] instanceof Integer
                && (Integer) args[0] >= 0) {
            return (Integer) args[0];
        }
        return 0;
    }

    private static boolean isSubscriptionInfoList(Method method) {
        String methodName = method.getName().toLowerCase(java.util.Locale.ROOT);
        return methodName.contains("subscriptioninfo") || methodName.contains("subinfolist");
    }

    private static Object hidePhoneNumber(Object who, Method method, Object[] args) throws Throwable {
        String override = phoneNumberOverride(ITelephonyManagerProxy.identityOptions());
        if (override != null) return override;
        return method.invoke(who, args);
    }

    static String phoneNumberOverride(
            top.niunaijun.blackbox.core.CloneNetworkIdentityStore.Options options
    ) {
        String simulated = ITelephonyManagerProxy.simulatedPhoneNumber(options);
        if (simulated != null) return simulated;
        return ITelephonyManagerProxy.shouldSuppressPhoneNumber(options) ? "" : null;
    }

    @ProxyMethod("getPhoneNumber")
    public static class GetPhoneNumber extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return hidePhoneNumber(who, method, args);
        }
    }

    @ProxyMethod("getPhoneNumberFromFirstAvailableSource")
    public static class GetPhoneNumberFromFirstAvailableSource extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return hidePhoneNumber(who, method, args);
        }
    }
}
