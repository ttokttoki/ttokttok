package me.hyunseob.droidpod;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Intent;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowSystemClock;

/** Writing to a KakaoTalk friend first, on a stand-in for KakaoTalk's share sheet as version 26.11.1 shows it. */
@RunWith(RobolectricTestRunner.class)
public class TalkSendTest {
    private static final String ID = TalkCare.KAKAO + ":id/";
    private Thread ticker;
    private volatile boolean ticking;
    private A11y a;
    private RpcDispatcher rpc;

    /** What the sheet's search finds, as rows of friends; a heading starts with '#', a room with '@'. */
    private String[] found = {"#친구", "민지", "민지 엄마", "#채팅", "@민지"};
    /** Who ends up picked; null picks the row that was tapped. */
    private String picked;
    private boolean closes = true;
    private final List<String> sent = new ArrayList<>();
    private Runnable beforePicked = () -> {};
    /** What KakaoTalk shows once something is shared into it. */
    private Runnable opens = this::sheet;
    private Intent share;
    /** Whether the home button takes KakaoTalk away. */
    private boolean goesHome = true;
    private static TalkSendTest now;

    /** The phone around the service: the home button, and KakaoTalk opening its sheet. */
    public static final class Phone extends PhoneAccessibilityService {
        @Override
        boolean sendIdleHome() {
            if (now.goesHome) now.a.clear();
            return true;
        }

        @Override
        public void startActivity(Intent intent) {
            now.share = intent;
            now.opens.run();
        }
    }

