package app.jwlibrary.patches.sync

import app.jwlibrary.patches.shared.Constants.COMPATIBILITY_JW_LIBRARY
import app.jwlibrary.patches.shared.TAURI_BRIDGE_CLASS
import app.jwlibrary.patches.shared.TAURI_WEBVIEW_CLASS
import app.jwlibrary.patches.shared.TauriCloudSyncFlagFingerprint
import app.jwlibrary.patches.shared.TauriMainActivityOnResumeFingerprint
import app.jwlibrary.patches.shared.TauriWebViewLoadUrlFingerprint
import app.jwlibrary.patches.shared.TauriWebViewOnPageFinishedFingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.patch
import com.android.tools.smali.dexlib2.AccessFlags
import org.w3c.dom.Document
import org.w3c.dom.Element

private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
private const val APP_NS = "http://schemas.android.com/apk/res-auto"

private const val KEY_CATEGORY_CLOUD_SYNC = "jwl_category_cloud_sync"
private const val KEY_SYNC_FILE = "jwl_cloud_sync_file"
private const val KEY_SYNC_NOW = "jwl_cloud_sync_now"
private const val KEY_AUTO_SYNC = "jwl_cloud_sync_auto"

@Suppress("unused")
val cloudSyncPatch = patch(
    name = "Cloud sync (Google Drive)",
    description = "Adds automatic 3-way merge syncing for notes, highlights, extra highlight colors, " +
        "tags, favorites, bookmarks, and study input fields via a shared Google Drive sync file " +
        "(zero OAuth setup required). Auto-syncs on app open/resume and adds a Cloud Sync section " +
        "to JW Library Settings.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_JW_LIBRARY)

    extendWith("extensions/jwlibrary-androidauto.mpe")

    execute {
        // 1. Register CloudSyncActivity in AndroidManifest.xml.
        document("AndroidManifest.xml").use { doc ->
            registerCloudSyncActivity(doc)
        }

        if (classDefByOrNull(TAURI_WEBVIEW_CLASS) != null) {
            TauriCloudSyncFlagFingerprint.method.addInstructions(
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
            TauriMainActivityOnResumeFingerprint.method.addInstructions(
                0,
                """
                    invoke-static { p0 }, $CLOUD_SYNC_MANAGER_CLASS->onAppResumed(Landroid/content/Context;)V
                """.trimIndent(),
            )
            return@execute
        }

        // 2. Add CLOUD SYNC category to res/xml/preferences.xml.
        document("res/xml/preferences.xml").use { doc ->
            addCloudSyncPreferences(doc)
        }

        // 3. Hook Settings$a preference binding to populate live Cloud Sync summaries.
        val bindMatches = CloudSyncSettingsBindFingerprint.instructionMatches
        val findPrefMethodRef = bindMatches[0].methodReference
        val setSummaryMethodRef = bindMatches[1].methodReference

        val findPrefSmali =
            "${findPrefMethodRef.definingClass}->${findPrefMethodRef.name}(Ljava/lang/CharSequence;)${findPrefMethodRef.returnType}"

        val prefClass = classDefBy(PREFERENCE_CLASS)
        val getContextMethod = prefClass.methods.firstOrNull { method ->
            (method.accessFlags and AccessFlags.STATIC.value) == 0 &&
                (method.accessFlags and AccessFlags.CONSTRUCTOR.value) == 0 &&
                method.parameters.isEmpty() &&
                method.returnType == "Landroid/content/Context;"
        } ?: throw PatchException("Could not find Context getter on $PREFERENCE_CLASS")
        val getContextSmali =
            "${getContextMethod.definingClass}->${getContextMethod.name}()${getContextMethod.returnType}"

        CloudSyncSettingsBindFingerprint.method.addInstructions(
            0,
            """
                const-string t0, "$KEY_SYNC_FILE"
                invoke-virtual { p0, t0 }, $findPrefSmali
                move-result-object t0
                const-string t1, "$KEY_SYNC_NOW"
                invoke-virtual { p0, t1 }, $findPrefSmali
                move-result-object t1
                if-eqz t0, :jwl_skip_cloud_sync_prefs
                invoke-virtual { t0 }, $getContextSmali
                move-result-object t2
                const-string t3, "${setSummaryMethodRef.name}"
                invoke-static { t2, t0, t1, t3 }, $CLOUD_SYNC_SETTINGS_HELPER_CLASS->bindPreferences(Landroid/content/Context;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/String;)V
                :jwl_skip_cloud_sync_prefs
                nop
            """.trimIndent(),
        )

        // 4. Hook SiloContainer.onResume() to trigger debounced automatic background sync.
        SiloContainerOnResumeFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0 }, $CLOUD_SYNC_MANAGER_CLASS->onAppResumed(Landroid/content/Context;)V
            """.trimIndent(),
        )

        // 5. Capture JW Library's live UserdataManager database reloader consumer (rb.c$d$g)
        // so Notes, Tags, Highlights, and Bookmarks refresh immediately after sync without restarting.
        val reloaderMethod = UserdataReloaderAcceptFingerprint.method
        val reloaderClass = UserdataReloaderAcceptFingerprint.classDef
        val reloaderCtor = reloaderClass.methods.firstOrNull { method ->
            (method.accessFlags and AccessFlags.CONSTRUCTOR.value) != 0 &&
                (method.accessFlags and AccessFlags.STATIC.value) == 0
        } ?: throw PatchException("Could not find constructor on ${reloaderClass.type}")
        val returnVoidIndices = reloaderCtor.implementation!!.instructions
            .withIndex()
            .filter { it.value.opcode == com.android.tools.smali.dexlib2.Opcode.RETURN_VOID }
            .map { it.index }
            .reversed()
        for (idx in returnVoidIndices) {
            reloaderCtor.addInstructions(
                idx,
                """
                    const-string t0, "${reloaderMethod.name}"
                    invoke-static { p0, t0 }, $CLOUD_SYNC_MANAGER_CLASS->registerUserdataReloader(Ljava/lang/Object;Ljava/lang/String;)V
                """.trimIndent(),
            )
        }
    }
}

private fun registerCloudSyncActivity(doc: Document) {
    val application = doc.getElementsByTagName("application").item(0) as? Element
        ?: throw PatchException("AndroidManifest.xml is missing <application>")

    val existing = childElements(application, "activity").any {
        it.getAttribute("android:name") == CLOUD_SYNC_ACTIVITY_NAME
    }
    if (existing) return

    val activity = doc.createElement("activity").apply {
        setAttribute("android:name", CLOUD_SYNC_ACTIVITY_NAME)
        setAttribute("android:exported", "false")
        setAttribute("android:excludeFromRecents", "true")
        setAttribute("android:theme", "@android:style/Theme.Translucent.NoTitleBar")
    }
    application.appendChild(activity)
}

private fun addCloudSyncPreferences(doc: Document) {
    val root = doc.documentElement
        ?: throw PatchException("res/xml/preferences.xml has no root element")

    if (childElements(root, "PreferenceCategory").any { it.getAttribute("android:key") == KEY_CATEGORY_CLOUD_SYNC }) {
        return
    }

    val category = doc.createElement("PreferenceCategory").apply {
        setAttributeNS(ANDROID_NS, "android:title", "CLOUD SYNC")
        setAttributeNS(ANDROID_NS, "android:key", KEY_CATEGORY_CLOUD_SYNC)
        setAttributeNS(APP_NS, "app:iconSpaceReserved", "false")
    }

    category.appendChild(
        createActionPreference(
            doc = doc,
            key = KEY_SYNC_FILE,
            title = "Google Drive sync file",
            defaultSummary = "Tap to create or link a Google Drive sync file",
            action = "setup",
        ),
    )

    category.appendChild(
        createActionPreference(
            doc = doc,
            key = KEY_SYNC_NOW,
            title = "Sync now",
            defaultSummary = "Merge notes, highlights, tags, bookmarks & study inputs now",
            action = "sync_now",
        ),
    )

    val autoSyncSwitch = doc.createElement("SwitchPreference").apply {
        setAttributeNS(ANDROID_NS, "android:title", "Auto-sync on app open")
        setAttributeNS(ANDROID_NS, "android:key", KEY_AUTO_SYNC)
        setAttributeNS(
            ANDROID_NS,
            "android:summary",
            "Automatically merge changes with Google Drive when opening JW Library",
        )
        setAttributeNS(ANDROID_NS, "android:defaultValue", "true")
        setAttributeNS(APP_NS, "app:iconSpaceReserved", "false")
    }
    category.appendChild(autoSyncSwitch)

    // Place right after the first PreferenceCategory (alongside Meetings) so it's easy to find.
    val categories = childElements(root, "PreferenceCategory")
    val insertBeforeNode = categories.getOrNull(1)
    if (insertBeforeNode != null) {
        root.insertBefore(category, insertBeforeNode)
    } else {
        root.appendChild(category)
    }
}

private fun createActionPreference(
    doc: Document,
    key: String,
    title: String,
    defaultSummary: String,
    @Suppress("UNUSED_PARAMETER") action: String,
): Element = doc.createElement("Preference").apply {
    setAttributeNS(ANDROID_NS, "android:title", title)
    setAttributeNS(ANDROID_NS, "android:key", key)
    setAttributeNS(ANDROID_NS, "android:summary", defaultSummary)
    setAttributeNS(APP_NS, "app:iconSpaceReserved", "false")
}

private fun childElements(parent: Element, tagName: String): List<Element> {
    val result = mutableListOf<Element>()
    val nodes = parent.childNodes
    for (i in 0 until nodes.length) {
        val node = nodes.item(i)
        if (node is Element && node.tagName == tagName) {
            result.add(node)
        }
    }
    return result
}
