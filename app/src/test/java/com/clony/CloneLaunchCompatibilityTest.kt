package com.clony

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CloneLaunchCompatibilityTest {
    @Test fun officialGmailCopyIsBlockedBeforeLaunch() {
        assertNotNull(cloneLaunchBlockMessage("com.google.android.gm"))
    }

    @Test fun outlookCopyIsBlockedBeforeLaunch() {
        assertNotNull(cloneLaunchBlockMessage("com.microsoft.office.outlook"))
    }

    @Test fun unrelatedCopiesAreUnaffected() {
        listOf(
            "com.zhiliaoapp.musically",
            "com.ss.android.ugc.trill",
            "com.android.chrome",
            "com.google.android.gm.unknown"
        ).forEach { assertNull(cloneLaunchBlockMessage(it)) }
    }
}
