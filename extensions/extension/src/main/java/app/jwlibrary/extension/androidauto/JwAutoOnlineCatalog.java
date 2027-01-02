package app.jwlibrary.extension.androidauto;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fetches online audio categories, tracks, and streaming URLs from JW Library's
 * official Mediator v1 and Pub-Media APIs so Android Auto can browse and stream
 * media without requiring prior downloads.
 */
public final class JwAutoOnlineCatalog {

    private static final String TAG = "JwAutoOnlineCatalog";
    private static final String MEDIATOR_BASE = "https://app.jw-cdn.org/apis/mediator/v1/categories/";
    private static final String PUB_MEDIA_BASE = "https://app.jw-cdn.org/apis/pub-media/GETPUBMEDIALINKS";

    public static final String ROOT_AUDIO_KEY = "Audio";
    public static final String ROOT_VIDEO_KEY = "VideoOnDemand";
    public static final String LATEST_KEY = "LatestAudioVideo";

    private static final long CACHE_TTL_MS = 15L * 60L * 1000L;
    private static final int CONNECT_TIMEOUT_MS = 8_000;
    private static final int READ_TIMEOUT_MS = 12_000;

    public static final class OnlineCategory {
        public final String key;
        public final String name;
        public final String thumbnailUrl;
        public final List<OnlineCategory> subcategories;
        public final List<JwAutoTrack> tracks;

        public OnlineCategory(
                String key,
                String name,
                String thumbnailUrl,
                List<OnlineCategory> subcategories,
                List<JwAutoTrack> tracks
        ) {
            this.key = key;
            this.name = name;
            this.thumbnailUrl = thumbnailUrl;
            this.subcategories = subcategories;
            this.tracks = tracks;
        }
    }

    private static final class CacheEntry<T> {
        final T value;
        final long fetchedAtMs;

        CacheEntry(T value) {
            this.value = value;
            this.fetchedAtMs = System.currentTimeMillis();
        }

        boolean isFresh() {
            return (System.currentTimeMillis() - fetchedAtMs) < CACHE_TTL_MS;
        }
    }

    private static final Map<String, CacheEntry<OnlineCategory>> CATEGORY_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, CacheEntry<List<JwAutoTrack>>> PUB_MEDIA_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, JwAutoTrack> TRACK_BY_MEDIA_ID = new ConcurrentHashMap<>();
    private static final Map<String, List<JwAutoTrack>> QUEUE_BY_MEDIA_ID = new ConcurrentHashMap<>();

    private static final Map<String, String> ISO_TO_MEPS_LANG = new HashMap<>();

    static {
        ISO_TO_MEPS_LANG.put("en", "E");
        ISO_TO_MEPS_LANG.put("es", "S");
        ISO_TO_MEPS_LANG.put("fr", "F");
        ISO_TO_MEPS_LANG.put("de", "X");
        ISO_TO_MEPS_LANG.put("pt", "T");
        ISO_TO_MEPS_LANG.put("it", "I");
        ISO_TO_MEPS_LANG.put("ko", "KO");
        ISO_TO_MEPS_LANG.put("ja", "J");
        ISO_TO_MEPS_LANG.put("zh", "CHS");
        ISO_TO_MEPS_LANG.put("ru", "U");
        ISO_TO_MEPS_LANG.put("pl", "P");
        ISO_TO_MEPS_LANG.put("nl", "O");
        ISO_TO_MEPS_LANG.put("tl", "TG");
        ISO_TO_MEPS_LANG.put("fil", "TG");
        ISO_TO_MEPS_LANG.put("vi", "VT");
        ISO_TO_MEPS_LANG.put("id", "IN");
        ISO_TO_MEPS_LANG.put("ar", "A");
        ISO_TO_MEPS_LANG.put("tr", "TK");
        ISO_TO_MEPS_LANG.put("uk", "K");
        ISO_TO_MEPS_LANG.put("ro", "M");
        ISO_TO_MEPS_LANG.put("sv", "Z");
        ISO_TO_MEPS_LANG.put("el", "G");
        ISO_TO_MEPS_LANG.put("cs", "B");
        ISO_TO_MEPS_LANG.put("hu", "H");
        ISO_TO_MEPS_LANG.put("da", "D");
        ISO_TO_MEPS_LANG.put("fi", "FI");
        ISO_TO_MEPS_LANG.put("nb", "N");
        ISO_TO_MEPS_LANG.put("no", "N");
        ISO_TO_MEPS_LANG.put("th", "SI");
        ISO_TO_MEPS_LANG.put("hi", "HI");
        ISO_TO_MEPS_LANG.put("sw", "SW");
        ISO_TO_MEPS_LANG.put("af", "AF");
    }

    private JwAutoOnlineCatalog() {
    }

    public static String resolveLanguageSymbol(Context context) {
        // 1. Try reading the primary language from JW Library's local pub_collections / mepsunit DB.
        String fromDb = resolveLanguageFromLocalDb(context);
        if (fromDb != null && !fromDb.isEmpty()) {
            return fromDb;
        }
        // 2. Fallback to device locale mapped to MEPS language symbol.
        String iso = Locale.getDefault().getLanguage().toLowerCase(Locale.US);
        String mapped = ISO_TO_MEPS_LANG.get(iso);
        return mapped != null ? mapped : "E";
    }

