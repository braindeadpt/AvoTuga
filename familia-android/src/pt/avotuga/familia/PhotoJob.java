package pt.avotuga.familia;

import java.util.ArrayList;
import java.util.List;

/**
 * One outbox job of family photo sync and the steps that carry it out. Pure Java (no android.*,
 * no org.json): the cloud is behind the Cloud interface, so the self-test drives every path with a
 * fake. PhotoOutbox owns the list, persists it and runs run() on its own executor.
 *
 * Ops: set (a face or box photo for a row), clear (remove it), album_add, album_remove and
 * delete_object (remove one file). States: queued, uploading, waiting_row, done, full, failed.
 */
final class PhotoJob {
    static final String OP_SET = "set";
    static final String OP_CLEAR = "clear";
    static final String OP_ALBUM_ADD = "album_add";
    static final String OP_ALBUM_REMOVE = "album_remove";
    static final String OP_DELETE = "delete_object";

    static final String QUEUED = "queued";
    static final String UPLOADING = "uploading";
    static final String WAITING_ROW = "waiting_row";
    static final String DONE = "done";
    static final String FULL = "full";
    static final String FAILED = "failed";

    String jobId = PhotoRules.newUuid();
    String op = OP_SET;
    String kind = "";
    String rowId = "";
    String elderId = "";
    String path = "";
    String oldPath = "";
    String sender = "";
    /** Local image to encode from when the bytes file is missing (face and box only). */
    String src = "";
    long createdAt;
    /** Server Date of the last 200 from S1 (never set by ALREADY_THERE); 0 = unknown. */
    long uploadedAt;
    int attempts;
    long nextAt;
    String state = QUEUED;
    /** Category name of the last failure ("" = none). */
    String error = "";
    /** TOO_BIG was answered once; the bytes were re-encoded at LOW_QUALITY. */
    boolean lowQuality;
    /**
     * The last failure got no answer at all (no network, a timeout): when the cloud answers again
     * the job runs at once instead of waiting out its backoff. Answered failures keep the backoff.
     */
    boolean unanswered;

    PhotoJob copy() {
        PhotoJob j = new PhotoJob();
        j.jobId = jobId; j.op = op; j.kind = kind; j.rowId = rowId; j.elderId = elderId;
        j.path = path; j.oldPath = oldPath; j.sender = sender; j.src = src; j.createdAt = createdAt;
        j.uploadedAt = uploadedAt; j.attempts = attempts; j.nextAt = nextAt; j.state = state;
        j.error = error; j.lowQuality = lowQuality; j.unanswered = unanswered;
        return j;
    }

    boolean isFinished() {
        return DONE.equals(state) || FAILED.equals(state) || FULL.equals(state);
    }

    /** A face or box job (set or clear) of this row. */
    boolean isRowJob(String k, String r) {
        return (OP_SET.equals(op) || OP_CLEAR.equals(op)) && kind.equals(k) && rowId.equals(r);
    }

    String uuid() {
        return PhotoRules.uuidOf(path);
    }

    // ---- Factories ---------------------------------------------------------------------------
    static PhotoJob set(String kind, String rowId, String elderId, String path, String oldPath, String src, long now) {
        PhotoJob j = base(OP_SET, kind, elderId, path, now);
        j.rowId = rowId;
        j.oldPath = oldPath == null ? "" : oldPath;
        j.src = src == null ? "" : src;
        return j;
    }

    static PhotoJob clear(String kind, String rowId, String elderId, String oldPath, long now) {
        PhotoJob j = base(OP_CLEAR, kind, elderId, "", now);
        j.rowId = rowId;
        j.oldPath = oldPath == null ? "" : oldPath;
        return j;
    }

    static PhotoJob albumAdd(String elderId, String path, String sender, long now) {
        PhotoJob j = base(OP_ALBUM_ADD, PhotoRules.KIND_ALBUM, elderId, path, now);
        j.sender = PhotoRules.cleanSender(sender);
        return j;
    }

    static PhotoJob albumRemove(String elderId, String path, long now) {
        return base(OP_ALBUM_REMOVE, PhotoRules.KIND_ALBUM, elderId, path, now);
    }

    static PhotoJob delete(String elderId, String path, long now) {
        String kind = path.contains("/") ? path.split("/", -1)[1] : "";
        return base(OP_DELETE, kind, elderId, path, now);
    }

