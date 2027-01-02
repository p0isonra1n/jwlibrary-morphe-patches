package app.jwlibrary.patches.shared

import app.morphe.patcher.fingerprint
import app.morphe.patcher.patch.PatchException
import com.android.tools.smali.dexlib2.AccessFlags
import org.w3c.dom.Document
import org.w3c.dom.Element

internal const val TAURI_WEBVIEW_CLASS = "Lorg/jw/jwlibrary/mobile/RustWebView;"
internal const val TAURI_WEBVIEW_CLIENT_CLASS = "Lorg/jw/jwlibrary/mobile/RustWebViewClient;"
internal const val TAURI_MAIN_ACTIVITY_CLASS = "Lorg/jw/jwlibrary/mobile/MainActivity;"
internal const val TAURI_BRIDGE_CLASS = "Lapp/jwlibrary/extension/tauri/TauriWebBridge;"
internal const val BG_VIDEO_PREFS_CLASS = "Lapp/jwlibrary/extension/bgvideo/BackgroundVideoPreferences;"

internal val TauriWebViewLoadUrlFingerprint = fingerprint {
    accessFlags(AccessFlags.PUBLIC, AccessFlags.FINAL)
    returns("V")
    parameters("Ljava/lang/String;")
    custom { method, classDef ->
        classDef.type == TAURI_WEBVIEW_CLASS && method.name == "loadUrl"
    }
}

internal val TauriWebViewOnPageFinishedFingerprint = fingerprint {
    accessFlags(AccessFlags.PUBLIC, AccessFlags.FINAL)
    returns("V")
    parameters("Landroid/webkit/WebView;", "Ljava/lang/String;")
    custom { method, classDef ->
        classDef.type == TAURI_WEBVIEW_CLIENT_CLASS && method.name == "onPageFinished"
    }
}

internal val TauriMainActivityOnResumeFingerprint = fingerprint {
    accessFlags(AccessFlags.PUBLIC, AccessFlags.FINAL)
    returns("V")
    parameters()
    custom { method, classDef ->
        classDef.type == TAURI_MAIN_ACTIVITY_CLASS && method.name == "onResume"
    }
}

internal val TauriMainActivityOnPauseFingerprint = fingerprint {
    accessFlags(AccessFlags.PUBLIC, AccessFlags.FINAL)
    returns("V")
    parameters()
    custom { method, classDef ->
        classDef.type == TAURI_MAIN_ACTIVITY_CLASS && method.name == "onPause"
    }
}

internal val TauriMeetingTimesFlagFingerprint = fingerprint {
    accessFlags(AccessFlags.PUBLIC, AccessFlags.STATIC)
    returns("Z")
    parameters()
    custom { method, classDef ->
        classDef.type == TAURI_BRIDGE_CLASS && method.name == "isMeetingTimesPatchEnabled"
    }
}

internal val TauriCloudSyncFlagFingerprint = fingerprint {
    accessFlags(AccessFlags.PUBLIC, AccessFlags.STATIC)
    returns("Z")
    parameters()
    custom { method, classDef ->
        classDef.type == TAURI_BRIDGE_CLASS && method.name == "isCloudSyncPatchEnabled"
    }
}

internal val TauriExtraHighlightsFlagFingerprint = fingerprint {
    accessFlags(AccessFlags.PUBLIC, AccessFlags.STATIC)
    returns("Z")
    parameters()
    custom { method, classDef ->
        classDef.type == TAURI_BRIDGE_CLASS && method.name == "isExtraHighlightsPatchEnabled"
    }
}

internal val TauriReadingFlagFingerprint = fingerprint {
    accessFlags(AccessFlags.PUBLIC, AccessFlags.STATIC)
    returns("Z")
    parameters()
    custom { method, classDef ->
        classDef.type == TAURI_BRIDGE_CLASS && method.name == "isReadingCustomizationPatchEnabled"
    }
}

internal val TauriBibleTrackerFlagFingerprint = fingerprint {
    accessFlags(AccessFlags.PUBLIC, AccessFlags.STATIC)
    returns("Z")
    parameters()
    custom { method, classDef ->
        classDef.type == TAURI_BRIDGE_CLASS && method.name == "isBibleTrackerPatchEnabled"
    }
}

internal val TauriNotesExportFlagFingerprint = fingerprint {
    accessFlags(AccessFlags.PUBLIC, AccessFlags.STATIC)
    returns("Z")
    parameters()
    custom { method, classDef ->
        classDef.type == TAURI_BRIDGE_CLASS && method.name == "isNotesExportPatchEnabled"
    }
}

internal val TauriBgVideoFlagFingerprint = fingerprint {
    accessFlags(AccessFlags.PUBLIC, AccessFlags.STATIC)
    returns("Z")
    parameters()
    custom { method, classDef ->
        classDef.type == TAURI_BRIDGE_CLASS && method.name == "isBackgroundVideoPatchEnabled"
    }
}

internal fun registerTranslucentActivity(doc: Document, activityClassName: String) {
    val application = doc.getElementsByTagName("application").item(0) as? Element
        ?: throw PatchException("AndroidManifest.xml is missing <application>")

    val children = application.childNodes
    for (i in 0 until children.length) {
        val node = children.item(i)
        if (node is Element && node.tagName == "activity" &&
            node.getAttribute("android:name") == activityClassName
        ) {
            return
        }
    }

    val activity = doc.createElement("activity").apply {
        setAttribute("android:name", activityClassName)
        setAttribute("android:exported", "false")
        setAttribute("android:excludeFromRecents", "true")
        setAttribute("android:theme", "@android:style/Theme.Translucent.NoTitleBar")
    }
    application.appendChild(activity)
}
