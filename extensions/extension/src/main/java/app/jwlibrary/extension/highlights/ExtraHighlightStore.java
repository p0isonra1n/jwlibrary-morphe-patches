package app.jwlibrary.extension.highlights;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONObject;

import java.util.Map;

/**
 * Persists custom extra highlight color assignments (UserMarkGuid -> colorId 7..12) in
 * SharedPreferences so JW Library's native SQLite database and .jwlibrary backups remain
 * 100% compatible with unpatched devices.
 */
public final class ExtraHighlightStore {

    private static final String TAG = "JwExtraHighlights";
    private static final String PREFS_NAME = "jwlibrary_morphe_extra_colors";
    private static final String KEY_PREFIX = "um_";
    private static final String KEY_LAST_EXTRA_COLOR = "last_extra_color";
    private static final long PENDING_TTL_MS = 10_000L;

    private static volatile Context appContext;
    private static volatile int pendingExtraColorId = 0;
    private static volatile long pendingSetAtMs = 0L;

    private ExtraHighlightStore() {
    }

    public static void init(Context context) {
        if (context != null && appContext == null) {
            appContext = context.getApplicationContext();
        }
    }

    private static SharedPreferences prefs(Context context) {
        Context ctx = context != null ? context.getApplicationContext() : appContext;
        if (ctx == null) {
            return null;
        }
        appContext = ctx;
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static int getColor(Context context, String guid) {
        if (guid == null || guid.isEmpty()) {
            return 0;
        }
        SharedPreferences p = prefs(context);
        if (p == null) {
            return 0;
        }
        int id = p.getInt(KEY_PREFIX + guid, 0);
        return ExtraHighlightPalette.isExtraColor(id) ? id : 0;
    }

    public static void setColor(Context context, String guid, int colorId) {
        if (guid == null || guid.isEmpty()) {
            return;
        }
        SharedPreferences p = prefs(context);
        if (p == null) {
            return;
        }
        if (ExtraHighlightPalette.isExtraColor(colorId)) {
            p.edit()
                .putInt(KEY_PREFIX + guid, colorId)
                .putInt(KEY_LAST_EXTRA_COLOR, colorId)
                .apply();
        } else {
            p.edit()
                .remove(KEY_PREFIX + guid)
                .putInt(KEY_LAST_EXTRA_COLOR, 0)
                .apply();
        }
    }

    public static void clearColor(Context context, String guid) {
        if (guid == null || guid.isEmpty()) {
            return;
        }
        SharedPreferences p = prefs(context);
        if (p == null) {
            return;
        }
        if (p.contains(KEY_PREFIX + guid)) {
            p.edit().remove(KEY_PREFIX + guid).apply();
        }
    }

    public static void setPendingExtraColor(Context context, int colorId) {
        if (ExtraHighlightPalette.isExtraColor(colorId)) {
            pendingExtraColorId = colorId;
            pendingSetAtMs = System.currentTimeMillis();
            SharedPreferences p = prefs(context);
            if (p != null) {
                p.edit().putInt(KEY_LAST_EXTRA_COLOR, colorId).apply();
            }
        } else {
            clearPendingAndLastExtraColor(context);
        }
    }

    public static void clearPendingAndLastExtraColor(Context context) {
        pendingExtraColorId = 0;
        pendingSetAtMs = 0L;
        SharedPreferences p = prefs(context);
        if (p != null) {
            p.edit().putInt(KEY_LAST_EXTRA_COLOR, 0).apply();
        }
    }

    /**
     * Hook called when JW Library inserts a new UserMark row into SQLite.
     * Binds the newly generated UserMarkGuid to the active extra color (if any).
     */
    public static void onUserMarkCreated(String userMarkGuid) {
        if (userMarkGuid == null || userMarkGuid.isEmpty()) {
            return;
        }
        try {
            int colorToApply = 0;
            long now = System.currentTimeMillis();
            if (pendingExtraColorId > 0 && (now - pendingSetAtMs) <= PENDING_TTL_MS) {
                colorToApply = pendingExtraColorId;
                pendingExtraColorId = 0;
                pendingSetAtMs = 0L;
            } else {
                SharedPreferences p = prefs(null);
                if (p != null) {
                    int last = p.getInt(KEY_LAST_EXTRA_COLOR, 0);
                    if (ExtraHighlightPalette.isExtraColor(last)) {
                        colorToApply = last;
                    }
                }
            }

            if (ExtraHighlightPalette.isExtraColor(colorToApply)) {
                setColor(null, userMarkGuid, colorToApply);
                ExtraHighlightWebBridge.notifyColorChanged(userMarkGuid, colorToApply);
            }
        } catch (Throwable t) {
            Log.w(TAG, "onUserMarkCreated failed", t);
        }
    }

    /**
     * Hook called when JW Library deletes a highlight by UserMarkGuid.
     */
    public static void onUserMarkDeleted(String userMarkGuid) {
        if (userMarkGuid == null || userMarkGuid.isEmpty()) {
            return;
        }
        try {
            clearColor(null, userMarkGuid);
            ExtraHighlightWebBridge.notifyColorChanged(userMarkGuid, 0);
        } catch (Throwable t) {
            Log.w(TAG, "onUserMarkDeleted failed", t);
        }
    }

    public static String exportAllColorsJson(Context context) {
        SharedPreferences p = prefs(context);
        if (p == null) {
            return "{}";
        }
        JSONObject json = new JSONObject();
        try {
            Map<String, ?> all = p.getAll();
            for (Map.Entry<String, ?> entry : all.entrySet()) {
                String key = entry.getKey();
                if (key != null && key.startsWith(KEY_PREFIX) && entry.getValue() instanceof Integer) {
                    int colorId = (Integer) entry.getValue();
                    if (ExtraHighlightPalette.isExtraColor(colorId)) {
                        json.put(key.substring(KEY_PREFIX.length()), colorId);
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "exportAllColorsJson failed", t);
        }
        return json.toString();
    }

    public static String getCustomHex(Context context, int colorId) {
        if (colorId < ExtraHighlightPalette.FIRST_EXTRA_COLOR_ID
                || colorId > ExtraHighlightPalette.LAST_EXTRA_COLOR_ID) {
            return "#E54D4D";
        }
        String fallback = ExtraHighlightPalette.DEFAULT_CUSTOM_HEX[colorId - ExtraHighlightPalette.FIRST_EXTRA_COLOR_ID];
        SharedPreferences p = prefs(context);
        if (p == null) return fallback;
        String stored = p.getString("palette_hex_" + colorId, fallback);
        return (stored != null && stored.matches("^#[0-9A-Fa-f]{6}$")) ? stored : fallback;
    }

    public static void setCustomHex(Context context, int colorId, String hex) {
        if (colorId < ExtraHighlightPalette.FIRST_EXTRA_COLOR_ID
                || colorId > ExtraHighlightPalette.LAST_EXTRA_COLOR_ID) {
            return;
        }
        if (hex == null || !hex.trim().matches("^#[0-9A-Fa-f]{6}$")) {
            return;
        }
        SharedPreferences p = prefs(context);
        if (p != null) {
            p.edit().putString("palette_hex_" + colorId, hex.trim().toUpperCase()).apply();
        }
    }

    public static void resetCustomPalette(Context context) {
        SharedPreferences p = prefs(context);
        if (p == null) return;
        SharedPreferences.Editor ed = p.edit();
        for (int id = ExtraHighlightPalette.FIRST_EXTRA_COLOR_ID; id <= ExtraHighlightPalette.LAST_EXTRA_COLOR_ID; id++) {
            ed.remove("palette_hex_" + id);
        }
        ed.apply();
    }

    public static JSONObject exportCustomPaletteJson(Context context) {
        JSONObject obj = new JSONObject();
        try {
            for (int id = ExtraHighlightPalette.FIRST_EXTRA_COLOR_ID; id <= ExtraHighlightPalette.LAST_EXTRA_COLOR_ID; id++) {
                obj.put(String.valueOf(id), getCustomHex(context, id));
            }
        } catch (Throwable ignored) {
        }
        return obj;
    }
}
