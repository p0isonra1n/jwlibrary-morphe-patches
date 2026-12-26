package app.jwlibrary.extension.sync;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.Configuration;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.util.Log;
import android.view.ContextThemeWrapper;
import android.widget.Toast;

/**
 * Lightweight transparent dialog activity launched from JW Library's Settings -> Cloud Sync
 * to create/link/disconnect a Google Drive (SAF) sync file or trigger a manual sync.
 */
public final class CloudSyncActivity extends Activity {

    private static final String TAG = "JwCloudSync";

    public static final String EXTRA_ACTION = "action";
    public static final String ACTION_SETUP = "setup";
    public static final String ACTION_SYNC_NOW = "sync_now";

    private static final int REQ_CREATE_DOCUMENT = 4101;
    private static final int REQ_OPEN_DOCUMENT = 4102;
    private static final String DEFAULT_SYNC_FILENAME = "jwlibrary-morphe-sync.json";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        try {
            String action = getIntent() != null ? getIntent().getStringExtra(EXTRA_ACTION) : ACTION_SETUP;
            if (ACTION_SYNC_NOW.equals(action)) {
                handleSyncNow();
            } else {
                showSetupDialog();
            }
        } catch (Throwable t) {
            Log.e(TAG, "CloudSyncActivity.onCreate failed", t);
            Toast.makeText(
                    getApplicationContext(),
                    "Cloud Sync error: " + t.getClass().getSimpleName() + ": " + t.getMessage(),
                    Toast.LENGTH_LONG
            ).show();
            finish();
        }
    }

    private int resolveDialogTheme() {
        boolean isNight = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        return isNight
                ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
    }

    private void showSetupDialog() {
        boolean configured = CloudSyncPreferences.isConfigured(this);
        String[] options = configured
                ? new String[]{
                        "Create new sync file (Google Drive)",
                        "Link existing sync file (Google Drive)",
                        "Disconnect sync file"
                }
                : new String[]{
                        "Create new sync file (Google Drive)",
                        "Link existing sync file (Google Drive)"
                };

        ContextThemeWrapper themedCtx = new ContextThemeWrapper(this, resolveDialogTheme());
        AlertDialog.Builder builder = new AlertDialog.Builder(themedCtx, resolveDialogTheme())
                .setTitle("Cloud Sync (Google Drive)")
                .setItems(options, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            launchCreateSyncFile();
                        } else if (which == 1) {
                            launchOpenSyncFile();
                        } else if (which == 2) {
                            disconnectSyncFile();
                        }
                    }
                })
                .setNegativeButton("Cancel", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        finish();
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface dialog) {
                        finish();
                    }
                });
        builder.show();
    }

    private void launchCreateSyncFile() {
        try {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/json");
            intent.putExtra(Intent.EXTRA_TITLE, DEFAULT_SYNC_FILENAME);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(intent, REQ_CREATE_DOCUMENT);
        } catch (Throwable t) {
            Toast.makeText(this, "Could not open file picker: " + t.getMessage(), Toast.LENGTH_LONG).show();
            finish();
        }
    }

    private void launchOpenSyncFile() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(intent, REQ_OPEN_DOCUMENT);
        } catch (Throwable t) {
            Toast.makeText(this, "Could not open file picker: " + t.getMessage(), Toast.LENGTH_LONG).show();
            finish();
        }
    }

    private void disconnectSyncFile() {
        Uri existing = CloudSyncPreferences.getSyncUri(this);
        if (existing != null) {
            try {
                getContentResolver().releasePersistableUriPermission(
                        existing,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                );
            } catch (Throwable ignored) {
            }
        }
        CloudSyncPreferences.setSyncTarget(this, null, null);
        CloudSyncManager.clearBaseline(this);
        CloudSyncSettingsHelper.refreshSummaries(this);
        Toast.makeText(this, "Cloud Sync disconnected", Toast.LENGTH_SHORT).show();
        finish();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            finish();
            return;
        }
        if (requestCode == REQ_CREATE_DOCUMENT || requestCode == REQ_OPEN_DOCUMENT) {
            Uri uri = data.getData();
            try {
                int takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                getContentResolver().takePersistableUriPermission(uri, takeFlags);
            } catch (Throwable ignored) {
            }

            String displayName = queryDisplayName(uri);
            CloudSyncPreferences.setSyncTarget(this, uri, displayName);
            CloudSyncManager.clearBaseline(this);
            CloudSyncSettingsHelper.refreshSummaries(this);

            Toast.makeText(this, "Syncing with " + CloudSyncPreferences.getSyncFileName(this) + "...", Toast.LENGTH_SHORT).show();
            CloudSyncManager.syncNow(this, new CloudSyncManager.SyncCallback() {
                @Override
                public void onComplete(boolean success, String message, int pulledCount, int pushedCount) {
                    Toast.makeText(getApplicationContext(), message, Toast.LENGTH_LONG).show();
                    finish();
                }
            });
        } else {
            finish();
        }
    }

    private void handleSyncNow() {
        if (!CloudSyncPreferences.isConfigured(this)) {
            showSetupDialog();
            return;
        }
        Toast.makeText(this, "Syncing...", Toast.LENGTH_SHORT).show();
        CloudSyncManager.syncNow(this, new CloudSyncManager.SyncCallback() {
            @Override
            public void onComplete(boolean success, String message, int pulledCount, int pushedCount) {
                Toast.makeText(getApplicationContext(), message, Toast.LENGTH_LONG).show();
                finish();
            }
        });
    }

    private String queryDisplayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String name = c.getString(0);
                if (name != null && !name.trim().isEmpty()) {
                    return name.trim();
                }
            }
        } catch (Throwable ignored) {
        }
        return DEFAULT_SYNC_FILENAME;
    }
}
