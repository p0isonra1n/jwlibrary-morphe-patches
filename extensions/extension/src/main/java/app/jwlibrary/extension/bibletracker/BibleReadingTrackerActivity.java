package app.jwlibrary.extension.bibletracker;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.ContextThemeWrapper;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

import app.jwlibrary.extension.tauri.TauriWebBridge;

/**
 * Native dialog activity for tracking 1-year Bible reading progress across all 66 books.
 */
public final class BibleReadingTrackerActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        showOverviewDialog();
    }

    private ContextThemeWrapper themedContext() {
        boolean isNight = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int theme = isNight
                ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
        return new ContextThemeWrapper(this, theme);
    }

    private void showOverviewDialog() {
        int read = BibleReadingStore.getTotalReadCount(this);
        double pct = (read * 100.0) / BibleReadingStore.TOTAL_CHAPTERS;
        int streak = BibleReadingStore.getStreakDays(this);
        List<int[]> next = BibleReadingStore.getNextUnreadChapters(this, 4);

        StringBuilder msg = new StringBuilder();
        msg.append(String.format(Locale.getDefault(),
                "Progress: %d / %d chapters (%.1f%%)\n", read, BibleReadingStore.TOTAL_CHAPTERS, pct));
        msg.append("Daily streak: ").append(streak).append(streak == 1 ? " day\n" : " days\n");
        if (!next.isEmpty()) {
            msg.append("\nUp next (1-year pace ~3-4 chapters/day):\n");
            for (int[] item : next) {
                msg.append("• ").append(BibleReadingStore.BOOK_NAMES[item[0] - 1])
                        .append(" ").append(item[1]).append("\n");
            }
        } else {
            msg.append("\nAll 1,189 chapters completed!");
        }

        new AlertDialog.Builder(themedContext())
                .setTitle("Bible Reading Tracker")
                .setMessage(msg.toString().trim())
                .setPositiveButton("Today's Chapters", (d, w) -> showTodayDialog())
                .setNeutralButton("Browse Books", (d, w) -> showBooksDialog())
                .setNegativeButton("Close", (d, w) -> finishAndRefresh())
                .setOnCancelListener(d -> finishAndRefresh())
                .show();
    }

    private void showTodayDialog() {
        final List<int[]> next = BibleReadingStore.getNextUnreadChapters(this, 4);
        if (next.isEmpty()) {
            Toast.makeText(this, "You've completed the entire Bible!", Toast.LENGTH_SHORT).show();
            showOverviewDialog();
            return;
        }
        String[] labels = new String[next.size()];
        boolean[] checked = new boolean[next.size()];
        for (int i = 0; i < next.size(); i++) {
            int[] item = next.get(i);
            labels[i] = BibleReadingStore.BOOK_NAMES[item[0] - 1] + " " + item[1];
            checked[i] = false;
        }

        new AlertDialog.Builder(themedContext())
                .setTitle("Mark Today's Reading")
                .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("Save", (d, w) -> {
                    int marked = 0;
                    for (int i = 0; i < next.size(); i++) {
                        if (checked[i]) {
                            BibleReadingStore.setRead(this, next.get(i)[0], next.get(i)[1], true);
                            marked++;
                        }
                    }
                    if (marked > 0) {
                        Toast.makeText(this, "Marked " + marked + " chapter(s) read", Toast.LENGTH_SHORT).show();
                    }
                    showOverviewDialog();
                })
                .setNegativeButton("Back", (d, w) -> showOverviewDialog())
                .setOnCancelListener(d -> showOverviewDialog())
                .show();
    }

    private void showBooksDialog() {
        String[] items = new String[BibleReadingStore.BOOK_NAMES.length];
        for (int i = 0; i < items.length; i++) {
            int bookNum = i + 1;
            int read = BibleReadingStore.getBookReadCount(this, bookNum);
            int total = BibleReadingStore.BOOK_CHAPTERS[i];
            String check = (read == total) ? "✓ " : "";
            items[i] = check + BibleReadingStore.BOOK_NAMES[i] + " (" + read + "/" + total + ")";
        }

        new AlertDialog.Builder(themedContext())
                .setTitle("Select Bible Book")
                .setItems(items, (d, which) -> showBookChaptersDialog(which + 1))
                .setNegativeButton("Back", (d, w) -> showOverviewDialog())
                .setOnCancelListener(d -> showOverviewDialog())
                .show();
    }

    private void showBookChaptersDialog(final int bookNum) {
        final String bookName = BibleReadingStore.BOOK_NAMES[bookNum - 1];
        final int total = BibleReadingStore.BOOK_CHAPTERS[bookNum - 1];
        String[] labels = new String[total];
        final boolean[] checked = new boolean[total];
        for (int ch = 1; ch <= total; ch++) {
            labels[ch - 1] = "Chapter " + ch;
            checked[ch - 1] = BibleReadingStore.isRead(this, bookNum, ch);
        }

        new AlertDialog.Builder(themedContext())
                .setTitle(bookName)
                .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> {
                    checked[which] = isChecked;
                    BibleReadingStore.setRead(this, bookNum, which + 1, isChecked);
                })
                .setPositiveButton("Done", (d, w) -> showBooksDialog())
                .setNeutralButton("Mark All Read", (d, w) -> {
                    BibleReadingStore.setBookRead(this, bookNum, true);
                    Toast.makeText(this, "Marked all of " + bookName + " read", Toast.LENGTH_SHORT).show();
                    showBooksDialog();
                })
                .setOnCancelListener(d -> showBooksDialog())
                .show();
    }

    private void finishAndRefresh() {
        TauriWebBridge.refreshWebView(this);
        finish();
    }
}
