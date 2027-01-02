package app.jwlibrary.extension.tauri;

import android.content.Context;
import android.content.Intent;
import android.text.format.DateFormat;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

import app.jwlibrary.extension.bgvideo.BackgroundVideoPreferences;
import app.jwlibrary.extension.bibletracker.BibleReadingStore;
import app.jwlibrary.extension.bibletracker.BibleReadingTrackerActivity;
import app.jwlibrary.extension.highlights.CustomPaletteActivity;
import app.jwlibrary.extension.highlights.ExtraHighlightStore;
import app.jwlibrary.extension.meetingtimes.MeetingTimePickerActivity;
import app.jwlibrary.extension.meetingtimes.MeetingTimesPreferences;
import app.jwlibrary.extension.notesexport.NotesExportActivity;
import app.jwlibrary.extension.reading.ReadingPreferences;
import app.jwlibrary.extension.sync.CloudSyncActivity;
import app.jwlibrary.extension.sync.CloudSyncManager;
import app.jwlibrary.extension.sync.CloudSyncPreferences;

/**
 * Unified WebView bridge for JW Library 26.12.1+ (Tauri/Vue WebView architecture).
 * Powers Meeting Part Start Times + Live Timer, Cloud Sync settings, Extra Highlight Colors
 * + Underlines + Custom Palette, OLED & Typography controls, Bible Reading Tracker,
 * Notes Export (Markdown/PDF), and Background Video Audio inside RustWebView.
 */
public final class TauriWebBridge {

    private static final String TAG = "TauriWebBridge";
    private static final String JS_INTERFACE_NAME = "MorpheTauriBridge";

    private static volatile WeakReference<WebView> activeWebViewRef = new WeakReference<>(null);
    private static final WeakHashMap<WebView, Boolean> attachedWebViews = new WeakHashMap<>();
    private static volatile long lastInjectMs = 0L;

    private TauriWebBridge() {
    }

    /** Patched to return true by MeetingTimesPatch. */
    @SuppressWarnings("unused")
    public static boolean isMeetingTimesPatchEnabled() {
        return false;
    }

    /** Patched to return true by CloudSyncPatch. */
    @SuppressWarnings("unused")
    public static boolean isCloudSyncPatchEnabled() {
        return false;
    }

    /** Patched to return true by ExtraHighlightsPatch. */
    @SuppressWarnings("unused")
    public static boolean isExtraHighlightsPatchEnabled() {
        return false;
    }

    /** Patched to return true by ReadingCustomizationPatch. */
    @SuppressWarnings("unused")
    public static boolean isReadingCustomizationPatchEnabled() {
        return false;
    }

    /** Patched to return true by BibleReadingTrackerPatch. */
    @SuppressWarnings("unused")
    public static boolean isBibleTrackerPatchEnabled() {
        return false;
    }

    /** Patched to return true by NotesExportPatch. */
    @SuppressWarnings("unused")
    public static boolean isNotesExportPatchEnabled() {
        return false;
    }

    /** Patched to return true by BackgroundVideoPatch. */
    @SuppressWarnings("unused")
    public static boolean isBackgroundVideoPatchEnabled() {
        return false;
    }

    /**
     * Called from RustWebView.loadUrl(String) BEFORE the page loads so that
     * window.MorpheTauriBridge is exposed on the initial document load.
     */
    @SuppressWarnings("unused")
    public static void attach(WebView webView) {
        if (webView == null) {
            return;
        }
        activeWebViewRef = new WeakReference<>(webView);
        attachIfNeeded(webView);
    }

    /**
     * Called from RustWebViewClient.onPageFinished(WebView, String).
     * Safe to invoke multiple times when more than one Morphe patch is applied.
     */
    @SuppressWarnings("unused")
    public static void onPageFinished(WebView webView, String url) {
        if (webView == null) {
            return;
        }
        activeWebViewRef = new WeakReference<>(webView);
        attachIfNeeded(webView);

        long now = System.currentTimeMillis();
        if (now - lastInjectMs < 150L) {
            return;
        }
        lastInjectMs = now;
        injectRuntime(webView);
    }

    /**
     * Refreshes Morphe settings & overlays inside the active Tauri WebView.
     */
    public static void refreshWebView(Context context) {
        WebView webView = activeWebViewRef.get();
        if (webView == null) {
            return;
        }
        final Context ctx = context != null ? context : webView.getContext();
        if (ctx == null) {
            return;
        }
        final String cfgJson = buildConfigJson(ctx);
        webView.post(() -> {
            try {
                webView.evaluateJavascript(
                        "if (window.__morpheTauriUpdateConfig) window.__morpheTauriUpdateConfig(" + cfgJson + ");",
                        null);
            } catch (Throwable t) {
                Log.w(TAG, "Failed to refresh Tauri WebView config", t);
            }
        });
    }

    /**
     * Notifies the Tauri WebView that local user_data.db was updated by Cloud Sync.
     */
    public static void notifyDataChanged() {
        WebView webView = activeWebViewRef.get();
        if (webView == null) {
            return;
        }
        webView.post(() -> {
            try {
                webView.reload();
            } catch (Throwable t) {
                Log.w(TAG, "Failed to reload Tauri WebView after sync", t);
            }
        });
    }

    private static synchronized void attachIfNeeded(WebView webView) {
        if (Boolean.TRUE.equals(attachedWebViews.get(webView))) {
            return;
        }
        try {
            webView.addJavascriptInterface(new JsApi(webView.getContext().getApplicationContext()), JS_INTERFACE_NAME);
            attachedWebViews.put(webView, Boolean.TRUE);
        } catch (Throwable t) {
            Log.w(TAG, "Failed to attach MorpheTauriBridge", t);
        }
    }

    private static void injectRuntime(WebView webView) {
        final Context ctx = webView.getContext();
        if (ctx == null) {
            return;
        }
        final String cfgJson = buildConfigJson(ctx);
        final String script = buildTauriRuntimeScript(cfgJson);
        webView.post(() -> {
            try {
                webView.evaluateJavascript(script, null);
            } catch (Throwable t) {
                Log.w(TAG, "Failed to inject Morphe Tauri runtime", t);
            }
        });
    }

    private static String buildConfigJson(Context ctx) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("meetingTimesPatch", isMeetingTimesPatchEnabled());
            obj.put("cloudSyncPatch", isCloudSyncPatchEnabled());
            obj.put("extraHighlightsPatch", isExtraHighlightsPatchEnabled());
            obj.put("readingPatch", isReadingCustomizationPatchEnabled());
            obj.put("bibleTrackerPatch", isBibleTrackerPatchEnabled());
            obj.put("notesExportPatch", isNotesExportPatchEnabled());
            obj.put("bgVideoPatch", isBackgroundVideoPatchEnabled());

            // Meeting times state
            obj.put("meetingTimesEnabled", MeetingTimesPreferences.isEnabled(ctx));
            obj.put("midweekStartMinutes", MeetingTimesPreferences.getMidweekStartTotalMinutes(ctx));
            obj.put("midweekLabel", MeetingTimesPreferences.getFormattedMidweekTime(ctx));
            obj.put("weekendLabel", MeetingTimesPreferences.getFormattedWeekendTime(ctx));
            obj.put("is24Hour", DateFormat.is24HourFormat(ctx));

            // Cloud sync state
            obj.put("syncConfigured", CloudSyncPreferences.isConfigured(ctx));
            obj.put("syncFileSummary", CloudSyncPreferences.isConfigured(ctx)
                    ? CloudSyncPreferences.getSyncFileName(ctx)
                    : "Tap to create or link a Google Drive sync file");
            obj.put("syncStatusSummary", CloudSyncPreferences.formatSyncSummary(ctx));
            obj.put("autoSyncEnabled", CloudSyncPreferences.isAutoSyncEnabled(ctx));

            // Extra highlights & custom palette
            obj.put("extraColors", new JSONObject(ExtraHighlightStore.exportAllColorsJson(ctx)));
            obj.put("customPalette", ExtraHighlightStore.exportCustomPaletteJson(ctx));

