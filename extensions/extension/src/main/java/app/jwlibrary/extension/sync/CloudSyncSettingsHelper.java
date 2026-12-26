package app.jwlibrary.extension.sync;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;

/**
 * Updates summaries and runtime Intents on the Cloud Sync preferences inside JW Library's
 * native Settings screen (using context so cloned package names always resolve correctly).
 */
public final class CloudSyncSettingsHelper {

    private static final String TAG = "JwCloudSync";
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private static WeakReference<Object> syncFilePrefRef;
    private static WeakReference<Object> syncNowPrefRef;
    private static String setSummaryMethodName;

    private CloudSyncSettingsHelper() {
    }

    /**
     * Hook called from Settings$a preference binding to bind Intents and summaries on our Cloud Sync rows.
     */
    public static void bindPreferences(
            Context context,
            Object syncFilePref,
            Object syncNowPref,
            String setSummaryMethod
    ) {
        if (context == null) return;
        syncFilePrefRef = syncFilePref != null ? new WeakReference<>(syncFilePref) : null;
        syncNowPrefRef = syncNowPref != null ? new WeakReference<>(syncNowPref) : null;
        setSummaryMethodName = setSummaryMethod;

        if (syncFilePref != null) {
            Intent setupIntent = new Intent(context, CloudSyncActivity.class);
            setupIntent.putExtra(CloudSyncActivity.EXTRA_ACTION, CloudSyncActivity.ACTION_SETUP);
            invokeSetIntent(syncFilePref, setupIntent);
        }
        if (syncNowPref != null) {
            Intent syncIntent = new Intent(context, CloudSyncActivity.class);
            syncIntent.putExtra(CloudSyncActivity.EXTRA_ACTION, CloudSyncActivity.ACTION_SYNC_NOW);
            invokeSetIntent(syncNowPref, syncIntent);
        }
        refreshSummaries(context);
    }

    public static void refreshSummaries(final Context context) {
        if (context == null) return;
        MAIN_HANDLER.post(new Runnable() {
            @Override
            public void run() {
                Object filePref = syncFilePrefRef != null ? syncFilePrefRef.get() : null;
                Object nowPref = syncNowPrefRef != null ? syncNowPrefRef.get() : null;
                if (filePref != null) {
                    invokeSetSummary(filePref, CloudSyncPreferences.formatSyncSummary(context));
                }
                if (nowPref != null) {
                    String summary = CloudSyncPreferences.isConfigured(context)
                            ? "Merge notes, highlights, tags, bookmarks & study inputs now"
                            : "Select a Google Drive sync file above first";
                    invokeSetSummary(nowPref, summary);
                }
            }
        });
    }

    private static void invokeSetIntent(Object pref, Intent intent) {
        if (pref == null || intent == null) return;
        try {
            Class<?> current = pref.getClass();
            while (current != null && current != Object.class) {
                for (Method m : current.getDeclaredMethods()) {
                    Class<?>[] params = m.getParameterTypes();
                    if (params.length == 1 && params[0] == Intent.class && m.getReturnType() == void.class) {
                        m.setAccessible(true);
                        m.invoke(pref, intent);
                        return;
                    }
                }
                current = current.getSuperclass();
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to set preference intent", t);
        }
    }

    private static void invokeSetSummary(Object pref, CharSequence summary) {
        if (pref == null || setSummaryMethodName == null) return;
        try {
            Class<?> current = pref.getClass();
            while (current != null && current != Object.class) {
                try {
                    Method m = current.getDeclaredMethod(setSummaryMethodName, CharSequence.class);
                    m.setAccessible(true);
                    m.invoke(pref, summary);
                    return;
                } catch (NoSuchMethodException ignored) {
                    current = current.getSuperclass();
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to set preference summary", t);
        }
    }
}
