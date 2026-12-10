package pt.avotuga.familia;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The cloud calls of family photo sync (Storage S1-S4, REST R1-R6) for one cloud address and key.
 * BLOCKING: photo executor only. Answers are classified by PhotoRules; nothing here logs the key,
 * the host, an elder id, a full path or a sender name.
 */
final class PhotoCloud implements PhotoJob.Cloud {
    private static final String T_CONTACTS = "elder_contacts";
    private static final String T_REMINDERS = "elder_reminders";
    private static final String COL_FACE = "photo_url";
    private static final String COL_BOX = "pillbox_photo_url";

    private final String base;
    private final String key;
    /** Server clock minus device clock, from the last answer with a Date header. */
    private static volatile long clockOffsetMs;
    private static volatile boolean clockKnown;

    PhotoCloud(String baseUrl, String key) {
        this.base = baseUrl;
        this.key = key;
    }

    /** Best estimate of the server's clock now (the device clock may be wrong). */
    static long serverNow() {
        return System.currentTimeMillis() + clockOffsetMs;
    }

    static boolean clockKnown() {
        return clockKnown;
    }

    private static PhotoHttp.Response noteClock(PhotoHttp.Response r) {
        if (r.serverDate > 0) {
            clockOffsetMs = r.serverDate - System.currentTimeMillis();
            clockKnown = true;
        }
        return r;
    }

    // ---- Storage -----------------------------------------------------------------------------
    private String objectUrl(String path) {
        return base + "/storage/v1/object/" + PhotoRules.BUCKET + "/" + path;
    }

    private static PhotoRules.Cat storageCat(PhotoHttp.Response r) {
        if (r.status >= 200 && r.status < 300) return PhotoRules.Cat.OK;
        PhotoRules.StorageError err = new PhotoRules.StorageError(false, null, null);
        try {
            String t = r.text().trim();
            if (t.startsWith("{")) {
                JSONObject o = new JSONObject(t);
                err = new PhotoRules.StorageError(true, o.isNull("code") ? null : o.optString("code", null),
                        o.isNull("message") ? null : o.optString("message", null));
            }
        } catch (JSONException ignored) {
            // not JSON: OFFLINE below
        }
        return PhotoRules.classifyStorage(r.status, err);
    }

    @Override
    public PhotoJob.Result upload(String path, byte[] jpeg) {
        PhotoHttp.Response r = noteClock(PhotoHttp.request(objectUrl(path), key, "POST", PhotoHttp.uploadHeaders(),
                jpeg, PhotoHttp.MAX_JSON_BYTES));
        return new PhotoJob.Result(storageCat(r), r.serverDate, 0, false);
    }

    @Override
    public PhotoJob.Result deleteFile(String path) {
        PhotoHttp.Response r = noteClock(PhotoHttp.request(objectUrl(path), key, "DELETE", null, null, PhotoHttp.MAX_JSON_BYTES));
        return new PhotoJob.Result(storageCat(r), r.serverDate, 0, false);
    }

    /** S2 answer: the bytes when cat is OK. A content rejection is cat BAD_TYPE. */
    static final class Download {
        final PhotoRules.Cat cat;
        final byte[] bytes;

        Download(PhotoRules.Cat cat, byte[] bytes) {
            this.cat = cat;
            this.bytes = bytes;
        }
    }

    /** S2 with the download rules: identity only, at most MAX_FILE_BYTES, JPEG magic bytes. */
    Download download(String path) {
        String url = base + "/storage/v1/object/authenticated/" + PhotoRules.BUCKET + "/" + path;
        PhotoHttp.Response r = noteClock(PhotoHttp.request(url, key, "GET", null, null, PhotoRules.MAX_FILE_BYTES));
        if (r.status == 0) return new Download(PhotoRules.Cat.OFFLINE, null);
        if (r.encoded || r.overCap) return new Download(PhotoRules.Cat.BAD_TYPE, null);
        PhotoRules.Cat cat = storageCat(r);
        if (cat != PhotoRules.Cat.OK) return new Download(cat, null);
        if (!PhotoRules.isJpegMagic(r.body)) return new Download(PhotoRules.Cat.BAD_TYPE, null);
        return new Download(PhotoRules.Cat.OK, r.body);
    }

