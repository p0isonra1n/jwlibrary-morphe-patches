package app.jwlibrary.patches.bgvideo

import app.jwlibrary.patches.shared.BG_VIDEO_PREFS_CLASS
import app.jwlibrary.patches.shared.Constants.COMPATIBILITY_JW_LIBRARY
import app.jwlibrary.patches.shared.TAURI_BRIDGE_CLASS
import app.jwlibrary.patches.shared.TAURI_MAIN_ACTIVITY_CLASS
import app.jwlibrary.patches.shared.TAURI_WEBVIEW_CLASS
import app.jwlibrary.patches.shared.TauriBgVideoFlagFingerprint
import app.jwlibrary.patches.shared.TauriMainActivityOnPauseFingerprint
import app.jwlibrary.patches.shared.TauriWebViewLoadUrlFingerprint
import app.jwlibrary.patches.shared.TauriWebViewOnPageFinishedFingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.patch
import com.android.tools.smali.dexlib2.Opcode

@Suppress("unused")
val backgroundVideoPatch = patch(
    name = "Background audio for videos",
    description = "Keeps video audio playing when you lock the screen or switch apps in JW Library, " +
        "with a toggle in Settings.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_JW_LIBRARY)

    extendWith("extensions/jwlibrary-androidauto.mpe")

    execute {
        if (classDefByOrNull(TAURI_WEBVIEW_CLASS) != null) {
            TauriBgVideoFlagFingerprint.method.addInstructions(
                0,
                """
                    const/4 v0, 0x1
                    return v0
                """.trimIndent(),
            )
            TauriWebViewLoadUrlFingerprint.method.addInstructions(
                0,
                """
                    invoke-static { p0 }, $TAURI_BRIDGE_CLASS->attach(Landroid/webkit/WebView;)V
                """.trimIndent(),
            )
            TauriWebViewOnPageFinishedFingerprint.method.addInstructions(
                0,
                """
                    invoke-static { p1, p2 }, $TAURI_BRIDGE_CLASS->onPageFinished(Landroid/webkit/WebView;Ljava/lang/String;)V
                """.trimIndent(),
            )

            // Resolve MainActivity's RustWebView field dynamically (R8-safe) and keep WebView resumed on pause.
            // Insert at index 0 where p0 is guaranteed to still hold MainActivity (R8 reuses p0 later in onPause).
            val mainActClass = classDefBy(TAURI_MAIN_ACTIVITY_CLASS)
            val webViewField = mainActClass.fields.firstOrNull { it.type == TAURI_WEBVIEW_CLASS }
                ?: throw PatchException("Could not find RustWebView field on $TAURI_MAIN_ACTIVITY_CLASS")
            val fieldSmali = "${webViewField.definingClass}->${webViewField.name}:${webViewField.type}"

            TauriMainActivityOnPauseFingerprint.method.addInstructions(
                0,
                """
                    iget-object t0, p0, $fieldSmali
                    invoke-static { p0, t0 }, $BG_VIDEO_PREFS_CLASS->onActivityPause(Landroid/content/Context;Landroid/webkit/WebView;)V
                """.trimIndent(),
            )
        }
    }
}
