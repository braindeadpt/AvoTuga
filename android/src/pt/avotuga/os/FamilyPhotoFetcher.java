package pt.avotuga.os;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The family photo worker on her phone: one daemon thread «family-photos» that downloads and
 * re-encodes faces, box photos and album photos. It never runs under the sync lock and never
 * touches the UI. Its own small HTTP helper reads the Storage file route and the elder_photos
 * table; the cloud is hostile: no redirects, identity encoding only, at most MAX_FILE_BYTES
 * read, JPEG magic and decode bounds checked, out-of-memory caught, written to .part, then
 * renamed. Log lines carry only the kind, 8 uuid characters, the HTTP status and a category.
 */
final class FamilyPhotoFetcher {
    private static final String TAG = FamilyPhotos.TAG;
    private static final int ERROR_BODY_MAX = 4096;
    private static final int READ_CHUNK = 16 * 1024;
    /** Most face and box downloads waiting at once (the folders are capped at 60 and 40). */
    private static final int MAX_PENDING = 128;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "family-photos");
        t.setDaemon(true);
        return t;
    });
    /** True while a run is queued and not started yet, so syncs never stack runs up. */
    private static final AtomicBoolean RUN_QUEUED = new AtomicBoolean(false);
    /** Face and box downloads asked for by the sync, by kind, row and object path. */
    private static final Map<String, Job> PENDING = new ConcurrentHashMap<>();
    /** Final file names being written right now (clean-up skips them). */
    static final Set<String> IN_FLIGHT = ConcurrentHashMap.newKeySet();

    private FamilyPhotoFetcher() {}

    /** A face or box the sync saw and does not have yet. */
    static final class Job {
        final String kind;
        final String rowId;
        final String path;

        Job(String kind, String rowId, String path) {
            this.kind = kind;
            this.rowId = rowId;
            this.path = path;
        }
    }

    /**
     * Wraps the decode of downloaded bytes: begin() saves a "decoding" mark (false when it could
     * not be saved, and then nothing is decoded), end() clears it. See FamilyPhotos.PhotoState.
     */
    interface DecodeGuard {
        boolean begin();

        void end();
    }

    /** What one download did; bytesRead counts for the metered budget whatever the outcome. */
    static final class Result {
        final String category;
        final int http;
        final long bytesRead;

        Result(String category, int http, long bytesRead) {
            this.category = category;
            this.http = http;
            this.bytesRead = bytesRead;
        }
    }

    /** One HTTP answer, already bounded and categorised. */
    static final class Answer {
        final String category;
        final int http;
        final byte[] body;
        final int length;
        final String contentRange;

        Answer(String category, int http, byte[] body, int length, String contentRange) {
            this.category = category;
            this.http = http;
            this.body = body;
            this.length = length;
            this.contentRange = contentRange;
        }

        String text() {
            return body == null ? "" : new String(body, 0, length, StandardCharsets.UTF_8);
        }
    }

    // --- queue --------------------------------------------------------------------------------

    /** Called inside the sync: remembers a download, no I/O. */
    static void enqueue(String kind, String rowId, String path) {
        String key = jobKey(kind, rowId, path);
        if (PENDING.size() >= MAX_PENDING && !PENDING.containsKey(key)) return;
        PENDING.put(key, new Job(kind, rowId, path));
    }

    private static String jobKey(String kind, String rowId, String path) {
        return kind + "|" + rowId + "|" + path;
    }

    /** Pending jobs in no particular order; the run removes each one it handles. */
    static List<Job> pendingSnapshot() {
        return new ArrayList<>(PENDING.values());
    }

    static void done(Job job) {
        PENDING.remove(jobKey(job.kind, job.rowId, job.path), job);
    }

    /** Queues one worker run unless one is already waiting. Safe from any thread. */
    static void requestRun(Runnable run) {
        if (!RUN_QUEUED.compareAndSet(false, true)) return;
        WORKER.execute(() -> {
            RUN_QUEUED.set(false);
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                run.run();
            } catch (Throwable e) {
                // Any uncaught error here would kill the launcher, the dialer and the call screen.
                Log.w(TAG, "run failed: " + e.getClass().getSimpleName());
            }
        });
    }

    // --- download -----------------------------------------------------------------------------

    /**
     * S2, then the content checks, then the local re-encode into target (via target.part). For
     * the album, mtimeMs (the sent time) becomes the file's mtime. Never throws.
     */
    static Result download(String base, String key, String kind, String path, File target, long mtimeMs,
                           DecodeGuard guard) {
        String uuid = FamilyPhotoRules.uuidOf(path);
        String url = base + "/storage/v1/object/authenticated/" + FamilyPhotoRules.BUCKET + "/" + path;
        IN_FLIGHT.add(target.getName());
        try {
            Answer a = get(url, key, null, true);
            if (!FamilyPhotoRules.OK.equals(a.category)) {
                log(kind, uuid, a.http, a.category);
                return new Result(a.category, a.http, a.length);
            }
            String outcome = writeLocal(a.body, a.length, kind, target, mtimeMs, guard);
            log(kind, uuid, a.http, outcome);
            return new Result(outcome, a.http, a.length);
        } finally {
            IN_FLIGHT.remove(target.getName());
        }
    }

    /**
     * GET with the family key. download=true is S2 (Storage categories, MAX_FILE_BYTES cap, any
     * overflow or encoding is REJECTED); otherwise a REST read (REST categories, MAX_TEXT_BYTES
     * cap, overflow is OFFLINE). A redirect is never followed.
     */
    static Answer get(String url, String key, String prefer, boolean download) {
        long deadline = SystemClock.elapsedRealtime() + FamilyPhotoRules.DOWNLOAD_DEADLINE_MS;
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            conn.setConnectTimeout(FamilyPhotoRules.CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(FamilyPhotoRules.READ_TIMEOUT_MS);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("apikey", key);
            // Legacy anon keys are JWTs and go in both headers; publishable keys only in apikey.
            if (key.startsWith("eyJ")) conn.setRequestProperty("Authorization", "Bearer " + key);
            // Also stops HttpURLConnection from unpacking gzip by itself.
            conn.setRequestProperty("Accept-Encoding", "identity");
            if (prefer != null) conn.setRequestProperty("Prefer", prefer);
            int http = conn.getResponseCode();
            boolean success = download ? http == 200 : (http == 200 || http == 206);
            if (success) return readSuccess(conn, http, download, deadline);
            String code = null;
            if (http < 300 || http >= 400) {
                Bounded err = readBounded(conn.getErrorStream(), ERROR_BODY_MAX, deadline);
                code = jsonCode(err.bytes, err.length);
            }
            String category = download ? FamilyPhotoRules.storageCategory(http, code)
                    : FamilyPhotoRules.restCategory(http, code);
            return new Answer(category, http, null, 0, null);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, (download ? "S2" : "REST") + " failed: " + e.getClass().getSimpleName());
            return new Answer(FamilyPhotoRules.OFFLINE, 0, null, 0, null);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static Answer readSuccess(HttpURLConnection conn, int http, boolean download, long deadline)
            throws IOException {
        String overflow = download ? FamilyPhotoRules.REJECTED : FamilyPhotoRules.OFFLINE;
        if (!FamilyPhotoRules.contentEncodingOk(conn.getHeaderField("Content-Encoding"))) {
            return new Answer(overflow, http, null, 0, null);
        }
        if (download && !FamilyPhotoRules.contentLengthOk(conn.getContentLengthLong())) {
            return new Answer(overflow, http, null, 0, null);
        }
        int cap = download ? FamilyPhotoRules.MAX_FILE_BYTES : FamilyPhotoRules.MAX_TEXT_BYTES;
        Bounded b = readBounded(conn.getInputStream(), cap, deadline);
        if (b.over) return new Answer(overflow, http, null, b.length, null);
        return new Answer(FamilyPhotoRules.OK, http, b.bytes, b.length, conn.getHeaderField("Content-Range"));
    }

    private static final class Bounded {
        final byte[] bytes;
        final int length;
        final boolean over;

        Bounded(byte[] bytes, int length, boolean over) {
            this.bytes = bytes;
            this.length = length;
            this.over = over;
        }
    }

    /** Reads at most cap + 1 bytes (more means over) before the deadline; a null stream is empty. */
    private static Bounded readBounded(InputStream in, int cap, long deadline) throws IOException {
        if (in == null) return new Bounded(new byte[0], 0, false);
        try (InputStream is = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(cap + 1, 64 * 1024));
            byte[] buf = new byte[READ_CHUNK];
            int total = 0;
            while (total <= cap) {
                if (SystemClock.elapsedRealtime() > deadline) throw new IOException("deadline");
                int want = Math.min(buf.length, cap + 1 - total);
                int n = is.read(buf, 0, want);
                if (n < 0) break;
                out.write(buf, 0, n);
                total += n;
            }
            return new Bounded(out.toByteArray(), total, total > cap);
        }
    }

    /** The "code" of a JSON error body, or null when the body is not a JSON object. */
    private static String jsonCode(byte[] body, int length) {
        if (body == null || length == 0) return null;
        try {
            JSONObject o = new JSONObject(new String(body, 0, length, StandardCharsets.UTF_8));
            return o.isNull("code") ? null : o.optString("code", null);
        } catch (JSONException | StackOverflowError e) {
            // org.json recurses on nesting: a hostile [[[[… must not kill the launcher.
            return null;
        }
    }

    // --- content ------------------------------------------------------------------------------

    /**
     * Checks and re-encodes downloaded bytes into target: REJECTED for content that is not a
     * sane JPEG (permanent for that path), OFFLINE when the disk write fails (retried), OK.
     */
    static String writeLocal(byte[] bytes, int length, String kind, File target, long mtimeMs, DecodeGuard guard) {
        if (!guard.begin()) return FamilyPhotoRules.OFFLINE;
        Bitmap out;
        try {
            out = decodeForKind(bytes, length, kind);
        } finally {
            guard.end();
        }
        if (out == null) return FamilyPhotoRules.REJECTED;
        File dir = target.getParentFile();
        if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) {
            out.recycle();
            return FamilyPhotoRules.OFFLINE;
        }
        File part = new File(dir, target.getName() + FamilyPhotoRules.PART);
        boolean written = false;
        try (FileOutputStream fos = new FileOutputStream(part)) {
            written = out.compress(Bitmap.CompressFormat.JPEG, FamilyPhotoRules.quality(kind), fos);
            fos.flush();
            fos.getFD().sync();
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, kind + " write failed: " + e.getClass().getSimpleName());
            written = false;
        } finally {
            out.recycle();
        }
        if (!written || !part.renameTo(target)) {
            if (part.exists() && !part.delete()) Log.w(TAG, kind + " part not removed");
            return FamilyPhotoRules.OFFLINE;
        }
        if (FamilyPhotoRules.KIND_ALBUM.equals(kind)) {
            long at = FamilyPhotoRules.albumMtime(mtimeMs, System.currentTimeMillis());
            if (!target.setLastModified(at)) Log.w(TAG, kind + " mtime failed");
        }
        return FamilyPhotoRules.OK;
    }

    /** Magic, bounds, orientation, sampled decode, upright, crop or fit, blank check; null if refused. */
    private static Bitmap decodeForKind(byte[] bytes, int length, String kind) {
        if (!FamilyPhotoRules.isJpegMagic(bytes, length)) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, length, bounds);
            if (!FamilyPhotoRules.boundsOk(bounds.outWidth, bounds.outHeight)) return null;
            if (bounds.outMimeType != null && !"image/jpeg".equals(bounds.outMimeType)) return null;
            int orientation = readOrientation(bytes, length);
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = FamilyPhotoRules.sampleSize(bounds.outWidth, bounds.outHeight, kind);
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap decoded = BitmapFactory.decodeByteArray(bytes, 0, length, opts);
            if (decoded == null) return null;
            Bitmap upright = upright(decoded, orientation);
            Bitmap fitted = fit(upright, kind);
            if (PhotosActivity.looksBlank(fitted)) {
                fitted.recycle();
                return null;
            }
            return fitted;
        } catch (Throwable e) {
            // Any error while decoding is the photo's fault: refuse it for good, so the run still
            // saves that and the same file is not fetched again after every sync.
            Log.w(TAG, kind + " decode refused: " + e.getClass().getSimpleName());
            return null;
        }
    }

    private static int readOrientation(byte[] bytes, int length) {
        try {
            ExifInterface exif = new ExifInterface(new ByteArrayInputStream(bytes, 0, length));
            return exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (Exception | OutOfMemoryError | StackOverflowError e) {
            return ExifInterface.ORIENTATION_NORMAL;
        }
    }

    private static Bitmap upright(Bitmap bmp, int orientation) {
        Matrix m = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90: m.postRotate(90); break;
            case ExifInterface.ORIENTATION_ROTATE_180: m.postRotate(180); break;
            case ExifInterface.ORIENTATION_ROTATE_270: m.postRotate(270); break;
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: m.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL: m.postScale(1, -1); break;
            case ExifInterface.ORIENTATION_TRANSPOSE: m.postRotate(90); m.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_TRANSVERSE: m.postRotate(270); m.postScale(-1, 1); break;
            default: return bmp;
        }
        Bitmap out = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
        if (out != bmp) bmp.recycle();
        return out;
    }

    /** Face: centre-cropped square scaled to FACE_LOCAL. Box and album: long edge within target. */
    private static Bitmap fit(Bitmap bmp, String kind) {
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        Bitmap out;
        if (FamilyPhotoRules.KIND_CONTACTS.equals(kind)) {
            int side = Math.min(w, h);
            float scale = FamilyPhotoRules.scaleToFit(side, side, kind);
            Matrix m = new Matrix();
            m.postScale(scale, scale);
            out = Bitmap.createBitmap(bmp, (w - side) / 2, (h - side) / 2, side, side, m, true);
        } else {
            float scale = FamilyPhotoRules.scaleToFit(w, h, kind);
            if (scale >= 1f) return bmp;
            out = Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(w * scale)),
                    Math.max(1, Math.round(h * scale)), true);
        }
        if (out != bmp) bmp.recycle();
        return out;
    }

    /**
     * Copies a face or box already on her phone (another row, same uuid) to target via .part,
     * fsync, rename. No network; false on any failure (the job is then simply asked for again).
     */
    static boolean copyLocal(File source, File target, String kind, String uuid) {
        File part = new File(target.getParentFile(), target.getName() + FamilyPhotoRules.PART);
        IN_FLIGHT.add(target.getName());
        try {
            try (InputStream in = new FileInputStream(source); FileOutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[READ_CHUNK];
                long total = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > FamilyPhotoRules.MAX_FILE_BYTES) throw new IOException("too big");
                    out.write(buf, 0, n);
                }
                out.flush();
                out.getFD().sync();
            }
            if (!part.renameTo(target)) throw new IOException("rename failed");
            log(kind, uuid, 0, "copied");
            return true;
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, kind + " copy failed: " + e.getClass().getSimpleName());
            if (part.exists() && !part.delete()) Log.w(TAG, kind + " part not removed");
            return false;
        } finally {
            IN_FLIGHT.remove(target.getName());
        }
    }

    static void log(String kind, String uuid, int http, String category) {
        Log.i(TAG, kind + " " + FamilyPhotoRules.shortId(uuid) + " " + http + " " + category);
    }
}
