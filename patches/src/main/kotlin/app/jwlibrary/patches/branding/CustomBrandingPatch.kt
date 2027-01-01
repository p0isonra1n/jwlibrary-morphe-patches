package app.jwlibrary.patches.branding

import app.jwlibrary.patches.shared.Constants.COMPATIBILITY_JW_LIBRARY
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.booleanOption
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.stringOption
import app.morphe.patcher.patch.resourceFile
import org.w3c.dom.Document
import org.w3c.dom.Element

private const val DEFAULT_APP_NAME = "JW Library Morphe"
private val ORIGINAL_APP_LABEL_REFS = setOf(
    "@string/jw_library",
    "@string/app_name",
    "@string/main_activity_title",
)
private const val LAUNCHER_FOREGROUND_PATH = "res/drawable/ic_launcher_foreground.xml"
private const val ADAPTIVE_ICON_PATH = "res/mipmap-anydpi/ic_launcher.xml"

// Pill badge positioned inside the 66x66 adaptive icon safe zone (center at 54,54; radius 33).
private const val BADGE_PILL_PATH_DATA =
    "M39.5,72 L68.5,72 A4.5,4.5 0 0,1 68.5,81 L39.5,81 A4.5,4.5 0 0,1 39.5,72 Z"

// Geometric uppercase "MORPHE" strokes centered at x=54.0, y=76.5 inside the pill.
private const val BADGE_TEXT_PATH_DATA =
    // M
    "M40.1,78.7 L40.1,74.3 L42.1,77.1 L44.1,74.3 L44.1,78.7 " +
        // O
        "M47.3,74.3 C48.4,74.3 49.0,75.2 49.0,76.5 C49.0,77.8 48.4,78.7 47.3,78.7 " +
        "C46.2,78.7 45.6,77.8 45.6,76.5 C45.6,75.2 46.2,74.3 47.3,74.3 Z " +
        // R
        "M50.5,78.7 L50.5,74.3 L52.3,74.3 C53.1,74.3 53.6,74.8 53.6,75.5 " +
        "C53.6,76.2 53.1,76.6 52.3,76.6 L50.5,76.6 M52.2,76.6 L53.7,78.7 " +
        // P
        "M55.2,78.7 L55.2,74.3 L57.0,74.3 C57.8,74.3 58.3,74.8 58.3,75.55 " +
        "C58.3,76.3 57.8,76.8 57.0,76.8 L55.2,76.8 " +
        // H
        "M59.8,74.3 L59.8,78.7 M63.2,74.3 L63.2,78.7 M59.8,76.5 L63.2,76.5 " +
        // E
        "M67.9,74.3 L64.7,74.3 L64.7,78.7 L67.9,78.7 M64.7,76.5 L67.3,76.5"

