package com.clony;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.FragmentController;
import android.content.Intent;
import android.net.Uri;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.Bundle;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.Before;
import org.junit.runner.RunWith;
import top.niunaijun.blackbox.app.VirtualNewIntentDispatcher;
import top.niunaijun.blackbox.utils.FrameworkServiceCache;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class NewIntentRegressionTest {
    @Before public void requireModernDeliveryPath() {
        org.junit.Assume.assumeTrue(android.os.Build.VERSION.SDK_INT >= 31);
    }

    public static class ReceivingActivity extends Activity {
        public ReceivingActivity() {
            attachBaseContext(InstrumentationRegistry.getInstrumentation().getTargetContext());
        }
        Intent received;
        int calls;
        boolean stateSavedDuringDelivery;
        @Override protected void onNewIntent(Intent intent) {
            super.onNewIntent(intent);
            received = intent;
            calls++;
            stateSavedDuringDelivery = getFragmentManager().isStateSaved();
        }
    }

    public static class OutlookReceivingActivity extends ReceivingActivity {
        @Override public String getPackageName() { return "com.microsoft.office.outlook"; }
        @Override public void onNewIntent(Intent intent) { super.onNewIntent(intent); }
    }

    public static class ConversationPayload implements Parcelable {
        final String id;
        ConversationPayload(String id) { this.id = id; }
        ConversationPayload(Parcel source) { id = source.readString(); }
        @Override public int describeContents() { return 0; }
        @Override public void writeToParcel(Parcel destination, int flags) {
            destination.writeString(id);
        }
        public static final Creator<ConversationPayload> CREATOR = new Creator<ConversationPayload>() {
            @Override public ConversationPayload createFromParcel(Parcel source) {
                return new ConversationPayload(source);
            }
            @Override public ConversationPayload[] newArray(int size) {
                return new ConversationPayload[size];
            }
        };
    }

    @Test public void reusedActivityReceivesCompletionIntentExactlyOnce() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            ReceivingActivity activity = new ReceivingActivity();
            Intent original = new Intent("test.publish.COMPLETE", Uri.parse("test://completed"))
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("publish_id", "completed-post")
                    .putExtra("published", true);
            VirtualNewIntentDispatcher.deliver(activity, original, new Instrumentation());
            assertEquals(1, activity.calls);
            assertNotSame(original, activity.received);
            assertEquals(original.getAction(), activity.received.getAction());
            assertEquals(original.getData(), activity.received.getData());
            assertEquals(original.getFlags(), activity.received.getFlags());
            assertEquals("completed-post", activity.received.getStringExtra("publish_id"));
            assertTrue(activity.received.getBooleanExtra("published", false));
        });
    }

    @Test public void outlookReusedActivityUsesDeliveredIntentForMessageNavigation() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            OutlookReceivingActivity activity = new OutlookReceivingActivity();
            Intent original = new Intent("outlook.open.MESSAGE", Uri.parse("outlook://message/42"))
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("conversation_id", "conversation-42")
                    .putExtra("message_id", "message-42");

            VirtualNewIntentDispatcher.deliver(activity, original, new Instrumentation());

            assertEquals(1, activity.calls);
            assertSame("Outlook must see the delivered intent as its current launch intent",
                    activity.received, activity.getIntent());
            assertEquals(original.getAction(), activity.received.getAction());
            assertEquals(original.getData(), activity.received.getData());
            assertEquals(original.getFlags(), activity.received.getFlags());
            assertEquals("conversation-42", activity.received.getStringExtra("conversation_id"));
            assertEquals("message-42", activity.received.getStringExtra("message_id"));
        });
    }

    @Test public void outlookNewIntentPreparesNestedConversationBundleClassLoader() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            OutlookReceivingActivity activity = new OutlookReceivingActivity();
            Bundle conversationPayload = new Bundle();
            conversationPayload.putParcelable("conversation", new ConversationPayload("thread-42"));
            Intent original = new Intent("outlook.open.MESSAGE")
                    .putExtra("com.acompli.accoreextra.EXTRA_OPEN_CONVERSATION_PAYLOAD",
                            conversationPayload);

            VirtualNewIntentDispatcher.deliver(activity, original, new Instrumentation());

            Bundle deliveredPayload = activity.received.getBundleExtra(
                    "com.acompli.accoreextra.EXTRA_OPEN_CONVERSATION_PAYLOAD");
            assertNotNull(deliveredPayload);
            ConversationPayload delivered = deliveredPayload.getParcelable(
                    "conversation", ConversationPayload.class);
            assertNotNull(delivered);
            assertEquals("thread-42", delivered.id);
        });
    }

    @Test public void platformFragmentStateIsUnsavedBeforeNewIntent() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            ReceivingActivity activity = new ReceivingActivity();
            try {
                FragmentController fragments = (FragmentController) FrameworkServiceCache.get(
                        activity, "android.app.FragmentController");
                assertFalse(top.niunaijun.blackbox.core.NativeCore.setFrameworkService(
                        activity, "android.app.FragmentController", fragments));
                fragments.attachHost(null);
                fragments.dispatchCreate();
                fragments.saveAllState();
                assertTrue("Test must begin after fragment state was saved",
                        activity.getFragmentManager().isStateSaved());
                VirtualNewIntentDispatcher.deliver(activity, new Intent("test.RESUME"), new Instrumentation());
                assertEquals(1, activity.calls);
                assertFalse(activity.stateSavedDuringDelivery);
                assertFalse(activity.getFragmentManager().isStateSaved());
                fragments.dispatchDestroy();
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
        });
    }
}
