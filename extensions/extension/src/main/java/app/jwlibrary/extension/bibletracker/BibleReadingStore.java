package app.jwlibrary.extension.bibletracker;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Tracks completed Bible chapters (all 66 books / 1,189 chapters) and daily reading streak.
 * Syncs automatically via Cloud Sync when enabled.
 */
public final class BibleReadingStore {

    private static final String PREFS_NAME = "jwlibrary_morphe_bible_tracker";
    private static final String KEY_READ_SET = "read_chapters";
    private static final String KEY_STREAK_DAYS = "streak_days";
    private static final String KEY_LAST_READ_YMD = "last_read_ymd";

    public static final int TOTAL_CHAPTERS = 1189;

    public static final String[] BOOK_NAMES = {
            "Genesis", "Exodus", "Leviticus", "Numbers", "Deuteronomy",
            "Joshua", "Judges", "Ruth", "1 Samuel", "2 Samuel",
            "1 Kings", "2 Kings", "1 Chronicles", "2 Chronicles", "Ezra",
            "Nehemiah", "Esther", "Job", "Psalms", "Proverbs",
            "Ecclesiastes", "Song of Solomon", "Isaiah", "Jeremiah", "Lamentations",
            "Ezekiel", "Daniel", "Hosea", "Joel", "Amos",
            "Obadiah", "Jonah", "Micah", "Nahum", "Habakkuk",
            "Zephaniah", "Haggai", "Zechariah", "Malachi",
            "Matthew", "Mark", "Luke", "John", "Acts",
            "Romans", "1 Corinthians", "2 Corinthians", "Galatians", "Ephesians",
            "Philippians", "Colossians", "1 Thessalonians", "2 Thessalonians", "1 Timothy",
            "2 Timothy", "Titus", "Philemon", "Hebrews", "James",
            "1 Peter", "2 Peter", "1 John", "2 John", "3 John",
            "Jude", "Revelation"
    };

    public static final int[] BOOK_CHAPTERS = {
            50, 40, 27, 36, 34, 24, 21, 4, 31, 24,
            22, 25, 29, 36, 10, 13, 10, 42, 150, 31,
            12, 8, 66, 52, 5, 48, 12, 14, 3, 9,
            1, 4, 7, 3, 3, 3, 2, 14, 4,
            28, 16, 24, 21, 28, 16, 16, 13, 6, 6,
            4, 4, 5, 3, 6, 4, 3, 1, 13, 5,
            5, 3, 5, 1, 1, 1, 22
    };

    private BibleReadingStore() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static Set<String> getReadChapters(Context context) {
        Set<String> stored = prefs(context).getStringSet(KEY_READ_SET, null);
        return stored != null ? new HashSet<>(stored) : new HashSet<>();
    }

    public static boolean isRead(Context context, int bookNum, int chapter) {
        return getReadChapters(context).contains(bookNum + ":" + chapter);
    }

    public static void setRead(Context context, int bookNum, int chapter, boolean read) {
        Set<String> set = getReadChapters(context);
        String key = bookNum + ":" + chapter;
        if (read) {
            set.add(key);
            bumpStreak(context);
        } else {
            set.remove(key);
        }
        prefs(context).edit().putStringSet(KEY_READ_SET, set).apply();
    }

    public static void setBookRead(Context context, int bookNum, boolean read) {
        if (bookNum < 1 || bookNum > BOOK_CHAPTERS.length) return;
        Set<String> set = getReadChapters(context);
        int count = BOOK_CHAPTERS[bookNum - 1];
        for (int ch = 1; ch <= count; ch++) {
            String key = bookNum + ":" + ch;
            if (read) set.add(key);
            else set.remove(key);
        }
        if (read) {
            bumpStreak(context);
        }
        prefs(context).edit().putStringSet(KEY_READ_SET, set).apply();
    }

    public static int getBookReadCount(Context context, int bookNum) {
        if (bookNum < 1 || bookNum > BOOK_CHAPTERS.length) return 0;
        Set<String> set = getReadChapters(context);
        int count = 0;
        int total = BOOK_CHAPTERS[bookNum - 1];
        for (int ch = 1; ch <= total; ch++) {
            if (set.contains(bookNum + ":" + ch)) count++;
        }
        return count;
    }

