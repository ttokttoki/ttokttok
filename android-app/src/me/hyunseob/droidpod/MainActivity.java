package me.hyunseob.droidpod;

import static me.hyunseob.droidpod.Kit.INK;
import static me.hyunseob.droidpod.Kit.LEMON_COLOR;
import static me.hyunseob.droidpod.Kit.MUTE;
import static me.hyunseob.droidpod.Kit.RED;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.NotificationManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import me.hyunseob.droidpod.Kit.Tone;

/**
 * The app's screens. A screen is built from what {@link MainUi} worked out and
 * built again when something it shows has changed ({@link #signature}); the two
 * long lists are kept and only told to look again.
 */
public class MainActivity extends Activity {
    private static final String TAG = "DroidPod";

    private static final int REQ_NOTIFICATIONS = 1001;
    private static final int REQ_LEGACY_SCREENSHOT = 1002;
    private static final int REQ_CONTACTS = 1003;

    /** Set once the guide has come up by itself, after the first set-up. */
    private static final String KEY_GUIDE_SHOWN = "guide_shown";
    private static final int LOG_STEP = 60;
    /** A tap this soon after a screen changed by itself was meant for the one before. */
    private static final long STALE_TAP_MS = 300;

    enum Page {
        HOME, LOG, SAFE, SETTINGS,
        CONNECT, TALK, ROOMS, FRIENDS, APPS, CLIENTS, WATCH, NETWORK, CHECKS, GUIDE, ABOUT, LICENSES, LICENSE;

        boolean isTab() {
            return ordinal() <= SETTINGS.ordinal();
        }
    }

    /** An agent the owner connects. The first four take a message, the last two an address in their settings. */
    private enum Ai {
        MUSE(R.string.tt_ai_muse, R.string.tt_step_prompt_muse, R.string.tt_prompt_muse),
        PICKLE(R.string.tt_ai_pickle, R.string.tt_step_prompt_pickle, R.string.tt_prompt_direct),
        DOTS(R.string.tt_ai_dots, R.string.tt_step_prompt_dots, R.string.tt_prompt_direct),
        DUET(R.string.tt_ai_duet, R.string.tt_step_prompt_duet, R.string.tt_prompt_duet),
        CHATGPT(R.string.tt_ai_chatgpt, R.string.tt_step_url_chatgpt, R.string.tt_step_url_chatgpt_sub),
        CLAUDE(R.string.tt_ai_claude, R.string.tt_step_url_claude, R.string.tt_step_url_claude_sub);

        final int name;
        final int step;
        /** The line under the step, or for the first four what the owner sends the agent. */
        final int sub;

        Ai(int name, int step, int sub) {
            this.name = name;
            this.step = step;
            this.sub = sub;
        }

        boolean byAddress() {
            return ordinal() >= CHATGPT.ordinal();
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private int refreshTick;
    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            // The client count lives in tsfunnel; ask for it every few seconds.
            if (refreshTick++ % 3 == 0) ControlClient.pollControl(MainActivity.this);
            if (logFailed && refreshTick % 5 == 0) logAt = -1;
            updateUi();
            handler.postDelayed(this, 1000);
        }
    };
    private final Runnable later = this::updateUi;

    private Kit kit;

    // ---- Where the owner is
    private Page tab = Page.HOME;
    /** The pages opened over the tab, the one on top last. */
    private final ArrayList<Page> stack = new ArrayList<>();
    /** The agent picked on the connect page. Nobody at first: each gets its own words and Client ID. */
    private Ai ai;
    private int license;

    // ---- What is on screen
    private LinearLayout frame;
    private FrameLayout content;
    private LinearLayout nav;
    private int insetTop, insetBottom;
    private boolean keyboard;
    private String shownSignature = "";
    private Page shownPage;
    private ScrollView scroll;
    /** Set for a screen that is kept: brings its list up to date. */
    private Runnable refreshPage;
    /** What only shows while the keyboard is away. */
    private final List<View> hiddenByKeyboard = new ArrayList<>();
    private AppsAdapter appsAdapter;
    private boolean fingerDown;
    private boolean swallow;
    private boolean ownerActed;
    private long changedByItselfAt;

    // ---- Kept between passes
    private List<ActivityLog.Entry> log;
    private boolean logFailed;
    private boolean logLoading;
    private long logAt = -1;
    private int logShown = LOG_STEP;
    private final Set<String> revoking = new HashSet<>();
    private boolean busy;
    /** Clients when the connect page opened; one more means it worked. -1 while unknown. */
    private int clientsBefore = -1;

