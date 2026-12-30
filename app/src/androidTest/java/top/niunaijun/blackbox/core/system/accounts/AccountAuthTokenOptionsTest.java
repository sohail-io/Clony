package top.niunaijun.blackbox.core.system.accounts;

import android.accounts.AccountManager;
import android.os.Bundle;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class AccountAuthTokenOptionsTest {
    @Test public void missingOptionsBecomeAnEmptyBundle() {
        Bundle options = BAccountManagerService.copyAuthTokenOptions(null);

        assertNotNull(options);
        assertTrue(options.isEmpty());
    }

    @Test public void suppliedOptionsAreCopiedBeforeCallerMetadataIsAdded() {
        Bundle supplied = new Bundle();
        supplied.putString(AccountManager.KEY_ANDROID_PACKAGE_NAME, "com.google.android.gm");

        Bundle options = BAccountManagerService.copyAuthTokenOptions(supplied);
        options.putInt(AccountManager.KEY_CALLER_PID, 42);

        assertEquals("com.google.android.gm",
                supplied.getString(AccountManager.KEY_ANDROID_PACKAGE_NAME));
        assertFalse("Service-added metadata must not mutate the caller's bundle",
                supplied.containsKey(AccountManager.KEY_CALLER_PID));
        assertEquals(42, options.getInt(AccountManager.KEY_CALLER_PID));
    }
}
