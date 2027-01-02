package app.jwlibrary.patches.highlights

import app.jwlibrary.patches.shared.Constants.COMPATIBILITY_JW_LIBRARY
import app.jwlibrary.patches.shared.TAURI_BRIDGE_CLASS
import app.jwlibrary.patches.shared.TAURI_WEBVIEW_CLASS
import app.jwlibrary.patches.shared.TauriExtraHighlightsFlagFingerprint
import app.jwlibrary.patches.shared.TauriWebViewLoadUrlFingerprint
import app.jwlibrary.patches.shared.TauriWebViewOnPageFinishedFingerprint
import app.jwlibrary.patches.shared.registerTranslucentActivity
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceFile
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.Opcode

private const val CUSTOM_PALETTE_ACTIVITY_NAME = "app.jwlibrary.extension.highlights.CustomPaletteActivity"

private val WEBAPP_BUNDLES = listOf(
    "assets/webapp/PrimaryPane.bundle.js",
    "assets/webapp/StudyPane.bundle.js",
)

private const val CREATE_STYLES_TARGET =
    """{color:n.getUserMarkColorRGBA(o.UserMarkColor.Orange,!0),name:".highlight_color_orange_dark"}]"""

private const val CREATE_STYLES_REPLACEMENT =
    """{color:n.getUserMarkColorRGBA(o.UserMarkColor.Orange,!0),name:".highlight_color_orange_dark"},""" +
        """{color:[255,148,148,.5],name:".highlight_color_red"},""" +
        """{color:[128,222,212,.5],name:".highlight_color_teal"},""" +
        """{color:[128,236,255,.5],name:".highlight_color_cyan"},""" +
        """{color:[212,240,122,.5],name:".highlight_color_lime"},""" +
        """{color:[165,178,245,.5],name:".highlight_color_indigo"},""" +
        """{color:[215,185,160,.5],name:".highlight_color_brown"},""" +
        """{color:[229,77,77,.5],name:".highlight_color_red_dark"},""" +
        """{color:[45,180,168,.5],name:".highlight_color_teal_dark"},""" +
        """{color:[38,198,218,.5],name:".highlight_color_cyan_dark"},""" +
        """{color:[168,214,54,.5],name:".highlight_color_lime_dark"},""" +
        """{color:[108,125,214,.5],name:".highlight_color_indigo_dark"},""" +
        """{color:[166,128,98,.5],name:".highlight_color_brown_dark"}]"""

private const val GET_CSS_CLASS_TARGET =
    """case n.UserMarkColor.Orange:return r+"orange"+o}return null}"""

private const val GET_CSS_CLASS_REPLACEMENT =
    """case n.UserMarkColor.Orange:return r+"orange"+o;""" +
        """case 7:return r+"red"+o;""" +
        """case 8:return r+"teal"+o;""" +
        """case 9:return r+"cyan"+o;""" +
        """case 10:return r+"lime"+o;""" +
        """case 11:return r+"indigo"+o;""" +
        """case 12:return r+"brown"+o}return null}"""

private const val DRAW_USER_MARK_TARGET =
    """c=l.getCSSClassName(e.color,n.isInDarkMode())"""

private const val DRAW_USER_MARK_REPLACEMENT =
    """c=l.getCSSClassName((window.__morpheResolveColor?window.__morpheResolveColor(e):e.color),n.isInDarkMode())"""