    /** S4 of one folder; ok false on any failure or a body that is not an array. */
    PhotoRules.Read<PhotoRules.Listed> list(String elderId, String kind, long[] serverDateOut) {
        String body = "{\"prefix\":\"" + elderId + "/" + kind + "\",\"limit\":1000,\"offset\":0,"
                + "\"sortBy\":{\"column\":\"name\",\"order\":\"asc\"}}";
        Map<String, String> h = new HashMap<>();
        h.put("Content-Type", "application/json");
        PhotoHttp.Response r = noteClock(PhotoHttp.request(base + "/storage/v1/object/list/" + PhotoRules.BUCKET,
                key, "POST", h, body.getBytes(StandardCharsets.UTF_8), PhotoHttp.MAX_JSON_BYTES));
        if (r.serverDate > 0 && serverDateOut != null) serverDateOut[0] = Math.max(serverDateOut[0], r.serverDate);
        JSONArray a = array(r);
        if (a == null) return new PhotoRules.Read<>(false, null);
        List<PhotoRules.Listed> items = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            String id = o.isNull("id") ? null : o.optString("id", null);
            String name = o.isNull("name") ? null : o.optString("name", null);
            long created = o.isNull("created_at") ? 0 : Models.parseTimestamp(o.optString("created_at", ""));
            items.add(new PhotoRules.Listed(name, id, created));
        }
        return new PhotoRules.Read<>(true, items);
    }

    // ---- REST --------------------------------------------------------------------------------
    private PhotoHttp.Response rest(String method, String pathAndQuery, String json, String prefer) {
        Map<String, String> h = new HashMap<>();
        h.put("Accept", "application/json");
        if (json != null) h.put("Content-Type", "application/json");
        if (prefer != null) h.put("Prefer", prefer);
        byte[] body = json == null ? null : json.getBytes(StandardCharsets.UTF_8);
        return noteClock(PhotoHttp.request(base + "/rest/v1/" + pathAndQuery, key, method, h, body, PhotoHttp.MAX_JSON_BYTES));
    }

    private static String restCode(PhotoHttp.Response r) {
        try {
            String t = r.text().trim();
            if (t.startsWith("{")) {
                JSONObject o = new JSONObject(t);
                return o.isNull("code") ? "" : o.optString("code", "");
            }
        } catch (JSONException ignored) {
            // not JSON
        }
        return "";
    }

    private static PhotoRules.Cat restCat(PhotoHttp.Response r, PhotoRules.Cat checkCat) {
        if (r.overCap) return PhotoRules.Cat.OFFLINE;
        return PhotoRules.classifyRest(r.status, restCode(r), checkCat);
    }

    private static JSONArray array(PhotoHttp.Response r) {
        if (r.status < 200 || r.status >= 300 || r.overCap || r.encoded) return null;
        try {
            String t = r.text().trim();
            return t.startsWith("[") ? new JSONArray(t) : null;
        } catch (JSONException e) {
            return null;
        }
    }

    private static String enc(String v) {
        return CloudClient.enc(v);
    }

    @Override
    public PhotoJob.Result link(String kind, String rowId, String elderId, String path) {
        String table = PhotoRules.KIND_CONTACTS.equals(kind) ? T_CONTACTS : T_REMINDERS;
        String col = PhotoRules.KIND_CONTACTS.equals(kind) ? COL_FACE : COL_BOX;
        JSONObject body = new JSONObject();
        try {
            body.put(col, path == null ? JSONObject.NULL : path);
        } catch (JSONException e) {
            return PhotoJob.Result.of(PhotoRules.Cat.BAD_PATH);
        }
        PhotoHttp.Response r = rest("PATCH", table + "?id=eq." + enc(rowId) + "&elder_id=eq." + enc(elderId) + "&select=id",
                body.toString(), "return=representation");
        PhotoRules.Cat cat = restCat(r, PhotoRules.Cat.BAD_PATH);
        if (cat != PhotoRules.Cat.OK) return new PhotoJob.Result(cat, r.serverDate, 0, false);
        JSONArray a = array(r);
        if (a == null) return new PhotoJob.Result(PhotoRules.Cat.OFFLINE, r.serverDate, 0, false);
        return new PhotoJob.Result(a.length() > 0 ? PhotoRules.Cat.OK : PhotoRules.Cat.ROW_MISSING, r.serverDate, 0, false);
    }

    @Override
    public PhotoJob.Result addAlbumRow(String uuid, String elderId, String sender) {
        JSONObject body = new JSONObject();
        try {
            body.put("id", uuid);
            body.put("elder_id", elderId);
            body.put("sender_name", sender == null ? "" : sender);
        } catch (JSONException e) {
            return PhotoJob.Result.of(PhotoRules.Cat.BAD_SENDER);
        }
        PhotoHttp.Response r = rest("POST", "elder_photos?on_conflict=id", body.toString(),
                "resolution=ignore-duplicates,return=minimal");
        return new PhotoJob.Result(restCat(r, PhotoRules.Cat.BAD_SENDER), r.serverDate, 0, false);
    }

    @Override
    public PhotoJob.Result albumRowExists(String uuid) {
        PhotoHttp.Response r = rest("GET", "elder_photos?id=eq." + enc(uuid) + "&select=id", null, null);
        PhotoRules.Cat cat = restCat(r, PhotoRules.Cat.OFFLINE);
        JSONArray a = cat == PhotoRules.Cat.OK ? array(r) : null;
        if (cat == PhotoRules.Cat.OK && a == null) cat = PhotoRules.Cat.OFFLINE;
        return new PhotoJob.Result(cat, r.serverDate, 0, a != null && a.length() > 0);
    }

    @Override
    public PhotoJob.Result albumRowCount(String elderId) {
        PhotoHttp.Response r = rest("GET", "elder_photos?elder_id=eq." + enc(elderId)
                + "&select=id&order=created_at.desc&limit=1", null, "count=exact");
        PhotoRules.Cat cat = restCat(r, PhotoRules.Cat.OFFLINE);
        int total = totalOf(r.contentRange);
        if (cat == PhotoRules.Cat.OK && total < 0) cat = PhotoRules.Cat.OFFLINE;
        return new PhotoJob.Result(cat, r.serverDate, Math.max(0, total), false);
    }

    /** "0-0/12" or "*\/0" → 12 or 0; -1 when there is no total. */
    static int totalOf(String contentRange) {
        int slash = contentRange == null ? -1 : contentRange.lastIndexOf('/');
        if (slash < 0) return -1;
        try {
            return Integer.parseInt(contentRange.substring(slash + 1).trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    @Override
    public PhotoJob.Result removeAlbumRow(String uuid) {
        PhotoHttp.Response r = rest("DELETE", "elder_photos?id=eq." + enc(uuid), null, "return=minimal");
        return new PhotoJob.Result(restCat(r, PhotoRules.Cat.OFFLINE), r.serverDate, 0, false);
    }

    /** One album row as R4 returns it. */
    static final class AlbumRow {
        final String id;
        final String sender;
        final long createdAt;

        AlbumRow(String id, String sender, long createdAt) {
            this.id = id;
            this.sender = sender;
            this.createdAt = createdAt;
        }
    }

    /** R4 result: cat OK with rows, NOT_READY when there is no album table, or a failure. */
    static final class Album {
        final PhotoRules.Cat cat;
        final List<AlbumRow> rows;

        Album(PhotoRules.Cat cat, List<AlbumRow> rows) {
            this.cat = cat;
            this.rows = rows;
        }
    }

    Album album(String elderId) {
        PhotoHttp.Response r = rest("GET", "elder_photos?elder_id=eq." + enc(elderId)
                + "&select=id,sender_name,created_at&order=created_at.desc&limit=" + PhotoRules.CAP_ALBUM_ROWS, null, null);
        PhotoRules.Cat cat = restCat(r, PhotoRules.Cat.OFFLINE);
        if (cat != PhotoRules.Cat.OK) return new Album(cat, new ArrayList<>());
        JSONArray a = array(r);
        if (a == null) return new Album(PhotoRules.Cat.OFFLINE, new ArrayList<>());
        List<AlbumRow> rows = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            String id = FamilyStore.str(o, "id", "").toLowerCase(java.util.Locale.ROOT);
            if (!PhotoRules.isValidUuid(id)) continue;
            rows.add(new AlbumRow(id, PhotoRules.cleanSender(FamilyStore.str(o, "sender_name", "")),
                    Models.parseTimestamp(FamilyStore.str(o, "created_at", ""))));
        }
        return new Album(PhotoRules.Cat.OK, rows);
    }

    /** R6 reads of the sweep, in PhotoRules.sweepReferenceQueries order. */
    List<PhotoRules.Read<String>> sweepReferences(String elderId) {
        List<String> queries = PhotoRules.sweepReferenceQueries(enc(elderId));
        String[] columns = {COL_FACE, COL_BOX, "id"};
        List<PhotoRules.Read<String>> out = new ArrayList<>();
        for (int q = 0; q < queries.size(); q++) {
            JSONArray a = array(rest("GET", queries.get(q), null, null));
            if (a == null) {
                out.add(new PhotoRules.Read<>(false, null));
                continue;
            }
            List<String> values = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null) values.add(FamilyStore.str(o, columns[q], ""));
            }
            out.add(new PhotoRules.Read<>(true, values));
        }
        return out;
    }
}
