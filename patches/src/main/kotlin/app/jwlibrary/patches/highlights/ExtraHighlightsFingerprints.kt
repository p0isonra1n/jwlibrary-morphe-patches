package app.jwlibrary.patches.highlights

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import app.morphe.patcher.string

internal const val LIBRARY_CONTEXT_MENU_CLASS = "Lorg/jw/jwlibrary/mobile/view/LibraryContextMenu;"
internal const val LOCATED_USER_MARK_PAYLOAD_CLASS =
    "Lorg/jw/jwlibrary/mobile/reading/payloads/LocatedSelectedUserMarkPayload;"

internal const val EXTRA_HIGHLIGHT_STORE_CLASS = "Lapp/jwlibrary/extension/highlights/ExtraHighlightStore;"
internal const val EXTRA_HIGHLIGHT_BRIDGE_CLASS = "Lapp/jwlibrary/extension/highlights/ExtraHighlightWebBridge;"
internal const val EXTRA_HIGHLIGHT_MENU_HELPER_CLASS = "Lapp/jwlibrary/extension/highlights/ExtraHighlightMenuHelper;"

/**
 * Matches the base WebApp WebView constructor (D0.<init>) that registers "NativeInterface".
 * Both PrimaryContentWebView and StudyContentWebApp inherit from this class.
 */
internal object BaseWebAppInitFingerprint : Fingerprint(
    definingClass = "Lorg/jw/jwlibrary/mobile/webapp/",
    name = "<init>",
    filters = listOf(
        string("NativeInterface"),
    ),
)

/**
 * Matches LibraryContextMenu.onFinishInflate().
 */
internal object LibraryContextMenuOnFinishInflateFingerprint : Fingerprint(
    definingClass = LIBRARY_CONTEXT_MENU_CLASS,
    name = "onFinishInflate",
    returnType = "V",
    parameters = emptyList(),
)

/**
 * Matches LibraryContextMenu.positionSelectionMenu(), which is always called immediately
 * after updating menu mode and selection state, right before measuring the popup card.
 */
internal object LibraryContextMenuPositionFingerprint : Fingerprint(
    definingClass = LIBRARY_CONTEXT_MENU_CLASS,
    name = "positionSelectionMenu",
    returnType = "V",
    parameters = emptyList(),
)

/**
 * Matches LibraryContextMenu.setUserMarkColor(int) and locates the payload -> userMark -> guid
 * getter chain so we can extract UserMarkGuid in an R8-safe way.
 */
internal object LibraryContextMenuSetUserMarkColorFingerprint : Fingerprint(
    definingClass = LIBRARY_CONTEXT_MENU_CLASS,
    name = "setUserMarkColor",
    returnType = "V",
    parameters = listOf("I"),
    filters = listOf(
        methodCall(
            definingClass = LOCATED_USER_MARK_PAYLOAD_CLASS,
            parameters = emptyList(),
        ),
        methodCall(
            returnType = "Ljava/lang/String;",
            parameters = emptyList(),
        ),
    ),
)

/**
 * Matches the UserMark DAO insert method (Cb.u$a.a) that creates a UserMark row in SQLite
 * with (database, colorIndex, locationId, styleIndex, userMarkGuid, version).
 */
internal object CreateUserMarkRowFingerprint : Fingerprint(
    parameters = listOf("L", "L", "I", "I", "Ljava/lang/String;", "I"),
    filters = listOf(
        string("ColorIndex"),
        string("UserMarkGuid"),
        string("UserMark"),
        string("Could not create UserMark"),
    ),
)

/**
 * Matches the reading page's onDeleteHighlight(String userMarkGuid) callback.
 */
internal object OnDeleteHighlightFingerprint : Fingerprint(
    definingClass = "Lorg/jw/jwlibrary/mobile/page/",
    name = "onDeleteHighlight",
    returnType = "V",
    parameters = listOf("Ljava/lang/String;"),
)
