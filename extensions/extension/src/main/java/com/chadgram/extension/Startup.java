package com.chadgram.extension;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.util.Log;

import java.lang.reflect.Method;

/**
 * Applied at the very start of Instagram's Application.onCreate, before the app
 * reads any of its own preferences.
 *
 * Two jobs:
 *  - write the theme choice into Instagram's own {@code dark_mode_toggle_setting}
 *    key. {@code IgFragmentActivity.A19} reads it and passes it straight to
 *    {@code AppCompatDelegate.setDefaultNightMode}, where 1 = light and 2 = dark
 *    (never -1, which would mean "follow the system");
 *  - run one-time migrations for settings whose default changed.
 *
 * Everything is wrapped: a startup helper must never be the reason the app fails
 * to launch.
 */
public final class Startup {

    private static final String TAG = "FeurTheme";
    private static final String KEY = "dark_mode_toggle_setting";

    private Startup() {}

    /**
     * Called from the patched Application.onCreate. The parameter is Object, not
     * Context: the caller passes its own `this`, and ART's verifier refuses to
     * widen the precise Application type to Context at that injection point on
     * older releases. The cast here is trivially true for an Application.
     */
    public static void apply(Object application) {
        if (!(application instanceof Context)) return;
        Context context = (Context) application;
        applyDarkMode(context);
        migrateReelsLimit(context);
    }

    private static void applyDarkMode(Context context) {
        try {
            int mode = Config.isDarkMode() ? 2 : 1;
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
            // commit() rather than apply(): the value has to be visible to
            // Instagram's own preference wrapper on this same thread.
            boolean written = prefs.edit().putInt(KEY, mode).commit();
            Log.i(TAG, "pkg=" + context.getPackageName() + " mode=" + mode
                    + " written=" + written + " readback=" + prefs.getInt(KEY, -1));
            // Belt and braces: set AppCompat's default night mode immediately too,
            // so the first activity is themed even if it reads the pref later.
            Class<?> delegate = Class.forName("X.006p");
            Method setter = delegate.getDeclaredMethod("A01", int.class);
            setter.setAccessible(true);
            setter.invoke(null, mode);
            Log.i(TAG, "AppCompat default night mode set to " + mode);
        } catch (Throwable t) {
            Log.w(TAG, "dark mode setup failed", t);
        }
    }

    /**
     * Builds before the reel limit blocked all of Reels by default. Reels are now
     * allowed up to a daily cap instead, so a single upgrade has to lift the old
     * block; a user who blocks Reels again afterwards keeps that choice.
     */
    private static void migrateReelsLimit(Context context) {
        try {
            SharedPreferences prefs = context.getSharedPreferences("chadgram_prefs", Context.MODE_PRIVATE);
            if (prefs.getBoolean("reels_limit_migrated", false)) return;
            prefs.edit()
                    .putBoolean("block_reels", false)
                    .putBoolean("reels_limit_migrated", true)
                    .apply();
        } catch (Throwable ignored) {
            // Without a migration the previous default simply stays in place.
        }
    }
}
