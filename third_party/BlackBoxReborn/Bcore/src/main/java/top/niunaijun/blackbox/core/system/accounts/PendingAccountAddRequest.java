package top.niunaijun.blackbox.core.system.accounts;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.content.Intent;
import android.os.Bundle;

/** Tracks an add-account UI that must finish by explicitly saving an account. */
final class PendingAccountAddRequest {
    private final int userId;
    private final String accountType;
    private final boolean expectActivityLaunch;
    private boolean waitingForUiResult;

    PendingAccountAddRequest(int userId, String accountType, boolean expectActivityLaunch) {
        this.userId = userId;
        this.accountType = accountType;
        this.expectActivityLaunch = expectActivityLaunch;
    }

    synchronized void onAuthenticatorResult(Bundle result) {
        waitingForUiResult = expectActivityLaunch
                && result != null
                // Session.onResult keeps the response open based on key presence. Match that
                // contract without unparcelling the Intent before Google attaches its loader.
                && result.containsKey(AccountManager.KEY_INTENT);
    }

    synchronized boolean isWaitingFor(Account account, int addedUserId) {
        return waitingForUiResult && account != null && userId == addedUserId
                && accountType.equals(account.type);
    }

    synchronized Bundle completeForExplicitlyAddedAccount(Account account, int addedUserId) {
        if (!isWaitingFor(account, addedUserId)) {
            return null;
        }
        waitingForUiResult = false;

        Bundle result = new Bundle();
        result.putString(AccountManager.KEY_ACCOUNT_NAME, account.name);
        result.putString(AccountManager.KEY_ACCOUNT_TYPE, account.type);
        return result;
    }
}
