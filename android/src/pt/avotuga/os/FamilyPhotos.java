package pt.avotuga.os;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Family photo sync on her phone: faces for the contacts, box photos for the reminders and the
 * family's photos for FOTOS, sent from the family apps through the family-photos bucket.
 *
 * The sync calls contactFace / boxPhoto for every row it pulls (file checks only, no network)
 * and afterSync once at the end; everything else runs on FamilyPhotoFetcher's own worker, never
 * under the sync lock. A new photo brings no notice, sound or spoken line: it simply appears.
 * Every failure stays on the worker; a missing table, bucket or network leaves faces as they were.
 */
final class FamilyPhotos {
    static final String TAG = "FamilyPhotos";

    private static final String SYNC_DIR = "family_sync";
    private static final String ALBUM_INDEX = "album.json";
    private static final String STATE = "state.json";
    /** Face and box clean-up runs at most this often (album clean-up follows each album list). */
    private static final long ROW_GC_EVERY_MS = 10 * FamilyPhotoRules.MINUTE_MS;
    private static final int MAX_INVALID_LOGS = 64;

    /** Album index (uuid → sender, sent time), read lazily for captions; replaced by the worker. */
    private static final Object INDEX_LOCK = new Object();
    private static Map<String, AlbumEntry> indexCache;
    /** Hashes of invalid cloud values already logged once in this process. */
    private static final Set<Integer> LOGGED_INVALID = ConcurrentHashMap.newKeySet();

    // Worker-only fields (single thread). The two marks are SystemClock.elapsedRealtime() values,
    // so a wall clock set back cannot stop album checks or clean-up until the process restarts.
    private static long nextAlbumCheckAt = 0L;
    private static long nextRowGcAt = 0L;
    private static String budgetLoggedDay = "";
    private static boolean skipLogged = false;

    private FamilyPhotos() {}

    static final class AlbumEntry {
        final String from;
        final long at;

        AlbumEntry(String from, long at) {
            this.from = from;
            this.at = at;
        }
    }

    // --- inside the sync (file checks only) ---------------------------------------------------

    /** Local face file for a pulled elder_contacts row, or "" (the drawing or initials then show). */
    static String contactFace(Context c, JSONObject o) {
        return resolveRowPhoto(c, o, FamilyPhotoRules.KIND_CONTACTS, "photo_url");
    }

    /** Local box photo file for a pulled elder_reminders row, or "". */
    static String boxPhoto(Context c, JSONObject o) {
        return resolveRowPhoto(c, o, FamilyPhotoRules.KIND_REMINDERS, "pillbox_photo_url");
    }

    /**
     * The row's file when it is here; otherwise queue its download and keep showing the newest
     * earlier file of the same row (so a face never blinks to initials), or "".
     */
    private static String resolveRowPhoto(Context c, JSONObject o, String kind, String column) {
        try {
            // org.json turns a JSON null into "null": check isNull first.
            String value = o.isNull(column) ? "" : o.optString(column, "").trim();
            if (value.isEmpty()) return "";
            String elderId = AbueloStore.elderId(c);
            if (!FamilyPhotoRules.validPath(elderId, kind, value)) {
                if (LOGGED_INVALID.size() < MAX_INVALID_LOGS && LOGGED_INVALID.add(value.hashCode())) {
                    Log.w(TAG, kind + " invalid path ignored");
                }
                return "";
            }
            String rowId = o.optString("id", "");
            String name = FamilyPhotoRules.faceFileName(rowId, FamilyPhotoRules.uuidOf(value));
            if (name.isEmpty()) return "";
            File dir = rowDir(c, kind);
            File file = new File(dir, name);
            if (file.isFile() && file.length() > 0) return file.getAbsolutePath();
            FamilyPhotoFetcher.enqueue(kind, rowId, value);
            return previousFileOfRow(dir, rowId);
        } catch (RuntimeException e) {
            Log.w(TAG, kind + " resolve failed: " + e.getClass().getSimpleName());
            return "";
        }
    }

    private static String previousFileOfRow(File dir, String rowId) {
        File[] files = dir.listFiles();
        if (files == null) return "";
        List<String> names = new ArrayList<>();
        Map<String, Long> mtimes = new HashMap<>();
        for (File f : files) {
            if (!f.isFile() || f.length() == 0) continue;
            names.add(f.getName());
            mtimes.put(f.getName(), f.lastModified());
        }
        String best = FamilyPhotoRules.newestFileOfRow(names, rowId, mtimes);
        return best.isEmpty() ? "" : new File(dir, best).getAbsolutePath();
    }