            // Reading & OLED typography state
            obj.put("oledBlack", ReadingPreferences.isOledBlack(ctx));
            obj.put("fontFamily", ReadingPreferences.getFontFamily(ctx));
            obj.put("lineSpacing", ReadingPreferences.getLineSpacing(ctx));
            obj.put("pageMargins", ReadingPreferences.getPageMargins(ctx));
            obj.put("rightStudyPane", ReadingPreferences.isRightStudyPane(ctx));
            obj.put("purpleBibleBooks", ReadingPreferences.isPurpleBibleBooks(ctx));

            // Bible reading tracker summary
            obj.put("bibleTrackerSummary", BibleReadingStore.getSummaryText(ctx));

            // Background video audio state
            obj.put("bgVideoEnabled", BackgroundVideoPreferences.isEnabled(ctx));

            return obj.toString();
        } catch (Throwable t) {
            return "{}";
        }
    }

    public static final class JsApi {
        private final Context appContext;

        public JsApi(Context appContext) {
            this.appContext = appContext;
        }

        @JavascriptInterface
        public String getConfigJson() {
            return buildConfigJson(appContext);
        }

        @JavascriptInterface
        public void setMeetingTimesEnabled(boolean enabled) {
            MeetingTimesPreferences.setEnabled(appContext, enabled);
            refreshWebView(appContext);
        }

        @JavascriptInterface
        public void openMeetingTimePicker(String meetingType) {
            launchActivity(MeetingTimePickerActivity.class, MeetingTimePickerActivity.EXTRA_MEETING_TYPE, meetingType);
        }

        @JavascriptInterface
        public void openCloudSync(String action) {
            launchActivity(CloudSyncActivity.class, CloudSyncActivity.EXTRA_ACTION, action);
        }

        @JavascriptInterface
        public void setAutoSyncEnabled(boolean enabled) {
            CloudSyncPreferences.setAutoSyncEnabled(appContext, enabled);
            refreshWebView(appContext);
        }

        @JavascriptInterface
        public void triggerSyncNow() {
            CloudSyncManager.syncNow(appContext, null);
        }

        @JavascriptInterface
        public void setExtraHighlightColor(String guid, int colorId) {
            if (guid == null || guid.isEmpty()) return;
            ExtraHighlightStore.setColor(appContext, guid, colorId);
        }

        @JavascriptInterface
        public void clearExtraHighlightColor(String guid) {
            if (guid == null || guid.isEmpty()) return;
            ExtraHighlightStore.clearColor(appContext, guid);
        }

        @JavascriptInterface
        public String getAllExtraColorsJson() {
            return ExtraHighlightStore.exportAllColorsJson(appContext);
        }

        @JavascriptInterface
        public void openCustomPalette() {
            launchActivity(CustomPaletteActivity.class, null, null);
        }

        @JavascriptInterface
        public void setOledBlack(boolean enabled) {
            ReadingPreferences.setOledBlack(appContext, enabled);
            refreshWebView(appContext);
        }

        @JavascriptInterface
        public void setRightStudyPane(boolean enabled) {
            ReadingPreferences.setRightStudyPane(appContext, enabled);
            refreshWebView(appContext);
        }

        @JavascriptInterface
        public void setPurpleBibleBooks(boolean enabled) {
            ReadingPreferences.setPurpleBibleBooks(appContext, enabled);
            refreshWebView(appContext);
        }

        @JavascriptInterface
        public void cycleFontFamily() {
            String cur = ReadingPreferences.getFontFamily(appContext);
            String next;
            if (ReadingPreferences.FONT_DEFAULT.equals(cur)) next = ReadingPreferences.FONT_SERIF;
            else if (ReadingPreferences.FONT_SERIF.equals(cur)) next = ReadingPreferences.FONT_SANS;
            else if (ReadingPreferences.FONT_SANS.equals(cur)) next = ReadingPreferences.FONT_DYSLEXIC;
            else next = ReadingPreferences.FONT_DEFAULT;
            ReadingPreferences.setFontFamily(appContext, next);
            refreshWebView(appContext);
        }

        @JavascriptInterface
        public void cycleLineSpacing() {
            String cur = ReadingPreferences.getLineSpacing(appContext);
            String next;
            if (ReadingPreferences.SPACING_DEFAULT.equals(cur)) next = ReadingPreferences.SPACING_COMPACT;
            else if (ReadingPreferences.SPACING_COMPACT.equals(cur)) next = ReadingPreferences.SPACING_RELAXED;
            else if (ReadingPreferences.SPACING_RELAXED.equals(cur)) next = ReadingPreferences.SPACING_SPACIOUS;
            else next = ReadingPreferences.SPACING_DEFAULT;
            ReadingPreferences.setLineSpacing(appContext, next);
            refreshWebView(appContext);
        }

        @JavascriptInterface
        public void cyclePageMargins() {
            String cur = ReadingPreferences.getPageMargins(appContext);
            String next;
            if (ReadingPreferences.MARGINS_DEFAULT.equals(cur)) next = ReadingPreferences.MARGINS_NARROW;
            else if (ReadingPreferences.MARGINS_NARROW.equals(cur)) next = ReadingPreferences.MARGINS_WIDE;
            else next = ReadingPreferences.MARGINS_DEFAULT;
            ReadingPreferences.setPageMargins(appContext, next);
            refreshWebView(appContext);
        }

        @JavascriptInterface
        public void openBibleTracker() {
            launchActivity(BibleReadingTrackerActivity.class, null, null);
        }

        @JavascriptInterface
        public void openNotesExport() {
            launchActivity(NotesExportActivity.class, null, null);
        }

        @JavascriptInterface
        public void setBgVideoEnabled(boolean enabled) {
            BackgroundVideoPreferences.setEnabled(appContext, enabled);
            refreshWebView(appContext);
        }

        private void launchActivity(Class<?> cls, String extraKey, String extraVal) {
            try {
                Intent intent = new Intent(appContext, cls);
                if (extraKey != null && extraVal != null) {
                    intent.putExtra(extraKey, extraVal);
                }
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                appContext.startActivity(intent);
            } catch (Throwable t) {
                Log.w(TAG, "Failed to launch " + cls.getSimpleName(), t);
            }
        }
    }

    private static String buildTauriRuntimeScript(String initialConfigJson) {
        return "(function() {\n"
                + "  var CFG = " + initialConfigJson + ";\n"
                + "  if (window.__morpheTauriBooted) {\n"
                + "    if (window.__morpheTauriUpdateConfig) window.__morpheTauriUpdateConfig(CFG);\n"
                + "    return;\n"
                + "  }\n"
                + "  window.__morpheTauriBooted = true;\n"
                + "  window.__morpheTauriCfg = CFG;\n"
                + "\n"
                + "  var STYLE_ID = 'jwl-morphe-tauri-style';\n"
                + "  var DYNAMIC_STYLE_ID = 'jwl-morphe-dynamic-style';\n"
                + "  var BADGE_CLASS = 'jwl-meeting-time-badge';\n"
                + "  var LIVE_CLASS = 'jwl-meeting-live-now';\n"
                + "  var SONG_DURATION = 5;\n"
                + "  var OPENING_COMMENTS_DURATION = 1;\n"
                + "  var OPENING_TOTAL_DURATION = SONG_DURATION + OPENING_COMMENTS_DURATION;\n"
                + "  var COUNSEL_DURATION = 1;\n"
                + "  var BASE_EXTRA = [\n"
                + "    { id: 7,  key: 'red',    label: 'Red',    hex: '#E54D4D' },\n"
                + "    { id: 8,  key: 'teal',   label: 'Teal',   hex: '#2DB4A8' },\n"
                + "    { id: 9,  key: 'cyan',   label: 'Cyan',   hex: '#26C6DA' },\n"
                + "    { id: 10, key: 'lime',   label: 'Lime',   hex: '#A8D636' },\n"
                + "    { id: 11, key: 'indigo', label: 'Indigo', hex: '#6C7DD6' },\n"
                + "    { id: 12, key: 'brown',  label: 'Brown',  hex: '#A68062' }\n"
                + "  ];\n"
                + "  var pendingExtraColor = 0;\n"
                + "  var underlineMode = false;\n"
                + "  var lastClickedUmid = null;\n"
                + "  var isApplying = false;\n"
                + "\n"
                + "  // --- #8) Background Video Audio: prevent visibilitychange from pausing active videos ---\n"
                + "  function installBackgroundVideoGuard() {\n"
                + "    if (window.__morpheBgVideoInstalled) return;\n"
                + "    window.__morpheBgVideoInstalled = true;\n"
                + "    try {\n"
                + "      var origHidden = Object.getOwnPropertyDescriptor(Document.prototype, 'hidden');\n"
                + "      var origVis = Object.getOwnPropertyDescriptor(Document.prototype, 'visibilityState');\n"
                + "      function bgActive() {\n"
                + "        var c = window.__morpheTauriCfg;\n"
                + "        return !!(c && c.bgVideoPatch && c.bgVideoEnabled);\n"
                + "      }\n"
                + "      if (origHidden && origHidden.configurable) {\n"
                + "        Object.defineProperty(document, 'hidden', {\n"
                + "          configurable: true,\n"
                + "          get: function() { return bgActive() ? false : origHidden.get.call(document); }\n"
                + "        });\n"
                + "      }\n"
                + "      if (origVis && origVis.configurable) {\n"
                + "        Object.defineProperty(document, 'visibilityState', {\n"
                + "          configurable: true,\n"
                + "          get: function() { return bgActive() ? 'visible' : origVis.get.call(document); }\n"
                + "        });\n"
                + "      }\n"
                + "      document.addEventListener('visibilitychange', function(ev) {\n"
                + "        if (bgActive()) { ev.stopImmediatePropagation(); }\n"
                + "      }, true);\n"
                + "      window.addEventListener('pagehide', function(ev) {\n"
                + "        if (bgActive()) { ev.stopImmediatePropagation(); }\n"
                + "      }, true);\n"
                + "    } catch (e) {}\n"
                + "  }\n"
                + "  installBackgroundVideoGuard();\n"
                + "\n"
                + "  function hexToRgba(hex, alpha) {\n"
                + "    var m = /^#?([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})$/i.exec(hex || '');\n"
                + "    if (!m) return 'rgba(229,77,77,' + alpha + ')';\n"
                + "    return 'rgba(' + parseInt(m[1], 16) + ',' + parseInt(m[2], 16) + ',' + parseInt(m[3], 16) + ',' + alpha + ')';\n"
                + "  }\n"
                + "  function getExtraPalette() {\n"
                + "    var custom = (window.__morpheTauriCfg && window.__morpheTauriCfg.customPalette) || {};\n"
                + "    return BASE_EXTRA.map(function(c) {\n"
                + "      var hex = custom[String(c.id)] || c.hex;\n"
                + "      return { id: c.id, key: c.key, label: c.label, hex: hex };\n"
                + "    });\n"
                + "  }\n"
                + "  function isDarkMode() {\n"
                + "    var root = document.documentElement;\n"
                + "    if (root && (root.classList.contains('dark') || root.getAttribute('data-theme') === 'dark')) return true;\n"
                + "    if (document.body && document.body.classList.contains('dark')) return true;\n"
                + "    try { return window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches; } catch (e) { return false; }\n"
                + "  }\n"
                + "\n"
                + "  function ensureBaseStyle() {\n"
                + "    if (document.getElementById(STYLE_ID)) return;\n"
                + "    var css = [\n"
                + "      '.' + BADGE_CLASS + ' { display:inline-block; font-size:0.78em; font-weight:600; line-height:1.25; padding:1px 6px; margin-inline-start:6px; border-radius:4px; background-color:rgba(128,128,128,0.16); border:1px solid rgba(128,128,128,0.30); color:inherit; vertical-align:baseline; font-variant-numeric:tabular-nums; white-space:nowrap; }',\n"
                + "      '.' + LIVE_CLASS + ' { background-color:#00AFAE !important; border-color:#00AFAE !important; color:#ffffff !important; box-shadow:0 0 0 2px rgba(0,175,174,0.28); }',\n"
                + "      '.jwl-meeting-live-heading { border-inline-start:3px solid #00AFAE; padding-inline-start:8px; border-radius:3px; background:rgba(0,175,174,0.08); }',\n"
                + "      '.morphe-settings-section { margin:14px 0; padding:14px 16px; border-radius:12px; border:1px solid rgba(128,128,128,0.28); background:rgba(128,128,128,0.08); }',\n"
                + "      '.morphe-settings-heading { font-size:0.78em; font-weight:700; letter-spacing:0.06em; text-transform:uppercase; opacity:0.72; margin:0 0 10px 0; }',\n"
                + "      '.morphe-settings-row { display:flex; align-items:center; justify-content:space-between; gap:12px; padding:10px 0; border-top:1px solid rgba(128,128,128,0.16); cursor:pointer; }',\n"
                + "      '.morphe-settings-row:first-of-type { border-top:none; padding-top:2px; }',\n"
                + "      '.morphe-settings-title { font-size:0.95em; font-weight:500; }',\n"
                + "      '.morphe-settings-sub { font-size:0.82em; opacity:0.72; margin-top:2px; }',\n"
                + "      '.morphe-settings-toggle { width:40px; height:22px; border-radius:11px; background:rgba(128,128,128,0.35); position:relative; flex-shrink:0; transition:background 0.15s; }',\n"
                + "      '.morphe-settings-toggle[data-on=\"true\"] { background:#00AFAE; }',\n"
                + "      '.morphe-settings-toggle::after { content:\"\"; position:absolute; top:2px; left:2px; width:18px; height:18px; border-radius:50%; background:#fff; transition:transform 0.15s; }',\n"
                + "      '.morphe-settings-toggle[data-on=\"true\"]::after { transform:translateX(18px); }',\n"
                + "      '.morphe-extra-swatches { display:flex; align-items:center; justify-content:center; gap:7px; padding:6px 10px 8px; border-top:1px solid rgba(128,128,128,0.22); }',\n"
                + "      '.morphe-extra-swatch { width:26px; height:26px; border-radius:50%; border:2px solid rgba(255,255,255,0.65); cursor:pointer; padding:0; display:inline-flex; align-items:center; justify-content:center; box-shadow:0 1px 2px rgba(0,0,0,0.25); }',\n"
                + "      '.morphe-extra-swatch[data-selected=\"true\"] { outline:2px solid currentColor; outline-offset:2px; }',\n"
                + "      '.morphe-underline-toggle { height:26px; padding:0 8px; border-radius:13px; border:1px solid rgba(128,128,128,0.5); background:transparent; color:inherit; font-weight:700; font-size:13px; text-decoration:underline; cursor:pointer; }',\n"
                + "      '.morphe-underline-toggle[data-active=\"true\"] { background:#00AFAE; border-color:#00AFAE; color:#fff; }'\n"
                + "    ];\n"
                + "    var style = document.createElement('style');\n"
                + "    style.id = STYLE_ID;\n"
                + "    style.textContent = css.join('\\n');\n"
                + "    (document.head || document.documentElement).appendChild(style);\n"
                + "  }\n"
                + "\n"
                + "  // --- #3) OLED Pure-Black Dark Mode & Typography + #4) Dynamic Custom Palette CSS ---\n"
                + "  function updateDynamicStyle() {\n"
                + "    var cfg = window.__morpheTauriCfg || {};\n"
                + "    var css = [];\n"
                + "    // Highlight fill + underline styles from custom palette\n"
                + "    if (cfg.extraHighlightsPatch) {\n"
                + "      var palette = getExtraPalette();\n"
                + "      palette.forEach(function(c) {\n"
                + "        css.push('.highlight_color_' + c.key + ' { background-color: ' + hexToRgba(c.hex, 0.40) + ' !important; text-decoration: none !important; }');\n"
                + "        css.push('.highlight_color_' + c.key + '_dark { background-color: ' + hexToRgba(c.hex, 0.48) + ' !important; text-decoration: none !important; }');\n"
                + "        css.push('.highlight_underline_' + c.key + ' { background-color: transparent !important; text-decoration: underline !important; text-decoration-color: ' + c.hex + ' !important; text-decoration-thickness: 2.5px !important; text-underline-offset: 2px !important; }');\n"
                + "      });\n"
                + "    }\n"
                + "    // OLED Pure-Black Dark Mode + Typography\n"
                + "    if (cfg.readingPatch) {\n"
                + "      if (cfg.oledBlack && isDarkMode()) {\n"
                + "        css.push('html, body, #app, main, article, .settingsView, .settingsView-page, .jwac { background-color: #000000 !important; --color-surface-primary: #000000 !important; --color-surface-secondary: #0a0a0a !important; --color-background-primary: #000000 !important; }');\n"
                + "      }\n"
                + "      var ff = cfg.fontFamily || 'default';\n"
                + "      if (ff === 'serif') css.push('article, #article, .jwac { font-family: Georgia, \"Noto Serif\", serif !important; }');\n"
                + "      else if (ff === 'sans') css.push('article, #article, .jwac { font-family: system-ui, -apple-system, \"Roboto\", sans-serif !important; }');\n"
                + "      else if (ff === 'dyslexic') css.push('article, #article, .jwac { font-family: \"Comic Sans MS\", \"Trebuchet MS\", Verdana, sans-serif !important; letter-spacing: 0.04em !important; word-spacing: 0.12em !important; }');\n"
                + "      var ls = cfg.lineSpacing || 'default';\n"
                + "      if (ls === 'compact') css.push('article p, #article p, .jwac p { line-height: 1.35 !important; }');\n"
                + "      else if (ls === 'relaxed') css.push('article p, #article p, .jwac p { line-height: 1.75 !important; }');\n"
                + "      else if (ls === 'spacious') css.push('article p, #article p, .jwac p { line-height: 2.05 !important; }');\n"
                + "      var mg = cfg.pageMargins || 'default';\n"
                + "      if (mg === 'narrow') css.push('article, #article, .jwac { padding-inline: 10px !important; }');\n"
                + "      else if (mg === 'wide') css.push('article, #article, .jwac { padding-inline: 36px !important; }');\n"
                + "      if (cfg.rightStudyPane) {\n"
                + "        css.push('.cc-bottomPane-pane { top: var(--cc-safeArea--top, 0px) !important; bottom: 0 !important; left: auto !important; right: 0 !important; width: var(--morphe-right-pane-width, 52vw) !important; min-width: 0 !important; max-width: 85vw !important; height: auto !important; max-height: none !important; border-radius: 12px 0 0 12px !important; border-top: none !important; border-inline-start: 1px solid var(--cc-bottomPane-borderColor, rgba(128,128,128,0.28)) !important; box-shadow: -4px 0 16px rgba(0,0,0,0.16) !important; }');\n"
                + "        css.push('.cc-bottomPane-enter-from, .cc-bottomPane-leave-to { transform: translateX(100%) !important; }');\n"
                + "        css.push('.cc-bottomPane-header { cursor: default !important; }');\n"
                + "        css.push('html.morphe-right-pane-open .tabsLayout-pane-routedStage { width: calc(100% - var(--morphe-right-pane-width, 52vw)) !important; max-width: calc(100% - var(--morphe-right-pane-width, 52vw)) !important; }');\n"
                + "        css.push('.morphe-right-pane-resizer { position: absolute; top: 0; bottom: 0; left: 0; width: 10px; cursor: ew-resize; touch-action: none; z-index: 20; }');\n"
                + "        css.push('.morphe-right-pane-resizer::after { content: \"\"; position: absolute; top: 50%; left: 3px; width: 3px; height: 36px; transform: translateY(-50%); border-radius: 2px; background: rgba(128,128,128,0.45); }');\n"
                + "      }\n"
                + "      if (cfg.purpleBibleBooks) {\n"
                + "        css.push('.bibleBookGrid .bookGridItem, .bibleBookGrid .cc-navTile { background-color: #4A2E75 !important; border-color: rgba(255,255,255,0.12) !important; color: #FFFFFF !important; }');\n"
                + "        css.push('.bibleBookGrid .bookGridItem.cc-navTile--dark { background-color: #4A2E75 !important; }');\n"
                + "        css.push('.bibleBookGrid .bookGridItem.cc-navTile--medium { background-color: #5C3D8C !important; }');\n"
                + "        css.push('.bibleBookGrid .bookGridItem.cc-navTile--light { background-color: #7050A4 !important; }');\n"
                + "        css.push('.bibleBookGrid .bookGridItem:hover, .bibleBookGrid .bookGridItem:active { filter: brightness(1.12); }');\n"
                + "        css.push('.bibleBookGrid .bookGridItem.cc-navTile--disabled { opacity: 0.45 !important; }');\n"
                + "        css.push('.bibleBookGrid .bookGridItem .cc-navTile-label, .bibleBookGrid .bookGridItem .cc-navTile-labelText, .bibleBookGrid .bookGridItem .cc-navTile-additionalInfo-icon { color: #FFFFFF !important; }');\n"
                + "        css.push('.bibleChapterGrid .chapterGridItem-tile { background-color: #5C3D8C !important; border-color: rgba(255,255,255,0.12) !important; color: #FFFFFF !important; }');\n"
                + "        css.push('.bibleChapterGrid .chapterGridItem-tile:hover, .bibleChapterGrid .chapterGridItem-tile:active { background-color: #4A2E75 !important; }');\n"
                + "        css.push('.bibleChapterGrid .chapterGridItem-tile .cc-navTile-label, .bibleChapterGrid .chapterGridItem-tile .cc-navTile-labelText { color: #FFFFFF !important; }');\n"
                + "      }\n"
                + "    }\n"
                + "    var el = document.getElementById(DYNAMIC_STYLE_ID);\n"
                + "    if (!el) {\n"
                + "      el = document.createElement('style');\n"
                + "      el.id = DYNAMIC_STYLE_ID;\n"
                + "      (document.head || document.documentElement).appendChild(el);\n"
                + "    }\n"
                + "    el.textContent = css.join('\\n');\n"
                + "  }\n"
                + "\n"
                + "  function syncRightStudyPane() {\n"
                + "    var cfg = window.__morpheTauriCfg;\n"
                + "    var enabled = !!(cfg && cfg.readingPatch && cfg.rightStudyPane);\n"
                + "    var pane = enabled ? document.querySelector('.cc-bottomPane-pane') : null;\n"
                + "    var open = !!(pane && pane.offsetParent !== null && pane.getBoundingClientRect().width > 0);\n"
                + "    if (document.documentElement) {\n"
                + "      document.documentElement.classList.toggle('morphe-right-pane-open', open);\n"
                + "    }\n"
                + "    if (!open || !pane) return;\n"
                + "    if (!pane.querySelector('.morphe-right-pane-resizer')) {\n"
                + "      var handle = document.createElement('div');\n"
                + "      handle.className = 'morphe-right-pane-resizer';\n"
                + "      handle.addEventListener('pointerdown', function(ev) {\n"
                + "        ev.stopPropagation(); ev.preventDefault();\n"
                + "        var onMove = function(me) {\n"
                + "          var vw = window.innerWidth || 360;\n"
                + "          var pct = Math.round(((vw - me.clientX) / vw) * 100);\n"
                + "          pct = Math.max(35, Math.min(82, pct));\n"
                + "          document.documentElement.style.setProperty('--morphe-right-pane-width', pct + 'vw');\n"
                + "        };\n"
                + "        var onUp = function() {\n"
                + "          window.removeEventListener('pointermove', onMove, true);\n"
                + "          window.removeEventListener('pointerup', onUp, true);\n"
                + "          window.removeEventListener('pointercancel', onUp, true);\n"
                + "        };\n"
                + "        window.addEventListener('pointermove', onMove, true);\n"
                + "        window.addEventListener('pointerup', onUp, true);\n"
                + "        window.addEventListener('pointercancel', onUp, true);\n"
                + "      });\n"
                + "      pane.appendChild(handle);\n"
                + "    }\n"
                + "  }\n"
                + "\n"
                + "  // --- #1 & #2) Meeting Part Start Times + Live 'NOW' Timer ---\n"
                + "  function formatMinutes(totalMinutes, use24h) {\n"
                + "    var mins = ((totalMinutes % 1440) + 1440) % 1440;\n"
                + "    var h = Math.floor(mins / 60), m = mins % 60;\n"
                + "    var mm = (m < 10 ? '0' : '') + m;\n"
                + "    if (use24h) return (h < 10 ? '0' : '') + h + ':' + mm;\n"
                + "    var suffix = h >= 12 ? 'PM' : 'AM';\n"
                + "    var h12 = h % 12; if (h12 === 0) h12 = 12;\n"
                + "    return h12 + ':' + mm + ' ' + suffix;\n"
                + "  }\n"
                + "  function nowMinutesOfDay() {\n"
                + "    var d = new Date();\n"
                + "    return d.getHours() * 60 + d.getMinutes();\n"
                + "  }\n"
                + "  function extractMinutes(text) {\n"
                + "    if (!text) return null;\n"
                + "    var known = text.match(/\\(\\s*(\\d{1,2})\\s*(?:min\\.?|mins?\\.?|мин\\.?|хв\\.?|分|分钟|분|دق|دقيقة|דק|λεπ|dk\\.?|perc|minuut|minuten|minutos?|minutes?|minuty|minut|minuuttia|minutter)[^)]*\\)/i);\n"
                + "    if (known) return parseInt(known[1], 10);\n"
                + "    var generic = text.match(/^\\s*\\(\\s*(\\d{1,2})\\s+[^\\d)]{1,24}\\)/);\n"
                + "    return generic ? parseInt(generic[1], 10) : null;\n"
                + "  }\n"
                + "  function findDurationForHeading(h3) {\n"
                + "    var inSelf = extractMinutes(h3.textContent);\n"
                + "    if (inSelf !== null) return inSelf;\n"
                + "    var el = h3.nextElementSibling, hops = 0;\n"
                + "    while (el && hops < 4) {\n"
                + "      var tag = el.tagName;\n"
                + "      if (tag === 'H1' || tag === 'H2' || tag === 'H3') break;\n"
                + "      var d = extractMinutes(el.textContent);\n"
                + "      if (d !== null) return d;\n"
                + "      el = el.nextElementSibling; hops++;\n"
                + "    }\n"
                + "    return null;\n"
                + "  }\n"
                + "  function isMusicHeading(h3) {\n"
                + "    if (!h3) return false;\n"
                + "    if (h3.classList && h3.classList.contains('dc-icon--music')) return true;\n"
                + "    if (h3.querySelector && h3.querySelector('.dc-icon--music, a.pub-sjj')) return true;\n"
                + "    return false;\n"
                + "  }\n"
                + "  function isNumberedPart(h3) {\n"
                + "    return !!h3 && /^\\s*\\d{1,2}\\s*[.)]/.test(h3.textContent || '');\n"
                + "  }\n"
                + "  function detectSection(h2, currentSection) {\n"
                + "    if (h2.closest && h2.closest('header')) return currentSection;\n"
                + "    var cls = (h2.className || '') + ' ' + ((h2.parentElement && h2.parentElement.className) || '');\n"
                + "    if (cls.indexOf('teal') !== -1) return 1;\n"
                + "    if (cls.indexOf('gold') !== -1) return 2;\n"
                + "    if (cls.indexOf('maroon') !== -1) return 3;\n"
                + "    if (h2.querySelector && h2.querySelector('a.jsBibleLink, a[href^=\"jwpub://b/\"]')) return currentSection;\n"
                + "    return currentSection < 3 ? currentSection + 1 : currentSection;\n"
                + "  }\n"
                + "  function createBadge(text, isLive) {\n"
                + "    var span = document.createElement('span');\n"
                + "    span.className = BADGE_CLASS + (isLive ? ' ' + LIVE_CLASS : '');\n"
                + "    span.textContent = text;\n"
                + "    return span;\n"
                + "  }\n"
                + "  function formatPartBadge(startM, endM, nowM, use24h) {\n"
                + "    var base = formatMinutes(startM, use24h);\n"
                + "    var live = (nowM >= startM && nowM < endM);\n"
                + "    if (live) {\n"
                + "      var rem = Math.max(1, endM - nowM);\n"
                + "      return { text: base + ' · NOW (' + rem + 'm left)', live: true };\n"
                + "    }\n"
                + "    return { text: base, live: false };\n"
                + "  }\n"
                + "  function insertBadgeBeforePipe(h3, text, isLive) {\n"
                + "    var walker = document.createTreeWalker(h3, NodeFilter.SHOW_TEXT, null), node;\n"
                + "    while ((node = walker.nextNode())) {\n"
                + "      var idx = node.nodeValue ? node.nodeValue.indexOf('|') : -1;\n"
                + "      if (idx !== -1) {\n"
                + "        var pipeNode = node.splitText(idx);\n"
                + "        var badge = createBadge(text, isLive);\n"
                + "        badge.style.marginInlineEnd = '6px';\n"
                + "        pipeNode.parentNode.insertBefore(badge, pipeNode);\n"
                + "        return;\n"
                + "      }\n"
                + "    }\n"
                + "    h3.appendChild(createBadge(text, isLive));\n"
                + "  }\n"
                + "  function clearBadges() {\n"
                + "    var existing = document.querySelectorAll('.' + BADGE_CLASS);\n"
                + "    for (var i = 0; i < existing.length; i++) {\n"
                + "      if (existing[i].parentNode) existing[i].parentNode.removeChild(existing[i]);\n"
                + "    }\n"
                + "    var liveH = document.querySelectorAll('.jwl-meeting-live-heading');\n"
                + "    for (var j = 0; j < liveH.length; j++) liveH[j].classList.remove('jwl-meeting-live-heading');\n"
                + "  }\n"
                + "  function applyMeetingTimes() {\n"
                + "    var cfg = window.__morpheTauriCfg;\n"
                + "    clearBadges();\n"
                + "    if (!cfg || !cfg.meetingTimesPatch || !cfg.meetingTimesEnabled) return;\n"
                + "    var containers = document.querySelectorAll('article, #article, .jwac');\n"
                + "    if (!containers.length) containers = [document.body];\n"
                + "    var nowM = nowMinutesOfDay();\n"
                + "    for (var cIdx = 0; cIdx < containers.length; cIdx++) {\n"
                + "      var container = containers[cIdx];\n"
                + "      if (!container) continue;\n"
                + "      if (container.closest && container.closest('.cc-bottomPane-pane')) continue;\n"
                + "      var nodes = container.querySelectorAll('h2, h3');\n"
                + "      if (!nodes || nodes.length < 4) continue;\n"
                + "      var numberedCount = 0, musicCount = 0, durationCount = 0;\n"
                + "      for (var k = 0; k < nodes.length; k++) {\n"
                + "        if (nodes[k].tagName === 'H3') {\n"
                + "          if (isNumberedPart(nodes[k])) {\n"
                + "            numberedCount++;\n"
                + "            if (findDurationForHeading(nodes[k]) !== null) durationCount++;\n"
                + "          }\n"
                + "          if (isMusicHeading(nodes[k])) musicCount++;\n"
                + "        }\n"
                + "      }\n"
                + "      if (numberedCount < 3 || (musicCount < 1 && durationCount < 3)) continue;\n"
                + "      var secScan = 0, lastTreasuresPart = null;\n"
                + "      for (var s = 0; s < nodes.length; s++) {\n"
                + "        if (nodes[s].tagName === 'H2') secScan = detectSection(nodes[s], secScan);\n"
                + "        else if (nodes[s].tagName === 'H3' && secScan === 1 && isNumberedPart(nodes[s])) lastTreasuresPart = nodes[s];\n"
                + "      }\n"
                + "      var startMin = cfg.midweekStartMinutes || 1140;\n"
                + "      var use24h = !!cfg.is24Hour;\n"
                + "      var currentTime = startMin, section = 0, sawOpeningSong = false, sawOpeningComments = false, startedTreasures = false;\n"
                + "      for (var i = 0; i < nodes.length; i++) {\n"
                + "        var el = nodes[i];\n"
                + "        if (el.tagName === 'H2') { section = detectSection(el, section); continue; }\n"
                + "        if (el.tagName !== 'H3') continue;\n"
                + "        if (!startedTreasures && !isNumberedPart(el)) {\n"
                + "          var openingHasPipe = (el.textContent || '').indexOf('|') !== -1;\n"
                + "          if (!sawOpeningSong && (isMusicHeading(el) || openingHasPipe)) {\n"
                + "            sawOpeningSong = true;\n"
                + "            var b1 = formatPartBadge(startMin, startMin + SONG_DURATION, nowM, use24h);\n"
                + "            if (openingHasPipe) {\n"
                + "              var b2 = formatPartBadge(startMin + SONG_DURATION, startMin + OPENING_TOTAL_DURATION, nowM, use24h);\n"
                + "              insertBadgeBeforePipe(el, b1.text, b1.live);\n"
                + "              el.appendChild(createBadge(b2.text, b2.live));\n"
                + "              if (b1.live || b2.live) el.classList.add('jwl-meeting-live-heading');\n"
                + "              sawOpeningComments = true;\n"
                + "              currentTime = startMin + OPENING_TOTAL_DURATION;\n"
                + "            } else {\n"
                + "              el.appendChild(createBadge(b1.text, b1.live));\n"
                + "              if (b1.live) el.classList.add('jwl-meeting-live-heading');\n"
                + "              currentTime = startMin + SONG_DURATION;\n"
                + "            }\n"
                + "            continue;\n"
                + "          }\n"
                + "          if (sawOpeningSong && !sawOpeningComments) {\n"
                + "            sawOpeningComments = true;\n"
                + "            var bc = formatPartBadge(startMin + SONG_DURATION, startMin + OPENING_TOTAL_DURATION, nowM, use24h);\n"
                + "            el.appendChild(createBadge(bc.text, bc.live));\n"
                + "            if (bc.live) el.classList.add('jwl-meeting-live-heading');\n"
                + "            currentTime = startMin + OPENING_TOTAL_DURATION;\n"
                + "            continue;\n"
                + "          }\n"
                + "        }\n"
                + "        if (section === 3 && !isNumberedPart(el) && isMusicHeading(el)) {\n"
                + "          var hasPipe = (el.textContent || '').indexOf('|') !== -1;\n"
                + "          var conclMin = extractMinutes(el.textContent);\n"
                + "          if (hasPipe || conclMin !== null) {\n"
                + "            var cDur = (conclMin !== null ? conclMin : 3);\n"
                + "            if (hasPipe) {\n"
                + "              var bc1 = formatPartBadge(currentTime, currentTime + cDur, nowM, use24h);\n"
                + "              var bc2 = formatPartBadge(currentTime + cDur, currentTime + cDur + SONG_DURATION, nowM, use24h);\n"
                + "              insertBadgeBeforePipe(el, bc1.text, bc1.live);\n"
                + "              el.appendChild(createBadge(bc2.text, bc2.live));\n"
                + "              if (bc1.live || bc2.live) el.classList.add('jwl-meeting-live-heading');\n"
                + "              currentTime += cDur + SONG_DURATION;\n"
                + "            } else {\n"
                + "              var bc0 = formatPartBadge(currentTime, currentTime + cDur + SONG_DURATION, nowM, use24h);\n"
                + "              el.appendChild(createBadge(bc0.text, bc0.live));\n"
                + "              if (bc0.live) el.classList.add('jwl-meeting-live-heading');\n"
                + "              currentTime += cDur + SONG_DURATION;\n"
                + "            }\n"
                + "          } else {\n"
                + "            var bm = formatPartBadge(currentTime, currentTime + SONG_DURATION, nowM, use24h);\n"
                + "            el.appendChild(createBadge(bm.text, bm.live));\n"
                + "            if (bm.live) el.classList.add('jwl-meeting-live-heading');\n"
                + "            currentTime += SONG_DURATION;\n"
                + "          }\n"
                + "          continue;\n"
                + "        }\n"
                + "        if (isNumberedPart(el)) {\n"
                + "          if (!startedTreasures) {\n"
                + "            startedTreasures = true;\n"
                + "            currentTime = startMin + OPENING_TOTAL_DURATION;\n"
                + "          }\n"
                + "          var partMin = findDurationForHeading(el);\n"
                + "          var stepDur = (partMin !== null && partMin > 0) ? partMin : 5;\n"
                + "          var extraCounsel = 0;\n"
                + "          if (partMin !== null && partMin > 0) {\n"
                + "            if (el === lastTreasuresPart && partMin <= 6) extraCounsel = COUNSEL_DURATION;\n"
                + "            else if (section === 2 && partMin <= 10) extraCounsel = COUNSEL_DURATION;\n"
                + "          }\n"
                + "          var bp = formatPartBadge(currentTime, currentTime + stepDur + extraCounsel, nowM, use24h);\n"
                + "          el.appendChild(createBadge(bp.text, bp.live));\n"
                + "          if (bp.live) el.classList.add('jwl-meeting-live-heading');\n"
                + "          if (partMin !== null && partMin > 0) currentTime += partMin + extraCounsel;\n"
                + "        }\n"
                + "      }\n"
                + "    }\n"
                + "  }\n"
                + "\n"
                + "  // --- Settings Page Injection ---\n"
                + "  function makeRow(title, sub, onClick, toggleState) {\n"
                + "    var row = document.createElement('div');\n"
                + "    row.className = 'morphe-settings-row';\n"
                + "    var left = document.createElement('div');\n"
                + "    var t = document.createElement('div'); t.className = 'morphe-settings-title'; t.textContent = title;\n"
                + "    var s = document.createElement('div'); s.className = 'morphe-settings-sub'; s.textContent = sub;\n"
                + "    left.appendChild(t); left.appendChild(s); row.appendChild(left);\n"
                + "    if (typeof toggleState === 'boolean') {\n"
                + "      var tog = document.createElement('div');\n"
                + "      tog.className = 'morphe-settings-toggle';\n"
                + "      tog.setAttribute('data-on', toggleState ? 'true' : 'false');\n"
                + "      row.appendChild(tog);\n"
                + "    }\n"
                + "    row.addEventListener('click', function(ev) { ev.stopPropagation(); onClick(); });\n"
                + "    return row;\n"
                + "  }\n"
                + "  function cap(s) { return s ? (s.charAt(0).toUpperCase() + s.slice(1)) : 'Default'; }\n"
                + "  function injectSettingsUi() {\n"
                + "    var cfg = window.__morpheTauriCfg;\n"
                + "    if (!cfg) return;\n"
                + "    var anyPatch = cfg.meetingTimesPatch || cfg.cloudSyncPatch || cfg.readingPatch || cfg.extraHighlightsPatch || cfg.bibleTrackerPatch || cfg.notesExportPatch || cfg.bgVideoPatch;\n"
                + "    if (!anyPatch) return;\n"
                + "    var page = document.querySelector('.settingsView-page') || document.querySelector('.settingsView-content');\n"
                + "    if (!page) return;\n"
                + "    var old = page.querySelector('#morphe-settings-root');\n"
                + "    if (old && old.parentNode) old.parentNode.removeChild(old);\n"
                + "    var root = document.createElement('div');\n"
                + "    root.id = 'morphe-settings-root';\n"
                + "    if (cfg.meetingTimesPatch) {\n"
                + "      var sec = document.createElement('div'); sec.className = 'morphe-settings-section';\n"
                + "      var h = document.createElement('div'); h.className = 'morphe-settings-heading'; h.textContent = 'Meetings (Morphe)';\n"
                + "      sec.appendChild(h);\n"
                + "      sec.appendChild(makeRow('Show meeting part start times & live timer', 'Display start times and live NOW indicator in Life and Ministry', function() {\n"
                + "        if (window.MorpheTauriBridge) window.MorpheTauriBridge.setMeetingTimesEnabled(!cfg.meetingTimesEnabled);\n"
                + "      }, !!cfg.meetingTimesEnabled));\n"
                + "      sec.appendChild(makeRow('Midweek meeting start time', cfg.midweekLabel || '7:00 PM', function() {\n"
                + "        if (window.MorpheTauriBridge) window.MorpheTauriBridge.openMeetingTimePicker('midweek');\n"
                + "      }));\n"
                + "      sec.appendChild(makeRow('Weekend meeting start time', cfg.weekendLabel || '10:00 AM', function() {\n"
                + "        if (window.MorpheTauriBridge) window.MorpheTauriBridge.openMeetingTimePicker('weekend');\n"
                + "      }));\n"
                + "      root.appendChild(sec);\n"
                + "    }\n"
                + "    if (cfg.readingPatch || cfg.extraHighlightsPatch || cfg.bgVideoPatch) {\n"
                + "      var rsec = document.createElement('div'); rsec.className = 'morphe-settings-section';\n"
                + "      var rh = document.createElement('div'); rh.className = 'morphe-settings-heading'; rh.textContent = 'Reading, Highlights & Media (Morphe)';\n"
                + "      rsec.appendChild(rh);\n"
                + "      if (cfg.readingPatch) {\n"
                + "        rsec.appendChild(makeRow('Dock study pane on the right', 'Open the Reference / Study pane on the right side like JW Library 15.x', function() {\n"
                + "          if (window.MorpheTauriBridge) window.MorpheTauriBridge.setRightStudyPane(!cfg.rightStudyPane);\n"
                + "        }, !!cfg.rightStudyPane));\n"
                + "        rsec.appendChild(makeRow('Classic purple Bible books', 'Use classic JW Library purple colors for Bible book and chapter tiles', function() {\n"
                + "          if (window.MorpheTauriBridge) window.MorpheTauriBridge.setPurpleBibleBooks(!cfg.purpleBibleBooks);\n"
                + "        }, !!cfg.purpleBibleBooks));\n"
                + "        rsec.appendChild(makeRow('OLED pure-black dark mode', 'Use true #000000 background when dark theme is active', function() {\n"
                + "          if (window.MorpheTauriBridge) window.MorpheTauriBridge.setOledBlack(!cfg.oledBlack);\n"
                + "        }, !!cfg.oledBlack));\n"
                + "        rsec.appendChild(makeRow('Reading font', cap(cfg.fontFamily) + ' (tap to cycle)', function() {\n"
                + "          if (window.MorpheTauriBridge) window.MorpheTauriBridge.cycleFontFamily();\n"
                + "        }));\n"
                + "        rsec.appendChild(makeRow('Line spacing', cap(cfg.lineSpacing) + ' (tap to cycle)', function() {\n"
                + "          if (window.MorpheTauriBridge) window.MorpheTauriBridge.cycleLineSpacing();\n"
                + "        }));\n"
                + "        rsec.appendChild(makeRow('Page margins', cap(cfg.pageMargins) + ' (tap to cycle)', function() {\n"
                + "          if (window.MorpheTauriBridge) window.MorpheTauriBridge.cyclePageMargins();\n"
                + "        }));\n"
                + "      }\n"
                + "      if (cfg.extraHighlightsPatch) {\n"
                + "        rsec.appendChild(makeRow('Customize highlight & underline palette', 'Edit the 6 extra highlight/underline hex colors', function() {\n"
                + "          if (window.MorpheTauriBridge) window.MorpheTauriBridge.openCustomPalette();\n"
                + "        }));\n"
                + "      }\n"
                + "      if (cfg.bgVideoPatch) {\n"
                + "        rsec.appendChild(makeRow('Background audio for videos', 'Keep video audio playing when screen is locked or app is backgrounded', function() {\n"
                + "          if (window.MorpheTauriBridge) window.MorpheTauriBridge.setBgVideoEnabled(!cfg.bgVideoEnabled);\n"
                + "        }, !!cfg.bgVideoEnabled));\n"
                + "      }\n"
                + "      root.appendChild(rsec);\n"
                + "    }\n"
                + "    if (cfg.bibleTrackerPatch || cfg.notesExportPatch) {\n"
                + "      var ssec = document.createElement('div'); ssec.className = 'morphe-settings-section';\n"
                + "      var sh = document.createElement('div'); sh.className = 'morphe-settings-heading'; sh.textContent = 'Personal Study Tools (Morphe)';\n"
                + "      ssec.appendChild(sh);\n"
                + "      if (cfg.bibleTrackerPatch) {\n"
                + "        ssec.appendChild(makeRow('Bible reading tracker', cfg.bibleTrackerSummary || 'Track 1-year Bible reading progress', function() {\n"
                + "          if (window.MorpheTauriBridge) window.MorpheTauriBridge.openBibleTracker();\n"
                + "        }));\n"
                + "      }\n"
                + "      if (cfg.notesExportPatch) {\n"
                + "        ssec.appendChild(makeRow('Export notes (Markdown / PDF)', 'Export all notes and tags to .md or printable PDF', function() {\n"
                + "          if (window.MorpheTauriBridge) window.MorpheTauriBridge.openNotesExport();\n"
                + "        }));\n"
                + "      }\n"
                + "      root.appendChild(ssec);\n"
                + "    }\n"
                + "    if (cfg.cloudSyncPatch) {\n"
                + "      var csec = document.createElement('div'); csec.className = 'morphe-settings-section';\n"
                + "      var ch = document.createElement('div'); ch.className = 'morphe-settings-heading'; ch.textContent = 'Cloud Sync (Google Drive)';\n"
                + "      csec.appendChild(ch);\n"
                + "      csec.appendChild(makeRow('Google Drive sync file', cfg.syncFileSummary || 'Tap to create or link a sync file', function() {\n"
                + "        if (window.MorpheTauriBridge) window.MorpheTauriBridge.openCloudSync('setup');\n"
                + "      }));\n"
                + "      csec.appendChild(makeRow('Sync now', cfg.syncStatusSummary || 'Merge notes, highlights, tags, bookmarks & Bible tracker', function() {\n"
                + "        if (window.MorpheTauriBridge) window.MorpheTauriBridge.openCloudSync('sync_now');\n"
                + "      }));\n"
                + "      csec.appendChild(makeRow('Auto-sync on app open', 'Automatically merge changes when opening JW Library', function() {\n"
                + "        if (window.MorpheTauriBridge) window.MorpheTauriBridge.setAutoSyncEnabled(!cfg.autoSyncEnabled);\n"
                + "      }, !!cfg.autoSyncEnabled));\n"
                + "      root.appendChild(csec);\n"
                + "    }\n"
                + "    page.insertBefore(root, page.firstChild);\n"
                + "  }\n"
                + "\n"
                + "  // --- #4) Extra Highlight Colors + Underlines + Custom Palette ---\n"
                + "  function resolveExtraClass(colorId, dark) {\n"
                + "    var palette = getExtraPalette();\n"
                + "    var isUnderline = (colorId >= 13 && colorId <= 18);\n"
                + "    var lookup = isUnderline ? (colorId - 6) : colorId;\n"
                + "    for (var i = 0; i < palette.length; i++) {\n"
                + "      if (palette[i].id === lookup) {\n"
                + "        return isUnderline ? ('highlight_underline_' + palette[i].key) : ('highlight_color_' + palette[i].key + (dark ? '_dark' : ''));\n"
                + "      }\n"
                + "    }\n"
                + "    return null;\n"
                + "  }\n"
                + "  function applyExtraHighlights() {\n"
                + "    var cfg = window.__morpheTauriCfg;\n"
                + "    if (!cfg || !cfg.extraHighlightsPatch) return;\n"
                + "    var map = cfg.extraColors || {};\n"
                + "    var dark = isDarkMode();\n"
                + "    var els = document.querySelectorAll('[data-jwd-umid]');\n"
                + "    for (var i = 0; i < els.length; i++) {\n"
                + "      var el = els[i];\n"
                + "      var umid = el.getAttribute('data-jwd-umid') || '';\n"
                + "      if (!umid) continue;\n"
                + "      if (pendingExtraColor >= 7 && pendingExtraColor <= 18 && !map[umid]) {\n"
                + "        if (lastClickedUmid === null || lastClickedUmid === umid) {\n"
                + "          map[umid] = pendingExtraColor;\n"
                + "          if (window.MorpheTauriBridge) window.MorpheTauriBridge.setExtraHighlightColor(umid, pendingExtraColor);\n"
                + "        }\n"
                + "      }\n"
                + "      var colorId = map[umid];\n"
                + "      var newCls = resolveExtraClass(colorId, dark);\n"
                + "      if (!newCls) continue;\n"
                + "      var oldCls = el.getAttribute('data-jwd-hc') || '';\n"
                + "      if (oldCls && oldCls !== newCls && el.classList.contains(oldCls)) el.classList.remove(oldCls);\n"
                + "      if (!el.classList.contains(newCls)) el.classList.add(newCls);\n"
                + "      el.setAttribute('data-jwd-hc', newCls);\n"
                + "    }\n"
                + "    if (pendingExtraColor >= 7 && pendingExtraColor <= 18 && els.length > 0) {\n"
                + "      pendingExtraColor = 0;\n"
                + "    }\n"
                + "  }\n"
                + "  function removeExtraSwatches() {\n"
                + "    var rows = document.querySelectorAll('.morphe-extra-swatches');\n"
                + "    for (var i = 0; i < rows.length; i++) {\n"
                + "      if (rows[i].parentNode) rows[i].parentNode.removeChild(rows[i]);\n"
                + "    }\n"
                + "  }\n"
                + "  function injectExtraHighlightPicker() {\n"
                + "    var cfg = window.__morpheTauriCfg;\n"
                + "    if (!cfg || !cfg.extraHighlightsPatch) { removeExtraSwatches(); return; }\n"
                + "    var allSwatches = document.querySelectorAll('.textContextMenu-swatch');\n"
                + "    var visibleSwatches = [];\n"
                + "    for (var s = 0; s < allSwatches.length; s++) {\n"
                + "      var sw = allSwatches[s];\n"
                + "      if (sw.offsetParent !== null && sw.getBoundingClientRect().width > 0) visibleSwatches.push(sw);\n"
                + "    }\n"
                + "    // Only show the extra row when the native 6-color swatch bar is actually expanded.\n"
                + "    if (visibleSwatches.length < 2) { removeExtraSwatches(); return; }\n"
                + "    var firstSwatch = visibleSwatches[0];\n"
                + "    var menuParent = firstSwatch.parentElement;\n"
                + "    if (!menuParent || !menuParent.parentElement) { removeExtraSwatches(); return; }\n"
                + "    var host = menuParent.parentElement;\n"
                + "    if (host.querySelector('.morphe-extra-swatches')) return;\n"
                + "    for (var n = 0; n < visibleSwatches.length; n++) {\n"
                + "      (function(btn) {\n"
                + "        if (btn.getAttribute('data-morphe-wired')) return;\n"
                + "        btn.setAttribute('data-morphe-wired', '1');\n"
                + "        btn.addEventListener('click', function() {\n"
                + "          if (pendingExtraColor >= 7) return;\n"
                + "          if (lastClickedUmid && cfg.extraColors && cfg.extraColors[lastClickedUmid]) {\n"
                + "            delete cfg.extraColors[lastClickedUmid];\n"
                + "            if (window.MorpheTauriBridge) window.MorpheTauriBridge.clearExtraHighlightColor(lastClickedUmid);\n"
                + "          }\n"
                + "        }, true);\n"
                + "      })(visibleSwatches[n]);\n"
                + "    }\n"
                + "    var row = document.createElement('div');\n"
                + "    row.className = 'morphe-extra-swatches';\n"
                + "    var currentExtra = (lastClickedUmid && cfg.extraColors) ? cfg.extraColors[lastClickedUmid] : 0;\n"
                + "    if (currentExtra >= 13 && currentExtra <= 18) underlineMode = true;\n"
                + "    var uBtn = document.createElement('button');\n"
                + "    uBtn.type = 'button';\n"
                + "    uBtn.className = 'morphe-underline-toggle';\n"
                + "    uBtn.textContent = 'U';\n"
                + "    uBtn.setAttribute('aria-label', 'Toggle underline style');\n"
                + "    uBtn.setAttribute('data-active', underlineMode ? 'true' : 'false');\n"
                + "    uBtn.addEventListener('click', function(ev) {\n"
                + "      ev.stopPropagation(); ev.preventDefault();\n"
                + "      underlineMode = !underlineMode;\n"
                + "      uBtn.setAttribute('data-active', underlineMode ? 'true' : 'false');\n"
                + "    });\n"
                + "    row.appendChild(uBtn);\n"
                + "    var palette = getExtraPalette();\n"
                + "    palette.forEach(function(c) {\n"
                + "      var btn = document.createElement('button');\n"
                + "      btn.type = 'button';\n"
                + "      btn.className = 'morphe-extra-swatch';\n"
                + "      btn.style.backgroundColor = c.hex;\n"
                + "      btn.setAttribute('aria-label', c.label);\n"
                + "      if (currentExtra === c.id || currentExtra === c.id + 6) btn.setAttribute('data-selected', 'true');\n"
                + "      btn.addEventListener('click', function(ev) {\n"
                + "        ev.stopPropagation(); ev.preventDefault();\n"
                + "        var chosenId = underlineMode ? (c.id + 6) : c.id;\n"
                + "        pendingExtraColor = chosenId;\n"
                + "        if (lastClickedUmid) {\n"
                + "          cfg.extraColors = cfg.extraColors || {};\n"
                + "          cfg.extraColors[lastClickedUmid] = chosenId;\n"
                + "          if (window.MorpheTauriBridge) window.MorpheTauriBridge.setExtraHighlightColor(lastClickedUmid, chosenId);\n"
                + "        }\n"
                + "        firstSwatch.click();\n"
                + "        removeExtraSwatches();\n"
                + "        setTimeout(applyExtraHighlights, 60);\n"
                + "        setTimeout(applyExtraHighlights, 200);\n"
                + "      });\n"
                + "      row.appendChild(btn);\n"
                + "    });\n"
                + "    host.appendChild(row);\n"
                + "  }\n"
                + "  document.addEventListener('pointerdown', function(ev) {\n"
                + "    var t = ev.target && ev.target.closest ? ev.target.closest('[data-jwd-umid]') : null;\n"
                + "    if (t) lastClickedUmid = t.getAttribute('data-jwd-umid');\n"
                + "    else if (!ev.target || !ev.target.closest || !ev.target.closest('.morphe-extra-swatches, .textContextMenu-swatch')) {\n"
                + "      lastClickedUmid = null;\n"
                + "    }\n"
                + "  }, true);\n"
                + "\n"
                + "  function runAll() {\n"
                + "    if (isApplying) return;\n"
                + "    isApplying = true;\n"
                + "    try {\n"
                + "      ensureBaseStyle();\n"
                + "      updateDynamicStyle();\n"
                + "      syncRightStudyPane();\n"
                + "      applyMeetingTimes();\n"
                + "      injectSettingsUi();\n"
                + "      applyExtraHighlights();\n"
                + "      injectExtraHighlightPicker();\n"
                + "    } finally {\n"
                + "      isApplying = false;\n"
                + "    }\n"
                + "  }\n"
                + "\n"
                + "  window.__morpheTauriUpdateConfig = function(newCfg) {\n"
                + "    window.__morpheTauriCfg = newCfg || {};\n"
                + "    runAll();\n"
                + "  };\n"
                + "\n"
                + "  runAll();\n"
                + "  setTimeout(runAll, 250);\n"
                + "  setTimeout(runAll, 700);\n"
                + "  // Refresh live meeting NOW indicator every 30 seconds\n"
                + "  setInterval(function() {\n"
                + "    if (!isApplying && window.__morpheTauriCfg && window.__morpheTauriCfg.meetingTimesPatch && window.__morpheTauriCfg.meetingTimesEnabled) {\n"
                + "      isApplying = true;\n"
                + "      try { applyMeetingTimes(); } finally { isApplying = false; }\n"
                + "    }\n"
                + "  }, 30000);\n"
                + "  if (typeof MutationObserver !== 'undefined' && document.body) {\n"
                + "    var timer = null;\n"
                + "    function isOwnNode(n) {\n"
                + "      if (!n || n.nodeType !== 1) return true;\n"
                + "      if (n.id === 'morphe-settings-root') return true;\n"
                + "      if (n.classList && (n.classList.contains(BADGE_CLASS) || n.classList.contains('morphe-extra-swatches') || n.classList.contains('morphe-right-pane-resizer'))) return true;\n"
                + "      return false;\n"
                + "    }\n"
                + "    var obs = new MutationObserver(function(mutations) {\n"
                + "      if (isApplying) return;\n"
                + "      for (var i = 0; i < mutations.length; i++) {\n"
                + "        var lists = [mutations[i].addedNodes, mutations[i].removedNodes];\n"
                + "        for (var l = 0; l < lists.length; l++) {\n"
                + "          var nodes = lists[l];\n"
                + "          for (var j = 0; j < nodes.length; j++) {\n"
                + "            if (!isOwnNode(nodes[j])) {\n"
                + "              clearTimeout(timer);\n"
                + "              timer = setTimeout(runAll, 60);\n"
                + "              return;\n"
                + "            }\n"
                + "          }\n"
                + "        }\n"
                + "      }\n"
                + "    });\n"
                + "    obs.observe(document.body, { childList: true, subtree: true });\n"
                + "  }\n"
                + "})();";
    }
}
