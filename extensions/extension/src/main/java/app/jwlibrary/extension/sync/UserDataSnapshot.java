package app.jwlibrary.extension.sync;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

/**
 * Snapshot serializer, 3-way merge engine (with deletion tombstones), and atomic SQLite
 * applier for JW Library's userData.db (Notes, Highlights/UserMarks, Tags, Favorites,
 * Bookmarks, InputFields) plus Morphe's Extra Highlight Colors.
 */
public final class UserDataSnapshot {

    private static final String TAG = "JwCloudSync";
    private static final int FORMAT_VERSION = 1;
    private static final long TOMBSTONE_RETENTION_MS = 90L * 24L * 60L * 60L * 1000L;

    private static final String EXTRA_COLORS_PREFS = "jwlibrary_morphe_extra_colors";
    private static final String EXTRA_COLORS_KEY_PREFIX = "um_";

    public final Map<String, JSONObject> userMarks = new LinkedHashMap<>();
    public final Map<String, JSONObject> notes = new LinkedHashMap<>();
    public final Map<String, JSONObject> tags = new LinkedHashMap<>();
    public final Map<String, JSONObject> tagMaps = new LinkedHashMap<>();
    public final Map<String, JSONObject> bookmarks = new LinkedHashMap<>();
    public final Map<String, JSONObject> inputFields = new LinkedHashMap<>();
    public final Map<String, JSONObject> extraColors = new LinkedHashMap<>();
    public final Map<String, String> tombstones = new LinkedHashMap<>();
    public JSONObject bibleReading = null;

    public static final class MergeResult {
        public final UserDataSnapshot merged;
        public final int pulledCount;
        public final int pushedCount;
        public final boolean localChanged;
        public final boolean remoteChanged;

        MergeResult(UserDataSnapshot merged, int pulledCount, int pushedCount, boolean localChanged, boolean remoteChanged) {
            this.merged = merged;
            this.pulledCount = pulledCount;
            this.pushedCount = pushedCount;
            this.localChanged = localChanged;
            this.remoteChanged = remoteChanged;
        }
    }

    public static String nowUtcIso() {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        return fmt.format(new Date());
    }

    public boolean isEmpty() {
        return userMarks.isEmpty()
                && notes.isEmpty()
                && tags.isEmpty()
                && tagMaps.isEmpty()
                && bookmarks.isEmpty()
                && inputFields.isEmpty()
                && extraColors.isEmpty()
                && tombstones.isEmpty();
    }

    // -------------------------------------------------------------------------
    // JSON Serialization
    // -------------------------------------------------------------------------

    public JSONObject toJson(String deviceId) throws Exception {
        JSONObject root = new JSONObject();
        root.put("formatVersion", FORMAT_VERSION);
        root.put("updatedAt", nowUtcIso());
        if (deviceId != null) {
            root.put("lastDeviceId", deviceId);
        }
        root.put("userMarks", mapToJsonObject(userMarks));
        root.put("notes", mapToJsonObject(notes));
        root.put("tags", mapToJsonObject(tags));
        root.put("tagMaps", mapToJsonObject(tagMaps));
        root.put("bookmarks", mapToJsonObject(bookmarks));
        root.put("inputFields", mapToJsonObject(inputFields));
        root.put("extraColors", mapToJsonObject(extraColors));
        if (bibleReading != null) {
            root.put("bibleReading", bibleReading);
        }

        JSONObject tombObj = new JSONObject();
        for (Map.Entry<String, String> e : tombstones.entrySet()) {
            tombObj.put(e.getKey(), e.getValue());
        }
        root.put("tombstones", tombObj);
        return root;
    }