@Suppress("unused")
val customBrandingPatch = patch(
    name = "Custom branding",
    description = "Updates JW Library's display name to \"$DEFAULT_APP_NAME\" and adds a Morphe " +
        "badge to the adaptive launcher icon.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_JW_LIBRARY)

    val appNameOption by stringOption(
        key = "appName",
        default = DEFAULT_APP_NAME,
        title = "App name",
        description = "Display name shown in the launcher, App Info, and Android Auto. " +
            "Leave blank to keep the original name.",
    )

    val changeIconOption by booleanOption(
        key = "changeIcon",
        default = true,
        title = "Add Morphe badge to app icon",
        description = "Adds a Morphe badge underneath the JW Library logo in the adaptive launcher icon.",
    )

    execute {
        val customAppName = appNameOption?.trim().orEmpty()
        if (customAppName.isNotEmpty()) {
            document("AndroidManifest.xml").use { doc ->
                patchAppLabels(doc, customAppName)
            }
        }

        if (changeIconOption != false) {
            val legacyForeground = runCatching { resourceFile(LAUNCHER_FOREGROUND_PATH, true) }.getOrNull()
            if (legacyForeground != null && legacyForeground.isFile) {
                document(LAUNCHER_FOREGROUND_PATH).use { doc ->
                    patchLauncherIconForeground(doc)
                }
            } else {
                // JW Library 26.12.1+ uses bitmap mipmap foregrounds referenced by mipmap-anydpi/ic_launcher.xml.
                resourceFile("res/drawable/ic_morphe_badge_overlay.xml", false).apply {
                    parentFile?.mkdirs()
                    writeText(
                        """
                        <?xml version="1.0" encoding="utf-8"?>
                        <vector xmlns:android="http://schemas.android.com/apk/res/android"
                            android:width="108dp"
                            android:height="108dp"
                            android:viewportWidth="108"
                            android:viewportHeight="108">
                            <path
                                android:fillColor="#00AFAE"
                                android:strokeColor="#4DFFFFFF"
                                android:strokeWidth="0.6"
                                android:pathData="$BADGE_PILL_PATH_DATA" />
                            <path
                                android:fillColor="#00000000"
                                android:strokeColor="#FFFFFF"
                                android:strokeWidth="1.05"
                                android:strokeLineCap="round"
                                android:strokeLineJoin="round"
                                android:pathData="$BADGE_TEXT_PATH_DATA" />
                        </vector>
                        """.trimIndent() + "\n"
                    )
                }

                resourceFile("res/drawable/ic_launcher_foreground_morphe.xml", false).apply {
                    parentFile?.mkdirs()
                    writeText(
                        """
                        <?xml version="1.0" encoding="utf-8"?>
                        <layer-list xmlns:android="http://schemas.android.com/apk/res/android">
                            <item
                                android:drawable="@mipmap/ic_launcher_foreground"
                                android:bottom="6dp" />
                            <item android:drawable="@drawable/ic_morphe_badge_overlay" />
                        </layer-list>
                        """.trimIndent() + "\n"
                    )
                }

                document(ADAPTIVE_ICON_PATH).use { doc ->
                    val foregrounds = doc.getElementsByTagName("foreground")
                    if (foregrounds.length > 0) {
                        val fg = foregrounds.item(0) as? Element
                        fg?.setAttribute("android:drawable", "@drawable/ic_launcher_foreground_morphe")
                    }
                }
            }
        }
    }
}

private fun patchAppLabels(doc: Document, appName: String) {
    val application = doc.getElementsByTagName("application").item(0) as? Element
        ?: throw PatchException("AndroidManifest.xml is missing <application>")

    application.setAttribute("android:label", appName)

    for (tag in listOf("activity", "activity-alias")) {
        val nodes = application.getElementsByTagName(tag)
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            if (el.getAttribute("android:label") in ORIGINAL_APP_LABEL_REFS) {
                el.setAttribute("android:label", appName)
            }
        }
    }
}

private fun patchLauncherIconForeground(doc: Document) {
    val vector = doc.documentElement
        ?: throw PatchException("$LAUNCHER_FOREGROUND_PATH is missing root <vector>")

    // Find the white JW + LIBRARY logo path (skip the full-bleed radial gradient overlay path).
    val directPaths = mutableListOf<Element>()
    val children = vector.childNodes
    for (i in 0 until children.length) {
        val node = children.item(i)
        if (node is Element && node.tagName == "path") {
            directPaths += node
        }
    }

    val logoPath = directPaths.firstOrNull { path ->
        path.getAttribute("android:fillColor").equals("#ffffff", ignoreCase = true) ||
            path.getAttribute("android:fillColor").equals("#ffffffff", ignoreCase = true)
    } ?: directPaths.lastOrNull()
        ?: throw PatchException("$LAUNCHER_FOREGROUND_PATH does not contain any <path> elements")

    // Nudge the JW + LIBRARY mark slightly upward so the Morphe pill sits cleanly in the safe zone.
    val logoGroup = doc.createElement("group").apply {
        setAttribute("android:translateY", "-5")
    }
    vector.replaceChild(logoGroup, logoPath)
    logoGroup.appendChild(logoPath)

    // Add Morphe teal pill background.
    val badgePill = doc.createElement("path").apply {
        setAttribute("android:fillColor", "#00AFAE")
        setAttribute("android:strokeColor", "#4DFFFFFF")
        setAttribute("android:strokeWidth", "0.6")
        setAttribute("android:pathData", BADGE_PILL_PATH_DATA)
    }
    vector.appendChild(badgePill)

    // Add crisp white "MORPHE" lettering inside the pill.
    val badgeText = doc.createElement("path").apply {
        setAttribute("android:fillColor", "#00000000")
        setAttribute("android:strokeColor", "#FFFFFF")
        setAttribute("android:strokeWidth", "1.05")
        setAttribute("android:strokeLineCap", "round")
        setAttribute("android:strokeLineJoin", "round")
        setAttribute("android:pathData", BADGE_TEXT_PATH_DATA)
    }
    vector.appendChild(badgeText)
}