    private static PhotoJob base(String op, String kind, String elderId, String path, long now) {
        PhotoJob j = new PhotoJob();
        j.op = op;
        j.kind = kind;
        j.elderId = elderId;
        j.path = path == null ? "" : path;
        j.createdAt = now;
        return j;
    }

    // ---- Supersede ---------------------------------------------------------------------------
    /**
     * The list after adding newJob. A set or clear replaces every unfinished set or clear of the
     * same row; an album_remove replaces an unfinished album_add of the same file. A replaced
     * job that may have uploaded (it ran at least once) leaves a delete_object for its file.
     *
     * A new set or clear also takes over the file it must delete after its link: the path a set
     * linked in this kick (done, but the model does not show it yet), or else, when the model gave
     * it none, the old path of the job it replaces (a «Quitar foto» still waiting, then a new photo).
     */
    static List<PhotoJob> supersede(List<PhotoJob> jobs, PhotoJob newJob, long now) {
        List<PhotoJob> out = new ArrayList<>();
        List<PhotoJob> deletes = new ArrayList<>();
        boolean rowOp = OP_SET.equals(newJob.op) || OP_CLEAR.equals(newJob.op);
        String linkedNow = null;
        String replacedOld = "";
        for (PhotoJob j : jobs) {
            boolean replaced;
            if (rowOp) {
                boolean sameRow = j.isRowJob(newJob.kind, newJob.rowId);
                replaced = sameRow && !DONE.equals(j.state);
                if (sameRow && DONE.equals(j.state)) linkedNow = OP_SET.equals(j.op) ? j.path : null;
            } else if (OP_ALBUM_REMOVE.equals(newJob.op)) {
                replaced = OP_ALBUM_ADD.equals(j.op) && j.path.equals(newJob.path) && !DONE.equals(j.state);
            } else {
                replaced = false;
            }
            if (!replaced) {
                out.add(j);
                continue;
            }
            if (!j.oldPath.isEmpty()) replacedOld = j.oldPath;
            boolean mayHaveUploaded = j.uploadedAt > 0 || j.attempts > 0 || !QUEUED.equals(j.state);
            if (OP_SET.equals(j.op) && mayHaveUploaded && !j.path.isEmpty()) {
                deletes.add(delete(j.elderId, j.path, now));
            }
            // album_remove deletes the file itself after R3.
        }
        PhotoJob added = newJob;
        if (rowOp) {
            String old = linkedNow != null ? linkedNow : newJob.oldPath.isEmpty() ? replacedOld : newJob.oldPath;
            if (old.equals(newJob.path)) old = "";
            if (!old.equals(newJob.oldPath)) {
                added = newJob.copy();
                added.oldPath = old;
            }
        }
        out.addAll(deletes);
        out.add(added);
        return out;
    }

    // ---- Running -----------------------------------------------------------------------------
    /** Result of one cloud call. count/found are set by the album count and exists calls. */
    static final class Result {
        final PhotoRules.Cat cat;
        /** Server Date of the answer (epoch ms), 0 when unknown. */
        final long serverDate;
        final int count;
        final boolean found;

        Result(PhotoRules.Cat cat, long serverDate, int count, boolean found) {
            this.cat = cat;
            this.serverDate = serverDate;
            this.count = count;
            this.found = found;
        }

        static Result of(PhotoRules.Cat cat) {
            return new Result(cat, 0, 0, false);
        }

        /**
         * OFFLINE with no server Date: the call got no HTTP answer at all (PhotoHttp.Response.none()
         * on an IOException or a timeout). Every answer of the cloud carries a Date header, so an
         * HTTP 5xx or an unknown storage code (also OFFLINE, §2.5 row 10) is an answered failure.
         */
        boolean unanswered() {
            return cat == PhotoRules.Cat.OFFLINE && serverDate <= 0;
        }
    }

    /** The cloud calls a job needs (blocking; PhotoCloud in the app, a fake in the self-test). */
    interface Cloud {
        /** S1, x-upsert false. */
        Result upload(String path, byte[] jpeg);
        /** S3; NOT_FOUND when already gone. */
        Result deleteFile(String path);
        /** R1; path null clears the column. OK, ROW_MISSING, BAD_PATH or a failure. */
        Result link(String kind, String rowId, String elderId, String path);
        /** R2. OK, RLS_DENIED, BAD_SENDER or a failure. */
        Result addAlbumRow(String uuid, String elderId, String sender);
        /** First half of the R2-check: found = the row exists. */
        Result albumRowExists(String uuid);
        /** R5 total of the elder's album rows (count). */
        Result albumRowCount(String elderId);
        /** R3. */
        Result removeAlbumRow(String uuid);
    }