    public static String resolveLanguageSymbolForMepsIndex(Context context, int mepsLanguageId) {
        if (mepsLanguageId == 0) {
            return "E";
        }
        if (mepsLanguageId > 0) {
            String sym = queryLanguageSymbolById(context, mepsLanguageId);
            if (sym != null && !sym.isEmpty()) {
                return sym;
            }
        }
        return resolveLanguageSymbol(context);
    }

    /**
     * Fetches a Mediator category (e.g. "Audio", "AudioOriginalSongs", "LatestAudioVideo")
     * with its subcategories and playable tracks. Cached in memory for 15 minutes.
     */
    public static OnlineCategory fetchCategory(Context context, String categoryKey) {
        if (categoryKey == null || categoryKey.trim().isEmpty()) {
            return null;
        }
        String lang = resolveLanguageSymbol(context);
        String cacheKey = lang + ":" + categoryKey;
        CacheEntry<OnlineCategory> cached = CATEGORY_CACHE.get(cacheKey);
        if (cached != null && cached.isFresh()) {
            return cached.value;
        }

        try {
            String url = MEDIATOR_BASE
                    + URLEncoder.encode(lang, "UTF-8") + "/"
                    + URLEncoder.encode(categoryKey, "UTF-8")
                    + "?detailed=1&clientType=android";
            String body = httpGetString(url);
            if (body == null || body.isEmpty()) {
                return cached != null ? cached.value : null;
            }
            JSONObject root = new JSONObject(body);
            JSONObject catObj = root.optJSONObject("category");
            if (catObj == null) {
                return cached != null ? cached.value : null;
            }
            OnlineCategory parsed = parseCategory(catObj, lang);
            if (parsed != null) {
                CATEGORY_CACHE.put(cacheKey, new CacheEntry<>(parsed));
                indexCategory(parsed);
                // Also cache any embedded subcategories that already have media or subcategories.
                for (OnlineCategory sub : parsed.subcategories) {
                    if (!sub.tracks.isEmpty() || !sub.subcategories.isEmpty()) {
                        CATEGORY_CACHE.put(lang + ":" + sub.key, new CacheEntry<>(sub));
                        indexCategory(sub);
                    }
                }
            }
            return parsed;
        } catch (Throwable t) {
            Log.w(TAG, "Failed to fetch Mediator category " + categoryKey, t);
            return cached != null ? cached.value : null;
        }
    }

    /**
     * Returns all music-related subcategories under the Mediator "Audio" root.
     */
    public static List<OnlineCategory> fetchMusicCategories(Context context) {
        OnlineCategory audioRoot = fetchCategory(context, ROOT_AUDIO_KEY);
        if (audioRoot == null) {
            return Collections.emptyList();
        }
        List<OnlineCategory> music = new ArrayList<>();
        for (OnlineCategory sub : audioRoot.subcategories) {
            if (isMusicCategory(sub)) {
                music.add(sub);
            }
        }
        return music;
    }

