package app.jwlibrary.extension.androidauto;

import android.content.Context;
import android.media.session.MediaSession;
import android.util.Log;

import java.lang.ref.WeakReference;

/**
 * Static bridge invoked by bytecode injected into JW Library's native AudioService.
 * Keeps Android Auto's persistent MediaBrowserService synchronized with audio started
 * from the JW Library phone UI.
 */
public final class JwAutoSessionBridge {

    private static final String TAG = "JwAutoSessionBridge";

    public interface AppSessionListener {
        void onAppMediaSessionReady(MediaSession.Token token);
        void onAppMediaSessionReleased(boolean stopping);
    }

    private static final Object LOCK = new Object();
    private static MediaSession.Token currentAppToken;
    private static WeakReference<AppSessionListener> listenerRef = new WeakReference<>(null);

    private JwAutoSessionBridge() {
    }

    /**
     * Called from injected bytecode in org.jw.jwlibrary.mobile.media.AudioService
     * after its MediaSessionCompat is connected to ExoPlayer.
     */
    @SuppressWarnings("unused")
    public static void onAppSessionReady(Context context, Object platformToken) {
        if (!(platformToken instanceof MediaSession.Token)) {
            return;
        }
        MediaSession.Token token = (MediaSession.Token) platformToken;
        AppSessionListener listener;
        synchronized (LOCK) {
            currentAppToken = token;
            listener = listenerRef.get();
        }
        if (listener != null) {
            try {
                listener.onAppMediaSessionReady(token);
            } catch (Throwable t) {
                Log.w(TAG, "Error notifying Android Auto service of app session", t);
            }
        }
    }

    /**
     * Called from injected bytecode in org.jw.jwlibrary.mobile.media.AudioService
     * when it tears down its MediaSessionCompat.
     */
    @SuppressWarnings("unused")
    public static void onAppSessionReleased(boolean stopping) {
        AppSessionListener listener;
        synchronized (LOCK) {
            currentAppToken = null;
            listener = listenerRef.get();
        }
        if (listener != null) {
            try {
                listener.onAppMediaSessionReleased(stopping);
            } catch (Throwable t) {
                Log.w(TAG, "Error notifying Android Auto service of session release", t);
            }
        }
    }

    public static void registerListener(AppSessionListener listener) {
        MediaSession.Token existing;
        synchronized (LOCK) {
            listenerRef = new WeakReference<>(listener);
            existing = currentAppToken;
        }
        if (listener != null && existing != null) {
            listener.onAppMediaSessionReady(existing);
        }
    }

    public static void unregisterListener(AppSessionListener listener) {
        synchronized (LOCK) {
            if (listenerRef.get() == listener) {
                listenerRef = new WeakReference<>(null);
            }
        }
    }

    public static MediaSession.Token getCurrentAppToken() {
        synchronized (LOCK) {
            return currentAppToken;
        }
    }
}
