package app.jwlibrary.extension.meetingtimes;

import android.content.Context;
import android.util.Log;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;

/**
 * Holds weak references to the meeting-time Preference rows inside JW Library's
 * Settings screen so their summaries stay in sync immediately after the user
 * picks a new time in MeetingTimePickerActivity.
 */
public final class MeetingTimesSettingsHelper {

    private static final String TAG = "MeetingTimesSettings";

    private static WeakReference<Object> midweekPrefRef = new WeakReference<>(null);
    private static WeakReference<Object> weekendPrefRef = new WeakReference<>(null);
    private static String setSummaryMethodName;

    private MeetingTimesSettingsHelper() {
    }

    @SuppressWarnings("unused")
    public static void bindPreferences(
            Context context,
            Object midweekPref,
            Object weekendPref,
            String summaryMethodName
    ) {
        midweekPrefRef = new WeakReference<>(midweekPref);
        weekendPrefRef = new WeakReference<>(weekendPref);
        setSummaryMethodName = summaryMethodName;
        refreshPreferenceSummaries(context);
    }

    public static void refreshPreferenceSummaries(Context context) {
        if (context == null || setSummaryMethodName == null || setSummaryMethodName.isEmpty()) {
            return;
        }
        applySummary(midweekPrefRef.get(), MeetingTimesPreferences.getFormattedMidweekTime(context));
        applySummary(weekendPrefRef.get(), MeetingTimesPreferences.getFormattedWeekendTime(context));
    }

    private static void applySummary(Object preference, CharSequence summary) {
        if (preference == null || summary == null) {
            return;
        }
        try {
            Method method = findSummaryMethod(preference.getClass(), setSummaryMethodName);
            if (method != null) {
                method.setAccessible(true);
                method.invoke(preference, summary);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Unable to update preference summary", t);
        }
    }

    private static Method findSummaryMethod(Class<?> clazz, String name) {
        Class<?> current = clazz;
        while (current != null && current != Object.class) {
            try {
                return current.getDeclaredMethod(name, CharSequence.class);
            } catch (NoSuchMethodException ignored) {
                current = current.getSuperclass();
            }
        }
        return null;
    }
}