    /**
     * Resolves playable MP3 tracks for a publication via JW Library's GETPUBMEDIALINKS API.
     * Useful for streaming non-downloaded playlist items or Bible/Watchtower/Book audio.
     */
    public static List<JwAutoTrack> fetchPublicationAudio(
            Context context,
            String pubSymbol,
            int issueTagNumber,
            int mepsLanguageId,
            String fallbackAlbumTitle
    ) {
        if (pubSymbol == null || pubSymbol.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String sym = pubSymbol.trim();
        String lang = resolveLanguageSymbolForMepsIndex(context, mepsLanguageId);
        String cacheKey = sym + ":" + issueTagNumber + ":" + lang;
        CacheEntry<List<JwAutoTrack>> cached = PUB_MEDIA_CACHE.get(cacheKey);
        if (cached != null && cached.isFresh()) {
            return cached.value;
        }

        try {
            StringBuilder url = new StringBuilder(PUB_MEDIA_BASE);
            url.append("?output=json&fileformat=MP3&alllangs=0&txtCMSLang=")
                    .append(URLEncoder.encode(lang, "UTF-8"))
                    .append("&langwritten=")
                    .append(URLEncoder.encode(lang, "UTF-8"))
                    .append("&pub=")
                    .append(URLEncoder.encode(sym, "UTF-8"));
            if (issueTagNumber > 0) {
                url.append("&issue=").append(issueTagNumber);
            }

            String body = httpGetString(url.toString());
            if (body == null || body.isEmpty()) {
                return cached != null ? cached.value : Collections.emptyList();
            }

            JSONObject root = new JSONObject(body);
            String pubName = root.optString("pubName", "");
            if (pubName.isEmpty()) {
                pubName = fallbackAlbumTitle != null && !fallbackAlbumTitle.isEmpty() ? fallbackAlbumTitle : sym;
            }
            JSONObject filesObj = root.optJSONObject("files");
            if (filesObj == null) {
                return Collections.emptyList();
            }
            JSONObject langFiles = filesObj.optJSONObject(lang);
            if (langFiles == null && filesObj.names() != null && filesObj.names().length() > 0) {
                langFiles = filesObj.optJSONObject(filesObj.names().optString(0));
            }
            if (langFiles == null) {
                return Collections.emptyList();
            }
            JSONArray mp3Array = langFiles.optJSONArray("MP3");
            if (mp3Array == null || mp3Array.length() == 0) {
                return Collections.emptyList();
            }

            List<JwAutoTrack> tracks = new ArrayList<>(mp3Array.length());
            for (int i = 0; i < mp3Array.length(); i++) {
                JSONObject item = mp3Array.optJSONObject(i);
                if (item == null) continue;
                JSONObject fileObj = item.optJSONObject("file");
                String streamUrl = fileObj != null ? fileObj.optString("url", "") : "";
                if (streamUrl.isEmpty()) continue;

                String title = item.optString("title", "");
                int trackNum = item.optInt("track", i + 1);
                int docId = item.optInt("docid", 0);
                int bookNum = item.optInt("booknum", 0);
                long durationMs = Math.round(item.optDouble("duration", 0.0) * 1000.0);
                String thumbUrl = "";
                JSONObject trackImage = item.optJSONObject("trackImage");
                if (trackImage != null) {
                    thumbUrl = trackImage.optString("url", "");
                }

                String mediaId = "online_pub:" + sym + ":" + issueTagNumber + ":" + lang + ":" + trackNum + ":" + docId;
                JwAutoTrack track = new JwAutoTrack(
                        mediaId,
                        title.isEmpty() ? (pubName + " — Track " + trackNum) : title,
                        pubName,
                        pubName,
                        streamUrl,
                        thumbUrl.isEmpty() ? null : thumbUrl,
                        durationMs,
                        0L,
                        0L,
                        sym,
                        trackNum,
                        bookNum,
                        docId,
                        false
                );
                tracks.add(track);
                TRACK_BY_MEDIA_ID.put(mediaId, track);
            }

            List<JwAutoTrack> unmodifiable = Collections.unmodifiableList(tracks);
            PUB_MEDIA_CACHE.put(cacheKey, new CacheEntry<>(unmodifiable));
            for (JwAutoTrack t : unmodifiable) {
                QUEUE_BY_MEDIA_ID.put(t.mediaId, unmodifiable);
            }
            return unmodifiable;
        } catch (Throwable t) {
            Log.w(TAG, "Failed to fetch pub media for " + sym, t);
            return cached != null ? cached.value : Collections.emptyList();
        }
    }

    /**
     * Resolves playable video items (for audio-only car playback) via GETPUBMEDIALINKS MP4 format,
     * picking the lowest-bitrate stream per track to save mobile data and buffer quickly.
     */
    public static List<JwAutoTrack> fetchPublicationVideoAudio(
            Context context,
            String pubSymbol,
            int issueTagNumber,
            int mepsLanguageId,
            String fallbackAlbumTitle
    ) {
        if (pubSymbol == null || pubSymbol.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String sym = pubSymbol.trim();
        String lang = resolveLanguageSymbolForMepsIndex(context, mepsLanguageId);
        String cacheKey = "mp4:" + sym + ":" + issueTagNumber + ":" + lang;
        CacheEntry<List<JwAutoTrack>> cached = PUB_MEDIA_CACHE.get(cacheKey);
        if (cached != null && cached.isFresh()) {
            return cached.value;
        }

        try {
            StringBuilder url = new StringBuilder(PUB_MEDIA_BASE);
            url.append("?output=json&fileformat=MP4&alllangs=0&txtCMSLang=")
                    .append(URLEncoder.encode(lang, "UTF-8"))
                    .append("&langwritten=")
                    .append(URLEncoder.encode(lang, "UTF-8"))
                    .append("&pub=")
                    .append(URLEncoder.encode(sym, "UTF-8"));
            if (issueTagNumber > 0) {
                url.append("&issue=").append(issueTagNumber);
            }

            String body = httpGetString(url.toString());
            if (body == null || body.isEmpty()) {
                return cached != null ? cached.value : Collections.emptyList();
            }

            JSONObject root = new JSONObject(body);
            String pubName = root.optString("pubName", "");
            if (pubName.isEmpty()) {
                pubName = fallbackAlbumTitle != null && !fallbackAlbumTitle.isEmpty() ? fallbackAlbumTitle : sym;
            }
            JSONObject filesObj = root.optJSONObject("files");
            if (filesObj == null) return Collections.emptyList();
            JSONObject langFiles = filesObj.optJSONObject(lang);
            if (langFiles == null && filesObj.names() != null && filesObj.names().length() > 0) {
                langFiles = filesObj.optJSONObject(filesObj.names().optString(0));
            }
            if (langFiles == null) return Collections.emptyList();
            JSONArray mp4Array = langFiles.optJSONArray("MP4");
            if (mp4Array == null || mp4Array.length() == 0) return Collections.emptyList();

            // Deduplicate resolutions per (track, docid) keeping the lowest bitrate / smallest height.
            Map<String, JSONObject> bestByKey = new LinkedHashMap<>();
            Map<String, Integer> scoreByKey = new HashMap<>();
            for (int i = 0; i < mp4Array.length(); i++) {
                JSONObject item = mp4Array.optJSONObject(i);
                if (item == null) continue;
                JSONObject fileObj = item.optJSONObject("file");
                String streamUrl = fileObj != null ? fileObj.optString("url", "") : "";
                if (streamUrl.isEmpty()) continue;

                int trackNum = item.optInt("track", 0);
                int docId = item.optInt("docid", 0);
                String dedupKey = trackNum + ":" + docId + ":" + item.optString("title", "");
                int bitRate = item.optInt("bitRate", 0);
                int frameHeight = item.optInt("frameHeight", 9999);
                int score = (bitRate > 0 ? bitRate : frameHeight) + (item.optBoolean("subtitled", false) ? 100000 : 0);
                Integer prev = scoreByKey.get(dedupKey);
                if (prev == null || score < prev) {
                    scoreByKey.put(dedupKey, score);
                    bestByKey.put(dedupKey, item);
                }
            }

            List<JwAutoTrack> tracks = new ArrayList<>(bestByKey.size());
            int idx = 0;
            for (JSONObject item : bestByKey.values()) {
                idx++;
                JSONObject fileObj = item.optJSONObject("file");
                String streamUrl = fileObj != null ? fileObj.optString("url", "") : "";
                if (streamUrl.isEmpty()) continue;

                String title = item.optString("title", "");
                int trackNum = item.optInt("track", idx);
                int docId = item.optInt("docid", 0);
                int bookNum = item.optInt("booknum", 0);
                long durationMs = Math.round(item.optDouble("duration", 0.0) * 1000.0);
                String thumbUrl = "";
                JSONObject trackImage = item.optJSONObject("trackImage");
                if (trackImage != null) {
                    thumbUrl = trackImage.optString("url", "");
                }

                String mediaId = "online_pub_vid:" + sym + ":" + issueTagNumber + ":" + lang + ":" + trackNum + ":" + docId;
                JwAutoTrack track = new JwAutoTrack(
                        mediaId,
                        title.isEmpty() ? (pubName + " — Video " + trackNum) : title,
                        pubName + " • Video Audio",
                        pubName,
                        streamUrl,
                        thumbUrl.isEmpty() ? null : thumbUrl,
                        durationMs,
                        0L,
                        0L,
                        sym,
                        trackNum,
                        bookNum,
                        docId,
                        true
                );
                tracks.add(track);
                TRACK_BY_MEDIA_ID.put(mediaId, track);
            }

            List<JwAutoTrack> unmodifiable = Collections.unmodifiableList(tracks);
            PUB_MEDIA_CACHE.put(cacheKey, new CacheEntry<>(unmodifiable));
            for (JwAutoTrack t : unmodifiable) {
                QUEUE_BY_MEDIA_ID.put(t.mediaId, unmodifiable);
            }
            return unmodifiable;
        } catch (Throwable t) {
            Log.w(TAG, "Failed to fetch pub video media for " + sym, t);
            return cached != null ? cached.value : Collections.emptyList();
        }
    }

    /**
     * Resolves a single non-downloaded playlist item via GETPUBMEDIALINKS (MP3 first, then MP4 audio)
     * so user playlists with audio or video items work seamlessly in Android Auto.
     */
    public static JwAutoTrack resolveStreamingPlaylistItem(
            Context context,
            String keySymbol,
            int docId,
            int trackNum,
            int issueTag,
            int mepsLang,
            int bookNumber
    ) {
        if (keySymbol == null || keySymbol.trim().isEmpty()) {
            return null;
        }
        List<JwAutoTrack> pubTracks = fetchPublicationAudio(context, keySymbol, issueTag, mepsLang, keySymbol);
        JwAutoTrack match = matchPubTrack(pubTracks, docId, trackNum, bookNumber);
        if (match != null) {
            return match;
        }
        if (JwAutoRepository.isIncludeVideoAudioInPlaylists()) {
            List<JwAutoTrack> vidTracks = fetchPublicationVideoAudio(context, keySymbol, issueTag, mepsLang, keySymbol);
            return matchPubTrack(vidTracks, docId, trackNum, bookNumber);
        }
        return null;
    }

    private static JwAutoTrack matchPubTrack(List<JwAutoTrack> pubTracks, int docId, int trackNum, int bookNumber) {
        if (pubTracks == null || pubTracks.isEmpty()) {
            return null;
        }
        if (docId > 0) {
            for (JwAutoTrack t : pubTracks) {
                if (t.documentId == docId) return t;
            }
        }
        if (trackNum > 0) {
            for (JwAutoTrack t : pubTracks) {
                if (t.trackNumber == trackNum) return t;
            }
        }
        if (bookNumber > 0) {
            for (JwAutoTrack t : pubTracks) {
                if (t.bookNumber == bookNumber) return t;
            }
        }
        return pubTracks.size() == 1 ? pubTracks.get(0) : null;
    }

    public static final class BibleBook {
        public final int bookNumber;
        public final String name;
        public final int chapters;

        BibleBook(int bookNumber, String name, int chapters) {
            this.bookNumber = bookNumber;
            this.name = name;
            this.chapters = chapters;
        }
    }

    public static final BibleBook[] BIBLE_BOOKS = new BibleBook[] {
            new BibleBook(1, "Genesis", 50),
            new BibleBook(2, "Exodus", 40),
            new BibleBook(3, "Leviticus", 27),
            new BibleBook(4, "Numbers", 36),
            new BibleBook(5, "Deuteronomy", 34),
            new BibleBook(6, "Joshua", 24),
            new BibleBook(7, "Judges", 21),
            new BibleBook(8, "Ruth", 4),
            new BibleBook(9, "1 Samuel", 31),
            new BibleBook(10, "2 Samuel", 24),
            new BibleBook(11, "1 Kings", 22),
            new BibleBook(12, "2 Kings", 25),
            new BibleBook(13, "1 Chronicles", 29),
            new BibleBook(14, "2 Chronicles", 36),
            new BibleBook(15, "Ezra", 10),
            new BibleBook(16, "Nehemiah", 13),
            new BibleBook(17, "Esther", 10),
            new BibleBook(18, "Job", 42),
            new BibleBook(19, "Psalms", 150),
            new BibleBook(20, "Proverbs", 31),
            new BibleBook(21, "Ecclesiastes", 12),
            new BibleBook(22, "Song of Solomon", 8),
            new BibleBook(23, "Isaiah", 66),
            new BibleBook(24, "Jeremiah", 52),
            new BibleBook(25, "Lamentations", 5),
            new BibleBook(26, "Ezekiel", 48),
            new BibleBook(27, "Daniel", 12),
            new BibleBook(28, "Hosea", 14),
            new BibleBook(29, "Joel", 3),
            new BibleBook(30, "Amos", 9),
            new BibleBook(31, "Obadiah", 1),
            new BibleBook(32, "Jonah", 4),
            new BibleBook(33, "Micah", 7),
            new BibleBook(34, "Nahum", 3),
            new BibleBook(35, "Habakkuk", 3),
            new BibleBook(36, "Zephaniah", 3),
            new BibleBook(37, "Haggai", 2),
            new BibleBook(38, "Zechariah", 14),
            new BibleBook(39, "Malachi", 4),
            new BibleBook(40, "Matthew", 28),
            new BibleBook(41, "Mark", 16),
            new BibleBook(42, "Luke", 24),
            new BibleBook(43, "John", 21),
            new BibleBook(44, "Acts", 28),
            new BibleBook(45, "Romans", 16),
            new BibleBook(46, "1 Corinthians", 16),
            new BibleBook(47, "2 Corinthians", 13),
            new BibleBook(48, "Galatians", 6),
            new BibleBook(49, "Ephesians", 6),
            new BibleBook(50, "Philippians", 4),
            new BibleBook(51, "Colossians", 4),
            new BibleBook(52, "1 Thessalonians", 5),
            new BibleBook(53, "2 Thessalonians", 3),
            new BibleBook(54, "1 Timothy", 6),
            new BibleBook(55, "2 Timothy", 4),
            new BibleBook(56, "Titus", 3),
            new BibleBook(57, "Philemon", 1),
            new BibleBook(58, "Hebrews", 13),
            new BibleBook(59, "James", 5),
            new BibleBook(60, "1 Peter", 5),
            new BibleBook(61, "2 Peter", 3),
            new BibleBook(62, "1 John", 5),
            new BibleBook(63, "2 John", 1),
            new BibleBook(64, "3 John", 1),
            new BibleBook(65, "Jude", 1),
            new BibleBook(66, "Revelation", 22),
    };

    public static BibleBook findBibleBook(int bookNumber) {
        if (bookNumber < 1 || bookNumber > BIBLE_BOOKS.length) return null;
        return BIBLE_BOOKS[bookNumber - 1];
    }

    /**
     * Fetches playable audio chapters for a Bible book (1..66), preferring locally downloaded
     * chapters when available and streaming all other chapters via GETPUBMEDIALINKS (nwt / bi12).
     */
    public static List<JwAutoTrack> fetchBibleBookAudio(Context context, int bookNumber) {
        BibleBook book = findBibleBook(bookNumber);
        if (book == null) {
            return Collections.emptyList();
        }
        String lang = resolveLanguageSymbol(context);
        String cacheKey = "bible:" + bookNumber + ":" + lang;
        CacheEntry<List<JwAutoTrack>> cached = PUB_MEDIA_CACHE.get(cacheKey);
        if (cached != null && cached.isFresh()) {
            return cached.value;
        }

        Map<Integer, JwAutoTrack> downloaded = JwAutoRepository.loadDownloadedBibleBook(context, bookNumber);
        List<JwAutoTrack> tracks = fetchBibleBookFromPubMedia(lang, "nwt", book, downloaded);
        if (tracks.isEmpty()) {
            tracks = fetchBibleBookFromPubMedia(lang, "bi12", book, downloaded);
        }
        if (tracks.isEmpty() && !downloaded.isEmpty()) {
            List<Integer> chapters = new ArrayList<>(downloaded.keySet());
            Collections.sort(chapters);
            tracks = new ArrayList<>(chapters.size());
            for (int ch : chapters) {
                JwAutoTrack local = downloaded.get(ch);
                if (local != null) {
                    tracks.add(local);
                }
            }
        }

        if (!tracks.isEmpty()) {
            List<JwAutoTrack> unmodifiable = Collections.unmodifiableList(tracks);
            PUB_MEDIA_CACHE.put(cacheKey, new CacheEntry<>(unmodifiable));
            for (JwAutoTrack t : unmodifiable) {
                TRACK_BY_MEDIA_ID.put(t.mediaId, t);
                QUEUE_BY_MEDIA_ID.put(t.mediaId, unmodifiable);
            }
            return unmodifiable;
        }
        return cached != null ? cached.value : Collections.emptyList();
    }

    private static List<JwAutoTrack> fetchBibleBookFromPubMedia(
            String lang,
            String pubSymbol,
            BibleBook book,
            Map<Integer, JwAutoTrack> downloaded
    ) {
        try {
            String url = PUB_MEDIA_BASE
                    + "?output=json&fileformat=MP3&alllangs=0"
                    + "&txtCMSLang=" + URLEncoder.encode(lang, "UTF-8")
                    + "&langwritten=" + URLEncoder.encode(lang, "UTF-8")
                    + "&pub=" + URLEncoder.encode(pubSymbol, "UTF-8")
                    + "&booknum=" + book.bookNumber;
            String body = httpGetString(url);
            if (body == null || body.isEmpty()) {
                return Collections.emptyList();
            }
            JSONObject root = new JSONObject(body);
            JSONObject filesObj = root.optJSONObject("files");
            if (filesObj == null) return Collections.emptyList();
            JSONObject langFiles = filesObj.optJSONObject(lang);
            if (langFiles == null && filesObj.names() != null && filesObj.names().length() > 0) {
                langFiles = filesObj.optJSONObject(filesObj.names().optString(0));
            }
            if (langFiles == null) return Collections.emptyList();
            JSONArray mp3Array = langFiles.optJSONArray("MP3");
            if (mp3Array == null || mp3Array.length() == 0) return Collections.emptyList();

            List<JwAutoTrack> tracks = new ArrayList<>(mp3Array.length());
            for (int i = 0; i < mp3Array.length(); i++) {
                JSONObject item = mp3Array.optJSONObject(i);
                if (item == null) continue;
                int trackNum = item.optInt("track", i + 1);
                JwAutoTrack local = downloaded.get(trackNum);
                if (local != null) {
                    tracks.add(local);
                    continue;
                }
                JSONObject fileObj = item.optJSONObject("file");
                String streamUrl = fileObj != null ? fileObj.optString("url", "") : "";
                if (streamUrl.isEmpty()) continue;

                String title = item.optString("title", "");
                if (title.isEmpty()) {
                    title = book.name + " " + trackNum;
                }
                int docId = item.optInt("docid", 0);
                long durationMs = Math.round(item.optDouble("duration", 0.0) * 1000.0);
                String thumbUrl = null;
                JSONObject trackImage = item.optJSONObject("trackImage");
                if (trackImage != null) {
                    String u = trackImage.optString("url", "");
                    if (!u.isEmpty()) thumbUrl = u;
                }

                String mediaId = "bible_ch:" + book.bookNumber + ":" + trackNum + ":" + lang;
                tracks.add(new JwAutoTrack(
                        mediaId,
                        title,
                        book.name,
                        "Bible — " + book.name,
                        streamUrl,
                        thumbUrl,
                        durationMs,
                        0L,
                        0L,
                        pubSymbol,
                        trackNum,
                        book.bookNumber,
                        docId,
                        false
                ));
            }
            return tracks;
        } catch (Throwable t) {
            Log.w(TAG, "Failed to fetch Bible book " + book.name + " (" + pubSymbol + ")", t);
            return Collections.emptyList();
        }
    }

    public static JwAutoTrack findCachedTrackByMediaId(String mediaId) {
        if (mediaId == null) return null;
        return TRACK_BY_MEDIA_ID.get(mediaId);
    }

    public static List<JwAutoTrack> findCachedQueueForTrack(String mediaId) {
        if (mediaId == null) return null;
        return QUEUE_BY_MEDIA_ID.get(mediaId);
    }

    public static List<JwAutoTrack> searchOnlineTracks(Context context, String query) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.US);
        // Check if query matches a Bible book name (e.g. "Psalms", "Genesis", "Matthew").
        if (!q.isEmpty()) {
            for (BibleBook book : BIBLE_BOOKS) {
                String bName = book.name.toLowerCase(Locale.US);
                if (q.equals(bName) || q.contains(bName) || (q.length() >= 4 && bName.startsWith(q))) {
                    List<JwAutoTrack> chapters = fetchBibleBookAudio(context, book.bookNumber);
                    if (!chapters.isEmpty()) {
                        return chapters;
                    }
                }
            }
        }
        // Ensure Audio & VideoOnDemand roots are loaded at least once so voice search has online content even cold.
        if (TRACK_BY_MEDIA_ID.isEmpty()) {
            fetchCategory(context, ROOT_AUDIO_KEY);
            fetchCategory(context, ROOT_VIDEO_KEY);
        } else if (!q.isEmpty()) {
            OnlineCategory videoRoot = fetchCategory(context, ROOT_VIDEO_KEY);
            if (videoRoot != null) {
                for (OnlineCategory sub : videoRoot.subcategories) {
                    String sName = sub.name.toLowerCase(Locale.US);
                    String sKey = sub.key.toLowerCase(Locale.US);
                    if (sName.contains(q) || q.contains(sName) || sKey.contains(q)) {
                        OnlineCategory full = (!sub.tracks.isEmpty()) ? sub : fetchCategory(context, sub.key);
                        if (full != null && !full.tracks.isEmpty()) {
                            return full.tracks;
                        }
                    }
                }
            }
        }
        List<JwAutoTrack> matches = new ArrayList<>();
        Map<String, JwAutoTrack> seen = new LinkedHashMap<>();
        for (JwAutoTrack track : TRACK_BY_MEDIA_ID.values()) {
            if (q.isEmpty()
                    || track.title.toLowerCase(Locale.US).contains(q)
                    || track.album.toLowerCase(Locale.US).contains(q)
                    || track.subtitle.toLowerCase(Locale.US).contains(q)
                    || track.keySymbol.toLowerCase(Locale.US).contains(q)) {
                seen.put(track.mediaId, track);
            }
        }
        matches.addAll(seen.values());
        return matches;
    }

