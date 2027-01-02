package app.jwlibrary.extension.androidauto;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.util.Log;
import android.util.LruCache;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Read-only repository reading JW Library's local SQLite databases
 * (media_collections.db, pub_collections.db, and Userdata/userData.db)
 * to populate Android Auto browse trees, playlists, search, and recent playback.
 */
public final class JwAutoRepository {

    private static final String TAG = "JwAutoRepository";
    private static final String PREFS_NAME = "jw_android_auto_prefs";
    private static final String KEY_RECENT_IDS = "recent_media_ids";
    private static final String KEY_LAST_MEDIA_ID = "last_media_id";
    private static final String KEY_LAST_POSITION_MS = "last_position_ms";
    private static final int MAX_RECENT_ITEMS = 25;

    private static final Set<String> MUSIC_KEY_SYMBOLS = new HashSet<>(Arrays.asList(
            "sjjm", "sjjc", "sjj", "osg", "iasnm", "iasn", "snnw", "pksjj", "pk",
            "sjjyl", "snn", "km", "mwb_music"
    ));

    private static final Map<String, String> FALLBACK_SYMBOL_TITLES = new HashMap<>();

    static {
        FALLBACK_SYMBOL_TITLES.put("sjjm", "Sing Out Joyfully — Vocal");
        FALLBACK_SYMBOL_TITLES.put("sjjc", "Sing Out Joyfully — Chorus");
        FALLBACK_SYMBOL_TITLES.put("sjj", "Sing Out Joyfully");
        FALLBACK_SYMBOL_TITLES.put("osg", "Original Songs");
        FALLBACK_SYMBOL_TITLES.put("iasnm", "Kingdom Melodies");
        FALLBACK_SYMBOL_TITLES.put("iasn", "Sing to Jehovah");
        FALLBACK_SYMBOL_TITLES.put("snnw", "Sing to Jehovah — Vocal");
        FALLBACK_SYMBOL_TITLES.put("pksjj", "Kingdom Songs (Instrumental)");
        FALLBACK_SYMBOL_TITLES.put("nwt", "New World Translation");
        FALLBACK_SYMBOL_TITLES.put("nwtsty", "New World Translation (Study)");
        FALLBACK_SYMBOL_TITLES.put("bi12", "New World Translation (1984)");
        FALLBACK_SYMBOL_TITLES.put("w", "The Watchtower");
        FALLBACK_SYMBOL_TITLES.put("wp", "The Watchtower (Public)");
        FALLBACK_SYMBOL_TITLES.put("g", "Awake!");
        FALLBACK_SYMBOL_TITLES.put("mwb", "Meeting Workbook");
        FALLBACK_SYMBOL_TITLES.put("lff", "Enjoy Life Forever!");
        FALLBACK_SYMBOL_TITLES.put("lfb", "Lessons You Can Learn From the Bible");
        FALLBACK_SYMBOL_TITLES.put("jy", "Jesus — The Way, the Truth, the Life");
        FALLBACK_SYMBOL_TITLES.put("rr", "Pure Worship of Jehovah — Restored At Last!");
        FALLBACK_SYMBOL_TITLES.put("cl", "Draw Close to Jehovah");
        FALLBACK_SYMBOL_TITLES.put("bt", "Bearing Thorough Witness");
        FALLBACK_SYMBOL_TITLES.put("kr", "God's Kingdom Rules!");
        FALLBACK_SYMBOL_TITLES.put("od", "Organized to Do Jehovah's Will");
        FALLBACK_SYMBOL_TITLES.put("ia", "Imitate Their Faith");
        FALLBACK_SYMBOL_TITLES.put("ypq", "Answers to 10 Questions Young People Ask");
        FALLBACK_SYMBOL_TITLES.put("es", "Examining the Scriptures Daily");
    }

    public static final class PlaylistSummary {
        public final long tagId;
        public final String name;
        public final int playableCount;
        public final String thumbnailPath;

        public PlaylistSummary(long tagId, String name, int playableCount, String thumbnailPath) {
            this.tagId = tagId;
            this.name = name;
            this.playableCount = playableCount;
            this.thumbnailPath = thumbnailPath;
        }
    }

    public static final class AudioCollection {
        public final String id;
        public final String title;
        public final String keySymbol;
        public final int issueTagNumber;
        public final int languageIndex;
        public final boolean isMusic;
        public final List<JwAutoTrack> tracks;

        public AudioCollection(
                String id,
                String title,
                String keySymbol,
                int issueTagNumber,
                int languageIndex,
                boolean isMusic,
                List<JwAutoTrack> tracks
        ) {
            this.id = id;
            this.title = title;
            this.keySymbol = keySymbol;
            this.issueTagNumber = issueTagNumber;
            this.languageIndex = languageIndex;
            this.isMusic = isMusic;
            this.tracks = tracks;
        }
    }

