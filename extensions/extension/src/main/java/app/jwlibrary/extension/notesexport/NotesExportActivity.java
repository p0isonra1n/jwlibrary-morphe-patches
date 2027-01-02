package app.jwlibrary.extension.notesexport;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Bundle;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.util.Log;
import android.view.ContextThemeWrapper;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import java.io.File;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import app.jwlibrary.extension.bibletracker.BibleReadingStore;
import app.jwlibrary.extension.sync.CloudSyncManager;

/**
 * Exports all JW Library notes and tags from user_data.db / userData.db
 * to Markdown (.md via SAF) or printable PDF (via Android PrintManager).
 */
public final class NotesExportActivity extends Activity {

    private static final String TAG = "JwNotesExport";
    private static final int REQ_CREATE_MD = 4301;

    private String pendingMarkdown;
    private WebView printWebView;

    private static final class NoteEntry {
        final String title;
        final String content;
        final String lastModified;
        final String locationLabel;
        final List<String> tags = new ArrayList<>();

        NoteEntry(String title, String content, String lastModified, String locationLabel) {
            this.title = title != null ? title : "";
            this.content = content != null ? content : "";
            this.lastModified = lastModified != null ? lastModified : "";
            this.locationLabel = locationLabel != null ? locationLabel : "";
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        showExportDialog();
    }

    private ContextThemeWrapper themedContext() {
        boolean isNight = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int theme = isNight
                ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
        return new ContextThemeWrapper(this, theme);
    }