    /** Queues one worker run after a sync (faces, boxes, album check, downloads, clean-up). */
    static void afterSync(Context c) {
        final Context app = c.getApplicationContext();
        FamilyPhotoFetcher.requestRun(() -> runOnce(app));
    }

    // --- captions (main thread) ---------------------------------------------------------------

    /** Line 1 under a family photo: «Te la mandó Pilar», or «Te la mandó tu familia». */
    static String caption(Context c, Uri uri) {
        String name = uri == null ? null : uri.getLastPathSegment();
        if (FamilyPhotoRules.isSyncedAlbumName(name)) {
            AlbumEntry e = index(c).get(FamilyPhotoRules.albumUuidOf(name));
            String from = e == null ? "" : FamilyPhotoRules.cleanSender(e.from);
            if (!from.isEmpty()) return c.getString(R.string.photos_from_sender, from);
        }
        return c.getString(R.string.photos_from_family);
    }

    private static Map<String, AlbumEntry> index(Context c) {
        synchronized (INDEX_LOCK) {
            if (indexCache == null) indexCache = readIndex(new File(syncDir(c), ALBUM_INDEX));
            return indexCache;
        }
    }

    // --- the worker run -----------------------------------------------------------------------

    private static void runOnce(Context c) {
        String base = AbueloStore.supabaseUrl(c);
        String key = AbueloStore.supabaseAnonKey(c);
        String elderId = AbueloStore.elderId(c);
        if (base.isEmpty() || key.isEmpty() || !FamilyPhotoRules.validElderId(elderId)
                || !FamilyPhotoRules.baseAllowed(base, FitCheck.isDevBuild(c))) {
            // Once per process (this runs after every sync); no values, only which check failed.
            if (!skipLogged) {
                skipLogged = true;
                Log.i(TAG, "skipped: " + (base.isEmpty() || key.isEmpty() ? "no cloud"
                        : !FamilyPhotoRules.validElderId(elderId) ? "elder id" : "cloud address"));
            }
            return;
        }
        File stateFile = new File(syncDir(c), STATE);
        PhotoState st = PhotoState.read(stateFile);
        if (st.recoveredDecodeCrash) Log.w(TAG, "decode crash: photo refused for good");
        long now = System.currentTimeMillis();
        long tick = SystemClock.elapsedRealtime();
        int[] attempts = {0};

        boolean rowOk = downloadRows(c, base, key, elderId, st, stateFile, now, attempts);
        if (FamilyPhotoRules.albumCheckDue(tick, nextAlbumCheckAt)) checkAlbum(c, base, key, elderId, st, now, tick);
        downloadAlbum(c, base, key, elderId, st, stateFile, now, attempts);
        if (tick >= nextRowGcAt) {
            nextRowGcAt = tick + ROW_GC_EVERY_MS;
            cleanRows(c, now);
        }
        st.forgetOtherElders(elderId);
        st.writeIfChanged(stateFile);
        // The next sync finds the new files and shows them; it queues nothing, so this ends.
        if (rowOk) AbueloCoreService.requestSyncNow(c);
    }

