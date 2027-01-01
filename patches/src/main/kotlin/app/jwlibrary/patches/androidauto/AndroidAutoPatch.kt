package app.jwlibrary.patches.androidauto

import app.jwlibrary.patches.shared.Constants.COMPATIBILITY_JW_LIBRARY
import app.jwlibrary.patches.shared.TAURI_WEBVIEW_CLASS
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.booleanOption
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceFile
import com.android.tools.smali.dexlib2.AccessFlags
import org.w3c.dom.Document
import org.w3c.dom.Element

private const val CAR_APP_METADATA_NAME = "com.google.android.gms.car.application"
private const val CAR_ICON_METADATA_NAME = "com.google.android.gms.car.notification.SmallIcon"
private const val ACTION_MEDIA_BROWSER_SERVICE = "android.media.browse.MediaBrowserService"
private const val ACTION_MEDIA_BUTTON = "android.intent.action.MEDIA_BUTTON"
private const val NATIVE_AUDIO_SERVICE_NAME = "org.jw.jwlibrary.mobile.media.AudioService"

@Suppress("unused")
val androidAutoSupportPatch = patch(
    name = "Android Auto support",
    description = "Adds native Android Auto media browsing and playback support to JW Library " +
        "(Playlists, Downloaded Library Audio, Music, Recent tracks, voice search, and live sync " +
        "with phone playback). Requires enabling \"Unknown sources\" in Android Auto Developer Settings.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_JW_LIBRARY)

    extendWith("extensions/jwlibrary-androidauto.mpe")

    val includeVideoAudioInPlaylistsOption by booleanOption(
        key = "includeVideoAudioInPlaylists",
        default = true,
        title = "Play video audio in playlists",
        description = "Allow audio-only playback of downloaded videos (such as talks or dramas) " +
            "included in your JW Library playlists while driving.",
    )

    val keepPlayingWhenSwipedOption by booleanOption(
        key = "keepPlayingWhenSwiped",
        default = true,
        title = "Keep playing when app is swiped away",
        description = "Prevents Android from stopping JW Library's audio service when the app " +
            "is swiped away from Recents while connected to Android Auto.",
    )

    execute {
        val isTauri = classDefByOrNull(TAURI_WEBVIEW_CLASS) != null

        // 1. Add Android Auto media descriptor XML resource.
        resourceFile("res/xml/automotive_app_desc.xml", false).apply {
            parentFile?.mkdirs()
            writeText(
                """
                <?xml version="1.0" encoding="utf-8"?>
                <automotiveApp>
                    <uses name="media" />
                </automotiveApp>
                """.trimIndent() + "\n"
            )
        }

        // 2. Patch AndroidManifest.xml to declare Android Auto media support and register our MediaBrowserService.
        val keepPlayingWhenSwiped = keepPlayingWhenSwipedOption != false
        val carIconRef = if (isTauri) "@mipmap/ic_launcher" else "@drawable/jw_notification"
        document("AndroidManifest.xml").use { doc ->
            patchManifest(doc, keepPlayingWhenSwiped, carIconRef)
        }

        // 3. Configure extension option for video audio inside playlists.
        val includeVideoAudio = includeVideoAudioInPlaylistsOption != false
        IncludeVideoAudioConfigFingerprint.method.addInstructions(
            0,
            """
                const/4 v0, ${if (includeVideoAudio) "0x1" else "0x0"}
                return v0
            """.trimIndent(),
        )

        if (!isTauri) {
            // 4. Resolve MediaSessionCompat$Token -> platform Object token getter dynamically (R8-safe).
            val tokenClass = classDefBy(MEDIA_SESSION_TOKEN_CLASS)
            val getPlatformTokenMethod = tokenClass.methods.firstOrNull { method ->
                (method.accessFlags and AccessFlags.STATIC.value) == 0 &&
                    (method.accessFlags and AccessFlags.CONSTRUCTOR.value) == 0 &&
                    method.parameters.isEmpty() &&
                    method.returnType == "Ljava/lang/Object;"
            } ?: throw PatchException("Could not find platform token getter on $MEDIA_SESSION_TOKEN_CLASS")
            val getPlatformTokenSmali =
                "${getPlatformTokenMethod.definingClass}->${getPlatformTokenMethod.name}()${getPlatformTokenMethod.returnType}"

            // 5. Hook AudioService session attachment so phone-started audio mirrors to Android Auto.
            val attachMatches = AudioServiceAttachSessionFingerprint.instructionMatches
            val mediaSessionFieldRef = attachMatches[0].fieldReference
            val getSessionTokenMethodRef = attachMatches[1].methodReference

            val mediaSessionFieldSmali =
                "${mediaSessionFieldRef.definingClass}->${mediaSessionFieldRef.name}:${mediaSessionFieldRef.type}"
            val getSessionTokenSmali =
                "${getSessionTokenMethodRef.definingClass}->${getSessionTokenMethodRef.name}()${getSessionTokenMethodRef.returnType}"

            val attachInsertIndex = attachMatches[1].index
            AudioServiceAttachSessionFingerprint.method.addInstructions(
                attachInsertIndex,
                """
                    iget-object t0, p0, $mediaSessionFieldSmali
                    if-eqz t0, :jw_auto_skip_ready
                    invoke-virtual { t0 }, $getSessionTokenSmali
                    move-result-object t0
                    if-eqz t0, :jw_auto_skip_ready
                    invoke-virtual { t0 }, $getPlatformTokenSmali
                    move-result-object t0
                    invoke-static { p0, t0 }, $EXTENSION_BRIDGE_CLASS->onAppSessionReady(Landroid/content/Context;Ljava/lang/Object;)V
                    :jw_auto_skip_ready
                    nop
                """.trimIndent(),
            )

            // 6. Hook AudioService session teardown so Android Auto detaches cleanly when phone playback stops.
            AudioServiceReleaseSessionFingerprint.method.addInstructions(
                0,
                """
                    invoke-static { p1 }, $EXTENSION_BRIDGE_CLASS->onAppSessionReleased(Z)V
                """.trimIndent(),
            )
        }
    }
}

