package app.jwlibrary.extension.sync;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

/**
 * Stores Cloud Sync configuration (Google Drive / SAF document URI, auto-sync toggle,
 * stable device ID, and last sync status).
 */
public final class CloudSyncPreferences {

    public static final String PREFS_NAME = "jwlibrary_morphe_cloud_sync";

    public static final String KEY_SYNC_URI = "sync_uri";
    public static final String KEY_SYNC_FILE_NAME = "sync_file_name";
    public static final String KEY_AUTO_SYNC = "jwl_cloud_sync_auto";
    public static final String KEY_DEVICE_ID = "device_id";
    public static final String KEY_LAST_SYNC_MS = "last_sync_ms";
    public static final String KEY_LAST_SYNC_STATUS = "last_sync_status";

    private CloudSyncPreferences() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static String getDeviceId(Context context) {
        SharedPreferences p = prefs(context);
        String id = p.getString(KEY_DEVICE_ID, null);
        if (id == null || id.isEmpty()) {
            id = UUID.randomUUID().toString();
            p.edit().putString(KEY_DEVICE_ID, id).apply();
        }
        return id;
    }

    public static Uri getSyncUri(Context context) {
        String raw = prefs(context).getString(KEY_SYNC_URI, null);
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            return Uri.parse(raw);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static boolean isConfigured(Context context) {
        return getSyncUri(context) != null;
    }

    public static String getSyncFileName(Context context) {
        String name = prefs(context).getString(KEY_SYNC_FILE_NAME, null);
        return (name != null && !name.trim().isEmpty()) ? name.trim() : "jwlibrary-morphe-sync.json";
    }

    public static void setSyncTarget(Context context, Uri uri, String displayName) {
        SharedPreferences.Editor editor = prefs(context).edit();
        if (uri == null) {
            editor.remove(KEY_SYNC_URI)
                    .remove(KEY_SYNC_FILE_NAME)
                    .remove(KEY_LAST_SYNC_MS)
                    .putString(KEY_LAST_SYNC_STATUS, "Not connected");
        } else {
            editor.putString(KEY_SYNC_URI, uri.toString());
            if (displayName != null && !displayName.trim().isEmpty()) {
                editor.putString(KEY_SYNC_FILE_NAME, displayName.trim());
            }
        }
        editor.apply();
    }

    public static boolean isAutoSyncEnabled(Context context) {
        // Check default SharedPreferences first (where SwitchPreferenceCompat writes),
        // then fall back to our own prefs.
        try {
            SharedPreferences def = context.getApplicationContext()
                    .getSharedPreferences(context.getPackageName() + "_preferences", Context.MODE_PRIVATE);
            if (def.contains(KEY_AUTO_SYNC)) {
                return def.getBoolean(KEY_AUTO_SYNC, true);
            }
        } catch (Throwable ignored) {
        }
        return prefs(context).getBoolean(KEY_AUTO_SYNC, true);
    }

    public static void setAutoSyncEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_AUTO_SYNC, enabled).apply();
        try {
            SharedPreferences def = context.getApplicationContext()
                    .getSharedPreferences(context.getPackageName() + "_preferences", Context.MODE_PRIVATE);
            def.edit().putBoolean(KEY_AUTO_SYNC, enabled).apply();
        } catch (Throwable ignored) {
        }
    }

    public static long getLastSyncTimeMs(Context context) {
        return prefs(context).getLong(KEY_LAST_SYNC_MS, 0L);
    }

    public static String getLastSyncStatus(Context context) {
        return prefs(context).getString(KEY_LAST_SYNC_STATUS, "");
    }

    public static void recordSyncResult(Context context, long timeMs, String status) {
        prefs(context).edit()
                .putLong(KEY_LAST_SYNC_MS, timeMs)
                .putString(KEY_LAST_SYNC_STATUS, status != null ? status : "")
                .apply();
    }

    public static String formatSyncSummary(Context context) {
        if (!isConfigured(context)) {
            return "Tap to create or link a Google Drive sync file";
        }
        String file = getSyncFileName(context);
        long lastMs = getLastSyncTimeMs(context);
        String status = getLastSyncStatus(context);
        if (lastMs <= 0L) {
            return file + (status.isEmpty() ? " • Not synced yet" : " • " + status);
        }
        String timeStr = new SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(new Date(lastMs));
        if (status.isEmpty()) {
            return file + " • Last synced " + timeStr;
        }
        return file + " • " + status + " (" + timeStr + ")";
    }
}
