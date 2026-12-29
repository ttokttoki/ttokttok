package me.hyunseob.droidpod;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.function.BooleanSupplier;

/**
 * Something the owner does outside the app: signing in or allowing Funnel on
 * tailscale.com, or turning a permission on in the phone's settings. Once it is
 * done the app comes back by itself, so that nobody is left on a page that has
 * nothing more to do.
 *
 * <p>A web page opens as a browser tab over the app (a Custom Tab, which every
 * browser that has none opens as an ordinary page), and closes on the way back.
 */
final class Errand {
    /** Asks for a Custom Tab; its value may be null. androidx.browser does the same. */
    static final String SESSION = "android.support.customtabs.extra.SESSION";
    private static final String TOOLBAR = "android.support.customtabs.extra.TOOLBAR_COLOR";
    private static final String TITLE = "android.support.customtabs.extra.TITLE_VISIBILITY";
    private static final long POLL_MS = 500;
    /** Long enough to read "success" on the page. */
    private static final long READ_MS = 1_200;
    /** Later than this, the owner has long gone on to something else. */
    private static final long LIMIT_MS = 10 * 60_000;

    private static final Handler main = new Handler(Looper.getMainLooper());

    private Errand() {
    }

    static Intent page(String url, int color) {
        Bundle session = new Bundle();
        session.putBinder(SESSION, null);
        return new Intent(Intent.ACTION_VIEW, Uri.parse(url)).putExtras(session)
                .putExtra(TOOLBAR, color).putExtra(TITLE, 1);
    }

    /** Waits for a page on tailscale.com: for the sign-in, or for Funnel to be allowed. */
    static void awaitWeb(Context ctx, boolean login) {
        long child = BridgeState.get().childStartedAt;
        // A restart of tsfunnel empties both as well, and says nothing about the page.
        await(ctx, () -> {
            BridgeState st = BridgeState.get();
            return (login ? st.authUrl : st.setupError).isEmpty();
        }, () -> BridgeState.get().childStartedAt != child);
    }

    /** Brings the app back once it is done. A new errand replaces the one before. */
    static void await(Context ctx, BooleanSupplier done, BooleanSupplier stale) {
        cancel();
        Context app = ctx.getApplicationContext();
        long until = SystemClock.elapsedRealtime() + LIMIT_MS;
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (stale.getAsBoolean() || SystemClock.elapsedRealtime() > until) return;
                if (done.getAsBoolean()) main.postDelayed(() -> back(app), READ_MS);
                else main.postDelayed(this, POLL_MS);
            }
        }, POLL_MS);
    }

    /** The owner came back without waiting. */
    static void cancel() {
        main.removeCallbacksAndMessages(null);
    }

    private static void back(Context app) {
        try {
            app.startActivity(new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        } catch (RuntimeException ignored) {} // The owner can still come back alone.
    }
}