    /** Reads the job's JPEG bytes; null while they are not prepared yet. */
    interface Bytes {
        byte[] read(PhotoJob job);
    }

    /** What one run did: the updated job, jobs to add, and effects for the main thread. */
    static final class Outcome {
        final PhotoJob job;
        final List<PhotoJob> spawned = new ArrayList<>();
        /** Non-null: set the model's photoObject of (kind, rowId) to this ("" = none). */
        String linkedPath;
        /** The album rows of job.elderId changed (added or removed). */
        boolean albumChanged;
        /** TOO_BIG once: re-encode the bytes at LOW_QUALITY, then run again. */
        boolean reencode;
        /** The job did nothing (not due, not prepared, or already finished). */
        boolean idle;

        Outcome(PhotoJob job) {
            this.job = job;
        }
    }

    /** Runs one step of a copy of job. now: device clock; serverNow: best estimate of the server clock. */
    static Outcome run(PhotoJob original, long now, long serverNow, Cloud cloud, Bytes bytes) {
        PhotoJob job = original.copy();
        Outcome out = new Outcome(job);
        if (job.isFinished() || now < job.nextAt) {
            out.idle = true;
            return out;
        }
        switch (job.op) {
            case OP_SET: runSet(out, now, serverNow, cloud, bytes); break;
            case OP_CLEAR: runClear(out, now, cloud); break;
            case OP_ALBUM_ADD: runAlbumAdd(out, now, serverNow, cloud, bytes); break;
            case OP_ALBUM_REMOVE: runAlbumRemove(out, now, cloud); break;
            case OP_DELETE: runDelete(out, now, cloud); break;
            default:
                job.state = FAILED;
                job.error = "BAD_PATH";
        }
        return out;
    }

    private static void runSet(Outcome out, long now, long serverNow, Cloud cloud, Bytes bytes) {
        PhotoJob job = out.job;
        byte[] jpeg = bytes.read(job);
        if (jpeg == null) {
            out.idle = true;
            return;
        }
        if (!ensureUploaded(out, jpeg, now, serverNow, cloud)) return;
        Result r = cloud.link(job.kind, job.rowId, job.elderId, job.path);
        if (r.cat == PhotoRules.Cat.OK) {
            done(job);
            out.linkedPath = job.path;
            if (!job.oldPath.isEmpty() && !job.oldPath.equals(job.path)) {
                out.spawned.add(delete(job.elderId, job.oldPath, now));
            }
        } else if (r.cat == PhotoRules.Cat.ROW_MISSING) {
            // The row's own save has not landed: try again at the next kick (after a refresh).
            job.state = WAITING_ROW;
            job.error = "";
            giveUpIfTooOld(job, now);
        } else {
            fail(job, r, now);
        }
    }

    private static void runClear(Outcome out, long now, Cloud cloud) {
        PhotoJob job = out.job;
        Result r = cloud.link(job.kind, job.rowId, job.elderId, null);
        if (r.cat == PhotoRules.Cat.OK || r.cat == PhotoRules.Cat.ROW_MISSING) {
            done(job);
            out.linkedPath = "";
            if (!job.oldPath.isEmpty()) out.spawned.add(delete(job.elderId, job.oldPath, now));
        } else {
            fail(job, r, now);
        }
    }

    private static void runDelete(Outcome out, long now, Cloud cloud) {
        PhotoJob job = out.job;
        Result r = cloud.deleteFile(job.path);
        switch (r.cat) {
            case OK:
            case NOT_FOUND:
            case REFUSED:     // a file of an elder outside the family: silent, the job is done
            case NOT_READY:   // no bucket, so no file
                done(job);
                break;
            default:
                fail(job, r, now);
        }
    }

    private static void runAlbumRemove(Outcome out, long now, Cloud cloud) {
        PhotoJob job = out.job;
        Result r = cloud.removeAlbumRow(job.uuid());
        if (r.cat == PhotoRules.Cat.OK || r.cat == PhotoRules.Cat.NOT_READY) {
            done(job);
            out.albumChanged = true;
            out.spawned.add(delete(job.elderId, job.path, now));
        } else {
            fail(job, r, now);
        }
    }

