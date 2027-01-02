package app.jwlibrary.patches.meetingtimes

import app.jwlibrary.patches.shared.Constants.COMPATIBILITY_JW_LIBRARY
import app.jwlibrary.patches.shared.TAURI_BRIDGE_CLASS
import app.jwlibrary.patches.shared.TAURI_WEBVIEW_CLASS
import app.jwlibrary.patches.shared.TauriMeetingTimesFlagFingerprint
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

private const val KEY_CATEGORY_MEETINGS = "jwl_category_meetings"
private const val KEY_ENABLED = "jwl_meeting_times_enabled"
private const val KEY_MIDWEEK_TIME = "jwl_midweek_meeting_time"
private const val KEY_WEEKEND_TIME = "jwl_weekend_meeting_time"

@Suppress("unused")
val meetingTimesPatch = patch(
    name = "Meeting part start times",
    description = "Adds a Meetings section in JW Library Settings to configure your congregation's " +
        "meeting start times, and displays the scheduled start time next to every part when viewing " +
        "the Christian Life and Ministry meeting workbook.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_JW_LIBRARY)

    extendWith("extensions/jwlibrary-androidauto.mpe")

    execute {
        // 1. Register MeetingTimePickerActivity in AndroidManifest.xml.
        document("AndroidManifest.xml").use { doc ->
            registerPickerActivity(doc)
        }

        if (classDefByOrNull(TAURI_WEBVIEW_CLASS) != null) {
            TauriMeetingTimesFlagFingerprint.method.addInstructions(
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
            return@execute
        }

        // 2. Add the Meetings preference category to res/xml/preferences.xml.
        document("res/xml/preferences.xml").use { doc ->
            addMeetingTimePreferences(doc)
        }

        // 3. Hook primary WebView content dispatch to inject start-time badges on CLM (mwb) schedules.
        SetPrimaryContentFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0, p1 }, $MEETING_TIMES_BRIDGE_CLASS->onSetPrimaryContent(Landroid/webkit/WebView;Ljava/lang/String;)V
            """.trimIndent(),
        )

        // 4. Hook Settings$a preference binding to populate and register the saved meeting time summaries.
        val bindMatches = SettingsBindPreferencesFingerprint.instructionMatches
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

        SettingsBindPreferencesFingerprint.method.addInstructions(
            0,
            """
                const-string t0, "$KEY_MIDWEEK_TIME"
                invoke-virtual { p0, t0 }, $findPrefSmali
                move-result-object t0
                const-string t1, "$KEY_WEEKEND_TIME"
                invoke-virtual { p0, t1 }, $findPrefSmali
                move-result-object t1
                if-eqz t0, :jwl_skip_meeting_prefs
                invoke-virtual { t0 }, $getContextSmali
                move-result-object t2
                const-string t3, "${setSummaryMethodRef.name}"
                invoke-static { t2, t0, t1, t3 }, $MEETING_TIMES_SETTINGS_HELPER_CLASS->bindPreferences(Landroid/content/Context;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/String;)V
                :jwl_skip_meeting_prefs
                nop
            """.trimIndent(),
        )

        // 5. Refresh any open CLM document when Settings closes (covers toggling the switch).
        SettingsOnDestroyFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0 }, $MEETING_TIMES_BRIDGE_CLASS->refreshActiveWebView(Landroid/content/Context;)V
            """.trimIndent(),
        )
    }
}

private fun registerPickerActivity(doc: Document) {
    val application = doc.getElementsByTagName("application").item(0) as? Element
        ?: throw PatchException("AndroidManifest.xml is missing <application>")

    val existing = childElements(application, "activity").any {
        it.getAttribute("android:name") == MEETING_TIME_PICKER_ACTIVITY_NAME
    }
    if (existing) return

    val activity = doc.createElement("activity").apply {
        setAttribute("android:name", MEETING_TIME_PICKER_ACTIVITY_NAME)
        setAttribute("android:exported", "false")
        setAttribute("android:excludeFromRecents", "true")
        setAttribute("android:theme", "@android:style/Theme.Translucent.NoTitleBar")
    }
    application.appendChild(activity)
}

private fun addMeetingTimePreferences(doc: Document) {
    val root = doc.documentElement
        ?: throw PatchException("res/xml/preferences.xml has no root element")

    if (childElements(root, "PreferenceCategory").any { it.getAttribute("android:key") == KEY_CATEGORY_MEETINGS }) {
        return
    }

    val category = doc.createElement("PreferenceCategory").apply {
        setAttributeNS(ANDROID_NS, "android:title", "MEETINGS")
        setAttributeNS(ANDROID_NS, "android:key", KEY_CATEGORY_MEETINGS)
        setAttributeNS(APP_NS, "app:iconSpaceReserved", "false")
    }

    val enableSwitch = doc.createElement("SwitchPreference").apply {
        setAttributeNS(ANDROID_NS, "android:title", "Show meeting part start times")
        setAttributeNS(ANDROID_NS, "android:key", KEY_ENABLED)
        setAttributeNS(
            ANDROID_NS,
            "android:summary",
            "Show scheduled start times next to each part in the Christian Life and Ministry meeting",
        )
        setAttributeNS(ANDROID_NS, "android:defaultValue", "true")
        setAttributeNS(APP_NS, "app:iconSpaceReserved", "false")
    }
    category.appendChild(enableSwitch)

    category.appendChild(
        createTimePreference(
            doc = doc,
            key = KEY_MIDWEEK_TIME,
            title = "Midweek meeting start time",
            defaultSummary = "7:00 PM",
            meetingType = "midweek",
        ),
    )

    category.appendChild(
        createTimePreference(
            doc = doc,
            key = KEY_WEEKEND_TIME,
            title = "Weekend meeting start time",
            defaultSummary = "10:00 AM",
            meetingType = "weekend",
        ),
    )

    // Insert right after the first PreferenceCategory (Appearance & Display) so it is easy to find.
    val categories = childElements(root, "PreferenceCategory")
    val insertBeforeNode = categories.getOrNull(1)
    if (insertBeforeNode != null) {
        root.insertBefore(category, insertBeforeNode)
    } else {
        root.appendChild(category)
    }
}

private fun createTimePreference(
    doc: Document,
    key: String,
    title: String,
    defaultSummary: String,
    @Suppress("UNUSED_PARAMETER") meetingType: String,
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