    // -------------------------------------------------------------------------
    // JSON Parsing & Helpers
    // -------------------------------------------------------------------------

    private static OnlineCategory parseCategory(JSONObject catObj, String lang) {
        String key = catObj.optString("key", "");
        String name = catObj.optString("name", key);
        if (key.isEmpty()) {
            return null;
        }
        String catThumb = extractBestImageUrl(catObj.optJSONObject("images"));

        List<OnlineCategory> subs = new ArrayList<>();
        JSONArray subArr = catObj.optJSONArray("subcategories");
        if (subArr != null) {
            for (int i = 0; i < subArr.length(); i++) {
                JSONObject subObj = subArr.optJSONObject(i);
                if (subObj == null) continue;
                OnlineCategory sub = parseCategory(subObj, lang);
                if (sub != null) {
                    subs.add(sub);
                }
            }
        }

        List<JwAutoTrack> tracks = new ArrayList<>();
        JSONArray mediaArr = catObj.optJSONArray("media");
        if (mediaArr != null) {
            for (int i = 0; i < mediaArr.length(); i++) {
                JSONObject mediaObj = mediaArr.optJSONObject(i);
                if (mediaObj == null) continue;
                JwAutoTrack track = parseMediaItem(mediaObj, name, lang);
                if (track != null) {
                    tracks.add(track);
                }
            }
        }

        return new OnlineCategory(
                key,
                name,
                catThumb,
                Collections.unmodifiableList(subs),
                Collections.unmodifiableList(tracks)
        );
    }