    private static void runAlbumAdd(Outcome out, long now, long serverNow, Cloud cloud, Bytes bytes) {
        PhotoJob job = out.job;
        byte[] jpeg = bytes.read(job);
        if (jpeg == null) {
            out.idle = true;
            return;
        }
        if (job.uploadedAt <= 0 && !roomBeforeUpload(out, now, cloud)) return;
        if (!ensureUploaded(out, jpeg, now, serverNow, cloud)) return;
        Result r = cloud.addAlbumRow(job.uuid(), job.elderId, job.sender);
        if (r.cat == PhotoRules.Cat.BAD_SENDER) {
            String again = PhotoRules.cleanSender(job.sender);
            job.sender = again.equals(job.sender) ? "" : again;
            r = cloud.addAlbumRow(job.uuid(), job.elderId, job.sender);
            if (r.cat == PhotoRules.Cat.BAD_SENDER && !job.sender.isEmpty()) {
                job.sender = "";
                r = cloud.addAlbumRow(job.uuid(), job.elderId, job.sender);
            }
        }
        if (r.cat == PhotoRules.Cat.OK) {
            albumDone(out);
            return;
        }
        if (r.cat != PhotoRules.Cat.RLS_DENIED) {
            fail(job, r, now);
            return;
        }
        // R2-check: the row may be there already, the album may be full, or the file is missing.
        Result exists = cloud.albumRowExists(job.uuid());
        if (exists.cat != PhotoRules.Cat.OK) {
            fail(job, exists, now);
            return;
        }
        if (exists.found) {
            albumDone(out);
            return;
        }
        Result count = cloud.albumRowCount(job.elderId);
        if (count.cat != PhotoRules.Cat.OK) {
            fail(job, count, now);
            return;
        }
        if (count.count >= PhotoRules.CAP_ALBUM_ROWS) {
            // No row uses the file: remove it now so it does not hold a file slot.
            Result d = cloud.deleteFile(job.path);
            if (d.cat != PhotoRules.Cat.OK && d.cat != PhotoRules.Cat.NOT_FOUND) {
                out.spawned.add(delete(job.elderId, job.path, now));
            }
            markFull(out);
            return;
        }
        // The file is missing (removed by someone): upload it once more and add the row again.
        job.uploadedAt = 0;
        if (!ensureUploaded(out, jpeg, now, serverNow, cloud)) return;
        Result again = cloud.addAlbumRow(job.uuid(), job.elderId, job.sender);
        if (again.cat == PhotoRules.Cat.OK) {
            albumDone(out);
        } else if (again.cat == PhotoRules.Cat.RLS_DENIED) {
            fail(job, PhotoRules.Cat.OFFLINE, now);
        } else {
            fail(job, again, now);
        }
    }

    /** R5 before S1: a full album (without this photo) means no upload, so no orphan takes a file slot. */
    private static boolean roomBeforeUpload(Outcome out, long now, Cloud cloud) {
        PhotoJob job = out.job;
        Result count = cloud.albumRowCount(job.elderId);
        if (count.cat != PhotoRules.Cat.OK) {
            fail(job, count, now);
            return false;
        }
        if (count.count < PhotoRules.CAP_ALBUM_ROWS) return true;
        Result exists = cloud.albumRowExists(job.uuid());
        if (exists.cat != PhotoRules.Cat.OK) {
            fail(job, exists, now);
            return false;
        }
        if (exists.found) return true;
        markFull(out);
        return false;
    }

    /**
     * S1 unless an upload of these bytes is known and younger than REUPLOAD_BEFORE_LINK. A stale or
     * unknown upload is deleted and redone, so storage writes a fresh created_at before the link
     * (another device's sweep only removes unreferenced files older than SWEEP_GRACE).
     */
    private static boolean ensureUploaded(Outcome out, byte[] jpeg, long now, long serverNow, Cloud cloud) {
        PhotoJob job = out.job;
        if (job.uploadedAt > 0 && !PhotoRules.needsReupload(job.uploadedAt, serverNow)) return true;
        if (job.uploadedAt > 0 && !deleteBeforeReupload(job, now, cloud)) return false;
        Result r = cloud.upload(job.path, jpeg);
        if (r.cat == PhotoRules.Cat.ALREADY_THERE) {
            // There from an earlier try whose answer was lost: its age is unknown, so redo it once.
            if (!deleteBeforeReupload(job, now, cloud)) return false;
            r = cloud.upload(job.path, jpeg);
            if (r.cat == PhotoRules.Cat.ALREADY_THERE) r = new Result(PhotoRules.Cat.OFFLINE, r.serverDate, 0, false);
        }
        if (r.cat == PhotoRules.Cat.OK) {
            job.uploadedAt = r.serverDate > 0 ? r.serverDate : serverNow;
            return true;
        }
        if (r.cat == PhotoRules.Cat.TOO_BIG && !job.lowQuality) {
            job.lowQuality = true;
            job.state = QUEUED;
            out.reencode = true;
            return false;
        }
        fail(job, r, now);
        return false;
    }

