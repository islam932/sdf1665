package com.fastlock.settings;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Watches for the Settings app. The moment its window appears, a ready-made lock screen is added
 * on top of it (accessibility overlay: no extra permission and no activity start-up cost).
 *
 * Two modes:
 *  - normal: PIN pad over Settings.
 *  - strict: grey cover + Settings is closed right away (BACK presses until it leaves the screen).
 *
 * "Early cover": a tap on the Settings icon (launcher / quick-settings gear / recents card) is seen
 * a little before Settings' own window exists, so the cover can already be up during the launch
 * animation.
 */
public class LockService extends AccessibilityService implements PinPadView.Listener {

    static final String SETTINGS_PKG = "com.android.settings";
    private static final String SYSTEMUI = "com.android.systemui";

    /** Apps opened from inside Settings: moving to them does not count as leaving Settings. */
    private static final String[] LINKED = {
            "com.android.settings.intelligence",
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
            "com.samsung.android.biometrics.app.setting",
            "com.samsung.android.lool",
            "com.samsung.android.app.cocktailbarservice"
    };

    private static final long PENDING_MS = 1500;
    private static final long CLOSE_STEP_MS = 110;
    private static final int MAX_CLOSE_STEPS = 8;

    /** The running service (null when it is off). Same process as MainActivity. */
    static volatile LockService instance;
    /** Set by MainActivity right before it opens Settings for a user who already gave the PIN. */
    static volatile long allowUntil;
    /** Set when the user taps "enable service": they are inside Settings right now, let them be. */
    static volatile long enableGraceUntil;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final Set<String> homePkgs = new HashSet<>();

    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private PinPadView pad;

