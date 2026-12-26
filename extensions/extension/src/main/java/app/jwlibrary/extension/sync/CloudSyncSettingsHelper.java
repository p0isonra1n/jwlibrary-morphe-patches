package app.jwlibrary.extension.sync;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;

/**
 * Updates summaries on the Cloud Sync preferences inside JW Library's native Settings screen.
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
     * Hook called from Settings$a preference binding to bind summaries on our Cloud Sync rows.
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

    private static void invokeSetSummary(Object pref, CharSequence summary) {
        if (pref == null || setSummaryMethodName == null) return;
        try {
            Method m = pref.getClass().getMethod(setSummaryMethodName, CharSequence.class);
            m.invoke(pref, summary);
        } catch (Throwable t) {
            Log.w(TAG, "Failed to set preference summary", t);
        }
    }
}