    private static boolean deleteBeforeReupload(PhotoJob job, long now, Cloud cloud) {
        Result d = cloud.deleteFile(job.path);
        if (d.cat == PhotoRules.Cat.OK || d.cat == PhotoRules.Cat.NOT_FOUND) {
            job.uploadedAt = 0;
            return true;
        }
        fail(job, d, now);
        return false;
    }

    private static void albumDone(Outcome out) {
        done(out.job);
        out.albumChanged = true;
    }

    private static void done(PhotoJob job) {
        job.state = DONE;
        job.error = "";
        job.unanswered = false;
        job.nextAt = 0;
    }

    /** FULL; the album list is read again in this kick, so the «album full» line shows only when R4 agrees. */
    private static void markFull(Outcome out) {
        PhotoJob job = out.job;
        out.albumChanged = true;
        job.state = FULL;
        job.error = "FULL";
        job.uploadedAt = 0;
    }

    /** A failed call: as fail(job, cat, now), remembering whether the call got any answer. */
    static void fail(PhotoJob job, Result r, long now) {
        fail(job, r.cat, now);
        job.unanswered = r.unanswered() && !job.isFinished();
    }

    /** A failed step: retry later, or FAILED when retrying cannot help or 14 days have passed. */
    static void fail(PhotoJob job, PhotoRules.Cat cat, long now) {
        job.unanswered = false;
        switch (cat) {
            case BAD_KEY:
            case BAD_PATH:
            case BAD_TYPE:
            case TOO_BIG:
            case REFUSED:
                job.state = FAILED;
                job.error = cat.name();
                return;
            case NOT_READY:
                job.attempts++;
                job.nextAt = now + PhotoRules.NOT_READY_RETRY_MS;
                job.error = cat.name();
                break;
            default:
                job.attempts++;
                job.nextAt = now + PhotoRules.backoffMs(job.attempts);
                job.error = PhotoRules.Cat.OFFLINE.name();
        }
        if (!WAITING_ROW.equals(job.state)) job.state = QUEUED;
        giveUpIfTooOld(job, now);
    }

    private static void giveUpIfTooOld(PhotoJob job, long now) {
        if (job.createdAt > 0 && now - job.createdAt >= PhotoRules.OUTBOX_GIVE_UP_MS) {
            job.state = FAILED;
            if (job.error.isEmpty()) job.error = PhotoRules.Cat.OFFLINE.name();
        }
    }

    /**
     * The cloud answers again (§3.3 «cloudBack»): every pending job whose last failure got no
     * answer at all is due now instead of at the end of its backoff, like iOS when the network
     * returns. Failures the cloud answered (HTTP 5xx, an unknown code, NOT_READY, a missing row)
     * keep their wait. Returns a new list; changed jobs are copies.
     */
    static List<PhotoJob> dueOnReconnect(List<PhotoJob> jobs, long now) {
        List<PhotoJob> out = new ArrayList<>(jobs.size());
        for (PhotoJob j : jobs) {
            if (j.unanswered && PhotoRules.Cat.OFFLINE.name().equals(j.error) && !j.isFinished() && j.nextAt > now) {
                PhotoJob due = j.copy();
                due.nextAt = now;
                out.add(due);
            } else {
                out.add(j);
            }
        }
        return out;
    }

    /** «Reintentar»: a finished-with-error job starts again, with a fresh 14-day window. */
    static PhotoJob retried(PhotoJob job, long now) {
        PhotoJob j = job.copy();
        j.state = QUEUED;
        j.error = "";
        j.unanswered = false;
        j.attempts = 0;
        j.nextAt = 0;
        j.createdAt = now;
        return j;
    }
}