    private boolean attached;
    private boolean warmAttached;
    private boolean coverMode;
    private boolean unlocked;
    private boolean pending;
    private boolean closing;
    private int closeSteps;
    private String lastPkg = "";
    private String settingsLabel = "";

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        pad = new PinPadView(this, this);
        refreshLabels();
        unlocked = System.currentTimeMillis() < enableGraceUntil;

        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_USER_PRESENT);
        f.addAction(Intent.ACTION_LOCALE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(receiver, f);
        }

        // Pay the one-time cost of the first overlay (render thread, glyph caches) now, invisibly.
        h.postDelayed(this::warmUp, 400);
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(Intent intent) {
        cleanup();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        cleanup();
        super.onDestroy();
    }

    private void cleanup() {
        instance = null;
        h.removeCallbacksAndMessages(null);
        hideOverlay();
        removeWarm();
        try {
            unregisterReceiver(receiver);
        } catch (RuntimeException ignored) {
        }
    }

    // ------------------------------------------------------------------ events

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null) return;
        CharSequence p = e.getPackageName();
        if (p == null) return;
        int type = e.getEventType();
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            CharSequence c = e.getClassName();
            onWindow(p.toString(), c == null ? "" : c.toString());
        } else if (type == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            onClick(p.toString(), e);
        }
    }

    private void onWindow(String pkg, String cls) {
        if (SETTINGS_PKG.equals(pkg)) {
            onSettings();
            return;
        }
        if (isTransient(pkg, cls)) return;
        // The early cover is waiting for Settings' own window: launcher windows in between are
        // part of the launch. (A wrong guess is removed by pendingTimeout.)
        if (pending && attached) return;
        // The user is somewhere else now (home, another app, our own app...): lock again.
        lastPkg = pkg;
        unlocked = false;
        if (attached) hideOverlay();
    }

    private void onSettings() {
        lastPkg = SETTINGS_PKG;
        if (!Prefs.hasPin(this)) return;                       // nothing to check against yet

        if (System.currentTimeMillis() < allowUntil) {         // opened from our app after the PIN
            allowUntil = 0;
            unlocked = true;
            if (attached) hideOverlay();
            return;
        }
        if (unlocked) return;                                  // already passed, ignore its sub-windows

        boolean strict = Prefs.isStrict(this);
        if (attached) {                                        // early cover is already up
            pending = false;
            h.removeCallbacks(pendingTimeout);
            if (strict) startClosing();
            return;
        }
        showOverlay(strict);
        if (strict) startClosing();
    }

    /** Tap on a "Settings" icon in the launcher / quick-settings / recents. */
    private void onClick(String pkg, AccessibilityEvent e) {
        if (unlocked || attached || settingsLabel.isEmpty()) return;
        if (!pkg.equals(SYSTEMUI) && !isHome(pkg)) return;
        if (!Prefs.isEarly(this) || !Prefs.hasPin(this)) return;
        if (!hasLabel(e)) return;
        pending = true;
        showOverlay(Prefs.isStrict(this));
        h.removeCallbacks(pendingTimeout);
        h.postDelayed(pendingTimeout, PENDING_MS);
    }

    private boolean hasLabel(AccessibilityEvent e) {
        CharSequence d = e.getContentDescription();
        if (d != null && settingsLabel.equalsIgnoreCase(d.toString().trim())) return true;
        List<CharSequence> t = e.getText();
        if (t != null) {
            for (CharSequence c : t) {
                if (c != null && settingsLabel.equalsIgnoreCase(c.toString().trim())) return true;
            }
        }
        return false;
    }

    /** Windows that appear on top of Settings without meaning "the user left it". */
    private boolean isTransient(String pkg, String cls) {
        if (pkg.equals(getPackageName())) {
            // our lock screen is ignored, but our own app screen counts as leaving Settings
            return !MainActivity.class.getName().equals(cls);
        }
        if (pkg.equals(SYSTEMUI) || pkg.equals("android")) return true;
        boolean framework = cls.startsWith("android.") || cls.startsWith("androidx.")
                || cls.startsWith("com.android.internal.");
        if (framework && !cls.endsWith("Activity")) return true;   // dialogs, popups, panels
        for (String s : LINKED) {
            if (s.equals(pkg)) return true;
        }
        return isIme(pkg);
    }

    private boolean isIme(String pkg) {
        String s = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_INPUT_METHODS);
        if (s == null) return false;
        for (String id : s.split(":")) {
            if (id.startsWith(pkg + "/")) return true;
        }
        return false;
    }

    private boolean isHome(String pkg) {
        return homePkgs.contains(pkg) || pkg.contains("launcher");
    }

    private void refreshLabels() {
        try {
            PackageManager pm = getPackageManager();
            settingsLabel = pm.getApplicationLabel(pm.getApplicationInfo(SETTINGS_PKG, 0)).toString().trim();
        } catch (Exception e) {
            settingsLabel = "";
        }
        homePkgs.clear();
        try {
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            List<ResolveInfo> list = getPackageManager().queryIntentActivities(home, 0);
            for (ResolveInfo r : list) {
                if (r.activityInfo == null) continue;
                String pkg = r.activityInfo.packageName;
                // Settings itself declares a fallback HOME activity: never treat it as a launcher.
                if (!SETTINGS_PKG.equals(pkg)) homePkgs.add(pkg);
            }
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ overlay

    private WindowManager.LayoutParams params(boolean focusable, boolean ghost) {
        int flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
        if (!focusable) flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        if (ghost) {
            flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        }
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                flags,
                ghost ? PixelFormat.TRANSLUCENT : PixelFormat.OPAQUE);
        p.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        p.alpha = ghost ? 0f : 1f;
        p.setTitle("SettingsLock");
        return p;
    }

    /** cover=false: PIN pad (takes focus so BACK works). cover=true: notice only, no focus. */
    private void showOverlay(boolean cover) {
        if (attached || wm == null || pad == null) return;
        removeWarm();
        coverMode = cover;
        pad.prepare(Prefs.pinLength(this), cover);
        lp = params(!cover, false);
        try {
            wm.addView(pad, lp);
            attached = true;
        } catch (RuntimeException ex) {
            // Could not draw the cover: at least throw the user out of Settings.
            performGlobalAction(GLOBAL_ACTION_HOME);
        }
    }

    private void hideOverlay() {
        h.removeCallbacks(pendingTimeout);
        h.removeCallbacks(closeStep);
        pending = false;
        closing = false;
        if (!attached) return;
        attached = false;
        try {
            wm.removeViewImmediate(pad);
        } catch (RuntimeException ignored) {
        }
    }

    private void warmUp() {
        if (attached || warmAttached || wm == null || pad == null) return;
        try {
            pad.prepare(Prefs.pinLength(this), false);
            wm.addView(pad, params(false, true));
            warmAttached = true;
            h.postDelayed(this::removeWarm, 300);
        } catch (RuntimeException ignored) {
        }
    }

    private void removeWarm() {
        if (!warmAttached) return;
        warmAttached = false;
        try {
            wm.removeViewImmediate(pad);
        } catch (RuntimeException ignored) {
        }
    }

    private final Runnable pendingTimeout = new Runnable() {
        @Override
        public void run() {
            // The tap was not a Settings launch after all: take the cover away.
            if (pending && attached && !closing) hideOverlay();
        }
    };

    // ------------------------------------------------------------------ closing Settings

    /**
     * Presses BACK until Settings leaves the screen. If it does not leave in time, goes Home.
     * The cover must not take focus here, otherwise the BACK key would hit the cover instead.
     */
    private void startClosing() {
        if (closing) return;
        closing = true;
        closeSteps = 0;
        pending = false;
        h.removeCallbacks(pendingTimeout);
        if (attached) {
            if (!coverMode) pad.showClosing();
            lp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            try {
                wm.updateViewLayout(pad, lp);
            } catch (RuntimeException ignored) {
            }
        }
        h.postDelayed(closeStep, 60);
    }

    private final Runnable closeStep = new Runnable() {
        @Override
        public void run() {
            if (!closing) return;
            if (!SETTINGS_PKG.equals(lastPkg)) {
                hideOverlay();
                return;
            }
            if (closeSteps >= MAX_CLOSE_STEPS) {
                performGlobalAction(GLOBAL_ACTION_HOME);
                lastPkg = "";
                h.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        hideOverlay();
                    }
                }, 350);
                return;
            }
            closeSteps++;
            performGlobalAction(GLOBAL_ACTION_BACK);
            h.postDelayed(this, CLOSE_STEP_MS);
        }
    };

    // ------------------------------------------------------------------ PinPadView.Listener

    @Override
    public void onPin(String pin) {
        String err = Prefs.verify(this, pin);
        if (err == null) {
            unlocked = true;
            hideOverlay();
        } else if (pad != null) {
            pad.showError(err);
        }
    }

    @Override
    public void onCancel() {
        if (attached && !closing) startClosing();
    }

    @Override
    public void onInteraction() {
        pending = false;
        h.removeCallbacks(pendingTimeout);
    }

    // ------------------------------------------------------------------ screen on/off

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(a)) {
                unlocked = false;
                if (attached) hideOverlay();
            } else if (Intent.ACTION_USER_PRESENT.equals(a)) {
                reCheckAfterWake();
            } else if (Intent.ACTION_SCREEN_ON.equals(a)) {
                KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
                if (km != null && !km.isKeyguardLocked()) reCheckAfterWake();
            } else if (Intent.ACTION_LOCALE_CHANGED.equals(a)) {
                refreshLabels();
            }
        }
    };

    /** The screen came back and Settings was the last thing on it: cover it again. */
    private void reCheckAfterWake() {
        if (SETTINGS_PKG.equals(lastPkg) && !unlocked && !attached) onSettings();
    }
}