    private static JwAutoTrack parseMediaItem(JSONObject item, String categoryName, String lang) {
        String type = item.optString("type", "");
        boolean isVideo = "video".equalsIgnoreCase(type);
        if (isVideo && !JwAutoRepository.isIncludeVideoAudioInPlaylists()) {
            return null;
        }

        JSONArray files = item.optJSONArray("files");
        String streamUrl = pickBestStreamUrl(files, isVideo);
        if (streamUrl == null || streamUrl.isEmpty()) {
            return null;
        }

        String naturalKey = item.optString("languageAgnosticNaturalKey", "");
        if (naturalKey.isEmpty()) {
            naturalKey = item.optString("naturalKey", "");
        }
        if (naturalKey.isEmpty()) {
            naturalKey = String.valueOf(streamUrl.hashCode());
        }

        String title = item.optString("title", isVideo ? "Video (Audio)" : "Audio Track");
        long durationMs = Math.round(item.optDouble("duration", 0.0) * 1000.0);
        String thumbUrl = extractBestImageUrl(item.optJSONObject("images"));

        String pubSymbol = "";
        int docId = 0;
        int trackNum = 0;
        JSONObject keyParts = item.optJSONObject("keyParts");
        if (keyParts != null) {
            pubSymbol = keyParts.optString("pubSymbol", "");
            docId = keyParts.optInt("docID", 0);
            trackNum = keyParts.optInt("track", 0);
        }

        String subtitle = isVideo ? (categoryName + " • Video Audio") : categoryName;
        String mediaId = "online:" + lang + ":" + naturalKey;
        return new JwAutoTrack(
                mediaId,
                title,
                subtitle,
                categoryName,
                streamUrl,
                thumbUrl,
                durationMs,
                0L,
                0L,
                pubSymbol,
                trackNum,
                0,
                docId,
                isVideo
        );
    }