private const val MORPHE_HIGHLIGHT_JS_HELPER = """
;(function(){
  var NAMES={1:"yellow",2:"green",3:"blue",4:"pink",5:"orange",6:"purple",7:"red",8:"teal",9:"cyan",10:"lime",11:"indigo",12:"brown"};
  var map=null;
  var pending=0;
  function loadMap(){
    if(map!==null)return map;
    map={};
    try{
      if(window.MorpheHighlightBridge&&window.MorpheHighlightBridge.getAllColorsJson){
        var raw=window.MorpheHighlightBridge.getAllColorsJson();
        if(raw)map=JSON.parse(raw)||{};
      }
    }catch(e){}
    return map;
  }
  window.__morpheResolveColor=function(mark){
    if(!mark)return 1;
    var m=loadMap();
    if(mark.guid&&m[mark.guid])return m[mark.guid];
    if(mark.isPending&&pending>=7&&pending<=12)return pending;
    return mark.color;
  };
  window.__morpheSetPendingColor=function(colorId){
    pending=(colorId>=7&&colorId<=12)?colorId:0;
  };
  window.__morpheApplyExtraColor=function(guid,colorId){
    var m=loadMap();
    if(colorId>=7&&colorId<=12){m[guid]=colorId;}else{delete m[guid];}
    if(colorId>=7&&colorId<=12&&pending===colorId){pending=0;}
    var name=NAMES[colorId];
    if(!name||!guid)return;
    try{
      var els=document.querySelectorAll('[data-jwd-umid]');
      var suffix='/'+guid;
      for(var i=0;i<els.length;i++){
        var el=els[i];
        var umid=el.getAttribute('data-jwd-umid')||'';
        if(umid!==guid&&umid.slice(-suffix.length)!==suffix)continue;
        var oldCls=el.getAttribute('data-jwd-hc')||'';
        var isDark=oldCls.slice(-5)==='_dark';
        var newCls='highlight_color_'+name+(isDark?'_dark':'');
        if(oldCls&&oldCls!==newCls&&el.classList.contains(oldCls))el.classList.remove(oldCls);
        if(!el.classList.contains(newCls))el.classList.add(newCls);
        el.setAttribute('data-jwd-hc',newCls);
      }
    }catch(e){}
  };
})();
"""

