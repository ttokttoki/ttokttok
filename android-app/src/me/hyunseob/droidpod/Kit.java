package me.hyunseob.droidpod;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;

/**
 * The parts the app's screens are made of. Each area of the app has one
 * colour: its header is that colour, what lies behind the white cards is a
 * very light shade of it. Nothing here knows what a screen is about.
 */
final class Kit {
    static final int INK = 0xFF0B2239;
    static final int MUTE = 0xFF52667A;
    static final int LEMON_COLOR = 0xFFFFE24B;
    static final int GREEN = 0xFF0A7A55;
    static final int RED = 0xFFC4312B;
    static final int OFF = 0xFFB9C6D1;

    /** One area's colours: header, big picture in it, what is behind the cards, small tiles. */
    enum Tone {
        SKY(0xFF74D2FF, 0xFF4FBEF5, 0xFFEDF7FD, 0xFFD9F3FF),
        LILAC(0xFFC9BDFF, 0xFFAD9DF7, 0xFFF4F1FE, 0xFFE7E0FF),
        MINT(0xFF86E3BE, 0xFF5CCDA1, 0xFFEDF9F3, 0xFFD3F5E6),
        LEMON(0xFFFFE24B, 0xFFF4C81E, 0xFFFFFAE2, 0xFFFFF0A3),
        CORAL(0xFFFFB59E, 0xFFF8957A, 0xFFFFF3EE, 0xFFFFDDD1),
        INK_ON_INK(0xFF0B2239, 0xFF1D3A58, 0xFF0B2239, 0xFF1D3A58);

        final int main;
        final int art;
        final int back;
        final int tile;

        Tone(int main, int art, int back, int tile) {
            this.main = main;
            this.art = art;
            this.back = back;
            this.tile = tile;
        }
    }

    final Activity act;
    private final float density;
    final Typeface medium;
    final Typeface bold;
    final Typeface black;

    Kit(Activity act) {
        this.act = act;
        density = act.getResources().getDisplayMetrics().density;
        medium = act.getResources().getFont(R.font.pretendard_medium);
        bold = act.getResources().getFont(R.font.pretendard_bold);
        black = act.getResources().getFont(R.font.pretendard_black);
    }

    int dp(float v) {
        return Math.round(v * density);
    }

    // ---- Text and pictures ---------------------------------------------------