    private static String pickBestStreamUrl(JSONArray files, boolean isVideo) {
        if (files == null || files.length() == 0) {
            return null;
        }
        String fallbackUrl = null;
        int bestVideoScore = Integer.MAX_VALUE;
        String bestVideoUrl = null;

        for (int i = 0; i < files.length(); i++) {
            JSONObject f = files.optJSONObject(i);
            if (f == null) continue;
            String url = f.optString("progressiveDownloadURL", "");
            if (url.isEmpty()) continue;
            String lower = url.toLowerCase(Locale.US);

            if (lower.endsWith(".mp3") || lower.endsWith(".m4a") || lower.endsWith(".aac")) {
                return url;
            }
            if (isVideo && lower.endsWith(".mp4")) {
                // For audio-only car playback of video items, prefer lowest bitrate non-subtitled stream to save data & buffer faster.
                int bitRate = f.optInt("bitRate", 0);
                int frameHeight = f.optInt("frameHeight", 9999);
                int score = (bitRate > 0 ? bitRate : frameHeight) + (f.optBoolean("subtitled", false) ? 100000 : 0);
                if (score < bestVideoScore) {
                    bestVideoScore = score;
                    bestVideoUrl = url;
                }
            }
            if (fallbackUrl == null) {
                fallbackUrl = url;
            }
        }
        return bestVideoUrl != null ? bestVideoUrl : fallbackUrl;
    }