    @Before
    public void freshInstall() {
        TestApp.reset();
        TalkCare.reload();
        A11y.reset();
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5));
        ticking = true;
        ticker = new Thread(() -> {
            while (ticking) {
                ShadowSystemClock.advanceBy(Duration.ofMillis(25));
                try {
                    Thread.sleep(1);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        ticker.setDaemon(true);
        ticker.start();
        now = this;
        a = new A11y(Phone.class);
        PhoneAccessibilityService.instance = a.service;
        rpc = new RpcDispatcher(TestApp.app());
        know("민지", "지훈", "민지 엄마");
    }

    @After
    public void stopTicker() throws Exception {
        ticking = false;
        ticker.join(1000);
    }

    private static void know(String... names) {
        TalkCare.addFriends(TestApp.app(), Arrays.asList(names));
    }

    private static void choose(String name) {
        TalkRooms.Room r = TalkCare.friends(TestApp.app()).find(name, 1).get(0);
        TalkCare.chooseFriends(TestApp.app(), Collections.singletonList(r.id), true);
    }

    private static Node view(String cls, String id) {
        Node n = Node.of(TalkCare.KAKAO, "android.widget." + cls, 0, 0, 100, 40);
        return id.isEmpty() ? n : n.id(ID + id);
    }

    private interface Tap {
        void run(android.os.Bundle args);
    }

    private static Node on(Node n, int action, Tap tap) {
        shadowOf(n.info).setOnPerformActionListener((did, args) -> {
            if (did != action) return false;
            tap.run(args);
            return true;
        });
        return n;
    }

    private void show(Node... parts) {
        a.clear();
        a.app("KakaoTalk", view("FrameLayout", "container").add(parts));
    }

    private Node field(String text) {
        Node f = view("EditText", "edit_text").edit().click().text(text);
        shadowOf(f.info).setOnPerformActionListener((did, args) -> {
            if (did == AccessibilityNodeInfo.ACTION_SET_TEXT) {
                results(args.getCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE).toString());
            }
            return true;
        });
        return f;
    }

    private void sheet() {
        Node me = on(view("Button", "container").click().desc("나에게"), AccessibilityNodeInfo.ACTION_CLICK, args -> {
            sent.add("나에게");
            show(view("TextView", "toast"));
        });
        show(field("이름 검색"), view("RecyclerView", "list"), view("RecyclerView", "bottom_menu_list").add(me));
    }

    private Node row(String name, Runnable tap) {
        boolean room = name.startsWith("@");
        Node row = view("ViewGroup", room ? "chat_room_list_item" : "").click()
                .add(view("TextView", "name").text(room ? name.substring(1) : name));
        return on(row, AccessibilityNodeInfo.ACTION_CLICK, args -> tap.run());
    }

    private void results(String query) {
        Node list = view("RecyclerView", "search_list").scroll();
        for (String f : found) {
            list.add(f.startsWith("#") ? view("TextView", "title").text(f.substring(1)) : row(f, () -> picked(f)));
        }
        show(field(query), list);
    }

    private void picked(String name) {
        beforePicked.run();
        String who = picked == null ? name : picked;
        Node button = on(view("Button", "submit_button").click().text("보내기"), AccessibilityNodeInfo.ACTION_CLICK, args -> {
            sent.add(who);
            if (closes) show(view("TextView", "toast"));
        });
        show(field("이름 검색"), view("TextView", "name_text").text(who), button);
    }

    private JSONObject talk(String to, String message, String op) throws Exception {
        JSONObject p = new JSONObject().put("to", to).put("message", message)
                .put(RpcDispatcher.PARAM_CALLER_ID, "a");
        if (op != null) p.put("operation_id", op);
        return rpc.dispatch("send_talk", p, SystemClock.uptimeMillis() + 45_000, "Driver", 30_000);
    }

    private void refused(String code, JSONObject r) throws Exception {
        assertEquals(r.toString(), code, r.getString("error_code"));
        assertEquals(r.toString(), "not_sent", r.getString("outcome"));
        assertEquals(Collections.emptyList(), sent);
    }

    @Test
    public void onlyAChosenFriendGetsIt() throws Exception {
        refused("friend_not_chosen", talk("민지", "안녕", null));
        choose("지훈");
        refused("friend_not_chosen", talk("민지", "안녕", null));
        choose("민지");
        JSONObject r = talk("민지", "안녕", "op");
        assertEquals(r.toString(), "sent", r.getString("outcome"));
        assertEquals("민지", r.getString("to"));
        assertEquals("not the room and not the other friend", Collections.singletonList("민지"), sent);
        assertEquals("안녕", share.getStringExtra(Intent.EXTRA_TEXT));
        assertEquals(TalkCare.KAKAO, share.getComponent().getPackageName());
        assertTrue("a sheet left from before would send its own text",
                (share.getFlags() & Intent.FLAG_ACTIVITY_CLEAR_TASK) != 0);

        assertTrue(talk("민지", "안녕", "op").getBoolean("duplicate_operation"));
        assertEquals("a repeat of the same call sends nothing", 1, sent.size());
    }

    @Test
    public void nothingOfKakaoTalksScreenIsAnswered() throws Exception {
        choose("민지");
        found = new String[] {"#친구", "지훈"};
        JSONObject r = talk("민지", "안녕", null);
        refused("friend_not_found", r);
        assertFalse(r.toString().contains("지훈") || r.has("screen"));
    }

    @Test
    public void aPartOfTheNameMustMeanOneChosenFriend() throws Exception {
        choose("민지 엄마");
        assertEquals("민지 엄마", talk("엄마", "저녁 먹었어요", null).getString("to"));
        sent.clear();
        TalkCare.chooseFriends(TestApp.app(), Collections.singletonList(TalkCare.friendId("민지 엄마")), false);
        know("김민지", "박민지");
        choose("김민지");
        choose("박민지");
        JSONObject r = talk("민지", "안녕", null);
        refused("friend_unclear", r);
        assertEquals(2, r.getJSONArray("matches").length());
    }

    @Test
    public void twoRowsWithTheNameSendNothing() throws Exception {
        choose("민지");
        found = new String[] {"#친구", "민지", "민지"};
        refused("friend_unclear", talk("민지", "안녕", null));
    }

    @Test
    public void somebodyElsePickedSendsNothing() throws Exception {
        choose("민지");
        picked = "지훈";
        refused("talk_screen_changed", talk("민지", "안녕", null));
    }

    @Test
    public void aPauseBeforeThePressSendsNothing() throws Exception {
        choose("민지");
        beforePicked = () -> InputPauseGuard.setPaused(TestApp.app(), true);
        refused("paused", talk("민지", "안녕", null));
    }

    @Test
    public void aFriendTakenOffTheListMeanwhileGetsNothing() throws Exception {
        choose("민지");
        beforePicked = () -> TalkCare.chooseFriends(TestApp.app(),
                Collections.singletonList(TalkCare.friends(TestApp.app()).find("민지", 1).get(0).id), false);
        refused("friend_not_chosen", talk("민지", "안녕", null));
    }

    @Test
    public void aSheetThatStaysOpenIsNotCalledSent() throws Exception {
        choose("민지");
        closes = false;
        JSONObject r = talk("민지", "안녕", "op-open");
        assertEquals("talk_unconfirmed", r.getString("error_code"));
        assertEquals("unknown", r.getString("outcome"));
        assertTrue(talk("민지", "안녕", "op-open").getBoolean("duplicate_operation"));
        assertEquals("never pressed twice", 1, sent.size());
    }

    @Test
    public void theContactsAddNamesAndTakeNobodyOff() {
        choose("민지");
        know("가영", "민지", "가영");
        List<String> names = new ArrayList<>();
        for (TalkRooms.Room r : TalkCare.friends(TestApp.app()).rooms) names.add(r.name);
        assertEquals(Arrays.asList("나에게", "가영", "민지", "지훈", "민지 엄마"), names);
        assertTrue("stays chosen", TalkCare.friends(TestApp.app()).allows(TalkCare.friendId("민지")));
        assertEquals("nobody else is", 1, TalkCare.friends(TestApp.app()).chosenCount());
    }

    @Test
    public void theFriendListIsReadToItsEnd() throws Exception {
        String[][] pages = {{"#즐겨찾기", "민지", "#친구", "가영", "나라"}, {"가영", "나라", "민지", "민지 엄마"},
            {"민지", "민지 엄마", "수아", "수아"}};
        opens = () -> page(pages, 0);
        TalkSheet.Friends f = RpcDispatcher.readFriends(TestApp.app(), SystemClock.uptimeMillis() + 60_000, watch);
        assertEquals(Arrays.asList("가영", "나라", "민지", "민지 엄마", "수아"), f.names);
        assertEquals("a favorite counts once", Collections.singleton("수아"), f.twice);
        assertTrue(f.complete);
        assertEquals(Collections.emptyList(), sent);
        assertEquals("counted on the way", 5, counted);
        know("친구 아님");
        TalkCare.friendsRead(TestApp.app(), f);
        assertTrue("only KakaoTalk's friends are left",
                TalkCare.friends(TestApp.app()).find("친구 아님", 1).isEmpty());
    }

    @Test
    public void aListThatIsLeftHalfwayIsNotCalledComplete() throws Exception {
        String[][] pages = {{"#친구", "가영", "나라"}, {"나라", "민지"}};
        opens = () -> page(pages, 0);
        stuck = true;
        TalkSheet.Friends f = RpcDispatcher.readFriends(TestApp.app(), SystemClock.uptimeMillis() + 60_000, watch);
        assertEquals(Arrays.asList("가영", "나라"), f.names);
        assertFalse(f.complete);
    }

    @Test
    public void theOwnerCanEndTheReading() throws Exception {
        String[][] pages = {{"#친구", "가영", "나라"}, {"나라", "민지"}, {"민지", "수아"}};
        opens = () -> page(pages, 0);
        stopAt = 3;
        TalkSheet.Friends f = RpcDispatcher.readFriends(TestApp.app(), SystemClock.uptimeMillis() + 60_000, watch);
        assertEquals(Arrays.asList("가영", "나라", "민지"), f.names);
        assertFalse(f.complete);
    }

    private int counted;
    private int stopAt = Integer.MAX_VALUE;
    private final TalkSheet.Watch watch = new TalkSheet.Watch() {
        @Override
        public void found(int friends) {
            counted = friends;
        }

        @Override
        public boolean stopped() {
            return counted >= stopAt;
        }
    };

    @Test
    public void aSheetThatIsStillOpenIsNeverUsed() throws Exception {
        choose("민지");
        sheet();
        goesHome = false;
        refused("talk_screen_changed", talk("민지", "안녕", null));
        assertNull("nothing is shared into it", share);
    }

    @Test
    public void theOwnersOwnChatIsChosenLikeAFriend() throws Exception {
        assertEquals("나에게", TalkCare.friends(TestApp.app()).rooms.get(0).name);
        refused("friend_not_chosen", talk("나에게", "메모", null));
        TalkCare.chooseFriends(TestApp.app(), Collections.singletonList(TalkCare.ME), true);
        refused("friend_not_chosen", talk("민지", "안녕", null));
        assertEquals("sent", talk("나", "메모", null).getString("outcome"));
        assertEquals("메모", share.getStringExtra(Intent.EXTRA_TEXT));
        assertEquals(Collections.singletonList("나에게"), sent);
        know("민지");
        assertTrue("stays chosen when the list is read again", TalkCare.friends(TestApp.app()).allows(TalkCare.ME));
    }

    /** Whether the list stops moving although it goes on. */
    private boolean stuck;

    private void page(String[][] pages, int at) {
        Node list = view("RecyclerView", "list").scroll();
        for (String f : pages[at]) {
            list.add(f.startsWith("#") ? view("TextView", "title").text(f.substring(1)) : row(f, () -> sent.add(f)));
        }
        if (at + 1 < pages.length) list.info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        shadowOf(list.info).setOnPerformActionListener((did, args) -> {
            if (did != AccessibilityNodeInfo.ACTION_SCROLL_FORWARD || at + 1 >= pages.length) return false;
            if (stuck) return true;
            page(pages, at + 1);
            return true;
        });
        show(field("이름 검색"), view("CheckBox", "chip").text("전체").check(false),
                view("CheckBox", "chip").text("친구").check(true), list);
    }
}
