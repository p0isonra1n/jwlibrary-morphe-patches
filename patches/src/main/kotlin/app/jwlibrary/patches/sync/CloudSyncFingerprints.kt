package app.jwlibrary.patches.sync

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import app.morphe.patcher.string

internal const val SILO_CONTAINER_CLASS = "Lorg/jw/jwlibrary/mobile/activity/SiloContainer;"
internal const val SETTINGS_FRAGMENT_CLASS = "Lorg/jw/jwlibrary/mobile/activity/Settings\$a;"
internal const val PREFERENCE_CLASS = "Landroidx/preference/Preference;"

internal const val CLOUD_SYNC_MANAGER_CLASS = "Lapp/jwlibrary/extension/sync/CloudSyncManager;"
internal const val CLOUD_SYNC_SETTINGS_HELPER_CLASS = "Lapp/jwlibrary/extension/sync/CloudSyncSettingsHelper;"
internal const val CLOUD_SYNC_ACTIVITY_NAME = "app.jwlibrary.extension.sync.CloudSyncActivity"

/**
 * Matches SiloContainer.onResume() to trigger debounced automatic background sync
 * whenever the user opens or returns to JW Library.
 */
internal object SiloContainerOnResumeFingerprint : Fingerprint(
    definingClass = SILO_CONTAINER_CLASS,
    name = "onResume",
    returnType = "V",
    parameters = emptyList(),
)

/**
 * Matches Settings$a preference binding so we can populate the dynamic Cloud Sync summaries.
 */
internal object CloudSyncSettingsBindFingerprint : Fingerprint(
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
 * Matches the RxJava Consumer (rb.c$d$g) that reopens userData.db and emits a fresh
 * database connection into JW Library's UserdataManager BehaviorSubject after restore.
 */
internal object UserdataReloaderAcceptFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Lkotlin/Unit;"),
    filters = listOf(
        string("userData.db"),
    ),
)