    private static final LruCache<String, Bitmap> ARTWORK_CACHE = new LruCache<String, Bitmap>(24) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return 1;
        }
    };

    private static volatile boolean includeVideoAudioInPlaylists = true;

    public static void setIncludeVideoAudioInPlaylists(boolean enabled) {
        includeVideoAudioInPlaylists = enabled;
    }

    public static boolean isIncludeVideoAudioInPlaylists() {
        return includeVideoAudioInPlaylists;
    }

    private JwAutoRepository() {
    }

    // -------------------------------------------------------------------------
    // Playlists (Userdata/userData.db)
    // -------------------------------------------------------------------------

    public static List<PlaylistSummary> loadPlaylists(Context context) {
        List<PlaylistSummary> playlists = new ArrayList<>();
        File userDataDb = findUserDataDb(context);
        if (userDataDb == null) {
            return playlists;
        }

        SQLiteDatabase db = openReadOnly(userDataDb);
        if (db == null) {
            return playlists;
        }

        try {
            try (Cursor cursor = db.rawQuery(
                    "SELECT TagId, Name FROM Tag WHERE Type = 2 ORDER BY Name COLLATE NOCASE",
                    null
            )) {
                int idIdx = cursor.getColumnIndex("TagId");
                int nameIdx = cursor.getColumnIndex("Name");
                if (idIdx < 0 || nameIdx < 0) {
                    return playlists;
                }
                while (cursor.moveToNext()) {
                    long tagId = cursor.getLong(idIdx);
                    String name = cursor.getString(nameIdx);
                    if (name == null || name.trim().isEmpty()) {
                        name = "Playlist " + tagId;
                    }
                    List<JwAutoTrack> items = loadPlaylistTracksInternal(context, db, userDataDb.getParentFile(), tagId, name);
                    if (!items.isEmpty()) {
                        String thumb = null;
                        for (JwAutoTrack item : items) {
                            if (item.thumbnailPath != null && new File(item.thumbnailPath).isFile()) {
                                thumb = item.thumbnailPath;
                                break;
                            }
                        }
                        playlists.add(new PlaylistSummary(tagId, name.trim(), items.size(), thumb));
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to load playlists from userData.db", t);
        } finally {
            safeClose(db);
        }
        return playlists;
    }

    public static List<JwAutoTrack> loadPlaylistTracks(Context context, long tagId) {
        File userDataDb = findUserDataDb(context);
        if (userDataDb == null) {
            return Collections.emptyList();
        }
        SQLiteDatabase db = openReadOnly(userDataDb);
        if (db == null) {
            return Collections.emptyList();
        }
        try {
            String playlistName = "Playlist";
            try (Cursor c = db.rawQuery("SELECT Name FROM Tag WHERE TagId = ? LIMIT 1", new String[]{String.valueOf(tagId)})) {
                if (c.moveToFirst()) {
                    String n = c.getString(0);
                    if (n != null && !n.trim().isEmpty()) {
                        playlistName = n.trim();
                    }
                }
            }
            return loadPlaylistTracksInternal(context, db, userDataDb.getParentFile(), tagId, playlistName);
        } catch (Throwable t) {
            Log.w(TAG, "Failed to load playlist tracks for tagId=" + tagId, t);
            return Collections.emptyList();
        } finally {
            safeClose(db);
        }
    }

    private static List<JwAutoTrack> loadPlaylistTracksInternal(
            Context context,
            SQLiteDatabase userDb,
            File userdataDir,
            long tagId,
            String playlistName
    ) {
        List<JwAutoTrack> result = new ArrayList<>();
        SQLiteDatabase mediaDb = openReadOnly(context.getDatabasePath("media_collections.db"));

        String sql = "SELECT "
                + "pi.PlaylistItemId, "
                + "pi.Label, "
                + "pi.StartTrimOffsetTicks, "
                + "pi.EndTrimOffsetTicks, "
                + "pi.ThumbnailFilePath, "
                + "l.BookNumber, "
                + "l.DocumentId, "
                + "l.Track, "
                + "l.IssueTagNumber, "
                + "l.KeySymbol, "
                + "l.MepsLanguage, "
                + "lm.BaseDurationTicks, "
                + "im.OriginalFilename, "
                + "im.FilePath AS IndFilePath, "
                + "im.MimeType AS IndMimeType, "
                + "imm.DurationTicks AS IndDurationTicks "
                + "FROM TagMap tm "
                + "JOIN PlaylistItem pi ON pi.PlaylistItemId = tm.PlaylistItemId "
                + "LEFT JOIN PlaylistItemLocationMap lm ON lm.PlaylistItemId = tm.PlaylistItemId "
                + "LEFT JOIN Location l ON l.LocationId = lm.LocationId "
                + "LEFT JOIN PlaylistItemIndependentMediaMap imm ON imm.PlaylistItemId = tm.PlaylistItemId "
                + "LEFT JOIN IndependentMedia im ON im.IndependentMediaId = imm.IndependentMediaId "
                + "WHERE tm.TagId = ? "
                + "ORDER BY tm.Position ASC";

        try (Cursor c = userDb.rawQuery(sql, new String[]{String.valueOf(tagId)})) {
            int piIdIdx = c.getColumnIndex("PlaylistItemId");
            int labelIdx = c.getColumnIndex("Label");
            int startTrimIdx = c.getColumnIndex("StartTrimOffsetTicks");
            int endTrimIdx = c.getColumnIndex("EndTrimOffsetTicks");
            int thumbIdx = c.getColumnIndex("ThumbnailFilePath");
            int bookIdx = c.getColumnIndex("BookNumber");
            int docIdx = c.getColumnIndex("DocumentId");
            int trackIdx = c.getColumnIndex("Track");
            int issueIdx = c.getColumnIndex("IssueTagNumber");
            int keySymIdx = c.getColumnIndex("KeySymbol");
            int langIdx = c.getColumnIndex("MepsLanguage");
            int baseDurIdx = c.getColumnIndex("BaseDurationTicks");
            int origNameIdx = c.getColumnIndex("OriginalFilename");
            int indPathIdx = c.getColumnIndex("IndFilePath");
            int indMimeIdx = c.getColumnIndex("IndMimeType");
            int indDurIdx = c.getColumnIndex("IndDurationTicks");

            int position = 0;
            while (c.moveToNext()) {
                position++;
                long playlistItemId = getLongOrZero(c, piIdIdx);
                String label = getStringOrNull(c, labelIdx);
                long startTrimMs = ticksToMs(getLongOrZero(c, startTrimIdx));
                long endTrimMs = ticksToMs(getLongOrZero(c, endTrimIdx));
                String thumbPath = resolveUserdataFile(userdataDir, getStringOrNull(c, thumbIdx));

                String resolvedFilePath = null;
                String resolvedTitle = label;
                long durationMs = 0L;
                boolean isVideoAudio = false;
                String keySymbol = getStringOrNull(c, keySymIdx);
                int trackNum = getIntOrZero(c, trackIdx);
                int bookNum = getIntOrZero(c, bookIdx);
                int docId = getIntOrZero(c, docIdx);

                // 1) Try IndependentMedia (imported audio/video files stored inside Userdata)
                String indPath = getStringOrNull(c, indPathIdx);
                String indMime = getStringOrNull(c, indMimeIdx);
                if (indPath != null && !indPath.isEmpty() && isPlayableMimeOrPath(indMime, indPath)) {
                    String candidate = resolveUserdataFile(userdataDir, indPath);
                    if (candidate != null && new File(candidate).isFile()) {
                        resolvedFilePath = candidate;
                        isVideoAudio = isVideoMimeOrPath(indMime, indPath);
                        if (resolvedTitle == null || resolvedTitle.trim().isEmpty()) {
                            resolvedTitle = getStringOrNull(c, origNameIdx);
                        }
                        durationMs = ticksToMs(getLongOrZero(c, indDurIdx));
                    }
                }

                // 2) Try matching Location against media_collections.db (Audio first, then Video)
                int issueTag = getIntOrZero(c, issueIdx);
                int mepsLang = getIntOrZero(c, langIdx);
                if (resolvedFilePath == null && mediaDb != null) {
                    MediaLookupResult lookup = lookupMediaFile(mediaDb, keySymbol, docId, trackNum, issueTag, mepsLang, bookNum);
                    if (lookup != null) {
                        resolvedFilePath = lookup.filePath;
                        isVideoAudio = lookup.isVideo;
                        if (resolvedTitle == null || resolvedTitle.trim().isEmpty()) {
                            resolvedTitle = lookup.title;
                        }
                        durationMs = lookup.durationMs;
                    }
                }

                // 3) Fallback to online streaming via GETPUBMEDIALINKS when not downloaded locally
                if (resolvedFilePath == null && keySymbol != null && !keySymbol.trim().isEmpty()) {
                    JwAutoTrack online = JwAutoOnlineCatalog.resolveStreamingPlaylistItem(
                            context, keySymbol, docId, trackNum, issueTag, mepsLang, bookNum
                    );
                    if (online != null && online.isPlayable()) {
                        resolvedFilePath = online.filePath;
                        isVideoAudio = online.isVideoAudio;
                        if (resolvedTitle == null || resolvedTitle.trim().isEmpty()) {
                            resolvedTitle = online.title;
                        }
                        if (durationMs <= 0L) {
                            durationMs = online.durationMs;
                        }
                        if (thumbPath == null) {
                            thumbPath = online.thumbnailPath;
                        }
                    }
                }

                if (durationMs <= 0L) {
                    durationMs = ticksToMs(getLongOrZero(c, baseDurIdx));
                }

                boolean playable = resolvedFilePath != null
                        && (resolvedFilePath.startsWith("http://")
                        || resolvedFilePath.startsWith("https://")
                        || new File(resolvedFilePath).isFile());
                if (playable) {
                    if (isVideoAudio && !isIncludeVideoAudioInPlaylists()) {
                        continue;
                    }
                    String mediaId = "playlist_item:" + tagId + ":" + playlistItemId;
                    result.add(new JwAutoTrack(
                            mediaId,
                            resolvedTitle,
                            playlistName,
                            playlistName,
                            resolvedFilePath,
                            thumbPath,
                            durationMs,
                            startTrimMs,
                            endTrimMs,
                            keySymbol,
                            trackNum > 0 ? trackNum : position,
                            bookNum,
                            docId,
                            isVideoAudio
                    ));
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Error querying playlist items for tagId=" + tagId, t);
        } finally {
            safeClose(mediaDb);
        }

        return result;
    }

    // -------------------------------------------------------------------------
    // Downloaded Audio Collections (media_collections.db + pub_collections.db)
    // -------------------------------------------------------------------------

    public static List<AudioCollection> loadAudioCollections(Context context) {
        List<JwAutoTrack> allTracks = loadAllDownloadedAudio(context);
        if (allTracks.isEmpty()) {
            return Collections.emptyList();
        }

        Map<String, String> pubTitles = loadPublicationTitles(context);
        Map<String, List<JwAutoTrack>> grouped = new LinkedHashMap<>();
        Map<String, String> groupKeySymbols = new HashMap<>();
        Map<String, String> groupTitles = new HashMap<>();
        Map<String, Integer> groupIssues = new HashMap<>();
        Map<String, Integer> groupLangs = new HashMap<>();

        for (JwAutoTrack track : allTracks) {
            String symbol = track.keySymbol != null ? track.keySymbol : "";
            String groupId = buildCollectionId(symbol, track.album);

            grouped.computeIfAbsent(groupId, k -> new ArrayList<>()).add(track);
            groupKeySymbols.putIfAbsent(groupId, symbol);
            if (!groupTitles.containsKey(groupId)) {
                String friendly = resolveCollectionTitle(symbol, track.album, pubTitles);
                groupTitles.put(groupId, friendly);
            }
            groupIssues.putIfAbsent(groupId, 0);
            groupLangs.putIfAbsent(groupId, 0);
        }

        List<AudioCollection> collections = new ArrayList<>();
        for (Map.Entry<String, List<JwAutoTrack>> entry : grouped.entrySet()) {
            String id = entry.getKey();
            List<JwAutoTrack> tracks = entry.getValue();
            sortTracks(tracks);
            String symbol = groupKeySymbols.getOrDefault(id, "");
            String title = groupTitles.getOrDefault(id, "Audio");
            boolean isMusic = isMusicCollection(symbol, title);
            collections.add(new AudioCollection(
                    id,
                    title,
                    symbol,
                    groupIssues.getOrDefault(id, 0),
                    groupLangs.getOrDefault(id, 0),
                    isMusic,
                    tracks
            ));
        }

        collections.sort(Comparator.comparing(c -> c.title.toLowerCase(Locale.ROOT)));
        return collections;
    }

    public static List<JwAutoTrack> loadAllDownloadedAudio(Context context) {
        List<JwAutoTrack> tracks = new ArrayList<>();
        File mediaDbFile = context.getDatabasePath("media_collections.db");
        SQLiteDatabase db = openReadOnly(mediaDbFile);
        if (db == null) {
            return tracks;
        }

        Map<String, String> pubTitles = loadPublicationTitles(context);
        String sql = "SELECT "
                + "a.AudioId, "
                + "a.Title, "
                + "a.Duration, "
                + "a.FilePath, "
                + "m.KeySymbol, "
                + "m.DocumentId, "
                + "m.MEPSLanguage, "
                + "m.IssueTagNumber, "
                + "m.Track, "
                + "m.BookNumber "
                + "FROM Audio AS a "
                + "INNER JOIN MediaKey AS m ON a.MediaKeyId = m.MediaKeyId";

        try (Cursor c = db.rawQuery(sql, null)) {
            int audioIdIdx = c.getColumnIndex("AudioId");
            int titleIdx = c.getColumnIndex("Title");
            int durationIdx = c.getColumnIndex("Duration");
            int pathIdx = c.getColumnIndex("FilePath");
            int symbolIdx = c.getColumnIndex("KeySymbol");
            int docIdx = c.getColumnIndex("DocumentId");
            int langIdx = c.getColumnIndex("MEPSLanguage");
            int issueIdx = c.getColumnIndex("IssueTagNumber");
            int trackIdx = c.getColumnIndex("Track");
            int bookIdx = c.getColumnIndex("BookNumber");

            while (c.moveToNext()) {
                String filePath = getStringOrNull(c, pathIdx);
                if (filePath == null || filePath.isEmpty() || !new File(filePath).isFile()) {
                    continue;
                }
                long audioId = getLongOrZero(c, audioIdIdx);
                String title = getStringOrNull(c, titleIdx);
                double rawDuration = getDoubleOrZero(c, durationIdx);
                long durationMs = normalizeDurationMs(rawDuration);
                String keySymbol = getStringOrNull(c, symbolIdx);
                int docId = getIntOrZero(c, docIdx);
                int lang = getIntOrZero(c, langIdx);
                int issue = getIntOrZero(c, issueIdx);
                int trackNum = getIntOrZero(c, trackIdx);
                int bookNum = getIntOrZero(c, bookIdx);

                String albumTitle = resolvePublicationTitle(pubTitles, keySymbol, issue, lang);
                String subtitle = albumTitle;
                if (trackNum > 0 && (title == null || !title.startsWith(trackNum + "."))) {
                    subtitle = albumTitle + " • Track " + trackNum;
                }

                tracks.add(new JwAutoTrack(
                        "audio:" + audioId,
                        title,
                        subtitle,
                        albumTitle,
                        filePath,
                        null,
                        durationMs,
                        0L,
                        0L,
                        keySymbol,
                        trackNum,
                        bookNum,
                        docId,
                        false
                ));
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to query media_collections.db", t);
        } finally {
            safeClose(db);
        }

        sortTracks(tracks);
        return tracks;
    }

    /**
     * Loads all locally downloaded videos from media_collections.db so Android Auto
     * can play their audio tracks offline.
     */
    public static List<JwAutoTrack> loadAllDownloadedVideos(Context context) {
        List<JwAutoTrack> tracks = new ArrayList<>();
        File mediaDbFile = context.getDatabasePath("media_collections.db");
        SQLiteDatabase db = openReadOnly(mediaDbFile);
        if (db == null) {
            return tracks;
        }

        Map<String, String> pubTitles = loadPublicationTitles(context);
        String sql = "SELECT "
                + "v.VideoId, "
                + "v.Title, "
                + "v.Duration, "
                + "v.FilePath, "
                + "m.KeySymbol, "
                + "m.DocumentId, "
                + "m.MEPSLanguage, "
                + "m.IssueTagNumber, "
                + "m.Track, "
                + "m.BookNumber "
                + "FROM Video AS v "
                + "INNER JOIN MediaKey AS m ON v.MediaKeyId = m.MediaKeyId";

        try (Cursor c = db.rawQuery(sql, null)) {
            int videoIdIdx = c.getColumnIndex("VideoId");
            int titleIdx = c.getColumnIndex("Title");
            int durationIdx = c.getColumnIndex("Duration");
            int pathIdx = c.getColumnIndex("FilePath");
            int symbolIdx = c.getColumnIndex("KeySymbol");
            int docIdx = c.getColumnIndex("DocumentId");
            int langIdx = c.getColumnIndex("MEPSLanguage");
            int issueIdx = c.getColumnIndex("IssueTagNumber");
            int trackIdx = c.getColumnIndex("Track");
            int bookIdx = c.getColumnIndex("BookNumber");

            while (c.moveToNext()) {
                String filePath = getStringOrNull(c, pathIdx);
                if (filePath == null || filePath.isEmpty() || !new File(filePath).isFile()) {
                    continue;
                }
                long videoId = getLongOrZero(c, videoIdIdx);
                String title = getStringOrNull(c, titleIdx);
                double rawDuration = getDoubleOrZero(c, durationIdx);
                long durationMs = normalizeDurationMs(rawDuration);
                String keySymbol = getStringOrNull(c, symbolIdx);
                int docId = getIntOrZero(c, docIdx);
                int lang = getIntOrZero(c, langIdx);
                int issue = getIntOrZero(c, issueIdx);
                int trackNum = getIntOrZero(c, trackIdx);
                int bookNum = getIntOrZero(c, bookIdx);

                String albumTitle = (keySymbol != null && !keySymbol.trim().isEmpty())
                        ? resolvePublicationTitle(pubTitles, keySymbol, issue, lang)
                        : "Downloaded Videos";
                String subtitle = albumTitle + " • Video Audio";

                tracks.add(new JwAutoTrack(
                        "video:" + videoId,
                        title,
                        subtitle,
                        albumTitle,
                        filePath,
                        null,
                        durationMs,
                        0L,
                        0L,
                        keySymbol,
                        trackNum,
                        bookNum,
                        docId,
                        true
                ));
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to query downloaded videos from media_collections.db", t);
        } finally {
            safeClose(db);
        }

        sortTracks(tracks);
        return tracks;
    }

    /**
     * Returns locally downloaded Bible audio chapters for the given book number (1..66),
     * keyed by chapter/track number so Bible playback uses local files when available.
     */
    public static Map<Integer, JwAutoTrack> loadDownloadedBibleBook(Context context, int bookNumber) {
        Map<Integer, JwAutoTrack> byChapter = new HashMap<>();
        if (context == null || bookNumber < 1 || bookNumber > 66) {
            return byChapter;
        }
        for (JwAutoTrack t : loadAllDownloadedAudio(context)) {
            if (t.bookNumber == bookNumber && t.trackNumber > 0 && !t.isRemoteStream()) {
                String sym = t.keySymbol != null ? t.keySymbol.toLowerCase(Locale.ROOT) : "";
                if ("nwt".equals(sym) || "nwtsty".equals(sym) || "bi12".equals(sym) || sym.startsWith("nwt")) {
                    byChapter.putIfAbsent(t.trackNumber, t);
                }
            }
        }
        return byChapter;
    }

    public static JwAutoTrack findTrackByMediaId(Context context, String mediaId) {
        if (mediaId == null || mediaId.isEmpty()) {
            return null;
        }
        JwAutoTrack online = JwAutoOnlineCatalog.findCachedTrackByMediaId(mediaId);
        if (online != null) {
            return online;
        }
        if (mediaId.startsWith("playlist_item:")) {
            String[] parts = mediaId.split(":");
            if (parts.length >= 3) {
                try {
                    long tagId = Long.parseLong(parts[1]);
                    for (JwAutoTrack t : loadPlaylistTracks(context, tagId)) {
                        if (mediaId.equals(t.mediaId)) {
                            return t;
                        }
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        if (mediaId.startsWith("video:")) {
            for (JwAutoTrack t : loadAllDownloadedVideos(context)) {
                if (mediaId.equals(t.mediaId)) {
                    return t;
                }
            }
        }
        for (JwAutoTrack t : loadAllDownloadedAudio(context)) {
            if (mediaId.equals(t.mediaId)) {
                return t;
            }
        }
        return loadPersistedStreamTrack(context, mediaId);
    }

    // -------------------------------------------------------------------------
    // Search (Google Assistant & Android Auto voice/text search)
    // -------------------------------------------------------------------------

    public static List<JwAutoTrack> searchTracks(Context context, String query) {
        if (query == null || query.trim().isEmpty()) {
            List<JwAutoTrack> local = loadAllDownloadedAudio(context);
            if (!local.isEmpty()) {
                return local;
            }
            return JwAutoOnlineCatalog.searchOnlineTracks(context, "");
        }
        String q = query.trim().toLowerCase(Locale.ROOT);
        List<JwAutoTrack> matches = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();

        // 1) Matching playlist names -> include their tracks first
        for (PlaylistSummary playlist : loadPlaylists(context)) {
            if (playlist.name.toLowerCase(Locale.ROOT).contains(q)) {
                for (JwAutoTrack t : loadPlaylistTracks(context, playlist.tagId)) {
                    if (seenIds.add(t.mediaId)) {
                        matches.add(t);
                    }
                }
            }
        }

        // 2) Matching collection names
        for (AudioCollection collection : loadAudioCollections(context)) {
            if (collection.title.toLowerCase(Locale.ROOT).contains(q)
                    || collection.keySymbol.toLowerCase(Locale.ROOT).contains(q)) {
                for (JwAutoTrack t : collection.tracks) {
                    if (seenIds.add(t.mediaId)) {
                        matches.add(t);
                    }
                }
            }
        }

        // 3) Matching downloaded audio & video track titles / albums / subtitles
        for (JwAutoTrack t : loadAllDownloadedAudio(context)) {
            if (t.title.toLowerCase(Locale.ROOT).contains(q)
                    || t.album.toLowerCase(Locale.ROOT).contains(q)
                    || t.subtitle.toLowerCase(Locale.ROOT).contains(q)) {
                if (seenIds.add(t.mediaId)) {
                    matches.add(t);
                }
            }
        }
        for (JwAutoTrack t : loadAllDownloadedVideos(context)) {
            if (t.title.toLowerCase(Locale.ROOT).contains(q)
                    || t.album.toLowerCase(Locale.ROOT).contains(q)
                    || t.subtitle.toLowerCase(Locale.ROOT).contains(q)) {
                if (seenIds.add(t.mediaId)) {
                    matches.add(t);
                }
            }
        }

        // 4) Matching online Mediator / Pub-Media tracks
        for (JwAutoTrack t : JwAutoOnlineCatalog.searchOnlineTracks(context, query)) {
            if (seenIds.add(t.mediaId)) {
                matches.add(t);
            }
        }

        return matches;
    }

    // -------------------------------------------------------------------------
    // Recent Tracks & Playback Resumption Persistence
    // -------------------------------------------------------------------------

    private static final String KEY_STREAM_META_PREFIX = "stream_meta_";

    public static void recordRecentTrack(Context context, JwAutoTrack track, long positionMs) {
        if (context == null || track == null || track.mediaId == null) {
            return;
        }
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            List<String> ids = new ArrayList<>();
            ids.add(track.mediaId);
            String existing = prefs.getString(KEY_RECENT_IDS, "");
            if (existing != null && !existing.isEmpty()) {
                for (String id : existing.split("\n")) {
                    if (!id.isEmpty() && !id.equals(track.mediaId) && ids.size() < MAX_RECENT_ITEMS) {
                        ids.add(id);
                    }
                }
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < ids.size(); i++) {
                if (i > 0) sb.append('\n');
                sb.append(ids.get(i));
            }
            SharedPreferences.Editor editor = prefs.edit()
                    .putString(KEY_RECENT_IDS, sb.toString())
                    .putString(KEY_LAST_MEDIA_ID, track.mediaId)
                    .putLong(KEY_LAST_POSITION_MS, Math.max(0L, positionMs));
            if (track.isRemoteStream()) {
                JSONObject json = new JSONObject();
                json.put("mediaId", track.mediaId);
                json.put("title", track.title);
                json.put("subtitle", track.subtitle);
                json.put("album", track.album);
                json.put("filePath", track.filePath);
                if (track.thumbnailPath != null) {
                    json.put("thumbnailPath", track.thumbnailPath);
                }
                json.put("durationMs", track.durationMs);
                json.put("keySymbol", track.keySymbol);
                json.put("isVideoAudio", track.isVideoAudio);
                editor.putString(KEY_STREAM_META_PREFIX + track.mediaId, json.toString());
            }
            editor.apply();
        } catch (Throwable ignored) {
        }
    }

    private static JwAutoTrack loadPersistedStreamTrack(Context context, String mediaId) {
        if (context == null || mediaId == null) return null;
        try {
            String raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_STREAM_META_PREFIX + mediaId, null);
            if (raw == null || raw.isEmpty()) return null;
            JSONObject j = new JSONObject(raw);
            String url = j.optString("filePath", "");
            if (url.isEmpty()) return null;
            return new JwAutoTrack(
                    j.optString("mediaId", mediaId),
                    j.optString("title", "Audio Track"),
                    j.optString("subtitle", ""),
                    j.optString("album", "JW Library"),
                    url,
                    j.has("thumbnailPath") ? j.optString("thumbnailPath", null) : null,
                    j.optLong("durationMs", 0L),
                    0L,
                    0L,
                    j.optString("keySymbol", ""),
                    0,
                    0,
                    0,
                    j.optBoolean("isVideoAudio", false)
            );
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static void updateLastPosition(Context context, long positionMs) {
        if (context == null) return;
        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putLong(KEY_LAST_POSITION_MS, Math.max(0L, positionMs))
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    public static String getLastPlayedMediaId(Context context) {
        if (context == null) return null;
        try {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_LAST_MEDIA_ID, null);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static long getLastPlayedPositionMs(Context context) {
        if (context == null) return 0L;
        try {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getLong(KEY_LAST_POSITION_MS, 0L);
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    public static List<JwAutoTrack> loadRecentTracks(Context context) {
        List<JwAutoTrack> recent = new ArrayList<>();
        if (context == null) return recent;
        try {
            String raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_RECENT_IDS, "");
            if (raw == null || raw.isEmpty()) {
                return recent;
            }
            List<JwAutoTrack> allAudio = loadAllDownloadedAudio(context);
            Map<String, JwAutoTrack> audioById = new HashMap<>();
            for (JwAutoTrack t : allAudio) {
                audioById.put(t.mediaId, t);
            }
            for (String id : raw.split("\n")) {
                if (id.isEmpty()) continue;
                JwAutoTrack found = audioById.get(id);
                if (found == null) {
                    found = findTrackByMediaId(context, id);
                }
                if (found != null && found.isPlayable()) {
                    recent.add(found);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to load recent tracks", t);
        }
        return recent;
    }

    // -------------------------------------------------------------------------
    // Artwork Extraction (LRU-cached, memory-safe downsampling)
    // -------------------------------------------------------------------------

    public static Bitmap extractArtwork(JwAutoTrack track, int maxDimPx) {
        if (track == null) return null;
        String cacheKey = track.mediaId + "@" + maxDimPx;
        Bitmap cached = ARTWORK_CACHE.get(cacheKey);
        if (cached != null && !cached.isRecycled()) {
            return cached;
        }

        Bitmap decoded = null;
        if (track.thumbnailPath != null && !track.thumbnailPath.isEmpty()) {
            if (track.thumbnailPath.startsWith("http://") || track.thumbnailPath.startsWith("https://")) {
                decoded = downloadSampledBitmap(track.thumbnailPath, maxDimPx);
            } else if (new File(track.thumbnailPath).isFile()) {
                decoded = decodeSampledFile(track.thumbnailPath, maxDimPx);
            }
        }
        if (decoded == null && !track.isRemoteStream() && track.filePath != null && new File(track.filePath).isFile()) {
            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            try {
                retriever.setDataSource(track.filePath);
                byte[] artBytes = retriever.getEmbeddedPicture();
                if (artBytes != null && artBytes.length > 0) {
                    decoded = decodeSampledBytes(artBytes, maxDimPx);
                }
            } catch (Throwable ignored) {
            } finally {
                try {
                    retriever.release();
                } catch (Throwable ignored) {
                }
            }
        }

        if (decoded != null) {
            ARTWORK_CACHE.put(cacheKey, decoded);
        }
        return decoded;
    }

    private static Bitmap downloadSampledBitmap(String urlString, int maxDimPx) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlString).openConnection();
            conn.setConnectTimeout(5_000);
            conn.setReadTimeout(6_000);
            conn.setInstanceFollowRedirects(true);
            if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 300) {
                return null;
            }
            try (InputStream is = conn.getInputStream();
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
                byte[] bytes = out.toByteArray();
                if (bytes.length > 0) {
                    return decodeSampledBytes(bytes, maxDimPx);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        return null;
    }

    public static Bitmap decodeSampledFile(String path, int maxDimPx) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimPx);
            return BitmapFactory.decodeFile(path, opts);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Bitmap decodeSampledBytes(byte[] bytes, int maxDimPx) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimPx);
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int computeInSampleSize(int width, int height, int maxDimPx) {
        int sample = 1;
        if (width <= 0 || height <= 0 || maxDimPx <= 0) return 1;
        while ((width / sample) > maxDimPx || (height / sample) > maxDimPx) {
            sample *= 2;
        }
        return sample;
    }

    // -------------------------------------------------------------------------
    // Internal Helpers
    // -------------------------------------------------------------------------

    private static final class MediaLookupResult {
        final String filePath;
        final String title;
        final long durationMs;
        final boolean isVideo;

        MediaLookupResult(String filePath, String title, long durationMs, boolean isVideo) {
            this.filePath = filePath;
            this.title = title;
            this.durationMs = durationMs;
            this.isVideo = isVideo;
        }
    }

    private static MediaLookupResult lookupMediaFile(
            SQLiteDatabase mediaDb,
            String keySymbol,
            int docId,
            int track,
            int issueTag,
            int mepsLang,
            int bookNumber
    ) {
        // First look up in Audio table
        MediaLookupResult audio = queryMediaTable(mediaDb, "Audio", false, keySymbol, docId, track, issueTag, mepsLang, bookNumber);
        if (audio != null) {
            return audio;
        }
        // Fallback to Video table (e.g., talks / morning worship / dramas added to a user playlist)
        if (isIncludeVideoAudioInPlaylists()) {
            return queryMediaTable(mediaDb, "Video", true, keySymbol, docId, track, issueTag, mepsLang, bookNumber);
        }
        return null;
    }

    private static MediaLookupResult queryMediaTable(
            SQLiteDatabase mediaDb,
            String table,
            boolean isVideo,
            String keySymbol,
            int docId,
            int track,
            int issueTag,
            int mepsLang,
            int bookNumber
    ) {
        List<String> clauses = new ArrayList<>();
        List<String> args = new ArrayList<>();

        if (keySymbol != null && !keySymbol.isEmpty()) {
            clauses.add("m.KeySymbol = ?");
            args.add(keySymbol);
        }
        if (docId > 0) {
            clauses.add("m.DocumentId = ?");
            args.add(String.valueOf(docId));
        }
        if (track > 0) {
            clauses.add("m.Track = ?");
            args.add(String.valueOf(track));
        }
        if (issueTag > 0) {
            clauses.add("m.IssueTagNumber = ?");
            args.add(String.valueOf(issueTag));
        }
        if (bookNumber > 0) {
            clauses.add("m.BookNumber = ?");
            args.add(String.valueOf(bookNumber));
        }
        if (mepsLang >= 0 && !clauses.isEmpty()) {
            clauses.add("m.MEPSLanguage = ?");
            args.add(String.valueOf(mepsLang));
        }

        if (clauses.isEmpty()) {
            return null;
        }

        StringBuilder sql = new StringBuilder();
        sql.append("SELECT t.FilePath, t.Title, t.Duration FROM ")
                .append(table)
                .append(" AS t INNER JOIN MediaKey AS m ON t.MediaKeyId = m.MediaKeyId WHERE ");
        for (int i = 0; i < clauses.size(); i++) {
            if (i > 0) sql.append(" AND ");
            sql.append(clauses.get(i));
        }
        sql.append(" LIMIT 1");

        try (Cursor c = mediaDb.rawQuery(sql.toString(), args.toArray(new String[0]))) {
            if (c.moveToFirst()) {
                String path = c.getString(0);
                String title = c.getString(1);
                long durationMs = normalizeDurationMs(c.getDouble(2));
                if (path != null && !path.isEmpty() && new File(path).isFile()) {
                    return new MediaLookupResult(path, title, durationMs, isVideo);
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Map<String, String> loadPublicationTitles(Context context) {
        Map<String, String> titles = new HashMap<>();
        SQLiteDatabase db = openReadOnly(context.getDatabasePath("pub_collections.db"));
        if (db == null) {
            return titles;
        }
        try (Cursor c = db.rawQuery(
                "SELECT KeySymbol, IssueTagNumber, LanguageIndex, DisplayTitle, ShortTitle, Title FROM Publication",
                null
        )) {
            int symIdx = c.getColumnIndex("KeySymbol");
            int issueIdx = c.getColumnIndex("IssueTagNumber");
            int langIdx = c.getColumnIndex("LanguageIndex");
            int dispIdx = c.getColumnIndex("DisplayTitle");
            int shortIdx = c.getColumnIndex("ShortTitle");
            int titleIdx = c.getColumnIndex("Title");

            while (c.moveToNext()) {
                String sym = getStringOrNull(c, symIdx);
                if (sym == null || sym.isEmpty()) continue;
                int issue = getIntOrZero(c, issueIdx);
                int lang = getIntOrZero(c, langIdx);
                String name = firstNonEmpty(
                        getStringOrNull(c, dispIdx),
                        getStringOrNull(c, shortIdx),
                        getStringOrNull(c, titleIdx)
                );
                if (name == null) continue;
                titles.put(sym + ":" + issue + ":" + lang, name);
                titles.putIfAbsent(sym + ":" + lang, name);
                titles.putIfAbsent(sym, name);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to query pub_collections.db", t);
        } finally {
            safeClose(db);
        }
        return titles;
    }

    private static String resolvePublicationTitle(
            Map<String, String> pubTitles,
            String keySymbol,
            int issueTag,
            int langIndex
    ) {
        if (keySymbol == null || keySymbol.trim().isEmpty()) {
            return "JW Library Audio";
        }
        String sym = keySymbol.trim();
        String exact = pubTitles.get(sym + ":" + issueTag + ":" + langIndex);
        if (exact != null) return formatIssueTitle(exact, issueTag);

        String byLang = pubTitles.get(sym + ":" + langIndex);
        if (byLang != null) return formatIssueTitle(byLang, issueTag);

        String bySym = pubTitles.get(sym);
        if (bySym != null) return formatIssueTitle(bySym, issueTag);

        String lower = sym.toLowerCase(Locale.ROOT);
        String fallback = FALLBACK_SYMBOL_TITLES.get(lower);
        if (fallback != null) return formatIssueTitle(fallback, issueTag);

        // Handle dated daily text symbols like es26, es25, etc.
        if (lower.startsWith("es") && lower.length() == 4) {
            return "Examining the Scriptures 20" + lower.substring(2);
        }

        return formatIssueTitle(sym.toUpperCase(Locale.ROOT), issueTag);
    }

    private static String resolveCollectionTitle(String keySymbol, String album, Map<String, String> pubTitles) {
        if (album != null && !album.trim().isEmpty()) {
            return album.trim();
        }
        return resolvePublicationTitle(pubTitles, keySymbol, 0, 0);
    }

    private static String formatIssueTitle(String baseTitle, int issueTag) {
        if (issueTag <= 0) return baseTitle;
        int year = issueTag / 10000;
        int month = (issueTag % 10000) / 100;
        if (year >= 1900 && year <= 2100 && month >= 1 && month <= 12) {
            String suffix = String.format(Locale.US, "%04d-%02d", year, month);
            if (!baseTitle.contains(String.valueOf(year))) {
                return baseTitle + " (" + suffix + ")";
            }
        }
        return baseTitle;
    }

    private static String buildCollectionId(String keySymbol, String albumTitle) {
        String key = (keySymbol != null && !keySymbol.isEmpty()) ? keySymbol : "other";
        String album = (albumTitle != null && !albumTitle.isEmpty()) ? albumTitle : key;
        return key + "|" + album;
    }

    private static boolean isMusicCollection(String keySymbol, String title) {
        if (keySymbol != null && MUSIC_KEY_SYMBOLS.contains(keySymbol.toLowerCase(Locale.ROOT))) {
            return true;
        }
        if (title != null) {
            String lower = title.toLowerCase(Locale.ROOT);
            return lower.contains("song")
                    || lower.contains("sing ")
                    || lower.contains("melod")
                    || lower.contains("music")
                    || lower.contains("vocal")
                    || lower.contains("chorus")
                    || lower.contains("instrumental");
        }
        return false;
    }

    private static void sortTracks(List<JwAutoTrack> tracks) {
        tracks.sort((a, b) -> {
            int cmp = Integer.compare(a.bookNumber, b.bookNumber);
            if (cmp != 0) return cmp;
            cmp = Integer.compare(a.trackNumber, b.trackNumber);
            if (cmp != 0) return cmp;
            cmp = Integer.compare(a.documentId, b.documentId);
            if (cmp != 0) return cmp;
            return a.title.compareToIgnoreCase(b.title);
        });
    }

    private static File findUserDataDb(Context context) {
        File tauriDb = app.jwlibrary.extension.sync.CloudSyncManager.findUserDataDb(context);
        if (tauriDb != null && tauriDb.isFile()) {
            return tauriDb;
        }
        File dataDir = context.getDataDir();
        File primary = new File(new File(dataDir, "Userdata"), "userData.db");
        if (primary.isFile()) {
            return primary;
        }
        File filesCandidate = new File(new File(context.getFilesDir(), "Userdata"), "userData.db");
        if (filesCandidate.isFile()) {
            return filesCandidate;
        }
        File dbCandidate = context.getDatabasePath("userData.db");
        if (dbCandidate != null && dbCandidate.isFile()) {
            return dbCandidate;
        }
        return null;
    }

    private static String resolveUserdataFile(File userdataDir, String path) {
        if (path == null || path.trim().isEmpty()) {
            return null;
        }
        File direct = new File(path);
        if (direct.isAbsolute() && direct.isFile()) {
            return direct.getAbsolutePath();
        }
        if (userdataDir != null) {
            File relative = new File(userdataDir, path);
            if (relative.isFile()) {
                return relative.getAbsolutePath();
            }
        }
        return null;
    }

    private static boolean isPlayableMimeOrPath(String mime, String path) {
        if (mime != null) {
            String m = mime.toLowerCase(Locale.ROOT);
            if (m.startsWith("audio/") || m.startsWith("video/")) {
                return true;
            }
        }
        if (path != null) {
            String p = path.toLowerCase(Locale.ROOT);
            return p.endsWith(".mp3") || p.endsWith(".m4a") || p.endsWith(".aac")
                    || p.endsWith(".ogg") || p.endsWith(".wav") || p.endsWith(".flac")
                    || p.endsWith(".mp4") || p.endsWith(".m4v");
        }
        return false;
    }

    private static boolean isVideoMimeOrPath(String mime, String path) {
        if (mime != null && mime.toLowerCase(Locale.ROOT).startsWith("video/")) {
            return true;
        }
        if (path != null) {
            String p = path.toLowerCase(Locale.ROOT);
            return p.endsWith(".mp4") || p.endsWith(".m4v") || p.endsWith(".webm");
        }
        return false;
    }

    private static long normalizeDurationMs(double rawDuration) {
        if (rawDuration <= 0.0 || Double.isNaN(rawDuration) || Double.isInfinite(rawDuration)) {
            return 0L;
        }
        // JW Library stores Audio.Duration in seconds (double), e.g., 184.5.
        // Guard against values already stored in milliseconds (> 86400 seconds = 24 hours).
        if (rawDuration < 86400.0) {
            return (long) (rawDuration * 1000.0);
        }
        return (long) rawDuration;
    }

    private static long ticksToMs(long ticks) {
        return ticks > 0L ? (ticks / 10_000L) : 0L;
    }

    private static SQLiteDatabase openReadOnly(File file) {
        if (file == null || !file.isFile() || !file.canRead()) {
            return null;
        }
        try {
            return SQLiteDatabase.openDatabase(
                    file.getAbsolutePath(),
                    null,
                    SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS
            );
        } catch (Throwable t) {
            Log.w(TAG, "Unable to open database read-only: " + file.getAbsolutePath(), t);
            return null;
        }
    }

    private static void safeClose(SQLiteDatabase db) {
        if (db != null) {
            try {
                db.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static String getStringOrNull(Cursor c, int idx) {
        return (idx >= 0 && !c.isNull(idx)) ? c.getString(idx) : null;
    }

    private static int getIntOrZero(Cursor c, int idx) {
        return (idx >= 0 && !c.isNull(idx)) ? c.getInt(idx) : 0;
    }

    private static long getLongOrZero(Cursor c, int idx) {
        return (idx >= 0 && !c.isNull(idx)) ? c.getLong(idx) : 0L;
    }

    private static double getDoubleOrZero(Cursor c, int idx) {
        return (idx >= 0 && !c.isNull(idx)) ? c.getDouble(idx) : 0.0;
    }

    private static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (v != null && !v.trim().isEmpty()) {
                return v.trim();
            }
        }
        return null;
    }
}