    private static String extractBestImageUrl(JSONObject images) {
        if (images == null) {
            return null;
        }
        String[] types = new String[]{"sqr", "lsr", "wss", "pnr", "cvr", "wsr"};
        String[] sizes = new String[]{"md", "sm", "lg", "xs"};
        for (String type : types) {
            JSONObject bySize = images.optJSONObject(type);
            if (bySize == null) continue;
            for (String size : sizes) {
                String url = bySize.optString(size, "");
                if (!url.isEmpty()) {
                    return url;
                }
            }
        }
        return null;
    }

    private static void indexCategory(OnlineCategory category) {
        if (category == null) return;
        if (!category.tracks.isEmpty()) {
            for (JwAutoTrack t : category.tracks) {
                TRACK_BY_MEDIA_ID.put(t.mediaId, t);
                QUEUE_BY_MEDIA_ID.put(t.mediaId, category.tracks);
            }
        }
        for (OnlineCategory sub : category.subcategories) {
            indexCategory(sub);
        }
    }

    private static boolean isMusicCategory(OnlineCategory category) {
        if (category == null) return false;
        String k = category.key.toLowerCase(Locale.US);
        String n = category.name.toLowerCase(Locale.US);
        return k.contains("music") || k.contains("song") || k.contains("melod") || k.contains("instrumental")
                || n.contains("music") || n.contains("song") || n.contains("melod") || n.contains("sing");
    }