    private void showExportDialog() {
        List<NoteEntry> notes = loadNotes();
        if (notes == null) {
            Toast.makeText(this, "JW Library database not found yet", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        if (notes.isEmpty()) {
            Toast.makeText(this, "No notes found to export", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        final List<NoteEntry> finalNotes = notes;
        String[] options = new String[] {
                "Export Markdown (.md) — Grouped by Tag",
                "Export Markdown (.md) — Chronological",
                "Print / Save as PDF"
        };

        new AlertDialog.Builder(themedContext())
                .setTitle("Export Notes (" + finalNotes.size() + ")")
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        launchMarkdownSave(buildMarkdown(finalNotes, true));
                    } else if (which == 1) {
                        launchMarkdownSave(buildMarkdown(finalNotes, false));
                    } else {
                        launchPdfPrint(buildHtml(finalNotes));
                    }
                })
                .setNegativeButton("Cancel", (d, w) -> finish())
                .setOnCancelListener(d -> finish())
                .show();
    }

    private void launchMarkdownSave(String md) {
        pendingMarkdown = md;
        String stamp = new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/markdown");
        intent.putExtra(Intent.EXTRA_TITLE, "jwlibrary-notes-" + stamp + ".md");
        try {
            startActivityForResult(intent, REQ_CREATE_MD);
        } catch (Throwable t) {
            Log.w(TAG, "Failed to open SAF file picker", t);
            Toast.makeText(this, "Could not open file picker: " + t.getMessage(), Toast.LENGTH_LONG).show();
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_CREATE_MD && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try (OutputStream os = getContentResolver().openOutputStream(uri, "wt")) {
                if (os != null && pendingMarkdown != null) {
                    os.write(pendingMarkdown.getBytes(StandardCharsets.UTF_8));
                    os.flush();
                }
                Toast.makeText(this, "Notes exported to Markdown!", Toast.LENGTH_SHORT).show();
            } catch (Throwable t) {
                Log.w(TAG, "Failed writing markdown export", t);
                Toast.makeText(this, "Export failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
        finish();
    }

    private void launchPdfPrint(String html) {
        try {
            printWebView = new WebView(this);
            printWebView.setWebViewClient(new WebViewClient() {
                @Override
                public void onPageFinished(WebView view, String url) {
                    try {
                        PrintManager pm = (PrintManager) getSystemService(Context.PRINT_SERVICE);
                        if (pm != null) {
                            String jobName = "JW Library Notes " + new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
                            PrintDocumentAdapter adapter = view.createPrintDocumentAdapter(jobName);
                            pm.print(jobName, adapter, new PrintAttributes.Builder().build());
                        } else {
                            Toast.makeText(NotesExportActivity.this, "Print service unavailable", Toast.LENGTH_SHORT).show();
                        }
                    } catch (Throwable t) {
                        Log.w(TAG, "PDF print failed", t);
                        Toast.makeText(NotesExportActivity.this, "PDF export failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
                    } finally {
                        finish();
                    }
                }
            });
            printWebView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
        } catch (Throwable t) {
            Log.w(TAG, "Failed to initialize WebView for PDF export", t);
            Toast.makeText(this, "PDF export failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
            finish();
        }
    }

    private List<NoteEntry> loadNotes() {
        File dbFile = CloudSyncManager.findUserDataDb(this);
        if (dbFile == null || !dbFile.isFile()) {
            return null;
        }
        List<NoteEntry> list = new ArrayList<>();
        Map<Integer, NoteEntry> byId = new LinkedHashMap<>();
        SQLiteDatabase db = null;
        try {
            db = SQLiteDatabase.openDatabase(dbFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
            String sql = "SELECT n.NoteId, n.Title, n.Content, n.LastModified, "
                    + "l.BookNumber, l.ChapterNumber, l.KeySymbol, l.Title "
                    + "FROM Note n LEFT JOIN Location l ON n.LocationId = l.LocationId "
                    + "ORDER BY n.LastModified DESC";
            try (Cursor c = db.rawQuery(sql, null)) {
                while (c.moveToNext()) {
                    int noteId = c.getInt(0);
                    String title = c.getString(1);
                    String content = c.getString(2);
                    String modified = c.getString(3);
                    int bookNum = c.isNull(4) ? 0 : c.getInt(4);
                    int chapter = c.isNull(5) ? 0 : c.getInt(5);
                    String keySym = c.getString(6);
                    String locTitle = c.getString(7);
                    String loc = formatLocation(bookNum, chapter, keySym, locTitle);
                    NoteEntry entry = new NoteEntry(title, content, modified, loc);
                    list.add(entry);
                    byId.put(noteId, entry);
                }
            }

            String tagSql = "SELECT tm.NoteId, t.Name FROM TagMap tm "
                    + "INNER JOIN Tag t ON tm.TagId = t.TagId "
                    + "WHERE tm.NoteId IS NOT NULL ORDER BY t.Name ASC";
            try (Cursor tc = db.rawQuery(tagSql, null)) {
                while (tc.moveToNext()) {
                    NoteEntry entry = byId.get(tc.getInt(0));
                    String tagName = tc.getString(1);
                    if (entry != null && tagName != null && !tagName.isEmpty()) {
                        entry.tags.add(tagName);
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed reading notes from DB", t);
        } finally {
            if (db != null) {
                try { db.close(); } catch (Throwable ignored) {}
            }
        }
        return list;
    }

    private static String formatLocation(int bookNum, int chapter, String keySym, String locTitle) {
        if (bookNum >= 1 && bookNum <= BibleReadingStore.BOOK_NAMES.length) {
            String name = BibleReadingStore.BOOK_NAMES[bookNum - 1];
            return chapter > 0 ? (name + " " + chapter) : name;
        }
        if (locTitle != null && !locTitle.trim().isEmpty()) {
            return (keySym != null && !keySym.isEmpty()) ? (locTitle.trim() + " (" + keySym + ")") : locTitle.trim();
        }
        return keySym != null ? keySym : "";
    }

    private static String buildMarkdown(List<NoteEntry> notes, boolean groupByTag) {
        StringBuilder sb = new StringBuilder();
        sb.append("# JW Library Notes\n\n");
        sb.append("_Exported ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(new Date()))
                .append(" • ").append(notes.size()).append(" notes_\n\n");

        if (!groupByTag) {
            for (NoteEntry n : notes) {
                appendMarkdownNote(sb, n);
            }
            return sb.toString();
        }

        Map<String, List<NoteEntry>> grouped = new LinkedHashMap<>();
        List<String> tagOrder = new ArrayList<>();
        List<NoteEntry> untagged = new ArrayList<>();
        for (NoteEntry n : notes) {
            if (n.tags.isEmpty()) {
                untagged.add(n);
            } else {
                for (String tag : n.tags) {
                    if (!grouped.containsKey(tag)) {
                        grouped.put(tag, new ArrayList<>());
                        tagOrder.add(tag);
                    }
                    grouped.get(tag).add(n);
                }
            }
        }
        Collections.sort(tagOrder, String.CASE_INSENSITIVE_ORDER);
        for (String tag : tagOrder) {
            sb.append("## #").append(tag).append("\n\n");
            for (NoteEntry n : grouped.get(tag)) {
                appendMarkdownNote(sb, n);
            }
        }
        if (!untagged.isEmpty()) {
            sb.append("## Untagged\n\n");
            for (NoteEntry n : untagged) {
                appendMarkdownNote(sb, n);
            }
        }
        return sb.toString();
    }

    private static void appendMarkdownNote(StringBuilder sb, NoteEntry n) {
        String heading = !n.title.trim().isEmpty() ? n.title.trim()
                : (!n.locationLabel.isEmpty() ? n.locationLabel : "Untitled Note");
        sb.append("### ").append(heading).append("\n");
        if (!n.locationLabel.isEmpty() || !n.tags.isEmpty() || !n.lastModified.isEmpty()) {
            sb.append("_");
            boolean first = true;
            if (!n.locationLabel.isEmpty()) {
                sb.append(n.locationLabel);
                first = false;
            }
            if (!n.tags.isEmpty()) {
                if (!first) sb.append(" • ");
                for (int i = 0; i < n.tags.size(); i++) {
                    if (i > 0) sb.append(", ");
                    sb.append("#").append(n.tags.get(i));
                }
                first = false;
            }
            if (!n.lastModified.isEmpty()) {
                if (!first) sb.append(" • ");
                sb.append(n.lastModified.length() >= 10 ? n.lastModified.substring(0, 10) : n.lastModified);
            }
            sb.append("_\n\n");
        }
        if (!n.content.trim().isEmpty()) {
            sb.append(n.content.trim()).append("\n\n");
        }
        sb.append("---\n\n");
    }

    private static String buildHtml(List<NoteEntry> notes) {
        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html><html><head><meta charset='utf-8'><style>")
                .append("body{font-family:sans-serif;color:#111;margin:24px;line-height:1.5;}")
                .append("h1{font-size:20px;border-bottom:2px solid #5b3c88;padding-bottom:6px;}")
                .append(".note{margin:16px 0;padding:12px;border:1px solid #ddd;border-radius:6px;page-break-inside:avoid;}")
                .append(".title{font-weight:700;font-size:15px;margin-bottom:4px;}")
                .append(".meta{font-size:12px;color:#555;margin-bottom:8px;}")
                .append(".body{white-space:pre-wrap;font-size:13px;}")
                .append("</style></head><body>");
        sb.append("<h1>JW Library Notes (").append(notes.size()).append(")</h1>");
        for (NoteEntry n : notes) {
            String title = !n.title.trim().isEmpty() ? n.title.trim()
                    : (!n.locationLabel.isEmpty() ? n.locationLabel : "Untitled Note");
            sb.append("<div class='note'><div class='title'>").append(esc(title)).append("</div>");
            StringBuilder meta = new StringBuilder();
            if (!n.locationLabel.isEmpty()) meta.append(n.locationLabel);
            if (!n.tags.isEmpty()) {
                if (meta.length() > 0) meta.append(" • ");
                for (int i = 0; i < n.tags.size(); i++) {
                    if (i > 0) meta.append(", ");
                    meta.append("#").append(n.tags.get(i));
                }
            }
            if (!n.lastModified.isEmpty()) {
                if (meta.length() > 0) meta.append(" • ");
                meta.append(n.lastModified.length() >= 10 ? n.lastModified.substring(0, 10) : n.lastModified);
            }
            if (meta.length() > 0) {
                sb.append("<div class='meta'>").append(esc(meta.toString())).append("</div>");
            }
            sb.append("<div class='body'>").append(esc(n.content.trim())).append("</div></div>");
        }
        sb.append("</body></html>");
        return sb.toString();
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