@Suppress("unused")
val extraHighlightsPatch = patch(
    name = "Extra highlight colors",
    description = "Adds 6 additional customizable highlight colors (Red, Teal, Cyan, Lime, Indigo, Brown) " +
        "and colored underline styles to JW Library's highlight picker in both light and dark modes, " +
        "while keeping .jwlibrary backups 100% compatible with unpatched devices.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_JW_LIBRARY)

    extendWith("extensions/jwlibrary-androidauto.mpe")

    execute {
        document("AndroidManifest.xml").use { doc ->
            registerTranslucentActivity(doc, CUSTOM_PALETTE_ACTIVITY_NAME)
        }

        if (classDefByOrNull(TAURI_WEBVIEW_CLASS) != null) {
            TauriExtraHighlightsFlagFingerprint.method.addInstructions(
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

        // 1. Patch PrimaryPane.bundle.js and StudyPane.bundle.js to register CSS & color resolution.
        for (bundlePath in WEBAPP_BUNDLES) {
            val file = resourceFile(bundlePath, true)
            if (!file.isFile) {
                throw PatchException("Missing expected webapp bundle: $bundlePath")
            }
            var js = file.readText()
            if (!js.contains(CREATE_STYLES_TARGET)) {
                throw PatchException("Could not find createStylesForColors target in $bundlePath")
            }
            if (!js.contains(GET_CSS_CLASS_TARGET)) {
                throw PatchException("Could not find getCSSClassName target in $bundlePath")
            }
            if (!js.contains(DRAW_USER_MARK_TARGET)) {
                throw PatchException("Could not find drawUserMark target in $bundlePath")
            }
            js = js.replace(CREATE_STYLES_TARGET, CREATE_STYLES_REPLACEMENT)
            js = js.replace(GET_CSS_CLASS_TARGET, GET_CSS_CLASS_REPLACEMENT)
            js = js.replace(DRAW_USER_MARK_TARGET, DRAW_USER_MARK_REPLACEMENT)
            js += MORPHE_HIGHLIGHT_JS_HELPER
            file.writeText(js)
        }

        // 2. Attach MorpheHighlightBridge JavascriptInterface on JW Library's base WebApp WebView.
        insertBeforeAllReturnVoid(BaseWebAppInitFingerprint.method) {
            """
                invoke-static { p0 }, $EXTRA_HIGHLIGHT_BRIDGE_CLASS->attach(Landroid/webkit/WebView;)V
            """.trimIndent()
        }

        // 3. Resolve payload -> userMark -> guid getter references dynamically from setUserMarkColor.
        val setColorMatches = LibraryContextMenuSetUserMarkColorFingerprint.instructionMatches
        val getSelectedUserMarkRef = setColorMatches[0].methodReference
        val getGuidRef = setColorMatches[1].methodReference

        val getSelectedUserMarkSmali =
            "${getSelectedUserMarkRef.definingClass}->${getSelectedUserMarkRef.name}()${getSelectedUserMarkRef.returnType}"
        val getGuidSmali =
            "${getGuidRef.definingClass}->${getGuidRef.name}()${getGuidRef.returnType}"

        // 4. Hook LibraryContextMenu.onFinishInflate() to append the 2nd row of 6 color swatches.
        insertBeforeAllReturnVoid(LibraryContextMenuOnFinishInflateFingerprint.method) {
            """
                invoke-static { p0 }, $EXTRA_HIGHLIGHT_MENU_HELPER_CLASS->onFinishInflate(Landroid/widget/FrameLayout;)V
            """.trimIndent()
        }

        // 5. Hook positionSelectionMenu() at index 0 to sync row2 visibility & selection rings
        // right before the popup measures itself (avoids goto-to-return bypasses in branchy methods).
        LibraryContextMenuPositionFingerprint.method.addInstructions(
            0,
            buildExtractGuidAndCallSmali(
                getSelectedUserMarkSmali = getSelectedUserMarkSmali,
                getGuidSmali = getGuidSmali,
                labelSuffix = "pos",
                callInstruction =
                    "invoke-static { p0, t0 }, $EXTRA_HIGHLIGHT_MENU_HELPER_CLASS->onBeforePositionMenu(Landroid/widget/FrameLayout;Ljava/lang/String;)V",
            ),
        )

        // 7. Hook setUserMarkColor(int) to clear extra color when user picks one of the original 6.
        LibraryContextMenuSetUserMarkColorFingerprint.method.addInstructions(
            0,
            buildExtractGuidAndCallSmali(
                getSelectedUserMarkSmali = getSelectedUserMarkSmali,
                getGuidSmali = getGuidSmali,
                labelSuffix = "native_color",
                callInstruction =
                    "invoke-static { p0, t0, p1 }, $EXTRA_HIGHLIGHT_MENU_HELPER_CLASS->onNativeColorSelected(Landroid/widget/FrameLayout;Ljava/lang/String;I)V",
            ),
        )

        // 8. Hook UserMark SQLite creation (Cb.u$a.a) to bind new UserMarkGuid to pending/last extra color.
        val createMethod = CreateUserMarkRowFingerprint.method
        val returnObjectIndices = createMethod.implementation!!.instructions
            .withIndex()
            .filter { it.value.opcode == Opcode.RETURN_OBJECT }
            .map { it.index }
            .reversed()
        if (returnObjectIndices.isEmpty()) {
            throw PatchException("CreateUserMarkRowFingerprint has no return-object instruction")
        }
        for (idx in returnObjectIndices) {
            createMethod.addInstructions(
                idx,
                """
                    invoke-static { p5 }, $EXTRA_HIGHLIGHT_STORE_CLASS->onUserMarkCreated(Ljava/lang/String;)V
                """.trimIndent(),
            )
        }

        // 9. Hook onDeleteHighlight(String) to clean up deleted UserMarkGuids from SharedPreferences.
        OnDeleteHighlightFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p1 }, $EXTRA_HIGHLIGHT_STORE_CLASS->onUserMarkDeleted(Ljava/lang/String;)V
            """.trimIndent(),
        )
    }
}

private fun insertBeforeAllReturnVoid(method: MutableMethod, smaliForIndex: (Int) -> String) {
    val indices = method.implementation!!.instructions
        .withIndex()
        .filter { it.value.opcode == Opcode.RETURN_VOID }
        .map { it.index }
        .reversed()
    if (indices.isEmpty()) {
        throw PatchException("Method ${method.definingClass}->${method.name} has no return-void instruction")
    }
    for (idx in indices) {
        method.addInstructions(idx, smaliForIndex(idx))
    }
}

private fun buildExtractGuidAndCallSmali(
    getSelectedUserMarkSmali: String,
    getGuidSmali: String,
    labelSuffix: String,
    callInstruction: String,
): String = """
    iget-object t0, p0, $LIBRARY_CONTEXT_MENU_CLASS->located_selected_user_mark:$LOCATED_USER_MARK_PAYLOAD_CLASS
    if-eqz t0, :jwl_guid_null_$labelSuffix
    invoke-virtual { t0 }, $getSelectedUserMarkSmali
    move-result-object t0
    if-eqz t0, :jwl_guid_null_$labelSuffix
    invoke-virtual { t0 }, $getGuidSmali
    move-result-object t0
    goto :jwl_guid_done_$labelSuffix
    :jwl_guid_null_$labelSuffix
    const/4 t0, 0x0
    :jwl_guid_done_$labelSuffix
    $callInstruction
""".trimIndent()
