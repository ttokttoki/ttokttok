package me.hyunseob.droidpod;

import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Lies over KakaoTalk while its friend list is read: says what happens, counts
 * the friends and has a button that ends it. It takes the touches that would
 * disturb the list, but never the focus, so KakaoTalk stays the app in front.
 */
final class ReadingCover extends FrameLayout implements TalkSheet.Watch {
    private final Kit kit;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final TextView count;
    private final LinearLayout stop;
    private WindowManager windows;
    private volatile boolean stopped;

    ReadingCover(Kit kit) {
        super(kit.act);
        this.kit = kit;
        setBackgroundColor(Kit.Tone.MINT.main);
        setClickable(true);
        LinearLayout card = kit.column();
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(kit.shape(android.graphics.Color.WHITE, 28));
        card.setPadding(kit.dp(24), kit.dp(34), kit.dp(24), kit.dp(24));
        card.addView(kit.spinner(Kit.GREEN, 40));
        TextView title = kit.title(getResources().getString(R.string.tt_cover_title), 25, Kit.INK);
        title.setGravity(Gravity.CENTER);
        card.addView(title, kit.full(22));
        count = kit.title("", 46, Kit.GREEN);
        count.setGravity(Gravity.CENTER);
        card.addView(count, kit.full(14));
        TextView text = kit.text(getResources().getString(R.string.tt_cover_text), 15.5f, Kit.MUTE, kit.medium);
        text.setGravity(Gravity.CENTER);
        card.addView(text, kit.full(14));
        stop = kit.dark(R.string.tt_cover_stop, 0, this::stop);
        card.addView(stop, kit.full(26));
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        lp.setMargins(kit.dp(22), 0, kit.dp(22), 0);
        addView(card, lp);
        show(0);
    }

    private void show(int friends) {
        count.setText(getResources().getString(R.string.tt_cover_count, friends));
        count.setVisibility(friends == 0 ? INVISIBLE : VISIBLE);
    }

    private void stop() {
        stopped = true;
        stop.setEnabled(false);
        stop.setAlpha(0.5f);
    }

    @Override
    public void found(int friends) {
        main.post(() -> show(friends));
    }

    @Override
    public boolean stopped() {
        return stopped;
    }

    /** Puts it over everything. Without it the list is read all the same, only in plain sight. */
    void cover(Context service) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        // The screen going dark would end the read.
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT);
        lp.setTitle(AgentOverlay.WINDOW_TITLE);
        if (Build.VERSION.SDK_INT >= 30) {
            lp.setFitInsetsTypes(0);
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        lp.windowAnimations = 0;
        WindowManager wm = service.getSystemService(WindowManager.class);
        try {
            wm.addView(this, lp);
            windows = wm;
        } catch (RuntimeException e) {
            Log.w("DroidPod", "talk_friends uncovered " + e.getClass().getSimpleName());
        }
    }

    void remove() {
        if (windows == null) return;
        try {
            windows.removeViewImmediate(this);
        } catch (IllegalArgumentException alreadyRemoved) {
            // Android may have taken the service's windows down first.
        }
        windows = null;
    }
}
