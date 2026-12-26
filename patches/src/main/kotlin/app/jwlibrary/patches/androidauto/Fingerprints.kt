package app.jwlibrary.patches.androidauto

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import com.android.tools.smali.dexlib2.Opcode

internal const val AUDIO_SERVICE_CLASS = "Lorg/jw/jwlibrary/mobile/media/AudioService;"
internal const val MEDIA_SESSION_COMPAT_CLASS = "Landroid/support/v4/media/session/MediaSessionCompat;"
internal const val MEDIA_SESSION_TOKEN_CLASS = "Landroid/support/v4/media/session/MediaSessionCompat\$Token;"
internal const val EXTENSION_BRIDGE_CLASS = "Lapp/jwlibrary/extension/androidauto/JwAutoSessionBridge;"
internal const val EXTENSION_REPOSITORY_CLASS = "Lapp/jwlibrary/extension/androidauto/JwAutoRepository;"
internal const val EXTENSION_SERVICE_NAME = "app.jwlibrary.extension.androidauto.JwAutoMediaBrowserService"

/**
 * Matches AudioService's method that connects its active MediaSessionCompat token
 * to PlayerNotificationManager (AudioService.j() in JW Library 15.10).
 */
internal object AudioServiceAttachSessionFingerprint : Fingerprint(
    definingClass = AUDIO_SERVICE_CLASS,
    returnType = "V",
    parameters = emptyList(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = MEDIA_SESSION_COMPAT_CLASS,
        ),
        methodCall(
            definingClass = MEDIA_SESSION_COMPAT_CLASS,
            returnType = MEDIA_SESSION_TOKEN_CLASS,
        ),
    ),
)

/**
 * Matches AudioService's cleanup method that tears down and clears its MediaSessionCompat
 * (AudioService.o(boolean) in JW Library 15.10).
 */
internal object AudioServiceReleaseSessionFingerprint : Fingerprint(
    definingClass = AUDIO_SERVICE_CLASS,
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = MEDIA_SESSION_COMPAT_CLASS,
        ),
    ),
)

/**
 * Matches our extension's configuration method controlling whether downloaded videos
 * inside user playlists are exposed for audio-only playback in Android Auto.
 */
internal object IncludeVideoAudioConfigFingerprint : Fingerprint(
    definingClass = EXTENSION_REPOSITORY_CLASS,
    name = "isIncludeVideoAudioInPlaylists",
    returnType = "Z",
    parameters = emptyList(),
)
