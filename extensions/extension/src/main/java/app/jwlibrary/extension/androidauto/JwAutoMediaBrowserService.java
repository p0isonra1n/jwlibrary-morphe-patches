package app.jwlibrary.extension.androidauto;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.media.MediaBrowserService;
import android.util.Log;
import android.view.KeyEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Android Auto MediaBrowserService for JW Library.
 *
 * Exposes JW Library user playlists, downloaded audio publications, music, recent tracks,
 * and voice search directly on the Android Auto car display, while staying seamlessly
 * synchronized with audio started from the JW Library phone UI via JwAutoSessionBridge.
 */
public final class JwAutoMediaBrowserService extends MediaBrowserService implements
        JwAutoSessionBridge.AppSessionListener,
        JwAutoAudioPlayer.Listener {

    private static final String TAG = "JwAutoMediaBrowser";

    private static final String ROOT_ID = "jw_auto_root";
    private static final String ROOT_RECENT_RESUME = "jw_auto_recent_resume";
    private static final String TAB_PLAYLISTS = "tab_playlists";
    private static final String TAB_LIBRARY = "tab_library";
    private static final String TAB_MUSIC = "tab_music";
    private static final String TAB_RECENT = "tab_recent";
    private static final String FOLDER_ALL_AUDIO = "folder_all_audio";
    private static final String FOLDER_DOWNLOADED_COLLECTIONS = "folder_downloaded_collections";
    private static final String FOLDER_LATEST_ONLINE = "folder_latest_online";
    private static final String FOLDER_BIBLE = "folder_bible";
    private static final String FOLDER_BIBLE_HEBREW = "folder_bible_hebrew";
    private static final String FOLDER_BIBLE_GREEK = "folder_bible_greek";
    private static final String FOLDER_VIDEOS = "folder_videos";
    private static final String FOLDER_DOWNLOADED_VIDEOS = "folder_downloaded_videos";

    private static final String PREFIX_PLAYLIST = "playlist:";
    private static final String PREFIX_PLAY_PLAYLIST = "play_playlist:";
    private static final String PREFIX_SHUFFLE_PLAYLIST = "shuffle_playlist:";
    private static final String PREFIX_COLLECTION = "collection:";
    private static final String PREFIX_SHUFFLE_COLLECTION = "shuffle_collection:";
    private static final String PREFIX_ONLINE_CATEGORY = "online_cat:";
    private static final String PREFIX_PLAY_ONLINE_CATEGORY = "play_online_cat:";
    private static final String PREFIX_SHUFFLE_ONLINE_CATEGORY = "shuffle_online_cat:";
    private static final String PREFIX_BIBLE_BOOK = "bible_book:";
    private static final String PREFIX_PLAY_BIBLE_BOOK = "play_bible_book:";
    private static final String ACTION_SHUFFLE_MUSIC = "action_shuffle_music";
    private static final String ACTION_SHUFFLE_ALL = "action_shuffle_all";
    private static final String ACTION_PLAY_ALL = "action_play_all";
    private static final String ACTION_PLAY_ALL_VIDEOS = "action_play_all_videos";
    private static final String ACTION_SHUFFLE_ALL_VIDEOS = "action_shuffle_all_videos";
    private static final String EMPTY_PLACEHOLDER = "jw_auto_empty";

    // Android Auto content style extras (standard Car Media constants)
    private static final String CONTENT_STYLE_SUPPORTED = "android.media.browse.CONTENT_STYLE_SUPPORTED";
    private static final String CONTENT_STYLE_BROWSABLE_HINT = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT";
    private static final String CONTENT_STYLE_PLAYABLE_HINT = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT";
    private static final int CONTENT_STYLE_LIST_ITEM_HINT_VALUE = 1;

    private static final String NOTIFICATION_CHANNEL_ID = "JwlAndroidAutoPlayback";
    private static final int NOTIFICATION_ID = 40711;
    private static final String ACTION_MEDIA_CONTROL = "app.jwlibrary.extension.androidauto.MEDIA_CONTROL";
    private static final String EXTRA_KEY_CODE = "key_code";

    private static final long SUPPORTED_ACTIONS =
            PlaybackState.ACTION_PLAY
                    | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_PLAY_PAUSE
                    | PlaybackState.ACTION_STOP
                    | PlaybackState.ACTION_SKIP_TO_NEXT
                    | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                    | PlaybackState.ACTION_SEEK_TO
                    | PlaybackState.ACTION_FAST_FORWARD
                    | PlaybackState.ACTION_REWIND
                    | PlaybackState.ACTION_PLAY_FROM_MEDIA_ID
                    | PlaybackState.ACTION_PLAY_FROM_SEARCH
                    | PlaybackState.ACTION_SKIP_TO_QUEUE_ITEM;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ExecutorService ioExecutor;

    private MediaSession mediaSession;
    private JwAutoAudioPlayer localPlayer;

    // Mirroring state for JW Library's native AudioService
    private MediaController mirroredAppController;
    private boolean mirroringNativeApp;
    private boolean isInForeground;
    private MediaMetadata currentLocalMetadata;
    private int currentLocalState = PlaybackState.STATE_NONE;

    private final MediaController.Callback appControllerCallback = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            if (!mirroringNativeApp || state == null) return;
            mediaSession.setPlaybackState(enhanceStateActions(state));
        }

        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            if (!mirroringNativeApp || metadata == null) return;
            mediaSession.setMetadata(metadata);
        }

        @Override
        public void onQueueChanged(List<MediaSession.QueueItem> queue) {
            if (!mirroringNativeApp) return;
            mediaSession.setQueue(queue);
        }

        @Override
        public void onQueueTitleChanged(CharSequence title) {
            if (!mirroringNativeApp) return;
            mediaSession.setQueueTitle(title);
        }

        @Override
        public void onSessionDestroyed() {
            detachMirroredController(true);
        }
    };

    private final MediaSession.Callback sessionCallback = new MediaSession.Callback() {
        @Override
        public void onPlay() {
            if (mirroringNativeApp && mirroredAppController != null) {
                mirroredAppController.getTransportControls().play();
                return;
            }
            if (localPlayer.isActive() || localPlayer.getCurrentTrack() != null) {
                localPlayer.play();
                return;
            }
            // Cold-start Play: resume last played track (local or streamed), or play available audio
            ioExecutor.execute(() -> {
                String lastId = JwAutoRepository.getLastPlayedMediaId(JwAutoMediaBrowserService.this);
                long lastPos = JwAutoRepository.getLastPlayedPositionMs(JwAutoMediaBrowserService.this);
                JwAutoTrack lastTrack = JwAutoRepository.findTrackByMediaId(JwAutoMediaBrowserService.this, lastId);
                if (lastTrack != null && lastTrack.isPlayable()) {
                    List<JwAutoTrack> queue = resolveContextQueueForTrack(lastTrack);
                    int idx = indexOfTrack(queue, lastTrack.mediaId);
                    localPlayer.playQueue(queue, Math.max(0, idx), lastTrack.album, lastPos);
                    return;
                }
                List<JwAutoTrack> all = JwAutoRepository.loadAllDownloadedAudio(JwAutoMediaBrowserService.this);
                if (!all.isEmpty()) {
                    localPlayer.playQueue(all, 0, "JW Library", 0L);
                    return;
                }
                List<JwAutoTrack> online = JwAutoOnlineCatalog.searchOnlineTracks(JwAutoMediaBrowserService.this, "");
                if (!online.isEmpty()) {
                    localPlayer.playQueue(online, 0, "JW Library", 0L);
                } else {
                    publishError("No audio found in JW Library");
                }
            });
        }

        @Override
        public void onPause() {
            if (mirroringNativeApp && mirroredAppController != null) {
                mirroredAppController.getTransportControls().pause();
                return;
            }
            localPlayer.pause();
        }

        @Override
        public void onStop() {
            if (mirroringNativeApp && mirroredAppController != null) {
                mirroredAppController.getTransportControls().stop();
                return;
            }
            localPlayer.stop();
        }

        @Override
        public void onSkipToNext() {
            if (mirroringNativeApp && mirroredAppController != null) {
                mirroredAppController.getTransportControls().skipToNext();
                return;
            }
            localPlayer.skipToNext();
        }

        @Override
        public void onSkipToPrevious() {
            if (mirroringNativeApp && mirroredAppController != null) {
                mirroredAppController.getTransportControls().skipToPrevious();
                return;
            }
            localPlayer.skipToPrevious();
        }

        @Override
        public void onSeekTo(long pos) {
            if (mirroringNativeApp && mirroredAppController != null) {
                mirroredAppController.getTransportControls().seekTo(pos);
                return;
            }
            localPlayer.seekTo(pos);
        }

        @Override
        public void onFastForward() {
            if (mirroringNativeApp && mirroredAppController != null) {
                mirroredAppController.getTransportControls().fastForward();
                return;
            }
            localPlayer.fastForward();
        }

        @Override
        public void onRewind() {
            if (mirroringNativeApp && mirroredAppController != null) {
                mirroredAppController.getTransportControls().rewind();
                return;
            }
            localPlayer.rewind();
        }

        @Override
        public void onSkipToQueueItem(long id) {
            if (mirroringNativeApp && mirroredAppController != null) {
                mirroredAppController.getTransportControls().skipToQueueItem(id);
                return;
            }
            localPlayer.skipToQueueIndex((int) id);
        }

        @Override
        public void onPlayFromMediaId(String mediaId, Bundle extras) {
            if (mediaId == null || mediaId.isEmpty() || EMPTY_PLACEHOLDER.equals(mediaId)) {
                return;
            }
            switchToLocalPlayback();
            ioExecutor.execute(() -> handlePlayFromMediaId(mediaId));
        }

        @Override
        public void onPlayFromSearch(String query, Bundle extras) {
            switchToLocalPlayback();
            ioExecutor.execute(() -> {
                List<JwAutoTrack> matches = JwAutoRepository.searchTracks(JwAutoMediaBrowserService.this, query);
                if (!matches.isEmpty()) {
                    String title = (query == null || query.trim().isEmpty()) ? "JW Library" : query.trim();
                    localPlayer.playQueue(matches, 0, title, 0L);
                } else {
                    publishError("No audio found for \"" + (query != null ? query : "") + "\"");
                }
            });
        }
    };

    // -------------------------------------------------------------------------
    // Lifecycle
    // -------------------------------------------------------------------------

    @Override
    public void onCreate() {
        super.onCreate();
        ioExecutor = Executors.newSingleThreadExecutor();
        localPlayer = new JwAutoAudioPlayer(this, this);

        mediaSession = new MediaSession(this, "JwLibraryAndroidAuto");
        mediaSession.setFlags(
                MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS
        );
        mediaSession.setCallback(sessionCallback);
        mediaSession.setPlaybackState(new PlaybackState.Builder()
                .setActions(SUPPORTED_ACTIONS)
                .setState(PlaybackState.STATE_NONE, 0L, 0f, SystemClock.elapsedRealtime())
                .build());
        mediaSession.setActive(true);
        setSessionToken(mediaSession.getSessionToken());

        ensureNotificationChannel();
        JwAutoSessionBridge.registerListener(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            if (Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction())) {
                KeyEvent event = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                if (event != null && mediaSession != null) {
                    mediaSession.getController().dispatchMediaButtonEvent(event);
                }
            } else if (ACTION_MEDIA_CONTROL.equals(intent.getAction())) {
                int keyCode = intent.getIntExtra(EXTRA_KEY_CODE, -1);
                handleNotificationAction(keyCode);
            }
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        JwAutoSessionBridge.unregisterListener(this);
        detachMirroredController(false);
        stopForegroundNotification(true);
        if (localPlayer != null) {
            localPlayer.release();
        }
        if (mediaSession != null) {
            mediaSession.setActive(false);
            mediaSession.release();
        }
        if (ioExecutor != null) {
            ioExecutor.shutdownNow();
        }
        super.onDestroy();
    }

    // -------------------------------------------------------------------------
    // MediaBrowserService Browsing & Search
    // -------------------------------------------------------------------------

    @Override
    public BrowserRoot onGetRoot(String clientPackageName, int clientUid, Bundle rootHints) {
        Bundle extras = new Bundle();
        extras.putBoolean(CONTENT_STYLE_SUPPORTED, true);
        extras.putInt(CONTENT_STYLE_BROWSABLE_HINT, CONTENT_STYLE_LIST_ITEM_HINT_VALUE);
        extras.putInt(CONTENT_STYLE_PLAYABLE_HINT, CONTENT_STYLE_LIST_ITEM_HINT_VALUE);

        if (rootHints != null && rootHints.getBoolean(BrowserRoot.EXTRA_RECENT, false)) {
            return new BrowserRoot(ROOT_RECENT_RESUME, extras);
        }
        return new BrowserRoot(ROOT_ID, extras);
    }

    @Override
    public void onLoadChildren(String parentId, Result<List<MediaBrowser.MediaItem>> result) {
        result.detach();
        ioExecutor.execute(() -> {
            try {
                List<MediaBrowser.MediaItem> items = buildChildrenFor(parentId);
                result.sendResult(items);
            } catch (Throwable t) {
                Log.e(TAG, "Error loading children for parentId=" + parentId, t);
                result.sendResult(Collections.emptyList());
            }
        });
    }

    private List<MediaBrowser.MediaItem> buildChildrenFor(String parentId) {
        if (ROOT_ID.equals(parentId)) {
            List<MediaBrowser.MediaItem> tabs = new ArrayList<>(4);
            tabs.add(createBrowsableItem(TAB_PLAYLISTS, "Playlists", "Your JW Library playlists"));
            tabs.add(createBrowsableItem(TAB_LIBRARY, "Library", "Bible, videos (audio) & publications"));
            tabs.add(createBrowsableItem(TAB_MUSIC, "Music", "Kingdom songs & original music"));
            tabs.add(createBrowsableItem(TAB_RECENT, "Recent", "Recently played & latest releases"));
            return tabs;
        }

        if (ROOT_RECENT_RESUME.equals(parentId)) {
            List<JwAutoTrack> recents = JwAutoRepository.loadRecentTracks(this);
            if (!recents.isEmpty()) {
                return Collections.singletonList(createPlayableItem(recents.get(0)));
            }
            List<JwAutoTrack> all = JwAutoRepository.loadAllDownloadedAudio(this);
            if (!all.isEmpty()) {
                return Collections.singletonList(createPlayableItem(all.get(0)));
            }
            return Collections.emptyList();
        }

        if (TAB_PLAYLISTS.equals(parentId)) {
            List<JwAutoRepository.PlaylistSummary> playlists = JwAutoRepository.loadPlaylists(this);
            if (playlists.isEmpty()) {
                return Collections.singletonList(createInfoItem(
                        "No playlists with downloaded audio",
                        "Create a playlist with downloaded audio in JW Library"
                ));
            }
            List<MediaBrowser.MediaItem> items = new ArrayList<>(playlists.size());
            for (JwAutoRepository.PlaylistSummary p : playlists) {
                String countText = p.playableCount == 1 ? "1 item" : (p.playableCount + " items");
                items.add(createBrowsableItem(PREFIX_PLAYLIST + p.tagId, p.name, countText));
            }
            return items;
        }

        if (parentId.startsWith(PREFIX_PLAYLIST)) {
            long tagId = parseLongSafe(parentId.substring(PREFIX_PLAYLIST.length()), -1L);
            if (tagId < 0L) return Collections.emptyList();
            List<JwAutoTrack> tracks = JwAutoRepository.loadPlaylistTracks(this, tagId);
            if (tracks.isEmpty()) {
                return Collections.singletonList(createInfoItem(
                        "No downloaded items in playlist",
                        "Download items in JW Library for car playback"
                ));
            }
            List<MediaBrowser.MediaItem> items = new ArrayList<>(tracks.size() + 2);
            if (tracks.size() > 1) {
                items.add(createPlayableActionItem(PREFIX_PLAY_PLAYLIST + tagId, "Play All", tracks.size() + " items"));
                items.add(createPlayableActionItem(PREFIX_SHUFFLE_PLAYLIST + tagId, "Shuffle", "Play in random order"));
            }
            for (JwAutoTrack track : tracks) {
                items.add(createPlayableItem(track));
            }
            return items;
        }

        if (TAB_LIBRARY.equals(parentId)) {
            List<MediaBrowser.MediaItem> items = new ArrayList<>();
            items.add(createBrowsableItem(FOLDER_BIBLE, "Bible (Audio)", "66 books • Stream or offline"));
            items.add(createBrowsableItem(FOLDER_VIDEOS, "Videos (Audio Only)", "JW Broadcasting, Morning Worship & downloaded videos"));

            List<JwAutoRepository.AudioCollection> downloaded = JwAutoRepository.loadAudioCollections(this);
            JwAutoOnlineCatalog.OnlineCategory audioRoot =
                    JwAutoOnlineCatalog.fetchCategory(this, JwAutoOnlineCatalog.ROOT_AUDIO_KEY);

            if (audioRoot != null && (!audioRoot.subcategories.isEmpty() || !audioRoot.tracks.isEmpty())) {
                if (!downloaded.isEmpty()) {
                    String countText = downloaded.size() == 1 ? "1 downloaded collection" : (downloaded.size() + " downloaded collections");
                    items.add(createBrowsableItem(FOLDER_DOWNLOADED_COLLECTIONS, "Downloaded", countText));
                }
                for (JwAutoOnlineCatalog.OnlineCategory sub : audioRoot.subcategories) {
                    items.add(createBrowsableItem(PREFIX_ONLINE_CATEGORY + sub.key, sub.name, describeOnlineCategory(sub)));
                }
                for (JwAutoTrack track : audioRoot.tracks) {
                    items.add(createPlayableItem(track));
                }
                return items;
            }

            // Offline fallback: show locally downloaded audio collections directly alongside Bible & Videos
            for (JwAutoRepository.AudioCollection c : downloaded) {
                String countText = c.tracks.size() == 1 ? "1 track" : (c.tracks.size() + " tracks");
                items.add(createBrowsableItem(PREFIX_COLLECTION + c.id, c.title, countText));
            }
            return items;
        }

        if (FOLDER_VIDEOS.equals(parentId)) {
            List<MediaBrowser.MediaItem> items = new ArrayList<>();
            List<JwAutoTrack> downloadedVideos = JwAutoRepository.loadAllDownloadedVideos(this);
            JwAutoOnlineCatalog.OnlineCategory videoRoot =
                    JwAutoOnlineCatalog.fetchCategory(this, JwAutoOnlineCatalog.ROOT_VIDEO_KEY);

            if (videoRoot != null && (!videoRoot.subcategories.isEmpty() || !videoRoot.tracks.isEmpty())) {
                if (!downloadedVideos.isEmpty()) {
                    String countText = downloadedVideos.size() == 1
                            ? "1 downloaded video"
                            : (downloadedVideos.size() + " downloaded videos");
                    items.add(createBrowsableItem(FOLDER_DOWNLOADED_VIDEOS, "Downloaded Videos", countText));
                }
                for (JwAutoOnlineCatalog.OnlineCategory sub : videoRoot.subcategories) {
                    items.add(createBrowsableItem(PREFIX_ONLINE_CATEGORY + sub.key, sub.name, describeOnlineCategory(sub)));
                }
                for (JwAutoTrack track : videoRoot.tracks) {
                    items.add(createPlayableItem(track));
                }
                return items;
            }

            // Offline fallback: show locally downloaded videos directly
            if (!downloadedVideos.isEmpty()) {
                if (downloadedVideos.size() > 1) {
                    items.add(createPlayableActionItem(ACTION_PLAY_ALL_VIDEOS, "Play All Downloaded Videos", downloadedVideos.size() + " videos"));
                    items.add(createPlayableActionItem(ACTION_SHUFFLE_ALL_VIDEOS, "Shuffle Downloaded Videos", downloadedVideos.size() + " videos"));
                }
                for (JwAutoTrack track : downloadedVideos) {
                    items.add(createPlayableItem(track));
                }
                return items;
            }

            return Collections.singletonList(createInfoItem(
                    "No videos available",
                    "Connect to the internet or download videos in JW Library"
            ));
        }

        if (FOLDER_DOWNLOADED_VIDEOS.equals(parentId)) {
            List<JwAutoTrack> downloadedVideos = JwAutoRepository.loadAllDownloadedVideos(this);
            if (downloadedVideos.isEmpty()) {
                return Collections.singletonList(createInfoItem(
                        "No downloaded videos",
                        "Download videos in JW Library for offline audio playback"
                ));
            }
            List<MediaBrowser.MediaItem> items = new ArrayList<>(downloadedVideos.size() + 2);
            if (downloadedVideos.size() > 1) {
                items.add(createPlayableActionItem(ACTION_PLAY_ALL_VIDEOS, "Play All", downloadedVideos.size() + " videos"));
                items.add(createPlayableActionItem(ACTION_SHUFFLE_ALL_VIDEOS, "Shuffle", downloadedVideos.size() + " videos"));
            }
            for (JwAutoTrack track : downloadedVideos) {
                items.add(createPlayableItem(track));
            }
            return items;
        }

        if (FOLDER_BIBLE.equals(parentId)) {
            List<MediaBrowser.MediaItem> items = new ArrayList<>(2);
            items.add(createBrowsableItem(FOLDER_BIBLE_HEBREW, "Hebrew-Aramaic Scriptures", "Genesis – Malachi (39 books)"));
            items.add(createBrowsableItem(FOLDER_BIBLE_GREEK, "Christian Greek Scriptures", "Matthew – Revelation (27 books)"));
            return items;
        }

        if (FOLDER_BIBLE_HEBREW.equals(parentId) || FOLDER_BIBLE_GREEK.equals(parentId)) {
            int start = FOLDER_BIBLE_HEBREW.equals(parentId) ? 1 : 40;
            int end = FOLDER_BIBLE_HEBREW.equals(parentId) ? 39 : 66;
            List<MediaBrowser.MediaItem> items = new ArrayList<>(end - start + 1);
            for (int num = start; num <= end; num++) {
                JwAutoOnlineCatalog.BibleBook book = JwAutoOnlineCatalog.findBibleBook(num);
                if (book == null) continue;
                String sub = book.chapters == 1 ? "1 chapter" : (book.chapters + " chapters");
                items.add(createBrowsableItem(PREFIX_BIBLE_BOOK + book.bookNumber, book.name, sub));
            }
            return items;
        }

        if (parentId.startsWith(PREFIX_BIBLE_BOOK)) {
            int bookNum = (int) parseLongSafe(parentId.substring(PREFIX_BIBLE_BOOK.length()), -1L);
            JwAutoOnlineCatalog.BibleBook book = JwAutoOnlineCatalog.findBibleBook(bookNum);
            if (book == null) return Collections.emptyList();

            List<JwAutoTrack> chapters = JwAutoOnlineCatalog.fetchBibleBookAudio(this, bookNum);
            if (chapters.isEmpty()) {
                return Collections.singletonList(createInfoItem(
                        "Unable to load " + book.name,
                        "Connect to the internet or download Bible audio in JW Library"
                ));
            }
            List<MediaBrowser.MediaItem> items = new ArrayList<>(chapters.size() + 1);
            if (chapters.size() > 1) {
                items.add(createPlayableActionItem(
                        PREFIX_PLAY_BIBLE_BOOK + bookNum,
                        "Play All (" + book.name + ")",
                        chapters.size() + " chapters"
                ));
            }
            for (JwAutoTrack chapter : chapters) {
                items.add(createPlayableItem(chapter));
            }
            return items;
        }

        if (FOLDER_DOWNLOADED_COLLECTIONS.equals(parentId)) {
            List<JwAutoRepository.AudioCollection> collections = JwAutoRepository.loadAudioCollections(this);
            List<MediaBrowser.MediaItem> items = new ArrayList<>(collections.size());
            for (JwAutoRepository.AudioCollection c : collections) {
                String countText = c.tracks.size() == 1 ? "1 track" : (c.tracks.size() + " tracks");
                items.add(createBrowsableItem(PREFIX_COLLECTION + c.id, c.title, countText));
            }
            return items;
        }

        if (parentId.startsWith(PREFIX_ONLINE_CATEGORY)) {
            String catKey = parentId.substring(PREFIX_ONLINE_CATEGORY.length());
            JwAutoOnlineCatalog.OnlineCategory cat = JwAutoOnlineCatalog.fetchCategory(this, catKey);
            if (cat == null) {
                return Collections.singletonList(createInfoItem(
                        "Unable to load category",
                        "Check your internet connection and try again"
                ));
            }
            List<MediaBrowser.MediaItem> items = new ArrayList<>();
            if (cat.tracks.size() > 1) {
                items.add(createPlayableActionItem(
                        PREFIX_PLAY_ONLINE_CATEGORY + cat.key,
                        "Play All",
                        cat.tracks.size() + " tracks"
                ));
                items.add(createPlayableActionItem(
                        PREFIX_SHUFFLE_ONLINE_CATEGORY + cat.key,
                        "Shuffle " + cat.name,
                        cat.tracks.size() + " tracks"
                ));
            }
            for (JwAutoOnlineCatalog.OnlineCategory sub : cat.subcategories) {
                items.add(createBrowsableItem(PREFIX_ONLINE_CATEGORY + sub.key, sub.name, describeOnlineCategory(sub)));
            }
            for (JwAutoTrack track : cat.tracks) {
                items.add(createPlayableItem(track));
            }
            if (items.isEmpty()) {
                return Collections.singletonList(createInfoItem(
                        "No playable audio in " + cat.name,
                        "Try another category"
                ));
            }
            return items;
        }

        if (parentId.startsWith(PREFIX_COLLECTION)) {
            String collectionId = parentId.substring(PREFIX_COLLECTION.length());
            List<JwAutoRepository.AudioCollection> collections = JwAutoRepository.loadAudioCollections(this);
            for (JwAutoRepository.AudioCollection c : collections) {
                if (c.id.equals(collectionId)) {
                    List<MediaBrowser.MediaItem> items = new ArrayList<>(c.tracks.size() + 1);
                    if (c.tracks.size() > 1) {
                        items.add(createPlayableActionItem(
                                PREFIX_SHUFFLE_COLLECTION + c.id,
                                "Shuffle " + c.title,
                                c.tracks.size() + " tracks"
                        ));
                    }
                    for (JwAutoTrack track : c.tracks) {
                        items.add(createPlayableItem(track));
                    }
                    return items;
                }
            }
            return Collections.emptyList();
        }

        if (TAB_MUSIC.equals(parentId)) {
            List<MediaBrowser.MediaItem> items = new ArrayList<>();
            List<JwAutoOnlineCatalog.OnlineCategory> onlineMusic = JwAutoOnlineCatalog.fetchMusicCategories(this);
            List<JwAutoRepository.AudioCollection> collections = JwAutoRepository.loadAudioCollections(this);
            List<JwAutoRepository.AudioCollection> downloadedMusic = new ArrayList<>();
            int totalDownloadedMusic = 0;
            for (JwAutoRepository.AudioCollection c : collections) {
                if (c.isMusic) {
                    downloadedMusic.add(c);
                    totalDownloadedMusic += c.tracks.size();
                }
            }

            if (!onlineMusic.isEmpty()) {
                for (JwAutoOnlineCatalog.OnlineCategory cat : onlineMusic) {
                    items.add(createBrowsableItem(PREFIX_ONLINE_CATEGORY + cat.key, cat.name, describeOnlineCategory(cat)));
                }
            }
            if (totalDownloadedMusic > 1) {
                items.add(createPlayableActionItem(ACTION_SHUFFLE_MUSIC, "Shuffle Downloaded Music", totalDownloadedMusic + " songs"));
            }
            for (JwAutoRepository.AudioCollection c : downloadedMusic) {
                String countText = c.tracks.size() == 1 ? "1 downloaded song" : (c.tracks.size() + " downloaded songs");
                items.add(createBrowsableItem(PREFIX_COLLECTION + c.id, c.title + " (Downloaded)", countText));
            }
            if (items.isEmpty()) {
                return Collections.singletonList(createInfoItem(
                        "No music available",
                        "Connect to the internet to stream or download music in JW Library"
                ));
            }
            return items;
        }

        if (TAB_RECENT.equals(parentId)) {
            List<MediaBrowser.MediaItem> items = new ArrayList<>();
            items.add(createBrowsableItem(FOLDER_LATEST_ONLINE, "Latest Audio & Videos", "Stream newest audio & video releases"));
            List<JwAutoTrack> all = JwAutoRepository.loadAllDownloadedAudio(this);
            if (!all.isEmpty()) {
                items.add(createPlayableActionItem(ACTION_SHUFFLE_ALL, "Shuffle Downloaded Audio", all.size() + " tracks"));
                items.add(createPlayableActionItem(ACTION_PLAY_ALL, "Play Downloaded Audio", all.size() + " tracks"));
                items.add(createBrowsableItem(FOLDER_ALL_AUDIO, "All Downloaded Audio", all.size() + " tracks"));
            }
            List<JwAutoTrack> recents = JwAutoRepository.loadRecentTracks(this);
            for (JwAutoTrack track : recents) {
                items.add(createPlayableItem(track));
            }
            return items;
        }

        if (FOLDER_LATEST_ONLINE.equals(parentId)) {
            JwAutoOnlineCatalog.OnlineCategory latest =
                    JwAutoOnlineCatalog.fetchCategory(this, JwAutoOnlineCatalog.LATEST_KEY);
            if (latest == null || latest.tracks.isEmpty()) {
                return Collections.singletonList(createInfoItem(
                        "No latest audio available",
                        "Check your internet connection"
                ));
            }
            List<MediaBrowser.MediaItem> items = new ArrayList<>(latest.tracks.size());
            for (JwAutoTrack track : latest.tracks) {
                items.add(createPlayableItem(track));
            }
            return items;
        }

        if (FOLDER_ALL_AUDIO.equals(parentId)) {
            List<JwAutoTrack> all = JwAutoRepository.loadAllDownloadedAudio(this);
            List<MediaBrowser.MediaItem> items = new ArrayList<>(all.size());
            for (JwAutoTrack track : all) {
                items.add(createPlayableItem(track));
            }
            return items;
        }

        return Collections.emptyList();
    }

    private static String describeOnlineCategory(JwAutoOnlineCatalog.OnlineCategory cat) {
        if (cat == null) return "Stream";
        if (!cat.tracks.isEmpty()) {
            return cat.tracks.size() == 1 ? "1 track" : (cat.tracks.size() + " tracks");
        }
        if (!cat.subcategories.isEmpty()) {
            return cat.subcategories.size() == 1 ? "1 section" : (cat.subcategories.size() + " sections");
        }
        return "Stream";
    }

    // -------------------------------------------------------------------------
    // Play-from-Media-ID Routing
    // -------------------------------------------------------------------------

    private void handlePlayFromMediaId(String mediaId) {
        if (mediaId.startsWith(PREFIX_PLAY_BIBLE_BOOK)) {
            int bookNum = (int) parseLongSafe(mediaId.substring(PREFIX_PLAY_BIBLE_BOOK.length()), -1L);
            JwAutoOnlineCatalog.BibleBook book = JwAutoOnlineCatalog.findBibleBook(bookNum);
            List<JwAutoTrack> chapters = JwAutoOnlineCatalog.fetchBibleBookAudio(this, bookNum);
            if (!chapters.isEmpty()) {
                String title = book != null ? ("Bible — " + book.name) : "Bible";
                localPlayer.playQueue(chapters, 0, title, -1L);
            } else {
                publishError("Unable to play Bible book");
            }
            return;
        }

        if (mediaId.startsWith(PREFIX_PLAY_ONLINE_CATEGORY)) {
            String catKey = mediaId.substring(PREFIX_PLAY_ONLINE_CATEGORY.length());
            JwAutoOnlineCatalog.OnlineCategory cat = JwAutoOnlineCatalog.fetchCategory(this, catKey);
            if (cat != null && !cat.tracks.isEmpty()) {
                localPlayer.playQueue(cat.tracks, 0, cat.name, -1L);
            } else {
                publishError("No playable tracks in category");
            }
            return;
        }

        if (mediaId.startsWith(PREFIX_SHUFFLE_ONLINE_CATEGORY)) {
            String catKey = mediaId.substring(PREFIX_SHUFFLE_ONLINE_CATEGORY.length());
            JwAutoOnlineCatalog.OnlineCategory cat = JwAutoOnlineCatalog.fetchCategory(this, catKey);
            if (cat != null && !cat.tracks.isEmpty()) {
                List<JwAutoTrack> shuffled = new ArrayList<>(cat.tracks);
                Collections.shuffle(shuffled);
                localPlayer.playQueue(shuffled, 0, cat.name, -1L);
            } else {
                publishError("No playable tracks in category");
            }
            return;
        }

        if (mediaId.startsWith(PREFIX_PLAY_PLAYLIST)) {
            long tagId = parseLongSafe(mediaId.substring(PREFIX_PLAY_PLAYLIST.length()), -1L);
            List<JwAutoTrack> tracks = JwAutoRepository.loadPlaylistTracks(this, tagId);
            String title = tracks.isEmpty() ? "Playlist" : tracks.get(0).album;
            localPlayer.playQueue(tracks, 0, title, -1L);
            return;
        }

        if (mediaId.startsWith(PREFIX_SHUFFLE_PLAYLIST)) {
            long tagId = parseLongSafe(mediaId.substring(PREFIX_SHUFFLE_PLAYLIST.length()), -1L);
            List<JwAutoTrack> tracks = new ArrayList<>(JwAutoRepository.loadPlaylistTracks(this, tagId));
            Collections.shuffle(tracks);
            String title = tracks.isEmpty() ? "Playlist" : tracks.get(0).album;
            localPlayer.playQueue(tracks, 0, title, -1L);
            return;
        }

        if (mediaId.startsWith(PREFIX_SHUFFLE_COLLECTION)) {
            String collectionId = mediaId.substring(PREFIX_SHUFFLE_COLLECTION.length());
            for (JwAutoRepository.AudioCollection c : JwAutoRepository.loadAudioCollections(this)) {
                if (c.id.equals(collectionId)) {
                    List<JwAutoTrack> shuffled = new ArrayList<>(c.tracks);
                    Collections.shuffle(shuffled);
                    localPlayer.playQueue(shuffled, 0, c.title, -1L);
                    return;
                }
            }
            return;
        }

        if (ACTION_SHUFFLE_MUSIC.equals(mediaId)) {
            List<JwAutoTrack> music = new ArrayList<>();
            for (JwAutoRepository.AudioCollection c : JwAutoRepository.loadAudioCollections(this)) {
                if (c.isMusic) {
                    music.addAll(c.tracks);
                }
            }
            Collections.shuffle(music);
            localPlayer.playQueue(music, 0, "Music", -1L);
            return;
        }

        if (ACTION_SHUFFLE_ALL.equals(mediaId)) {
            List<JwAutoTrack> all = new ArrayList<>(JwAutoRepository.loadAllDownloadedAudio(this));
            Collections.shuffle(all);
            localPlayer.playQueue(all, 0, "All Audio", -1L);
            return;
        }

        if (ACTION_PLAY_ALL.equals(mediaId)) {
            List<JwAutoTrack> all = JwAutoRepository.loadAllDownloadedAudio(this);
            localPlayer.playQueue(all, 0, "All Audio", -1L);
            return;
        }

        if (ACTION_PLAY_ALL_VIDEOS.equals(mediaId)) {
            List<JwAutoTrack> videos = JwAutoRepository.loadAllDownloadedVideos(this);
            localPlayer.playQueue(videos, 0, "Downloaded Videos (Audio)", -1L);
            return;
        }

        if (ACTION_SHUFFLE_ALL_VIDEOS.equals(mediaId)) {
            List<JwAutoTrack> videos = new ArrayList<>(JwAutoRepository.loadAllDownloadedVideos(this));
            Collections.shuffle(videos);
            localPlayer.playQueue(videos, 0, "Downloaded Videos (Audio)", -1L);
            return;
        }

        if (mediaId.startsWith("playlist_item:")) {
            String[] parts = mediaId.split(":");
            if (parts.length >= 3) {
                long tagId = parseLongSafe(parts[1], -1L);
                List<JwAutoTrack> tracks = JwAutoRepository.loadPlaylistTracks(this, tagId);
                int idx = indexOfTrack(tracks, mediaId);
                if (idx >= 0) {
                    localPlayer.playQueue(tracks, idx, tracks.get(idx).album, -1L);
                    return;
                }
            }
        }

        JwAutoTrack track = JwAutoRepository.findTrackByMediaId(this, mediaId);
        if (track != null) {
            List<JwAutoTrack> contextQueue = resolveContextQueueForTrack(track);
            int idx = indexOfTrack(contextQueue, track.mediaId);
            localPlayer.playQueue(contextQueue, Math.max(0, idx), track.album, -1L);
        } else {
            publishError("Track no longer available");
        }
    }

    private List<JwAutoTrack> resolveContextQueueForTrack(JwAutoTrack target) {
        List<JwAutoTrack> onlineQueue = JwAutoOnlineCatalog.findCachedQueueForTrack(target.mediaId);
        if (onlineQueue != null && !onlineQueue.isEmpty()) {
            return onlineQueue;
        }
        if (target.mediaId.startsWith("video:")) {
            List<JwAutoTrack> videos = JwAutoRepository.loadAllDownloadedVideos(this);
            if (!videos.isEmpty()) {
                return videos;
            }
        }
        if (target.mediaId.startsWith("playlist_item:")) {
            String[] parts = target.mediaId.split(":");
            if (parts.length >= 2) {
                long tagId = parseLongSafe(parts[1], -1L);
                List<JwAutoTrack> playlistTracks = JwAutoRepository.loadPlaylistTracks(this, tagId);
                if (!playlistTracks.isEmpty()) {
                    return playlistTracks;
                }
            }
        }
        for (JwAutoRepository.AudioCollection c : JwAutoRepository.loadAudioCollections(this)) {
            for (JwAutoTrack t : c.tracks) {
                if (t.mediaId.equals(target.mediaId)) {
                    return c.tracks;
                }
            }
        }
        return Collections.singletonList(target);
    }

    private static int indexOfTrack(List<JwAutoTrack> list, String mediaId) {
        for (int i = 0; i < list.size(); i++) {
            if (mediaId.equals(list.get(i).mediaId)) {
                return i;
            }
        }
        return -1;
    }

    // -------------------------------------------------------------------------
    // Native JW Library AudioService Mirroring (JwAutoSessionBridge)
    // -------------------------------------------------------------------------

    @Override
    public void onAppMediaSessionReady(MediaSession.Token token) {
        mainHandler.post(() -> {
            if (token == null || (mediaSession != null && token.equals(mediaSession.getSessionToken()))) {
                return;
            }
            // Pause local car playback so phone-initiated playback takes priority cleanly
            if (localPlayer.isActive()) {
                localPlayer.stop();
                stopForegroundNotification(true);
            }
            detachMirroredController(false);
            try {
                MediaController controller = new MediaController(this, token);
                mirroredAppController = controller;
                mirroringNativeApp = true;
                controller.registerCallback(appControllerCallback, mainHandler);

                MediaMetadata meta = controller.getMetadata();
                if (meta != null) {
                    mediaSession.setMetadata(meta);
                }
                PlaybackState state = controller.getPlaybackState();
                if (state != null) {
                    mediaSession.setPlaybackState(enhanceStateActions(state));
                }
                List<MediaSession.QueueItem> queue = controller.getQueue();
                if (queue != null) {
                    mediaSession.setQueue(queue);
                }
                mediaSession.setQueueTitle(controller.getQueueTitle());
            } catch (Throwable t) {
                Log.w(TAG, "Unable to attach MediaController to native AudioService session", t);
                mirroringNativeApp = false;
                mirroredAppController = null;
            }
        });
    }

    @Override
    public void onAppMediaSessionReleased(boolean stopping) {
        mainHandler.post(() -> detachMirroredController(stopping));
    }

    private void switchToLocalPlayback() {
        mainHandler.post(() -> {
            if (mirroredAppController != null) {
                try {
                    mirroredAppController.getTransportControls().pause();
                } catch (Throwable ignored) {
                }
            }
            detachMirroredController(false);
        });
    }

    private void detachMirroredController(boolean resetToStopped) {
        mirroringNativeApp = false;
        if (mirroredAppController != null) {
            try {
                mirroredAppController.unregisterCallback(appControllerCallback);
            } catch (Throwable ignored) {
            }
            mirroredAppController = null;
        }
        if (resetToStopped && !localPlayer.isActive() && mediaSession != null) {
            mediaSession.setPlaybackState(new PlaybackState.Builder()
                    .setActions(SUPPORTED_ACTIONS)
                    .setState(PlaybackState.STATE_PAUSED, 0L, 0f, SystemClock.elapsedRealtime())
                    .build());
        }
    }

    private static PlaybackState enhanceStateActions(PlaybackState source) {
        PlaybackState.Builder builder = new PlaybackState.Builder(source);
        builder.setActions(source.getActions() | PlaybackState.ACTION_PLAY_FROM_MEDIA_ID | PlaybackState.ACTION_PLAY_FROM_SEARCH);
        return builder.build();
    }

    // -------------------------------------------------------------------------
    // Local Player Listener Callbacks
    // -------------------------------------------------------------------------

    @Override
    public void onPlayerStateChanged(int playbackState, long positionMs, float speed, String errorMessage) {
        mainHandler.post(() -> {
            if (mirroringNativeApp || mediaSession == null) {
                return;
            }
            currentLocalState = playbackState;
            PlaybackState.Builder builder = new PlaybackState.Builder()
                    .setActions(SUPPORTED_ACTIONS)
                    .setState(playbackState, positionMs, speed, SystemClock.elapsedRealtime());
            if (errorMessage != null && !errorMessage.isEmpty()) {
                builder.setErrorMessage(errorMessage);
            }
            mediaSession.setPlaybackState(builder.build());

            if (playbackState == PlaybackState.STATE_PLAYING) {
                updateForegroundNotification(true);
            } else if (playbackState == PlaybackState.STATE_PAUSED) {
                updateForegroundNotification(false);
            } else if (playbackState == PlaybackState.STATE_STOPPED || playbackState == PlaybackState.STATE_NONE) {
                stopForegroundNotification(true);
            }
        });
    }

    @Override
    public void onPlayerTrackChanged(
            JwAutoTrack track,
            long durationMs,
            List<JwAutoTrack> queue,
            int currentIndex,
            String queueTitle
    ) {
        ioExecutor.execute(() -> {
            Bitmap art = JwAutoRepository.extractArtwork(track, 512);
            MediaMetadata metadata = track.toMediaMetadata(art, durationMs);
            List<MediaSession.QueueItem> queueItems = new ArrayList<>(queue.size());
            for (int i = 0; i < queue.size(); i++) {
                queueItems.add(new MediaSession.QueueItem(queue.get(i).toMediaDescription(null), i));
            }
            mainHandler.post(() -> {
                if (mirroringNativeApp || mediaSession == null) return;
                currentLocalMetadata = metadata;
                mediaSession.setMetadata(metadata);
                mediaSession.setQueue(queueItems);
                mediaSession.setQueueTitle(queueTitle);
                if (currentLocalState == PlaybackState.STATE_PLAYING || isInForeground) {
                    updateForegroundNotification(currentLocalState == PlaybackState.STATE_PLAYING);
                }
            });
        });
    }

    // -------------------------------------------------------------------------
    // Foreground Media Notification (only while local Auto playback is active)
    // -------------------------------------------------------------------------

    private void ensureNotificationChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            NotificationChannel channel = new NotificationChannel(
                    NOTIFICATION_CHANNEL_ID,
                    "Android Auto Audio Playback",
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setShowBadge(false);
            nm.createNotificationChannel(channel);
        }
    }

    private void updateForegroundNotification(boolean playing) {
        if (mediaSession == null) return;
        String title = "JW Library";
        String subtitle = "Android Auto";
        Bitmap largeIcon = null;
        if (currentLocalMetadata != null) {
            String t = currentLocalMetadata.getString(MediaMetadata.METADATA_KEY_TITLE);
            String s = currentLocalMetadata.getString(MediaMetadata.METADATA_KEY_ARTIST);
            if (t != null && !t.isEmpty()) title = t;
            if (s != null && !s.isEmpty()) subtitle = s;
            largeIcon = currentLocalMetadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        }

        int smallIcon = resolveSmallIcon();
        Notification.Builder builder = new Notification.Builder(this, NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(smallIcon)
                .setContentTitle(title)
                .setContentText(subtitle)
                .setOngoing(playing)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(mediaSession.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2));

        if (largeIcon != null) {
            builder.setLargeIcon(largeIcon);
        }

        Intent launchIntent = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (launchIntent != null) {
            PendingIntent contentIntent = PendingIntent.getActivity(
                    this, 0, launchIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
            );
            builder.setContentIntent(contentIntent);
        }

        builder.addAction(new Notification.Action.Builder(
                android.R.drawable.ic_media_previous,
                "Previous",
                createMediaActionIntent(KeyEvent.KEYCODE_MEDIA_PREVIOUS, 1)
        ).build());
        builder.addAction(new Notification.Action.Builder(
                playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                playing ? "Pause" : "Play",
                createMediaActionIntent(playing ? KeyEvent.KEYCODE_MEDIA_PAUSE : KeyEvent.KEYCODE_MEDIA_PLAY, 2)
        ).build());
        builder.addAction(new Notification.Action.Builder(
                android.R.drawable.ic_media_next,
                "Next",
                createMediaActionIntent(KeyEvent.KEYCODE_MEDIA_NEXT, 3)
        ).build());

        Notification notification = builder.build();
        if (playing) {
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
                } else {
                    startForeground(NOTIFICATION_ID, notification);
                }
                isInForeground = true;
            } catch (Throwable t) {
                Log.w(TAG, "Unable to enter foreground service state; posting standard notification", t);
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) nm.notify(NOTIFICATION_ID, notification);
            }
        } else {
            if (isInForeground) {
                stopForeground(STOP_FOREGROUND_DETACH);
                isInForeground = false;
            }
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIFICATION_ID, notification);
        }
    }

    private void stopForegroundNotification(boolean removeNotification) {
        if (isInForeground) {
            stopForeground(removeNotification ? STOP_FOREGROUND_REMOVE : STOP_FOREGROUND_DETACH);
            isInForeground = false;
        } else if (removeNotification) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIFICATION_ID);
        }
    }

    private PendingIntent createMediaActionIntent(int keyCode, int requestCode) {
        Intent intent = new Intent(this, JwAutoMediaBrowserService.class);
        intent.setAction(ACTION_MEDIA_CONTROL);
        intent.putExtra(EXTRA_KEY_CODE, keyCode);
        return PendingIntent.getService(
                this,
                requestCode,
                intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );
    }

    private void handleNotificationAction(int keyCode) {
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY) {
            sessionCallback.onPlay();
        } else if (keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE) {
            sessionCallback.onPause();
        } else if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) {
            sessionCallback.onSkipToNext();
        } else if (keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
            sessionCallback.onSkipToPrevious();
        }
    }

    private int resolveSmallIcon() {
        int resId = getResources().getIdentifier("jw_notification", "drawable", getPackageName());
        if (resId != 0) {
            return resId;
        }
        int appIcon = getApplicationInfo().icon;
        return appIcon != 0 ? appIcon : android.R.drawable.ic_media_play;
    }

    // -------------------------------------------------------------------------
    // MediaItem Helpers
    // -------------------------------------------------------------------------

    private void publishError(String message) {
        mainHandler.post(() -> {
            if (mediaSession == null) return;
            mediaSession.setPlaybackState(new PlaybackState.Builder()
                    .setActions(SUPPORTED_ACTIONS)
                    .setState(PlaybackState.STATE_ERROR, 0L, 0f, SystemClock.elapsedRealtime())
                    .setErrorMessage(message)
                    .build());
        });
    }

    private static MediaBrowser.MediaItem createBrowsableItem(String mediaId, String title, String subtitle) {
        MediaDescription desc = new MediaDescription.Builder()
                .setMediaId(mediaId)
                .setTitle(title)
                .setSubtitle(subtitle)
                .build();
        return new MediaBrowser.MediaItem(desc, MediaBrowser.MediaItem.FLAG_BROWSABLE);
    }

    private static MediaBrowser.MediaItem createPlayableActionItem(String mediaId, String title, String subtitle) {
        MediaDescription desc = new MediaDescription.Builder()
                .setMediaId(mediaId)
                .setTitle(title)
                .setSubtitle(subtitle)
                .build();
        return new MediaBrowser.MediaItem(desc, MediaBrowser.MediaItem.FLAG_PLAYABLE);
    }

    private static MediaBrowser.MediaItem createPlayableItem(JwAutoTrack track) {
        return new MediaBrowser.MediaItem(
                track.toMediaDescription(null),
                MediaBrowser.MediaItem.FLAG_PLAYABLE
        );
    }

    private static MediaBrowser.MediaItem createInfoItem(String title, String subtitle) {
        MediaDescription desc = new MediaDescription.Builder()
                .setMediaId(EMPTY_PLACEHOLDER)
                .setTitle(title)
                .setSubtitle(subtitle)
                .build();
        return new MediaBrowser.MediaItem(desc, MediaBrowser.MediaItem.FLAG_PLAYABLE);
    }

    private static long parseLongSafe(String raw, long fallback) {
        try {
            return Long.parseLong(raw.trim());
        } catch (Throwable ignored) {
            return fallback;
        }
    }
}
