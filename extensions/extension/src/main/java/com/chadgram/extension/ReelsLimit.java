package com.chadgram.extension;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Daily cap on reels, enforced wherever Instagram parses one: the home feed,
 * Explore, the Reels tab and Direct shares all build their media through the
 * same deserialiser, so a cap there covers every surface.
 *
 * The day's distinct reel ids live in "chadgram_prefs". Counting distinct ids
 * (rather than parses) keeps a refreshed page, a re-shown carousel or a cached
 * response from spending the budget twice. The counter resets on the first parse
 * after local midnight.
 *
 * Ids are normalised to the numeric media pk (the part before "_") because the
 * same reel arrives as "1234_5678" on some surfaces and "1234" on others.
 */
public final class ReelsLimit {

    public static final int LIMIT = 50;

    private static final String PREFS = "chadgram_prefs";
    private static final String KEY_DAY = "reel_limit_day";
    private static final String KEY_IDS = "reel_limit_ids";

    /** Instagram's parsed media model; the parser hands us a wrapper around it. */
    private static final String MEDIA_CLASS = "com.instagram.feed.media.Media";

    private ReelsLimit() {}

    public static boolean isEnabled() { return Config.isReelsLimited(); }

    private static SharedPreferences prefs() {
        Context context = Config.getAppContext();
        return context == null ? null : context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    /** Distinct reels already counted today. */
    public static int seenToday() {
        SharedPreferences prefs = prefs();
        if (prefs == null) return 0;
        if (!today().equals(prefs.getString(KEY_DAY, null))) return 0;
        Set<String> ids = prefs.getStringSet(KEY_IDS, null);
        if (ids == null) return 0;
        int counted = 0;
        for (String id : ids) {
            // Older builds could persist "parse-<nanotime>" placeholders; they
            // are not reels and must not eat the budget.
            if (normalize(id) != null) counted++;
        }
        return counted;
    }

    public static int remaining() {
        return Math.max(0, LIMIT - seenToday());
    }

    /** Whether today's budget is spent, so new reels should stop arriving. */
    public static boolean isLimitReached() {
        return isEnabled() && seenToday() >= LIMIT;
    }

    /**
     * Count one parsed reel. Returns true once today's budget has run out, which
     * means this reel and everything after it should be dropped.
     */
    public static boolean onReel(Object parsed) {
        String id = idOf(mediaOfParsed(parsed));
        SharedPreferences prefs = prefs();
        if (id == null) {
            Log.w("FeurReels", "no media id; skipped");
            // No readable id: never invent one. A single video reaches this
            // deserialiser several times, so fabricating an id per parse would
            // spend the whole budget on a handful of reels. Not counting is the
            // safe failure; the cap still holds on the next identifiable reel.
            return prefs != null && isLimitReached();
        }
        if (prefs == null) return false;

        String day = today();
        String storedDay = prefs.getString(KEY_DAY, null);
        Set<String> ids;
        if (day.equals(storedDay)) {
            Set<String> stored = prefs.getStringSet(KEY_IDS, null);
            ids = new HashSet<>();
            if (stored != null) {
                for (String old : stored) {
                    // Drop legacy "parse-<nanotime>" placeholders before the
                    // new id is added, so the logged count is the real count.
                    String normalized = normalize(old);
                    if (normalized != null) ids.add(normalized);
                }
            }
        } else {
            ids = new HashSet<>();
        }
        boolean added = ids.add(id);
        if (added || !day.equals(storedDay)) {
            prefs.edit().putString(KEY_DAY, day).putStringSet(KEY_IDS, ids).apply();
            Log.i("FeurReels", "id=" + id + " seen=" + ids.size() + "/" + LIMIT);
        }
        return ids.size() > LIMIT;
    }

    /**
     * Instagram's media deserialiser returns a small data class holding the
     * {@code Media} and a flag, not the {@code Media} itself. Dig it out: prefer
     * a direct Media, otherwise the first field of that type on the wrapper.
     */
    public static Object mediaOfParsed(Object parsed) {
        if (parsed == null) return null;
        Class<?> type = parsed.getClass();
        if (MEDIA_CLASS.equals(type.getName())) return parsed;

        Field field = wrapperField(type);
        if (field == null) return null;
        try {
            return field.get(parsed);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Wrapper class -> its Media field, or null when it has none (cached). */
    private static final Map<Class<?>, Field> WRAPPER_FIELDS = new HashMap<>();

    private static Field wrapperField(Class<?> type) {
        synchronized (WRAPPER_FIELDS) {
            if (WRAPPER_FIELDS.containsKey(type)) return WRAPPER_FIELDS.get(type);
            for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field field : c.getDeclaredFields()) {
                    if (!MEDIA_CLASS.equals(field.getType().getName())) continue;
                    try {
                        field.setAccessible(true);
                        WRAPPER_FIELDS.put(type, field);
                        return field;
                    } catch (Throwable ignored) {
                    }
                }
            }
            WRAPPER_FIELDS.put(type, null);
            return null;
        }
    }

    private static final Map<Class<?>, Method> ID_METHODS = new HashMap<>();

    private static String idOf(Object media) {
        if (media == null) return null;
        try {
            Method method;
            synchronized (ID_METHODS) {
                Class<?> type = media.getClass();
                method = ID_METHODS.get(type);
                if (method == null) {
                    method = type.getMethod("getId");
                    ID_METHODS.put(type, method);
                }
            }
            Object value = method.invoke(media);
            return value instanceof String ? normalize((String) value) : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Media pk, or null when the value is not a media id at all. */
    private static String normalize(String raw) {
        if (raw == null) return null;
        int cut = raw.indexOf('_');
        String pk = cut > 0 ? raw.substring(0, cut) : raw;
        if (pk.length() < 3) return null;
        for (int i = 0; i < pk.length(); i++) {
            if (!Character.isDigit(pk.charAt(i))) return null;
        }
        return pk;
    }
}
