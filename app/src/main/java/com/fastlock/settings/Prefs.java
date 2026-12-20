package com.fastlock.settings;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Stores the PIN (salted PBKDF2 hash only), the modes and the wrong-attempt counter. */
final class Prefs {
    private static final String FILE = "cfg";
    private static final String K_SALT = "salt";
    private static final String K_HASH = "hash";
    private static final String K_LEN = "len";
    private static final String K_STRICT = "strict";
    private static final String K_EARLY = "early";
    private static final String K_FAILS = "fails";
    private static final String K_LOCK_UNTIL = "lock_until";
    private static final int ITERATIONS = 6000;
    private static final int FREE_TRIES = 5;
    private static final long MAX_LOCK_MS = 600_000L;

    private Prefs() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static boolean hasPin(Context c) {
        return sp(c).contains(K_HASH);
    }

    static int pinLength(Context c) {
        return sp(c).getInt(K_LEN, 4);
    }

    static void setPin(Context c, String pin) {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        byte[] h = hash(pin, salt);
        sp(c).edit()
                .putString(K_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
                .putString(K_HASH, Base64.encodeToString(h, Base64.NO_WRAP))
                .putInt(K_LEN, pin.length())
                .commit();
    }

    /** Returns null when the PIN is right, otherwise the message to show the user. */
    static String verify(Context c, String pin) {
        long wait = lockoutRemaining(c);
        if (wait > 0) return lockMsg(wait);
        if (checkPin(c, pin)) {
            resetFails(c);
            return null;
        }
        fail(c);
        long w = lockoutRemaining(c);
        return w > 0 ? lockMsg(w) : "الرمز غلط";
    }

    private static boolean checkPin(Context c, String pin) {
        SharedPreferences s = sp(c);
        String salt = s.getString(K_SALT, null);
        String hash = s.getString(K_HASH, null);
        if (salt == null || hash == null) return false;
        byte[] calc = hash(pin, Base64.decode(salt, Base64.NO_WRAP));
        return MessageDigest.isEqual(calc, Base64.decode(hash, Base64.NO_WRAP));
    }

    static long lockoutRemaining(Context c) {
        long left = sp(c).getLong(K_LOCK_UNTIL, 0) - System.currentTimeMillis();
        return Math.max(0, Math.min(left, MAX_LOCK_MS));
    }

    private static void fail(Context c) {
        SharedPreferences s = sp(c);
        int fails = s.getInt(K_FAILS, 0) + 1;
        long until = 0;
        if (fails >= FREE_TRIES) {
            long wait = 30_000L << Math.min(fails - FREE_TRIES, 4);
            until = System.currentTimeMillis() + Math.min(wait, MAX_LOCK_MS);
        }
        s.edit().putInt(K_FAILS, fails).putLong(K_LOCK_UNTIL, until).commit();
    }

    static void resetFails(Context c) {
        sp(c).edit().putInt(K_FAILS, 0).putLong(K_LOCK_UNTIL, 0).commit();
    }

    private static String lockMsg(long ms) {
        long s = (ms + 999) / 1000;
        if (s >= 60) return "محاولات كتير. جرّب بعد " + ((s + 59) / 60) + " دقيقة";
        return "محاولات كتير. جرّب بعد " + s + " ثانية";
    }

    /** true = close Settings immediately (no PIN screen). false = PIN screen over Settings. */
    static boolean isStrict(Context c) {
        return sp(c).getBoolean(K_STRICT, false);
    }

    static void setStrict(Context c, boolean v) {
        sp(c).edit().putBoolean(K_STRICT, v).commit();
    }

    /** Cover the screen as soon as the Settings icon is tapped (before Settings even opens). */
    static boolean isEarly(Context c) {
        return sp(c).getBoolean(K_EARLY, true);
    }

    static void setEarly(Context c, boolean v) {
        sp(c).edit().putBoolean(K_EARLY, v).commit();
    }

    private static byte[] hash(String pin, byte[] salt) {
        try {
            PBEKeySpec spec = new PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
