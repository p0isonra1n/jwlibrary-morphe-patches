package app.jwlibrary.extension.sync;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Coordinates background 3-way merge syncing between JW Library's local userData.db
 * and a user-selected Google Drive / Android SAF document URI.
 */
public final class CloudSyncManager {

    private static final String TAG = "JwCloudSync";
    private static final String BASELINE_FILE_NAME = "morphe_sync_baseline.json";
    private static final long AUTO_SYNC_COOLDOWN_MS = 60_000L;

    private static final ExecutorService SYNC_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final AtomicBoolean SYNCING = new AtomicBoolean(false);
    private static volatile long lastAutoSyncAttemptMs = 0L;
    private static volatile Object userdataReloader;
    private static volatile String userdataReloaderMethodName;

    public interface SyncCallback {
        void onComplete(boolean success, String message, int pulledCount, int pushedCount);
    }

    private CloudSyncManager() {
    }

    /**
     * Hook called from JW Library's Userdata database reloader consumer constructor (rb.c$d$g.<init>)
     * so we can trigger a live in-memory reload of Notes, Tags, Highlights, and Bookmarks after sync.
     */
    @SuppressWarnings("unused")
    public static void registerUserdataReloader(Object reloader, String methodName) {
        if (reloader != null && methodName != null && !methodName.isEmpty()) {
            userdataReloader = reloader;
            userdataReloaderMethodName = methodName;
        }
    }

    private static void triggerUserdataReload() {
        Object reloader = userdataReloader;
        String methodName = userdataReloaderMethodName;
        if (reloader == null || methodName == null) {
            return;
        }
        try {
            Class<?> unitClass = Class.forName("kotlin.Unit");
            Object unitInstance = null;
            for (java.lang.reflect.Field f : unitClass.getDeclaredFields()) {
                if (f.getType() == unitClass && java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                    f.setAccessible(true);
                    unitInstance = f.get(null);
                    break;
                }
            }
            if (unitInstance == null) {
                return;
            }
            java.lang.reflect.Method m = reloader.getClass().getDeclaredMethod(methodName, unitClass);
            m.setAccessible(true);
            m.invoke(reloader, unitInstance);
            Log.i(TAG, "Triggered live UserdataManager reload");
        } catch (Throwable t) {
            Log.w(TAG, "Failed to trigger live UserdataManager reload", t);
        }
    }

    /**
     * Hook called from SiloContainer.onResume() to run automatic debounced sync.
     */
    public static void onAppResumed(Context context) {
        if (context == null) return;
        final Context appCtx = context.getApplicationContext();
        if (!CloudSyncPreferences.isConfigured(appCtx) || !CloudSyncPreferences.isAutoSyncEnabled(appCtx)) {
            return;
        }
        long now = System.currentTimeMillis();
        if ((now - lastAutoSyncAttemptMs) < AUTO_SYNC_COOLDOWN_MS) {
            return;
        }
        lastAutoSyncAttemptMs = now;
        runSyncInternal(appCtx, false, null);
    }

    /**
     * Runs an immediate sync (e.g. from Settings -> Sync now or right after linking a file).
     */
    public static void syncNow(Context context, final SyncCallback callback) {
        if (context == null) return;
        final Context appCtx = context.getApplicationContext();
        runSyncInternal(appCtx, true, callback);
    }