private fun patchManifest(doc: Document, keepPlayingWhenSwiped: Boolean, carIconRef: String) {
    val application = doc.getElementsByTagName("application").item(0) as? Element
        ?: throw PatchException("AndroidManifest.xml is missing <application>")

    // Declare Android Auto media capability meta-data.
    ensureMetaData(
        doc = doc,
        parent = application,
        name = CAR_APP_METADATA_NAME,
        resource = "@xml/automotive_app_desc",
    )

    // Declare small notification icon for Android Auto.
    ensureMetaData(
        doc = doc,
        parent = application,
        name = CAR_ICON_METADATA_NAME,
        resource = carIconRef,
    )

    // Update JW Library's native AudioService:
    // AudioService extends android.app.Service and returns null from onBind(), so its
    // MediaBrowserService intent-filter would cause Android Auto to fail to connect or show duplicates.
    val services = childElements(application, "service")
    for (service in services) {
        val serviceName = service.getAttribute("android:name")
        if (serviceName == NATIVE_AUDIO_SERVICE_NAME || serviceName == ".media.AudioService") {
            removeActionsFromService(
                service,
                setOf(ACTION_MEDIA_BROWSER_SERVICE, ACTION_MEDIA_BUTTON),
            )
            if (keepPlayingWhenSwiped && service.hasAttribute("android:stopWithTask")) {
                service.setAttribute("android:stopWithTask", "false")
            }
        }
    }

    // Register our exported MediaBrowserService if not already present.
    val alreadyDeclared = childElements(application, "service").any {
        it.getAttribute("android:name") == EXTENSION_SERVICE_NAME
    }
    if (!alreadyDeclared) {
        val autoService = doc.createElement("service").apply {
            setAttribute("android:name", EXTENSION_SERVICE_NAME)
            setAttribute("android:exported", "true")
            setAttribute("android:foregroundServiceType", "mediaPlayback")
        }
        val intentFilter = doc.createElement("intent-filter").apply {
            appendChild(
                doc.createElement("action").apply {
                    setAttribute("android:name", ACTION_MEDIA_BROWSER_SERVICE)
                },
            )
            appendChild(
                doc.createElement("action").apply {
                    setAttribute("android:name", ACTION_MEDIA_BUTTON)
                },
            )
        }
        autoService.appendChild(intentFilter)
        application.appendChild(autoService)
    }
}

private fun ensureMetaData(doc: Document, parent: Element, name: String, resource: String) {
    val existing = childElements(parent, "meta-data").firstOrNull {
        it.getAttribute("android:name") == name
    }
    if (existing != null) {
        existing.setAttribute("android:resource", resource)
        return
    }
    val metaData = doc.createElement("meta-data").apply {
        setAttribute("android:name", name)
        setAttribute("android:resource", resource)
    }
    parent.appendChild(metaData)
}

private fun removeActionsFromService(service: Element, actionsToRemove: Set<String>) {
    val filters = childElements(service, "intent-filter")
    for (filter in filters) {
        val actions = childElements(filter, "action")
        for (action in actions) {
            if (action.getAttribute("android:name") in actionsToRemove) {
                filter.removeChild(action)
            }
        }
        // Remove empty intent-filters so Android manifest validation stays clean.
        if (childElements(filter, "action").isEmpty()) {
            service.removeChild(filter)
        }
    }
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
