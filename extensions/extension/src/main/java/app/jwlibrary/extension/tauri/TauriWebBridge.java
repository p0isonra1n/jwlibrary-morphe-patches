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

import app.jwlibrary.extension.highlights.ExtraHighlightStore;
import app.jwlibrary.extension.meetingtimes.MeetingTimePickerActivity;
import app.jwlibrary.extension.meetingtimes.MeetingTimesPreferences;
import app.jwlibrary.extension.sync.CloudSyncActivity;
import app.jwlibrary.extension.sync.CloudSyncManager;
import app.jwlibrary.extension.sync.CloudSyncPreferences;

/**
 * Unified WebView bridge for JW Library 26.12.1+ (Tauri/Vue WebView architecture).
 * Powers Meeting Part Start Times, Cloud Sync settings, and Extra Highlight Colors
 * inside org.jw.jwlibrary.mobile.RustWebView.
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
     * Refreshes meeting times & settings UI inside the active Tauri WebView.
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

            // Extra highlights map
            obj.put("extraColors", new JSONObject(ExtraHighlightStore.exportAllColorsJson(ctx)));
            return obj.toString();
        } catch (Throwable t) {
            return "{}";
        }
    }

    private static final class JsApi {
        private final Context appContext;

        JsApi(Context appContext) {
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
            try {
                Intent intent = new Intent(appContext, MeetingTimePickerActivity.class);
                intent.putExtra(MeetingTimePickerActivity.EXTRA_MEETING_TYPE, meetingType);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                appContext.startActivity(intent);
            } catch (Throwable t) {
                Log.w(TAG, "Failed to launch MeetingTimePickerActivity", t);
            }
        }

        @JavascriptInterface
        public void openCloudSync(String action) {
            try {
                Intent intent = new Intent(appContext, CloudSyncActivity.class);
                intent.putExtra(CloudSyncActivity.EXTRA_ACTION, action);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                appContext.startActivity(intent);
            } catch (Throwable t) {
                Log.w(TAG, "Failed to launch CloudSyncActivity", t);
            }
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
                + "  var BADGE_CLASS = 'jwl-meeting-time-badge';\n"
                + "  var SONG_DURATION = 5;\n"
                + "  var OPENING_COMMENTS_DURATION = 1;\n"
                + "  var OPENING_TOTAL_DURATION = SONG_DURATION + OPENING_COMMENTS_DURATION;\n"
                + "  var COUNSEL_DURATION = 1;\n"
                + "  var EXTRA_COLORS = [\n"
                + "    { id: 7,  key: 'red',    label: 'Red',    swatch: '#E54D4D', light: 'rgba(255,148,148,0.50)', dark: 'rgba(229,77,77,0.50)' },\n"
                + "    { id: 8,  key: 'teal',   label: 'Teal',   swatch: '#2DB4A8', light: 'rgba(128,222,212,0.50)', dark: 'rgba(45,180,168,0.50)' },\n"
                + "    { id: 9,  key: 'cyan',   label: 'Cyan',   swatch: '#26C6DA', light: 'rgba(128,236,255,0.50)', dark: 'rgba(38,198,218,0.50)' },\n"
                + "    { id: 10, key: 'lime',   label: 'Lime',   swatch: '#A8D636', light: 'rgba(212,240,122,0.50)', dark: 'rgba(168,214,54,0.50)' },\n"
                + "    { id: 11, key: 'indigo', label: 'Indigo', swatch: '#6C7DD6', light: 'rgba(165,178,245,0.50)', dark: 'rgba(108,125,214,0.50)' },\n"
                + "    { id: 12, key: 'brown',  label: 'Brown',  swatch: '#A68062', light: 'rgba(215,185,160,0.50)', dark: 'rgba(166,128,98,0.50)' }\n"
                + "  ];\n"
                + "  var EXTRA_BY_ID = {};\n"
                + "  EXTRA_COLORS.forEach(function(c) { EXTRA_BY_ID[c.id] = c; });\n"
                + "  var pendingExtraColor = 0;\n"
                + "  var lastClickedUmid = null;\n"
                + "  var isApplying = false;\n"
                + "\n"
                + "  function ensureStyle() {\n"
                + "    if (document.getElementById(STYLE_ID)) return;\n"
                + "    var css = [\n"
                + "      '.' + BADGE_CLASS + ' { display:inline-block; font-size:0.78em; font-weight:600; line-height:1.25; padding:1px 6px; margin-inline-start:6px; border-radius:4px; background-color:rgba(128,128,128,0.16); border:1px solid rgba(128,128,128,0.30); color:inherit; vertical-align:baseline; font-variant-numeric:tabular-nums; white-space:nowrap; }',\n"
                + "      '.morphe-settings-section { margin:16px 0; padding:14px 16px; border-radius:12px; border:1px solid rgba(128,128,128,0.28); background:rgba(128,128,128,0.08); }',\n"
                + "      '.morphe-settings-heading { font-size:0.8em; font-weight:700; letter-spacing:0.06em; text-transform:uppercase; opacity:0.7; margin:0 0 10px 0; }',\n"
                + "      '.morphe-settings-row { display:flex; align-items:center; justify-content:space-between; gap:12px; padding:10px 0; border-top:1px solid rgba(128,128,128,0.16); cursor:pointer; }',\n"
                + "      '.morphe-settings-row:first-of-type { border-top:none; padding-top:2px; }',\n"
                + "      '.morphe-settings-title { font-size:0.95em; font-weight:500; }',\n"
                + "      '.morphe-settings-sub { font-size:0.82em; opacity:0.72; margin-top:2px; }',\n"
                + "      '.morphe-settings-toggle { width:40px; height:22px; border-radius:11px; background:rgba(128,128,128,0.35); position:relative; flex-shrink:0; transition:background 0.15s; }',\n"
                + "      '.morphe-settings-toggle[data-on=\"true\"] { background:#00AFAE; }',\n"
                + "      '.morphe-settings-toggle::after { content:\"\"; position:absolute; top:2px; left:2px; width:18px; height:18px; border-radius:50%; background:#fff; transition:transform 0.15s; }',\n"
                + "      '.morphe-settings-toggle[data-on=\"true\"]::after { transform:translateX(18px); }',\n"
                + "      '.morphe-extra-swatches { display:flex; align-items:center; justify-content:center; gap:8px; padding:6px 10px 8px; border-top:1px solid rgba(128,128,128,0.22); }',\n"
                + "      '.morphe-extra-swatch { width:26px; height:26px; border-radius:50%; border:2px solid rgba(255,255,255,0.65); cursor:pointer; padding:0; display:inline-flex; align-items:center; justify-content:center; box-shadow:0 1px 2px rgba(0,0,0,0.25); }',\n"
                + "      '.morphe-extra-swatch[data-selected=\"true\"] { outline:2px solid currentColor; outline-offset:2px; }'\n"
                + "    ];\n"
                + "    EXTRA_COLORS.forEach(function(c) {\n"
                + "      css.push('.highlight_color_' + c.key + ' { background-color: ' + c.light + ' !important; }');\n"
                + "      css.push('.highlight_color_' + c.key + '_dark { background-color: ' + c.dark + ' !important; }');\n"
                + "    });\n"
                + "    var style = document.createElement('style');\n"
                + "    style.id = STYLE_ID;\n"
                + "    style.textContent = css.join('\\n');\n"
                + "    (document.head || document.documentElement).appendChild(style);\n"
                + "  }\n"
                + "\n"
                + "  function isDarkMode() {\n"
                + "    var root = document.documentElement;\n"
                + "    if (root && (root.classList.contains('dark') || root.getAttribute('data-theme') === 'dark')) return true;\n"
                + "    if (document.body && document.body.classList.contains('dark')) return true;\n"
                + "    try { return window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches; } catch (e) { return false; }\n"
                + "  }\n"
                + "\n"
                + "  // --- 1) Meeting Part Start Times ---\n"
                + "  function formatMinutes(totalMinutes, use24h) {\n"
                + "    var mins = ((totalMinutes % 1440) + 1440) % 1440;\n"
                + "    var h = Math.floor(mins / 60);\n"
                + "    var m = mins % 60;\n"
                + "    var mm = (m < 10 ? '0' : '') + m;\n"
                + "    if (use24h) return (h < 10 ? '0' : '') + h + ':' + mm;\n"
                + "    var suffix = h >= 12 ? 'PM' : 'AM';\n"
                + "    var h12 = h % 12; if (h12 === 0) h12 = 12;\n"
                + "    return h12 + ':' + mm + ' ' + suffix;\n"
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
                + "  function createBadge(text) {\n"
                + "    var span = document.createElement('span');\n"
                + "    span.className = BADGE_CLASS;\n"
                + "    span.textContent = text;\n"
                + "    return span;\n"
                + "  }\n"
                + "  function insertBadgeBeforePipe(h3, label) {\n"
                + "    var walker = document.createTreeWalker(h3, NodeFilter.SHOW_TEXT, null), node;\n"
                + "    while ((node = walker.nextNode())) {\n"
                + "      var idx = node.nodeValue ? node.nodeValue.indexOf('|') : -1;\n"
                + "      if (idx !== -1) {\n"
                + "        var pipeNode = node.splitText(idx);\n"
                + "        var badge = createBadge(label);\n"
                + "        badge.style.marginInlineEnd = '6px';\n"
                + "        pipeNode.parentNode.insertBefore(badge, pipeNode);\n"
                + "        return;\n"
                + "      }\n"
                + "    }\n"
                + "    h3.appendChild(createBadge(label));\n"
                + "  }\n"
                + "  function clearBadges() {\n"
                + "    var existing = document.querySelectorAll('.' + BADGE_CLASS);\n"
                + "    for (var i = 0; i < existing.length; i++) {\n"
                + "      if (existing[i].parentNode) existing[i].parentNode.removeChild(existing[i]);\n"
                + "    }\n"
                + "  }\n"
                + "  function applyMeetingTimes() {\n"
                + "    var cfg = window.__morpheTauriCfg;\n"
                + "    clearBadges();\n"
                + "    if (!cfg || !cfg.meetingTimesPatch || !cfg.meetingTimesEnabled) return;\n"
                + "    var containers = document.querySelectorAll('article, #article');\n"
                + "    if (!containers.length) containers = [document.body];\n"
                + "    for (var cIdx = 0; cIdx < containers.length; cIdx++) {\n"
                + "      var container = containers[cIdx];\n"
                + "      if (!container) continue;\n"
                + "      var nodes = container.querySelectorAll('h2, h3');\n"
                + "      if (!nodes || nodes.length < 4) continue;\n"
                + "      var numberedCount = 0, musicCount = 0;\n"
                + "      for (var k = 0; k < nodes.length; k++) {\n"
                + "        if (nodes[k].tagName === 'H3') {\n"
                + "          if (isNumberedPart(nodes[k])) numberedCount++;\n"
                + "          if (isMusicHeading(nodes[k])) musicCount++;\n"
                + "        }\n"
                + "      }\n"
                + "      if (numberedCount < 3 || musicCount < 1) continue;\n"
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
                + "            if (openingHasPipe) {\n"
                + "              insertBadgeBeforePipe(el, formatMinutes(startMin, use24h));\n"
                + "              el.appendChild(createBadge(formatMinutes(startMin + SONG_DURATION, use24h)));\n"
                + "              sawOpeningComments = true;\n"
                + "              currentTime = startMin + OPENING_TOTAL_DURATION;\n"
                + "            } else {\n"
                + "              el.appendChild(createBadge(formatMinutes(startMin, use24h)));\n"
                + "              currentTime = startMin + SONG_DURATION;\n"
                + "            }\n"
                + "            continue;\n"
                + "          }\n"
                + "          if (sawOpeningSong && !sawOpeningComments) {\n"
                + "            sawOpeningComments = true;\n"
                + "            el.appendChild(createBadge(formatMinutes(startMin + SONG_DURATION, use24h)));\n"
                + "            currentTime = startMin + OPENING_TOTAL_DURATION;\n"
                + "            continue;\n"
                + "          }\n"
                + "        }\n"
                + "        if (section === 3 && !isNumberedPart(el) && isMusicHeading(el)) {\n"
                + "          var hasPipe = (el.textContent || '').indexOf('|') !== -1;\n"
                + "          var conclMin = extractMinutes(el.textContent);\n"
                + "          if (hasPipe || conclMin !== null) {\n"
                + "            if (hasPipe) {\n"
                + "              insertBadgeBeforePipe(el, formatMinutes(currentTime, use24h));\n"
                + "              currentTime += (conclMin !== null ? conclMin : 3);\n"
                + "              el.appendChild(createBadge(formatMinutes(currentTime, use24h)));\n"
                + "              currentTime += SONG_DURATION;\n"
                + "            } else {\n"
                + "              el.appendChild(createBadge(formatMinutes(currentTime, use24h)));\n"
                + "              currentTime += (conclMin !== null ? conclMin : 3) + SONG_DURATION;\n"
                + "            }\n"
                + "          } else {\n"
                + "            el.appendChild(createBadge(formatMinutes(currentTime, use24h)));\n"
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
                + "          el.appendChild(createBadge(formatMinutes(currentTime, use24h)));\n"
                + "          if (partMin !== null && partMin > 0) {\n"
                + "            currentTime += partMin;\n"
                + "            if (el === lastTreasuresPart && partMin <= 6) currentTime += COUNSEL_DURATION;\n"
                + "            else if (section === 2 && partMin <= 10) currentTime += COUNSEL_DURATION;\n"
                + "          }\n"
                + "        }\n"
                + "      }\n"
                + "    }\n"
                + "  }\n"
                + "\n"
                + "  // --- 2) Settings Page Injection (Meetings + Cloud Sync) ---\n"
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
                + "  function injectSettingsUi() {\n"
                + "    var cfg = window.__morpheTauriCfg;\n"
                + "    if (!cfg || (!cfg.meetingTimesPatch && !cfg.cloudSyncPatch)) return;\n"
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
                + "      sec.appendChild(makeRow('Show meeting part start times', 'Display start times next to each part in Life and Ministry', function() {\n"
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
                + "    if (cfg.cloudSyncPatch) {\n"
                + "      var csec = document.createElement('div'); csec.className = 'morphe-settings-section';\n"
                + "      var ch = document.createElement('div'); ch.className = 'morphe-settings-heading'; ch.textContent = 'Cloud Sync (Google Drive)';\n"
                + "      csec.appendChild(ch);\n"
                + "      csec.appendChild(makeRow('Google Drive sync file', cfg.syncFileSummary || 'Tap to create or link a sync file', function() {\n"
                + "        if (window.MorpheTauriBridge) window.MorpheTauriBridge.openCloudSync('setup');\n"
                + "      }));\n"
                + "      csec.appendChild(makeRow('Sync now', cfg.syncStatusSummary || 'Merge notes, highlights, tags & bookmarks', function() {\n"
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
                + "  // --- 3) Extra Highlight Colors ---\n"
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
                + "      if (pendingExtraColor >= 7 && pendingExtraColor <= 12 && !map[umid]) {\n"
                + "        // Newly created highlight right after user tapped an extra color swatch\n"
                + "        var isPendingTarget = (lastClickedUmid === null || lastClickedUmid === umid);\n"
                + "        if (isPendingTarget) {\n"
                + "          map[umid] = pendingExtraColor;\n"
                + "          if (window.MorpheTauriBridge) window.MorpheTauriBridge.setExtraHighlightColor(umid, pendingExtraColor);\n"
                + "        }\n"
                + "      }\n"
                + "      var colorId = map[umid];\n"
                + "      var c = EXTRA_BY_ID[colorId];\n"
                + "      if (!c) continue;\n"
                + "      var newCls = 'highlight_color_' + c.key + (dark ? '_dark' : '');\n"
                + "      var oldCls = el.getAttribute('data-jwd-hc') || '';\n"
                + "      if (oldCls && oldCls !== newCls && el.classList.contains(oldCls)) el.classList.remove(oldCls);\n"
                + "      if (!el.classList.contains(newCls)) el.classList.add(newCls);\n"
                + "      el.setAttribute('data-jwd-hc', newCls);\n"
                + "    }\n"
                + "    if (pendingExtraColor >= 7 && pendingExtraColor <= 12 && els.length > 0) {\n"
                + "      pendingExtraColor = 0;\n"
                + "    }\n"
                + "  }\n"
                + "  function injectExtraHighlightPicker() {\n"
                + "    var cfg = window.__morpheTauriCfg;\n"
                + "    if (!cfg || !cfg.extraHighlightsPatch) return;\n"
                + "    var firstSwatch = document.querySelector('.textContextMenu-swatch');\n"
                + "    if (!firstSwatch) return;\n"
                + "    var menuParent = firstSwatch.parentElement;\n"
                + "    if (!menuParent || !menuParent.parentElement) return;\n"
                + "    var host = menuParent.parentElement;\n"
                + "    if (host.querySelector('.morphe-extra-swatches')) return;\n"
                + "    // Clear extra color when a native 1..6 swatch is clicked\n"
                + "    var nativeSwatches = menuParent.querySelectorAll('.textContextMenu-swatch');\n"
                + "    for (var n = 0; n < nativeSwatches.length; n++) {\n"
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
                + "      })(nativeSwatches[n]);\n"
                + "    }\n"
                + "    var row = document.createElement('div');\n"
                + "    row.className = 'morphe-extra-swatches';\n"
                + "    var currentExtra = (lastClickedUmid && cfg.extraColors) ? cfg.extraColors[lastClickedUmid] : 0;\n"
                + "    EXTRA_COLORS.forEach(function(c) {\n"
                + "      var btn = document.createElement('button');\n"
                + "      btn.type = 'button';\n"
                + "      btn.className = 'morphe-extra-swatch';\n"
                + "      btn.style.backgroundColor = c.swatch;\n"
                + "      btn.setAttribute('aria-label', c.label);\n"
                + "      if (currentExtra === c.id) btn.setAttribute('data-selected', 'true');\n"
                + "      btn.addEventListener('click', function(ev) {\n"
                + "        ev.stopPropagation();\n"
                + "        ev.preventDefault();\n"
                + "        pendingExtraColor = c.id;\n"
                + "        if (lastClickedUmid) {\n"
                + "          cfg.extraColors = cfg.extraColors || {};\n"
                + "          cfg.extraColors[lastClickedUmid] = c.id;\n"
                + "          if (window.MorpheTauriBridge) window.MorpheTauriBridge.setExtraHighlightColor(lastClickedUmid, c.id);\n"
                + "        }\n"
                + "        firstSwatch.click();\n"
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
                + "      ensureStyle();\n"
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
                + "  if (typeof MutationObserver !== 'undefined' && document.body) {\n"
                + "    var timer = null;\n"
                + "    var obs = new MutationObserver(function(mutations) {\n"
                + "      if (isApplying) return;\n"
                + "      for (var i = 0; i < mutations.length; i++) {\n"
                + "        var added = mutations[i].addedNodes;\n"
                + "        for (var j = 0; j < added.length; j++) {\n"
                + "          var n = added[j];\n"
                + "          if (n.nodeType === 1 && (!n.classList || (!n.classList.contains(BADGE_CLASS) && !n.classList.contains('morphe-extra-swatches'))) && n.id !== 'morphe-settings-root') {\n"
                + "            clearTimeout(timer);\n"
                + "            timer = setTimeout(runAll, 80);\n"
                + "            return;\n"
                + "          }\n"
                + "        }\n"
                + "      }\n"
                + "    });\n"
                + "    obs.observe(document.body, { childList: true, subtree: true });\n"
                + "  }\n"
                + "})();";
    }
}
