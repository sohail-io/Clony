package top.niunaijun.blackbox.fake.service;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.OutcomeReceiver;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.concurrent.Executor;

import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.utils.FrameworkServiceCache;
import top.niunaijun.blackbox.utils.Slog;

/**
 * Convert unsupported privileged provider filters into the normal no-credential result.
 * This keeps the platform's provider restriction intact and lets virtual apps fall back to
 * their regular sign-in UI instead of crashing on CredentialManager's permission check.
 */
public final class ICredentialManagerProxy extends BinderInvocationStub {
    private static final String TAG = "CredentialManagerStub";
    private static final String SERVICE_NAME = "credential";
    private static final String SERVICE_INTERFACE = "android.credentials.ICredentialManager";
    private static final String ALLOWED_PROVIDERS_PERMISSION =
            "android.permission.CREDENTIAL_MANAGER_SET_ALLOWED_PROVIDERS";
    private static final String NO_CREDENTIAL_TYPE =
            "android.credentials.GetCredentialException.TYPE_NO_CREDENTIAL";
    private static final String INSTAGRAM_PACKAGE = "com.instagram.android";
    private static volatile Object sCredentialManagerInterface;

    public ICredentialManagerProxy() {
        super(BRServiceManager.get().getService(SERVICE_NAME));
    }

    @Override
    protected Object getWho() {
        // Let framework code create its own hidden ICredentialManager interface. Android 17
        // blocks both Stub.asInterface() and ordinary reflection on CredentialManager.mService;
        // FrameworkServiceCache uses the runtime field-type lookup supported by NativeCore.
        try {
            Object manager = BlackBoxCore.getContext().getSystemService(SERVICE_NAME);
            Object service = FrameworkServiceCache.get(manager, SERVICE_INTERFACE);
            Slog.i(TAG, "CredentialManager interface acquired from framework cache: "
                    + service.getClass().getName());
            return service;
        } catch (ReflectiveOperationException | RuntimeException frameworkCacheError) {
            // Keep the older framework path for releases where the field-type cache helper is
            // unavailable but Stub.asInterface remains part of the accessible surface.
            try {
                Class<?> stub = Class.forName("android.credentials.ICredentialManager$Stub");
                return stub.getMethod("asInterface", IBinder.class).invoke(null,
                        BRServiceManager.get().getService(SERVICE_NAME));
            } catch (ReflectiveOperationException legacyError) {
                legacyError.addSuppressed(frameworkCacheError);
                throw new IllegalStateException("Cannot obtain credential manager service", legacyError);
            }
        }
    }

    @Override
    protected void inject(Object base, Object proxy) {
        sCredentialManagerInterface = proxy;
        replaceSystemService(SERVICE_NAME);
        if (!installForContext(BlackBoxCore.getContext())) {
            throw new IllegalStateException("Could not route host CredentialManager through proxy");
        }
    }

    /** Installs the binder proxy into the specific process/context manager cache. */
    public static boolean installForContext(Context context) {
        if (context == null || sCredentialManagerInterface == null) return false;
        Object manager = context.getSystemService(SERVICE_NAME);
        if (manager == null) {
            Slog.w(TAG, "CredentialManager unavailable for context package="
                    + context.getPackageName());
            return false;
        }

        try {
            FrameworkServiceCache.set(manager, SERVICE_INTERFACE, sCredentialManagerInterface);
            if (FrameworkServiceCache.get(manager, SERVICE_INTERFACE) == sCredentialManagerInterface) {
                Slog.i(TAG, "CredentialManager proxy installed for context package="
                        + context.getPackageName() + " user=" + BActivityThread.getUserId());
                return true;
            }
        } catch (ReflectiveOperationException | RuntimeException error) {
            Slog.w(TAG, "Could not patch CredentialManager context cache: "
                    + error.getClass().getSimpleName());
        }
        Slog.w(TAG, "CredentialManager context cache did not accept proxy package="
                + context.getPackageName());
        return false;
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @ProxyMethod("executeGetCredential")
    public static class ExecuteGetCredential extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = BActivityThread.getAppPackageName();
            if (packageName == null || args == null || args.length < 2) {
                return method.invoke(who, args);
            }

            Slog.d(TAG, "CredentialManager route method=" + method.getName()
                    + " package=" + packageName + " user=" + BActivityThread.getUserId());
            // Instagram's passkey lookup launches the host Google credential chooser from a
            // virtual activity. That chooser cannot complete the virtual app flow, so report
            // the normal empty result and let Instagram continue with its password form.
            if (completeInstagramPasskeyFallback(packageName, args[1])) {
                Slog.i(TAG, "CredentialManager fallback=NO_CREDENTIAL package=" + packageName
                        + " reason=virtual-passkey-chooser");
                return null;
            }
            if (completeNoCredentialFallback(args[0], args[1], true,
                    hasAllowedProvidersPermission())) {
                Slog.i(TAG, "CredentialManager fallback=NO_CREDENTIAL package=" + packageName
                        + " user=" + BActivityThread.getUserId());
                return null;
            }
            try {
                return method.invoke(who, args);
            } catch (InvocationTargetException error) {
                Throwable cause = error.getCause();
                if (isAllowedProvidersPermissionDenied(cause)) {
                    deliverNoCredential(args[1]);
                    Slog.i(TAG, "CredentialManager fallback=NO_CREDENTIAL permission="
                            + ALLOWED_PROVIDERS_PERMISSION + " package=" + packageName
                            + " user=" + BActivityThread.getUserId());
                    return null;
                }
                throw cause;
            } catch (SecurityException error) {
                if (!isAllowedProvidersPermissionDenied(error)) throw error;
                deliverNoCredential(args[1]);
                Slog.i(TAG, "CredentialManager fallback=NO_CREDENTIAL permission="
                        + ALLOWED_PROVIDERS_PERMISSION + " package=" + packageName
                        + " user=" + BActivityThread.getUserId());
                return null;
            }
        }

