package com.clony;

import android.accounts.AccountManager;
import android.accounts.AuthenticatorDescription;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.Collections;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.dispatcher.AppServiceDispatcher;
import top.niunaijun.blackbox.core.CrashHandler;
import top.niunaijun.blackbox.core.GmsCore;
import top.niunaijun.blackbox.core.system.BProcessManagerService;
import top.niunaijun.blackbox.core.system.accounts.BAccountManagerService;
import top.niunaijun.blackbox.core.system.accounts.BUserAccounts;
import top.niunaijun.blackbox.core.system.user.BUserInfo;
import top.niunaijun.blackbox.entity.AppConfig;
import top.niunaijun.blackbox.fake.delegate.ServiceConnectionDelegate;
import top.niunaijun.blackbox.fake.delegate.AppInstrumentation;
import top.niunaijun.blackbox.fake.frameworks.BAccountManager;
import top.niunaijun.blackbox.fake.service.IClipboardManagerProxy;
import top.niunaijun.blackbox.fake.service.IActivityManagerProxy;
import top.niunaijun.blackbox.fake.service.IAccountManagerProxy;
import top.niunaijun.blackbox.fake.service.context.ContentServiceStub;
import top.niunaijun.blackbox.proxy.record.ProxyServiceRecord;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class AuthenticationRuntimeRegressionTest {
    @Test public void outlookActivitiesRehydrateTheirParcelableIntentExtras() throws Exception {
        java.lang.reflect.Method parcelableForActivity = AppInstrumentation.class
                .getDeclaredMethod("outlookIntentParcelableClassName", String.class);
        parcelableForActivity.setAccessible(true);
        assertEquals("com.microsoft.office.outlook.models.AuthParameters",
                parcelableForActivity.invoke(null,
                        "com.microsoft.office.outlook.ui.InteractiveAuthActivity"));
        assertEquals("com.microsoft.office.outlook.olmcore.managers.telemetry.loginflow.AuthHelpTelemetryContext",
                parcelableForActivity.invoke(null,
                        "com.microsoft.office.outlook.ui.onboarding.oauth.OAuthActivity"));
        assertEquals("com.microsoft.office.outlook.compose.InitialData",
                parcelableForActivity.invoke(null,
                        "com.microsoft.office.outlook.compose.ComposeActivityWithFragmentAffinity"));
        assertEquals("com.microsoft.authentication.internal.OneAuthTransaction",
                parcelableForActivity.invoke(null,
                        "com.microsoft.authentication.internal.OneAuthNavigationActivity"));
        assertNull(parcelableForActivity.invoke(null, "com.microsoft.office.outlook.MainActivity"));
    }

    @Test public void setupWizardPartnerAuthorityIsNotClaimedByClony() {
        android.content.Context context = androidx.test.core.app.ApplicationProvider
                .getApplicationContext();
        android.content.pm.ProviderInfo provider = context.getPackageManager()
                .resolveContentProvider("com.google.android.setupwizard.partner", 0);
        assertTrue("Clony must not claim Google's SetupWizard authority",
                provider == null || !context.getPackageName().equals(provider.packageName));
    }

    @Test public void missingSetupWizardPartnerProviderUsesOnlyOptionalConfigFallback() {
        assertTrue(IActivityManagerProxy.GetContentProvider
                .shouldUseSetupWizardPartnerProviderFallback(
                        "com.google.android.setupwizard.partner", false, false));
        assertFalse(IActivityManagerProxy.GetContentProvider
                .shouldUseSetupWizardPartnerProviderFallback(
                        "com.google.android.setupwizard.partner", true, false));
        assertFalse(IActivityManagerProxy.GetContentProvider
                .shouldUseSetupWizardPartnerProviderFallback(
                        "com.google.android.setupwizard.partner", false, true));
        assertFalse(IActivityManagerProxy.GetContentProvider
                .shouldUseSetupWizardPartnerProviderFallback("settings", false, false));
    }

    @Test public void setupWizardPartnerFallbackUsesHostCallerPackage() {
        Object[] original = {new Object(), "com.google.android.gms",
                "com.google.android.setupwizard.partner", 0, true};
        Object[] fallback = IActivityManagerProxy.GetContentProvider
                .setupWizardFallbackArguments(original, 2, "com.tikviral");
        assertEquals("com.tikviral", fallback[1]);
        assertEquals("settings", fallback[2]);
        assertEquals("com.google.android.gms", original[1]);
        assertEquals("com.google.android.setupwizard.partner", original[2]);
    }

    @Test public void setupWizardPartnerFallbackReturnsLocalEmptyConfig() throws Exception {
        android.os.IInterface provider = IActivityManagerProxy.GetContentProvider
                .createEmptySetupWizardPartnerProvider();
        assertNotNull(provider.asBinder());

        Class<?> providerInterface = Class.forName("android.content.IContentProvider");
        java.lang.reflect.Method callMethod = null;
        for (java.lang.reflect.Method method : providerInterface.getMethods()) {
            if ("call".equals(method.getName())) {
                callMethod = method;
                break;
            }
        }
        assertNotNull("Content provider call method must be available", callMethod);
        Object response = callMethod.invoke(provider,
                new Object[callMethod.getParameterTypes().length]);
        assertTrue(response instanceof android.os.Bundle);
        assertTrue(((android.os.Bundle) response).isEmpty());
    }

    @Test public void clipboardRewritesCallerWithoutChangingAttributionOrPayload() {
        Object clip = new Object();
        Object[] args = {clip, "com.zhiliaoapp.musically", "feature-tag", 12345, 0};
        IClipboardManagerProxy.rewriteCaller(args, "com.clony", 12345, 10311);
        assertSame(clip, args[0]);
        assertEquals("com.clony", args[1]);
        assertEquals("feature-tag", args[2]);
        assertEquals(10311, args[3]);
        assertEquals(0, args[4]);
    }

    @Test public void clipboardProxySupportsPasteChecksAndListenerRegistration() {
        IClipboardManagerProxy proxy = new IClipboardManagerProxy();
        proxy.injectHook();
        android.content.ClipboardManager manager = (android.content.ClipboardManager)
                BlackBoxCore.getContext().getSystemService(android.content.Context.CLIPBOARD_SERVICE);
        android.content.ClipboardManager.OnPrimaryClipChangedListener listener = () -> { };
        manager.hasPrimaryClip();
        manager.addPrimaryClipChangedListener(listener);
        manager.removePrimaryClipChangedListener(listener);
    }

    @Test public void keyboardCallerRewritePreservesGuestEditor() {
        android.view.inputmethod.EditorInfo editor = new android.view.inputmethod.EditorInfo();
        editor.packageName = "com.zhiliaoapp.musically";
        editor.fieldId = 42;
        editor.inputType = android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS;
        android.view.inputmethod.EditorInfo forwarded = top.niunaijun.blackbox.fake.service.IInputMethodManagerProxy.forHost(editor, "com.clony");
        assertEquals("com.clony", forwarded.packageName);
        assertEquals("com.zhiliaoapp.musically", editor.packageName);
        assertEquals(editor.fieldId, forwarded.fieldId);
        assertEquals(editor.inputType, forwarded.inputType);
    }

    @Test public void networkCapabilitiesRewritesOnlyTheClonePackageArgument() {
        Object network = new Object();
        Object[] args = {network, "com.facebook.katana", "network-feature"};
        assertTrue(top.niunaijun.blackbox.fake.service.IConnectivityManagerProxy
                .rewriteVirtualCallerPackage(args, "com.facebook.katana", "com.clony"));
        assertSame(network, args[0]);
        assertEquals("com.clony", args[1]);
        assertEquals("network-feature", args[2]);

        Object[] unrelated = {network, "com.instagram.android", "network-feature"};
        assertFalse(top.niunaijun.blackbox.fake.service.IConnectivityManagerProxy
                .rewriteVirtualCallerPackage(unrelated, "com.facebook.katana", "com.clony"));
        assertEquals("com.instagram.android", unrelated[1]);
    }

    @Test public void filteredCredentialRequestGetsNormalNoCredentialCallback() throws Throwable {
        FakeCredentialCallback callback = new FakeCredentialCallback();
        FakeCredentialRequest request = new FakeCredentialRequest(Collections.singletonList(
                new FakeCredentialOption(Collections.singleton("com.android.credentials"))));
        assertTrue(top.niunaijun.blackbox.fake.service.ICredentialManagerProxy
                .ExecuteGetCredential.completeNoCredentialFallback(request, callback, true, false));
        assertEquals(1, callback.calls.get());
        assertEquals("android.credentials.GetCredentialException.TYPE_NO_CREDENTIAL", callback.type);

        FakeCredentialCallback unrestrictedCallback = new FakeCredentialCallback();
        FakeCredentialRequest unrestricted = new FakeCredentialRequest(Collections.singletonList(
                new FakeCredentialOption(Collections.emptyList())));
        assertFalse(top.niunaijun.blackbox.fake.service.ICredentialManagerProxy
                .ExecuteGetCredential.completeNoCredentialFallback(unrestricted,
                        unrestrictedCallback, true, false));
        assertEquals(0, unrestrictedCallback.calls.get());

        FakeCredentialCallback privilegedCallback = new FakeCredentialCallback();
        assertFalse(top.niunaijun.blackbox.fake.service.ICredentialManagerProxy
                .ExecuteGetCredential.completeNoCredentialFallback(request,
                        privilegedCallback, true, true));
        assertEquals(0, privilegedCallback.calls.get());
    }

    @Test public void instagramPasskeyLookupFallsBackToPasswordLogin() throws Throwable {
        FakeCredentialCallback instagramCallback = new FakeCredentialCallback();
        assertTrue(top.niunaijun.blackbox.fake.service.ICredentialManagerProxy
                .ExecuteGetCredential.completeInstagramPasskeyFallback(
                        "com.instagram.android", instagramCallback));
        assertEquals(1, instagramCallback.calls.get());
        assertEquals("android.credentials.GetCredentialException.TYPE_NO_CREDENTIAL",
                instagramCallback.type);

        FakeCredentialCallback otherCallback = new FakeCredentialCallback();
        assertFalse(top.niunaijun.blackbox.fake.service.ICredentialManagerProxy
                .ExecuteGetCredential.completeInstagramPasskeyFallback(
                        "com.zhiliaoapp.musically", otherCallback));
        assertEquals(0, otherCallback.calls.get());
    }

    @Test public void instagramContentCaptureOptOutIsAppliedOnlyToInstagramContexts() {
        org.junit.Assume.assumeTrue(android.os.Build.VERSION.SDK_INT
                >= android.os.Build.VERSION_CODES.Q);
        android.content.Context context = androidx.test.platform.app.InstrumentationRegistry
                .getInstrumentation().getTargetContext();
        android.view.contentcapture.ContentCaptureManager manager = context.getSystemService(
                android.view.contentcapture.ContentCaptureManager.class);
        boolean wasEnabled = manager != null && manager.isContentCaptureEnabled();
        android.view.View decor = new android.view.View(context);
        try {
            assertFalse(top.niunaijun.blackbox.fake.delegate.AppInstrumentation
                    .disableInstagramContentCapture(context, decor));
            assertTrue(top.niunaijun.blackbox.fake.delegate.AppInstrumentation
                    .disableInstagramContentCapture(new android.content.ContextWrapper(context) {
                        @Override public String getPackageName() { return "com.instagram.android"; }
                    }, decor));
            assertEquals(android.view.View.IMPORTANT_FOR_CONTENT_CAPTURE_NO,
                    decor.getImportantForContentCapture());
            if (manager != null) assertFalse(manager.isContentCaptureEnabled());
        } finally {
            if (manager != null) manager.setContentCaptureEnabled(wasEnabled);
        }
    }

    @Test public void staleFacebookActivityMetadataCanBeBoundToVirtualApplication() {
        String packageName = "com.facebook.katana";
        ComponentName component = new ComponentName(packageName,
                "com.facebook.katana.activity.FbMainTabActivity");
        Intent intent = new Intent().setComponent(component);
        assertTrue(top.niunaijun.blackbox.app.VirtualActivityResolver
                .targetsVirtualPackage(intent, packageName));
        assertFalse(top.niunaijun.blackbox.app.VirtualActivityResolver
                .targetsVirtualPackage(intent, "com.instagram.android"));

        ActivityInfo hostInfo = new ActivityInfo();
        hostInfo.packageName = packageName;
        hostInfo.name = component.getClassName();
        hostInfo.applicationInfo = new ApplicationInfo();
        hostInfo.applicationInfo.packageName = packageName;
        hostInfo.applicationInfo.uid = 10314;
        ApplicationInfo virtualApp = new ApplicationInfo();
        virtualApp.packageName = packageName;
        virtualApp.uid = 190314;
        ActivityInfo virtualInfo = top.niunaijun.blackbox.app.VirtualActivityResolver
                .attachVirtualApplication(hostInfo, virtualApp);
        assertNotNull(virtualInfo);
        assertEquals(component.getClassName(), virtualInfo.name);
        assertEquals(190314, virtualInfo.applicationInfo.uid);
        assertEquals(10314, hostInfo.applicationInfo.uid);
    }

    @Test public void installedFacebookCloneResolvesExplicitInternalActivity() throws Exception {
        BlackBoxCore runtime = BlackBoxCore.get();
        String packageName = "com.facebook.katana";
        ComponentName component = new ComponentName(packageName,
                "com.facebook.katana.activity.FbMainTabActivity");
        try {
            BlackBoxCore.getPackageManager().getActivityInfo(component, 0);
        } catch (android.content.pm.PackageManager.NameNotFoundException missing) {
            org.junit.Assume.assumeNoException("Facebook component is unavailable on this device", missing);
        }

        int userId = nextDisposableUserId(runtime);
        assertNotNull(runtime.createUser(userId));
        try {
            top.niunaijun.blackbox.entity.pm.InstallResult installed =
                    runtime.installInstalledPackageAsUser(packageName, userId);
            assertNotNull(installed);
            assertTrue(installed.msg, installed.success);
            ResolveInfo resolved = runtime.getBPackageManager().resolveActivity(
                    new Intent().setComponent(component), 0, null, userId);
            assertNotNull("Explicit Facebook activity must resolve in the clone", resolved);
            assertEquals(packageName, resolved.activityInfo.packageName);
            assertNotEquals(BlackBoxCore.getHostUid(),
                    resolved.activityInfo.applicationInfo.uid);
            assertTrue(resolved.activityInfo.applicationInfo.dataDir
                    .contains("/" + userId + "/" + packageName));
        } finally {
            runtime.deleteUser(userId);
        }
    }

    public static class FakeCredentialRequest {
        private final Iterable<FakeCredentialOption> options;
        FakeCredentialRequest(Iterable<FakeCredentialOption> options) { this.options = options; }
        public Iterable<FakeCredentialOption> getCredentialOptions() { return options; }
    }

    public static class FakeCredentialOption {
        private final Iterable<String> providers;
        FakeCredentialOption(Iterable<String> providers) { this.providers = providers; }
        public Iterable<String> getAllowedProviders() { return providers; }
    }

    public static class FakeCredentialCallback {
        final AtomicInteger calls = new AtomicInteger();
        String type;
        public void onError(String type, String message) {
            this.type = type;
            calls.incrementAndGet();
        }
    }

    @Test public void virtualBroadcastUserMapsToPhysicalHostUser() {
        assertEquals(0, IActivityManagerProxy.BroadcastIntent.rewriteBroadcastUser(-1, 0));
        assertEquals(0, IActivityManagerProxy.BroadcastIntent.rewriteBroadcastUser(13, 0));
        assertEquals(0, IActivityManagerProxy.BroadcastIntent.hostUserId());
    }

    @Test public void virtualGoogleRestrictionsDoNotQueryHostUserManager() {
        assertTrue(top.niunaijun.blackbox.fake.service.IUserManagerProxy
                .shouldReturnEmptyVirtualRestrictions("com.google.android.gms", "com.google.android.gms"));
        assertFalse(top.niunaijun.blackbox.fake.service.IUserManagerProxy
                .shouldReturnEmptyVirtualRestrictions("com.example.other", "com.google.android.gms"));
    }

    @Test public void googleAccountIntroSeesItsVirtualUserAsMainUser() {
        assertTrue(top.niunaijun.blackbox.fake.service.IUserManagerProxy
                .shouldReportMainUser("com.google.android.gms"));
        assertFalse(top.niunaijun.blackbox.fake.service.IUserManagerProxy
                .shouldReportMainUser("com.google.android.gsf"));
        assertFalse(top.niunaijun.blackbox.fake.service.IUserManagerProxy
                .shouldReportMainUser("com.example.other"));
    }

    @Test public void googleAccountIntroKeepsItsTrustedVirtualLauncherIdentity() {
        android.content.pm.ActivityInfo accountIntro = new android.content.pm.ActivityInfo();
        accountIntro.packageName = "com.google.android.gms";
        accountIntro.name = "com.google.android.gms.auth.uiflows.addaccount.AccountIntroActivity";
        assertEquals("com.google.android.gms",
                top.niunaijun.blackbox.core.system.am.ActivityStack
                        .fallbackCallingPackage(accountIntro, "com.tikviral"));
        assertEquals("com.google.android.gms",
                top.niunaijun.blackbox.core.system.am.ActivityStack
                        .fallbackCallingPackage("com.google.android.gms",
                                "com.google.android.gms.auth.uiflows.addaccount.AccountIntroActivity",
                                "com.tikviral"));

        accountIntro.name = "com.google.android.gms.auth.uiflows.other.OtherActivity";
        assertEquals("com.tikviral",
                top.niunaijun.blackbox.core.system.am.ActivityStack
                        .fallbackCallingPackage(accountIntro, "com.tikviral"));
    }

    @Test public void googleAccountResultLaunchKeepsItsCallerTask() {
        android.content.pm.ActivityInfo accountIntro = new android.content.pm.ActivityInfo();
        accountIntro.packageName = "com.google.android.gms";
        accountIntro.name = "com.google.android.gms.auth.uiflows.addaccount.AccountIntroActivity";
        assertTrue(top.niunaijun.blackbox.core.system.am.ActivityStack
                .shouldLaunchGoogleAccountActivityForResultInCallerTask(accountIntro, true, 1));
        assertFalse(top.niunaijun.blackbox.core.system.am.ActivityStack
                .shouldLaunchGoogleAccountActivityForResultInCallerTask(accountIntro, true, -1));
        assertFalse(top.niunaijun.blackbox.core.system.am.ActivityStack
                .shouldLaunchGoogleAccountActivityForResultInCallerTask(accountIntro, false, 1));

        accountIntro.packageName = "com.example.other";
        assertFalse(top.niunaijun.blackbox.core.system.am.ActivityStack
                .shouldLaunchGoogleAccountActivityForResultInCallerTask(accountIntro, true, 1));

        accountIntro.packageName = "com.google.android.gm";
        accountIntro.name = "com.google.android.gm.setup.AccountSetupFinalGmail";
        assertTrue(top.niunaijun.blackbox.core.system.am.ActivityStack
                .shouldLaunchGoogleAccountActivityForResultInCallerTask(accountIntro, true, 1));
    }

    @Test public void packageUidLookupUsesTheVirtualApplicationInfoUid() {
        android.content.pm.PackageInfo packageInfo = new android.content.pm.PackageInfo();
        packageInfo.applicationInfo = new android.content.pm.ApplicationInfo();
        packageInfo.applicationInfo.uid = 10313;
        assertEquals(10313, top.niunaijun.blackbox.fake.service.IPackageManagerProxy.GetPackageUid
                .virtualPackageUid(packageInfo));
        assertEquals(-1, top.niunaijun.blackbox.fake.service.IPackageManagerProxy.GetPackageUid
                .virtualPackageUid(null));
        packageInfo.applicationInfo.uid = 0;
        assertEquals(-1, top.niunaijun.blackbox.fake.service.IPackageManagerProxy.GetPackageUid
                .virtualPackageUid(packageInfo));
    }

    @Test public void installedTikTokCloneHasAResolvableVirtualUid() {
        BlackBoxCore runtime = BlackBoxCore.get();
        boolean found = false;
        for (BUserInfo user : runtime.getUsers()) {
            for (String pkg : new String[]{"com.zhiliaoapp.musically", "com.ss.android.ugc.trill"}) {
                if (!runtime.isInstalled(pkg, user.id)) continue;
                android.content.pm.PackageInfo packageInfo = runtime.getBPackageManager()
                        .getPackageInfo(pkg, 0, user.id);
                assertNotNull(packageInfo);
                assertNotNull(packageInfo.applicationInfo);
                int virtualUid = top.niunaijun.blackbox.fake.service.IPackageManagerProxy.GetPackageUid
                        .virtualPackageUid(packageInfo);
                assertEquals(packageInfo.applicationInfo.uid, virtualUid);
                assertNotEquals("The clone must not report Clony's host UID",
                        BlackBoxCore.getHostUid(), virtualUid);
                found = true;
            }
        }
        assertTrue("Expected the saved TikTok clone to remain installed", found);
    }

    @Test public void virtualGoogleAccountPickerHasNoDevicePolicyRestrictions() {
        assertEquals(0, top.niunaijun.blackbox.fake.service.IDevicePolicyManagerProxy
                .virtualDisabledAccountTypes().length);
    }

    @Test public void proxyActivityDoesNotExposeGuestIntentInFrameworkExtras() {
        Intent stub = new Intent();
        Intent target = new Intent("test.guest.activity");
        top.niunaijun.blackbox.proxy.record.ProxyActivityRecord.saveStub(
                stub, target, activityInfo(), new Binder(), 13);
        assertNull("Guest Activity intent must stay in the virtual runtime record",
                stub.getParcelableExtra("_B_|_target_"));
        Parcel parcel = Parcel.obtain();
        try {
            stub.writeToParcel(parcel, 0);
            assertEquals("test.guest.activity", target.getAction());
        } finally { parcel.recycle(); }
    }

    @Test public void callbackPreservesSessionAndResolvedComponent() throws Exception {
        verifyCallback(true);
    }

    @Test public void callbackSupportsOlderFrameworkLayout() throws Exception {
        verifyCallback(false);
    }

    private void verifyCallback(boolean sessionLayout) throws Exception {
        ComponentName component = new ComponentName("com.google.android.gms", "SignInService");
        IBinder service = new Binder();
        IBinder session = new Binder();
        AtomicInteger received = new AtomicInteger();
        Binder receiver = new Binder() {
            @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                data.enforceInterface("android.app.IServiceConnection");
                assertEquals(1, data.readInt());
                assertEquals(component, ComponentName.CREATOR.createFromParcel(data));
                assertSame(service, data.readStrongBinder());
                if (sessionLayout) assertSame(session, data.readStrongBinder());
                assertEquals(0, data.readInt());
                assertEquals(0, data.dataAvail());
                received.incrementAndGet();
                return true;
            }
        };
        ServiceConnectionDelegate.forwardConnection(receiver, component, service, session, false, sessionLayout);
        assertEquals(1, received.get());
        // Exercise the incoming platform transaction as well as its forwarding.
        android.app.IServiceConnection original = android.app.IServiceConnection.Stub.asInterface(receiver);
        android.app.IServiceConnection delegate = ServiceConnectionDelegate.createProxy(original,
                new Intent("test.service").setPackage("com.google.android.gms"), true);
        ServiceConnectionDelegate.forwardConnection(delegate.asBinder(), component, service, session, false, sessionLayout);
        assertEquals(2, received.get());
    }

    @Test public void proxyServiceRecordRetainsProcessConfigurationAfterParceling() {
        AppConfig config = config(42);
        Intent proxy = new Intent();
        ServiceInfo service = service();
        ProxyServiceRecord.saveStub(proxy, new Intent("test.action"), service, new Binder(), 42, 0);
        proxy.putExtra(AppConfig.KEY, config.toBundle());
        Parcel parcel = Parcel.obtain();
        try {
            proxy.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            ProxyServiceRecord restored = ProxyServiceRecord.create(Intent.CREATOR.createFromParcel(parcel));
            assertNotNull(restored.mAppConfig);
            AppServiceDispatcher.validateServiceConfig(restored.mAppConfig, restored.mServiceInfo, 42);
            assertEquals(42, restored.mAppConfig.userId);
            assertEquals("com.google.android.gms", restored.mAppConfig.packageName);
        } finally { parcel.recycle(); }
    }

    @Test public void proxyConfigurationIsReadableWithFrameworkClassLoader() {
        Parcel parcel = Parcel.obtain();
        try {
            Intent intent = new Intent().putExtra(AppConfig.KEY, config(42).toBundle());
            intent.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            Intent restored = Intent.CREATOR.createFromParcel(parcel);
            restored.setExtrasClassLoader(null);
            assertEquals(42, restored.getBundleExtra(AppConfig.KEY).getInt("userId"));
        } finally { parcel.recycle(); }
    }

    public static class NetworkPolicy {
        boolean called;
        public void setUidCleartextNetworkPolicy(int uid, int policy) { called = true; }
    }

    @Test public void guestStrictModeCannotChangeSharedHostNetworkPolicy() throws Exception {
        NetworkPolicy base = new NetworkPolicy();
        Class<?> hookClass = top.niunaijun.blackbox.fake.service.INetworkManagementServiceProxy.SetUidCleartextNetworkPolicy.class;
        java.lang.reflect.Method hook = hookClass.getDeclaredMethod("hook", Object.class, java.lang.reflect.Method.class, Object[].class);
        hook.setAccessible(true);
        hook.invoke(hookClass.getConstructor().newInstance(), base,
                NetworkPolicy.class.getMethod("setUidCleartextNetworkPolicy", int.class, int.class), new Object[]{10311, 2});
        assertFalse("Guest policy must not alter the shared Android UID policy", base.called);
    }

    public interface RejectedService { void request(); }
    public static class RejectingService implements RejectedService {
        @Override public void request() { throw new SecurityException("Expected service rejection"); }
    }
    public static class RejectedServiceProxy extends top.niunaijun.blackbox.fake.hook.ClassInvocationStub {
        @Override protected Object getWho() { return new RejectingService(); }
        @Override protected void inject(Object base, Object proxy) { }
        @Override public boolean isBadEnv() { return false; }
        public RejectedService service() { return (RejectedService) getProxyInvocation(); }
        @top.niunaijun.blackbox.fake.hook.ProxyMethod("request")
        public static class Request extends top.niunaijun.blackbox.fake.hook.MethodHook {
            @Override protected Object hook(Object who, java.lang.reflect.Method method, Object[] args) throws Throwable {
                return method.invoke(who, args);
            }
        }
    }

    @Test public void hookedServicePreservesOriginalSecurityFailure() {
        RejectedServiceProxy proxy = new RejectedServiceProxy();
        proxy.injectHook();
        try {
            proxy.service().request();
            fail("Service rejection must remain visible");
        } catch (SecurityException expected) {
            assertEquals("Expected service rejection", expected.getMessage());
        }
    }

    @Test public void missingAndCrossUserServiceConfigurationIsRejected() {
        assertRejected(null, service(), 42);
        assertRejected(config(41), service(), 42);
        AppConfig wrongPackage = config(42);
        wrongPackage.packageName = "com.example.other";
        assertRejected(wrongPackage, service(), 42);
    }

    @Test public void googleCoreServiceCanCoalesceSiblingProcessWithinSameVirtualUser() {
        AppConfig siblingProcess = config(42);
        siblingProcess.processName = "com.google.android.gms.ui";
        AppServiceDispatcher.validateServiceConfig(siblingProcess, service(), 42);
    }

    @Test public void nonGoogleServiceStillRejectsSiblingProcess() {
        ServiceInfo service = service();
        service.packageName = "com.example.app";
        service.processName = "com.example.app";
        AppConfig siblingProcess = new AppConfig();
        siblingProcess.packageName = service.packageName;
        siblingProcess.processName = "com.example.app:remote";
        siblingProcess.userId = 42;
        assertRejected(siblingProcess, service, 42);
    }

    @Test public void sharedGoogleRuntimePackagesUseSeparateProcessSlots() {
        String processName = "com.google.android.gms.unstable";
        String gmsKey = BProcessManagerService.getProcessKey(
                GmsCore.GMS_PKG, processName, null);
        String gsfKey = BProcessManagerService.getProcessKey(
                GmsCore.GSF_PKG, processName, null);

        assertNotEquals("GMS and GSF cannot reuse one package-configured process slot",
                gmsKey, gsfKey);
        assertEquals("The same Google package and process should keep a stable key",
                gmsKey, BProcessManagerService.getProcessKey(
                        GmsCore.GMS_PKG, processName, null));
    }

    private void assertRejected(AppConfig config, ServiceInfo service, int user) {
        try {
            AppServiceDispatcher.validateServiceConfig(config, service, user);
            fail("Mismatched service must not bind");
        } catch (IllegalStateException expected) { }
    }

    @Test public void fatalExceptionReachesPreviousHandlerExactlyOnce() {
        AtomicInteger calls = new AtomicInteger();
        RuntimeException original = new RuntimeException("Synthetic authentication regression failure");
        CrashHandler handler = new CrashHandler((thread, error) -> {
            assertSame(original, error);
            calls.incrementAndGet();
        });
        handler.uncaughtException(Thread.currentThread(), original);
        assertEquals(1, calls.get());
        assertTrue(top.niunaijun.blackbox.utils.CrashMonitor.getCrashStats().contains("Recovered Crashes: 0"));
    }

    @Test public void missingPackageMetadataReportsFailureInsteadOfNullDereference() {
        try {
            new top.niunaijun.blackbox.app.BActivityThread().handleBindApplication("com.clony.missing.package", "com.clony.missing.package");
            fail("Missing package must fail initialization");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage().contains("Missing virtual package metadata"));
        }
    }

    @Test public void failedMainThreadInitializationReleasesBackgroundWaiter() {
        long start = android.os.SystemClock.elapsedRealtime();
        try {
            new top.niunaijun.blackbox.app.BActivityThread().bindApplication("com.clony.missing.package", "com.clony.missing.package");
            fail("Missing package must fail initialization");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getCause() instanceof IllegalStateException);
            assertTrue("Initialization failure must release its waiter immediately",
                    android.os.SystemClock.elapsedRealtime() - start < 3000);
        }
    }

    @Test public void freshVirtualUserResolvesGoogleSignInAndAuthenticators() throws Exception {
        BlackBoxCore runtime = BlackBoxCore.get();
        int userId = nextDisposableUserId(runtime);
        assertNotNull(runtime.createUser(userId));
        try {
            top.niunaijun.blackbox.entity.pm.InstallResult install = runtime.installGoogleSignInServices(userId);
            assertNotNull(install);
            assertTrue(install.msg, install.success);
            ResolveInfo resolved = BlackBoxCore.getBPackageManager().resolveService(new Intent(
                    "com.google.android.gms.auth.api.signin.service.START").setPackage("com.google.android.gms"), 0, null, userId);
            assertNotNull("Google sign-in must resolve inside the virtual user", resolved);
            assertTrue("Google services share the reserved runtime data directory",
                    resolved.serviceInfo.applicationInfo.dataDir.contains("/"
                            + GmsCore.GOOGLE_RUNTIME_USER_ID + "/com.google.android.gms"));
            assertNull("Resolution must not leak to another user", BlackBoxCore.getBPackageManager()
                    .resolveService(new Intent("com.google.android.gms.auth.api.signin.service.START")
                    .setPackage("com.google.android.gms"), 0, null, userId + 10000));
            ResolveInfo signInUi = BlackBoxCore.getBPackageManager().resolveActivity(new Intent(
                    "com.google.android.gms.auth.GOOGLE_SIGN_IN").setPackage("com.google.android.gms"), 0, null, userId);
            assertNotNull("Google sign-in UI must resolve inside the virtual user", signInUi);
            assertTrue(signInUi.activityInfo.applicationInfo.dataDir.contains("/"
                    + GmsCore.GOOGLE_RUNTIME_USER_ID + "/com.google.android.gms"));
            AuthenticatorDescription[] types = BAccountManager.get().getService().getAuthenticatorTypes(userId);
            boolean google = false;
            for (AuthenticatorDescription type : types) google |= "com.google".equals(type.type);
            assertTrue("A fresh user must offer Google account creation", google);
        } finally {
            runtime.deleteUser(userId);
        }
    }

    @Test public void googleCheckinStaysInRequestingCloneUser() {
        BlackBoxCore runtime = BlackBoxCore.get();
        int callerUserId = nextDisposableUserId(runtime);
        assertNotNull(runtime.createUser(callerUserId));
        Intent checkinIntent = new Intent(
                "com.google.android.gms.checkin.CHECKIN_START_ACTION")
                .setClassName(top.niunaijun.blackbox.core.GmsCore.GMS_PKG,
                        top.niunaijun.blackbox.core.GmsCore.GMS_PKG
                                + ".chimera.GmsIntentOperationService");
        try {
            assertEquals("Google check-in must stay with its requesting clone", callerUserId,
                    IActivityManagerProxy.StartService.resolveServiceUserId(checkinIntent,
                            top.niunaijun.blackbox.core.GmsCore.GMS_PKG, callerUserId));
            assertEquals("Non-check-in services remain in the owning clone", callerUserId,
                    IActivityManagerProxy.StartService.resolveServiceUserId(
                            new Intent("com.google.android.gms.other.ACTION"),
                            top.niunaijun.blackbox.core.GmsCore.GMS_PKG, callerUserId));
            assertEquals("Only GMS may request the check-in service", callerUserId,
                    IActivityManagerProxy.StartService.resolveServiceUserId(checkinIntent,
                            "com.example.other", callerUserId));

            top.niunaijun.blackbox.entity.pm.InstallResult install =
                    runtime.installGoogleSignInServices(callerUserId);
            assertTrue("Google services must be installed in the requesting clone: "
                    + install.msg, install.success);
            ResolveInfo checkinService = BlackBoxCore.getBPackageManager()
                    .resolveService(checkinIntent, 0, null, callerUserId);
            assertNotNull("Google account preflight needs its virtual check-in service",
                    checkinService);
            ComponentName startedCheckin = BlackBoxCore.getBActivityManager()
                    .startService(checkinIntent, null, false, callerUserId);
            assertEquals("Virtual startService must return the component GMS started",
                    new ComponentName(checkinService.serviceInfo.packageName,
                            checkinService.serviceInfo.name), startedCheckin);
        } finally {
            runtime.deleteUser(callerUserId);
        }
    }

    @Test public void googleRuntimeUsesReservedIdOutsideCloneAllocation() {
        int runtimeUserId = GmsCore.GOOGLE_RUNTIME_USER_ID;
        assertNotEquals("Google runtime ID must not be the first clone ID", 1, runtimeUserId);
        assertEquals("A fresh clone should use the first free clone ID", 1,
                GmsCore.nextCloneUserId(Collections.singleton(runtimeUserId)));
        assertEquals("An existing first clone should advance allocation to user 2", 2,
                GmsCore.nextCloneUserId(java.util.Arrays.asList(1, runtimeUserId)));
    }

    @Test public void googleIntentSenderIsDelegatedWithoutOpeningOtherAppsSenders() {
        assertTrue(IActivityManagerProxy.SendIntentSender
                .shouldDispatchGoogleIntentSenderToHost(
                        top.niunaijun.blackbox.core.GmsCore.GMS_PKG));
        assertFalse(IActivityManagerProxy.SendIntentSender
                .shouldDispatchGoogleIntentSenderToHost("com.google.android.gm"));
        assertFalse(IActivityManagerProxy.SendIntentSender
                .shouldDispatchGoogleIntentSenderToHost("com.example.other"));
        assertFalse(IActivityManagerProxy.SendIntentSender
                .shouldDispatchGoogleIntentSenderToHost(null));
    }

    @Test public void accountSessionRetainsTheVirtualUserForAuthenticatorBinding() {
        int userId = 9876;
        BUserAccounts accounts = BAccountManagerService.get().getUserAccounts(userId);
        assertEquals("Authenticator session must bind in its owning virtual user", userId, accounts.userId);
    }

    private static int nextDisposableUserId(BlackBoxCore runtime) {
        int sharedGoogleUserId = top.niunaijun.blackbox.core.GmsCore.GOOGLE_RUNTIME_USER_ID;
        assertNotNull("Shared Google runtime user must survive isolated regression tests",
                runtime.createUser(sharedGoogleUserId));
        int userId = sharedGoogleUserId + 1;
        for (BUserInfo user : runtime.getUsers()) userId = Math.max(userId, user.id + 1);
        return userId;
    }

    @Test public void accountManagerPermissionIsScopedToVirtualGoogleServices() {
        int hostUid = BlackBoxCore.getHostUid();
        assertTrue(IActivityManagerProxy.shouldGrantVirtualAccountManagerPermission(
                android.Manifest.permission.ACCOUNT_MANAGER, "com.google.android.gms", hostUid, hostUid));
        assertFalse(IActivityManagerProxy.shouldGrantVirtualAccountManagerPermission(
                android.Manifest.permission.ACCOUNT_MANAGER, "com.zhiliaoapp.musically", hostUid, hostUid));
        assertFalse(IActivityManagerProxy.shouldGrantVirtualAccountManagerPermission(
                android.Manifest.permission.ACCOUNT_MANAGER, "com.google.android.gms", hostUid + 1, hostUid));
        assertFalse(IActivityManagerProxy.shouldGrantVirtualAccountManagerPermission(
                android.Manifest.permission.GET_ACCOUNTS, "com.google.android.gms", hostUid, hostUid));
    }

    @Test public void gmailAcceptsStoredVirtualGoogleAccountsForFeatureChecks() {
        assertTrue(IAccountManagerProxy.hasFeatures
                .shouldTreatStoredGoogleAccountAsGmailFeatureMatch(
                        "com.google.android.gm", "com.google", true));
        assertFalse(IAccountManagerProxy.hasFeatures
                .shouldTreatStoredGoogleAccountAsGmailFeatureMatch(
                        "com.google.android.gm", "com.google", false));
        assertFalse(IAccountManagerProxy.hasFeatures
                .shouldTreatStoredGoogleAccountAsGmailFeatureMatch(
                        "com.google.android.gms", "com.google", true));
        assertFalse(IAccountManagerProxy.hasFeatures
                .shouldTreatStoredGoogleAccountAsGmailFeatureMatch(
                        "com.google.android.gm", "com.example", true));
    }

    @Test public void gmailAccountCacheCanEnumerateStoredGoogleAccounts() {
        assertTrue(IAccountManagerProxy.shouldExposeStoredGoogleAccountsToGmail(
                "com.google.android.gm", "com.google"));
        assertFalse(IAccountManagerProxy.shouldExposeStoredGoogleAccountsToGmail(
                "com.google.android.gms", "com.google"));
        assertFalse(IAccountManagerProxy.shouldExposeStoredGoogleAccountsToGmail(
                "com.google.android.gm", "com.example"));
    }

    @Test public void newAccountListenerRefreshesExistingVisibleAccounts() {
        assertTrue(BAccountManagerService.shouldNotifyNewAccountListener(true, true));
        assertFalse(BAccountManagerService.shouldNotifyNewAccountListener(false, true));
        assertFalse(BAccountManagerService.shouldNotifyNewAccountListener(true, false));
    }

    @Test public void gmailReloadsAnEmptyWelcomeSnapshotWhenAccountWasSaved() {
        assertTrue(AppInstrumentation.shouldReloadEmptyGmailWelcomeState(
                false, true, 0, true));
        assertFalse(AppInstrumentation.shouldReloadEmptyGmailWelcomeState(
                true, true, 0, true));
        assertFalse(AppInstrumentation.shouldReloadEmptyGmailWelcomeState(
                false, false, 0, true));
        assertFalse(AppInstrumentation.shouldReloadEmptyGmailWelcomeState(
                false, true, 1, true));
        assertFalse(AppInstrumentation.shouldReloadEmptyGmailWelcomeState(
                false, true, 0, false));
    }

    @Test public void gmailRestoresSavedWelcomeAccountsAfterEmptyProviderRefresh() {
        assertTrue(AppInstrumentation.shouldRestoreGmailSetupAccounts(0, 1));
        assertTrue(AppInstrumentation.shouldRestoreGmailSetupAccounts(0, 2));
        assertFalse(AppInstrumentation.shouldRestoreGmailSetupAccounts(1, 1));
        assertFalse(AppInstrumentation.shouldRestoreGmailSetupAccounts(0, 0));
    }

    @Test public void gmailSyncWritesStayInsideTheVirtualAccount() {
        android.accounts.Account googleAccount =
                new android.accounts.Account("redacted-test", "com.google");
        android.accounts.Account otherAccount =
                new android.accounts.Account("redacted-test", "example.type");

        assertTrue(ContentServiceStub.shouldIgnoreHostSyncSettingsWrite(
                "com.google.android.gm", googleAccount));
        assertTrue(ContentServiceStub.shouldIgnoreHostSyncSettingsWrite(
                "com.google.android.gms", otherAccount));
        assertFalse(ContentServiceStub.shouldIgnoreHostSyncSettingsWrite(
                "com.google.android.gm", otherAccount));
        assertFalse(ContentServiceStub.shouldIgnoreHostSyncSettingsWrite(
                "com.example.other", googleAccount));
        assertFalse(ContentServiceStub.shouldIgnoreHostSyncSettingsWrite(
                "com.google.android.gm", null));
    }

    @Test public void permissionManagerAttributionSourceUsesHostIdentityForGoogleServices() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return;
        assertTrue(top.niunaijun.blackbox.fake.service.IPermissionManagerProxy
                .shouldUseHostOwnedAttributionToken("com.google.android.gms"));
        assertFalse(top.niunaijun.blackbox.fake.service.IPermissionManagerProxy
                .shouldUseHostOwnedAttributionToken("com.zhiliaoapp.musically"));
        int hostUid = BlackBoxCore.getHostUid();
        android.content.AttributionSource next = new android.content.AttributionSource.Builder(hostUid + 1)
                .setPackageName("com.google.android.gms")
                .build();
        android.content.AttributionSource source = new android.content.AttributionSource.Builder(hostUid + 2)
                .setPackageName("com.google.android.gms")
                .setNext(next)
                .build();

        Object[] args = {source};
        top.niunaijun.blackbox.fake.service.IPermissionManagerProxy.rewriteAttributionSourcesForHost(args);
        android.content.AttributionSource rewritten = (android.content.AttributionSource) args[0];

        assertEquals(hostUid, rewritten.getUid());
        assertEquals(BlackBoxCore.getHostPkg(), rewritten.getPackageName());
        assertEquals(hostUid, rewritten.getNext().getUid());
        assertEquals(BlackBoxCore.getHostPkg(), rewritten.getNext().getPackageName());
    }

    @Test public void providerBundleAttributionSourcesUseHostIdentity() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return;
        int hostUid = BlackBoxCore.getHostUid();
        android.content.AttributionSource next = new android.content.AttributionSource.Builder(hostUid + 1)
                .setPackageName("com.google.android.gms")
                .build();
        android.content.AttributionSource source = new android.content.AttributionSource.Builder(hostUid + 2)
                .setPackageName("com.google.android.gms")
                .setNext(next)
                .build();
        android.os.Bundle extras = new android.os.Bundle();
        extras.putParcelable("attribution", source);

        assertTrue(top.niunaijun.blackbox.utils.AttributionSourceUtils
                .rewriteAttributionSourcesForHost(new Object[]{extras}));
        android.content.AttributionSource rewritten = (android.content.AttributionSource)
                extras.getParcelable("attribution");
        assertNotNull(rewritten);
        assertEquals(hostUid, rewritten.getUid());
        assertEquals(BlackBoxCore.getHostPkg(), rewritten.getPackageName());
        assertEquals(hostUid, rewritten.getNext().getUid());
        assertEquals(BlackBoxCore.getHostPkg(), rewritten.getNext().getPackageName());
    }

    private static AppConfig config(int userId) {
        AppConfig config = new AppConfig();
        config.packageName = "com.google.android.gms";
        config.processName = "com.google.android.gms";
        config.userId = userId;
        config.token = new Binder();
        return config;
    }

    private static ServiceInfo service() {
        ServiceInfo service = new ServiceInfo();
        service.packageName = "com.google.android.gms";
        service.processName = "com.google.android.gms";
        service.name = "SignInService";
        service.applicationInfo = new android.content.pm.ApplicationInfo();
        service.applicationInfo.packageName = service.packageName;
        return service;
    }

    private static android.content.pm.ActivityInfo activityInfo() {
        android.content.pm.ActivityInfo activity = new android.content.pm.ActivityInfo();
        activity.packageName = "com.google.android.gms";
        activity.name = "SignInActivity";
        activity.applicationInfo = new android.content.pm.ApplicationInfo();
        activity.applicationInfo.packageName = activity.packageName;
        return activity;
    }
}
