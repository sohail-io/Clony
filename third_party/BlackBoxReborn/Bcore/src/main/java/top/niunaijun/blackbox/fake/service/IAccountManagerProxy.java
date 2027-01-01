package top.niunaijun.blackbox.fake.service;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.accounts.IAccountManagerResponse;
import android.content.Context;
import android.os.Bundle;
import android.os.RemoteException;

import java.lang.reflect.Method;
import java.util.Map;

import black.android.accounts.BRIAccountManagerStub;
import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.fake.frameworks.BAccountManager;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.utils.Slog;


public class IAccountManagerProxy extends BinderInvocationStub {
    public static final String TAG = "IAccountManagerProxy";

    public IAccountManagerProxy() {
        super(BRServiceManager.get().getService(Context.ACCOUNT_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRIAccountManagerStub.get().asInterface(BRServiceManager.get().getService(Context.ACCOUNT_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.ACCOUNT_SERVICE);
    }

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        Slog.d(TAG, "call " + method.getName());
        return super.invoke(proxy, method, args);
    }

    public static boolean shouldExposeStoredGoogleAccountsToGmail(String callerPackage,
                                                                   String accountType) {
        return "com.google.android.gm".equals(callerPackage)
                && "com.google".equals(accountType);
    }

    @ProxyMethod("getPassword")
    public static class getPassword extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BAccountManager.get().getPassword((Account) args[0]);
        }
    }

