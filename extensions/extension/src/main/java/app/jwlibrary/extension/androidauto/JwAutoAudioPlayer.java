package app.jwlibrary.extension.androidauto;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Local and streaming audio player for tracks and playlists initiated from Android Auto.
 * Handles audio focus, becoming-noisy events, queue navigation, seeking,
 * HTTPS streaming with buffering updates, and JW Library playlist trim offsets.
 */
public final class JwAutoAudioPlayer implements
        MediaPlayer.OnPreparedListener,
        MediaPlayer.OnCompletionListener,
        MediaPlayer.OnErrorListener,
        MediaPlayer.OnInfoListener,
        AudioManager.OnAudioFocusChangeListener {

    private static final String TAG = "JwAutoAudioPlayer";
    private static final long FAST_FORWARD_MS = 15_000L;
    private static final long REWIND_MS = 5_000L;
    private static final long TRIM_POLL_INTERVAL_MS = 250L;

    public interface Listener {
        void onPlayerStateChanged(int playbackState, long positionMs, float speed, String errorMessage);
        void onPlayerTrackChanged(JwAutoTrack track, long durationMs, List<JwAutoTrack> queue, int currentIndex, String queueTitle);
    }

    private final Context appContext;
    private final AudioManager audioManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService prepareExecutor = Executors.newSingleThreadExecutor();
    private final Listener listener;

    private final AudioAttributes audioAttributes = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build();

    private final AudioFocusRequest focusRequest;

    private MediaPlayer mediaPlayer;
    private boolean prepared;
    private boolean playWhenPrepared;
    private boolean resumeOnFocusGain;
    private boolean noisyReceiverRegistered;
    private long pendingSeekPositionMs = -1L;
    private long loadGeneration = 0L;

    private List<JwAutoTrack> queue = new ArrayList<>();
    private int currentIndex = -1;
    private String queueTitle = "JW Library";
    private int currentState = PlaybackState.STATE_NONE;

    private final BroadcastReceiver becomingNoisyReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) {
                pause();
            }
        }
    };

    private final Runnable trimMonitorRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isPlayingInternal()) {
                return;
            }
            JwAutoTrack track = getCurrentTrack();
            if (track != null && track.endTrimMs > track.startTrimMs && mediaPlayer != null) {
                long pos = getCurrentPositionMs();
                if (pos >= track.endTrimMs) {
                    handleTrackFinished();
                    return;
                }
                mainHandler.postDelayed(this, TRIM_POLL_INTERVAL_MS);
            }
        }
    };

    public JwAutoAudioPlayer(Context context, Listener listener) {
        this.appContext = context.getApplicationContext();
        this.audioManager = (AudioManager) this.appContext.getSystemService(Context.AUDIO_SERVICE);
        this.listener = listener;
        this.focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(audioAttributes)
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener(this, mainHandler)
                .build();
    }

    public void playQueue(List<JwAutoTrack> tracks, int startIndex, String title, long initialSeekMs) {
        mainHandler.post(() -> {
            if (tracks == null || tracks.isEmpty()) {
                notifyState(PlaybackState.STATE_ERROR, 0L, 0f, "No playable audio tracks found");
                return;
            }
            this.queue = new ArrayList<>(tracks);
            this.queueTitle = (title != null && !title.trim().isEmpty()) ? title.trim() : "JW Library";
            this.currentIndex = Math.max(0, Math.min(startIndex, this.queue.size() - 1));
            loadAndPlayCurrent(initialSeekMs);
        });
    }

    public void play() {
        mainHandler.post(() -> {
            if (mediaPlayer != null && prepared) {
                if (!requestAudioFocus()) {
                    return;
                }
                registerNoisyReceiver();
                mediaPlayer.setVolume(1.0f, 1.0f);
                mediaPlayer.start();
                startTrimMonitorIfNeeded();
                notifyState(PlaybackState.STATE_PLAYING, getCurrentPositionMs(), 1.0f, null);
            } else if (currentIndex >= 0 && currentIndex < queue.size()) {
                loadAndPlayCurrent(-1L);
            }
        });
    }

    public void pause() {
        mainHandler.post(() -> {
            resumeOnFocusGain = false;
            mainHandler.removeCallbacks(trimMonitorRunnable);
            if (mediaPlayer != null && prepared && mediaPlayer.isPlaying()) {
                mediaPlayer.pause();
                long pos = getCurrentPositionMs();
                JwAutoRepository.updateLastPosition(appContext, pos);
                unregisterNoisyReceiver();
                notifyState(PlaybackState.STATE_PAUSED, pos, 0f, null);
            } else if (currentState == PlaybackState.STATE_BUFFERING) {
                playWhenPrepared = false;
                notifyState(PlaybackState.STATE_PAUSED, getCurrentPositionMs(), 0f, null);
            }
        });
    }

    public void stop() {
        mainHandler.post(() -> {
            resumeOnFocusGain = false;
            mainHandler.removeCallbacks(trimMonitorRunnable);
            if (mediaPlayer != null && prepared) {
                JwAutoRepository.updateLastPosition(appContext, getCurrentPositionMs());
            }
            releaseMediaPlayer();
            abandonAudioFocus();
            unregisterNoisyReceiver();
            notifyState(PlaybackState.STATE_STOPPED, 0L, 0f, null);
        });
    }

    public void skipToNext() {
        mainHandler.post(() -> {
            if (queue.isEmpty()) return;
            if (currentIndex + 1 < queue.size()) {
                currentIndex++;
            } else {
                currentIndex = 0;
            }
            loadAndPlayCurrent(-1L);
        });
    }

    public void skipToPrevious() {
        mainHandler.post(() -> {
            if (queue.isEmpty()) return;
            JwAutoTrack current = getCurrentTrack();
            long restartThreshold = (current != null ? current.startTrimMs : 0L) + 4_000L;
            if (mediaPlayer != null && prepared && getCurrentPositionMs() > restartThreshold) {
                seekTo(current != null ? current.startTrimMs : 0L);
                return;
            }
            if (currentIndex > 0) {
                currentIndex--;
            } else {
                currentIndex = queue.size() - 1;
            }
            loadAndPlayCurrent(-1L);
        });
    }

    public void skipToQueueIndex(int index) {
        mainHandler.post(() -> {
            if (index >= 0 && index < queue.size()) {
                currentIndex = index;
                loadAndPlayCurrent(-1L);
            }
        });
    }

    public void seekTo(long positionMs) {
        mainHandler.post(() -> {
            long target = Math.max(0L, positionMs);
            if (mediaPlayer != null && prepared) {
                int duration = mediaPlayer.getDuration();
                if (duration > 0 && target > duration) {
                    target = duration;
                }
                mediaPlayer.seekTo((int) target);
                JwAutoRepository.updateLastPosition(appContext, target);
                int state = mediaPlayer.isPlaying() ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
                notifyState(state, target, mediaPlayer.isPlaying() ? 1.0f : 0f, null);
            } else {
                pendingSeekPositionMs = target;
            }
        });
    }

    public void fastForward() {
        mainHandler.post(() -> {
            if (mediaPlayer != null && prepared) {
                seekTo(getCurrentPositionMs() + FAST_FORWARD_MS);
            }
        });
    }

    public void rewind() {
        mainHandler.post(() -> {
            if (mediaPlayer != null && prepared) {
                JwAutoTrack track = getCurrentTrack();
                long floor = track != null ? track.startTrimMs : 0L;
                seekTo(Math.max(floor, getCurrentPositionMs() - REWIND_MS));
            }
        });
    }

    public boolean isPlaying() {
        return currentState == PlaybackState.STATE_PLAYING;
    }

    public boolean isActive() {
        return currentState == PlaybackState.STATE_PLAYING
                || currentState == PlaybackState.STATE_PAUSED
                || currentState == PlaybackState.STATE_BUFFERING;
    }

    public JwAutoTrack getCurrentTrack() {
        if (currentIndex >= 0 && currentIndex < queue.size()) {
            return queue.get(currentIndex);
        }
        return null;
    }

    public long getCurrentPositionMs() {
        if (mediaPlayer != null && prepared) {
            try {
                return Math.max(0L, mediaPlayer.getCurrentPosition());
            } catch (Throwable ignored) {
            }
        }
        return 0L;
    }

    public void release() {
        mainHandler.post(() -> {
            loadGeneration++;
            mainHandler.removeCallbacksAndMessages(null);
            releaseMediaPlayer();
            abandonAudioFocus();
            unregisterNoisyReceiver();
            queue.clear();
            currentIndex = -1;
            currentState = PlaybackState.STATE_NONE;
            prepareExecutor.shutdownNow();
        });
    }

    private void loadAndPlayCurrent(long explicitSeekMs) {
        JwAutoTrack track = getCurrentTrack();
        if (track == null || !track.isPlayable()) {
            notifyState(PlaybackState.STATE_ERROR, 0L, 0f, "Audio stream is unavailable");
            return;
        }
        if (!requestAudioFocus()) {
            notifyState(PlaybackState.STATE_PAUSED, 0L, 0f, null);
            return;
        }

        mainHandler.removeCallbacks(trimMonitorRunnable);
        releaseMediaPlayer();

        prepared = false;
        playWhenPrepared = true;
        pendingSeekPositionMs = explicitSeekMs >= 0L ? explicitSeekMs : track.startTrimMs;
        final long gen = ++loadGeneration;

        notifyTrackChanged(track, track.durationMs);
        notifyState(PlaybackState.STATE_BUFFERING, Math.max(0L, pendingSeekPositionMs), 0f, null);

        if (track.isRemoteStream()) {
            prepareExecutor.execute(() -> {
                if (gen != loadGeneration) return;
                MediaPlayer mp = null;
                try {
                    mp = new MediaPlayer();
                    mp.setWakeMode(appContext, PowerManager.PARTIAL_WAKE_LOCK);
                    mp.setAudioAttributes(audioAttributes);
                    mp.setDataSource(track.filePath);
                    final MediaPlayer readyMp = mp;
                    mainHandler.post(() -> {
                        if (gen != loadGeneration) {
                            try {
                                readyMp.release();
                            } catch (Throwable ignored) {
                            }
                            return;
                        }
                        readyMp.setOnPreparedListener(this);
                        readyMp.setOnCompletionListener(this);
                        readyMp.setOnErrorListener(this);
                        readyMp.setOnInfoListener(this);
                        this.mediaPlayer = readyMp;
                        readyMp.prepareAsync();
                    });
                } catch (Throwable t) {
                    Log.e(TAG, "Failed to prepare stream: " + track.filePath, t);
                    if (mp != null) {
                        try {
                            mp.release();
                        } catch (Throwable ignored) {
                        }
                    }
                    mainHandler.post(() -> {
                        if (gen != loadGeneration) return;
                        releaseMediaPlayer();
                        notifyState(PlaybackState.STATE_ERROR, 0L, 0f, "Unable to stream " + track.title);
                    });
                }
            });
            return;
        }

        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setWakeMode(appContext, PowerManager.PARTIAL_WAKE_LOCK);
            mp.setAudioAttributes(audioAttributes);
            mp.setDataSource(track.filePath);
            mp.setOnPreparedListener(this);
            mp.setOnCompletionListener(this);
            mp.setOnErrorListener(this);
            mp.setOnInfoListener(this);
            this.mediaPlayer = mp;
            mp.prepareAsync();
        } catch (Throwable t) {
            Log.e(TAG, "Failed to prepare track: " + track.filePath, t);
            releaseMediaPlayer();
            notifyState(PlaybackState.STATE_ERROR, 0L, 0f, "Unable to play " + track.title);
        }
    }

    @Override
    public boolean onInfo(MediaPlayer mp, int what, int extra) {
        if (mp != this.mediaPlayer) return false;
        if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) {
            notifyState(PlaybackState.STATE_BUFFERING, getCurrentPositionMs(), 0f, null);
        } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END && prepared) {
            int state = isPlayingInternal() ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
            notifyState(state, getCurrentPositionMs(), state == PlaybackState.STATE_PLAYING ? 1.0f : 0f, null);
        }
        return false;
    }

    @Override
    public void onPrepared(MediaPlayer mp) {
        if (mp != this.mediaPlayer) {
            mp.release();
            return;
        }
        prepared = true;
        JwAutoTrack track = getCurrentTrack();
        long duration = mp.getDuration() > 0 ? mp.getDuration() : (track != null ? track.durationMs : 0L);

        long startPos = pendingSeekPositionMs;
        pendingSeekPositionMs = -1L;
        if (startPos > 0L && (duration <= 0L || startPos < duration - 1000L)) {
            mp.seekTo((int) startPos);
        } else {
            startPos = 0L;
        }

        if (track != null) {
            JwAutoRepository.recordRecentTrack(appContext, track, startPos);
            notifyTrackChanged(track, duration);
        }

        if (playWhenPrepared) {
            registerNoisyReceiver();
            mp.setVolume(1.0f, 1.0f);
            mp.start();
            startTrimMonitorIfNeeded();
            notifyState(PlaybackState.STATE_PLAYING, getCurrentPositionMs(), 1.0f, null);
        } else {
            notifyState(PlaybackState.STATE_PAUSED, getCurrentPositionMs(), 0f, null);
        }
    }

    @Override
    public void onCompletion(MediaPlayer mp) {
        if (mp != this.mediaPlayer) return;
        handleTrackFinished();
    }

    @Override
    public boolean onError(MediaPlayer mp, int what, int extra) {
        Log.e(TAG, "MediaPlayer error what=" + what + " extra=" + extra);
        if (mp == this.mediaPlayer) {
            releaseMediaPlayer();
            unregisterNoisyReceiver();
            notifyState(PlaybackState.STATE_ERROR, 0L, 0f, "Playback error (" + what + ")");
        }
        return true;
    }

    @Override
    public void onAudioFocusChange(int focusChange) {
        switch (focusChange) {
            case AudioManager.AUDIOFOCUS_LOSS:
                resumeOnFocusGain = false;
                pause();
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                if (isPlayingInternal()) {
                    resumeOnFocusGain = true;
                    pauseInternalForTransientLoss();
                }
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                if (mediaPlayer != null && prepared) {
                    mediaPlayer.setVolume(0.25f, 0.25f);
                }
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                if (mediaPlayer != null && prepared) {
                    mediaPlayer.setVolume(1.0f, 1.0f);
                }
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false;
                    play();
                }
                break;
            default:
                break;
        }
    }

    private void pauseInternalForTransientLoss() {
        mainHandler.removeCallbacks(trimMonitorRunnable);
        if (mediaPlayer != null && prepared && mediaPlayer.isPlaying()) {
            mediaPlayer.pause();
            notifyState(PlaybackState.STATE_PAUSED, getCurrentPositionMs(), 0f, null);
        }
    }

    private void handleTrackFinished() {
        mainHandler.removeCallbacks(trimMonitorRunnable);
        if (currentIndex + 1 < queue.size()) {
            currentIndex++;
            loadAndPlayCurrent(-1L);
        } else {
            JwAutoRepository.updateLastPosition(appContext, 0L);
            unregisterNoisyReceiver();
            abandonAudioFocus();
            notifyState(PlaybackState.STATE_PAUSED, 0L, 0f, null);
        }
    }

    private void startTrimMonitorIfNeeded() {
        mainHandler.removeCallbacks(trimMonitorRunnable);
        JwAutoTrack track = getCurrentTrack();
        if (track != null && track.endTrimMs > track.startTrimMs) {
            mainHandler.postDelayed(trimMonitorRunnable, TRIM_POLL_INTERVAL_MS);
        }
    }

    private boolean isPlayingInternal() {
        try {
            return mediaPlayer != null && prepared && mediaPlayer.isPlaying();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean requestAudioFocus() {
        if (audioManager == null) return true;
        int res = audioManager.requestAudioFocus(focusRequest);
        return res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private void abandonAudioFocus() {
        if (audioManager != null) {
            try {
                audioManager.abandonAudioFocusRequest(focusRequest);
            } catch (Throwable ignored) {
            }
        }
    }

    private void registerNoisyReceiver() {
        if (!noisyReceiverRegistered) {
            try {
                appContext.registerReceiver(becomingNoisyReceiver, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
                noisyReceiverRegistered = true;
            } catch (Throwable ignored) {
            }
        }
    }

    private void unregisterNoisyReceiver() {
        if (noisyReceiverRegistered) {
            try {
                appContext.unregisterReceiver(becomingNoisyReceiver);
            } catch (Throwable ignored) {
            }
            noisyReceiverRegistered = false;
        }
    }

    private void releaseMediaPlayer() {
        prepared = false;
        if (mediaPlayer != null) {
            try {
                mediaPlayer.reset();
            } catch (Throwable ignored) {
            }
            try {
                mediaPlayer.release();
            } catch (Throwable ignored) {
            }
            mediaPlayer = null;
        }
    }

    private void notifyState(int state, long positionMs, float speed, String errorMessage) {
        currentState = state;
        if (listener != null) {
            listener.onPlayerStateChanged(state, positionMs, speed, errorMessage);
        }
    }

    private void notifyTrackChanged(JwAutoTrack track, long durationMs) {
        if (listener != null) {
            listener.onPlayerTrackChanged(track, durationMs, Collections.unmodifiableList(queue), currentIndex, queueTitle);
        }
    }
}