    public static UserDataSnapshot fromJson(String raw) {
        UserDataSnapshot snap = new UserDataSnapshot();
        if (raw == null || raw.trim().isEmpty()) {
            return snap;
        }
        try {
            JSONObject root = new JSONObject(raw);
            readObjectMap(root.optJSONObject("userMarks"), snap.userMarks);
            readObjectMap(root.optJSONObject("notes"), snap.notes);
            readObjectMap(root.optJSONObject("tags"), snap.tags);
            readObjectMap(root.optJSONObject("tagMaps"), snap.tagMaps);
            readObjectMap(root.optJSONObject("bookmarks"), snap.bookmarks);
            readObjectMap(root.optJSONObject("inputFields"), snap.inputFields);
            readObjectMap(root.optJSONObject("extraColors"), snap.extraColors);
            snap.bibleReading = root.optJSONObject("bibleReading");

            JSONObject tombObj = root.optJSONObject("tombstones");
            if (tombObj != null) {
                Iterator<String> keys = tombObj.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    String v = tombObj.optString(k, "");
                    if (!v.isEmpty()) {
                        snap.tombstones.put(k, v);
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to parse sync JSON snapshot", t);
        }
        return snap;
    }

    private static JSONObject mapToJsonObject(Map<String, JSONObject> map) throws Exception {
        JSONObject obj = new JSONObject();
        for (Map.Entry<String, JSONObject> e : map.entrySet()) {
            obj.put(e.getKey(), e.getValue());
        }
        return obj;
    }

    private static void readObjectMap(JSONObject src, Map<String, JSONObject> dest) {
        if (src == null) return;
        Iterator<String> keys = src.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            JSONObject v = src.optJSONObject(k);
            if (v != null) {
                dest.put(k, v);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Read Local userData.db + Extra Highlight Colors
    // -------------------------------------------------------------------------

    public static UserDataSnapshot readFromLocal(Context context, File dbFile) throws Exception {
        UserDataSnapshot snap = new UserDataSnapshot();
        if (dbFile == null || !dbFile.isFile()) {
            return snap;
        }

        SQLiteDatabase db = SQLiteDatabase.openDatabase(
                dbFile.getAbsolutePath(),
                null,
                SQLiteDatabase.OPEN_READONLY
        );
        try {
            Map<Long, JSONObject> locById = readLocationsById(db);
            Map<Long, String> locKeyById = new HashMap<>();
            for (Map.Entry<Long, JSONObject> e : locById.entrySet()) {
                locKeyById.put(e.getKey(), locationNaturalKey(e.getValue()));
            }

            // 1. UserMarks + BlockRanges
            Map<Long, String> userMarkGuidById = new HashMap<>();
            Map<Long, JSONArray> rangesByUserMarkId = readBlockRangesByUserMarkId(db);
            try (Cursor c = db.rawQuery(
                    "SELECT UserMarkId, ColorIndex, LocationId, StyleIndex, UserMarkGuid, Version FROM UserMark",
                    null
            )) {
                while (c.moveToNext()) {
                    long id = c.getLong(0);
                    int colorIndex = c.getInt(1);
                    long locId = c.getLong(2);
                    int styleIndex = c.getInt(3);
                    String guid = c.getString(4);
                    int version = c.getInt(5);
                    JSONObject loc = locById.get(locId);
                    if (guid == null || guid.isEmpty() || loc == null) continue;

                    userMarkGuidById.put(id, guid);
                    JSONObject um = new JSONObject();
                    um.put("guid", guid);
                    um.put("colorIndex", colorIndex);
                    um.put("styleIndex", styleIndex);
                    um.put("version", version);
                    um.put("location", loc);
                    JSONArray ranges = rangesByUserMarkId.get(id);
                    um.put("ranges", ranges != null ? ranges : new JSONArray());
                    snap.userMarks.put(guid, um);
                }
            }

            // 2. Notes
            Map<Long, String> noteGuidById = new HashMap<>();
            try (Cursor c = db.rawQuery(
                    "SELECT NoteId, Guid, UserMarkId, LocationId, Title, Content, LastModified, Created, BlockType, BlockIdentifier FROM Note",
                    null
            )) {
                while (c.moveToNext()) {
                    long id = c.getLong(0);
                    String guid = c.getString(1);
                    if (guid == null || guid.isEmpty()) continue;
                    noteGuidById.put(id, guid);

                    JSONObject note = new JSONObject();
                    note.put("guid", guid);
                    if (!c.isNull(2)) {
                        String umGuid = userMarkGuidById.get(c.getLong(2));
                        if (umGuid != null) note.put("userMarkGuid", umGuid);
                    }
                    if (!c.isNull(3)) {
                        JSONObject loc = locById.get(c.getLong(3));
                        if (loc != null) note.put("location", loc);
                    }
                    if (!c.isNull(4)) note.put("title", c.getString(4));
                    if (!c.isNull(5)) note.put("content", c.getString(5));
                    note.put("lastModified", c.getString(6));
                    note.put("created", c.getString(7));
                    note.put("blockType", c.getInt(8));
                    if (!c.isNull(9)) note.put("blockIdentifier", c.getInt(9));
                    snap.notes.put(guid, note);
                }
            }

            // 3. Tags (Type 0=Favorites, 1=Note Tags; skip Type 2=Playlists to avoid breaking local media)
            Map<Long, String> tagKeyById = new HashMap<>();
            try (Cursor c = db.rawQuery(
                    "SELECT TagId, Type, Name FROM Tag WHERE Type IN (0, 1)",
                    null
            )) {
                while (c.moveToNext()) {
                    long id = c.getLong(0);
                    int type = c.getInt(1);
                    String name = c.getString(2);
                    if (name == null || name.isEmpty()) continue;
                    String key = type + "|" + name;
                    tagKeyById.put(id, key);
                    JSONObject tag = new JSONObject();
                    tag.put("type", type);
                    tag.put("name", name);
                    snap.tags.put(key, tag);
                }
            }

            // 4. TagMaps for Note tags and Favorites (Location)
            try (Cursor c = db.rawQuery(
                    "SELECT TagId, NoteId, LocationId, Position FROM TagMap WHERE PlaylistItemId IS NULL",
                    null
            )) {
                while (c.moveToNext()) {
                    long tagId = c.getLong(0);
                    String tagKey = tagKeyById.get(tagId);
                    if (tagKey == null) continue;
                    int position = c.getInt(3);

                    if (!c.isNull(1)) {
                        String noteGuid = noteGuidById.get(c.getLong(1));
                        if (noteGuid == null) continue;
                        String mapKey = tagKey + "|N|" + noteGuid;
                        JSONObject tm = new JSONObject();
                        tm.put("tagKey", tagKey);
                        tm.put("noteGuid", noteGuid);
                        tm.put("position", position);
                        snap.tagMaps.put(mapKey, tm);
                    } else if (!c.isNull(2)) {
                        long locId = c.getLong(2);
                        JSONObject loc = locById.get(locId);
                        String locKey = locKeyById.get(locId);
                        if (loc == null || locKey == null) continue;
                        String mapKey = tagKey + "|L|" + locKey;
                        JSONObject tm = new JSONObject();
                        tm.put("tagKey", tagKey);
                        tm.put("location", loc);
                        tm.put("position", position);
                        snap.tagMaps.put(mapKey, tm);
                    }
                }
            }

            // 5. Bookmarks
            try (Cursor c = db.rawQuery(
                    "SELECT LocationId, PublicationLocationId, Slot, Title, Snippet, BlockType, BlockIdentifier FROM Bookmark",
                    null
            )) {
                while (c.moveToNext()) {
                    JSONObject loc = locById.get(c.getLong(0));
                    JSONObject pubLoc = locById.get(c.getLong(1));
                    String pubKey = locKeyById.get(c.getLong(1));
                    if (loc == null || pubLoc == null || pubKey == null) continue;
                    int slot = c.getInt(2);
                    String key = pubKey + "|" + slot;

                    JSONObject bm = new JSONObject();
                    bm.put("location", loc);
                    bm.put("pubLocation", pubLoc);
                    bm.put("slot", slot);
                    bm.put("title", c.getString(3));
                    if (!c.isNull(4)) bm.put("snippet", c.getString(4));
                    bm.put("blockType", c.getInt(5));
                    if (!c.isNull(6)) bm.put("blockIdentifier", c.getInt(6));
                    snap.bookmarks.put(key, bm);
                }
            }

            // 6. InputFields
            try (Cursor c = db.rawQuery(
                    "SELECT LocationId, TextTag, Value FROM InputField",
                    null
            )) {
                while (c.moveToNext()) {
                    long locId = c.getLong(0);
                    JSONObject loc = locById.get(locId);
                    String locKey = locKeyById.get(locId);
                    String textTag = c.getString(1);
                    String value = c.getString(2);
                    if (loc == null || locKey == null || textTag == null) continue;
                    String key = locKey + "|" + textTag;

                    JSONObject inf = new JSONObject();
                    inf.put("location", loc);
                    inf.put("textTag", textTag);
                    inf.put("value", value != null ? value : "");
                    snap.inputFields.put(key, inf);
                }
            }
        } finally {
            db.close();
        }

        // 7. Morphe Extra Highlight Colors
        try {
            SharedPreferences p = context.getApplicationContext()
                    .getSharedPreferences(EXTRA_COLORS_PREFS, Context.MODE_PRIVATE);
            for (Map.Entry<String, ?> entry : p.getAll().entrySet()) {
                String k = entry.getKey();
                if (k != null && k.startsWith(EXTRA_COLORS_KEY_PREFIX) && entry.getValue() instanceof Integer) {
                    String guid = k.substring(EXTRA_COLORS_KEY_PREFIX.length());
                    int colorId = (Integer) entry.getValue();
                    if (colorId >= 7 && colorId <= 18) {
                        JSONObject ec = new JSONObject();
                        ec.put("guid", guid);
                        ec.put("colorId", colorId);
                        snap.extraColors.put(guid, ec);
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        try {
            snap.bibleReading = app.jwlibrary.extension.bibletracker.BibleReadingStore.exportJson(context);
        } catch (Throwable ignored) {
        }

        return snap;
    }

    private static Map<Long, JSONObject> readLocationsById(SQLiteDatabase db) throws Exception {
        Map<Long, JSONObject> map = new HashMap<>();
        try (Cursor c = db.rawQuery(
                "SELECT LocationId, BookNumber, ChapterNumber, DocumentId, Track, IssueTagNumber, KeySymbol, MepsLanguage, Type, Title, Specialty, Edition FROM Location",
                null
        )) {
            while (c.moveToNext()) {
                long id = c.getLong(0);
                JSONObject loc = new JSONObject();
                if (!c.isNull(1)) loc.put("bookNumber", c.getInt(1));
                if (!c.isNull(2)) loc.put("chapterNumber", c.getInt(2));
                if (!c.isNull(3)) loc.put("documentId", c.getInt(3));
                if (!c.isNull(4)) loc.put("track", c.getInt(4));
                loc.put("issueTagNumber", c.getInt(5));
                if (!c.isNull(6)) loc.put("keySymbol", c.getString(6));
                if (!c.isNull(7)) loc.put("mepsLanguage", c.getInt(7));
                loc.put("type", c.getInt(8));
                if (!c.isNull(9)) loc.put("title", c.getString(9));
                if (!c.isNull(10)) loc.put("specialty", c.getString(10));
                if (!c.isNull(11)) loc.put("edition", c.getString(11));
                map.put(id, loc);
            }
        }
        return map;
    }

    private static Map<Long, JSONArray> readBlockRangesByUserMarkId(SQLiteDatabase db) throws Exception {
        Map<Long, JSONArray> map = new HashMap<>();
        try (Cursor c = db.rawQuery(
                "SELECT UserMarkId, BlockType, Identifier, StartToken, EndToken FROM BlockRange ORDER BY BlockType, Identifier, StartToken, EndToken",
                null
        )) {
            while (c.moveToNext()) {
                long umId = c.getLong(0);
                JSONArray arr = map.get(umId);
                if (arr == null) {
                    arr = new JSONArray();
                    map.put(umId, arr);
                }
                JSONObject br = new JSONObject();
                br.put("blockType", c.getInt(1));
                br.put("identifier", c.getInt(2));
                if (!c.isNull(3)) br.put("startToken", c.getInt(3));
                if (!c.isNull(4)) br.put("endToken", c.getInt(4));
                arr.put(br);
            }
        }
        return map;
    }

    public static String locationNaturalKey(JSONObject loc) {
        if (loc == null) return "";
        return loc.optInt("type", 0)
                + ":" + loc.optString("keySymbol", "")
                + ":" + loc.optInt("issueTagNumber", 0)
                + ":" + (loc.has("mepsLanguage") ? String.valueOf(loc.optInt("mepsLanguage")) : "")
                + ":" + (loc.has("bookNumber") ? String.valueOf(loc.optInt("bookNumber")) : "")
                + ":" + (loc.has("chapterNumber") ? String.valueOf(loc.optInt("chapterNumber")) : "")
                + ":" + (loc.has("documentId") ? String.valueOf(loc.optInt("documentId")) : "")
                + ":" + (loc.has("track") ? String.valueOf(loc.optInt("track")) : "")
                + ":" + loc.optString("specialty", "")
                + ":" + loc.optString("edition", "");
    }

    // -------------------------------------------------------------------------
    // 3-Way Merge Engine (Additions + LWW Edits + Tombstone Deletions)
    // -------------------------------------------------------------------------

    public static MergeResult merge(
            UserDataSnapshot local,
            UserDataSnapshot remote,
            UserDataSnapshot baseline
    ) {
        UserDataSnapshot merged = new UserDataSnapshot();
        String now = nowUtcIso();
        int[] counts = new int[2]; // [0] = pulledCount (local changes), [1] = pushedCount (remote changes)

        // Start with union of remote tombstones and baseline tombstones (newest timestamp wins).
        merged.tombstones.putAll(remote.tombstones);
        for (Map.Entry<String, String> e : baseline.tombstones.entrySet()) {
            String cur = merged.tombstones.get(e.getKey());
            if (cur == null || e.getValue().compareTo(cur) > 0) {
                merged.tombstones.put(e.getKey(), e.getValue());
            }
        }

        mergeCollection("um:", local.userMarks, remote.userMarks, baseline.userMarks, merged.userMarks, merged.tombstones, now, false, counts);
        mergeCollection("note:", local.notes, remote.notes, baseline.notes, merged.notes, merged.tombstones, now, true, counts);
        mergeCollection("tag:", local.tags, remote.tags, baseline.tags, merged.tags, merged.tombstones, now, false, counts);
        mergeCollection("tm:", local.tagMaps, remote.tagMaps, baseline.tagMaps, merged.tagMaps, merged.tombstones, now, false, counts);
        mergeCollection("bm:", local.bookmarks, remote.bookmarks, baseline.bookmarks, merged.bookmarks, merged.tombstones, now, false, counts);
        mergeCollection("if:", local.inputFields, remote.inputFields, baseline.inputFields, merged.inputFields, merged.tombstones, now, false, counts);
        mergeCollection("ec:", local.extraColors, remote.extraColors, baseline.extraColors, merged.extraColors, merged.tombstones, now, false, counts);

        // Union Bible reading tracker chapters & streak.
        merged.bibleReading = mergeBibleReadingJson(local.bibleReading, remote.bibleReading, counts);

        // Prune tombstones older than 90 days.
        pruneOldTombstones(merged.tombstones);

        boolean localChanged = counts[0] > 0;
        boolean remoteChanged = counts[1] > 0 || remote.isEmpty();
        return new MergeResult(merged, counts[0], counts[1], localChanged, remoteChanged);
    }

    private static JSONObject mergeBibleReadingJson(JSONObject localBr, JSONObject remoteBr, int[] counts) {
        if (localBr == null && remoteBr == null) return null;
        try {
            java.util.Set<String> localSet = new java.util.LinkedHashSet<>();
            java.util.Set<String> remoteSet = new java.util.LinkedHashSet<>();
            if (localBr != null && localBr.optJSONArray("readChapters") != null) {
                org.json.JSONArray a = localBr.optJSONArray("readChapters");
                for (int i = 0; i < a.length(); i++) {
                    String s = a.optString(i, "");
                    if (!s.isEmpty()) localSet.add(s);
                }
            }
            if (remoteBr != null && remoteBr.optJSONArray("readChapters") != null) {
                org.json.JSONArray a = remoteBr.optJSONArray("readChapters");
                for (int i = 0; i < a.length(); i++) {
                    String s = a.optString(i, "");
                    if (!s.isEmpty()) remoteSet.add(s);
                }
            }
            java.util.Set<String> union = new java.util.LinkedHashSet<>(localSet);
            union.addAll(remoteSet);
            if (union.size() > localSet.size()) counts[0] += (union.size() - localSet.size());
            if (union.size() > remoteSet.size()) counts[1] += (union.size() - remoteSet.size());

            org.json.JSONArray arr = new org.json.JSONArray();
            for (String s : union) arr.put(s);
            String localYmd = localBr != null ? localBr.optString("lastReadYmd", "") : "";
            String remoteYmd = remoteBr != null ? remoteBr.optString("lastReadYmd", "") : "";
            int localStreak = localBr != null ? localBr.optInt("streakDays", 0) : 0;
            int remoteStreak = remoteBr != null ? remoteBr.optInt("streakDays", 0) : 0;
            String bestYmd = remoteYmd.compareTo(localYmd) > 0 ? remoteYmd : localYmd;
            int bestStreak = Math.max(localStreak, remoteStreak);

            JSONObject out = new JSONObject();
            out.put("readChapters", arr);
            out.put("streakDays", bestStreak);
            out.put("lastReadYmd", bestYmd);
            return out;
        } catch (Throwable ignored) {
            return localBr != null ? localBr : remoteBr;
        }
    }

    private static void mergeCollection(
            String tombPrefix,
            Map<String, JSONObject> localMap,
            Map<String, JSONObject> remoteMap,
            Map<String, JSONObject> baseMap,
            Map<String, JSONObject> outMap,
            Map<String, String> tombstones,
            String nowIso,
            boolean hasLastModified,
            int[] counts
    ) {
        Set<String> allKeys = new HashSet<>();
        allKeys.addAll(localMap.keySet());
        allKeys.addAll(remoteMap.keySet());
        allKeys.addAll(baseMap.keySet());

        for (String key : allKeys) {
            String tombKey = tombPrefix + key;
            JSONObject loc = localMap.get(key);
            JSONObject rem = remoteMap.get(key);
            JSONObject base = baseMap.get(key);
            String tombAt = tombstones.get(tombKey);

            if (loc != null && rem != null) {
                if (canonicalEquals(loc, rem)) {
                    outMap.put(key, loc);
                    tombstones.remove(tombKey);
                } else {
                    boolean locChanged = base == null || !canonicalEquals(loc, base);
                    boolean remChanged = base == null || !canonicalEquals(rem, base);
                    if (locChanged && !remChanged) {
                        outMap.put(key, loc);
                        counts[1]++;
                    } else if (remChanged && !locChanged) {
                        outMap.put(key, rem);
                        counts[0]++;
                    } else {
                        // Both changed (or first merge without baseline): Last-Write-Wins!
                        JSONObject winner = pickNewer(loc, rem, hasLastModified);
                        outMap.put(key, winner);
                        if (winner == rem) {
                            counts[0]++;
                        } else {
                            counts[1]++;
                        }
                    }
                    tombstones.remove(tombKey);
                }
            } else if (loc != null) {
                // Present locally, missing remotely.
                if (base != null && tombAt != null) {
                    // Deleted on another device since our last sync.
                    if (hasLastModified && loc.optString("lastModified", "").compareTo(tombAt) > 0) {
                        // Local edit happened AFTER remote deletion -> keep local edit.
                        outMap.put(key, loc);
                        tombstones.remove(tombKey);
                        counts[1]++;
                    } else {
                        // Propagate remote deletion to local.
                        counts[0]++;
                    }
                } else if (base != null && !remoteMap.isEmpty()) {
                    // Was in baseline, missing in non-empty remote (deleted remotely without tombstone).
                    counts[0]++;
                } else {
                    // Newly added locally (or first sync with empty remote) -> push to remote!
                    outMap.put(key, loc);
                    tombstones.remove(tombKey);
                    counts[1]++;
                }
            } else if (rem != null) {
                // Present remotely, missing locally.
                if (base != null) {
                    // Was in our baseline, now missing locally -> THIS device deleted it!
                    if (hasLastModified && rem.optString("lastModified", "").compareTo(nowIso) > 0) {
                        outMap.put(key, rem);
                        counts[0]++;
                    } else {
                        tombstones.put(tombKey, nowIso);
                        counts[1]++;
                    }
                } else if (tombAt != null) {
                    // Already tombstoned.
                    if (hasLastModified && rem.optString("lastModified", "").compareTo(tombAt) > 0) {
                        outMap.put(key, rem);
                        tombstones.remove(tombKey);
                        counts[0]++;
                    }
                } else {
                    // Newly added on another device -> pull to local!
                    outMap.put(key, rem);
                    counts[0]++;
                }
            } else {
                // Missing in both local and remote (was in baseline -> both deleted).
                if (tombAt == null) {
                    tombstones.put(tombKey, nowIso);
                }
            }
        }
    }

    private static JSONObject pickNewer(JSONObject loc, JSONObject rem, boolean hasLastModified) {
        if (hasLastModified) {
            String locMod = loc.optString("lastModified", "");
            String remMod = rem.optString("lastModified", "");
            int cmp = remMod.compareTo(locMod);
            if (cmp > 0) return rem;
            if (cmp < 0) return loc;
        }
        return loc;
    }

    private static boolean canonicalEquals(JSONObject a, JSONObject b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        return canonicalString(a).equals(canonicalString(b));
    }

    private static String canonicalString(Object val) {
        if (val == null || val == JSONObject.NULL) return "null";
        if (val instanceof JSONObject) {
            JSONObject obj = (JSONObject) val;
            List<String> keys = new ArrayList<>();
            Iterator<String> it = obj.keys();
            while (it.hasNext()) keys.add(it.next());
            Collections.sort(keys);
            StringBuilder sb = new StringBuilder("{");
            for (int i = 0; i < keys.size(); i++) {
                if (i > 0) sb.append(',');
                String k = keys.get(i);
                sb.append(k).append(':').append(canonicalString(obj.opt(k)));
            }
            sb.append('}');
            return sb.toString();
        }
        if (val instanceof JSONArray) {
            JSONArray arr = (JSONArray) val;
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < arr.length(); i++) {
                if (i > 0) sb.append(',');
                sb.append(canonicalString(arr.opt(i)));
            }
            sb.append(']');
            return sb.toString();
        }
        return String.valueOf(val);
    }

    private static void pruneOldTombstones(Map<String, String> tombstones) {
        long cutoff = System.currentTimeMillis() - TOMBSTONE_RETENTION_MS;
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        Iterator<Map.Entry<String, String>> it = tombstones.entrySet().iterator();
        while (it.hasNext()) {
            try {
                Date d = fmt.parse(it.next().getValue());
                if (d != null && d.getTime() < cutoff) {
                    it.remove();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    // -------------------------------------------------------------------------
    // Atomic Apply Merged Snapshot to Local userData.db + Extra Highlight Colors
    // -------------------------------------------------------------------------

    public static void applyToLocal(Context context, File dbFile, UserDataSnapshot merged) throws Exception {
        if (dbFile == null || !dbFile.isFile()) {
            return;
        }

        SQLiteDatabase db = SQLiteDatabase.openDatabase(
                dbFile.getAbsolutePath(),
                null,
                SQLiteDatabase.OPEN_READWRITE
        );
        try {
            db.beginTransactionNonExclusive();
            try {
                // Build map of existing locations by natural key.
                Map<String, Long> locIdByKey = new HashMap<>();
                for (Map.Entry<Long, JSONObject> e : readLocationsById(db).entrySet()) {
                    locIdByKey.put(locationNaturalKey(e.getValue()), e.getKey());
                }

                // 1. Sync Tags (Type 0 & 1 only; leave Type 2 Playlists untouched).
                Map<String, Long> tagIdByKey = new HashMap<>();
                try (Cursor c = db.rawQuery("SELECT TagId, Type, Name FROM Tag WHERE Type IN (0, 1)", null)) {
                    while (c.moveToNext()) {
                        tagIdByKey.put(c.getInt(1) + "|" + c.getString(2), c.getLong(0));
                    }
                }
                for (Map.Entry<String, JSONObject> e : merged.tags.entrySet()) {
                    if (!tagIdByKey.containsKey(e.getKey())) {
                        ContentValues cv = new ContentValues();
                        cv.put("Type", e.getValue().optInt("type", 1));
                        cv.put("Name", e.getValue().optString("name", ""));
                        long id = db.insertWithOnConflict("Tag", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
                        if (id > 0) tagIdByKey.put(e.getKey(), id);
                    }
                }
                // Remove deleted Note tags (Type=1) that are no longer in merged.tags.
                for (Map.Entry<String, Long> e : new ArrayList<>(tagIdByKey.entrySet())) {
                    if (e.getKey().startsWith("1|") && !merged.tags.containsKey(e.getKey())) {
                        db.delete("TagMap", "TagId=?", new String[]{String.valueOf(e.getValue())});
                        db.delete("Tag", "TagId=?", new String[]{String.valueOf(e.getValue())});
                        tagIdByKey.remove(e.getKey());
                    }
                }

                // 2. Sync UserMarks + BlockRanges.
                Map<String, Long> umIdByGuid = new HashMap<>();
                try (Cursor c = db.rawQuery("SELECT UserMarkId, UserMarkGuid FROM UserMark", null)) {
                    while (c.moveToNext()) {
                        umIdByGuid.put(c.getString(1), c.getLong(0));
                    }
                }
                // Delete removed UserMarks (detach Note.UserMarkId first, delete BlockRange, then UserMark).
                for (Map.Entry<String, Long> e : new ArrayList<>(umIdByGuid.entrySet())) {
                    if (!merged.userMarks.containsKey(e.getKey())) {
                        String idStr = String.valueOf(e.getValue());
                        ContentValues nullUm = new ContentValues();
                        nullUm.putNull("UserMarkId");
                        db.update("Note", nullUm, "UserMarkId=?", new String[]{idStr});
                        db.delete("BlockRange", "UserMarkId=?", new String[]{idStr});
                        db.delete("UserMark", "UserMarkId=?", new String[]{idStr});
                        umIdByGuid.remove(e.getKey());
                    }
                }
                // Upsert merged UserMarks & BlockRanges.
                for (Map.Entry<String, JSONObject> e : merged.userMarks.entrySet()) {
                    String guid = e.getKey();
                    JSONObject um = e.getValue();
                    long locId = ensureLocation(db, locIdByKey, um.optJSONObject("location"));
                    if (locId <= 0) continue;

                    Long existingId = umIdByGuid.get(guid);
                    ContentValues cv = new ContentValues();
                    cv.put("ColorIndex", um.optInt("colorIndex", 1));
                    cv.put("LocationId", locId);
                    cv.put("StyleIndex", um.optInt("styleIndex", 0));
                    cv.put("UserMarkGuid", guid);
                    cv.put("Version", um.optInt("version", 1));

                    long umId;
                    if (existingId != null) {
                        db.update("UserMark", cv, "UserMarkId=?", new String[]{String.valueOf(existingId)});
                        umId = existingId;
                    } else {
                        umId = db.insert("UserMark", null, cv);
                        if (umId <= 0) continue;
                        umIdByGuid.put(guid, umId);
                    }

                    // Replace BlockRanges for this UserMark cleanly.
                    db.delete("BlockRange", "UserMarkId=?", new String[]{String.valueOf(umId)});
                    JSONArray ranges = um.optJSONArray("ranges");
                    if (ranges != null) {
                        for (int i = 0; i < ranges.length(); i++) {
                            JSONObject br = ranges.optJSONObject(i);
                            if (br == null) continue;
                            ContentValues bcv = new ContentValues();
                            bcv.put("BlockType", br.optInt("blockType", 1));
                            bcv.put("Identifier", br.optInt("identifier", 0));
                            if (br.has("startToken")) bcv.put("StartToken", br.optInt("startToken"));
                            if (br.has("endToken")) bcv.put("EndToken", br.optInt("endToken"));
                            bcv.put("UserMarkId", umId);
                            db.insert("BlockRange", null, bcv);
                        }
                    }
                }

                // 3. Sync Notes.
                Map<String, Long> noteIdByGuid = new HashMap<>();
                try (Cursor c = db.rawQuery("SELECT NoteId, Guid FROM Note", null)) {
                    while (c.moveToNext()) {
                        noteIdByGuid.put(c.getString(1), c.getLong(0));
                    }
                }
                for (Map.Entry<String, Long> e : new ArrayList<>(noteIdByGuid.entrySet())) {
                    if (!merged.notes.containsKey(e.getKey())) {
                        String idStr = String.valueOf(e.getValue());
                        db.delete("TagMap", "NoteId=?", new String[]{idStr});
                        db.delete("Note", "NoteId=?", new String[]{idStr});
                        noteIdByGuid.remove(e.getKey());
                    }
                }
                for (Map.Entry<String, JSONObject> e : merged.notes.entrySet()) {
                    String guid = e.getKey();
                    JSONObject note = e.getValue();
                    ContentValues cv = new ContentValues();
                    cv.put("Guid", guid);
                    String umGuid = note.optString("userMarkGuid", "");
                    if (!umGuid.isEmpty() && umIdByGuid.containsKey(umGuid)) {
                        cv.put("UserMarkId", umIdByGuid.get(umGuid));
                    } else {
                        cv.putNull("UserMarkId");
                    }
                    JSONObject loc = note.optJSONObject("location");
                    if (loc != null) {
                        long locId = ensureLocation(db, locIdByKey, loc);
                        if (locId > 0) cv.put("LocationId", locId); else cv.putNull("LocationId");
                    } else {
                        cv.putNull("LocationId");
                    }
                    if (note.has("title")) cv.put("Title", note.optString("title")); else cv.putNull("Title");
                    if (note.has("content")) cv.put("Content", note.optString("content")); else cv.putNull("Content");
                    cv.put("LastModified", note.optString("lastModified", nowUtcIso()));
                    cv.put("Created", note.optString("created", nowUtcIso()));
                    cv.put("BlockType", note.optInt("blockType", 0));
                    if (note.has("blockIdentifier")) cv.put("BlockIdentifier", note.optInt("blockIdentifier")); else cv.putNull("BlockIdentifier");

                    Long existingId = noteIdByGuid.get(guid);
                    if (existingId != null) {
                        db.update("Note", cv, "NoteId=?", new String[]{String.valueOf(existingId)});
                    } else {
                        long newId = db.insert("Note", null, cv);
                        if (newId > 0) noteIdByGuid.put(guid, newId);
                    }
                }

                // 4. Sync TagMaps (Note tags & Favorites; preserve Playlist TagMaps where PlaylistItemId IS NOT NULL).
                db.delete("TagMap", "PlaylistItemId IS NULL", null);
                Map<Long, List<JSONObject>> tagMapsByTagId = new HashMap<>();
                for (JSONObject tm : merged.tagMaps.values()) {
                    Long tagId = tagIdByKey.get(tm.optString("tagKey", ""));
                    if (tagId == null) continue;
                    List<JSONObject> list = tagMapsByTagId.get(tagId);
                    if (list == null) {
                        list = new ArrayList<>();
                        tagMapsByTagId.put(tagId, list);
                    }
                    list.add(tm);
                }
                for (Map.Entry<Long, List<JSONObject>> entry : tagMapsByTagId.entrySet()) {
                    long tagId = entry.getKey();
                    List<JSONObject> list = entry.getValue();
                    Collections.sort(list, new Comparator<JSONObject>() {
                        @Override
                        public int compare(JSONObject a, JSONObject b) {
                            return Integer.compare(a.optInt("position", 0), b.optInt("position", 0));
                        }
                    });
                    int pos = 0;
                    for (JSONObject tm : list) {
                        ContentValues cv = new ContentValues();
                        cv.put("TagId", tagId);
                        cv.put("Position", pos);
                        if (tm.has("noteGuid")) {
                            Long noteId = noteIdByGuid.get(tm.optString("noteGuid", ""));
                            if (noteId == null) continue;
                            cv.put("NoteId", noteId);
                        } else if (tm.has("location")) {
                            long locId = ensureLocation(db, locIdByKey, tm.optJSONObject("location"));
                            if (locId <= 0) continue;
                            cv.put("LocationId", locId);
                        } else {
                            continue;
                        }
                        if (db.insertWithOnConflict("TagMap", null, cv, SQLiteDatabase.CONFLICT_IGNORE) > 0) {
                            pos++;
                        }
                    }
                }

                // 5. Sync Bookmarks.
                db.delete("Bookmark", null, null);
                for (JSONObject bm : merged.bookmarks.values()) {
                    long locId = ensureLocation(db, locIdByKey, bm.optJSONObject("location"));
                    long pubLocId = ensureLocation(db, locIdByKey, bm.optJSONObject("pubLocation"));
                    if (locId <= 0 || pubLocId <= 0) continue;
                    ContentValues cv = new ContentValues();
                    cv.put("LocationId", locId);
                    cv.put("PublicationLocationId", pubLocId);
                    cv.put("Slot", bm.optInt("slot", 0));
                    cv.put("Title", bm.optString("title", ""));
                    if (bm.has("snippet")) cv.put("Snippet", bm.optString("snippet"));
                    cv.put("BlockType", bm.optInt("blockType", 0));
                    if (bm.has("blockIdentifier")) cv.put("BlockIdentifier", bm.optInt("blockIdentifier"));
                    db.insertWithOnConflict("Bookmark", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                }

                // 6. Sync InputFields.
                db.delete("InputField", null, null);
                for (JSONObject inf : merged.inputFields.values()) {
                    long locId = ensureLocation(db, locIdByKey, inf.optJSONObject("location"));
                    if (locId <= 0) continue;
                    ContentValues cv = new ContentValues();
                    cv.put("LocationId", locId);
                    cv.put("TextTag", inf.optString("textTag", ""));
                    cv.put("Value", inf.optString("value", ""));
                    db.insertWithOnConflict("InputField", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                }

                // 7. Update LastModified timestamp.
                ContentValues lm = new ContentValues();
                lm.put("LastModified", nowUtcIso());
                if (db.update("LastModified", lm, null, null) == 0) {
                    db.insert("LastModified", null, lm);
                }

                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        } finally {
            db.close();
        }

        // 8. Sync Morphe Extra Highlight Colors.
        try {
            SharedPreferences p = context.getApplicationContext()
                    .getSharedPreferences(EXTRA_COLORS_PREFS, Context.MODE_PRIVATE);
            SharedPreferences.Editor editor = p.edit();
            for (String key : new ArrayList<>(p.getAll().keySet())) {
                if (key != null && key.startsWith(EXTRA_COLORS_KEY_PREFIX)) {
                    String guid = key.substring(EXTRA_COLORS_KEY_PREFIX.length());
                    if (!merged.extraColors.containsKey(guid)) {
                        editor.remove(key);
                    }
                }
            }
            for (Map.Entry<String, JSONObject> e : merged.extraColors.entrySet()) {
                int colorId = e.getValue().optInt("colorId", 0);
                if (colorId >= 7 && colorId <= 18) {
                    editor.putInt(EXTRA_COLORS_KEY_PREFIX + e.getKey(), colorId);
                }
            }
            editor.apply();
        } catch (Throwable ignored) {
        }

        if (merged.bibleReading != null) {
            try {
                app.jwlibrary.extension.bibletracker.BibleReadingStore.mergeFromJson(context, merged.bibleReading);
            } catch (Throwable ignored) {
            }
        }
    }

    private static long ensureLocation(SQLiteDatabase db, Map<String, Long> locIdByKey, JSONObject loc) {
        if (loc == null) return -1L;
        String key = locationNaturalKey(loc);
        Long existing = locIdByKey.get(key);
        if (existing != null && existing > 0) {
            return existing;
        }
        ContentValues cv = new ContentValues();
        if (loc.has("bookNumber")) cv.put("BookNumber", loc.optInt("bookNumber"));
        if (loc.has("chapterNumber")) cv.put("ChapterNumber", loc.optInt("chapterNumber"));
        if (loc.has("documentId")) cv.put("DocumentId", loc.optInt("documentId"));
        if (loc.has("track")) cv.put("Track", loc.optInt("track"));
        cv.put("IssueTagNumber", loc.optInt("issueTagNumber", 0));
        if (loc.has("keySymbol")) cv.put("KeySymbol", loc.optString("keySymbol"));
        if (loc.has("mepsLanguage")) cv.put("MepsLanguage", loc.optInt("mepsLanguage"));
        cv.put("Type", loc.optInt("type", 0));
        if (loc.has("title")) cv.put("Title", loc.optString("title"));
        if (loc.has("specialty")) cv.put("Specialty", loc.optString("specialty"));
        if (loc.has("edition")) cv.put("Edition", loc.optString("edition"));

        long id = db.insertWithOnConflict("Location", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
        if (id > 0) {
            locIdByKey.put(key, id);
            return id;
        }
        // If UNIQUE constraint already matched an existing row, re-read locations map.
        try {
            for (Map.Entry<Long, JSONObject> e : readLocationsById(db).entrySet()) {
                String k = locationNaturalKey(e.getValue());
                locIdByKey.put(k, e.getKey());
            }
            Long found = locIdByKey.get(key);
            return found != null ? found : -1L;
        } catch (Throwable ignored) {
            return -1L;
        }
    }
}