    /**
     * Pending faces and boxes. A photo already on her phone for another row (same uuid) is copied,
     * not downloaded again, and copies do not count against the per-run limit: a key holder must
     * not multiply her mobile data by pointing many rows at one file. True when at least one arrived.
     */
    private static boolean downloadRows(Context c, String base, String key, String elderId, PhotoState st,
                                        File stateFile, long now, int[] attempts) {
        boolean anyOk = false;
        for (FamilyPhotoFetcher.Job job : FamilyPhotoFetcher.pendingSnapshot()) {
            if (!FamilyPhotoRules.validPath(elderId, job.kind, job.path)) {
                FamilyPhotoFetcher.done(job);
                continue;
            }
            String uuid = FamilyPhotoRules.uuidOf(job.path);
            String name = FamilyPhotoRules.faceFileName(job.rowId, uuid);
            File dir = rowDir(c, job.kind);
            File target = new File(dir, name);
            if (name.isEmpty() || target.isFile() || st.isRejected(job.path)) {
                FamilyPhotoFetcher.done(job);
                continue;
            }
            // Looked up per job, so a row handled later reuses what an earlier job of this run fetched.
            File source = localCopyOf(dir, uuid);
            if (source != null) {
                FamilyPhotoFetcher.done(job);
                if (FamilyPhotoFetcher.copyLocal(source, target, job.kind, uuid)) anyOk = true;
                continue;
            }
            if (attempts[0] >= FamilyPhotoRules.PHONE_DOWNLOADS_PER_RUN) break;
            FamilyPhotoFetcher.done(job);
            if (st.inBackoff(job.path, now)) continue;
            attempts[0]++;
            FamilyPhotoFetcher.Result r = FamilyPhotoFetcher.download(base, key, job.kind, job.path, target, 0L,
                    st.decodeGuard(job.path, stateFile));
            st.record(job.path, r.category, now);
            if (FamilyPhotoRules.OK.equals(r.category)) anyOk = true;
        }
        return anyOk;
    }

    /** A non-empty face or box file of any row with this uuid in dir, or null. */
    private static File localCopyOf(File dir, String uuid) {
        File[] files = dir.listFiles();
        if (files == null) return null;
        List<String> names = new ArrayList<>();
        for (File f : files) {
            if (f.isFile() && f.length() > 0) names.add(f.getName());
        }
        String best = FamilyPhotoRules.rowFileWithUuid(names, uuid);
        return best.isEmpty() ? null : new File(dir, best);
    }

    /** R5 fingerprint; when it changed (or the last full list is old) R4, the index and album clean-up. */
    private static void checkAlbum(Context c, String base, String key, String elderId, PhotoState st, long now,
                                   long tick) {
        String rest = base + "/rest/v1/elder_photos?elder_id=eq." + elderId;
        FamilyPhotoFetcher.Answer fp = FamilyPhotoFetcher.get(
                rest + "&select=id&order=created_at.desc&limit=1", key, "count=exact", false);
        if (FamilyPhotoRules.NOT_READY.equals(fp.category)) {
            nextAlbumCheckAt = tick + FamilyPhotoRules.PHONE_NOT_READY_MS;
            FamilyPhotoFetcher.log(FamilyPhotoRules.KIND_ALBUM, "", fp.http, fp.category);
            return;
        }
        nextAlbumCheckAt = tick + FamilyPhotoRules.PHONE_ALBUM_POLL_MS;
        if (!FamilyPhotoRules.OK.equals(fp.category)) {
            FamilyPhotoFetcher.log(FamilyPhotoRules.KIND_ALBUM, "", fp.http, fp.category);
            return;
        }
        long total = FamilyPhotoRules.contentRangeTotal(fp.contentRange);
        String newest = firstId(fp.text());
        if (total >= 0 && newest != null && st.fingerprintMatches(total, newest, now)) return;

        FamilyPhotoFetcher.Answer list = FamilyPhotoFetcher.get(rest
                + "&select=id,sender_name,created_at&order=created_at.desc&limit=" + FamilyPhotoRules.CAP_ALBUM_ROWS,
                key, null, false);
        if (!FamilyPhotoRules.OK.equals(list.category)) {
            FamilyPhotoFetcher.log(FamilyPhotoRules.KIND_ALBUM, "", list.http, list.category);
            return;
        }
        Map<String, AlbumEntry> index = parseAlbumList(list.text());
        if (index == null) {
            Log.w(TAG, "album list unreadable");
            return;
        }
        boolean saved = writeIndex(new File(syncDir(c), ALBUM_INDEX), index);
        synchronized (INDEX_LOCK) {
            indexCache = index;
        }
        // Without a saved index a restart must list again, so the fingerprint waits too.
        if (saved && total >= 0 && newest != null) st.setFingerprint(total, newest, now);
        st.forgetAlbumPathsExcept(elderId, index.keySet());
        cleanAlbum(c, index.keySet(), now);
    }

    /** The id of the first row of a JSON array ("" for an empty array), or null if unreadable. */
    private static String firstId(String body) {
        try {
            JSONArray arr = new JSONArray(body);
            if (arr.length() == 0) return "";
            JSONObject o = arr.optJSONObject(0);
            return o == null || o.isNull("id") ? null : o.optString("id", null);
        } catch (JSONException | StackOverflowError e) {
            // org.json recurses on nesting: a hostile [[[[… must not kill the launcher.
            return null;
        }
    }

