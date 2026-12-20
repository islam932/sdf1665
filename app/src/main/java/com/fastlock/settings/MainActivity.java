package com.fastlock.settings;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** Setup screen. It is behind the same PIN as Settings, so nobody can change the PIN or modes. */
public class MainActivity extends Activity implements PinPadView.Listener {

    private static final int BG = 0xFF0F1419;
    private static final int CARD = 0xFF1A222C;
    private static final int ACCENT = 0xFF4F9DFF;
    private static final int GRAY = 0xFFAAB4BE;
    private static final int GREEN = 0xFF4CD08A;
    private static final int RED = 0xFFFF6B6B;
    private static final int DARK_BTN = 0xFF2B3744;
    private static final long GRACE_MS = 15_000;

    private static boolean sessionOk;
    private static long leftAt;

    private PinPadView gate;
    private float density;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        density = getResources().getDisplayMetrics().density;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (sessionOk && leftAt != 0 && SystemClock.elapsedRealtime() - leftAt > GRACE_MS) {
            sessionOk = false;
        }
        leftAt = 0;
        if (Prefs.hasPin(this) && !sessionOk) showGate();
        else showMain();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (!isChangingConfigurations()) leftAt = SystemClock.elapsedRealtime();
    }

    // ------------------------------------------------------------------ PIN gate

    private void showGate() {
        if (gate == null) gate = new PinPadView(this, this);
        gate.setLabels("قفل الإعدادات", "أدخل الرمز للدخول");
        gate.prepare(Prefs.pinLength(this), false);
        if (gate.getParent() != null) ((ViewGroup) gate.getParent()).removeView(gate);
        setContentView(gate);
        gate.requestFocus();
    }

    @Override
    public void onPin(String pin) {
        String err = Prefs.verify(this, pin);
        if (err == null) {
            sessionOk = true;
            showMain();
        } else {
            gate.showError(err);
        }
    }

    @Override
    public void onCancel() {
        finish();
    }

    @Override
    public void onInteraction() {
    }

    // ------------------------------------------------------------------ main screen

    private void showMain() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        sv.setFillViewport(true);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(28), dp(20), dp(28));
        sv.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        col.addView(tv("🔒 قفل الإعدادات", 26, 0xFFFFFFFF, true), lp(0, 4));
        col.addView(tv("يقفل تطبيق الإعدادات برمز سري في نفس لحظة فتحه", 14, GRAY, false), lp(0, 18));

        // status
        boolean on = LockService.instance != null;
        boolean hasPin = Prefs.hasPin(this);
        LinearLayout st = card();
        st.addView(tv((on ? "✅ " : "❌ ") + "الخدمة " + (on ? "شغالة" : "مش شغالة"),
                16, on ? GREEN : RED, true), lp(0, 6));
        st.addView(tv((hasPin ? "✅ " : "❌ ") + (hasPin ? "الرمز متسجّل" : "لسه مفيش رمز، من غيره القفل مش هيشتغل"),
                16, hasPin ? GREEN : RED, true), lp(0, 0));
        if (!on) {
            st.addView(btn("تفعيل الخدمة", ACCENT, v -> enableService()), lp(14, 0));
        }
        col.addView(st, lp(0, 14));

        // PIN
        LinearLayout pc = card();
        pc.addView(tv(hasPin ? "تغيير الرمز" : "اختار الرمز", 17, 0xFFFFFFFF, true), lp(0, 8));
        final EditText p1 = pinField("الرمز (من 4 لـ 8 أرقام)");
        final EditText p2 = pinField("تأكيد الرمز");
        pc.addView(p1, lp(0, 8));
        pc.addView(p2, lp(0, 12));
        pc.addView(btn("حفظ الرمز", ACCENT, v -> savePin(p1.getText().toString(), p2.getText().toString())),
                lp(0, 0));
        col.addView(pc, lp(0, 14));

        // modes
        LinearLayout mc = card();
        mc.addView(tv("الوضع", 17, 0xFFFFFFFF, true), lp(0, 8));
        Switch early = sw("تغطية مبكرة", Prefs.isEarly(this));
        early.setOnCheckedChangeListener((b, c) -> Prefs.setEarly(this, c));
        mc.addView(early, lp(0, 2));
        mc.addView(tv("تظهر شاشة القفل أول ما تضغط على أيقونة الإعدادات، قبل ما الإعدادات نفسها تفتح.",
                12, GRAY, false), lp(0, 12));
        Switch strict = sw("الوضع الصارم", Prefs.isStrict(this));
        strict.setOnCheckedChangeListener((b, c) -> Prefs.setStrict(this, c));
        mc.addView(strict, lp(0, 2));
        mc.addView(tv("بدل شاشة الرمز: الإعدادات تتقفل وتتشال فورًا، وتفتحها بس من الزرار اللي تحت بعد الرمز.",
                12, GRAY, false), lp(0, 0));
        col.addView(mc, lp(0, 14));

        col.addView(btn("فتح الإعدادات", DARK_BTN, v -> openSettings()), lp(0, 10));
        col.addView(btn("استثناء من توفير البطارية", DARK_BTN, v -> openBatterySettings()), lp(0, 16));

        col.addView(tv("التطبيق من غير صلاحية إنترنت، ومبيسجلش ولا بيقرا أي محتوى. بيراقب بس اسم التطبيق اللي اتفتح.",
                12, GRAY, false), lp(0, 0));

        setContentView(sv);
    }

    private void savePin(String a, String b) {
        if (a.length() < 4) {
            toast("الرمز لازم يكون 4 أرقام على الأقل");
            return;
        }
        if (!a.equals(b)) {
            toast("الرمزين مش متطابقين");
            return;
        }
        Prefs.setPin(this, a);
        Prefs.resetFails(this);
        sessionOk = true;
        toast("اتحفظ الرمز ✅");
        showMain();
    }

    private void enableService() {
        LockService.enableGraceUntil = System.currentTimeMillis() + 3 * 60_000L;
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            toast("دوّر على «قفل الإعدادات» وفعّله");
        } catch (RuntimeException e) {
            toast("مقدرتش أفتح إعدادات الوصول");
        }
    }

    private void openSettings() {
        LockService.allowUntil = System.currentTimeMillis() + 6000;
        Intent i = new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Prefs.isStrict(this)) {
            // fresh task that is kept out of the recent-apps list
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
        }
        try {
            startActivity(i);
        } catch (RuntimeException e) {
            toast("مقدرتش أفتح الإعدادات");
        }
    }

    private void openBatterySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            toast("اختار «كل التطبيقات» وبعدين «قفل الإعدادات» وخليه «بدون قيود»");
        } catch (RuntimeException e) {
            toast("افتح البطارية من الإعدادات وضيف التطبيق في «تطبيقات لا تنام أبدًا»");
        }
    }

    // ------------------------------------------------------------------ small view helpers

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private int dp(int v) {
        return Math.round(v * density);
    }

    private LinearLayout.LayoutParams lp(int topDp, int bottomDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(0, dp(topDp), 0, dp(bottomDp));
        return p;
    }

    private TextView tv(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        return t;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(16), dp(16), dp(16));
        GradientDrawable g = new GradientDrawable();
        g.setColor(CARD);
        g.setCornerRadius(dp(16));
        c.setBackground(g);
        return c;
    }

    private Button btn(String label, int color, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTextColor(0xFFFFFFFF);
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(12));
        b.setBackground(g);
        b.setOnClickListener(l);
        return b;
    }

    private Switch sw(String label, boolean checked) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setTextSize(15);
        s.setTextColor(0xFFFFFFFF);
        s.setChecked(checked);
        return s;
    }

    private EditText pinField(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(GRAY);
        e.setTextColor(0xFFFFFFFF);
        e.setGravity(Gravity.CENTER);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(8)});
        e.setSingleLine(true);
        return e;
    }
}
