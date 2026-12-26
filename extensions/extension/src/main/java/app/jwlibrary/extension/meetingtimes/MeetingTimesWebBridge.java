package app.jwlibrary.extension.meetingtimes;

import android.content.Context;
import android.text.format.DateFormat;
import android.util.Log;
import android.webkit.WebView;

import org.json.JSONObject;

import java.lang.ref.WeakReference;

/**
 * Injects scheduled start times into Christian Life and Ministry (mwb)
 * meeting schedules rendered inside JW Library's PrimaryContent WebView.
 */
public final class MeetingTimesWebBridge {

    private static final String TAG = "MeetingTimesWebBridge";

    private static volatile WeakReference<WebView> activeWebViewRef = new WeakReference<>(null);
    private static volatile boolean activeIsMwb = false;

    private MeetingTimesWebBridge() {
    }

    /**
     * Called from injected bytecode whenever JW Library dispatches setPrimaryContent(json)
     * to its primary document WebView.
     */
    @SuppressWarnings("unused")
    public static void onSetPrimaryContent(WebView webView, String contentJson) {
        if (webView == null) {
            return;
        }
        activeWebViewRef = new WeakReference<>(webView);
        boolean isMwb = isMidweekWorkbookJson(contentJson);
        activeIsMwb = isMwb;
        if (!isMwb) {
            // Clear any leftover badges if the same WebView instance is reused for a non-MWB document.
            webView.post(() -> {
                try {
                    webView.evaluateJavascript("if (window.__jwlClearMeetingTimes) window.__jwlClearMeetingTimes();", null);
                } catch (Throwable ignored) {
                }
            });
            return;
        }
        applyToWebView(webView, webView.getContext());
    }

    /**
     * Re-applies (or clears) meeting start times on the currently open WebView after
     * the user changes the start time or toggle in Settings.
     */
    public static void refreshActiveWebView(Context context) {
        WebView webView = activeWebViewRef.get();
        if (webView == null || !activeIsMwb) {
            return;
        }
        applyToWebView(webView, context != null ? context : webView.getContext());
    }

    private static void applyToWebView(WebView webView, Context context) {
        if (webView == null || context == null) {
            return;
        }
        final boolean enabled = MeetingTimesPreferences.isEnabled(context);
        final int startMinutes = MeetingTimesPreferences.getMidweekStartTotalMinutes(context);
        final boolean is24Hour = DateFormat.is24HourFormat(context);
        final String js = buildInjectionScript(startMinutes, is24Hour, enabled);

        webView.post(() -> {
            try {
                webView.evaluateJavascript(js, null);
            } catch (Throwable t) {
                Log.w(TAG, "Failed to inject meeting start times JS", t);
            }
        });
    }

    private static boolean isMidweekWorkbookJson(String contentJson) {
        if (contentJson == null || contentJson.isEmpty()) {
            return false;
        }
        // Fast substring check before parsing JSON.
        if (!contentJson.contains("\"pubSymbol\"")) {
            return false;
        }
        try {
            JSONObject obj = new JSONObject(contentJson);
            String pubSymbol = obj.optString("pubSymbol", "");
            return pubSymbol.equalsIgnoreCase("mwb") || pubSymbol.toLowerCase().startsWith("mwb");
        } catch (Throwable ignored) {
            return contentJson.contains("\"pubSymbol\":\"mwb");
        }
    }

