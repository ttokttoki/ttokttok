package me.hyunseob.droidpod;

import static org.junit.Assert.assertFalse;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;

import java.util.Locale;
import java.util.TimeZone;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

/** Draws every screen into a PNG, in the folder SHOTS names; without it, it only checks that each can be drawn. */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ko-rKR-w411dp-h891dp-420dpi")
public class AppShotsTest {
    private int shot;

    private void draw(MainActivity a, String name) throws Exception {
        View root = a.getWindow().getDecorView();
        float d = a.getResources().getDisplayMetrics().density;
        int w = a.getResources().getDisplayMetrics().widthPixels, h = Math.round(891 * d);
        // A window that has not been laid out yet has no size.
        for (int i = 0; i < 2; i++) {
            root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, w, h);
            WindowInsets insets = new WindowInsets.Builder()
                    .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, Math.round(32 * d), 0, 0))
                    .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, Math.round(18 * d))).build();
            ((ViewGroup) a.findViewById(android.R.id.content)).getChildAt(0).dispatchApplyWindowInsets(insets);
            root.getViewTreeObserver().dispatchOnPreDraw();
        }
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        root.draw(c);
        android.app.Dialog sheet = ShadowDialog.getLatestDialog();
        if (sheet != null && sheet.isShowing()) {
            c.drawColor(0x8C000000);
            View s = sheet.getWindow().getDecorView();
            s.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.AT_MOST));
            s.layout(0, 0, w, s.getMeasuredHeight());
            c.translate(0, h - s.getMeasuredHeight());
            s.draw(c);
            sheet.dismiss();
        }
        String out = System.getenv("SHOTS");
        if (out == null || out.isEmpty()) return;
        try (FileOutputStream f = new FileOutputStream(new File(out, String.format("%02d-%s.png", ++shot, name)))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, f);
        }
    }

    private static void cover(MainActivity a) throws Exception {
        ReadingCover v = new ReadingCover(new Kit(a));
        v.found(1284);
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        float d = a.getResources().getDisplayMetrics().density;
        int w = a.getResources().getDisplayMetrics().widthPixels, h = Math.round(891 * d);
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, w, h);
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        v.draw(new Canvas(b));
        String out = System.getenv("SHOTS");
        if (out == null) return;
        try (java.io.FileOutputStream f = new java.io.FileOutputStream(new java.io.File(out, "friends-cover.png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, f);
        }
    }

    private static void typeInto(android.view.View v, String text) {
        if (v instanceof android.widget.EditText e) e.setText(text);
        else if (v instanceof android.view.ViewGroup g) {
            for (int i = 0; i < g.getChildCount(); i++) typeInto(g.getChildAt(i), text);
        }
    }

    private static void go(MainActivity a, String page) {
        ReflectionHelpers.callInstanceMethod(a, "go",
                ClassParameter.from(MainActivity.Page.class, MainActivity.Page.valueOf(page)));
        TestApp.settle();
    }

    private static void refresh(MainActivity a) {
        ReflectionHelpers.callInstanceMethod(a, "updateUi");
        TestApp.settle();
        ReflectionHelpers.callInstanceMethod(a, "updateUi");
    }

    private static String entry(String kind, String client, String tool, String result, long ago) {
        return "{\"kind\":\"" + kind + "\",\"client_id\":\"ab12\",\"client_name\":\"" + client + "\",\"tool\":\"" + tool
                + "\",\"result\":\"" + result + "\",\"last_at\":" + (System.currentTimeMillis() - ago) + ",\"count\":1}";
    }

    @Test
    public void everyScreen() throws Exception {
        TestApp.reset();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
        Locale.setDefault(Locale.KOREA);
        try (FakeTsfunnel server = new FakeTsfunnel()) {
            server.answer("/control/activity", 200, "{\"entries\":["
                    + entry("call", "muse", "phone_reply_notification", "ok", 60_000) + ","
                    + entry("call", "muse", "phone_notifications", "ok", 120_000) + ","
                    + entry("call", "Claude", "phone_click", "not_sent", 5_000_000) + ","
                    + entry("call", "Claude", "screenshot", "ok", 5_100_000) + ","
                    + entry("paired", "Claude", "", "", 90_000_000) + ","
                    + entry("paired", "muse", "", "", 91_000_000) + "]}");
            Screen s = Screen.launch(new Transcript());
            MainActivity a = s.activity;
            draw(a, "setup-perms");
            TestApp.allow(true, true, true, true);
            BridgeState.update(e -> {
                e.serviceRunning = true;
                e.authUrl = "https://login.tailscale.com/a/1a2b";
            });
            refresh(a);
            draw(a, "setup-login");
            TestApp.prefs().edit().putBoolean(Prefs.KEY_SETUP_COMPLETED, true).commit();
            BridgeState.update(e -> {
                e.authUrl = "";
                e.funnelReady = true;
                e.mcpUrl = "https://ttokttok.tail1234.ts.net/mcp";
                e.clientCount = 0;
                e.activityLastAt = 5;
            });
            refresh(a);
            draw(a, "home-first");
            BridgeState.update(e -> {
                e.clientCount = 2;
                e.connectedClients = Arrays.asList(
                        new BridgeState.ConnectedClient("ab12", "muse", System.currentTimeMillis() / 1000 - 90_000),
                        new BridgeState.ConnectedClient("cd34", "Claude", System.currentTimeMillis() / 1000 - 91_000));
            });
            refresh(a);
            draw(a, "home");
            go(a, "CONNECT");
            draw(a, "connect");
            s.tap("Claude");
            draw(a, "connect-claude");
            s.tap("듀엣");
            draw(a, "connect-duet");
            s.tap("닷츠");
            draw(a, "connect-dots");
            s.tap("ChatGPT");
            draw(a, "connect-chatgpt");
            go(a, "LOG");
            refresh(a);
            draw(a, "log");
            go(a, "SAFE");
            draw(a, "safe");
            BridgeState.update(e -> e.eventAgents = java.util.Collections.singletonList("ChatGPT"));
            refresh(a);
            draw(a, "safe-told");
            for (int i = 0; i < 230; i++) {
                String[] names = {"가족 단톡방", "우리 팀", "김민지", "거래처 문의", "동창 모임", "주말 등산"};
                TalkCare.seen(a, "r" + i, i < names.length ? names[i] : "대화방 " + i, System.currentTimeMillis() - i * 3_600_000L);
            }
            TalkCare.set(a, true);
            go(a, "TALK");
            draw(a, "talk");
            TalkCare.setOnlyChosen(a, true);
            TalkCare.choose(a, Arrays.asList("r0", "r1", "r3"), true);
            go(a, "ROOMS");
            draw(a, "rooms");
            go(a, "FRIENDS");
            draw(a, "friends-first");
            TalkCare.addFriends(a, Arrays.asList("나", "김민지", "김서준", "박지훈", "이수아", "정하윤", "최도윤", "한지우"));
            TalkCare.chooseFriends(a, Arrays.asList(TalkCare.friends(a).rooms.get(0).id), true);
            refresh(a);
            draw(a, "friends");
            typeInto(a.findViewById(android.R.id.content), "홍길동");
            draw(a, "friends-by-hand");
            cover(a);
            go(a, "SAFE");
            draw(a, "safe-chosen");
            String[][] apps = {{"com.kakaobank.channel", "카카오뱅크"}, {"viva.republica.toss", "토스"},
                    {"com.kakao.talk", "카카오톡"}, {"com.towneers.www", "당근"}, {"com.nhn.android.nmap", "네이버 지도"},
                    {"com.sec.android.gallery3d", "갤러리"}};
            for (String[] app : apps) GuardAppsTest.install(app[0], app[1]);
            // What a fresh install starts with; the test's reset cleared it.
            Prefs.saveSensitiveApps(a, SensitiveApps.of(SensitiveApps.migrate("", Arrays.asList(MoneyApps.PRESET))));
            go(a, "APPS");
            draw(a, "apps");
            go(a, "SETTINGS");
            draw(a, "settings");
            s.tap("로그아웃");
            draw(a, "logout");
            for (String p : new String[] {"WATCH", "CLIENTS", "NETWORK", "CHECKS", "GUIDE", "ABOUT", "LICENSES", "LICENSE"}) {
                go(a, p);
                draw(a, p.toLowerCase(Locale.ROOT));
            }
            go(a, "HOME");
            NotificationBridgeService.instance = null;
            TestApp.setListenerGranted(false);
            refresh(a);
            draw(a, "problem");
            TestApp.allow(true, true, true, true);
            TestApp.prefs().edit().putBoolean(Prefs.KEY_PAUSED, true).commit();
            refresh(a);
            draw(a, "paused");
            assertFalse(a.isFinishing());
        } finally {
            TestApp.reset();
        }
    }
}