    TextView text(CharSequence value, float sp, int color, Typeface face) {
        TextView t = new TextView(act);
        t.setText(value);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(face);
        t.setIncludeFontPadding(false);
        t.setLineSpacing(0, 1.24f);
        // Korean breaks between words here, not in the middle of one.
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            t.setLineBreakWordStyle(android.graphics.text.LineBreakConfig.LINE_BREAK_WORD_STYLE_PHRASE);
        }
        return t;
    }

    TextView title(CharSequence value, float sp, int color) {
        TextView t = text(value, sp, color, black);
        t.setLetterSpacing(-0.03f);
        t.setLineSpacing(0, 1.16f);
        t.setAccessibilityHeading(true);
        return t;
    }

    /** A line above a group of cards. */
    TextView groupTitle(int words) {
        TextView t = text(act.getString(words), 14.5f, INK, bold);
        t.setPadding(dp(6), dp(8), dp(6), dp(9));
        t.setAccessibilityHeading(true);
        return t;
    }

    ImageView icon(int drawable, int color, float size) {
        ImageView v = new ImageView(act);
        v.setImageResource(drawable);
        if (color != 0) v.setImageTintList(ColorStateList.valueOf(color));
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        return v;
    }

    ProgressBar spinner(int color, float size) {
        ProgressBar p = new ProgressBar(act, null, android.R.attr.progressBarStyleSmall);
        p.setIndeterminateTintList(ColorStateList.valueOf(color));
        p.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        return p;
    }

    GradientDrawable shape(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    Drawable touchable(int color, float radius) {
        boolean dark = Color.luminance(color) < 0.3f && Color.alpha(color) > 0;
        return new RippleDrawable(ColorStateList.valueOf(dark ? 0x33FFFFFF : 0x1A0B2239),
                shape(color, radius), shape(Color.WHITE, radius));
    }

    // ---- Layout --------------------------------------------------------------

    LinearLayout column() {
        LinearLayout l = new LinearLayout(act);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    LinearLayout line() {
        LinearLayout l = new LinearLayout(act);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    LinearLayout.LayoutParams full(float top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(top);
        return lp;
    }

    LinearLayout.LayoutParams wrap(float left) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(dp(left));
        return lp;
    }

    static LinearLayout.LayoutParams rest() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    /** Takes what height is left, so that what follows sits at the bottom. */
    View spring() {
        View v = new View(act);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(8), 1f));
        return v;
    }

    /** A white card around rows. */
    LinearLayout card(View... rows) {
        LinearLayout c = column();
        c.setBackground(shape(Color.WHITE, 22));
        c.setClipToOutline(true);
        c.setPadding(0, dp(5), 0, dp(5));
        for (View r : rows) {
            if (r != null) c.addView(r);
        }
        LinearLayout.LayoutParams lp = full(0);
        lp.bottomMargin = dp(10);
        c.setLayoutParams(lp);
        return c;
    }

    // ---- Rows ----------------------------------------------------------------

    /** A row: a tile with an icon, a title, a line under it, and what stands at the end. */
    LinearLayout row(Tone tone, int icon, CharSequence title, CharSequence sub, View end, Runnable tap) {
        LinearLayout r = line();
        r.setMinimumHeight(dp(64));
        r.setPadding(dp(14), dp(10), dp(14), dp(10));
        r.addView(tile(icon, tone.tile, INK));
        LinearLayout words = column();
        TextView t = text(title, 16, INK, bold);
        words.addView(t);
        if (!TextUtils.isEmpty(sub)) words.addView(text(sub, 13.5f, MUTE, medium), full(3));
        LinearLayout.LayoutParams wlp = rest();
        wlp.setMarginStart(dp(13));
        wlp.setMarginEnd(end == null ? 0 : dp(10));
        r.addView(words, wlp);
        if (end != null) r.addView(end);
        if (tap != null) {
            r.setBackground(new RippleDrawable(ColorStateList.valueOf(0x140B2239), null, new ColorDrawable(Color.WHITE)));
            r.setOnClickListener(v -> tap.run());
        }
        return r;
    }

    /** The same row with its tile in the dark colour: the one thing to do now. */
    LinearLayout hotRow(int icon, CharSequence title, CharSequence sub, View end, Runnable tap) {
        LinearLayout r = row(Tone.SKY, icon, title, sub, end, tap);
        r.removeViewAt(0);
        r.addView(tile(icon, INK, Color.WHITE), 0);
        return r;
    }

    /** A row with a switch. The whole row takes the tap. */
    LinearLayout switchRow(Tone tone, int icon, CharSequence title, CharSequence sub, boolean on,
                           java.util.function.Consumer<Boolean> changed) {
        Switch s = toggle(on, false);
        s.setContentDescription(title);
        s.setOnCheckedChangeListener((v, now) -> changed.accept(now));
        return row(tone, icon, title, sub, s, s::toggle);
    }

    FrameLayout tile(int icon, int back, int front) {
        FrameLayout f = new FrameLayout(act);
        f.setBackground(shape(back, 14));
        f.addView(icon(icon, front, 22), new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        return f;
    }

    View next() {
        return icon(R.drawable.tt_next, INK, 20);
    }

    View check() {
        ImageView v = icon(R.drawable.tt_check, GREEN, 22);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        v.setContentDescription(act.getString(R.string.tt_shot_on));
        return v;
    }

    TextView pill(int words, int back, int front) {
        TextView t = text(act.getString(words), 13.5f, front, bold);
        t.setBackground(shape(back, 99));
        t.setPadding(dp(13), dp(7), dp(13), dp(7));
        return t;
    }

    /** A small button at the end of a row. */
    TextView chip(int words, Tone tone, Runnable tap) {
        TextView t = text(act.getString(words), 14.5f, INK, bold);
        t.setBackground(touchable(tone.tile, 13));
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), 0, dp(16), 0);
        t.setMinHeight(dp(44));
        if (tap != null) t.setOnClickListener(v -> tap.run());
        role(t);
        return t;
    }

    Switch toggle(boolean on, boolean onDark) {
        Switch s = new Switch(act);
        s.setShowText(false);
        int[] checked = {android.R.attr.state_checked};
        StateListDrawable thumb = new StateListDrawable();
        thumb.addState(checked, knob(onDark ? INK : Color.WHITE));
        thumb.addState(new int[0], knob(Color.WHITE));
        StateListDrawable track = new StateListDrawable();
        track.addState(checked, rail(onDark ? LEMON_COLOR : INK));
        track.addState(new int[0], rail(onDark ? 0xFF6C8197 : OFF));
        s.setThumbDrawable(thumb);
        s.setTrackDrawable(track);
        // After the drawables: they take the state from this change.
        s.setChecked(on);
        s.setSwitchMinWidth(dp(50));
        s.setMinHeight(dp(48));
        s.setBackground(null);
        s.setLayoutParams(wrap(0));
        return s;
    }

    private Drawable knob(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        g.setSize(dp(24), dp(24));
        // Not an InsetDrawable: Switch takes its insets off the rail as well.
        LayerDrawable layers = new LayerDrawable(new Drawable[]{g});
        layers.setLayerInset(0, dp(3), dp(3), dp(3), dp(3));
        return layers;
    }

    private Drawable rail(int color) {
        GradientDrawable g = shape(color, 99);
        g.setSize(dp(50), dp(30));
        return g;
    }

    // ---- Buttons -------------------------------------------------------------

    /** The wide button at the bottom of a screen. icon 0 is none. */
    LinearLayout button(CharSequence words, int icon, int back, int front, Runnable tap) {
        LinearLayout b = line();
        b.setGravity(Gravity.CENTER);
        b.setMinimumHeight(dp(58));
        b.setPadding(dp(18), dp(10), dp(18), dp(10));
        b.setBackground(touchable(back, 18));
        if (icon != 0) {
            View i = icon(icon, front, 22);
            ((LinearLayout.LayoutParams) i.getLayoutParams()).setMarginEnd(dp(8));
            b.addView(i);
        }
        TextView t = text(words, 17, front, bold);
        t.setGravity(Gravity.CENTER);
        b.addView(t);
        b.setLayoutParams(full(0));
        if (tap == null) {
            b.setAlpha(0.45f);
            b.setEnabled(false);
        } else {
            b.setOnClickListener(v -> tap.run());
        }
        role(b);
        return b;
    }

    LinearLayout dark(int words, int icon, Runnable tap) {
        return button(act.getString(words), icon, INK, Color.WHITE, tap);
    }

    LinearLayout lemon(int words, int icon, Runnable tap) {
        return button(act.getString(words), icon, LEMON_COLOR, INK, tap);
    }

    /** A few words that can be tapped, without a box around them. */
    TextView link(int words, int color, Runnable tap) {
        TextView t = text(act.getString(words), 14.5f, color, bold);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(48));
        t.setPadding(dp(10), 0, dp(10), 0);
        t.setBackground(touchable(Color.TRANSPARENT, 12));
        t.setOnClickListener(v -> tap.run());
        role(t);
        return t;
    }

    static void role(View v) {
        v.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo n) {
                super.onInitializeAccessibilityNodeInfo(host, n);
                n.setClassName(android.widget.Button.class.getName());
            }
        });
    }

    /** Two or more choices in one bar; the chosen one is dark. */
    LinearLayout segments(int[] words, int chosen, java.util.function.IntConsumer pick) {
        LinearLayout bar = line();
        bar.setBackground(shape(0x8CFFFFFF, 16));
        bar.setPadding(dp(4), dp(4), dp(4), dp(4));
        for (int i = 0; i < words.length; i++) {
            int me = i;
            TextView t = text(act.getString(words[i]), 15, i == chosen ? Color.WHITE : INK, bold);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(dp(44));
            t.setBackground(touchable(i == chosen ? INK : Color.TRANSPARENT, 12));
            t.setSelected(i == chosen);
            t.setOnClickListener(v -> pick.accept(me));
            role(t);
            bar.addView(t, rest());
        }
        return bar;
    }

    EditText search(int hint) {
        EditText e = new EditText(act);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setImeOptions(EditorInfo.IME_ACTION_DONE);
        e.setHint(hint);
        e.setHintTextColor(MUTE);
        e.setTextColor(INK);
        e.setTextSize(15.5f);
        e.setTypeface(medium);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        e.setBackground(shape(Color.WHITE, 16));
        Drawable glass = act.getDrawable(R.drawable.tt_search).mutate();
        glass.setTint(MUTE);
        glass.setBounds(0, 0, dp(20), dp(20));
        e.setCompoundDrawablesRelative(glass, null, null, null);
        e.setCompoundDrawablePadding(dp(9));
        e.setPadding(dp(14), 0, dp(14), 0);
        e.setMinHeight(dp(50));
        e.setLayoutParams(full(0));
        return e;
    }

    // ---- Sheets --------------------------------------------------------------

    /** A question that comes up from the bottom. The first button does it, the second leaves things as they are. */
    Dialog ask(int picture, CharSequence title, CharSequence body, CharSequence yes, Runnable run) {
        ImageView p = null;
        if (picture != 0) {
            p = icon(picture, 0, 0);
            p.setLayoutParams(new LinearLayout.LayoutParams(dp(54), dp(78)));
        }
        return ask(p, title, body, yes, 0xFFD23B34, run);
    }

    Dialog ask(View picture, CharSequence title, CharSequence body, CharSequence yes, int color, Runnable run) {
        Dialog d = new Dialog(act, R.style.Sheet);
        LinearLayout box = column();
        GradientDrawable back = new GradientDrawable();
        back.setColor(Color.WHITE);
        float r = dp(28);
        back.setCornerRadii(new float[] {r, r, r, r, 0, 0, 0, 0});
        box.setBackground(back);
        box.setPadding(dp(22), dp(26), dp(22), dp(16));
        if (picture != null) {
            ((LinearLayout.LayoutParams) picture.getLayoutParams()).bottomMargin = dp(18);
            box.addView(picture);
        }
        box.addView(title(title, 24, INK));
        box.addView(text(body, 15.5f, MUTE, medium), full(10));
        box.addView(button(yes, 0, color, Color.WHITE, () -> {
            d.dismiss();
            run.run();
        }), full(22));
        box.addView(button(act.getString(R.string.tt_cancel), 0, 0xFFF3F7FA, INK, d::dismiss), full(8));
        // A window drawn over the question must not be able to pass a tap on to it.
        box.setFilterTouchesWhenObscured(true);
        for (int i = 0; i < box.getChildCount(); i++) box.getChildAt(i).setFilterTouchesWhenObscured(true);
        android.widget.ScrollView scroll = new android.widget.ScrollView(act);
        scroll.addView(box);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            box.setPadding(dp(22), dp(26), dp(22), dp(16) + insets.getSystemWindowInsetBottom());
            return insets;
        });
        d.setContentView(scroll);
        Window w = d.getWindow();
        w.setGravity(Gravity.BOTTOM);
        w.setLayout(Math.min(dp(600), act.getResources().getDisplayMetrics().widthPixels),
                WindowManager.LayoutParams.WRAP_CONTENT);
        d.show();
        return d;
    }

    /** What to look for in the phone's settings: this app's row, which blinks a few times and turns on. */
    View switchHint() {
        LinearLayout row = line();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(10), dp(16), dp(10));
        GradientDrawable back = shape(0xFFF3F7FA, 18);
        row.setBackground(back);
        ImageView app = new ImageView(act);
        app.setImageResource(R.mipmap.ic_launcher);
        row.addView(app, new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView name = text(act.getString(R.string.app_name), 17, INK, bold);
        LinearLayout.LayoutParams lp = rest();
        lp.setMarginStart(dp(14));
        row.addView(name, lp);
        Switch s = toggle(false, false);
        s.setClickable(false);
        s.setFocusable(false);
        row.addView(s);
        row.setLayoutParams(full(0));
        // A picture. The words under it say the same.
        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        ValueAnimator blink = ValueAnimator.ofArgb(0xFFF3F7FA, LEMON_COLOR);
        blink.setDuration(420);
        blink.setStartDelay(350);
        blink.setRepeatMode(ValueAnimator.REVERSE);
        blink.setRepeatCount(6); // Ends lit.
        blink.addUpdateListener(a -> back.setColor((int) a.getAnimatedValue()));
        blink.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator a) {
                back.setColor(LEMON_COLOR);
                s.setChecked(true);
            }
        });
        row.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                blink.start();
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                blink.cancel();
            }
        });
        return row;
    }

    /**
     * The six digits in boxes. One view that says them as one text, the way
     * Prefs.redactPairingCode looks for them, not six views with one digit each.
     */
    final class CodeView extends View {
        private final String digits;
        private final Paint box = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint number = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF at = new RectF();

        CodeView(String code) {
            super(act);
            digits = code.replace(" ", "");
            setContentDescription(code);
            box.setColor(Color.WHITE);
            number.setColor(INK);
            number.setTypeface(black);
            number.setTextAlign(Paint.Align.CENTER);
            number.setTextSize(dp(30));
        }

        @Override
        protected void onMeasure(int w, int h) {
            setMeasuredDimension(MeasureSpec.getSize(w), dp(62));
        }

        @Override
        protected void onDraw(Canvas c) {
            int n = digits.length();
            float gap = dp(6);
            float middle = dp(8);
            float width = Math.min(dp(44), (getWidth() - gap * (n - 1) - middle) / n);
            float x = (getWidth() - width * n - gap * (n - 1) - middle) / 2;
            Paint.FontMetrics f = number.getFontMetrics();
            float base = getHeight() / 2f - (f.ascent + f.descent) / 2;
            for (int i = 0; i < n; i++) {
                if (i == n / 2) x += middle;
                at.set(x, 0, x + width, getHeight());
                c.drawRoundRect(at, dp(13), dp(13), box);
                c.drawText(digits, i, i + 1, x + width / 2, base, number);
                x += width + gap;
            }
        }
    }
}
