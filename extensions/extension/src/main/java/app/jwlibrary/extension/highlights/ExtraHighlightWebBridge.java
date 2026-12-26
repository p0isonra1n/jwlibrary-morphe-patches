package app.jwlibrary.extension.highlights;

import android.content.Context;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * JavascriptInterface bridge attached to JW Library's Primary and Study WebViews so
 * PrimaryPane.bundle.js / StudyPane.bundle.js can synchronously read custom extra highlight
 * colors on page load and receive instant live updates when the user taps a swatch.
 */
public final class ExtraHighlightWebBridge {

    private static final String TAG = "JwExtraHighlights";
    private static final String JS_INTERFACE_NAME = "MorpheHighlightBridge";

    private static final List<WeakReference<WebView>> ATTACHED_WEBVIEWS = new ArrayList<>();

    private final Context appContext;

    private ExtraHighlightWebBridge(Context context) {
        this.appContext = context.getApplicationContext();
        ExtraHighlightStore.init(this.appContext);
    }

    /**
     * Hook called from JW Library's base WebApp WebView constructor.
     */
    public static void attach(WebView webView) {
        if (webView == null) {
            return;
        }
        try {
            Context ctx = webView.getContext();
            ExtraHighlightStore.init(ctx);
            webView.addJavascriptInterface(new ExtraHighlightWebBridge(ctx), JS_INTERFACE_NAME);
            synchronized (ATTACHED_WEBVIEWS) {
                Iterator<WeakReference<WebView>> it = ATTACHED_WEBVIEWS.iterator();
                while (it.hasNext()) {
                    WebView existing = it.next().get();
                    if (existing == null || existing == webView) {
                        it.remove();
                    }
                }
                ATTACHED_WEBVIEWS.add(new WeakReference<>(webView));
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to attach ExtraHighlightWebBridge", t);
        }
    }

    @JavascriptInterface
    public String getAllColorsJson() {
        return ExtraHighlightStore.exportAllColorsJson(appContext);
    }

    public static void notifyColorChanged(String guid, int colorId) {
        if (guid == null || guid.isEmpty()) {
            return;
        }
        String escapedGuid = guid.replace("\\", "\\\\").replace("'", "\\'");
        String js = "window.__morpheApplyExtraColor&&window.__morpheApplyExtraColor('"
            + escapedGuid + "'," + colorId + ");";
        evaluateOnAllWebViews(js);
    }

    public static void notifyPendingColor(int colorId) {
        String js = "window.__morpheSetPendingColor&&window.__morpheSetPendingColor(" + colorId + ");";
        evaluateOnAllWebViews(js);
    }

    private static void evaluateOnAllWebViews(final String js) {
        List<WebView> targets = new ArrayList<>();
        synchronized (ATTACHED_WEBVIEWS) {
            Iterator<WeakReference<WebView>> it = ATTACHED_WEBVIEWS.iterator();
            while (it.hasNext()) {
                WebView wv = it.next().get();
                if (wv == null) {
                    it.remove();
                } else {
                    targets.add(wv);
                }
            }
        }
        for (final WebView webView : targets) {
            webView.post(new Runnable() {
                @Override
                public void run() {
                    try {
                        webView.evaluateJavascript(js, null);
                    } catch (Throwable t) {
                        Log.w(TAG, "evaluateJavascript failed", t);
                    }
                }
            });
        }
    }
}
