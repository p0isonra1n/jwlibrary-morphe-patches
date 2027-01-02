package app.jwlibrary.patches.reading

import app.jwlibrary.patches.shared.Constants.COMPATIBILITY_JW_LIBRARY
import app.jwlibrary.patches.shared.TAURI_BRIDGE_CLASS
import app.jwlibrary.patches.shared.TAURI_WEBVIEW_CLASS
import app.jwlibrary.patches.shared.TauriReadingFlagFingerprint
import app.jwlibrary.patches.shared.TauriWebViewLoadUrlFingerprint
import app.jwlibrary.patches.shared.TauriWebViewOnPageFinishedFingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.patch

@Suppress("unused")
val readingCustomizationPatch = patch(
    name = "Reading & display customization",
    description = "Adds OLED pure-black dark mode (#000000) and customizable reading typography " +
        "(font family including dyslexia-friendly mode, line spacing, and page margins) in JW Library Settings.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_JW_LIBRARY)

    extendWith("extensions/jwlibrary-androidauto.mpe")

    execute {
        if (classDefByOrNull(TAURI_WEBVIEW_CLASS) != null) {
            TauriReadingFlagFingerprint.method.addInstructions(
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
        }
    }
}
