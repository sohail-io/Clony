package com.clony;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import top.niunaijun.blackbox.fake.service.context.providers.ContentProviderStub;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class ContentProviderStubRegressionTest {
    @Test public void rewritesOnlyTheProviderCallerPackage() {
        Object[] args = {
                "com.google.android.gm",
                "_account = ? AND subject LIKE ?",
                new String[]{"inbox", "%receipt%"},
                "date DESC"
        };

        assertTrue(ContentProviderStub.rewriteProviderCallerPackage(
                args, "com.google.android.gm", "com.tikviral"));

        assertEquals("com.tikviral", args[0]);
        assertEquals("_account = ? AND subject LIKE ?", args[1]);
        assertEquals("date DESC", args[3]);
    }

    @Test public void leavesProviderDataAloneWhenFirstArgumentIsNotCallerPackage() {
        Object[] args = {"subject = 'com.google.android.gm'", "date DESC"};

        assertFalse(ContentProviderStub.rewriteProviderCallerPackage(
                args, "com.google.android.gm", "com.tikviral"));

        assertEquals("subject = 'com.google.android.gm'", args[0]);
        assertEquals("date DESC", args[1]);
    }
}