    public static int getTotalReadCount(Context context) {
        return getReadChapters(context).size();
    }

    public static int getStreakDays(Context context) {
        SharedPreferences p = prefs(context);
        String lastYmd = p.getString(KEY_LAST_READ_YMD, "");
        int streak = p.getInt(KEY_STREAK_DAYS, 0);
        if (lastYmd == null || lastYmd.isEmpty()) return 0;
        String today = formatYmd(0);
        String yesterday = formatYmd(-1);
        if (today.equals(lastYmd) || yesterday.equals(lastYmd)) {
            return streak;
        }
        return 0;
    }

    public static List<int[]> getNextUnreadChapters(Context context, int limit) {
        Set<String> read = getReadChapters(context);
        List<int[]> result = new ArrayList<>();
        for (int b = 1; b <= BOOK_CHAPTERS.length && result.size() < limit; b++) {
            int maxCh = BOOK_CHAPTERS[b - 1];
            for (int ch = 1; ch <= maxCh && result.size() < limit; ch++) {
                if (!read.contains(b + ":" + ch)) {
                    result.add(new int[]{b, ch});
                }
            }
        }
        return result;
    }

    public static String getSummaryText(Context context) {
        int read = getTotalReadCount(context);
        double pct = (read * 100.0) / TOTAL_CHAPTERS;
        int streak = getStreakDays(context);
        String base = String.format(Locale.getDefault(), "%d / %d chapters (%.1f%%)", read, TOTAL_CHAPTERS, pct);
        if (streak > 0) {
            base += " • " + streak + "-day streak";
        }
        return base;
    }

    public static JSONObject exportJson(Context context) {
        JSONObject obj = new JSONObject();
        try {
            JSONArray arr = new JSONArray();
            for (String k : getReadChapters(context)) {
                arr.put(k);
            }
            obj.put("readChapters", arr);
            obj.put("streakDays", prefs(context).getInt(KEY_STREAK_DAYS, 0));
            obj.put("lastReadYmd", prefs(context).getString(KEY_LAST_READ_YMD, ""));
        } catch (Throwable ignored) {
        }
        return obj;
    }

    public static void mergeFromJson(Context context, JSONObject obj) {
        if (obj == null) return;
        try {
            Set<String> merged = getReadChapters(context);
            JSONArray arr = obj.optJSONArray("readChapters");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    String k = arr.optString(i, "");
                    if (!k.isEmpty()) merged.add(k);
                }
            }
            int remoteStreak = obj.optInt("streakDays", 0);
            String remoteYmd = obj.optString("lastReadYmd", "");
            SharedPreferences p = prefs(context);
            String localYmd = p.getString(KEY_LAST_READ_YMD, "");
            int localStreak = p.getInt(KEY_STREAK_DAYS, 0);

            SharedPreferences.Editor ed = p.edit().putStringSet(KEY_READ_SET, merged);
            if (remoteYmd.compareTo(localYmd) > 0) {
                ed.putString(KEY_LAST_READ_YMD, remoteYmd);
                ed.putInt(KEY_STREAK_DAYS, Math.max(localStreak, remoteStreak));
            } else if (remoteYmd.equals(localYmd) && remoteStreak > localStreak) {
                ed.putInt(KEY_STREAK_DAYS, remoteStreak);
            }
            ed.apply();
        } catch (Throwable ignored) {
        }
    }

    private static void bumpStreak(Context context) {
        SharedPreferences p = prefs(context);
        String today = formatYmd(0);
        String yesterday = formatYmd(-1);
        String last = p.getString(KEY_LAST_READ_YMD, "");
        int streak = p.getInt(KEY_STREAK_DAYS, 0);
        if (today.equals(last)) {
            return;
        }
        int nextStreak = yesterday.equals(last) ? (streak + 1) : 1;
        p.edit()
                .putString(KEY_LAST_READ_YMD, today)
                .putInt(KEY_STREAK_DAYS, nextStreak)
                .apply();
    }

    private static String formatYmd(int dayOffset) {
        Calendar cal = Calendar.getInstance();
        cal.add(Calendar.DAY_OF_YEAR, dayOffset);
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.getTime());
    }
}