    private static String httpGetString(String urlString) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlString);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", "JWLibrary-Android");

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                return null;
            }
            try (InputStream is = conn.getInputStream();
                 BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
                return sb.toString();
            }
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String resolveLanguageFromLocalDb(Context context) {
        // Find the most common LanguageIndex in pub_collections.db, then resolve its MEPS Symbol.
        SQLiteDatabase pubDb = null;
        try {
            File pubFile = context.getDatabasePath("pub_collections.db");
            if (pubFile == null || !pubFile.isFile()) return null;
            pubDb = SQLiteDatabase.openDatabase(pubFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
            try (Cursor c = pubDb.rawQuery(
                    "SELECT LanguageIndex, COUNT(*) AS cnt FROM Publication GROUP BY LanguageIndex ORDER BY cnt DESC LIMIT 1",
                    null
            )) {
                if (c.moveToFirst()) {
                    int langId = c.getInt(0);
                    return queryLanguageSymbolById(context, langId);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (pubDb != null) {
                try {
                    pubDb.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static String queryLanguageSymbolById(Context context, int languageId) {
        if (languageId == 0) {
            return "E";
        }
        String[] dbNames = new String[]{"mepsunit.db", "catalog.db"};
        for (String name : dbNames) {
            SQLiteDatabase db = null;
            try {
                File f = context.getDatabasePath(name);
                if (f == null || !f.isFile()) continue;
                db = SQLiteDatabase.openDatabase(f.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
                try (Cursor c = db.rawQuery(
                        "SELECT Symbol FROM Language WHERE LanguageId = ? LIMIT 1",
                        new String[]{String.valueOf(languageId)}
                )) {
                    if (c.moveToFirst()) {
                        String sym = c.getString(0);
                        if (sym != null && !sym.trim().isEmpty()) {
                            return sym.trim();
                        }
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (db != null) {
                    try {
                        db.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        return null;
    }
}
