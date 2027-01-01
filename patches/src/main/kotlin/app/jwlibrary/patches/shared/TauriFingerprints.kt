package app.jwlibrary.patches.shared

import app.morphe.patcher.fingerprint
import com.android.tools.smali.dexlib2.AccessFlags

internal const val TAURI_WEBVIEW_CLASS = "Lorg/jw/jwlibrary/mobile/RustWebView;"
internal const val TAURI_WEBVIEW_CLIENT_CLASS = "Lorg/jw/jwlibrary/mobile/RustWebViewClient;"
internal const val TAURI_MAIN_ACTIVITY_CLASS = "Lorg/jw/jwlibrary/mobile/MainActivity;"
internal const val TAURI_BRIDGE_CLASS = "Lapp/jwlibrary/extension/tauri/TauriWebBridge;"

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
