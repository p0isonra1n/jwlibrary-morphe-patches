package app.jwlibrary.extension.meetingtimes;

import android.content.Context;
import android.content.Intent;
import android.util.Log;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;

/**
 * Holds weak references to the meeting-time Preference rows inside JW Library's
 * Settings screen so their Intents (compatible with cloned package names) and
 * summaries stay in sync immediately after the user picks a new time.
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

        if (context != null) {
            if (midweekPref != null) {
                Intent intent = new Intent(context, MeetingTimePickerActivity.class);
                intent.putExtra(MeetingTimePickerActivity.EXTRA_MEETING_TYPE, MeetingTimePickerActivity.TYPE_MIDWEEK);
                applyIntent(midweekPref, intent);
            }
            if (weekendPref != null) {
                Intent intent = new Intent(context, MeetingTimePickerActivity.class);
                intent.putExtra(MeetingTimePickerActivity.EXTRA_MEETING_TYPE, MeetingTimePickerActivity.TYPE_WEEKEND);
                applyIntent(weekendPref, intent);
            }
        }
        refreshPreferenceSummaries(context);
    }

    public static void refreshPreferenceSummaries(Context context) {
        if (context == null || setSummaryMethodName == null || setSummaryMethodName.isEmpty()) {
            return;
        }
        applySummary(midweekPrefRef.get(), MeetingTimesPreferences.getFormattedMidweekTime(context));
        applySummary(weekendPrefRef.get(), MeetingTimesPreferences.getFormattedWeekendTime(context));
    }

    private static void applyIntent(Object preference, Intent intent) {
        if (preference == null || intent == null) {
            return;
        }
        try {
            Class<?> current = preference.getClass();
            while (current != null && current != Object.class) {
                for (Method m : current.getDeclaredMethods()) {
                    Class<?>[] params = m.getParameterTypes();
                    if (params.length == 1 && params[0] == Intent.class && m.getReturnType() == void.class) {
                        m.setAccessible(true);
                        m.invoke(preference, intent);
                        return;
                    }
                }
                current = current.getSuperclass();
            }
        } catch (Throwable t) {
            Log.w(TAG, "Unable to set preference intent", t);
        }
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
