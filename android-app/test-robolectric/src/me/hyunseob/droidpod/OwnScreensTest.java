package me.hyunseob.droidpod;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Dialog;
import android.content.Intent;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

/** What the owner's taps on the app's own screens do. */
@RunWith(RobolectricTestRunner.class)
public class OwnScreensTest {
    private static final String WORK = "com.acme.chat";

    @Before
    public void setUpAndLive() {
        TestApp.reset();
        A11y.reset();
        TestApp.allow(true, true, true, true);
        TestApp.prefs().edit().putBoolean(Prefs.KEY_SETUP_COMPLETED, true).commit();
        BridgeState.update(e -> {
            e.serviceRunning = true;
            e.funnelReady = true;
            e.mcpUrl = "https://phone.example.ts.net/mcp";
            e.clientCount = 0;
        });
    }

    private static Screen launch() {
        return Screen.launch(new Transcript());
    }

    private static Screen go(Screen s, MainActivity.Page page) {
        ReflectionHelpers.callInstanceMethod(s.activity, "go", ClassParameter.from(MainActivity.Page.class, page));
        TestApp.settle();
        return s;
    }

    private static boolean says(Screen s, String text) {
        java.util.ArrayList<android.view.View> out = new java.util.ArrayList<>();
        s.activity.getWindow().getDecorView().findViewsWithText(out, text, android.view.View.FIND_VIEWS_WITH_TEXT);
        return !out.isEmpty();
    }

    private static MainActivity.Page page(Screen s) {
        return ReflectionHelpers.callInstanceMethod(s.activity, "page");
    }

    private static String words(Screen s) {
        return ScreenDump.of(s.activity);
    }