    @ProxyMethod("getUserData")
    public static class getUserData extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BAccountManager.get().getUserData((Account) args[0], (String) args[1]);
        }
    }

    @ProxyMethod("getAuthenticatorTypes")
    public static class getAuthenticatorTypes extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BAccountManager.get().getAuthenticatorTypes();
        }
    }

    @ProxyMethod("getAccountsForPackage")
    public static class getAccountsForPackage extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BAccountManager.get().getAccountsForPackage((String) args[0], (int) args[1]);
        }
    }

    @ProxyMethod("getAccountsByTypeForPackage")
    public static class getAccountsByTypeForPackage extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String accountType = (String) args[0];
            String packageName = (String) args[1];
            Account[] accounts;
            if (shouldExposeStoredGoogleAccountsToGmail(
                    BActivityThread.getAppPackageName(), accountType)) {
                // Gmail builds its local account cache through this package-scoped lookup.
                // The account is stored in this clone even if visibility has not propagated.
                accounts = BAccountManager.get().getAccountsAsUser(accountType);
                Slog.i(TAG, "gmail_account_lookup method=getAccountsByTypeForPackage userId="
                        + BActivityThread.getUserId() + " count="
                        + (accounts == null ? 0 : accounts.length));
            } else {
                accounts = BAccountManager.get().getAccountsByTypeForPackage(
                        accountType, packageName);
            }
            return accounts;
        }
    }

    @ProxyMethod("getAccountByTypeAndFeatures")
    public static class getAccountByTypeAndFeatures extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BAccountManager.get().getAccountByTypeAndFeatures((IAccountManagerResponse) args[0], (String) args[1], (String[]) args[2]);
            return 0;
        }
    }

    @ProxyMethod("getAccounts")
    public static class getAccounts extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String accountType = args != null && args.length > 0
                    && args[0] instanceof String ? (String) args[0] : null;
            String packageName = args != null && args.length > 1
                    && args[1] instanceof String ? (String) args[1]
                    : BActivityThread.getAppPackageName();
            if (shouldExposeStoredGoogleAccountsToGmail(
                    BActivityThread.getAppPackageName(), accountType)) {
                return BAccountManager.get().getAccountsAsUser(accountType);
            }
            return BAccountManager.get().getAccountsByTypeForPackage(accountType, packageName);
        }
    }

    @ProxyMethod("getAccountsByType")
    public static class getAccountsByType extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String accountType = (String) args[0];
            Account[] accounts;
            if (shouldExposeStoredGoogleAccountsToGmail(
                    BActivityThread.getAppPackageName(), accountType)) {
                accounts = BAccountManager.get().getAccountsAsUser(accountType);
            } else {
                accounts = BAccountManager.get().getAccountsByTypeForPackage(accountType,
                        BActivityThread.getAppPackageName());
            }
            if ("com.google.android.gm".equals(BActivityThread.getAppPackageName())) {
                Slog.i(TAG, "gmail_account_lookup method=getAccountsByType userId="
                        + BActivityThread.getUserId() + " type=" + accountType + " count="
                        + (accounts == null ? 0 : accounts.length));
            }
            return accounts == null ? new Account[0] : accounts;
        }
    }

    @ProxyMethod("getAccountsByFeatures")
    public static class getAccountsByFeatures extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String accountType = (String) args[1];
            if ("com.google.android.gm".equals(BActivityThread.getAppPackageName())
                    && "com.google".equals(accountType)) {
                // Gmail's virtual GMS authenticator does not advertise the mail
                // feature reliably. Return visible Google accounts directly so the
                // setup screen can continue with an account that was already saved.
                // Account visibility is finalized asynchronously by Play services during
                // sign-in. Gmail can query this account before that visibility write lands.
                Account[] accounts = BAccountManager.get().getAccountsAsUser(accountType);
                Slog.i(TAG, "gmail_account_lookup method=getAccountsByFeatures userId="
                        + BActivityThread.getUserId() + " count="
                        + (accounts == null ? 0 : accounts.length));
                Bundle result = new Bundle();
                result.putParcelableArray(AccountManager.KEY_ACCOUNTS,
                        accounts == null ? new Account[0] : accounts);
                ((IAccountManagerResponse) args[0]).onResult(result);
                return 0;
            }
            BAccountManager.get().getAccountsByFeatures((IAccountManagerResponse) args[0],
                    accountType, (String[]) args[2]);
            return 0;
        }
    }

    @ProxyMethod("hasFeatures")
    public static class hasFeatures extends MethodHook {
        public static boolean shouldTreatStoredGoogleAccountAsGmailFeatureMatch(
                String callerPackage, String accountType, boolean hasStoredGoogleAccount) {
            return hasStoredGoogleAccount
                    && "com.google.android.gm".equals(callerPackage)
                    && "com.google".equals(accountType);
        }

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IAccountManagerResponse response = (IAccountManagerResponse) args[0];
            Account requestedAccount = (Account) args[1];
            String[] features = (String[]) args[2];
            if (response == null) throw new IllegalArgumentException("response is null");
            if (requestedAccount == null) throw new IllegalArgumentException("account is null");

            if ("com.google.android.gm".equals(BActivityThread.getAppPackageName())
                    && "com.google".equals(requestedAccount.type)) {
                // The virtual Google authenticator does not consistently advertise Gmail's
                // feature set. Gmail still needs to see an account it can already enumerate.
                Account[] storedAccounts = BAccountManager.get()
                        .getAccountsAsUser(requestedAccount.type);
                // Account names can be canonicalized between the Gmail and GMS processes.
                // The caller checks an account it just received from this virtual store, so
                // the stored Google account type is the stable feature capability signal.
                int storedAccountCount = storedAccounts == null ? 0 : storedAccounts.length;
                boolean featureMatch = shouldTreatStoredGoogleAccountAsGmailFeatureMatch(
                        BActivityThread.getAppPackageName(), requestedAccount.type,
                        storedAccountCount > 0);
                Bundle featureResult = new Bundle();
                featureResult.putBoolean(AccountManager.KEY_BOOLEAN_RESULT, featureMatch);
                Slog.i(TAG, "gmail_account_lookup method=hasFeatures userId="
                        + BActivityThread.getUserId() + " featureCount="
                        + (features == null ? 0 : features.length)
                        + " storedCount=" + storedAccountCount
                        + " matched=" + featureMatch);
                response.onResult(featureResult);
                return 0;
            }

            // Calling the host AccountManager here fails AppOps package checks because
            // cloned apps share the host UID. Resolve the feature check through the
            // virtual AccountManager and translate its account list into hasFeatures' boolean.
            BAccountManager.get().getAccountsByFeatures(new IAccountManagerResponse.Stub() {
                @Override
                public void onResult(Bundle result) throws RemoteException {
                    android.os.Parcelable[] accounts = result == null
                            ? null : result.getParcelableArray(AccountManager.KEY_ACCOUNTS);
                    boolean matched = false;
                    if (accounts != null) {
                        for (android.os.Parcelable candidate : accounts) {
                            if (requestedAccount.equals(candidate)) {
                                matched = true;
                                break;
                            }
                        }
                    }
                    Bundle featureResult = new Bundle();
                    featureResult.putBoolean(AccountManager.KEY_BOOLEAN_RESULT, matched);
                    response.onResult(featureResult);
                }

                @Override
                public void onError(int errorCode, String errorMessage) throws RemoteException {
                    response.onError(errorCode, errorMessage);
                }
            }, requestedAccount.type, features);
            return 0;
        }
    }

    @ProxyMethod("getAccountsAsUser")
    public static class getAccountsAsUser extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Account[] accounts = BAccountManager.get().getAccountsAsUser((String) args[0]);
            if ("com.google.android.gm".equals(BActivityThread.getAppPackageName())) {
                Slog.i(TAG, "gmail_account_lookup method=getAccountsAsUser userId="
                        + BActivityThread.getUserId() + " type=" + args[0] + " count="
                        + (accounts == null ? 0 : accounts.length));
            }
            return accounts;
        }
    }

    @ProxyMethod("addAccountExplicitly")
    public static class addAccountExplicitly extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BAccountManager.get().addAccountExplicitly((Account) args[0], (String) args[1], (Bundle) args[2]);
        }
    }

    @ProxyMethod("removeAccountAsUser")
    public static class removeAccountAsUser extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BAccountManager.get().removeAccountAsUser((IAccountManagerResponse) args[0], (Account) args[1], (boolean) args[2]);
            return 0;
        }
    }

    @ProxyMethod("removeAccountExplicitly")
    public static class removeAccountExplicitly extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BAccountManager.get().removeAccountExplicitly((Account) args[0]);
        }
    }

    @ProxyMethod("copyAccountToUser")
    public static class copyAccountToUser extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BAccountManager.get().copyAccountToUser((IAccountManagerResponse) args[0], (Account) args[1], (int) args[2], (int) args[3]);
            return 0;
        }
    }

    @ProxyMethod("invalidateAuthToken")
    public static class invalidateAuthToken extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BAccountManager.get().invalidateAuthToken((String) args[0], (String) args[1]);
            return 0;
        }
    }

    @ProxyMethod("peekAuthToken")
    public static class peekAuthToken extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BAccountManager.get().peekAuthToken((Account) args[0], (String) args[1]);
        }
    }

    @ProxyMethod("setAuthToken")
    public static class setAuthToken extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BAccountManager.get().setAuthToken((Account) args[0], (String) args[1], (String) args[2]);
            return 0;
        }
    }

    @ProxyMethod("setPassword")
    public static class setPassword extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BAccountManager.get().setPassword((Account) args[0], (String) args[1]);
            return 0;
        }
    }

    @ProxyMethod("clearPassword")
    public static class clearPassword extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BAccountManager.get().clearPassword((Account) args[0]);
            return 0;
        }
    }

    @ProxyMethod("setUserData")
    public static class setUserData extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BAccountManager.get().setUserData((Account) args[0], (String) args[1], (String) args[2]);
            return 0;
        }
    }

    @ProxyMethod("updateAppPermission")
    public static class updateAppPermission extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BAccountManager.get().updateAppPermission((Account) args[0], (String) args[1], (int) args[2], (boolean) args[3]);
            return 0;
        }
    }

    @ProxyMethod("getAuthToken")
    public static class getAuthToken extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BAccountManager.get().getAuthToken((IAccountManagerResponse) args[0],
                    (Account) args[1],
                    (String) args[2],
                    (boolean) args[3],
                    (boolean) args[4],
                    (Bundle) args[5]);
            return 0;
        }
    }

    @ProxyMethod("addAccount")
    public static class addAccount extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BAccountManager.get().addAccount((IAccountManagerResponse) args[0],
                    (String) args[1],
                    (String) args[2],
                    (String[]) args[3],
                    (boolean) args[4],
                    (Bundle) args[5]);
            return 0;
        }
    }

    @ProxyMethod("addAccountAsUser")
    public static class addAccountAsUser extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BAccountManager.get().addAccountAsUser((IAccountManagerResponse) args[0],
                    (String) args[1],
                    (String) args[2],
                    (String[]) args[3],
                    (boolean) args[4],
                    (Bundle) args[5]);
            return 0;
        }
    }

    @ProxyMethod("updateCredentials")
    public static class updateCredentials extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BAccountManager.get().updateCredentials((IAccountManagerResponse) args[0],
                    (Account) args[1],
                    (String) args[2],
                    (boolean) args[3],
                    (Bundle) args[4]);
            return 0;
        }
    }

    @ProxyMethod("editProperties")
    public static class editProperties extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BAccountManager.get().editProperties((IAccountManagerResponse) args[0],
                    (String) args[1],
                    (boolean) args[2]);
            return 0;
        }
    }

    @ProxyMethod("confirmCredentialsAsUser")
    public static class confirmCredentialsAsUser extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BAccountManager.get().confirmCredentialsAsUser((IAccountManagerResponse) args[0],
                    (Account) args[1],
                    (Bundle) args[2],
                    (boolean) args[3]);
            return 0;
        }
    }

    @ProxyMethod("accountAuthenticated")
    public static class accountAuthenticated extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BAccountManager.get().accountAuthenticated((Account) args[0]);
            return 0;
        }
    }

    @ProxyMethod("getAuthTokenLabel")
    public static class getAuthTokenLabel extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BAccountManager.get().getAuthTokenLabel((IAccountManagerResponse) args[0],
                    (String) args[1],
                    (String) args[2]);
            return 0;
        }
    }

    @ProxyMethod("getPackagesAndVisibilityForAccount")
    public static class getPackagesAndVisibilityForAccount extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BAccountManager.get().getPackagesAndVisibilityForAccount((Account) args[0]);
        }
    }

    @ProxyMethod("addAccountExplicitlyWithVisibility")
    public static class addAccountExplicitlyWithVisibility extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BAccountManager.get().addAccountExplicitlyWithVisibility((Account) args[0],
                    (String) args[1],
                    (Bundle) args[2],
                    (Map) args[3]
            );
        }
    }

    @ProxyMethod("setAccountVisibility")
    public static class setAccountVisibility extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BAccountManager.get().setAccountVisibility((Account) args[0],
                    (String) args[1],
                    (int) args[2]
            );
        }
    }

    @ProxyMethod("getAccountVisibility")
    public static class getAccountVisibility extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BAccountManager.get().getAccountVisibility((Account) args[0],
                    (String) args[1]
            );
        }
    }

    @ProxyMethod("getAccountsAndVisibilityForPackage")
    public static class getAccountsAndVisibilityForPackage extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BAccountManager.get().getAccountsAndVisibilityForPackage((String) args[0],
                    (String) args[1]
            );
        }
    }

    @ProxyMethod("registerAccountListener")
    public static class registerAccountListener extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BAccountManager.get().registerAccountListener((String[]) args[0],
                    (String) args[1]
            );
            return 0;
        }
    }

    @ProxyMethod("unregisterAccountListener")
    public static class unregisterAccountListener extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BAccountManager.get().unregisterAccountListener((String[]) args[0],
                    (String) args[1]
            );
            return 0;
        }
    }
}
