package com.fastlock.settings;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.CycleInterpolator;
import android.view.animation.TranslateAnimation;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Full lock screen (built in code, no inflation) shown in an accessibility overlay window. */
final class PinPadView extends FrameLayout {

    interface Listener {
        void onPin(String pin);

        void onCancel();

        void onInteraction();
    }

    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int BG = 0xFF0F1419;
    private static final int KEY_BG = 0x26FFFFFF;
    private static final int ACCENT = 0xFF4F9DFF;
    private static final int DOT_OFF = 0x40FFFFFF;
    private static final int GRAY = 0xFFAAB4BE;
    private static final int RED = 0xFFFF6B6B;

    private final Listener listener;
    private final float density;
    private final StringBuilder buf = new StringBuilder();
    private final TextView title;
    private final TextView msg;
    private final LinearLayout dots;
    private final LinearLayout keypad;
    private int length = 4;
    private boolean hasError;
    private String hint = "أدخل الرمز السري";
    private String normalTitle = "الإعدادات مقفولة";

    PinPadView(Context c, Listener l) {
        super(c);
        listener = l;
        density = c.getResources().getDisplayMetrics().density;
        setBackgroundColor(BG);
        setClickable(true);
        setFocusable(true);
        setFocusableInTouchMode(true);

        ScrollView sv = new ScrollView(c);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        addView(sv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(dp(16), dp(16), dp(16), dp(16));
        sv.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ImageView icon = new ImageView(c);
        icon.setImageResource(R.drawable.ic_lock);
        col.addView(icon, new LinearLayout.LayoutParams(dp(44), dp(52)));

        title = text(c, normalTitle, 22, true, 0xFFFFFFFF);
        col.addView(title, lp(14, 4));

        msg = text(c, hint, 14, false, GRAY);
        col.addView(msg, lp(0, 18));

        dots = new LinearLayout(c);
        dots.setOrientation(LinearLayout.HORIZONTAL);
        dots.setGravity(Gravity.CENTER);
        col.addView(dots, lp(0, 22));

        keypad = new LinearLayout(c);
        keypad.setOrientation(LinearLayout.VERTICAL);
        keypad.setGravity(Gravity.CENTER);
        col.addView(keypad, lp(0, 0));

        String[][] rows = {
                {"1", "2", "3"},
                {"4", "5", "6"},
                {"7", "8", "9"},
                {"إلغاء", "0", "حذف"}};
        for (String[] r : rows) {
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            for (String k : r) row.addView(makeKey(c, k));
            keypad.addView(row);
        }
        rebuildDots();
    }

    /** Custom texts (used when the pad is shown inside our own app). */
    void setLabels(String titleText, String hintText) {
        normalTitle = titleText;
        hint = hintText;
    }

    /** Reset the pad before showing it. cover=true shows only a notice (no keypad). */
    void prepare(int len, boolean cover) {
        buf.setLength(0);
        hasError = false;
        if (len != length || dots.getChildCount() != len) {
            length = len;
            rebuildDots();
        }
        updateDots();
        title.setText(cover ? "الإعدادات محظورة" : normalTitle);
        msg.setText(cover ? "افتحها من تطبيق «قفل الإعدادات» بعد إدخال الرمز" : hint);
        msg.setTextColor(GRAY);
        int vis = cover ? View.GONE : View.VISIBLE;
        dots.setVisibility(vis);
        keypad.setVisibility(vis);
    }

    /** Shown while Settings is being closed after the user pressed cancel. */
    void showClosing() {
        title.setText("جاري الإغلاق…");
        msg.setText("");
        dots.setVisibility(View.GONE);
        keypad.setVisibility(View.GONE);
    }

    void showError(String m) {
        hasError = true;
        msg.setText(m);
        msg.setTextColor(RED);
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        TranslateAnimation a = new TranslateAnimation(0, dp(10), 0, 0);
        a.setDuration(300);
        a.setInterpolator(new CycleInterpolator(3));
        dots.startAnimation(a);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (e.getAction() == KeyEvent.ACTION_UP) listener.onCancel();
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    private void press(String d) {
        if (hasError) {
            hasError = false;
            msg.setText(hint);
            msg.setTextColor(GRAY);
        }
        if (buf.length() >= length) return;
        buf.append(d);
        updateDots();
        if (buf.length() == length) {
            String pin = buf.toString();
            buf.setLength(0);
            updateDots();
            listener.onPin(pin);
        }
    }

    private void backspace() {
        if (buf.length() > 0) {
            buf.setLength(buf.length() - 1);
            updateDots();
        }
    }

    private void rebuildDots() {
        dots.removeAllViews();
        for (int i = 0; i < length; i++) {
            View v = new View(getContext());
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(14), dp(14));
            p.setMargins(dp(8), 0, dp(8), 0);
            dots.addView(v, p);
        }
        updateDots();
    }

    private void updateDots() {
        for (int i = 0; i < dots.getChildCount(); i++) {
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(i < buf.length() ? ACCENT : DOT_OFF);
            dots.getChildAt(i).setBackground(g);
        }
    }

    private View makeKey(Context c, final String label) {
        final boolean digit = label.length() == 1;
        TextView t = text(c, label, digit ? 26 : 15, false, 0xFFFFFFFF);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(digit ? KEY_BG : 0x00000000);
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(0xFF000000);
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), bg, mask));
        t.setClickable(true);
        t.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            listener.onInteraction();
            if (digit) press(label);
            else if (label.equals("حذف")) backspace();
            else listener.onCancel();
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(72), dp(72));
        p.setMargins(dp(9), dp(6), dp(9), dp(6));
        t.setLayoutParams(p);
        return t;
    }

    private LinearLayout.LayoutParams lp(int topDp, int bottomDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(WRAP, WRAP);
        p.setMargins(0, dp(topDp), 0, dp(bottomDp));
        return p;
    }

    private int dp(int v) {
        return Math.round(v * density);
    }

    private static TextView text(Context c, String s, int sp, boolean bold, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        if (bold) t.setTypeface(t.getTypeface(), Typeface.BOLD);
        return t;
    }
}
