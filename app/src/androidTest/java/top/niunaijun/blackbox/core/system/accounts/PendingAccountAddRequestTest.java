package top.niunaijun.blackbox.core.system.accounts;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.content.Intent;
import android.os.Bundle;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class PendingAccountAddRequestTest {
    @Test public void explicitSaveCompletesMatchingUiBackedAccountRequestOnce() {
        PendingAccountAddRequest request = new PendingAccountAddRequest(4, "com.google", true);
        Account account = new Account("gmail-user@example.com", "com.google");

        assertNull("A request without an authenticator UI must stay pending",
                request.completeForExplicitlyAddedAccount(account, 4));

        Bundle authUi = new Bundle();
        authUi.putParcelable(AccountManager.KEY_INTENT, new Intent("test.google.add_account"));
        request.onAuthenticatorResult(authUi);

        assertFalse("A different clone must not consume this result",
                request.isWaitingFor(account, 5));
        assertFalse("A different account type must not consume this result",
                request.isWaitingFor(new Account("other@example.com", "com.microsoft"), 4));

        Bundle result = request.completeForExplicitlyAddedAccount(account, 4);
        assertNotNull(result);
        assertEquals(account.name, result.getString(AccountManager.KEY_ACCOUNT_NAME));
        assertEquals(account.type, result.getString(AccountManager.KEY_ACCOUNT_TYPE));
        assertNull("The completed account result must not be delivered twice",
                request.completeForExplicitlyAddedAccount(account, 4));
    }

    @Test public void authenticatorResultWithoutAccountIntentDoesNotUseExplicitSaveFallback() {
        PendingAccountAddRequest request = new PendingAccountAddRequest(4, "com.google", true);
        Bundle finalResult = new Bundle();
        finalResult.putString(AccountManager.KEY_ACCOUNT_NAME, "gmail-user@example.com");
        finalResult.putString(AccountManager.KEY_ACCOUNT_TYPE, "com.google");
        request.onAuthenticatorResult(finalResult);

        assertNull(request.completeForExplicitlyAddedAccount(
                new Account("gmail-user@example.com", "com.google"), 4));
    }

    @Test public void intentKeyKeepsExplicitSaveFallbackPendingWithoutUnparcelingIntent() {
        PendingAccountAddRequest request = new PendingAccountAddRequest(4, "com.google", true);
        Bundle authUi = new Bundle();
        authUi.putParcelable(AccountManager.KEY_INTENT, null);
        request.onAuthenticatorResult(authUi);

        Account account = new Account("gmail-user@example.com", "com.google");
        Bundle result = request.completeForExplicitlyAddedAccount(account, 4);
        assertNotNull(result);
        assertEquals(account.name, result.getString(AccountManager.KEY_ACCOUNT_NAME));
    }
}
