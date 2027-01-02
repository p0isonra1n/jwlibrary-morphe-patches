package app.jwlibrary.patches.notesexport

import app.jwlibrary.patches.shared.Constants.COMPATIBILITY_JW_LIBRARY
import app.jwlibrary.patches.shared.TAURI_BRIDGE_CLASS
import app.jwlibrary.patches.shared.TAURI_WEBVIEW_CLASS
import app.jwlibrary.patches.shared.TauriNotesExportFlagFingerprint
import app.jwlibrary.patches.shared.TauriWebViewLoadUrlFingerprint
import app.jwlibrary.patches.shared.TauriWebViewOnPageFinishedFingerprint
import app.jwlibrary.patches.shared.registerTranslucentActivity
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.patch

private const val NOTES_EXPORT_ACTIVITY_NAME = "app.jwlibrary.extension.notesexport.NotesExportActivity"

@Suppress("unused")
val notesExportPatch = patch(
    name = "Export notes (Markdown / PDF)",
    description = "Adds an Export Notes option in JW Library Settings to export all personal notes and " +
        "tags to Markdown (.md, grouped by tag or chronological) or printable PDF.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_JW_LIBRARY)

    extendWith("extensions/jwlibrary-androidauto.mpe")

    execute {
        document("AndroidManifest.xml").use { doc ->
            registerTranslucentActivity(doc, NOTES_EXPORT_ACTIVITY_NAME)
        }

        if (classDefByOrNull(TAURI_WEBVIEW_CLASS) != null) {
            TauriNotesExportFlagFingerprint.method.addInstructions(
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
