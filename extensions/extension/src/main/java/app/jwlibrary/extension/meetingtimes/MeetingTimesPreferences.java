package app.jwlibrary.extension.meetingtimes;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.text.format.DateFormat;

import java.util.Calendar;
import java.util.Locale;

/**
 * Stores and formats user-configured meeting start times in JW Library's
 * default SharedPreferences (so SwitchPreference and custom time pickers
 * share the same preference store).
 */
public final class MeetingTimesPreferences {

    public static final String KEY_ENABLED = "jwl_meeting_times_enabled";
    public static final String KEY_MIDWEEK_PREF = "jwl_midweek_meeting_time";
    public static final String KEY_WEEKEND_PREF = "jwl_weekend_meeting_time";

    private static final String KEY_MIDWEEK_HOUR = "jwl_midweek_meeting_hour";
    private static final String KEY_MIDWEEK_MINUTE = "jwl_midweek_meeting_minute";
    private static final String KEY_WEEKEND_HOUR = "jwl_weekend_meeting_hour";
    private static final String KEY_WEEKEND_MINUTE = "jwl_weekend_meeting_minute";

    public static final int DEFAULT_MIDWEEK_HOUR = 19; // 7:00 PM
    public static final int DEFAULT_MIDWEEK_MINUTE = 0;
    public static final int DEFAULT_WEEKEND_HOUR = 10; // 10:00 AM
    public static final int DEFAULT_WEEKEND_MINUTE = 0;

    private MeetingTimesPreferences() {
    }

    private static SharedPreferences getPrefs(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
    }

    public static boolean isEnabled(Context context) {
        return getPrefs(context).getBoolean(KEY_ENABLED, true);
    }

    public static void setEnabled(Context context, boolean enabled) {
        getPrefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    public static int getMidweekHour(Context context) {
        return clampHour(getPrefs(context).getInt(KEY_MIDWEEK_HOUR, DEFAULT_MIDWEEK_HOUR));
    }

    public static int getMidweekMinute(Context context) {
        return clampMinute(getPrefs(context).getInt(KEY_MIDWEEK_MINUTE, DEFAULT_MIDWEEK_MINUTE));
    }

    public static int getMidweekStartTotalMinutes(Context context) {
        return getMidweekHour(context) * 60 + getMidweekMinute(context);
    }

    public static void setMidweekTime(Context context, int hour, int minute) {
        getPrefs(context).edit()
                .putInt(KEY_MIDWEEK_HOUR, clampHour(hour))
                .putInt(KEY_MIDWEEK_MINUTE, clampMinute(minute))
                .apply();
    }

    public static int getWeekendHour(Context context) {
        return clampHour(getPrefs(context).getInt(KEY_WEEKEND_HOUR, DEFAULT_WEEKEND_HOUR));
    }

    public static int getWeekendMinute(Context context) {
        return clampMinute(getPrefs(context).getInt(KEY_WEEKEND_MINUTE, DEFAULT_WEEKEND_MINUTE));
    }

    public static void setWeekendTime(Context context, int hour, int minute) {
        getPrefs(context).edit()
                .putInt(KEY_WEEKEND_HOUR, clampHour(hour))
                .putInt(KEY_WEEKEND_MINUTE, clampMinute(minute))
                .apply();
    }

    public static String getFormattedMidweekTime(Context context) {
        return formatTime(context, getMidweekHour(context), getMidweekMinute(context));
    }

    public static String getFormattedWeekendTime(Context context) {
        return formatTime(context, getWeekendHour(context), getWeekendMinute(context));
    }

    public static String formatTime(Context context, int hour, int minute) {
        boolean is24Hour = DateFormat.is24HourFormat(context);
        if (is24Hour) {
            return String.format(Locale.getDefault(), "%02d:%02d", clampHour(hour), clampMinute(minute));
        }
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, clampHour(hour));
        cal.set(Calendar.MINUTE, clampMinute(minute));
        return DateFormat.getTimeFormat(context).format(cal.getTime());
    }

    private static int clampHour(int hour) {
        return Math.max(0, Math.min(23, hour));
    }

    private static int clampMinute(int minute) {
        return Math.max(0, Math.min(59, minute));
    }
}
