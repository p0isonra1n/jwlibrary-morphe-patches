package app.jwlibrary.patches.bibletracker

import app.jwlibrary.patches.shared.Constants.COMPATIBILITY_JW_LIBRARY
import app.jwlibrary.patches.shared.TAURI_BRIDGE_CLASS
import app.jwlibrary.patches.shared.TAURI_WEBVIEW_CLASS
import app.jwlibrary.patches.shared.TauriBibleTrackerFlagFingerprint
import app.jwlibrary.patches.shared.TauriWebViewLoadUrlFingerprint
import app.jwlibrary.patches.shared.TauriWebViewOnPageFinishedFingerprint
import app.jwlibrary.patches.shared.registerTranslucentActivity
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.patch

private const val BIBLE_TRACKER_ACTIVITY_NAME = "app.jwlibrary.extension.bibletracker.BibleReadingTrackerActivity"

@Suppress("unused")
val bibleReadingTrackerPatch = patch(
    name = "Bible reading tracker",
    description = "Adds a 1-year Bible reading plan tracker (all 66 books / 1,189 chapters) with daily " +
        "streak tracking in JW Library Settings. Syncs automatically via Google Drive Cloud Sync.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_JW_LIBRARY)

    extendWith("extensions/jwlibrary-androidauto.mpe")

    execute {
        document("AndroidManifest.xml").use { doc ->
            registerTranslucentActivity(doc, BIBLE_TRACKER_ACTIVITY_NAME)
        }

        if (classDefByOrNull(TAURI_WEBVIEW_CLASS) != null) {
            TauriBibleTrackerFlagFingerprint.method.addInstructions(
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