    private static String buildInjectionScript(int startMinutes, boolean is24Hour, boolean enabled) {
        return "(function() {\n"
                + "  var STYLE_ID = 'jwl-meeting-time-style';\n"
                + "  var BADGE_CLASS = 'jwl-meeting-time-badge';\n"
                + "  var SONG_DURATION = 5;\n"
                + "  var OPENING_COMMENTS_DURATION = 1;\n"
                + "  var OPENING_TOTAL_DURATION = SONG_DURATION + OPENING_COMMENTS_DURATION;\n"
                + "  var COUNSEL_DURATION = 1;\n"
                + "\n"
                + "  function ensureStyle() {\n"
                + "    if (document.getElementById(STYLE_ID)) return;\n"
                + "    var style = document.createElement('style');\n"
                + "    style.id = STYLE_ID;\n"
                + "    style.textContent = [\n"
                + "      '.' + BADGE_CLASS + ' {',\n"
                + "      '  display: inline-block;',\n"
                + "      '  font-size: 0.78em;',\n"
                + "      '  font-weight: 600;',\n"
                + "      '  line-height: 1.25;',\n"
                + "      '  padding: 1px 6px;',\n"
                + "      '  margin-inline-start: 6px;',\n"
                + "      '  border-radius: 4px;',\n"
                + "      '  background-color: rgba(128, 128, 128, 0.16);',\n"
                + "      '  border: 1px solid rgba(128, 128, 128, 0.30);',\n"
                + "      '  color: inherit;',\n"
                + "      '  vertical-align: baseline;',\n"
                + "      '  font-variant-numeric: tabular-nums;',\n"
                + "      '  white-space: nowrap;',\n"
                + "      '}'\n"
                + "    ].join('\\n');\n"
                + "    (document.head || document.documentElement).appendChild(style);\n"
                + "  }\n"
                + "\n"
                + "  function clearBadges() {\n"
                + "    var existing = document.querySelectorAll('.' + BADGE_CLASS);\n"
                + "    for (var i = 0; i < existing.length; i++) {\n"
                + "      if (existing[i].parentNode) existing[i].parentNode.removeChild(existing[i]);\n"
                + "    }\n"
                + "  }\n"
                + "\n"
                + "  function formatMinutes(totalMinutes, use24h) {\n"
                + "    var mins = ((totalMinutes % 1440) + 1440) % 1440;\n"
                + "    var h = Math.floor(mins / 60);\n"
                + "    var m = mins % 60;\n"
                + "    var mm = (m < 10 ? '0' : '') + m;\n"
                + "    if (use24h) {\n"
                + "      return (h < 10 ? '0' : '') + h + ':' + mm;\n"
                + "    }\n"
                + "    var suffix = h >= 12 ? 'PM' : 'AM';\n"
                + "    var h12 = h % 12;\n"
                + "    if (h12 === 0) h12 = 12;\n"
                + "    return h12 + ':' + mm + ' ' + suffix;\n"
                + "  }\n"
                + "\n"
                + "  function createBadge(text) {\n"
                + "    var span = document.createElement('span');\n"
                + "    span.className = BADGE_CLASS;\n"
                + "    span.textContent = text;\n"
                + "    return span;\n"
                + "  }\n"
                + "\n"
                + "  function extractMinutes(text) {\n"
                + "    if (!text) return null;\n"
                + "    var known = text.match(/\\(\\s*(\\d{1,2})\\s*(?:min\\.?|mins?\\.?|мин\\.?|хв\\.?|分|分钟|분|دق|دقيقة|דק|λεπ|dk\\.?|perc|minuut|minuten|minutos?|minutes?|minuty|minut|minuuttia|minutter)[^)]*\\)/i);\n"
                + "    if (known) return parseInt(known[1], 10);\n"
                + "    var generic = text.match(/^\\s*\\(\\s*(\\d{1,2})\\s+[^\\d)]{1,24}\\)/);\n"
                + "    if (generic) return parseInt(generic[1], 10);\n"
                + "    return null;\n"
                + "  }\n"
                + "\n"
                + "  function findDurationForHeading(h3) {\n"
                + "    var inSelf = extractMinutes(h3.textContent);\n"
                + "    if (inSelf !== null) return inSelf;\n"
                + "    var el = h3.nextElementSibling;\n"
                + "    var hops = 0;\n"
                + "    while (el && hops < 4) {\n"
                + "      var tag = el.tagName;\n"
                + "      if (tag === 'H1' || tag === 'H2' || tag === 'H3') break;\n"
                + "      var d = extractMinutes(el.textContent);\n"
                + "      if (d !== null) return d;\n"
                + "      el = el.nextElementSibling;\n"
                + "      hops++;\n"
                + "    }\n"
                + "    return null;\n"
                + "  }\n"
                + "\n"
                + "  function isMusicHeading(h3) {\n"
                + "    if (!h3) return false;\n"
                + "    if (h3.classList && h3.classList.contains('dc-icon--music')) return true;\n"
                + "    if (h3.querySelector && h3.querySelector('.dc-icon--music, a.pub-sjj')) return true;\n"
                + "    return false;\n"
                + "  }\n"
                + "\n"
                + "  function isNumberedPart(h3) {\n"
                + "    if (!h3) return false;\n"
                + "    return /^\\s*\\d{1,2}\\s*[.)]/.test(h3.textContent || '');\n"
                + "  }\n"
                + "\n"
                + "  function detectSection(h2, currentSection) {\n"
                + "    if (h2.closest && h2.closest('header')) return currentSection;\n"
                + "    var cls = (h2.className || '') + ' ' + ((h2.parentElement && h2.parentElement.className) || '');\n"
                + "    if (cls.indexOf('teal') !== -1) return 1;\n"
                + "    if (cls.indexOf('gold') !== -1) return 2;\n"
                + "    if (cls.indexOf('maroon') !== -1) return 3;\n"
                + "    if (h2.querySelector && h2.querySelector('a.jsBibleLink, a[href^=\"jwpub://b/\"]')) return currentSection;\n"
                + "    if (currentSection < 3) return currentSection + 1;\n"
                + "    return currentSection;\n"
                + "  }\n"
                + "\n"
                + "  function appendBadge(el, label) {\n"
                + "    el.appendChild(createBadge(label));\n"
                + "  }\n"
                + "\n"
                + "  function insertBadgeBeforePipe(h3, label) {\n"
                + "    var walker = document.createTreeWalker(h3, NodeFilter.SHOW_TEXT, null);\n"
                + "    var node;\n"
                + "    while ((node = walker.nextNode())) {\n"
                + "      var idx = node.nodeValue ? node.nodeValue.indexOf('|') : -1;\n"
                + "      if (idx !== -1) {\n"
                + "        var pipeNode = node.splitText(idx);\n"
                + "        var badge = createBadge(label);\n"
                + "        badge.style.marginInlineEnd = '6px';\n"
                + "        pipeNode.parentNode.insertBefore(badge, pipeNode);\n"
                + "        return true;\n"
                + "      }\n"
                + "    }\n"
                + "    appendBadge(h3, label);\n"
                + "    return false;\n"
                + "  }\n"
                + "\n"
                + "  function applyMeetingTimes(startMin, use24h, isEnabled) {\n"
                + "    window.__jwlMeetingCfg = { startMin: startMin, use24h: use24h, isEnabled: isEnabled };\n"
                + "    clearBadges();\n"
                + "    if (!isEnabled) return true;\n"
                + "\n"
                + "    var container = document.querySelector('article') || document.querySelector('#article') || document.body;\n"
                + "    if (!container) return false;\n"
                + "\n"
                + "    var nodes = container.querySelectorAll('h2, h3');\n"
                + "    if (!nodes || nodes.length < 4) return false;\n"
                + "\n"
                + "    // Verify this document actually looks like a CLM weekly schedule (has numbered parts + music).\n"
                + "    var numberedCount = 0;\n"
                + "    var musicCount = 0;\n"
                + "    for (var k = 0; k < nodes.length; k++) {\n"
                + "      if (nodes[k].tagName === 'H3') {\n"
                + "        if (isNumberedPart(nodes[k])) numberedCount++;\n"
                + "        if (isMusicHeading(nodes[k])) musicCount++;\n"
                + "      }\n"
                + "    }\n"
                + "    if (numberedCount < 3 || musicCount < 1) return false;\n"
                + "\n"
                + "    ensureStyle();\n"
                + "\n"
                + "    // First pass: identify the last numbered part inside Section 1 (Bible Reading).\n"
                + "    var secScan = 0;\n"
                + "    var lastTreasuresPart = null;\n"
                + "    for (var s = 0; s < nodes.length; s++) {\n"
                + "      var elScan = nodes[s];\n"
                + "      if (elScan.tagName === 'H2') {\n"
                + "        secScan = detectSection(elScan, secScan);\n"
                + "      } else if (elScan.tagName === 'H3' && secScan === 1 && isNumberedPart(elScan)) {\n"
                + "        lastTreasuresPart = elScan;\n"
                + "      }\n"
                + "    }\n"
                + "\n"
                + "    var currentTime = startMin;\n"
                + "    var section = 0;\n"
                + "    var sawOpeningSong = false;\n"
                + "    var sawOpeningComments = false;\n"
                + "    var startedTreasures = false;\n"
                + "\n"
                + "    for (var i = 0; i < nodes.length; i++) {\n"
                + "      var el = nodes[i];\n"
                + "      if (el.tagName === 'H2') {\n"
                + "        section = detectSection(el, section);\n"
                + "        continue;\n"
                + "      }\n"
                + "      if (el.tagName !== 'H3') continue;\n"
                + "\n"
                + "      // 1) Opening Song & Prayer (5 min) | Opening Comments (1 min) before Part 1\n"
                + "      if (!startedTreasures && !isNumberedPart(el)) {\n"
                + "        var openingHasPipe = (el.textContent || '').indexOf('|') !== -1;\n"
                + "        if (!sawOpeningSong && (isMusicHeading(el) || openingHasPipe)) {\n"
                + "          sawOpeningSong = true;\n"
                + "          if (openingHasPipe) {\n"
                + "            insertBadgeBeforePipe(el, formatMinutes(startMin, use24h));\n"
                + "            appendBadge(el, formatMinutes(startMin + SONG_DURATION, use24h));\n"
                + "            sawOpeningComments = true;\n"
                + "            currentTime = startMin + OPENING_TOTAL_DURATION;\n"
                + "          } else {\n"
                + "            appendBadge(el, formatMinutes(startMin, use24h));\n"
                + "            currentTime = startMin + SONG_DURATION;\n"
                + "          }\n"
                + "          continue;\n"
                + "        }\n"
                + "        if (sawOpeningSong && !sawOpeningComments) {\n"
                + "          sawOpeningComments = true;\n"
                + "          appendBadge(el, formatMinutes(startMin + SONG_DURATION, use24h));\n"
                + "          currentTime = startMin + OPENING_TOTAL_DURATION;\n"
                + "          continue;\n"
                + "        }\n"
                + "      }\n"
                + "\n"
                + "      // 2) Concluding Comments | Closing Song & Prayer (Section 3, non-numbered with duration or pipe)\n"
                + "      if (section === 3 && !isNumberedPart(el) && isMusicHeading(el)) {\n"
                + "        var hasPipe = (el.textContent || '').indexOf('|') !== -1;\n"
                + "        var conclMin = extractMinutes(el.textContent);\n"
                + "        if (hasPipe || conclMin !== null) {\n"
                + "          if (hasPipe) {\n"
                + "            insertBadgeBeforePipe(el, formatMinutes(currentTime, use24h));\n"
                + "            currentTime += (conclMin !== null ? conclMin : 3);\n"
                + "            appendBadge(el, formatMinutes(currentTime, use24h));\n"
                + "            currentTime += SONG_DURATION;\n"
                + "          } else {\n"
                + "            appendBadge(el, formatMinutes(currentTime, use24h));\n"
                + "            currentTime += (conclMin !== null ? conclMin : 3) + SONG_DURATION;\n"
                + "          }\n"
                + "        } else {\n"
                + "          // Middle song at the start of Living as Christians\n"
                + "          appendBadge(el, formatMinutes(currentTime, use24h));\n"
                + "          currentTime += SONG_DURATION;\n"
                + "        }\n"
                + "        continue;\n"
                + "      }\n"
                + "\n"
                + "      // 3) Numbered meeting parts\n"
                + "      if (isNumberedPart(el)) {\n"
                + "        if (!startedTreasures) {\n"
                + "          startedTreasures = true;\n"
                + "          // Treasures always starts 6 min after meeting start (5 min opening song & prayer + 1 min opening comments)\n"
                + "          currentTime = startMin + OPENING_TOTAL_DURATION;\n"
                + "        }\n"
                + "        var partMin = findDurationForHeading(el);\n"
                + "        appendBadge(el, formatMinutes(currentTime, use24h));\n"
                + "        if (partMin !== null && partMin > 0) {\n"
                + "          currentTime += partMin;\n"
                + "          // Add 1 minute chairman counsel after Bible Reading and Apply Yourself student parts\n"
                + "          if (el === lastTreasuresPart && partMin <= 6) {\n"
                + "            currentTime += COUNSEL_DURATION;\n"
                + "          } else if (section === 2 && partMin <= 10) {\n"
                + "            currentTime += COUNSEL_DURATION;\n"
                + "          }\n"
                + "        }\n"
                + "      }\n"
                + "    }\n"
                + "    return true;\n"
                + "  }\n"
                + "\n"
                + "  window.__jwlClearMeetingTimes = function() {\n"
                + "    if (window.__jwlMeetingObserver) {\n"
                + "      try { window.__jwlMeetingObserver.disconnect(); } catch (e) {}\n"
                + "      window.__jwlMeetingObserver = null;\n"
                + "    }\n"
                + "    clearBadges();\n"
                + "  };\n"
                + "\n"
                + "  window.__jwlApplyMeetingTimes = applyMeetingTimes;\n"
                + "\n"
                + "  function scheduleApply() {\n"
                + "    var cfg = window.__jwlMeetingCfg;\n"
                + "    if (!cfg) return;\n"
                + "    if (window.__jwlMeetingApplying) return;\n"
                + "    window.__jwlMeetingApplying = true;\n"
                + "    try {\n"
                + "      applyMeetingTimes(cfg.startMin, cfg.use24h, cfg.isEnabled);\n"
                + "    } finally {\n"
                + "      window.__jwlMeetingApplying = false;\n"
                + "    }\n"
                + "  }\n"
                + "\n"
                + "  window.__jwlMeetingCfg = { startMin: " + startMinutes + ", use24h: " + is24Hour + ", isEnabled: " + enabled + " };\n"
                + "  scheduleApply();\n"
                + "  setTimeout(scheduleApply, 150);\n"
                + "  setTimeout(scheduleApply, 500);\n"
                + "\n"
                + "  if (window.__jwlMeetingObserver) {\n"
                + "    try { window.__jwlMeetingObserver.disconnect(); } catch (e) {}\n"
                + "  }\n"
                + "  if (typeof MutationObserver !== 'undefined' && document.body) {\n"
                + "    var debounceTimer = null;\n"
                + "    window.__jwlMeetingObserver = new MutationObserver(function(mutations) {\n"
                + "      if (window.__jwlMeetingApplying) return;\n"
                + "      for (var m = 0; m < mutations.length; m++) {\n"
                + "        var added = mutations[m].addedNodes;\n"
                + "        for (var a = 0; a < added.length; a++) {\n"
                + "          var n = added[a];\n"
                + "          if (n.nodeType === 1 && (!n.classList || !n.classList.contains(BADGE_CLASS))) {\n"
                + "            clearTimeout(debounceTimer);\n"
                + "            debounceTimer = setTimeout(scheduleApply, 80);\n"
                + "            return;\n"
                + "          }\n"
                + "        }\n"
                + "      }\n"
                + "    });\n"
                + "    window.__jwlMeetingObserver.observe(document.body, { childList: true, subtree: true });\n"
                + "  }\n"
                + "})();";
    }
}
