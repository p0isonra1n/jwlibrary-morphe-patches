package app.jwlibrary.extension.reading;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persists OLED pure-black dark mode and reading typography settings
 * (font family, line spacing, and page margins).
 */
public final class ReadingPreferences {

    private static final String PREFS_NAME = "jwlibrary_morphe_reading";
    private static final String KEY_OLED_BLACK = "oled_black";
    private static final String KEY_FONT_FAMILY = "font_family";
    private static final String KEY_LINE_SPACING = "line_spacing";
    private static final String KEY_PAGE_MARGINS = "page_margins";
    private static final String KEY_RIGHT_STUDY_PANE = "right_study_pane";
    private static final String KEY_PURPLE_BIBLE_BOOKS = "purple_bible_books";

    public static final String FONT_DEFAULT = "default";
    public static final String FONT_SERIF = "serif";
    public static final String FONT_SANS = "sans";
    public static final String FONT_DYSLEXIC = "dyslexic";

    public static final String SPACING_DEFAULT = "default";
    public static final String SPACING_COMPACT = "compact";
    public static final String SPACING_RELAXED = "relaxed";
    public static final String SPACING_SPACIOUS = "spacious";

    public static final String MARGINS_DEFAULT = "default";
    public static final String MARGINS_NARROW = "narrow";
    public static final String MARGINS_WIDE = "wide";

    private ReadingPreferences() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isOledBlack(Context context) {
        return prefs(context).getBoolean(KEY_OLED_BLACK, false);
    }

    public static void setOledBlack(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_OLED_BLACK, enabled).apply();
    }

    public static String getFontFamily(Context context) {
        return prefs(context).getString(KEY_FONT_FAMILY, FONT_DEFAULT);
    }

    public static void setFontFamily(Context context, String font) {
        prefs(context).edit().putString(KEY_FONT_FAMILY, font != null ? font : FONT_DEFAULT).apply();
    }

    public static String getLineSpacing(Context context) {
        return prefs(context).getString(KEY_LINE_SPACING, SPACING_DEFAULT);
    }

    public static void setLineSpacing(Context context, String spacing) {
        prefs(context).edit().putString(KEY_LINE_SPACING, spacing != null ? spacing : SPACING_DEFAULT).apply();
    }

    public static String getPageMargins(Context context) {
        return prefs(context).getString(KEY_PAGE_MARGINS, MARGINS_DEFAULT);
    }

    public static void setPageMargins(Context context, String margins) {
        prefs(context).edit().putString(KEY_PAGE_MARGINS, margins != null ? margins : MARGINS_DEFAULT).apply();
    }

    public static boolean isRightStudyPane(Context context) {
        return prefs(context).getBoolean(KEY_RIGHT_STUDY_PANE, false);
    }

    public static void setRightStudyPane(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_RIGHT_STUDY_PANE, enabled).apply();
    }

    public static boolean isPurpleBibleBooks(Context context) {
        return prefs(context).getBoolean(KEY_PURPLE_BIBLE_BOOKS, false);
    }

    public static void setPurpleBibleBooks(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_PURPLE_BIBLE_BOOKS, enabled).apply();
    }
}