    private Dialog sheet;
    private AlertDialog pendingSetupDialog;
    private long legacyConsentGen;
    private OnBackInvokedCallback backCallback;
    private boolean backCallbackRegistered;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        // The recents thumbnail would show the pairing code to anything that
        // can capture the screen while the app switcher is open.
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false);
        else if (Build.VERSION.SDK_INT >= 30) secure(getWindow());

        kit = new Kit(this);
        if (saved != null) restore(saved);

        frame = kit.column();
        content = new FrameLayout(this);
        frame.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        nav = kit.line();
        frame.addView(nav, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        drawBehindBars();
        frame.setOnApplyWindowInsetsListener((v, insets) -> {
            readInsets(insets);
            return insets;
        });

        if (Build.VERSION.SDK_INT >= 33) backCallback = this::goBack;

        setContentView(frame);
        handleIncomingIntent(getIntent());
        BridgeService.ensureStarted(this);
        ownerActed = true;
        updateUi();
    }

    /**
     * Keeps a window out of the recents thumbnail on Android 11 and 12, which
     * have no setRecentsScreenshotEnabled but do let a remote client take a
     * screenshot. It also stops the owner's own screenshots of it.
     */
    private static void secure(Window w) {
        w.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("tab", tab.name());
        ArrayList<String> names = new ArrayList<>();
        for (Page p : stack) names.add(p.name());
        out.putStringArrayList("stack", names);
        if (ai != null) out.putString("ai", ai.name());
        out.putInt("license", license);
        out.putInt("clients_before", clientsBefore);
    }

    private void restore(Bundle saved) {
        tab = Page.valueOf(saved.getString("tab", Page.HOME.name()));
        ArrayList<String> names = saved.getStringArrayList("stack");
        if (names != null) {
            for (String n : names) stack.add(Page.valueOf(n));
        }
        String picked = saved.getString("ai");
        ai = picked == null ? null : Ai.valueOf(picked);
        license = saved.getInt("license", 0);
        clientsBefore = saved.getInt("clients_before", -1);
    }

    @Override
    protected void onDestroy() {
        // A consent dialog that dies with this activity must not leave the
        // pending flag stuck (a configuration change keeps the dialog, and
        // its result, alive — only a real finish cancels).
        if (isFinishing()) LegacyScreenCapture.cancelConsent(legacyConsentGen);
        if (pendingSetupDialog != null) pendingSetupDialog.dismiss();
        if (sheet != null) sheet.dismiss();
        if (appsAdapter != null) appsAdapter.close();
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
        syncBackCallback(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Errand.cancel();
        PhoneAccessibilityService.dismissBlackScreenNow();
        if (!BridgeState.get().serviceRunning) BridgeService.ensureStarted(this);
        BridgeService.refreshPowerAndDataState(this);
        BridgeService.refreshAlertNotification(this);
        handler.post(refresher);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refresher);
    }

    // ---- Moving around --------------------------------------------------------

    private Page page() {
        return stack.isEmpty() ? tab : stack.get(stack.size() - 1);
    }

    private void go(Page p) {
        if (p.isTab()) {
            stack.clear();
            tab = p;
            if (p == Page.LOG) {
                logShown = LOG_STEP;
                logAt = -1;
            }
        } else if (page() != p) {
            stack.add(p);
        }
        if (p == Page.CONNECT) {
            clientsBefore = BridgeState.get().clientCount;
            ai = null;
        }
        redraw();
    }

    private void goBack() {
        if (!stack.isEmpty()) stack.remove(stack.size() - 1);
        else tab = Page.HOME;
        redraw();
    }

    /** Draws now, whatever the last screen looked like: the owner did something. */
    private void redraw() {
        shownSignature = "";
        ownerActed = true;
        updateUi();
    }

    /** Draws once the switch the owner just moved has come to rest. */
    private void redrawSoon() {
        ownerActed = true;
        handler.removeCallbacks(later);
        handler.postDelayed(later, 260);
    }

    private void syncBackCallback(boolean intercept) {
        if (Build.VERSION.SDK_INT < 33 || backCallback == null) return;
        if (intercept && !backCallbackRegistered) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback);
            backCallbackRegistered = true;
        } else if (!intercept && backCallbackRegistered) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
            backCallbackRegistered = false;
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (!stack.isEmpty() || tab != Page.HOME) {
            goBack();
            return;
        }
        super.onBackPressed();
    }

    /**
     * A screen never changes under a finger, and the start of a tap that comes
     * right after it changed by itself is dropped: it was aimed at what was
     * there before.
     */
    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            fingerDown = true;
            swallow = e.getEventTime() - changedByItselfAt < STALE_TAP_MS;
        }
        boolean handled = swallow || super.dispatchTouchEvent(e);
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            fingerDown = false;
            swallow = false;
        }
        return handled;
    }

    // ---- The window ------------------------------------------------------------

    @SuppressWarnings("deprecation")
    private void drawBehindBars() {
        Window w = getWindow();
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) w.setNavigationBarContrastEnforced(false);
        if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false);
    }

    @SuppressWarnings("deprecation")
    private void darkBarIcons(boolean dark) {
        Window w = getWindow();
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = w.getInsetsController();
            int bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (c != null) c.setSystemBarsAppearance(dark ? bars : 0, bars);
            return;
        }
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        if (dark) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        w.getDecorView().setSystemUiVisibility(flags);
    }

    @SuppressWarnings("deprecation")
    private void readInsets(WindowInsets insets) {
        int left, right, top, bottom;
        boolean typing;
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            int ime = insets.getInsets(WindowInsets.Type.ime()).bottom;
            left = bars.left;
            right = bars.right;
            top = bars.top;
            typing = ime > bars.bottom;
            bottom = Math.max(bars.bottom, ime);
        } else {
            left = insets.getSystemWindowInsetLeft();
            right = insets.getSystemWindowInsetRight();
            top = insets.getSystemWindowInsetTop();
            bottom = insets.getSystemWindowInsetBottom();
            typing = bottom > kit.dp(160);
        }
        insetTop = top;
        insetBottom = bottom;
        keyboard = typing;
        frame.setPadding(left, top, right, 0);
        placeBottom();
    }

    /** Leaves room at the bottom for the system's bar or the keyboard, in the lowest view there is. */
    private void placeBottom() {
        boolean showNav = nav.getChildCount() > 0 && !keyboard;
        nav.setVisibility(showNav ? View.VISIBLE : View.GONE);
        nav.setPadding(kit.dp(8), kit.dp(7), kit.dp(8), kit.dp(7) + insetBottom);
        content.setPadding(0, 0, 0, showNav ? 0 : insetBottom);
        for (View v : hiddenByKeyboard) v.setVisibility(keyboard ? View.GONE : View.VISIBLE);
    }

    // ---- One pass ---------------------------------------------------------------

    private void updateUi() {
        if (isDestroyed() || kit == null) return;
        // Not under a finger. The refresher comes back in a second.
        if (fingerDown && !ownerActed) return;
        MainUi ui = MainUi.of(readUiInputs());
        SharedPreferences prefs = getSharedPreferences(Prefs.PREFS, MODE_PRIVATE);
        if (ui.markSetupCompleted) {
            prefs.edit().putBoolean(Prefs.KEY_SETUP_COMPLETED, true).apply();
            if (page() == Page.HOME && !prefs.getBoolean(KEY_GUIDE_SHOWN, false)) {
                prefs.edit().putBoolean(KEY_GUIDE_SHOWN, true).apply();
                stack.add(Page.GUIDE);
            }
        }
        if (page() == Page.CONNECT && !ui.showFirstRunSetup) {
            int now = ui.st.clientCount;
            if (clientsBefore < 0) clientsBefore = now;
            if (clientsBefore >= 0 && now > clientsBefore) {
                say(R.string.tt_connected_now);
                stack.clear();
                tab = Page.HOME;
            } else if (now >= 0) {
                clientsBefore = now;
            }
        }
        loadLog(ui.st);

        Page page = page();
        String signature = signature(page, ui);
        boolean byOwner = ownerActed;
        ownerActed = false;
        if (page == shownPage && signature.equals(shownSignature)) {
            if (refreshPage != null) refreshPage.run();
            return;
        }
        int scrolled = page == shownPage && scroll != null ? scroll.getScrollY() : 0;
        shownSignature = signature;
        shownPage = page;
        if (!byOwner) changedByItselfAt = SystemClock.uptimeMillis();
        build(page, ui);
        syncBackCallback(!stack.isEmpty() || tab != Page.HOME);
        if (scrolled > 0 && scroll != null) {
            ScrollView s = scroll;
            s.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    s.getViewTreeObserver().removeOnPreDrawListener(this);
                    s.scrollTo(0, scrolled);
                    return true;
                }
            });
        }
    }

    private MainUi.Inputs readUiInputs() {
        MainUi.Inputs in = new MainUi.Inputs();
        // One snapshot for the whole pass, so the screen never mixes two states.
        in.st = BridgeState.get();
        in.tailnetOnly = Prefs.MODE_TAILNET.equals(Prefs.networkMode(this));
        in.paused = Prefs.isPaused(this);

        in.notifOk = notificationsAllowed();
        in.accessOk = PhoneAccessibilityService.instance != null;
        in.accessUnbound = !in.accessOk && Boolean.TRUE.equals(AccessibilityMonitor.configured(this));
        in.listenerOk = NotificationBridgeService.instance != null;
        in.listenerGranted = NotificationBridgeService.isGranted(this);
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        in.batteryOk = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        BridgeService.refreshPowerAndDataState(this);

        in.setupCompletedOnce = getSharedPreferences(Prefs.PREFS, MODE_PRIVATE)
                .getBoolean(Prefs.KEY_SETUP_COMPLETED, false);
        in.activeTab = MainUi.TAB_HOME;
        in.manualSetupStep = -1;
        in.sdk = Build.VERSION.SDK_INT;
        in.elapsedNow = SystemClock.elapsedRealtime();
        in.nowSeconds = System.currentTimeMillis() / 1000L;
        in.pairingCode = Prefs.getPairingCode(this);
        in.guardOn = Prefs.sensitiveGuardEnabled(this);
        in.overlayOn = Prefs.showOverlayEnabled(this);
        in.appVersion = Updater.currentVersion(this);
        in.updateBlocker = "";
        in.updateCheckedTime = "";
        in.browserOn = false;
        in.strings = AndroidStrings.of(this);
        return in;
    }

    private boolean controlHeld(MainUi ui) {
        return ui.st.takeBlocked || TakeControl.blocked(this);
    }

    /** Everything the page shows that can change. The two list pages keep their lists out of it. */
    private String signature(Page page, MainUi ui) {
        BridgeState st = ui.st;
        StringBuilder s = new StringBuilder(page.name());
        s.append('|').append(ui.showFirstRunSetup).append(ui.canSkipSetup).append(ui.paused)
                .append(ui.notifOk).append(ui.accessOk).append(ui.accessUnbound).append(ui.listenerOk)
                .append(ui.listenerGranted).append(ui.batteryOk).append(ui.needRestricted);
        if (page == Page.ROOMS) return s.append(TalkCare.onlyChosen(this)).toString();
        if (page == Page.FRIENDS) {
            return s.append(reading).append(readRefused).append(readAgain).append(readFailed).append(TalkCare.friends(this).rooms.size()).toString();
        }
        if (page == Page.APPS || page == Page.LICENSE) return s.toString();
        s.append('|').append(ui.tsState).append(ui.live).append(ui.tailnetOnly).append(st.tsOnline)
                .append(st.tsKeyExpired).append(st.certProvisioning).append(!st.certError.isEmpty())
                .append(ui.tsRun == null ? "" : ui.tsRun.act + " " + ui.tsRun.url)
                .append('|').append(ui.warningRun == null ? "" : ui.warningRun.act.name())
                .append('|').append(st.clientCount).append(' ').append(st.clientNames)
                .append('|').append(st.ownerSessionCount).append(' ').append(st.passkeyCount)
                .append('|').append(ui.codeText).append(ui.pairingLockText).append(st.mcpUrl)
                .append('|').append(controlHeld(ui)).append(busy).append(ai).append(license)
                .append('|').append(Prefs.tellAgents(this)).append(st.eventAgents)
                .append('|').append(TalkCare.on(this)).append(TalkCare.onlyChosen(this))
                .append(TalkCare.rooms(this).chosenCount())
                .append(' ').append(TalkCare.friends(this).chosenCount())
                .append('|').append(Prefs.keepScreenOn(this))
                .append(LegacyScreenCapture.ready()).append(LegacyScreenCapture.consentPending())
                .append('|').append(revoking);
        for (BridgeState.ConnectedClient c : ui.clientList) s.append('|').append(c.clientId).append(c.clientName);
        if (page == Page.CLIENTS) {
            for (BridgeState.SavedScript t : st.savedScripts) s.append('|').append(t.name).append(t.codeHash);
        }
        if (page == Page.HOME || page == Page.LOG) {
            s.append('|').append(logFailed).append(logShown).append(log == null ? -1 : log.size());
            if (log != null && !log.isEmpty()) {
                ActivityLog.Entry e = log.get(0);
                s.append(' ').append(e.lastAt).append(e.kind).append(e.tool).append(e.count).append(e.result);
            }
        }
        return s.toString();
    }

    // ---- The frame of a screen ----------------------------------------------------

    /** A page's body while it is being put together: the column under the header. */
    private LinearLayout body;

    private void build(Page page, MainUi ui) {
        content.removeAllViews();
        nav.removeAllViews();
        hiddenByKeyboard.clear();
        refreshPage = null;
        scroll = null;
        if (appsAdapter != null) {
            appsAdapter.close();
            appsAdapter = null;
        }
        switch (page) {
            case HOME -> buildHome(ui);
            case LOG -> buildLog();
            case SAFE -> buildSafe(ui);
            case SETTINGS -> buildSettings(ui);
            case CONNECT -> buildConnect(ui);
            case TALK -> buildTalk();
            case ROOMS -> buildRooms();
            case FRIENDS -> buildFriends();
            case APPS -> buildApps();
            case CLIENTS -> buildClients(ui);
            case WATCH -> buildWatch(ui);
            case NETWORK -> buildNetwork(ui);
            case CHECKS -> buildChecks(ui);
            case GUIDE -> buildGuide();
            case ABOUT -> buildAbout();
            case LICENSES -> buildLicenses();
            case LICENSE -> buildLicense();
        }
        if (page.isTab() && !(page == Page.HOME && ui.showFirstRunSetup && !ui.paused)) {
            buildNav(page == Page.HOME && ui.paused);
        }
        placeBottom();
    }

    private void paint(Tone tone) {
        // What shows behind the status bar, and past the ends of a scrolled page.
        frame.setBackgroundColor(tone.main);
        content.setBackgroundColor(tone.back);
        getWindow().setBackgroundDrawable(new ColorDrawable(tone.back));
        darkBarIcons(tone != Tone.INK_ON_INK);
    }

    private void buildNav(boolean onInk) {
        nav.setBackgroundColor(onInk ? 0xFF12304D : Color.WHITE);
        int[] icons = {R.drawable.tt_home, R.drawable.tt_history, R.drawable.tt_shield, R.drawable.tt_gear};
        int[] names = {R.string.tt_nav_home, R.string.tt_nav_log, R.string.tt_nav_safe, R.string.tt_nav_settings};
        Page[] tabs = {Page.HOME, Page.LOG, Page.SAFE, Page.SETTINGS};
        for (int i = 0; i < tabs.length; i++) {
            Page to = tabs[i];
            boolean on = to == tab;
            int color = onInk ? (on ? Color.WHITE : 0xFFA9BCCD) : (on ? INK : MUTE);
            LinearLayout item = kit.column();
            item.setGravity(Gravity.CENTER);
            item.setMinimumHeight(kit.dp(50));
            item.setBackground(kit.touchable(Color.TRANSPARENT, 14));
            item.addView(kit.icon(icons[i], color, 24));
            TextView t = kit.text(getString(names[i]), 12, color, kit.bold);
            item.addView(t, kit.wrap(0));
            ((LinearLayout.LayoutParams) t.getLayoutParams()).topMargin = kit.dp(4);
            item.setSelected(on);
            item.setOnClickListener(v -> {
                if (tab != to || !stack.isEmpty()) go(to);
            });
            Kit.role(item);
            nav.addView(item, Kit.rest());
        }
    }

    /** How far cards stand from the sides: a tablet gets a column in the middle, not wide cards. */
    private int side() {
        return Math.max(kit.dp(16), kit.dp((getResources().getConfiguration().screenWidthDp - 600) / 2f));
    }

    /**
     * The coloured top of a page.
     *
     * @param art a picture that runs out of the right side, or 0
     * @param door a door that stands on the sheet, or 0
     * @param extra what stands under the words, or null
     */
    private View header(Tone tone, CharSequence title, CharSequence sub, int art, int door, View extra) {
        FrameLayout box = new FrameLayout(this);
        box.setBackgroundColor(tone.main);
        if (art != 0) {
            ImageView picture = kit.icon(art, tone.art, 0);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(kit.dp(158), kit.dp(158),
                    Gravity.END | Gravity.CENTER_VERTICAL);
            lp.setMarginEnd(-kit.dp(38));
            picture.setRotation(-10);
            box.addView(picture, lp);
        }
        if (door != 0) {
            ImageView picture = kit.icon(door, 0, 0);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(kit.dp(88), kit.dp(128),
                    Gravity.END | Gravity.BOTTOM);
            lp.setMarginEnd(side() + kit.dp(10));
            lp.bottomMargin = kit.dp(22);
            box.addView(picture, lp);
        }
        LinearLayout words = kit.column();
        words.setPadding(side() + kit.dp(6), kit.dp(14), side() + kit.dp(6), kit.dp(46));
        Page page = page();
        if (!page.isTab()) words.addView(backLink(), kit.wrap(-4));
        TextView t = kit.title(title, 29, INK);
        LinearLayout.LayoutParams tlp = kit.full(page.isTab() ? 10 : 2);
        if (door != 0) tlp.setMarginEnd(kit.dp(62));
        words.addView(t, tlp);
        if (!TextUtils.isEmpty(sub)) {
            LinearLayout.LayoutParams slp = kit.full(9);
            slp.setMarginEnd(kit.dp(door != 0 ? 104 : art != 0 ? 44 : 0));
            words.addView(kit.text(sub, 15, INK, kit.medium), slp);
        }
        if (extra != null) words.addView(extra, kit.full(16));
        box.addView(words);
        return box;
    }

    private View backLink() {
        LinearLayout back = kit.line();
        back.setMinimumHeight(kit.dp(44));
        back.setPadding(0, 0, kit.dp(12), 0);
        back.setBackground(kit.touchable(Color.TRANSPARENT, 12));
        back.addView(kit.icon(R.drawable.tt_back, INK, 20));
        Page to = stack.size() > 1 ? stack.get(stack.size() - 2) : tab;
        String name = getString(nameOf(to));
        back.addView(kit.text(name, 15, INK, kit.bold), kit.wrap(4));
        back.setContentDescription(getString(R.string.tt_back_to, name));
        back.setOnClickListener(v -> goBack());
        Kit.role(back);
        return back;
    }

    private static int nameOf(Page p) {
        return switch (p) {
            case HOME -> R.string.tt_nav_home;
            case LOG -> R.string.tt_nav_log;
            case SAFE -> R.string.tt_nav_safe;
            case TALK -> R.string.tt_talk;
            case ROOMS -> R.string.tt_rooms_title;
            case FRIENDS -> R.string.tt_friends;
            case CLIENTS -> R.string.tt_clients;
            case CONNECT -> R.string.tt_ai;
            case WATCH -> R.string.tt_watch;
            case NETWORK -> R.string.tt_net;
            case CHECKS -> R.string.tt_checks;
            case GUIDE -> R.string.tt_guide;
            case ABOUT -> R.string.tt_about;
            case LICENSES -> R.string.tt_about_licenses;
            default -> R.string.tt_nav_settings;
        };
    }

    private LinearLayout sheetBody(Tone tone) {
        LinearLayout b = kit.column();
        GradientDrawable back = new GradientDrawable();
        back.setColor(tone.back);
        float r = kit.dp(26);
        back.setCornerRadii(new float[] {r, r, r, r, 0, 0, 0, 0});
        b.setBackground(back);
        b.setPadding(side(), kit.dp(18), side(), kit.dp(16));
        return b;
    }

    /** Header and body in one page that scrolls. Leaves {@link #body} for the caller to fill. */
    private void scrolling(Tone tone, View header) {
        paint(tone);
        LinearLayout all = kit.column();
        all.addView(header);
        body = sheetBody(tone);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.topMargin = -kit.dp(26);
        all.addView(body, lp);
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(all);
        content.addView(scroll);
    }

    /** Header, then a body whose list takes the height: for lists that can be long. */
    private void listing(Tone tone, View header) {
        paint(tone);
        LinearLayout all = kit.column();
        all.addView(header);
        // Typing leaves little height; the list needs it more than the title.
        hiddenByKeyboard.add(header);
        body = sheetBody(tone);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lp.topMargin = -kit.dp(26);
        all.addView(body, lp);
        content.addView(all);
    }

    private ListView list() {
        ListView l = new ListView(this);
        l.setDivider(null);
        l.setSelector(new ColorDrawable(Color.TRANSPARENT));
        l.setVerticalScrollBarEnabled(false);
        l.setClipToPadding(false);
        l.setPadding(0, 0, 0, kit.dp(8));
        return l;
    }

    /** The background of one row in a list that looks like one card. */
    private RippleDrawable rowBack(int position, int count) {
        float r = kit.dp(22);
        float top = position == 0 ? r : 0;
        float end = position == count - 1 ? r : 0;
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.WHITE);
        g.setCornerRadii(new float[] {top, top, top, top, end, end, end, end});
        return new RippleDrawable(ColorStateList.valueOf(0x140B2239), g, g);
    }

    private void add(View... views) {
        for (View v : views) {
            if (v != null) body.addView(v);
        }
    }

    // ---- Permissions and the internet, as rows ----------------------------------------

    private static final class Need {
        final int icon;
        final int title;
        final boolean ok;
        /** What is wrong, or 0. */
        final int problem;
        final Runnable fix;

        Need(int icon, int title, boolean ok, int problem, Runnable fix) {
            this.icon = icon;
            this.title = title;
            this.ok = ok;
            this.problem = problem;
            this.fix = fix;
        }
    }

    private List<Need> permissions(MainUi ui) {
        List<Need> all = new ArrayList<>();
        all.add(new Need(R.drawable.tt_bell, R.string.tt_perm_listener, ui.listenerOk,
                ui.listenerGranted ? R.string.tt_perm_reconnect : R.string.tt_perm_off,
                () -> guide(R.string.tt_perm_listener, R.string.tt_perm_listener_how, ui.listenerGranted,
                        PermissionPage.notifications(this), Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS,
                        () -> NotificationBridgeService.instance != null)));
        all.add(new Need(R.drawable.tt_access, R.string.tt_perm_access, ui.accessOk,
                ui.accessUnbound ? R.string.tt_perm_reconnect : R.string.tt_perm_off,
                () -> guide(R.string.tt_perm_access, PermissionPage.hasOwnAccessPage(this)
                                ? R.string.tt_perm_access_how : R.string.tt_perm_access_how_list, ui.accessUnbound,
                        PermissionPage.accessibility(this), Settings.ACTION_ACCESSIBILITY_SETTINGS,
                        () -> PhoneAccessibilityService.instance != null)));
        all.add(new Need(R.drawable.tt_battery, R.string.tt_perm_battery, ui.batteryOk, R.string.tt_perm_off,
                () -> open(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri()),
                        new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))));
        all.add(new Need(R.drawable.tt_phone, R.string.tt_perm_notify, ui.notifOk, R.string.tt_perm_off,
                this::requestNotifications));
        return all;
    }

    /** The internet connection as something to put right, or fine, or on its way (problem set, no fix). */
    private Need internet(MainUi ui) {
        if (ui.tsState == MainUi.DONE) {
            boolean ok = ui.st.tsOnline;
            return new Need(R.drawable.tt_globe, R.string.tt_net, ok, ok ? 0 : R.string.tt_net_reconnect, null);
        }
        if (ui.tsState == MainUi.WAITING) {
            int words = !ui.st.certProvisioning ? R.string.tt_net_wait
                    : ui.st.certError.isEmpty() ? R.string.tt_net_cert : R.string.tt_net_cert_slow;
            return new Need(R.drawable.tt_globe, R.string.tt_net, false, words, null);
        }
        MainUi.Action run = ui.tsRun;
        if (run.act == MainUi.Act.OPEN_SETTINGS) {
            return new Need(R.drawable.tt_globe, R.string.tt_net, false, R.string.tt_net_failed, this::askReset);
        }
        Runnable fix = run.act == MainUi.Act.OPEN_TAILSCALE ? () -> openTailscale(run.url)
                : () -> open(new Intent(Intent.ACTION_VIEW, Uri.parse(run.url)), null);
        boolean login = run.act == MainUi.Act.OPEN_TAILSCALE && run.url.equals(ui.st.authUrl);
        int words = !login ? R.string.tt_net_allow
                : ui.st.tsKeyExpired ? R.string.tt_net_expired : R.string.tt_net_login;
        return new Need(R.drawable.tt_globe, R.string.tt_net, false, words, fix);
    }

    private static int fixWords(Need n) {
        if (n.problem == R.string.tt_net_failed) return R.string.tt_net_failed_go;
        if (n.problem == R.string.tt_net_allow) return R.string.tt_net_allow_go;
        if (n.problem == R.string.tt_net_login || n.problem == R.string.tt_net_expired) return R.string.tt_net_login_go;
        return R.string.tt_perm_go;
    }

    private View needRow(Tone tone, Need n, boolean hot) {
        if (n.ok) return kit.row(tone, n.icon, getString(n.title), "", kit.check(), null);
        View end = n.fix == null ? kit.spinner(INK, 22) : kit.chip(R.string.tt_turn_on, tone, n.fix);
        if (n.title == R.string.tt_net && n.fix != null) end = kit.chip(R.string.tt_open, tone, n.fix);
        return hot ? kit.hotRow(n.icon, getString(n.title), getString(n.problem), end, null)
                : kit.row(tone, n.icon, getString(n.title), getString(n.problem), end, null);
    }

    private View restrictedHint(Tone tone) {
        return kit.card(kit.row(tone, R.drawable.tt_info, getString(R.string.tt_perm_blocked),
                getString(R.string.tt_perm_blocked_sub), kit.next(),
                () -> open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri()), null)));
    }

    // ---- Home ---------------------------------------------------------------------------

    private void buildHome(MainUi ui) {
        if (ui.paused) {
            buildPaused();
            return;
        }
        if (ui.showFirstRunSetup) {
            buildSetup(ui);
            return;
        }
        List<Need> all = permissions(ui);
        Need net = internet(ui);
        List<Need> broken = new ArrayList<>();
        for (Need n : all) {
            if (!n.ok) broken.add(n);
        }
        if (ui.tsState == MainUi.TODO) broken.add(net);
        if (!broken.isEmpty()) {
            all.add(net);
            buildProblem(ui, all, broken);
            return;
        }

        int clients = ui.st.clientCount;
        CharSequence title;
        CharSequence sub;
        if (!ui.live) {
            title = getString(R.string.tt_home_wait);
            sub = getString(net.problem);
        } else if (!ui.st.tsOnline) {
            title = getString(R.string.tt_home_reconnect);
            sub = getString(R.string.tt_net_reconnect_sub);
        } else if (clients == 0) {
            title = getString(R.string.tt_home_none);
            sub = getString(R.string.tt_home_none_sub);
        } else {
            title = getString(R.string.tt_home_ready);
            sub = clients < 0 ? getString(R.string.tt_home_checking)
                    : getString(R.string.tt_home_with, names(ui));
        }
        LinearLayout pause = kit.line();
        pause.setBackground(kit.touchable(Color.WHITE, 15));
        pause.setPadding(kit.dp(15), 0, kit.dp(17), 0);
        pause.setMinimumHeight(kit.dp(48));
        pause.addView(kit.icon(R.drawable.tt_pause, INK, 20));
        pause.addView(kit.text(getString(R.string.tt_pause), 15.5f, INK, kit.bold), kit.wrap(8));
        pause.setOnClickListener(v -> setPaused(true));
        Kit.role(pause);
        LinearLayout holder = kit.line();
        holder.addView(pause);
        scrolling(Tone.SKY, header(Tone.SKY, title, sub, 0, R.drawable.door_open, holder));

        if (controlHeld(ui)) {
            add(kit.card(kit.hotRow(R.drawable.tt_phone, getString(R.string.tt_control_held),
                    getString(R.string.tt_control_held_sub),
                    kit.chip(R.string.tt_control_end, Tone.SKY, busy ? null : this::releaseTakeControl), null)));
        }
        if (ui.warningRun != null && ui.warningRun.act == MainUi.Act.DISMISS_KILL_NOTICE) {
            add(kit.card(kit.row(Tone.LEMON, R.drawable.tt_warn, getString(R.string.tt_notice_killed),
                    getString(R.string.tt_notice_killed_sub), kit.chip(R.string.tt_ok, Tone.LEMON, () -> {
                        BridgeService.dismissBackgroundKillNotice(this);
                        redraw();
                    }), null)));
        } else if (ui.warningRun != null && ui.warningRun.act == MainUi.Act.OPEN_WEB) {
            String url = ui.warningRun.url;
            add(kit.card(kit.row(Tone.LEMON, R.drawable.tt_warn, getString(R.string.tt_notice_expiry),
                    getString(R.string.tt_notice_expiry_sub), kit.chip(R.string.tt_open, Tone.LEMON,
                            () -> open(new Intent(Intent.ACTION_VIEW, Uri.parse(url)), null)), null)));
        }

        add(kit.groupTitle(R.string.tt_home_just_now));
        List<ActivityLog.Entry> recent = log == null ? Collections.emptyList()
                : log.subList(0, Math.min(3, log.size()));
        LinearLayout card = kit.card();
        // Keeps what agents did out of what remote clients read; see isOwnerOnlyNode.
        card.setId(R.id.activity_log);
        for (ActivityLog.Entry e : recent) card.addView(logRow(Tone.SKY, e, false));
        if (recent.isEmpty()) {
            card.addView(kit.row(Tone.SKY, R.drawable.tt_chat, getString(R.string.tt_home_nothing),
                    getString(R.string.tt_home_nothing_sub), null, null));
        }
        add(card, kit.spring());
        add(kit.lemon(clients > 0 ? R.string.tt_connect_more : R.string.tt_connect_first,
                R.drawable.tt_plug, () -> go(Page.CONNECT)));
    }

    private String names(MainUi ui) {
        List<BridgeState.ConnectedClient> list = ui.clientList;
        if (list.isEmpty()) {
            return ui.st.clientNames.isEmpty() ? getString(R.string.tt_clients_n, ui.st.clientCount) : ui.st.clientNames;
        }
        String first = friendly(list.get(0).clientName);
        if (list.size() == 1) return first;
        if (list.size() == 2) return first + ", " + friendly(list.get(1).clientName);
        return getString(R.string.tt_and_more, first, list.size() - 1);
    }

    /** Only a name that is nothing but the product's is written the Korean way: a client picks its own name. */
    private String friendly(String name) {
        switch (name.trim().toLowerCase(Locale.ROOT)) {
            case "muse":
            case "meta muse":
                return getString(R.string.tt_ai_muse);
            case "pickle":
                return getString(R.string.tt_ai_pickle);
            case "dots":
                return getString(R.string.tt_ai_dots);
            default:
                return name;
        }
    }

    private void buildPaused() {
        paint(Tone.INK_ON_INK);
        LinearLayout all = kit.column();
        all.setGravity(Gravity.CENTER_HORIZONTAL);
        all.setPadding(side(), kit.dp(40), side(), kit.dp(16));
        View above = new View(this);
        all.addView(above, new LinearLayout.LayoutParams(1, 0, 1f));
        all.addView(kit.icon(R.drawable.door_shut, 0, 0), new LinearLayout.LayoutParams(kit.dp(112), kit.dp(163)));
        TextView title = kit.title(getString(R.string.tt_paused), 28, Color.WHITE);
        title.setGravity(Gravity.CENTER);
        all.addView(title, kit.full(30));
        TextView sub = kit.text(getString(R.string.tt_paused_sub), 15.5f, 0xFFC4D2DF, kit.medium);
        sub.setGravity(Gravity.CENTER);
        all.addView(sub, kit.full(12));
        all.addView(new View(this), new LinearLayout.LayoutParams(1, kit.dp(24), 1.4f));
        all.addView(kit.lemon(R.string.tt_resume, R.drawable.tt_play, () -> setPaused(false)));
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(all);
        content.addView(scroll);
    }

    private void buildSetup(MainUi ui) {
        List<Need> all = permissions(ui);
        Need net = internet(ui);
        Need first = null;
        for (Need n : all) {
            if (!n.ok && first == null) first = n;
        }
        boolean waiting = first == null && net.fix == null;
        int title = first != null ? R.string.tt_setup_title_perms
                : waiting ? R.string.tt_setup_title_wait : R.string.tt_setup_title_login;
        int sub = first != null ? R.string.tt_setup_desc_perms
                : waiting ? R.string.tt_setup_desc_wait : R.string.tt_setup_desc_login;
        scrolling(Tone.SKY, header(Tone.SKY, getString(title), getString(sub), 0, R.drawable.door_open, null));
        LinearLayout perms = kit.card();
        for (Need n : all) perms.addView(needRow(Tone.SKY, n, n == first));
        add(perms);
        if (ui.needRestricted) add(restrictedHint(Tone.SKY));

        View netEnd = net.ok ? kit.check() : net.fix == null ? kit.spinner(INK, 22)
                : first == null ? kit.pill(R.string.tt_now, INK, Color.WHITE) : waitWord();
        String netTitle = getString(net.title);
        String netSub = net.ok ? "" : getString(net.problem);
        LinearLayout netRow = first == null && !net.ok ? kit.hotRow(net.icon, netTitle, netSub, netEnd, net.fix)
                : kit.row(Tone.SKY, net.icon, netTitle, netSub, netEnd, net.fix);
        add(kit.card(netRow, kit.row(Tone.SKY, R.drawable.tt_plug, getString(R.string.tt_ai),
                getString(R.string.tt_ai_sub), waitWord(), null)));
        if (ui.canSkipSetup) {
            add(kit.link(R.string.tt_setup_skip, INK, () -> {
                getSharedPreferences(Prefs.PREFS, MODE_PRIVATE).edit()
                        .putBoolean(Prefs.KEY_SETUP_COMPLETED, true).apply();
                redraw();
            }));
        }
        add(kit.spring());
        Need now = first != null ? first : net;
        if (now.fix != null) add(kit.dark(fixWords(now), 0, now.fix));
        else add(kit.dark(R.string.tt_net_wait, 0, null));
    }

    private TextView waitWord() {
        return kit.text(getString(R.string.tt_next), 13.5f, MUTE, kit.medium);
    }

    private void buildProblem(MainUi ui, List<Need> all, List<Need> broken) {
        CharSequence title = broken.size() == 1 ? getString(R.string.tt_problem_one)
                : getString(R.string.tt_problem_many, broken.size());
        scrolling(Tone.CORAL, header(Tone.CORAL, title, getString(R.string.tt_problem_sub), R.drawable.tt_warn, 0, null));
        LinearLayout bad = kit.card();
        LinearLayout good = kit.card();
        for (Need n : all) {
            if (broken.contains(n)) bad.addView(needRow(Tone.CORAL, n, true));
            else good.addView(needRow(Tone.CORAL, n, false));
        }
        add(bad);
        if (ui.needRestricted) add(restrictedHint(Tone.CORAL));
        if (good.getChildCount() > 0) add(good);
        add(kit.spring(), kit.dark(fixWords(broken.get(0)), 0, broken.get(0).fix));
    }

    // ---- Connecting an agent ---------------------------------------------------------------

    private void buildConnect(MainUi ui) {
        boolean ready = ui.live && ui.hasUrl && !ui.paused;
        FlowRow chips = new FlowRow(this, kit.dp(8));
        for (Ai a : Ai.values()) {
            boolean on = a == ai;
            TextView chip = kit.text(getString(a.name), 15, on ? Color.WHITE : INK, kit.bold);
            chip.setBackground(kit.touchable(on ? INK : 0xBFFFFFFF, 99));
            chip.setGravity(Gravity.CENTER);
            chip.setMinHeight(kit.dp(44));
            chip.setPadding(kit.dp(17), 0, kit.dp(17), 0);
            chip.setSelected(on);
            chip.setOnClickListener(v -> {
                ai = a;
                redraw();
            });
            Kit.role(chip);
            chips.addView(chip);
        }
        scrolling(Tone.SKY, header(Tone.SKY, getString(R.string.tt_connect_title), "", R.drawable.tt_plug, 0, chips));
        if (!ready) {
            add(kit.card(kit.hotRow(R.drawable.tt_globe, getString(R.string.tt_connect_not_ready),
                    getString(R.string.tt_connect_not_ready_sub), null, null)));
            return;
        }
        if (ai == null) {
            add(kit.card(kit.hotRow(R.drawable.tt_plug, getString(R.string.tt_connect_pick),
                    getString(R.string.tt_connect_pick_sub), null, null)));
            return;
        }
        if (ai.byAddress()) {
            LinearLayout steps = kit.card();
            if (ai == Ai.CHATGPT) {
                steps.addView(kit.row(Tone.SKY, R.drawable.tt_globe, getString(R.string.tt_step_web_chatgpt),
                        getString(R.string.tt_step_web_chatgpt_sub), null, null));
            }
            steps.addView(kit.row(Tone.SKY, R.drawable.tt_copy, getString(ai.step), getString(ai.sub), null, null));
            steps.addView(kit.row(Tone.SKY, R.drawable.tt_lock, getString(R.string.tt_step_open),
                    getString(R.string.tt_step_code), null, null));
            if (ai == Ai.CHATGPT) {
                steps.addView(kit.row(Tone.SKY, R.drawable.tt_bell, getString(R.string.tt_step_tell),
                        getString(R.string.tt_step_tell_chatgpt), null, null));
            }
            add(steps);
        } else {
            View send = kit.row(Tone.SKY, R.drawable.tt_copy, getString(R.string.tt_step_prompt),
                    getString(ai.step), null, null);
            // Muse's form does not go on without a Client ID; tsfunnel knows this one (builtinClients).
            // Duet cannot reach this phone itself, so it hands over a link that fills in its form.
            boolean duet = ai == Ai.DUET;
            LinearLayout steps = duet || ai == Ai.MUSE
                    ? kit.card(send, kit.row(Tone.SKY, R.drawable.tt_plug,
                                    getString(duet ? R.string.tt_step_duet : R.string.tt_step_muse),
                                    getString(duet ? R.string.tt_step_duet_sub : R.string.tt_step_muse_sub), null, null),
                            kit.row(Tone.SKY, R.drawable.tt_lock, getString(R.string.tt_step_open),
                                    getString(R.string.tt_step_code), null, null))
                    : kit.card(send, kit.row(Tone.SKY, R.drawable.tt_lock, getString(R.string.tt_step_link),
                                    getString(R.string.tt_step_code), null, null),
                            kit.row(Tone.SKY, R.drawable.tt_chat, getString(R.string.tt_step_done),
                                    getString(R.string.tt_step_done_sub), null, null));
            if (ai == Ai.DOTS) {
                steps.addView(kit.row(Tone.SKY, R.drawable.tt_bell, getString(R.string.tt_step_tell),
                        getString(R.string.tt_step_tell_dots), null, null));
            }
            add(steps);
        }
        if (ui.pairingLockText != null) {
            add(lockedCard());
            return;
        }
        add(codeBox(ui));
        add(privateNote());
        String url = ui.st.mcpUrl;
        add(kit.spring());
        if (ai.byAddress()) {
            add(kit.dark(R.string.tt_copy_url, R.drawable.tt_copy, () -> copy(url)));
        } else {
            String name = getString(ai.name);
            String words = getString(ai.sub, url, ai == Ai.DUET ? duetLink(url)
                    : ai.name().toLowerCase(java.util.Locale.ROOT), name);
            add(kit.button(getString(R.string.tt_copy_prompt, name), R.drawable.tt_copy, INK, Color.WHITE,
                    () -> copy(words)));
        }
    }

    /**
     * This phone's page that leads to Claude's "Add custom connector" form, filled in (tsfunnel's
     * claude_add.go). Duet's app cuts the end off Claude's own link. No Client ID: Claude registers itself.
     */
    private static String duetLink(String url) {
        return url.substring(0, url.length() - "/mcp".length()) + "/duet";
    }

    private View codeBox(MainUi ui) {
        LinearLayout code = kit.column();
        code.setBackground(kit.shape(Tone.SKY.main, 22));
        code.setPadding(kit.dp(14), kit.dp(16), kit.dp(14), kit.dp(6));
        TextView label = kit.text(getString(R.string.tt_code), 14.5f, INK, kit.bold);
        label.setGravity(Gravity.CENTER);
        code.addView(label, kit.full(0));
        code.addView(kit.new CodeView(ui.codeText), kit.full(12));
        code.addView(kit.link(R.string.tt_code_new, INK, () -> {
            Prefs.rotatePairingCode(this);
            redraw();
        }), kit.full(4));
        return code;
    }

    private View privateNote() {
        TextView keep = kit.text(getString(R.string.tt_code_private), 13.5f, MUTE, kit.medium);
        keep.setGravity(Gravity.CENTER);
        keep.setPadding(kit.dp(8), kit.dp(12), kit.dp(8), kit.dp(12));
        return keep;
    }

    private View lockedCard() {
        return kit.card(kit.row(Tone.CORAL, R.drawable.tt_warn, getString(R.string.tt_code_locked),
                getString(R.string.tt_code_locked_sub),
                kit.chip(R.string.tt_code_unlock, Tone.CORAL, busy ? null : this::unlockPairing), null));
    }

    /**
     * How to see and use this phone's screen from the owner's other phone: the
     * page tsfunnel serves at /take. For apps that sign in on one phone only.
     */
    private void buildWatch(MainUi ui) {
        scrolling(Tone.SKY, header(Tone.SKY, getString(R.string.tt_watch_title), getString(R.string.tt_watch_sub),
                R.drawable.tt_phone, 0, null));
        String url = ui.st.mcpUrl;
        if (!ui.live || !ui.hasUrl || ui.paused || !url.endsWith("/mcp")) {
            add(kit.card(kit.hotRow(R.drawable.tt_globe, getString(R.string.tt_connect_not_ready),
                    getString(R.string.tt_connect_not_ready_sub), null, null)));
            return;
        }
        add(kit.card(
                kit.row(Tone.SKY, R.drawable.tt_copy, getString(R.string.tt_watch_1), getString(R.string.tt_watch_1_sub),
                        null, null),
                kit.row(Tone.SKY, R.drawable.tt_lock, getString(R.string.tt_watch_2), getString(R.string.tt_watch_2_sub),
                        null, null),
                kit.row(Tone.SKY, R.drawable.tt_phone, getString(R.string.tt_watch_3), getString(R.string.tt_watch_3_sub),
                        null, null)));
        if (ui.pairingLockText != null) {
            add(lockedCard());
            return;
        }
        add(codeBox(ui), privateNote(), kit.spring());
        String page = url.substring(0, url.length() - "/mcp".length()) + "/take";
        add(kit.dark(R.string.tt_copy_url, R.drawable.tt_copy, () -> copy(page)));
    }

    /** Chips side by side, and in the next line when there is no room. */
    private static final class FlowRow extends ViewGroup {
        private final int gap;

        FlowRow(Context ctx, int gap) {
            super(ctx);
            this.gap = gap;
        }

        private int place(int width, boolean set) {
            int x = 0, y = 0, line = 0;
            boolean mirrored = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            for (int i = 0; i < getChildCount(); i++) {
                View c = getChildAt(i);
                int w = c.getMeasuredWidth(), h = c.getMeasuredHeight();
                if (x > 0 && x + w > width) {
                    x = 0;
                    y += line + gap;
                    line = 0;
                }
                if (set) {
                    int left = mirrored ? width - x - w : x;
                    c.layout(left, y, left + w, y + h);
                }
                x += w + gap;
                line = Math.max(line, h);
            }
            return y + line;
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            for (int i = 0; i < getChildCount(); i++) {
                getChildAt(i).measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            }
            setMeasuredDimension(width, place(width, false));
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            place(r - l, true);
        }
    }

    // ---- The log ------------------------------------------------------------------------------

    /** Reads the log again when an agent did something since. */
    private void loadLog(BridgeState st) {
        Page page = page();
        if (page != Page.HOME && page != Page.LOG || logLoading || !st.serviceRunning) return;
        if (logAt == st.activityLastAt) return;
        logAt = st.activityLastAt;
        logLoading = true;
        new Thread(() -> {
            List<ActivityLog.Entry> entries = null;
            try {
                entries = ControlClient.activity();
            } catch (Exception e) {
                // Told apart from an empty log below.
            }
            List<ActivityLog.Entry> loaded = entries;
            runOnUiThread(() -> {
                logLoading = false;
                logFailed = loaded == null;
                if (loaded != null) log = loaded;
                updateUi();
            });
        }, "droidpod-activity").start();
    }

    private static int iconOf(ActivityLog.Entry e) {
        if (e.isProblem()) return R.drawable.tt_warn;
        if (!e.isCall()) {
            return switch (e.kind) {
                case "paired", "paired_read", "client_revoked", "all_revoked" -> R.drawable.tt_plug;
                case "paused" -> R.drawable.tt_pause;
                case "resumed" -> R.drawable.tt_play;
                case "pairing_unlocked" -> R.drawable.tt_lock;
                default -> R.drawable.tt_info;
            };
        }
        if (e.tool.contains("reply")) return R.drawable.tt_reply;
        if (e.tool.contains("notif")) return R.drawable.tt_bell;
        if (e.tool.contains("file") || e.tool.contains("clipboard")) return R.drawable.tt_copy;
        return R.drawable.tt_phone;
    }

    private View logRow(Tone tone, ActivityLog.Entry e, boolean mark) {
        boolean bad = e.isProblem();
        String when = clock(e.lastAt);
        String who = e.clientName.isEmpty() ? when : friendly(e.clientName) + ", " + when;
        String result = bad ? ActivityLog.resultText(this, e.result) : "";
        return kit.row(bad ? Tone.LEMON : tone, iconOf(e), ActivityLog.title(this, e),
                result.isEmpty() ? who : who + ", " + result, mark && !bad ? kit.check() : null, null);
    }

    private void buildLog() {
        scrolling(Tone.LILAC, header(Tone.LILAC, getString(R.string.tt_nav_log), getString(R.string.tt_log_sub),
                R.drawable.tt_history, 0, null));
        LinearLayout all = kit.column();
        all.setId(R.id.activity_log);
        body.addView(all, kit.full(0));
        if (log == null || log.isEmpty()) {
            int words = log != null ? R.string.tt_log_empty
                    : logFailed ? R.string.tt_log_failed : R.string.tt_log_loading;
            all.addView(kit.card(kit.row(Tone.LILAC, R.drawable.tt_history, getString(words), "", null, null)));
        } else {
            String day = null;
            LinearLayout card = null;
            for (ActivityLog.Entry e : log.subList(0, Math.min(logShown, log.size()))) {
                String of = dayOf(e.lastAt);
                if (!of.equals(day)) {
                    day = of;
                    TextView t = kit.groupTitle(R.string.tt_log_today);
                    t.setText(of);
                    all.addView(t);
                    card = kit.card();
                    all.addView(card);
                }
                card.addView(logRow(Tone.LILAC, e, true));
            }
        }
        TextView note = kit.text(getString(R.string.tt_log_note), 13.5f, MUTE, kit.medium);
        note.setGravity(Gravity.CENTER);
        note.setPadding(kit.dp(8), kit.dp(10), kit.dp(8), kit.dp(10));
        if (log != null && log.size() > logShown) {
            add(kit.link(R.string.tt_log_more, INK, () -> {
                logShown += LOG_STEP;
                redraw();
            }));
        }
        add(kit.spring(), note);
        if (log != null && !log.isEmpty()) {
            add(kit.link(R.string.tt_log_clear, RED, () -> ask(0, R.string.tt_log_clear_ask,
                    getString(R.string.tt_log_clear_text), R.string.tt_log_clear, this::clearActivity)));
        }
    }

    private void clearActivity() {
        new Thread(() -> {
            int message;
            try {
                ControlClient.clearActivity();
                message = R.string.toast_activity_cleared;
            } catch (Exception e) {
                message = R.string.toast_activity_clear_failed;
            }
            int toast = message;
            runOnUiThread(() -> {
                Toast.makeText(getApplicationContext(), toast, Toast.LENGTH_LONG).show();
                logAt = -1;
                updateUi();
            });
        }, "droidpod-activity-clear").start();
    }

    private static String clock(long ms) {
        return format("a h:mm", ms);
    }

    private static String format(String pattern, long ms) {
        return new SimpleDateFormat(pattern, Locale.KOREAN).format(new Date(ms));
    }

    /** "오늘", "어제", or the date. */
    private String dayOf(long ms) {
        long now = System.currentTimeMillis();
        String key = format("yyyyMMdd", ms);
        if (key.equals(format("yyyyMMdd", now))) return getString(R.string.tt_log_today);
        java.util.Calendar before = java.util.Calendar.getInstance();
        before.add(java.util.Calendar.DAY_OF_MONTH, -1);
        if (key.equals(format("yyyyMMdd", before.getTimeInMillis()))) return getString(R.string.tt_log_yesterday);
        return format("M월 d일", ms);
    }

    // ---- What agents may do ----------------------------------------------------------------------

    private void buildSafe(MainUi ui) {
        scrolling(Tone.MINT, header(Tone.MINT, getString(R.string.tt_safe_title), "", R.drawable.tt_shield, 0, null));
        LinearLayout top = kit.line();
        top.setMinimumHeight(kit.dp(44));
        top.addView(kit.text(getString(R.string.tt_safe_all), 17.5f, Color.WHITE, kit.bold), Kit.rest());
        promises(top, R.string.tt_safe_1, R.string.tt_safe_2, R.string.tt_safe_3);
        int clients = ui.st.clientCount;
        String clientsSub = clients < 0 ? getString(R.string.tt_home_checking)
                : clients == 0 ? getString(R.string.tt_clients_zero) : names(ui);
        add(kit.card(
                kit.row(Tone.MINT, R.drawable.tt_lock, getString(R.string.tt_apps), getString(R.string.tt_apps_sub),
                        kit.next(), () -> go(Page.APPS)),
                kit.row(Tone.MINT, R.drawable.tt_plug, getString(R.string.tt_clients), clientsSub, kit.next(),
                        () -> go(Page.CLIENTS)),
                kit.row(Tone.MINT, R.drawable.tt_chat, getString(R.string.tt_talk),
                        getString(TalkCare.on(this) ? R.string.tt_talk_sub : R.string.tt_talk_off), kit.next(),
                        () -> go(Page.TALK)),
                kit.switchRow(Tone.MINT, R.drawable.tt_bell, getString(R.string.tt_tell), toldNow(ui.st),
                        Prefs.tellAgents(this), on -> {
                            Prefs.setTellAgents(this, on);
                            redrawSoon();
                        })));
    }

    /** Whom a new message is reported to, in a line. */
    private String toldNow(BridgeState st) {
        if (!Prefs.tellAgents(this)) return getString(R.string.tt_tell_off);
        if (st.eventAgents.isEmpty()) return getString(R.string.tt_tell_none);
        StringBuilder names = new StringBuilder();
        for (String name : st.eventAgents) names.append(names.length() == 0 ? "" : ", ").append(friendly(name));
        return getString(R.string.tt_tell_to, names);
    }

    /** A dark card: a line, and what it stands for. */
    private void promises(LinearLayout top, int... lines) {
        LinearLayout box = kit.column();
        box.setBackground(kit.shape(INK, 22));
        box.setPadding(kit.dp(18), kit.dp(10), kit.dp(16), kit.dp(18));
        box.addView(top);
        for (int line : lines) {
            box.addView(kit.text(getString(line), 14.5f, 0xFFD5E0EA, kit.medium), kit.full(7));
        }
        LinearLayout.LayoutParams lp = kit.full(0);
        lp.bottomMargin = kit.dp(10);
        body.addView(box, lp);
    }

    // ---- KakaoTalk -----------------------------------------------------------------------------

    private void buildTalk() {
        scrolling(Tone.MINT, header(Tone.MINT, getString(R.string.tt_talk), getString(R.string.tt_talk_desc),
                R.drawable.tt_chat, 0, null));
        boolean care = TalkCare.on(this);
        LinearLayout top = kit.line();
        TextView name = kit.text(getString(R.string.tt_care), 17.5f, Color.WHITE, kit.bold);
        top.addView(name, Kit.rest());
        Switch s = kit.toggle(care, true);
        s.setContentDescription(getString(R.string.tt_care));
        s.setOnCheckedChangeListener((v, on) -> {
            if (on) {
                TalkCare.set(this, true);
                redrawSoon();
            } else if (TalkCare.on(this)) {
                // Off only after the question; until then nothing has changed.
                v.setChecked(true);
                ask(0, R.string.tt_care_off_ask, getString(R.string.tt_care_off_text), R.string.tt_care_off_go, () -> {
                    TalkCare.set(this, false);
                    redraw();
                });
            }
        });
        top.addView(s);
        promises(top, R.string.tt_care_1, R.string.tt_care_2, R.string.tt_care_3);

        String rooms = !care ? getString(R.string.tt_rooms_need_care)
                : !TalkCare.onlyChosen(this) ? getString(R.string.tt_rooms_all)
                : getString(R.string.tt_rooms_count, TalkCare.rooms(this).chosenCount());
        LinearLayout roomsRow = kit.row(Tone.MINT, R.drawable.tt_chat, getString(R.string.tt_rooms), rooms,
                care ? kit.next() : null, care ? () -> go(Page.ROOMS) : null);
        if (!care) roomsRow.setAlpha(0.6f);
        int friends = TalkCare.friends(this).chosenCount();
        add(kit.card(roomsRow,
                kit.row(Tone.MINT, R.drawable.tt_send, getString(R.string.tt_friends), friends == 0
                        ? getString(R.string.tt_friends_none) : getString(R.string.tt_friends_count, friends),
                        kit.next(), () -> go(Page.FRIENDS))));
    }

    // ---- Rooms ---------------------------------------------------------------------------------------

    private void buildRooms() {
        boolean only = TalkCare.onlyChosen(this);
        LinearLayout which = kit.segments(new int[] {R.string.tt_rooms_all, R.string.tt_rooms_only}, only ? 1 : 0, i -> {
            TalkCare.setOnlyChosen(this, i == 1);
            redraw();
        });
        listing(Tone.MINT, header(Tone.MINT, getString(R.string.tt_rooms_title),
                getString(only ? R.string.tt_rooms_desc : R.string.tt_rooms_desc_all), R.drawable.tt_chat, 0, which));
        // The names of the owner's rooms are nobody else's business; see isOwnerOnlyNode.
        body.setId(R.id.activity_log);
        if (!only) {
            add(kit.card(kit.row(Tone.MINT, R.drawable.tt_check, getString(R.string.tt_rooms_all),
                    getString(R.string.tt_rooms_desc_all), null, null)));
            return;
        }
        pickList(false, R.string.tt_rooms_find, () -> TalkCare.rooms(this), (ids, on) -> TalkCare.choose(this, ids, on),
                R.string.tt_rooms_not_found, R.string.tt_rooms_empty, R.string.tt_rooms_empty_sub);
    }

    // ---- Friends an agent may write to first ---------------------------------------------------

    /** The contacts or KakaoTalk's friend list are being read. */
    private boolean reading;
    private String readFailed = "";
    private boolean readRefused;
    /** The two ways to read are shown again, although there is a list already. */
    private boolean readAgain;

    private void buildFriends() {
        // The owner's own chat is always there; it needs no reading.
        if (TalkCare.friends(this).rooms.isEmpty()) TalkCare.addFriends(this, Collections.emptyList());
        boolean known = TalkCare.friends(this).rooms.size() > 1;
        listing(Tone.MINT, header(Tone.MINT, getString(R.string.tt_friends), getString(R.string.tt_friends_desc),
                R.drawable.tt_send, 0, null));
        // Whom the owner knows is nobody else's business either.
        body.setId(R.id.activity_log);
        if (!readFailed.isEmpty()) {
            add(kit.card(kit.row(Tone.LEMON, R.drawable.tt_warn, readFailed, "", null, null)));
        }
        if (readRefused) {
            add(kit.card(kit.row(Tone.LEMON, R.drawable.tt_warn, getString(R.string.tt_friends_refused),
                    getString(R.string.tt_friends_refused_sub), kit.next(),
                    () -> open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri()), null))));
        }
        if (reading) {
            LinearLayout.LayoutParams lp = kit.full(0);
            lp.bottomMargin = kit.dp(12);
            body.addView(kit.dark(R.string.tt_friends_reading, 0, null), lp);
        } else if (!known || readAgain) {
            add(kit.card(
                    kit.row(Tone.LEMON, R.drawable.tt_phone, getString(R.string.tt_friends_quick),
                            getString(R.string.tt_friends_quick_sub), kit.next(), this::askContacts),
                    kit.row(Tone.MINT, R.drawable.tt_chat, getString(R.string.tt_friends_exact),
                            getString(R.string.tt_friends_exact_sub), kit.next(), this::readKakao)));
        } else {
            LinearLayout.LayoutParams lp = kit.full(0);
            lp.bottomMargin = kit.dp(12);
            body.addView(kit.link(R.string.tt_friends_again, INK, () -> {
                readAgain = true;
                redraw();
            }), lp);
        }
        // Writing first and reading the answer are two permissions; only here does one look like both.
        if (known && !readAgain && TalkCare.onlyChosen(this)) {
            add(kit.card(kit.row(Tone.LEMON, R.drawable.tt_chat, getString(R.string.tt_friends_answers),
                    getString(R.string.tt_friends_answers_sub), kit.next(), () -> go(Page.ROOMS))));
        }
        pickList(true, R.string.tt_friends_find, () -> TalkCare.friends(this),
                (ids, on) -> TalkCare.chooseFriends(this, ids, on), R.string.tt_friends_not_found,
                R.string.tt_friends_not_found, R.string.tt_friends_not_found);
    }

    private void askContacts() {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) readContacts();
        else requestPermissions(new String[] {Manifest.permission.READ_CONTACTS}, REQ_CONTACTS);
    }

    private boolean startReading() {
        if (reading) return false;
        reading = true;
        readRefused = false;
        readFailed = "";
        redraw();
        return true;
    }

    private void doneReading(String failed) {
        reading = false;
        readAgain = false;
        readFailed = failed;
        if (!isDestroyed()) redraw();
    }

    private void readContacts() {
        if (!startReading()) return;
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            String failed = "";
            try {
                TalkCare.addFriends(app, TalkContacts.names(app));
            } catch (RuntimeException e) {
                // The owner took the permission back meanwhile, or the contacts app does not answer.
                Log.w("DroidPod", "contacts_unread " + e.getClass().getSimpleName());
                failed = app.getString(R.string.tt_friends_failed);
            }
            String why = failed;
            runOnUiThread(() -> doneReading(why));
        }, "droidpod-contacts").start();
    }

    /** Only KakaoTalk's friends, read off its screen behind a cover. */
    private void readKakao() {
        if (!startReading()) return;
        android.content.Context app = getApplicationContext();
        ReadingCover cover = new ReadingCover(kit);
        PhoneAccessibilityService ax = PhoneAccessibilityService.instance;
        if (ax != null) cover.cover(ax);
        new Thread(() -> {
            String failed = "";
            try {
                TalkSheet.Friends found = RpcDispatcher.readFriends(app, SystemClock.uptimeMillis() + 600_000, cover);
                TalkCare.friendsRead(app, found);
                if (!found.complete) failed = app.getString(R.string.tt_friends_partly);
            } catch (Exception e) {
                String code = e instanceof BridgeException b ? b.code : "";
                failed = app.getString("accessibility_disabled".equals(code) ? R.string.tt_friends_need_access
                        : "paused".equals(code) ? R.string.tt_friends_paused
                        : "app_not_found".equals(code) ? R.string.tt_friends_no_talk : R.string.tt_friends_failed);
            }
            String why = failed;
            // KakaoTalk was in front; the owner wants to go on here.
            app.startActivity(new Intent(app, MainActivity.class).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
            runOnUiThread(() -> {
                doneReading(why);
                // The page is back in front by then.
                new Handler(Looper.getMainLooper()).postDelayed(cover::remove, 500);
            });
        }, "droidpod-talk-friends").start();
    }

    private interface Pick {
        void set(java.util.Collection<String> ids, boolean on);
    }

    /**
     * A searchable list of names with a switch each. Rooms also get a button that adds a hundred more;
     * people an agent may write to first are chosen one by one.
     */
    private void pickList(boolean people, int hint, java.util.function.Supplier<TalkRooms> names, Pick pick,
            int notFound, int nothing, int nothingSub) {
        EditText find = kit.search(hint);
        add(find);
        LinearLayout bar = kit.line();
        bar.setPadding(kit.dp(6), 0, 0, 0);
        TextView count = kit.text("", 14.5f, INK, kit.bold);
        bar.addView(count, Kit.rest());
        TextView none = kit.link(R.string.tt_rooms_off_all, RED, () -> {});
        bar.addView(none);
        add(bar);
        LinearLayout empty = kit.card();
        add(empty);
        LinearLayout byHand = kit.card();
        byHand.setVisibility(View.GONE);
        add(byHand);
        ListView list = list();
        RoomsAdapter rows = new RoomsAdapter();
        list.setAdapter(rows);
        body.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        FrameLayout bottom = new FrameLayout(this);
        add(bottom);
        hiddenByKeyboard.add(bottom);

        Runnable refresh = () -> {
            TalkRooms rooms = names.get();
            String query = find.getText().toString();
            List<TalkRooms.Room> found = rooms.find(query, Integer.MAX_VALUE);
            boolean more = rows.show(found);
            count.setText(getString(people ? R.string.tt_friends_picked : R.string.tt_rooms_picked,
                    rooms.chosenCount()));
            none.setVisibility(rooms.chosenCount() == 0 ? View.INVISIBLE : View.VISIBLE);
            empty.setVisibility(found.isEmpty() ? View.VISIBLE : View.GONE);
            list.setVisibility(found.isEmpty() ? View.GONE : View.VISIBLE);
            String typed = TalkRooms.clean(query);
            // A friend who is not in the contacts is added by the name KakaoTalk shows.
            if (people && found.isEmpty() && !typed.isEmpty()) {
                empty.setVisibility(View.GONE);
                byHand.removeAllViews();
                byHand.addView(kit.row(Tone.MINT, R.drawable.tt_add, getString(R.string.tt_friends_by_hand, typed),
                        getString(R.string.tt_friends_by_hand_sub), null, () -> {
                            TalkCare.addFriends(this, Collections.singletonList(typed));
                            pick.set(Collections.singletonList(TalkCare.friendId(typed)), true);
                            find.setText("");
                        }));
                byHand.setVisibility(View.VISIBLE);
            } else {
                byHand.setVisibility(View.GONE);
            }
            if (!more) return;
            empty.removeAllViews();
            boolean known = !rooms.rooms.isEmpty();
            empty.addView(kit.row(Tone.MINT, people ? R.drawable.tt_send : R.drawable.tt_chat,
                    getString(known ? notFound : nothing),
                    known ? "" : getString(nothingSub), null, null));
            List<String> batch = rooms.nextBatch(query);
            bottom.removeAllViews();
            if (known && !people) {
                bottom.addView(batch.isEmpty() ? kit.dark(R.string.tt_rooms_done, R.drawable.tt_check, null)
                        : kit.button(getString(R.string.tt_rooms_on_more, batch.size()), R.drawable.tt_add, INK,
                                Color.WHITE, () -> {
                                    pick.set(batch, true);
                                    refreshPage.run();
                                }));
            }
        };
        none.setOnClickListener(v -> {
            List<String> ids = new ArrayList<>();
            for (TalkRooms.Room r : names.get().rooms) {
                if (r.chosen) ids.add(r.id);
            }
            pick.set(ids, false);
            refresh.run();
        });
        list.setOnItemClickListener((parent, v, position, id) -> {
            TalkRooms.Room r = rows.getItem(position);
            pick.set(Collections.singletonList(r.id), !r.chosen);
            refresh.run();
        });
        onTyping(find, refresh);
        refreshPage = refresh;
        refresh.run();
    }

    private static void onTyping(EditText field, Runnable run) {
        field.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                run.run();
            }
        });
    }

    /** A row of a long list: a tile, two lines and a switch that the row moves. */
    private final class SwitchRow {
        final LinearLayout view = kit.line();
        final FrameLayout tile = kit.tile(R.drawable.tt_chat, Tone.MINT.tile, INK);
        final TextView title = kit.text("", 16, INK, kit.bold);
        final TextView sub = kit.text("", 13.5f, MUTE, kit.medium);
        final Switch toggle = kit.toggle(false, false);
        /** What the row shows now, to tell a change from a row taken over. */
        String of = "";

        SwitchRow() {
            view.setMinimumHeight(kit.dp(66));
            view.setPadding(kit.dp(14), kit.dp(10), kit.dp(14), kit.dp(10));
            view.addView(tile);
            LinearLayout words = kit.column();
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(title);
            words.addView(sub, kit.full(3));
            LinearLayout.LayoutParams lp = Kit.rest();
            lp.setMarginStart(kit.dp(13));
            lp.setMarginEnd(kit.dp(10));
            view.addView(words, lp);
            // The row takes the tap.
            toggle.setClickable(false);
            toggle.setFocusable(false);
            view.addView(toggle);
            view.setTag(this);
        }

        void bind(String id, CharSequence name, CharSequence line, boolean on, boolean enabled, int position, int count) {
            title.setText(name);
            sub.setText(line);
            sub.setVisibility(TextUtils.isEmpty(line) ? View.GONE : View.VISIBLE);
            toggle.setChecked(on);
            // A row taken over from another item must not play that item's change.
            if (!id.equals(of)) toggle.jumpDrawablesToCurrentState();
            of = id;
            title.setAlpha(enabled ? 1f : 0.5f);
            toggle.setAlpha(enabled ? 1f : 0.35f);
            view.setBackground(rowBack(position, count));
        }
    }

    private final class RoomsAdapter extends BaseAdapter {
        private List<TalkRooms.Room> rooms = Collections.emptyList();

        /** False when these are the rows that are shown already. */
        boolean show(List<TalkRooms.Room> now) {
            if (!rooms.isEmpty() && same(rooms, now)) return false;
            rooms = now;
            notifyDataSetChanged();
            return true;
        }

        private boolean same(List<TalkRooms.Room> a, List<TalkRooms.Room> b) {
            if (a.size() != b.size()) return false;
            for (int i = 0; i < a.size(); i++) {
                if (a.get(i) != b.get(i)) return false;
            }
            return true;
        }

        @Override
        public int getCount() {
            return rooms.size();
        }

        @Override
        public TalkRooms.Room getItem(int position) {
            return rooms.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View reuse, ViewGroup parent) {
            SwitchRow row = reuse == null ? new SwitchRow() : (SwitchRow) reuse.getTag();
            TalkRooms.Room r = rooms.get(position);
            boolean twice = r.lastAt == TalkRooms.TWICE;
            row.bind(r.id, r.name, twice ? getString(R.string.tt_friends_twice)
                    : r.lastAt <= 0 ? "" : getString(R.string.tt_rooms_last, dayOf(r.lastAt)),
                    r.chosen, !twice, position, rooms.size());
            return row.view;
        }
    }

    // ---- Protected apps ----------------------------------------------------------------------------------

    private void buildApps() {
        listing(Tone.MINT, header(Tone.MINT, getString(R.string.tt_apps_title), getString(R.string.tt_apps_desc),
                R.drawable.tt_lock, 0, null));
        EditText find = kit.search(R.string.tt_apps_find);
        find.setEnabled(false);
        LinearLayout.LayoutParams flp = kit.full(0);
        flp.bottomMargin = kit.dp(10);
        body.addView(find, flp);
        LinearLayout message = kit.card(kit.row(Tone.MINT, R.drawable.tt_lock, getString(R.string.tt_apps_loading), "",
                kit.spinner(INK, 22), null));
        add(message);
        ListView list = list();
        list.setVisibility(View.GONE);
        body.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        View built = body;
        new Thread(() -> {
            GuardAppList apps = GuardAppList.load(this);
            runOnUiThread(() -> {
                if (isDestroyed() || body != built || page() != Page.APPS) return;
                AppsAdapter rows = new AppsAdapter(apps, list);
                appsAdapter = rows;
                list.setAdapter(rows);
                Runnable refresh = () -> {
                    rows.show(find.getText().toString());
                    message.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
                    list.setVisibility(rows.isEmpty() ? View.GONE : View.VISIBLE);
                };
                list.setOnItemClickListener((parent, v, position, id) -> {
                    GuardAppList.Row row = rows.getItem(position);
                    apps.refresh(this);
                    rows.notifyDataSetChanged();
                    SensitiveApps now = Prefs.sensitiveApps(this);
                    boolean on = now.has(row.entry);
                    String needed = on ? null : apps.refusedFor(row.entry);
                    if (needed != null) {
                        Toast.makeText(this, getString(R.string.tt_apps_refused, needed), Toast.LENGTH_LONG).show();
                        return;
                    }
                    Prefs.saveSensitiveApps(this, on ? now.unprotect(row.entry) : now.protect(row.entry));
                    apps.keep(row);
                    rows.notifyDataSetChanged();
                });
                message.removeAllViews();
                message.addView(kit.row(Tone.MINT, R.drawable.tt_search, getString(R.string.tt_apps_not_found), "",
                        null, null));
                onTyping(find, refresh);
                find.setEnabled(true);
                refresh.run();
            });
        }, "droidpod-guard-apps").start();
    }

    private final class AppsAdapter extends BaseAdapter {
        private final GuardAppList apps;
        private final ListView list;
        private List<GuardAppList.Row> rows = Collections.emptyList();
        /** Package -> icon, null while it is being read. Only the rows that come into view are asked for. */
        private final Map<String, Bitmap> icons = new HashMap<>();
        private final ExecutorService iconReader = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(), r -> new Thread(r, "droidpod-guard-icons"),
                new ThreadPoolExecutor.DiscardPolicy());

        AppsAdapter(GuardAppList apps, ListView list) {
            this.apps = apps;
            this.list = list;
        }

        /** The page is gone; icons that were not read yet are not needed. */
        void close() {
            iconReader.shutdownNow();
        }

        /** An entry for an app that is not on this phone has no name to show, so it only turns up in a search. */
        void show(String query) {
            List<GuardAppList.Row> found = apps.find(query);
            if (query.trim().isEmpty()) {
                List<GuardAppList.Row> named = new ArrayList<>();
                for (GuardAppList.Row r : found) {
                    if (r.label != null) named.add(r);
                }
                found = named;
            }
            rows = found;
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public GuardAppList.Row getItem(int position) {
            return rows.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        private void showIcon(FrameLayout tile, String entry) {
            ImageView place = (ImageView) tile.getChildAt(0);
            Bitmap icon = icons.get(entry);
            tile.setTag(entry);
            int size = kit.dp(icon != null ? 38 : 22);
            place.setLayoutParams(new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
            if (icon != null) {
                place.setImageTintList(null);
                place.setImageBitmap(icon);
                tile.setBackground(null);
                return;
            }
            place.setImageTintList(ColorStateList.valueOf(INK));
            place.setImageResource(R.drawable.tt_lock);
            tile.setBackground(kit.shape(Tone.MINT.tile, 14));
            if (SensitiveApps.isPrefix(entry) || icons.containsKey(entry)) return;
            icons.put(entry, null);
            iconReader.execute(() -> {
                Bitmap read = GuardAppList.icon(MainActivity.this, entry, kit.dp(38));
                runOnUiThread(() -> {
                    icons.put(entry, read);
                    // Not notifyDataSetChanged: it would swallow a tap that is under way.
                    for (int i = 0; i < list.getChildCount(); i++) {
                        FrameLayout shown = ((SwitchRow) list.getChildAt(i).getTag()).tile;
                        if (entry.equals(shown.getTag()) && read != null) showIcon(shown, entry);
                    }
                });
            });
        }

        @Override
        public View getView(int position, View reuse, ViewGroup parent) {
            SwitchRow row = reuse == null ? new SwitchRow() : (SwitchRow) reuse.getTag();
            GuardAppList.Row item = rows.get(position);
            boolean on = Prefs.sensitiveApps(MainActivity.this).has(item.entry);
            String needed = on ? null : apps.refusedFor(item.entry);
            String line = needed != null ? getString(R.string.tt_apps_refused, needed)
                    : item.label == null ? getString(R.string.tt_apps_ahead)
                    : !on && TalkCare.KAKAO.equals(item.entry) && TalkCare.on(MainActivity.this)
                            ? getString(R.string.tt_apps_talk) : "";
            row.bind(item.entry, item.title(), line, on, needed == null, position, rows.size());
            showIcon(row.tile, item.entry);
            return row.view;
        }
    }

    // ---- Settings ------------------------------------------------------------------------------------------

    private void buildSettings(MainUi ui) {
        scrolling(Tone.LEMON, header(Tone.LEMON, getString(R.string.tt_settings), "", R.drawable.tt_gear, 0, null));
        int clients = ui.st.clientCount;
        String count = clients < 0 ? getString(R.string.tt_home_checking)
                : clients == 0 ? getString(R.string.tt_clients_zero) : getString(R.string.tt_clients_n, clients);
        Need net = internet(ui);
        String netWords = net.ok ? getString(R.string.tt_net_normal)
                : net.fix != null ? getString(R.string.tt_net_check) : getString(net.problem);
        int off = 0;
        for (Need n : permissions(ui)) {
            if (!n.ok) off++;
        }
        add(kit.groupTitle(R.string.tt_group_connect));
        add(kit.card(
                kit.row(Tone.LEMON, R.drawable.tt_plug, getString(R.string.tt_clients), count, kit.next(),
                        () -> go(Page.CLIENTS)),
                kit.row(Tone.LEMON, R.drawable.tt_phone, getString(R.string.tt_watch), getString(R.string.tt_watch_sub),
                        kit.next(), () -> go(Page.WATCH)),
                kit.row(Tone.LEMON, R.drawable.tt_globe, getString(R.string.tt_net), netWords, kit.next(),
                        () -> go(Page.NETWORK))));
        add(kit.groupTitle(R.string.tt_group_phone));
        add(kit.card(
                kit.row(Tone.LEMON, R.drawable.tt_phone, getString(R.string.tt_checks),
                        off == 0 ? getString(R.string.tt_checks_ok) : getString(R.string.tt_checks_bad, off), kit.next(),
                        () -> go(Page.CHECKS)),
                kit.row(Tone.LEMON, R.drawable.tt_chat, getString(R.string.tt_guide), getString(R.string.tt_guide_sub),
                        kit.next(), () -> go(Page.GUIDE)),
                kit.row(Tone.LEMON, R.drawable.tt_info, getString(R.string.tt_about), getString(R.string.tt_about_sub),
                        kit.next(), () -> go(Page.ABOUT))));
        add(kit.spring());
        LinearLayout out = kit.button(getString(busy ? R.string.tt_logout_wait : R.string.tt_logout),
                R.drawable.tt_logout, Color.TRANSPARENT, RED, busy ? null : () -> ask(R.drawable.door_shut,
                        R.string.tt_logout_ask, getString(R.string.tt_logout_text), R.string.tt_logout, this::logout));
        add(out);
    }

    private void buildClients(MainUi ui) {
        scrolling(Tone.LEMON, header(Tone.LEMON, getString(R.string.tt_clients_title), getString(R.string.tt_clients_desc),
                R.drawable.tt_plug, 0, null));
        LinearLayout card = kit.card();
        List<BridgeState.ConnectedClient> clients = ui.clientList;
        Set<String> seen = new HashSet<>();
        Set<String> twice = new HashSet<>();
        for (BridgeState.ConnectedClient c : clients) {
            if (!seen.add(c.clientName)) twice.add(c.clientName);
        }
        for (BridgeState.ConnectedClient c : clients) {
            String since = c.createdAt <= 0 ? ""
                    : getString(R.string.tt_clients_since, format("M월 d일 a h:mm", c.createdAt * 1000L));
            // A client picks its own name; two of the same are told apart by their ids.
            if (twice.contains(c.clientName)) since += "\n" + c.clientId;
            boolean going = revoking.contains(c.clientId);
            card.addView(kit.row(Tone.LEMON, R.drawable.tt_chat, friendly(c.clientName), since,
                    kit.chip(going ? R.string.tt_cutting : R.string.tt_cut, Tone.LEMON, going ? null : () ->
                            ask(0, getString(R.string.tt_cut_ask, friendly(c.clientName)),
                                    getString(R.string.tt_cut_text), R.string.tt_cut, () -> revokeClient(c))), null));
        }
        if (clients.isEmpty()) {
            card.addView(kit.row(Tone.LEMON, R.drawable.tt_plug, getString(ui.st.clientCount < 0
                    ? R.string.tt_home_checking : ui.st.clientCount == 0 ? R.string.tt_clients_empty
                    : R.string.tt_clients), ui.st.clientCount > 0 ? names(ui) : "", null, null));
        }
        if (ui.st.ownerSessionCount > 0) {
            card.addView(kit.row(Tone.LEMON, R.drawable.tt_phone, getString(R.string.tt_clients_browsers),
                    getString(R.string.tt_clients_n, ui.st.ownerSessionCount), null, null));
        }
        if (ui.st.passkeyCount > 0) {
            card.addView(kit.row(Tone.LEMON, R.drawable.tt_lock,
                    getString(R.string.tt_clients_passkeys, ui.st.passkeyCount), "", null, null));
        }
        add(card);
        if (!ui.st.savedScripts.isEmpty()) {
            LinearLayout tasks = kit.card();
            for (BridgeState.SavedScript t : ui.st.savedScripts) {
                boolean going = revoking.contains(taskKey(t));
                tasks.addView(kit.row(Tone.LEMON, R.drawable.tt_play, t.name,
                        t.description.isEmpty() ? getString(R.string.tt_task_sub) : t.description,
                        kit.chip(going ? R.string.tt_task_deleting : R.string.tt_task_delete, Tone.LEMON,
                                going ? null : () -> ask(0, getString(R.string.tt_task_ask, t.name),
                                        getString(R.string.tt_task_text), R.string.tt_task_delete,
                                        () -> deleteTask(t))), null));
            }
            add(tasks);
        }
        add(kit.button(getString(R.string.tt_add_ai), R.drawable.tt_add, Tone.LEMON.tile, INK, () -> go(Page.CONNECT)));
        add(kit.spring());
        if (ui.canRevoke) {
            add(kit.button(getString(R.string.tt_cut_all), 0, Color.WHITE, INK, busy ? null : () -> ask(0,
                    R.string.tt_cut_all_ask, getString(R.string.tt_cut_all_text), R.string.tt_cut_all, this::revokeAll)));
        }
    }

    private void buildNetwork(MainUi ui) {
        scrolling(Tone.LEMON, header(Tone.LEMON, getString(R.string.tt_net), "", R.drawable.tt_globe, 0, null));
        Need net = internet(ui);
        String title;
        String sub;
        if (ui.paused && net.ok) {
            title = getString(R.string.tt_paused);
            sub = getString(R.string.tt_net_paused_sub);
        } else if (net.ok) {
            title = getString(R.string.tt_net_ok);
            sub = getString(ui.tailnetOnly ? R.string.tt_net_private_sub : R.string.tt_net_ok_sub);
        } else {
            title = getString(net.fix != null ? R.string.tt_net_check : net.problem);
            sub = net.fix != null ? getString(net.problem)
                    : ui.live ? getString(R.string.tt_net_reconnect_sub) : getString(R.string.tt_setup_desc_wait);
        }
        LinearLayout status = kit.line();
        status.setBackground(kit.shape(INK, 22));
        status.setPadding(kit.dp(18), kit.dp(18), kit.dp(16), kit.dp(18));
        status.addView(net.fix != null ? kit.icon(R.drawable.tt_warn, LEMON_COLOR, 28)
                : net.ok ? kit.icon(ui.paused ? R.drawable.tt_pause : R.drawable.tt_check,
                        ui.paused ? LEMON_COLOR : Tone.MINT.main, 28) : kit.spinner(Color.WHITE, 26));
        LinearLayout words = kit.column();
        words.addView(kit.text(title, 17, Color.WHITE, kit.bold));
        words.addView(kit.text(sub, 14, 0xFFD5E0EA, kit.medium), kit.full(3));
        LinearLayout.LayoutParams wlp = Kit.rest();
        wlp.setMarginStart(kit.dp(14));
        status.addView(words, wlp);
        LinearLayout.LayoutParams lp = kit.full(0);
        lp.bottomMargin = kit.dp(10);
        body.addView(status, lp);

        String url = ui.st.mcpUrl;
        add(kit.card(
                kit.switchRow(Tone.LEMON, R.drawable.tt_lock, getString(R.string.tt_net_public),
                        getString(R.string.tt_net_public_sub), !ui.tailnetOnly, on -> {
                            String mode = on ? Prefs.MODE_FUNNEL : Prefs.MODE_TAILNET;
                            if (!mode.equals(Prefs.networkMode(this))) BridgeService.setNetworkMode(this, mode);
                            redrawSoon();
                        }),
                url.isEmpty() ? null : kit.row(Tone.LEMON, R.drawable.tt_copy, getString(R.string.tt_net_copy),
                        getString(R.string.tt_net_copy_sub), kit.next(), () -> copy(url)),
                kit.row(Tone.LEMON, R.drawable.tt_refresh, getString(R.string.tt_net_reset),
                        getString(R.string.tt_net_reset_sub), kit.next(), this::askReset)));
        if (net.fix != null && net.problem != R.string.tt_net_failed) {
            add(kit.spring(), kit.dark(fixWords(net), 0, net.fix));
        }
    }

    private void buildChecks(MainUi ui) {
        scrolling(Tone.LEMON, header(Tone.LEMON, getString(R.string.tt_checks), getString(R.string.tt_checks_desc),
                R.drawable.tt_phone, 0, null));
        LinearLayout perms = kit.card();
        for (Need n : permissions(ui)) perms.addView(needRow(Tone.LEMON, n, false));
        if (LegacyScreenCapture.isLegacy()) {
            boolean on = LegacyScreenCapture.ready();
            boolean pending = LegacyScreenCapture.consentPending();
            perms.addView(kit.row(Tone.LEMON, R.drawable.tt_phone, getString(R.string.tt_shot),
                    getString(on ? R.string.tt_shot_on : pending ? R.string.tt_shot_wait : R.string.tt_shot_sub),
                    on ? kit.check() : pending ? kit.spinner(INK, 22)
                            : kit.chip(R.string.tt_turn_on, Tone.LEMON,
                                    ui.paused ? null : this::requestLegacyScreenshotConsent), null));
        }
        add(perms);
        if (ui.needRestricted) add(restrictedHint(Tone.LEMON));
        add(kit.card(
                kit.switchRow(Tone.LEMON, R.drawable.tt_play, getString(R.string.tt_keep_on),
                        getString(R.string.tt_keep_on_sub), Prefs.keepScreenOn(this), on -> {
                            Prefs.setKeepScreenOn(this, on);
                            redrawSoon();
                        }),
                ui.accessOk ? kit.row(Tone.LEMON, R.drawable.tt_battery, getString(R.string.tt_dark),
                        getString(R.string.tt_dark_sub), kit.chip(R.string.tt_start, Tone.LEMON, this::startBlackScreen),
                        null) : null));
    }

    private void buildGuide() {
        scrolling(Tone.LEMON, header(Tone.LEMON, getString(R.string.tt_guide), getString(R.string.tt_guide_sub),
                R.drawable.tt_chat, 0, null));
        int[][] steps = {{R.string.tt_guide_1, R.string.tt_guide_1_sub}, {R.string.tt_guide_2, R.string.tt_guide_2_sub},
                {R.string.tt_guide_3, R.string.tt_guide_3_sub}};
        LinearLayout card = kit.card();
        for (int i = 0; i < steps.length; i++) {
            LinearLayout row = kit.row(Tone.LEMON, R.drawable.tt_info, getString(steps[i][0]), getString(steps[i][1]),
                    null, null);
            row.setGravity(Gravity.TOP);
            row.removeViewAt(0);
            TextView n = kit.text(String.valueOf(i + 1), 15, Color.WHITE, kit.black);
            n.setGravity(Gravity.CENTER);
            n.setBackground(kit.shape(INK, 10));
            row.addView(n, 0, new LinearLayout.LayoutParams(kit.dp(30), kit.dp(30)));
            card.addView(row);
        }
        add(card);
        LinearLayout say = kit.column();
        say.setBackground(kit.shape(Tone.LEMON.tile, 22));
        say.setPadding(kit.dp(16), kit.dp(16), kit.dp(16), kit.dp(16));
        say.addView(kit.text(getString(R.string.tt_guide_say), 15, INK, kit.bold));
        for (int words : new int[] {R.string.tt_guide_say_1, R.string.tt_guide_say_2, R.string.tt_guide_say_3,
                R.string.tt_guide_say_4, R.string.tt_guide_say_5}) {
            TextView t = kit.text(getString(words), 14.5f, INK, kit.bold);
            t.setBackground(kit.shape(Color.WHITE, 12));
            t.setPadding(kit.dp(13), kit.dp(10), kit.dp(13), kit.dp(10));
            LinearLayout.LayoutParams lp = kit.wrap(0);
            lp.topMargin = kit.dp(8);
            say.addView(t, lp);
        }
        LinearLayout.LayoutParams lp = kit.full(0);
        lp.bottomMargin = kit.dp(10);
        body.addView(say, lp);
        add(kit.card(kit.row(Tone.LEMON, R.drawable.tt_battery, getString(R.string.tt_guide_tip),
                getString(R.string.tt_guide_tip_sub), null, null),
                kit.row(Tone.LEMON, R.drawable.tt_phone, getString(R.string.tt_guide_two),
                        getString(R.string.tt_guide_two_sub), null, null),
                kit.row(Tone.LEMON, R.drawable.tt_chat, getString(R.string.tt_guide_talk),
                        getString(R.string.tt_guide_talk_sub), null, null),
                kit.row(Tone.LEMON, R.drawable.tt_shield, getString(R.string.tt_guide_bank),
                        getString(R.string.tt_guide_bank_sub), null, null),
                kit.row(Tone.LEMON, R.drawable.tt_phone, getString(R.string.tt_watch), getString(R.string.tt_watch_sub),
                        kit.next(), () -> go(Page.WATCH))));
        add(kit.spring(), kit.dark(R.string.tt_guide_go, 0, this::goBack));
    }

    private void buildAbout() {
        scrolling(Tone.LEMON, header(Tone.LEMON, getString(R.string.app_name),
                getString(R.string.tt_about_version, Updater.currentVersion(this)), 0, R.drawable.door_open, null));
        add(kit.card(
                kit.row(Tone.LEMON, R.drawable.tt_shield, getString(R.string.tt_about_data),
                        getString(R.string.tt_about_data_sub), null, null),
                kit.row(Tone.LEMON, R.drawable.tt_info, getString(R.string.tt_about_base),
                        getString(R.string.tt_about_base_sub), null, null),
                kit.row(Tone.LEMON, R.drawable.tt_copy, getString(R.string.tt_about_licenses),
                        getString(R.string.tt_about_licenses_sub), kit.next(), () -> go(Page.LICENSES))));
    }

    /** Licenses and notices in assets/. */
    private static final String[][] LICENSE_FILES = {
        {"DroidPod (MIT)", "DROIDPOD_LICENSE.txt"},
        {"Pretendard (SIL OFL 1.1)", "PRETENDARD_LICENSE.txt"},
        {"Cefrium, CEF, Chromium, libtsgo, Solar Icons", "THIRD_PARTY_NOTICES.md"},
        {"GNU LGPL 3.0", "LGPL-3.0.txt"},
        {"GNU GPL 3.0", "GPL-3.0.txt"},
        {"Cefrium NOTICE", "CEFRIUM_NOTICE.txt"},
        {"libtsgo (Apache 2.0)", "LIBTSGO_LICENSE.txt"},
        {"libtsgo NOTICE", "LIBTSGO_NOTICE.txt"},
    };

    private void buildLicenses() {
        scrolling(Tone.LEMON, header(Tone.LEMON, getString(R.string.tt_about_licenses), "", R.drawable.tt_info, 0, null));
        LinearLayout card = kit.card();
        for (int i = 0; i < LICENSE_FILES.length; i++) {
            int which = i;
            card.addView(kit.row(Tone.LEMON, R.drawable.tt_copy, LICENSE_FILES[i][0], "", kit.next(), () -> {
                license = which;
                go(Page.LICENSE);
            }));
        }
        add(card);
    }

    /** One of them has two megabytes, so it is a list whose rows are made when they are scrolled to. */
    private void buildLicense() {
        String asset = LICENSE_FILES[license][1];
        listing(Tone.LEMON, header(Tone.LEMON, LICENSE_FILES[license][0], "", 0, 0, null));
        List<String> parts = new ArrayList<>();
        BaseAdapter rows = new BaseAdapter() {
            @Override
            public int getCount() {
                return parts.size();
            }

            @Override
            public Object getItem(int position) {
                return parts.get(position);
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public boolean isEnabled(int position) {
                return false;
            }

            @Override
            public View getView(int position, View reuse, ViewGroup parent) {
                TextView row = reuse != null ? (TextView) reuse : kit.text("", 11.5f, INK, Typeface.MONOSPACE);
                row.setText(parts.get(position));
                return row;
            }
        };
        ListView list = list();
        list.setFastScrollEnabled(true);
        list.setAdapter(rows);
        body.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        new Thread(() -> {
            List<String> read = new ArrayList<>();
            try (BufferedReader in = new BufferedReader(
                    new InputStreamReader(getAssets().open(asset), StandardCharsets.UTF_8))) {
                StringBuilder part = new StringBuilder();
                int lines = 0;
                for (String line; (line = in.readLine()) != null; ) {
                    if (part.length() > 0) part.append('\n');
                    part.append(line);
                    if (++lines % 40 == 0) {
                        read.add(part.toString());
                        part.setLength(0);
                    }
                }
                read.add(part.toString());
            } catch (IOException e) {
                Log.w(TAG, "A license text could not be read: " + e.getClass().getSimpleName());
            }
            runOnUiThread(() -> {
                parts.addAll(read);
                rows.notifyDataSetChanged();
            });
        }, "droidpod-license").start();
    }

    // ---- Actions -----------------------------------------------------------------------------------------------

    private void ask(int picture, int title, CharSequence text, int yes, Runnable run) {
        ask(picture, getString(title), text, yes, run);
    }

    private void ask(int picture, CharSequence title, CharSequence text, int yes, Runnable run) {
        if (sheet != null) sheet.dismiss();
        sheet = kit.ask(picture, title, text, getString(yes), run);
    }

    /** Shows which switch to turn on, opens the page with it, and comes back once it is on. */
    private void guide(int title, int how, boolean again, Intent page, String other, BooleanSupplier on) {
        if (sheet != null) sheet.dismiss();
        sheet = kit.ask(kit.switchHint(), getString(title), getString(again ? R.string.tt_perm_again_how : how),
                getString(R.string.tt_perm_open), INK, () -> {
                    open(page, new Intent(other));
                    Errand.await(this, on, () -> false);
                });
    }

    private void say(int words) {
        Toast.makeText(getApplicationContext(), words, Toast.LENGTH_LONG).show();
    }

    private void setPaused(boolean pause) {
        BridgeService.setPaused(this, pause);
        redraw();
    }

    private void askReset() {
        ask(0, R.string.tt_net_reset_ask, getString(R.string.tt_net_reset_text), R.string.tt_net_reset, () -> {
            if (!BridgeService.resetTailscaleNode(this)) say(R.string.toast_tailscale_reset_failed);
            redraw();
        });
    }

    /**
     * Cuts every client off, then gives up this phone's place in the Tailscale
     * network. In that order, because a reset keeps the clients: were the first
     * step to fail and the second to go on, they would be back after the next
     * login. So nothing else happens when it fails.
     */
    private void logout() {
        busy = true;
        redraw();
        new Thread(() -> {
            boolean ok = false;
            try {
                ControlClient.revokeAll(this);
                LegacyScreenCapture.release(this);
                ok = BridgeService.resetTailscaleNode(this);
            } catch (Exception e) {
                Log.w(TAG, "logout failed: " + e.getClass().getSimpleName());
            }
            boolean done = ok;
            runOnUiThread(() -> {
                busy = false;
                if (done) {
                    Prefs.rotatePairingCode(this);
                    getSharedPreferences(Prefs.PREFS, MODE_PRIVATE).edit()
                            .putBoolean(Prefs.KEY_SETUP_COMPLETED, false).apply();
                    // Nobody is left to keep out, and the login page needs the way open.
                    if (Prefs.isPaused(this)) BridgeService.setPaused(this, false);
                    stack.clear();
                    tab = Page.HOME;
                    log = null;
                    logAt = -1;
                }
                say(done ? R.string.tt_logout_done : R.string.tt_logout_failed);
                redraw();
            });
        }, "droidpod-revoke").start();
    }

    private void revokeAll() {
        busy = true;
        redraw();
        new Thread(() -> {
            int message;
            try {
                ControlClient.revokeAll(this);
                LegacyScreenCapture.release(this);
                message = R.string.tt_cut_all_done;
            } catch (Exception e) {
                message = R.string.tt_cut_all_failed;
            }
            int toast = message;
            runOnUiThread(() -> {
                busy = false;
                say(toast);
                ControlClient.pollControl(this);
                redraw();
            });
        }, "droidpod-revoke").start();
    }

    private static String taskKey(BridgeState.SavedScript t) {
        return "task " + t.name;
    }

    /** Deletes a script an AI saved, unless the AI has changed it since the owner looked. */
    private void deleteTask(BridgeState.SavedScript t) {
        if (!revoking.add(taskKey(t))) return;
        redraw();
        new Thread(() -> {
            int message;
            try {
                ControlClient.deleteScript(t.name, t.codeHash);
                message = R.string.tt_task_deleted;
            } catch (ControlClient.ScriptChangedException e) {
                message = R.string.tt_task_changed;
            } catch (Exception e) {
                message = R.string.tt_cut_all_failed;
            }
            int toast = message;
            runOnUiThread(() -> {
                revoking.remove(taskKey(t));
                Toast.makeText(getApplicationContext(), toast, Toast.LENGTH_LONG).show();
                ControlClient.pollControl(this);
                updateUi();
            });
        }, "droidpod-task-delete").start();
    }

    private void revokeClient(BridgeState.ConnectedClient c) {
        if (!revoking.add(c.clientId)) return;
        redraw();
        new Thread(() -> {
            String message;
            try {
                boolean revoked = ControlClient.revokeClient(this, c.clientId);
                LegacyScreenCapture.release(this);
                message = getString(revoked ? R.string.toast_client_revoked : R.string.toast_client_already_revoked,
                        friendly(c.clientName));
            } catch (Exception e) {
                message = getString(R.string.tt_cut_all_failed);
            }
            String toast = message;
            runOnUiThread(() -> {
                revoking.remove(c.clientId);
                Toast.makeText(getApplicationContext(), toast, Toast.LENGTH_LONG).show();
                ControlClient.pollControl(this);
                updateUi();
            });
        }, "droidpod-revoke-one").start();
    }

    private void unlockPairing() {
        busy = true;
        redraw();
        new Thread(() -> {
            int message;
            try {
                ControlClient.unlockPairing();
                message = R.string.toast_pairing_unlocked;
            } catch (Exception e) {
                message = R.string.toast_pairing_unlock_unreachable;
            }
            int toast = message;
            runOnUiThread(() -> {
                busy = false;
                say(toast);
                ControlClient.pollControl(this);
                redraw();
            });
        }, "droidpod-pairing-unlock").start();
    }

    private void releaseTakeControl() {
        busy = true;
        redraw();
        ControlClient.controlPool.execute(() -> {
            try {
                // The browser's turn ends here, with or without a server; tsfunnel
                // then ends a handoff of the phone and drops the viewer of either.
                try {
                    BrowserRpc.endHold(this, SystemClock.uptimeMillis() + 5000);
                } finally {
                    ControlClient.endTakeControl();
                }
            } catch (Exception e) {
                runOnUiThread(() -> say(R.string.take_control_error));
            }
            ControlClient.pollControl(this);
            runOnUiThread(() -> {
                busy = false;
                redraw();
            });
        });
    }

    private void startBlackScreen() {
        PhoneAccessibilityService ax = PhoneAccessibilityService.instance;
        if (ax == null || !ax.startBlackScreen()) {
            say(R.string.black_screen_unavailable);
            return;
        }
        // Return to the previous app. The app's own UI must remain protected.
        if (!moveTaskToBack(true)) {
            ax.dismissBlackScreen(ax.blackScreen);
            say(R.string.black_screen_unavailable);
        }
    }

    private boolean notificationsAllowed() {
        if (Build.VERSION.SDK_INT >= 33) {
            return checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        }
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        return nm == null || nm.areNotificationsEnabled();
    }

    private void requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATIONS);
        } else {
            openNotificationSettings();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (requestCode == REQ_CONTACTS) {
            readRefused = !granted;
            if (granted) readContacts();
            else redraw();
            return;
        }
        if (requestCode != REQ_NOTIFICATIONS || Build.VERSION.SDK_INT < 33) return;
        if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
            openNotificationSettings();
        }
        updateUi();
    }

    private void openNotificationSettings() {
        Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
        i.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        open(i, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri()));
    }

    /** Neither the message nor the address holds a secret: the code stays on this screen. */
    private void copy(String value) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm == null || value.isEmpty()) return;
        cm.setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), value));
        // Android 13 and newer show what was copied by themselves.
        if (Build.VERSION.SDK_INT < 33) say(R.string.tt_copied);
    }

    /** Opens a sign-in or help link, and only one that is on tailscale.com over https. */
    private void openTailscale(String url) {
        if (!SafeUrls.isTailscale(url)) {
            say(R.string.toast_not_tailscale_link);
            return;
        }
        open(Errand.page(url, Tone.SKY.main), new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        Errand.awaitWeb(this, url.equals(BridgeState.get().authUrl));
    }

    private void open(Intent intent, Intent fallback) {
        try {
            startActivity(intent);
        } catch (RuntimeException e) {
            if (fallback != null) open(fallback, null);
            else say(R.string.toast_cannot_open_screen);
        }
    }

    private Uri packageUri() {
        return Uri.parse("package:" + getPackageName());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIncomingIntent(intent);
    }

    /**
     * Tailscale settings can arrive as extras on the intent that opens the
     * app, which is how adb provisions a device. This is the launcher
     * activity, so any other app on the phone can send the same intent: the
     * settings are only offered here, and applied when the user confirms.
     */
    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        String rawHost = intent.getStringExtra(Prefs.KEY_HOSTNAME);
        String rawKey = intent.getStringExtra(Prefs.KEY_AUTHKEY);
        if (rawHost == null && rawKey == null) return;
        // Offer them once: not again when the activity is rebuilt.
        intent.removeExtra(Prefs.KEY_HOSTNAME);
        intent.removeExtra(Prefs.KEY_AUTHKEY);

        String host = SetupExtras.cleanHostname(rawHost);
        String key = rawKey == null ? "" : rawKey.trim();
        if (!key.isEmpty() && !SetupExtras.isAuthKey(key)) {
            Toast.makeText(this, R.string.toast_ignored_bad_authkey, Toast.LENGTH_LONG).show();
            key = "";
        }
        SharedPreferences sp = getSharedPreferences(Prefs.PREFS, MODE_PRIVATE);
        boolean newHost = !host.isEmpty()
                && !host.equals(sp.getString(Prefs.KEY_HOSTNAME, Prefs.DEFAULT_HOSTNAME));
        if (!newHost && key.isEmpty()) return;
        if (pendingSetupDialog != null) pendingSetupDialog.dismiss();

        StringBuilder message = new StringBuilder(getString(R.string.dialog_incoming_intro)).append("\n");
        if (newHost) message.append("\n").append(getString(R.string.dialog_incoming_hostname, host));
        if (!key.isEmpty()) {
            message.append("\n").append(getString(R.string.dialog_incoming_authkey));
        }
        message.append("\n\n").append(getString(R.string.dialog_incoming_footer));
        final String applyHost = newHost ? host : null;
        final String applyKey = key.isEmpty() ? null : key;
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.dialog_incoming_title)
                .setMessage(message.toString())
                .setCancelable(false)
                .setNegativeButton(R.string.action_ignore, null)
                .setPositiveButton(R.string.action_apply, (d, which) -> BridgeService.start(this, applyHost, applyKey))
                .create();
        dialog.setOnDismissListener(d -> {
            if (pendingSetupDialog == d) pendingSetupDialog = null;
        });
        dialog.show();
        // A window drawn over the dialog must not be able to pass a tap on to it.
        if (dialog.getWindow() != null) dialog.getWindow().getDecorView().setFilterTouchesWhenObscured(true);
        for (int which : new int[] {AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE}) {
            Button b = dialog.getButton(which);
            if (b != null) b.setFilterTouchesWhenObscured(true);
        }
        pendingSetupDialog = dialog;
    }

    private void requestLegacyScreenshotConsent() {
        if (!LegacyScreenCapture.isLegacy() || LegacyScreenCapture.ready() || Prefs.isPaused(this)) return;
        MediaProjectionManager mgr =
                (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (mgr == null) return;
        long gen = LegacyScreenCapture.beginConsent();
        legacyConsentGen = gen;
        // The system dialog must not have the agent overlay drawn over it.
        PhoneAccessibilityService.hideOverlayNow();
        redraw();
        try {
            startActivityForResult(mgr.createScreenCaptureIntent(), REQ_LEGACY_SCREENSHOT);
        } catch (Exception e) {
            // The dialog never showed; pending must not stick.
            LegacyScreenCapture.cancelConsent(gen);
            redraw();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_LEGACY_SCREENSHOT) return;
        // Starting the capture service can take a moment; keep it off the UI thread.
        new Thread(() -> {
            boolean ok = LegacyScreenCapture.onConsentResult(this, resultCode, data);
            runOnUiThread(() -> {
                Toast.makeText(this, ok ? R.string.toast_legacy_screenshot_on
                        : R.string.toast_legacy_screenshot_off, Toast.LENGTH_LONG).show();
                updateUi();
            });
        }, "droidpod-legacy-consent").start();
    }
}