    public static void clearBaseline(Context context) {
        if (context == null) return;
        try {
            File f = new File(context.getApplicationContext().getFilesDir(), BASELINE_FILE_NAME);
            if (f.isFile()) {
                f.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    private static void runSyncInternal(final Context appCtx, final boolean userInitiated, final SyncCallback callback) {
        final Uri uri = CloudSyncPreferences.getSyncUri(appCtx);
        if (uri == null) {
            notifyCallback(callback, false, "No sync file selected", 0, 0);
            return;
        }
        if (!SYNCING.compareAndSet(false, true)) {
            if (userInitiated) {
                notifyCallback(callback, false, "Sync already in progress", 0, 0);
            }
            return;
        }

        SYNC_EXECUTOR.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    File dbFile = findUserDataDb(appCtx);
                    if (dbFile == null || !dbFile.isFile()) {
                        finishWithError(appCtx, "JW Library userData.db not found yet", userInitiated, callback);
                        return;
                    }

                    // 1. Read remote snapshot from Google Drive / SAF URI.
                    String remoteRaw = readUriText(appCtx, uri);
                    UserDataSnapshot remote = UserDataSnapshot.fromJson(remoteRaw);

                    // 2. Read local userData.db + extra highlight colors.
                    UserDataSnapshot local = UserDataSnapshot.readFromLocal(appCtx, dbFile);

                    // 3. Load baseline snapshot from last successful sync on this device.
                    UserDataSnapshot baseline = readBaseline(appCtx);

                    // 4. Perform 3-way merge with deletion tombstones.
                    UserDataSnapshot.MergeResult result = UserDataSnapshot.merge(local, remote, baseline);

                    // 5. Apply merged changes to local userData.db if anything changed locally.
                    if (result.localChanged) {
                        UserDataSnapshot.applyToLocal(appCtx, dbFile, result.merged);
                        triggerUserdataReload();
                        app.jwlibrary.extension.tauri.TauriWebBridge.notifyDataChanged();
                    }

                    // 6. Write merged snapshot back to Google Drive / SAF URI if remote needs updating.
                    String deviceId = CloudSyncPreferences.getDeviceId(appCtx);
                    String mergedJson = result.merged.toJson(deviceId).toString();
                    if (result.remoteChanged) {
                        writeUriText(appCtx, uri, mergedJson);
                    }

                    // 7. Save updated baseline & sync status.
                    writeBaseline(appCtx, mergedJson);
                    String countsSummary = result.merged.notes.size() + " notes, "
                            + result.merged.tags.size() + " tags, "
                            + result.merged.userMarks.size() + " highlights";
                    String status;
                    if (result.pulledCount == 0 && result.pushedCount == 0) {
                        status = "Up to date (" + countsSummary + ")";
                    } else {
                        status = "Synced ↓" + result.pulledCount + " ↑" + result.pushedCount
                                + " (" + countsSummary + ")";
                    }
                    CloudSyncPreferences.recordSyncResult(appCtx, System.currentTimeMillis(), status);
                    CloudSyncSettingsHelper.refreshSummaries(appCtx);
                    app.jwlibrary.extension.tauri.TauriWebBridge.refreshWebView(appCtx);

                    if (!userInitiated && result.pulledCount > 0) {
                        final String toastMsg = "Cloud Sync: pulled " + result.pulledCount
                                + (result.pulledCount == 1 ? " change" : " changes");
                        MAIN_HANDLER.post(new Runnable() {
                            @Override
                            public void run() {
                                Toast.makeText(appCtx, toastMsg, Toast.LENGTH_SHORT).show();
                            }
                        });
                    }
                    notifyCallback(callback, true, status, result.pulledCount, result.pushedCount);
                } catch (SecurityException se) {
                    Log.w(TAG, "SAF permission lost for sync URI", se);
                    finishWithError(appCtx, "Sync file access expired — re-link in Settings", userInitiated, callback);
                } catch (Throwable t) {
                    Log.w(TAG, "Cloud sync failed", t);
                    String msg = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                    finishWithError(appCtx, "Sync failed: " + msg, userInitiated, callback);
                } finally {
                    SYNCING.set(false);
                }
            }
        });
    }

    private static void finishWithError(
            Context appCtx,
            String message,
            boolean userInitiated,
            SyncCallback callback
    ) {
        CloudSyncPreferences.recordSyncResult(appCtx, CloudSyncPreferences.getLastSyncTimeMs(appCtx), message);
        CloudSyncSettingsHelper.refreshSummaries(appCtx);
        app.jwlibrary.extension.tauri.TauriWebBridge.refreshWebView(appCtx);
        notifyCallback(callback, false, message, 0, 0);
    }

    private static void notifyCallback(
            final SyncCallback callback,
            final boolean success,
            final String message,
            final int pulled,
            final int pushed
    ) {
        if (callback == null) return;
        MAIN_HANDLER.post(new Runnable() {
            @Override
            public void run() {
                callback.onComplete(success, message, pulled, pushed);
            }
        });
    }

    public static File findUserDataDb(Context context) {
        // 1. Recursive search in dataDir and filesDir for JW Library 26.12.1+ (user-data.db / user_data.db)
        //    and legacy 15.x (Userdata/userData.db).
        try {
            File found = searchUserDataDb(context.getDataDir(), 0);
            if (found != null) return found;
        } catch (Throwable ignored) {
        }
        try {
            File found = searchUserDataDb(context.getFilesDir(), 0);
            if (found != null) return found;
        } catch (Throwable ignored) {
        }
        try {
            File filesParent = context.getFilesDir().getParentFile();
            if (filesParent != null) {
                File f = new File(filesParent, "Userdata/userData.db");
                if (f.isFile()) return f;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static File searchUserDataDb(File dir, int depth) {
        if (dir == null || !dir.isDirectory() || depth > 5) return null;
        File[] children = dir.listFiles();
        if (children == null) return null;

        // First check files directly in this directory.
        for (File f : children) {
            if (f.isFile()) {
                String name = f.getName();
                if ("user-data.db".equalsIgnoreCase(name)
                        || "user_data.db".equalsIgnoreCase(name)
                        || "userdata.db".equalsIgnoreCase(name)) {
                    return f;
                }
            }
        }

        // Then recurse into subdirectories, skipping heavy cache/webview/search folders.
        for (File f : children) {
            if (f.isDirectory()) {
                String name = f.getName().toLowerCase(java.util.Locale.US);
                if (name.equals("cache") || name.equals("code_cache") || name.equals("app_webview")
                        || name.equals("lib") || name.equals("images") || name.equals("search-index")
                        || name.equals("farsta-assets") || name.equals("download-store")
                        || name.equals("shared_prefs")) {
                    continue;
                }
                File nested = searchUserDataDb(f, depth + 1);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    private static String readUriText(Context context, Uri uri) throws Exception {
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) return "";
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void writeUriText(Context context, Uri uri, String content) throws Exception {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        OutputStream os = null;
        try {
            try {
                os = context.getContentResolver().openOutputStream(uri, "wt");
            } catch (Throwable ignored) {
                os = context.getContentResolver().openOutputStream(uri, "w");
            }
            if (os == null) {
                throw new Exception("Unable to open sync file for writing");
            }
            os.write(bytes);
            os.flush();
        } finally {
            if (os != null) {
                try {
                    os.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static UserDataSnapshot readBaseline(Context context) {
        File f = new File(context.getFilesDir(), BASELINE_FILE_NAME);
        if (!f.isFile()) {
            return new UserDataSnapshot();
        }
        try (FileInputStream fis = new FileInputStream(f);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return UserDataSnapshot.fromJson(new String(out.toByteArray(), StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
            return new UserDataSnapshot();
        }
    }

    private static void writeBaseline(Context context, String json) {
        File tmp = new File(context.getFilesDir(), BASELINE_FILE_NAME + ".tmp");
        File target = new File(context.getFilesDir(), BASELINE_FILE_NAME);
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(json.getBytes(StandardCharsets.UTF_8));
            fos.flush();
            if (!tmp.renameTo(target)) {
                try (FileOutputStream fos2 = new FileOutputStream(target)) {
                    fos2.write(json.getBytes(StandardCharsets.UTF_8));
                }
                tmp.delete();
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to persist sync baseline", t);
        }
    }
}
