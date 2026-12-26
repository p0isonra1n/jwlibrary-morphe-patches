package app.jwlibrary.patches.meetingtimes

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import app.morphe.patcher.string

internal const val SETTINGS_ACTIVITY_CLASS = "Lorg/jw/jwlibrary/mobile/activity/Settings;"
internal const val SETTINGS_FRAGMENT_CLASS = "Lorg/jw/jwlibrary/mobile/activity/Settings\$a;"
internal const val PREFERENCE_CLASS = "Landroidx/preference/Preference;"
internal const val MEETING_TIMES_BRIDGE_CLASS = "Lapp/jwlibrary/extension/meetingtimes/MeetingTimesWebBridge;"
internal const val MEETING_TIMES_SETTINGS_HELPER_CLASS = "Lapp/jwlibrary/extension/meetingtimes/MeetingTimesSettingsHelper;"
internal const val MEETING_TIME_PICKER_ACTIVITY_NAME = "app.jwlibrary.extension.meetingtimes.MeetingTimePickerActivity"

/**
 * Matches k0.M(String) which dispatches ActionCreators.setPrimaryContent(json) to the
 * primary document WebView.
 */
internal object SetPrimaryContentFingerprint : Fingerprint(
    definingClass = "Lorg/jw/jwlibrary/mobile/webapp/",
    returnType = "V",
    parameters = listOf("Ljava/lang/String;"),
    filters = listOf(
        string("ActionCreators.setPrimaryContent("),
    ),
)

/**
 * Matches Settings$a.M2() where JW Library binds summaries and click listeners
 * for its PreferenceScreen entries.
 */
internal object SettingsBindPreferencesFingerprint : Fingerprint(
    definingClass = SETTINGS_FRAGMENT_CLASS,
    returnType = "V",
    parameters = emptyList(),
    filters = listOf(
        methodCall(
            returnType = PREFERENCE_CLASS,
            parameters = listOf("Ljava/lang/CharSequence;"),
        ),
        methodCall(
            definingClass = PREFERENCE_CLASS,
            returnType = "V",
            parameters = listOf("Ljava/lang/CharSequence;"),
        ),
    ),
)

/**
 * Matches Settings.onDestroy() so toggling the meeting times switch or changing times
 * refreshes any open Christian Life and Ministry document when leaving Settings.
 */
internal object SettingsOnDestroyFingerprint : Fingerprint(
    definingClass = SETTINGS_ACTIVITY_CLASS,
    name = "onDestroy",
    returnType = "V",
    parameters = emptyList(),
)