    private static <T extends View> List<T> all(View v, Class<T> type) {
        List<T> found = new ArrayList<>();
        if (type.isInstance(v)) found.add(type.cast(v));
        if (v instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) found.addAll(all(((ViewGroup) v).getChildAt(i), type));
        }
        return found;
    }

    private static <T extends View> T only(Screen s, Class<T> type) {
        List<T> found = all(s.activity.findViewById(android.R.id.content), type);
        assertEquals(1, found.size());
        return found.get(0);
    }

    /** Presses the row with this title. */
    private static void tapRow(Screen s, String title) {
        for (TextView t : all(s.activity.findViewById(android.R.id.content), TextView.class)) {
            if (!title.contentEquals(t.getText())) continue;
            for (View v = t; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
                if (!v.hasOnClickListeners()) continue;
                v.performClick();
                TestApp.settle();
                return;
            }
        }
        throw new AssertionError("no row " + title);
    }

    /** Presses a button of the question that is on screen. */
    private static void answer(String label) {
        Dialog d = ShadowDialog.getLatestDialog();
        assertTrue("a question is on screen", d != null && d.isShowing());
        for (TextView t : all(d.getWindow().getDecorView(), TextView.class)) {
            if (!label.contentEquals(t.getText())) continue;
            for (View v = t; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
                if (!v.hasOnClickListeners()) continue;
                v.performClick();
                TestApp.settle();
                return;
            }
        }
        throw new AssertionError("no button " + label);
    }

    @Test
    public void aFreshInstallAsksForPermissionsAndNothingElse() {
        TestApp.reset();
        Screen s = launch();
        assertTrue(words(s).contains("알림 읽기와 답장"));
        assertFalse("no pairing code before the phone can be reached", words(s).contains("123"));
        s.allow(true, true, true, true);
        s.state("the login link arrives", e -> {
            e.serviceRunning = true;
            e.authUrl = "https://login.tailscale.com/a/1";
        });
        assertTrue(s.canTap("로그인하기"));
    }

    private static Intent started() {
        return shadowOf(RuntimeEnvironment.getApplication()).getNextStartedActivity();
    }

    private static void pass(long seconds) {
        shadowOf(Looper.getMainLooper()).idleFor(seconds, TimeUnit.SECONDS);
    }

    /** Opens a step on tailscale.com the way the owner does, and leaves the app behind the page. */
    private static Screen onThePage(String button, java.util.function.Consumer<BridgeState.Editor> step) {
        TestApp.reset();
        Screen s = launch();
        s.allow(true, true, true, true);
        s.state("the step comes up", e -> {
            e.serviceRunning = true;
            step.accept(e);
        });
        while (started() != null) {}
        s.find(button).get(0).performClick(); // tap() would take the intent that is looked at below
        Intent page = started();
        assertEquals(Intent.ACTION_VIEW, page.getAction());
        assertTrue("a tab that can close by itself", page.getExtras().containsKey(Errand.SESSION));
        pass(5);
        assertNull("nothing happens while the page is still needed", started());
        return s;
    }

    private static void assertBack() {
        pass(3);
        Intent back = started();
        assertEquals(MainActivity.class.getName(), back.getComponent().getClassName());
        assertTrue("closes the page over the app", (back.getFlags() & Intent.FLAG_ACTIVITY_CLEAR_TOP) != 0);
        pass(30);
        assertNull("once", started());
    }

    @Test
    public void newMessagesAreReportedUnlessSwitchedOff() {
        Screen s = launch();
        go(s, MainActivity.Page.SAFE);
        assertTrue(words(s).contains("말하면 시작해요"));
        BridgeState.update(e -> e.eventAgents = Collections.singletonList("Dots"));
        go(s, MainActivity.Page.HOME);
        go(s, MainActivity.Page.SAFE);
        assertTrue(words(s).contains("닷츠에 바로 알려요"));
        s.tap("새 메시지 바로 알리기");
        assertFalse(Prefs.tellAgents(s.activity));
        go(s, MainActivity.Page.HOME);
        go(s, MainActivity.Page.SAFE);
        assertTrue(words(s).contains("AI가 확인할 때만 보여 줘요"));
    }

    @Test
    public void signingInBringsTheAppBack() {
        onThePage("로그인하기", e -> e.authUrl = "https://login.tailscale.com/a/1");
        BridgeState.update(e -> e.authUrl = "");
        assertBack();
    }

    @Test
    public void allowingTheConnectionBringsTheAppBack() {
        onThePage("허용하러 가기", e -> {
            e.setupError = "Funnel not available";
            e.funnelHelpUrl = "https://login.tailscale.com/f/funnel?node=1";
        });
        BridgeState.update(e -> e.setupError = "");
        assertBack();
    }

    /** Turns a permission on the way the owner does: the row's button, the picture of the switch, the settings page. */
    private static Intent settingsFor(int nth) {
        TestApp.reset();
        TestApp.allow(false, false, false, false);
        Screen s = launch();
        while (started() != null) {}
        s.find("켜기").get(nth).performClick();
        assertNull("first shows what to press", started());
        for (int i = 0; i < 40; i++) shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS);
        answer("켜러 가기");
        return started();
    }

    @Test
    public void turningNotificationsOnBringsTheAppBack() {
        Intent page = settingsFor(0);
        assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, page.getAction());
        assertEquals("the row that blinks", "app.ttokttok.phone/me.hyunseob.droidpod.NotificationBridgeService",
                page.getStringExtra(":settings:fragment_args_key"));
        pass(20);
        assertNull(started());
        TestApp.allow(false, false, true, false);
        assertBack();
    }

    @Test
    public void turningScreenControlOnBringsTheAppBack() {
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, settingsFor(1).getAction());
        pass(20);
        assertNull(started());
        TestApp.allow(false, true, false, false);
        assertBack();
    }

    /** Puts a settings page on the phone that shows one app's accessibility switch. */
    private static void ownPage(String action, String permission) throws Exception {
        var pm = shadowOf(RuntimeEnvironment.getApplication().getPackageManager());
        android.content.pm.ActivityInfo page = new android.content.pm.ActivityInfo();
        page.packageName = "com.maker." + action.length();
        page.name = page.packageName + ".Details";
        page.exported = true;
        page.permission = permission;
        pm.addOrUpdateActivity(page);
        android.content.IntentFilter own = new android.content.IntentFilter(action);
        own.addCategory(Intent.CATEGORY_DEFAULT);
        pm.addIntentFilterForActivity(new android.content.ComponentName(page.packageName, page.name), own);
    }

    @Test
    public void thePageWithOnlyTheSwitchIsUsedOnAnyPhoneThatOpensIt() throws Exception {
        TestApp.reset();
        android.content.Context app = RuntimeEnvironment.getApplication();
        String android = "android.settings.ACCESSIBILITY_DETAILS_SETTINGS";
        ownPage(android, "android.permission.OPEN_ACCESSIBILITY_DETAILS_SETTINGS");
        assertEquals("kept to the system: the list, with a row that blinks",
                Settings.ACTION_ACCESSIBILITY_SETTINGS, PermissionPage.accessibility(app).getAction());
        ownPage(android, null);
        Intent page = PermissionPage.accessibility(app);
        assertEquals(android, page.getAction());
        assertEquals("app.ttokttok.phone/me.hyunseob.droidpod.PhoneAccessibilityService",
                page.getStringExtra(Intent.EXTRA_COMPONENT_NAME));
        ownPage("com.samsung.accessibility.ACCESSIBILITY_DETAILS_SETTINGS", null);
        assertEquals("com.samsung.accessibility.ACCESSIBILITY_DETAILS_SETTINGS",
                PermissionPage.accessibility(app).getAction());
    }

    @Test
    public void aRestartOfTheConnectionIsNotTheEndOfTheStep() {
        onThePage("로그인하기", e -> e.authUrl = "https://login.tailscale.com/a/1");
        BridgeState.update(e -> {
            e.childStartedAt = 77;
            e.authUrl = "";
        });
        pass(10);
        assertNull(started());
    }

    @Test
    public void whoeverComesBackAloneIsLeftAlone() {
        onThePage("로그인하기", e -> e.authUrl = "https://login.tailscale.com/a/1");
        Errand.cancel();
        BridgeState.update(e -> e.authUrl = "");
        pass(10);
        assertNull(started());
    }

    @Test
    public void pauseAndResume() {
        Screen s = launch();
        s.tap("잠깐 멈추기");
        assertTrue(Prefs.isPaused(s.activity));
        s.tap("다시 시작");
        assertFalse(Prefs.isPaused(s.activity));
    }

    @Test
    public void aTapAimedAtWhatWasThereBeforeIsDropped() {
        Screen s = launch();
        // The phone paused itself; Resume now sits where something else was.
        InputPauseGuard.setPaused(s.activity, true);
        s.refresh();
        assertTrue(words(s).contains("다시 시작"));
        long down = SystemClock.uptimeMillis();
        assertTrue(touch(s, down, MotionEvent.ACTION_DOWN));
        assertTrue("swallowed, whatever is under it", ReflectionHelpers.getField(s.activity, "swallow"));
        touch(s, down, MotionEvent.ACTION_UP);
        assertTrue(Prefs.isPaused(s.activity));

        ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(2));
        touch(s, SystemClock.uptimeMillis(), MotionEvent.ACTION_DOWN);
        assertFalse("a tap a moment later counts", ReflectionHelpers.<Boolean>getField(s.activity, "swallow"));

        // Nothing moves under a finger that is still down.
        InputPauseGuard.setPaused(s.activity, false);
        s.refresh();
        assertTrue(words(s).contains("다시 시작"));
        touch(s, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP);
        s.refresh();
        assertFalse(words(s).contains("다시 시작"));
    }

    private static boolean touch(Screen s, long at, int action) {
        MotionEvent e = MotionEvent.obtain(at, at, action, 5, 5, 0);
        try {
            return s.activity.dispatchTouchEvent(e) || action != MotionEvent.ACTION_DOWN
                    || ReflectionHelpers.<Boolean>getField(s.activity, "fingerDown");
        } finally {
            e.recycle();
        }
    }

    @Test
    public void whatIsCopiedCarriesTheAgentsOwnClientId() {
        Screen s = go(launch(), MainActivity.Page.CONNECT);
        assertFalse("nobody is picked yet", words(s).contains("연결 문구 복사"));
        String[][] agents = {{"뮤즈", "OAuth Client ID는 muse야"}, {"피클", "client_id=pickle를"}, {"닷츠", "client_id=dots를"},
                {"듀엣", "\nhttps://phone.example.ts.net/duet\n"}};
        for (String[] a : agents) {
            s.tap(a[0]);
            s.tap(a[0] + " 연결 문구 복사");
            String copied = s.activity.getSystemService(android.content.ClipboardManager.class)
                    .getPrimaryClip().getItemAt(0).getText().toString();
            assertTrue(copied, copied.startsWith("[똑똑이 연결 지시서: " + a[0] + "용]"));
            assertEquals(copied, a[0].equals("뮤즈"), copied.contains("muse"));
            assertTrue(copied, copied.contains(a[1]) && copied.contains("https://phone.example.ts.net/mcp"));
            assertFalse(copied, copied.contains("%"));
            assertEquals(copied, a[0].equals("듀엣"), !copied.contains("Client") && !copied.contains("client_id"));
        }
        assertFalse(says(s, "클라이언트 ID 칸에 muse라고"));
        assertTrue(says(s, "듀엣이 보낸 링크를 열고"));
        s.tap("뮤즈");
        assertTrue(says(s, "클라이언트 ID 칸에 muse라고"));
        assertFalse(says(s, "듀엣이 보낸 링크를 열고"));
    }

    @Test
    public void theFriendsPageSaysThatAnswersNeedTheRoom() {
        Screen s = launch();
        TalkCare.addFriends(s.activity, Collections.singletonList("민지"));
        go(s, MainActivity.Page.FRIENDS);
        assertFalse("every room is open", says(s, "친구의 답장도 맡기려면"));
        TalkCare.setOnlyChosen(s.activity, true);
        go(s, MainActivity.Page.SAFE);
        go(s, MainActivity.Page.TALK);
        go(s, MainActivity.Page.FRIENDS);
        assertTrue(says(s, "친구의 답장도 맡기려면"));
        s.tap("카카오톡(으)로 돌아가기");
        assertEquals(MainActivity.Page.TALK, page(s));
    }

    @Test
    public void aFriendWhoIsNotInTheContactsIsAddedByName() {
        Screen s = go(launch(), MainActivity.Page.FRIENDS);
        assertTrue(says(s, "빠르게 불러오기") && says(s, "카톡 친구만 불러오기"));
        assertFalse("nobody is chosen yet", TalkCare.friends(s.activity).chosenCount() > 0);
        only(s, EditText.class).setText(" 민지 ");
        tapRow(s, "‘민지’ 직접 추가");
        assertTrue(TalkCare.friends(s.activity).allows(TalkCare.friendId("민지")));
        assertEquals("the owner's own chat stays off", 1, TalkCare.friends(s.activity).chosenCount());
        assertEquals("나에게 and 민지", 2, only(s, ListView.class).getAdapter().getCount());
        only(s, EditText.class).setText("민지");
        assertFalse(says(s, "직접 추가"));
    }

    @Test
    public void withoutTheContactsNamesCanStillBeTyped() {
        Screen s = go(launch(), MainActivity.Page.FRIENDS);
        tapRow(s, "빠르게 불러오기");
        s.activity.onRequestPermissionsResult(1003, new String[] {android.Manifest.permission.READ_CONTACTS},
                new int[] {android.content.pm.PackageManager.PERMISSION_DENIED});
        assertTrue(says(s, "연락처가 허용되지 않았어요"));
        only(s, EditText.class).setText("지훈");
        assertTrue(says(s, "‘지훈’ 직접 추가"));
    }

    @Test
    public void carefulModeGoesOffOnlyAfterTheQuestion() {
        Screen s = go(launch(), MainActivity.Page.TALK);
        assertTrue(TalkCare.on(s.activity));
        s.tap("카톡 계정 보호");
        assertTrue("the switch alone changes nothing", TalkCare.on(s.activity));
        answer("취소");
        assertTrue(TalkCare.on(s.activity));
        s.tap("카톡 계정 보호");
        answer("그래도 끄기");
        assertFalse(TalkCare.on(s.activity));
        go(s, MainActivity.Page.TALK).tap("카톡 계정 보호");
        assertTrue("on again without a question", TalkCare.on(s.activity));
    }

    @Test
    public void roomsAreAddedAHundredAtATimeWithoutALimit() {
        for (int i = 0; i < 250; i++) TalkCare.seen(TestApp.app(), "r" + i, "Room " + i, 1_000L + i);
        TalkCare.setOnlyChosen(TestApp.app(), true);
        Screen s = go(launch(), MainActivity.Page.ROOMS);
        ListView rows = only(s, ListView.class);
        assertEquals(250, rows.getAdapter().getCount());
        assertFalse(TalkCare.allows(TestApp.app(), TalkCare.KAKAO, "r249"));
        for (int want : new int[] {100, 200, 250}) {
            List<TextView> buttons = all(s.activity.findViewById(android.R.id.content), TextView.class);
            TextView more = null;
            for (TextView t : buttons) {
                if (t.getText().toString().contains(want == 250 ? "50개" : "100개")) more = t;
            }
            s.tap(more.getText().toString());
            assertEquals(want, TalkCare.rooms(s.activity).chosenCount());
        }
        rows.performItemClick(null, 0, 0);
        assertFalse(TalkCare.allows(TestApp.app(), TalkCare.KAKAO, "r249"));
        only(s, EditText.class).setText("Room 17");
        assertEquals("Room 17 and 170 to 179", 11, rows.getAdapter().getCount());
        assertEquals("agents never read the names", R.id.activity_log, ((View) rows.getParent()).getId());
    }

    private static ListView apps(Screen s) throws Exception {
        go(s, MainActivity.Page.APPS);
        long end = System.nanoTime() + 20_000_000_000L;
        while (ReflectionHelpers.getField(s.activity, "appsAdapter") == null) {
            assertTrue("the list never came", System.nanoTime() < end);
            Thread.sleep(10);
            TestApp.settle();
        }
        return only(s, ListView.class);
    }

    private static int row(ListView rows, String entry) {
        for (int i = 0; i < rows.getAdapter().getCount(); i++) {
            if (((GuardAppList.Row) rows.getAdapter().getItem(i)).entry.equals(entry)) return i;
        }
        throw new AssertionError("no row for " + entry);
    }

    private static void tapRow(ListView rows, String entry) {
        int at = row(rows, entry);
        rows.performItemClick(null, at, at);
        TestApp.settle();
    }

    @Test
    public void appsAreClosedAndOpenedInTheList() throws Exception {
        GuardAppsTest.phoneWithApps();
        Screen s = launch();
        ListView rows = apps(s);
        tapRow(rows, WORK);
        assertTrue(Prefs.sensitiveApps(s.activity).covers(WORK));
        tapRow(rows, WORK);
        assertFalse(Prefs.sensitiveApps(s.activity).covers(WORK));

        EditText find = only(s, EditText.class);
        find.setText("com.acme.*");
        tapRow(rows, "com.acme.*");
        assertTrue(Prefs.sensitiveApps(s.activity).covers("com.acme.mail"));
        find.setText("no such app");
        assertEquals(0, rows.getAdapter().getCount());
        assertEquals(View.GONE, rows.getVisibility());
    }

    @Test
    public void whatEveryScreenShowsCannotBeClosed() throws Exception {
        GuardAppsTest.phoneWithApps();
        Screen s = launch();
        ListView rows = apps(s);
        EditText find = only(s, EditText.class);
        for (String entry : new String[] {"com.android.*", "com.android.systemui", "com.keys.board", "com.example.home.*",
            BridgeService.PACKAGE}) {
            find.setText(entry);
            tapRow(rows, entry);
            assertFalse(entry, Prefs.sensitiveApps(s.activity).has(entry));
        }
        // It became the keyboard while the list was open.
        find.setText("");
        Settings.Secure.putString(TestApp.app().getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD,
                "com.example.notes/.Keyboard");
        tapRow(rows, "com.example.notes");
        assertFalse(Prefs.sensitiveApps(s.activity).covers("com.example.notes"));
    }

    @Test
    public void leavingOrRebuildingTheAppListStopsItsReader() throws Exception {
        GuardAppsTest.phoneWithApps();
        Screen s = launch();
        ExecutorService first = ReflectionHelpers.getField(apps(s).getAdapter(), "iconReader");
        ReflectionHelpers.callInstanceMethod(s.activity, "redraw");
        assertTrue("built again in place", first.isShutdown());
        ExecutorService second = ReflectionHelpers.getField(apps(s).getAdapter(), "iconReader");
        go(s, MainActivity.Page.HOME);
        assertTrue(second.isShutdown());
        assertNull(ReflectionHelpers.getField(s.activity, "appsAdapter"));
    }

    @Test
    public void savedTasksAreShownAndDeleted() throws Exception {
        try (FakeTsfunnel server = new FakeTsfunnel().status("{\"client_count\":0}")
                .answer("/control/script-delete", 200, "{\"ok\":true}")) {
            BridgeState.update(e -> e.savedScripts = Collections.singletonList(
                    new BridgeState.SavedScript("morning", "밀린 알림 정리", "muse", 3, 0, "h4sh")));
            Screen s = go(launch(), MainActivity.Page.CLIENTS);
            assertTrue(words(s).contains("밀린 알림 정리"));
            s.tap("지우기");
            assertFalse(server.takeRequests().contains("script-delete"));
            answer("지우기");
            String sent = server.takeRequests();
            assertTrue(sent, sent.contains("/control/script-delete") && sent.contains("h4sh"));
        }
    }

    @Test
    public void loggingOutCutsEveryAiFirstAndStopsWhenThatFails() throws Exception {
        try (FakeTsfunnel server = new FakeTsfunnel().status("{\"client_count\":1}")
                .answer("/control/revoke_all", 500, "{\"ok\":false}")) {
            Screen s = go(launch(), MainActivity.Page.SETTINGS);
            InputPauseGuard.setPaused(s.activity, true);
            s.tap("로그아웃");
            answer("로그아웃");
            assertTrue(server.takeRequests().contains("/control/revoke_all"));
            assertTrue("still paused: nothing was given up", Prefs.isPaused(s.activity));
        }
    }

    @Test
    public void theCodeIsShownOnlyWhileConnectingAnAi() {
        Screen s = launch();
        String code = "123 456";
        assertFalse(words(s).contains(code));
        go(s, MainActivity.Page.CONNECT);
        assertFalse(words(s).contains(code));
        s.tap("듀엣");
        assertTrue(words(s).contains(code));
        s.state("an AI connected", e -> e.clientCount = 1);
        assertEquals(MainActivity.Page.HOME, page(s));
        assertFalse(words(s).contains(code));
    }

    @Test
    public void backLeadsHomeAndThenOut() {
        Screen s = launch();
        go(s, MainActivity.Page.SETTINGS);
        go(s, MainActivity.Page.ABOUT);
        s.back();
        assertEquals(MainActivity.Page.SETTINGS, page(s));
        s.back();
        assertEquals(MainActivity.Page.HOME, page(s));
        s.back();
        assertTrue(s.activity.isFinishing());
    }
}
