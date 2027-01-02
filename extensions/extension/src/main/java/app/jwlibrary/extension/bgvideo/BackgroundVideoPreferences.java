package app.jwlibrary.extension.bgvideo;

import android.content.Context;
import android.content.SharedPreferences;
import android.webkit.WebView;

/**
 * Controls background audio playback for videos when JW Library is backgrounded
 * or the screen is locked.
 */
public final class BackgroundVideoPreferences {

    private static final String PREFS_NAME = "jwlibrary_morphe_bgvideo";
    private static final String KEY_ENABLED = "bg_video_audio_enabled";

    private BackgroundVideoPreferences() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(KEY_ENABLED, true);
    }

    public static void setEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    /**
     * Called from MainActivity.onPause() on JW Library 26.12.1+ to keep RustWebView
     * running when background video audio is enabled.
     */
    @SuppressWarnings("unused")
    public static void onActivityPause(Context context, WebView webView) {
        if (context == null || webView == null) {
            return;
        }
        if (isEnabled(context)) {
            webView.post(() -> {
                try {
                    webView.onResume();
                } catch (Throwable ignored) {
                }
            });
        }
    }
}
