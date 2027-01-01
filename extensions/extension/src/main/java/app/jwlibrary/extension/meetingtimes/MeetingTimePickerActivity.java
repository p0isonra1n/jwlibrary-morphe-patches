package app.jwlibrary.extension.meetingtimes;

import android.app.Activity;
import android.app.TimePickerDialog;
import android.content.res.Configuration;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.widget.Toast;

/**
 * Lightweight transparent dialog activity launched directly from JW Library's
 * Settings preference row to pick the Midweek or Weekend meeting start time.
 */
public final class MeetingTimePickerActivity extends Activity {

    public static final String EXTRA_MEETING_TYPE = "meeting_type";
    public static final String TYPE_MIDWEEK = "midweek";
    public static final String TYPE_WEEKEND = "weekend";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        String type = getIntent() != null ? getIntent().getStringExtra(EXTRA_MEETING_TYPE) : TYPE_MIDWEEK;
        boolean isWeekend = TYPE_WEEKEND.equals(type);

        int initialHour = isWeekend
                ? MeetingTimesPreferences.getWeekendHour(this)
                : MeetingTimesPreferences.getMidweekHour(this);
        int initialMinute = isWeekend
                ? MeetingTimesPreferences.getWeekendMinute(this)
                : MeetingTimesPreferences.getMidweekMinute(this);

        boolean is24Hour = DateFormat.is24HourFormat(this);
        boolean isNight = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int dialogTheme = isNight
                ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;

        TimePickerDialog dialog = new TimePickerDialog(
                this,
                dialogTheme,
                (view, hourOfDay, minute) -> {
                    if (isWeekend) {
                        MeetingTimesPreferences.setWeekendTime(this, hourOfDay, minute);
                    } else {
                        MeetingTimesPreferences.setMidweekTime(this, hourOfDay, minute);
                    }
                    MeetingTimesSettingsHelper.refreshPreferenceSummaries(this);
                    MeetingTimesWebBridge.refreshActiveWebView(this);
                    app.jwlibrary.extension.tauri.TauriWebBridge.refreshWebView(this);

                    String formatted = MeetingTimesPreferences.formatTime(this, hourOfDay, minute);
                    String label = isWeekend ? "Weekend" : "Midweek";
                    Toast.makeText(this, label + " meeting start time: " + formatted, Toast.LENGTH_SHORT).show();
                    finish();
                },
                initialHour,
                initialMinute,
                is24Hour
        );

        dialog.setTitle(isWeekend ? "Weekend meeting start time" : "Midweek meeting start time");
        dialog.setOnCancelListener(d -> finish());
        dialog.setOnDismissListener(d -> {
            if (!isFinishing()) {
                finish();
            }
        });
        dialog.show();
    }
}
