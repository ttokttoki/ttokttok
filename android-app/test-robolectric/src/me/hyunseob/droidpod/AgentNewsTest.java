package me.hyunseob.droidpod;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Notification;
import android.content.Context;
import android.os.Bundle;
import android.os.Parcelable;
import java.util.Collections;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/** Which messages are reported to the agents that asked to be told, and what is said. */
@RunWith(RobolectricTestRunner.class)
public class AgentNewsTest {
    @Before
    public void setUp() {
        TestApp.reset();
        TalkCare.reload();
        TestApp.prefs().edit().putString(Prefs.KEY_GUARD_APPS, "com.x8bit.bitwarden").commit();
    }

    private static JSONObject message(String pkg) throws Exception {
        return new JSONObject().put("id", "n1").put("package", pkg).put("title", "민지").put("text", "언제 와?")
                .put("room", "우리 팀").put("timestamp", 1765500000L).put("replyable", true).put("reply_key", "k1");
    }

    private static boolean tell(JSONObject message, String room) {
        return Webhooks.dispatchMessage(TestApp.app(), message, room);
    }

    private static String sent(FakeTsfunnel tsfunnel) throws Exception {
        for (int i = 0; i < 200; i++) {
            String s = tsfunnel.takeRequests();
            if (!s.isEmpty()) return s;
            Thread.sleep(10);
        }
        return "";
    }

    @Test
    public void aMessageIsReportedWithoutAnyWebhook() throws Exception {
        try (FakeTsfunnel tsfunnel = new FakeTsfunnel()) {
            tsfunnel.answer("/control/message", 202, "{\"ok\":true}");
            assertTrue(tell(message(TalkCare.KAKAO), "r1"));
            String s = sent(tsfunnel);
            assertTrue(s, s.contains("POST /control/message"));
            for (String part : new String[] {"민지", "언제 와?", "우리 팀", "\"reply_key\":\"k1\"", "1765500000", TalkCare.KAKAO}) {
                assertTrue(part + " in " + s, s.contains(part));
            }
            assertFalse("the room's id stays here", s.contains("r1"));
        }
    }

    @Test
    public void whatMayNotLeaveIsNotReported() throws Exception {
        Context ctx = TestApp.app();
        JSONObject noReply = message(TalkCare.KAKAO);
        noReply.remove("reply_key");
        assertFalse("three new messages, an advert", tell(noReply, null));
        assertFalse("our own", tell(message(BridgeService.PACKAGE), ""));
        assertFalse("a protected app", tell(message("com.x8bit.bitwarden"), ""));

        TestApp.prefs().edit().putBoolean(Prefs.KEY_PAUSED, true).commit();
        assertFalse("paused", tell(message(TalkCare.KAKAO), "r1"));
        TestApp.prefs().edit().putBoolean(Prefs.KEY_PAUSED, false).commit();

        Prefs.setTellAgents(ctx, false);
        assertFalse("switched off", tell(message(TalkCare.KAKAO), "r1"));
        Prefs.setTellAgents(ctx, true);

        TalkCare.seen(ctx, "r1", "우리 팀", 1);
        TalkCare.seen(ctx, "r2", "가족", 2);
        TalkCare.choose(ctx, Collections.singletonList("r2"), true);
        TalkCare.setOnlyChosen(ctx, true);
        assertFalse("a room that was not chosen", tell(message(TalkCare.KAKAO), "r1"));
        assertTrue("a chosen room", tell(message(TalkCare.KAKAO), "r2"));
        assertTrue("another messenger", tell(message("com.whatsapp"), ""));
    }

    @Test
    public void theOwnersOwnAnswerIsNoNews() {
        assertFalse("no message style", NotificationBridgeService.ownLast(new Bundle()));
        Bundle theirs = new Bundle();
        theirs.putCharSequence("sender", "민지");
        Bundle own = new Bundle();
        own.putCharSequence("text", "가는 중");
        assertFalse(NotificationBridgeService.ownLast(messages(own, theirs)));
        assertTrue(NotificationBridgeService.ownLast(messages(theirs, own)));
    }

    private static Bundle messages(Bundle... list) {
        Bundle extras = new Bundle();
        extras.putParcelableArray(Notification.EXTRA_MESSAGES, (Parcelable[]) list);
        return extras;
    }

    @Test
    public void theAppKnowsWhoIsTold() throws Exception {
        try (FakeTsfunnel tsfunnel = new FakeTsfunnel()) {
            tsfunnel.status("{\"paused\":false,\"client_count\":2,\"event_agents\":[\"ChatGPT\",\"Dots\"]}");
            ControlClient.pollControl(TestApp.app());
            for (int i = 0; i < 200 && BridgeState.get().eventAgents.isEmpty(); i++) Thread.sleep(10);
            assertEquals("[ChatGPT, Dots]", BridgeState.get().eventAgents.toString());
        }
    }
}