        public static boolean completeInstagramPasskeyFallback(String packageName,
                                                                Object callback) throws Throwable {
            if (!INSTAGRAM_PACKAGE.equals(packageName)) return false;
            deliverNoCredential(callback);
            return true;
        }

        private static boolean isAllowedProvidersPermissionDenied(Throwable error) {
            return error instanceof SecurityException
                    && error.getMessage() != null
                    && error.getMessage().contains(ALLOWED_PROVIDERS_PERMISSION);
        }

        /** Returns true when a clone request was completed locally with the normal empty result. */
        public static boolean completeNoCredentialFallback(Object request, Object callback,
                                                            boolean virtualCaller,
                                                            boolean hasPermission) throws Throwable {
            if (!virtualCaller || hasPermission) return false;
            Boolean filtered = hasAllowedProviders(request);
            // An unreadable new request shape must not be sent to Android with unknown privileged
            // provider fields. Treat it as unavailable and let the app use its regular login UI.
            if (Boolean.FALSE.equals(filtered)) return false;
            deliverNoCredential(callback);
            return true;
        }

        private static Boolean hasAllowedProviders(Object request) {
            if (request == null) return null;
            try {
                Object options = request.getClass().getMethod("getCredentialOptions").invoke(request);
                if (!(options instanceof Iterable)) return null;
                for (Object option : (Iterable<?>) options) {
                    if (option == null) continue;
                    Object providers = option.getClass().getMethod("getAllowedProviders").invoke(option);
                    if (providers instanceof Collection && !((Collection<?>) providers).isEmpty()) {
                        return true;
                    }
                    if (providers instanceof Iterable && ((Iterable<?>) providers).iterator().hasNext()) {
                        return true;
                    }
                }
                return false;
            } catch (ReflectiveOperationException error) {
                Slog.w(TAG, "Could not inspect credential provider filter: " + error.getClass().getSimpleName());
                return null;
            }
        }

        private static boolean hasAllowedProvidersPermission() {
            return BlackBoxCore.getContext().checkSelfPermission(ALLOWED_PROVIDERS_PERMISSION)
                    == PackageManager.PERMISSION_GRANTED;
        }

        private static void deliverNoCredential(Object callback) {
            try {
                Method onError = callback.getClass().getMethod("onError", String.class, String.class);
                onError.invoke(callback, NO_CREDENTIAL_TYPE,
                        "No credential providers are available for this request.");
            } catch (InvocationTargetException error) {
                Slog.w(TAG, "Credential callback rejected no-credential result: "
                        + error.getCause().getClass().getSimpleName());
            } catch (NoSuchMethodException missingTransportMethod) {
                if (!dispatchNoCredentialToOutcomeReceiver(callback)) {
                    Slog.w(TAG, "Credential transport has no supported no-credential callback; "
                            + "letting Facebook continue without passkey results");
                }
            } catch (ReflectiveOperationException error) {
                Slog.w(TAG, "Credential callback reflection failed: " + error.getClass().getSimpleName());
            }
        }

        private static boolean dispatchNoCredentialToOutcomeReceiver(Object transport) {
            try {
                Object callback = readField(transport, "mCallback");
                Object executor = readField(transport, "mExecutor");
                if (!(callback instanceof OutcomeReceiver) || !(executor instanceof Executor)) {
                    return false;
                }
                android.credentials.GetCredentialException noCredential =
                        new android.credentials.GetCredentialException(NO_CREDENTIAL_TYPE,
                                "No credential providers are available for this request.");
                Executor callbackExecutor = (Executor) executor;
                OutcomeReceiver receiver = (OutcomeReceiver) callback;
                callbackExecutor.execute(() -> receiver.onError(noCredential));
                Slog.i(TAG, "CredentialManager fallback delivered through OutcomeReceiver transport="
                        + transport.getClass().getName());
                return true;
            } catch (Throwable fallbackError) {
                Slog.d(TAG, "OutcomeReceiver fallback unavailable: "
                        + fallbackError.getClass().getSimpleName());
                return false;
            }
        }

        private static Object readField(Object instance, String fieldName) throws ReflectiveOperationException {
            for (Class<?> type = instance.getClass(); type != null; type = type.getSuperclass()) {
                try {
                    Field field = type.getDeclaredField(fieldName);
                    field.setAccessible(true);
                    return field.get(instance);
                } catch (NoSuchFieldException ignored) {
                    // Continue through transport superclasses.
                }
            }
            throw new NoSuchFieldException(instance.getClass().getName() + "." + fieldName);
        }
    }
}