    /** R4 rows → index, newest first; rows with a bad id are skipped. Null when not a JSON array. */
    static Map<String, AlbumEntry> parseAlbumList(String body) {
        JSONArray arr;
        try {
            arr = new JSONArray(body);
        } catch (JSONException | StackOverflowError e) {
            return null;
        }
        Map<String, AlbumEntry> out = new LinkedHashMap<>();
        int n = Math.min(arr.length(), FamilyPhotoRules.CAP_ALBUM_ROWS);
        for (int i = 0; i < n; i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null || o.isNull("id")) continue;
            String id = o.optString("id", "");
            if (!FamilyPhotoRules.isUuid(id)) continue;
            String from = o.isNull("sender_name") ? "" : FamilyPhotoRules.cleanSender(o.optString("sender_name", ""));
            long at = FamilyPhotoRules.parseTimestampMs(o.isNull("created_at") ? "" : o.optString("created_at", ""));
            out.put(id, new AlbumEntry(from, at));
        }
        return out;
    }

    /** Album photos from the index that are not on her phone yet, newest first. */
    private static void downloadAlbum(Context c, String base, String key, String elderId, PhotoState st,
                                      File stateFile, long now, int[] attempts) {
        File dir = c.getExternalFilesDir(PhotosActivity.FAMILY_PHOTOS_DIR);
        if (dir == null) return;
        List<Map.Entry<String, AlbumEntry>> entries = new ArrayList<>(index(c).entrySet());
        entries.sort((a, b) -> Long.compare(b.getValue().at, a.getValue().at));
        boolean metered = isMetered(c);
        String today = FamilyPhotoRules.budgetDay(now, ZoneId.systemDefault());
        for (Map.Entry<String, AlbumEntry> e : entries) {
            if (attempts[0] >= FamilyPhotoRules.PHONE_DOWNLOADS_PER_RUN) return;
            String uuid = e.getKey();
            File target = new File(dir, FamilyPhotoRules.albumFileName(uuid));
            if (target.isFile()) continue;
            String path = FamilyPhotoRules.objectPath(elderId, FamilyPhotoRules.KIND_ALBUM, uuid);
            if (st.isRejected(path) || st.inBackoff(path, now)) continue;
            long used = st.budgetUsed(today);
            if (!FamilyPhotoRules.budgetAllows(metered, used)) {
                if (!today.equals(budgetLoggedDay)) {
                    budgetLoggedDay = today;
                    Log.i(TAG, "album metered budget used " + used + " of " + FamilyPhotoRules.PHONE_METERED_BUDGET);
                }
                return;
            }
            attempts[0]++;
            FamilyPhotoFetcher.Result r = FamilyPhotoFetcher.download(base, key, FamilyPhotoRules.KIND_ALBUM,
                    path, target, e.getValue().at, st.decodeGuard(path, stateFile));
            st.record(path, r.category, now);
            if (metered) {
                st.addBudget(today, r.bytesRead);
                Log.i(TAG, "album metered " + st.budgetUsed(today) + " of " + FamilyPhotoRules.PHONE_METERED_BUDGET);
            }
        }
    }

    private static boolean isMetered(Context c) {
        try {
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            return cm == null || cm.isActiveNetworkMetered();
        } catch (RuntimeException e) {
            return true;
        }
    }

    // --- clean-up -----------------------------------------------------------------------------

    /** After a successful album list: synced files no longer listed, and stale .part files. */
    private static void cleanAlbum(Context c, Set<String> listed, long now) {
        File dir = c.getExternalFilesDir(PhotosActivity.FAMILY_PHOTOS_DIR);
        if (dir == null) return;
        int removed = deleteStale(dir, (names, mtimes) -> FamilyPhotoRules.staleAlbumFiles(
                names, listed, FamilyPhotoFetcher.IN_FLIGHT, mtimes, now));
        if (removed > 0) Log.i(TAG, "album removed " + removed);
    }

    /** Faces and boxes the saved contacts and reminders no longer use, once older than PHONE_GC_AGE_MS. */
    private static void cleanRows(Context c, long now) {
        Set<String> faces = new HashSet<>();
        for (AbueloStore.ContactItem it : AbueloStore.contacts(c)) addName(faces, it.photoPath);
        Set<String> boxes = new HashSet<>();
        for (AbueloStore.ReminderItem it : AbueloStore.reminders(c)) addName(boxes, it.boxPhotoPath);
        int removed = deleteStale(rowDir(c, FamilyPhotoRules.KIND_CONTACTS), (names, mtimes) ->
                FamilyPhotoRules.staleFiles(names, faces, FamilyPhotoFetcher.IN_FLIGHT, mtimes, now));
        removed += deleteStale(rowDir(c, FamilyPhotoRules.KIND_REMINDERS), (names, mtimes) ->
                FamilyPhotoRules.staleFiles(names, boxes, FamilyPhotoFetcher.IN_FLIGHT, mtimes, now));
        if (removed > 0) Log.i(TAG, "rows removed " + removed);
    }

    private static void addName(Set<String> names, String path) {
        if (path != null && !path.isEmpty()) names.add(new File(path).getName());
    }

    private interface Selector {
        List<String> select(List<String> names, Map<String, Long> mtimes);
    }

    private static int deleteStale(File dir, Selector selector) {
        File[] files = dir.listFiles();
        if (files == null) return 0;
        List<String> names = new ArrayList<>();
        Map<String, Long> mtimes = new HashMap<>();
        for (File f : files) {
            if (!f.isFile()) continue;
            names.add(f.getName());
            mtimes.put(f.getName(), f.lastModified());
        }
        int removed = 0;
        for (String n : selector.select(names, mtimes)) {
            if (new File(dir, n).delete()) removed++;
        }
        return removed;
    }

    // --- files --------------------------------------------------------------------------------

    private static File syncDir(Context c) {
        return new File(c.getFilesDir(), SYNC_DIR);
    }

    private static File rowDir(Context c, String kind) {
        return new File(syncDir(c), kind);
    }

    static Map<String, AlbumEntry> readIndex(File f) {
        Map<String, AlbumEntry> out = new LinkedHashMap<>();
        String text = readSmallFile(f);
        if (text.isEmpty()) return out;
        try {
            JSONObject o = new JSONObject(text);
            Iterator<String> keys = o.keys();
            while (keys.hasNext() && out.size() < FamilyPhotoRules.CAP_ALBUM_ROWS) {
                String id = keys.next();
                JSONObject e = o.optJSONObject(id);
                if (e == null || !FamilyPhotoRules.isUuid(id)) continue;
                out.put(id, new AlbumEntry(FamilyPhotoRules.cleanSender(e.optString("from", "")), e.optLong("at", 0L)));
            }
        } catch (JSONException e) {
            Log.w(TAG, "album index unreadable");
        }
        return Collections.unmodifiableMap(out);
    }

    private static boolean writeIndex(File f, Map<String, AlbumEntry> index) {
        try {
            JSONObject o = new JSONObject();
            for (Map.Entry<String, AlbumEntry> e : index.entrySet()) {
                o.put(e.getKey(), new JSONObject().put("from", e.getValue().from).put("at", e.getValue().at));
            }
            writeAtomically(f, o.toString());
            return true;
        } catch (JSONException | IOException e) {
            Log.w(TAG, "album index not saved: " + e.getClass().getSimpleName());
            return false;
        }
    }

    static String readSmallFile(File f) {
        if (!f.isFile() || f.length() > FamilyPhotoRules.MAX_TEXT_BYTES) return "";
        byte[] buf = new byte[(int) f.length()];
        int off = 0;
        try (InputStream in = new FileInputStream(f)) {
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n < 0) break;
                off += n;
            }
        } catch (IOException e) {
            return "";
        }
        return new String(buf, 0, off, StandardCharsets.UTF_8);
    }

    /** Writes to name.tmp, syncs, then renames over the file. */
    static void writeAtomically(File f, String text) throws IOException {
        File dir = f.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("no dir");
        File tmp = new File(dir, f.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.getFD().sync();
        }
        if (!tmp.renameTo(f)) {
            if (!tmp.delete()) Log.w(TAG, "tmp not removed");
            throw new IOException("rename failed");
        }
    }

    // --- worker state (state.json) ------------------------------------------------------------

    /**
     * Paths refused for good (bad content), per-path backoff, the metered budget, the album
     * fingerprint and the path being decoded right now. Read and written only by the worker.
     * Bounded to MAX_STATE_ENTRIES per list.
     *
     * The decoding mark is saved (fsync) before a decode and cleared right after it. A mark left
     * by another process means a photo crashed the native decoder and killed the launcher; that
     * path is refused for good, so it cannot crash her phone and call screen again and again. A
     * mark left by this same process only means the clear was not saved, and is dropped.
     */
    static final class PhotoState {
        private final LinkedHashSet<String> rejected = new LinkedHashSet<>();
        private final LinkedHashMap<String, long[]> backoff = new LinkedHashMap<>();
        private String budgetDay = "";
        private long budgetBytes = 0L;
        private long fpTotal = -1L;
        private String fpNewest = "";
        private long fpFullAt = 0L;
        private String decodingPath = "";
        private int decodingPid = 0;
        private boolean changed = false;
        /** True when read() found a decoding mark of a crashed process and refused that path. */
        boolean recoveredDecodeCrash = false;

        static PhotoState read(File f) {
            PhotoState s = new PhotoState();
            String text = readSmallFile(f);
            if (text.isEmpty()) return s;
            try {
                JSONObject o = new JSONObject(text);
                JSONArray rej = o.optJSONArray("rejected");
                for (int i = 0; rej != null && i < rej.length(); i++) s.addRejected(rej.optString(i, ""));
                JSONObject bo = o.optJSONObject("backoff");
                if (bo != null) {
                    Iterator<String> keys = bo.keys();
                    while (keys.hasNext()) {
                        String p = keys.next();
                        JSONObject e = bo.optJSONObject(p);
                        if (e != null) s.putBackoff(p, e.optLong("n", 1L), e.optLong("next", 0L));
                    }
                }
                JSONObject b = o.optJSONObject("budget");
                if (b != null) {
                    s.budgetDay = b.optString("day", "");
                    s.budgetBytes = b.optLong("bytes", 0L);
                }
                JSONObject fp = o.optJSONObject("fingerprint");
                if (fp != null) {
                    s.fpTotal = fp.optLong("total", -1L);
                    s.fpNewest = fp.optString("newest", "");
                    s.fpFullAt = fp.optLong("fullAt", 0L);
                }
                JSONObject dec = o.optJSONObject("decoding");
                if (dec != null) {
                    s.decodingPath = dec.optString("path", "");
                    s.decodingPid = dec.optInt("pid", 0);
                }
            } catch (JSONException e) {
                Log.w(TAG, "state unreadable, starting over");
            }
            s.changed = false;
            // After changed=false, so the recovery below is saved at the end of the run.
            if (!s.decodingPath.isEmpty()) {
                if (s.decodingPid != android.os.Process.myPid()) {
                    s.backoff.remove(s.decodingPath);
                    s.addRejected(s.decodingPath);
                    s.recoveredDecodeCrash = true;
                }
                s.decodingPath = "";
                s.decodingPid = 0;
                s.changed = true;
            }
            return s;
        }

        /** Marks path as being decoded around one decode, saving the state file each time. */
        FamilyPhotoFetcher.DecodeGuard decodeGuard(String path, File f) {
            return new FamilyPhotoFetcher.DecodeGuard() {
                @Override
                public boolean begin() {
                    decodingPath = path;
                    decodingPid = android.os.Process.myPid();
                    changed = true;
                    if (write(f)) return true;
                    // Unsaved, a crash could not be traced back to this photo: do not decode now.
                    decodingPath = "";
                    decodingPid = 0;
                    return false;
                }

                @Override
                public void end() {
                    decodingPath = "";
                    decodingPid = 0;
                    changed = true;
                    write(f);
                }
            };
        }

        boolean isRejected(String path) {
            return rejected.contains(path);
        }

        /** True while path waits; a wait longer than the longest step (clock moved back) is over. */
        boolean inBackoff(String path, long now) {
            long[] e = backoff.get(path);
            if (e == null) return false;
            long wait = e[1] - now;
            return wait > 0 && wait <= maxBackoffMs();
        }

        void record(String path, String category, long now) {
            if (FamilyPhotoRules.OK.equals(category)) {
                if (backoff.remove(path) != null) changed = true;
                return;
            }
            if (FamilyPhotoRules.REJECTED.equals(category)) {
                backoff.remove(path);
                addRejected(path);
                return;
            }
            long[] prev = backoff.get(path);
            int n = prev == null ? 1 : (int) Math.min(100, prev[0] + 1);
            long[] schedule = FamilyPhotoRules.NOT_FOUND.equals(category)
                    ? FamilyPhotoRules.PHONE_BACKOFF_MISSING : FamilyPhotoRules.PHONE_BACKOFF_NET;
            putBackoff(path, n, now + FamilyPhotoRules.backoffMs(schedule, n));
        }

        long budgetUsed(String today) {
            return FamilyPhotoRules.budgetUsed(budgetDay, budgetBytes, today);
        }

        void addBudget(String today, long bytes) {
            budgetBytes = budgetUsed(today) + Math.max(0L, bytes);
            budgetDay = today;
            changed = true;
        }

        boolean fingerprintMatches(long total, String newest, long now) {
            long age = now - fpFullAt;
            return total == fpTotal && newest.equals(fpNewest) && age >= 0
                    && age < FamilyPhotoRules.PHONE_ALBUM_FULL_MS;
        }

        void setFingerprint(long total, String newest, long now) {
            fpTotal = total;
            fpNewest = newest;
            fpFullAt = now;
            changed = true;
        }

        /** After a full album list: album entries of photos no longer listed are dropped. */
        void forgetAlbumPathsExcept(String elderId, Set<String> listedUuids) {
            String prefix = elderId + "/" + FamilyPhotoRules.KIND_ALBUM + "/";
            Set<String> keep = new HashSet<>();
            for (String u : listedUuids) keep.add(prefix + u + FamilyPhotoRules.JPG);
            changed |= rejected.removeIf(p -> p.startsWith(prefix) && !keep.contains(p));
            changed |= backoff.keySet().removeIf(p -> p.startsWith(prefix) && !keep.contains(p));
        }

        /** Entries of another elder (the phone was paired again) are dropped. */
        void forgetOtherElders(String elderId) {
            String prefix = elderId + "/";
            changed |= rejected.removeIf(p -> !p.startsWith(prefix));
            changed |= backoff.keySet().removeIf(p -> !p.startsWith(prefix));
        }

        private void addRejected(String path) {
            if (path == null || path.isEmpty()) return;
            rejected.remove(path);
            rejected.add(path);
            while (rejected.size() > FamilyPhotoRules.MAX_STATE_ENTRIES) {
                rejected.remove(rejected.iterator().next());
            }
            changed = true;
        }

        private void putBackoff(String path, long n, long next) {
            if (path == null || path.isEmpty()) return;
            backoff.remove(path);
            backoff.put(path, new long[]{n, next});
            while (backoff.size() > FamilyPhotoRules.MAX_STATE_ENTRIES) {
                backoff.remove(backoff.keySet().iterator().next());
            }
            changed = true;
        }

        private static long maxBackoffMs() {
            long max = 0L;
            for (long v : FamilyPhotoRules.PHONE_BACKOFF_NET) max = Math.max(max, v);
            for (long v : FamilyPhotoRules.PHONE_BACKOFF_MISSING) max = Math.max(max, v);
            return max;
        }

        void writeIfChanged(File f) {
            if (changed) write(f);
        }

        /** Saves the whole state now (tmp, fsync, rename). False when it could not be saved. */
        private boolean write(File f) {
            try {
                JSONObject o = new JSONObject();
                o.put("rejected", new JSONArray(new ArrayList<>(rejected)));
                JSONObject bo = new JSONObject();
                for (Map.Entry<String, long[]> e : backoff.entrySet()) {
                    bo.put(e.getKey(), new JSONObject().put("n", e.getValue()[0]).put("next", e.getValue()[1]));
                }
                o.put("backoff", bo);
                o.put("budget", new JSONObject().put("day", budgetDay).put("bytes", budgetBytes));
                o.put("fingerprint", new JSONObject().put("total", fpTotal).put("newest", fpNewest)
                        .put("fullAt", fpFullAt));
                if (!decodingPath.isEmpty()) {
                    o.put("decoding", new JSONObject().put("path", decodingPath).put("pid", decodingPid));
                }
                writeAtomically(f, o.toString());
                changed = false;
                return true;
            } catch (JSONException | IOException e) {
                Log.w(TAG, "state not saved: " + e.getClass().getSimpleName());
                return false;
            }
        }
    }
}
