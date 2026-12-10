package pt.avotuga.familia;

import com.sun.net.httpserver.HttpServer;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Plain-JVM self-test of the pure photo sync code of the family app: PhotoRules, PhotoJob (with a
 * fake cloud) and the PhotoHttp transport (against a local server). Run by photo_rules_selftest.sh.
 * Test data only: the elder ids are made up and the keys are not real.
 */
public final class PhotoRulesSelfTest {
    private static int checks;
    private static final String ELDER = "fotos_prueba";
    private static final String OTHER = "fotos_otra";
    private static final String U1 = "0f8fad5b-d9cb-469f-a165-70867728950e";
    private static final String U2 = "7c9e6679-7425-40de-944b-e07fc1f90ae7";
    private static final long NOW = 1_800_000_000_000L;

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + what);
    }

    private static void eq(Object want, Object got, String what) {
        check(want == null ? got == null : want.equals(got), what + " (want " + want + ", got " + got + ")");
    }

    public static void main(String[] args) throws Exception {
        paths();
        sender();
        storageMapping();
        restMapping();
        timing();
        supersede();
        runner();
        reconnect();
        announceSent();
        countCopy();
        sweep();
        merge();
        images();
        http();
        System.out.println(checks + " checks passed");
        System.out.println("PHOTO RULES SELFTEST OK");
    }

    // ---- Paths -------------------------------------------------------------------------------
    private static void paths() {
        String own = ELDER + "/contacts/" + U1 + ".jpg";
        eq(own, PhotoRules.objectPath(ELDER, PhotoRules.KIND_CONTACTS, U1), "objectPath");
        check(PhotoRules.isValidPath(ELDER, "contacts", own), "own path ok");
        check(!PhotoRules.isValidPath(OTHER, "contacts", own), "other elder refused");
        check(!PhotoRules.isValidPath(ELDER, "reminders", own), "wrong kind refused");
        check(!PhotoRules.isValidPath(ELDER, "contacts", ELDER + "/contacts/../" + U1 + ".jpg"), "'..' refused");
        check(!PhotoRules.isValidPath(ELDER, "contacts", "https://x/y.jpg"), "URL refused");
        check(!PhotoRules.isValidPath(ELDER, "contacts", ELDER + "/contacts/" + U1.toUpperCase() + ".jpg"), "uppercase uuid refused");
        check(!PhotoRules.isValidPath(ELDER, "contacts", ELDER + "/contacts/" + U1 + ".jpeg"), ".jpeg refused");
        check(!PhotoRules.isValidPath(ELDER, "contacts", own + "\n"), "trailing newline refused");
        check(!PhotoRules.isValidPath(ELDER, "contacts", "null"), "\"null\" refused");
        check(!PhotoRules.isValidPath(ELDER, "secret", ELDER + "/secret/" + U1 + ".jpg"), "kind secret refused");
        eq("", PhotoRules.objectPath("José", "contacts", U1), "elder id outside the charset gives no path");
        eq(U1, PhotoRules.uuidOf(own), "uuidOf");
        eq("", PhotoRules.cloudPath(ELDER, "contacts", null), "cloud null");
        eq("", PhotoRules.cloudPath(ELDER, "contacts", "https://x/y.jpg"), "cloud URL is no photo");
        eq(own, PhotoRules.cloudPath(ELDER, "contacts", " " + own + " "), "cloud value trimmed");
        check(PhotoRules.isValidUuid(PhotoRules.newUuid()), "newUuid is lowercase v4 shape");
    }

    // ---- Sender ------------------------------------------------------------------------------
    /** The database check of elder_photos.sender_name (011), as code points. */
    private static boolean dbAccepts(String s) {
        if (s.codePointCount(0, s.length()) > 10) return false;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            boolean bad = Character.getType(cp) == Character.CONTROL
                    || cp == 0x00AD || cp == 0x034F || cp == 0x061C || cp == 0x115F || cp == 0x1160
                    || cp == 0x17B4 || cp == 0x17B5 || cp == 0x180E || (cp >= 0x200B && cp <= 0x200F)
                    || cp == 0x2028 || cp == 0x2029 || (cp >= 0x202A && cp <= 0x202E)
                    || (cp >= 0x2060 && cp <= 0x206F) || cp == 0x2800 || cp == 0x3164 || cp == 0xFEFF
                    || cp == 0xFFA0 || (cp >= 0xFFF9 && cp <= 0xFFFB) || (cp >= 0xE0000 && cp <= 0xE007F);
            if (bad) return false;
        }
        return true;
    }

    private static void sender() {
        eq("Pilar", PhotoRules.cleanSender("Pi‮lar"), "U+202E stripped");
        eq("Pilar", PhotoRules.cleanSender("Pi​lar"), "U+200B stripped");
        eq("Pilar", PhotoRules.cleanSender("Pilar 😀"), "emoji stripped");
        eq("José Mª", PhotoRules.cleanSender("José Mª"), "José Mª kept");
        eq("José", PhotoRules.cleanSender("José"), "NFC");
        eq("Abcdefghij", PhotoRules.cleanSender("Abcdefghijk"), "11 letters cut to 10");
        eq("Ana María", PhotoRules.cleanSender("  Ana    María  "), "spaces collapsed and trimmed");
        eq("", PhotoRules.cleanSender(null), "null is empty");
        for (String ok : new String[]{"José Mª", "O'Neil-Ruí", "Ελένη", "Ольга"}) {
            eq(ok, PhotoRules.cleanSender(ok), "accepted by the cloud and kept: " + ok);
        }
        int[] refused = {0x2028, 0x2029, 0x206A, 0xFFF9, 0xE0041, 0x3164, 0x115F, 0x2800, 0x034F, 0x202E, 0x200B};
        for (int cp : refused) {
            String dirty = "Pi" + new String(Character.toChars(cp)) + "lar";
            String clean = PhotoRules.cleanSender(dirty);
            check(dbAccepts(clean), "cleanSender output accepted by the cloud for U+" + Integer.toHexString(cp));
            eq("Pilar", clean, "U+" + Integer.toHexString(cp) + " stripped");
        }
        Random rnd = new Random(42);
        for (int n = 0; n < 5000; n++) {
            StringBuilder sb = new StringBuilder();
            int len = rnd.nextInt(20);
            for (int i = 0; i < len; i++) {
                int cp = rnd.nextInt(4) == 0 ? rnd.nextInt(0x30000) : (rnd.nextBoolean() ? 'a' + rnd.nextInt(26) : rnd.nextInt(0x3000));
                if (cp >= 0xD800 && cp <= 0xDFFF) continue;
                sb.appendCodePoint(cp);
            }
            String clean = PhotoRules.cleanSender(sb.toString());
            if (!dbAccepts(clean)) throw new AssertionError("FAILED: fuzz output refused by the cloud: " + clean);
            String typed = PhotoRules.filterSenderInput(sb.toString());
            if (!dbAccepts(PhotoRules.cleanSender(typed))) throw new AssertionError("FAILED: typed fuzz refused");
        }
        checks++;
        eq("Ana ", PhotoRules.filterSenderInput("Ana "), "typing keeps a trailing space");
        eq("Abcdefghij", PhotoRules.filterSenderInput("Abcdefghijk"), "typing caps at 10");
    }

    // ---- Answer mapping ----------------------------------------------------------------------
    private static PhotoRules.Cat storage(int status, String code, String message) {
        return PhotoRules.classifyStorage(status, new PhotoRules.StorageError(true, code, message));
    }

    private static void storageMapping() {
        eq(PhotoRules.Cat.OK, PhotoRules.classifyStorage(200, null), "200 OK");
        eq(PhotoRules.Cat.ALREADY_THERE, storage(400, "KeyAlreadyExists", "The resource already exists"), "duplicate → success");
        eq(PhotoRules.Cat.OFFLINE, storage(400, "ResourceLocked", "locked"), "statusCode 409 with another code is not ALREADY_THERE");
        eq(PhotoRules.Cat.OFFLINE, storage(400, "TransactionError", "x"), "TransactionError (409) → OFFLINE");
        eq(PhotoRules.Cat.OFFLINE, storage(400, "InvalidKey", "Invalid key"), "InvalidKey → OFFLINE");
        eq(PhotoRules.Cat.OFFLINE, PhotoRules.classifyStorage(400, new PhotoRules.StorageError(false, null, null)), "plain-text body → OFFLINE");
        eq(PhotoRules.Cat.OFFLINE, PhotoRules.classifyStorage(503, null), "5xx → OFFLINE");
        eq(PhotoRules.Cat.OFFLINE, PhotoRules.classifyStorage(0, null), "no answer → OFFLINE");
        eq(PhotoRules.Cat.REFUSED, storage(400, "AccessDenied", "new row violates row-level security policy"), "RLS refusal");
        eq(PhotoRules.Cat.REFUSED, storage(400, "AccessDenied", "new row violates row-level security policy (family-photos guard)"), "guard refusal");
        eq(PhotoRules.Cat.REFUSED, storage(400, "AccessDenied", "Access denied"), "S3 on a hidden file");
        eq(PhotoRules.Cat.BAD_KEY, storage(400, "AccessDenied", "Invalid Compact JWS"), "other AccessDenied → BAD_KEY");
        eq(PhotoRules.Cat.BAD_KEY, PhotoRules.classifyStorage(401, null), "HTTP 401 → BAD_KEY");
        eq(PhotoRules.Cat.NOT_READY, storage(400, "NoSuchBucket", "Bucket not found"), "no bucket");
        eq(PhotoRules.Cat.NOT_FOUND, storage(400, "NoSuchKey", "Object not found"), "no file");
        eq(PhotoRules.Cat.TOO_BIG, storage(400, "EntityTooLarge", "x"), "too big");
        eq(PhotoRules.Cat.BAD_TYPE, storage(400, "InvalidMimeType", "x"), "bad type");
        eq("su espacio de fotos está lleno", PhotoRules.reason("REFUSED"), "REFUSED copy");
        eq("la clave de la nube no es válida", PhotoRules.reason("BAD_KEY"), "BAD_KEY copy");
    }

    private static void restMapping() {
        eq(PhotoRules.Cat.OK, PhotoRules.classifyRest(201, "", PhotoRules.Cat.BAD_SENDER), "201");
        eq(PhotoRules.Cat.RLS_DENIED, PhotoRules.classifyRest(401, "42501", PhotoRules.Cat.BAD_SENDER), "401 42501 is RLS, not a key");
        eq(PhotoRules.Cat.BAD_KEY, PhotoRules.classifyRest(401, "PGRST301", PhotoRules.Cat.BAD_SENDER), "PGRST301");
        eq(PhotoRules.Cat.BAD_KEY, PhotoRules.classifyRest(401, "PGRST303", PhotoRules.Cat.BAD_SENDER), "PGRST303");
        eq(PhotoRules.Cat.NOT_READY, PhotoRules.classifyRest(404, "PGRST205", PhotoRules.Cat.BAD_SENDER), "no table");
        eq(PhotoRules.Cat.BAD_PATH, PhotoRules.classifyRest(400, "23514", PhotoRules.Cat.BAD_PATH), "R1 check");
        eq(PhotoRules.Cat.BAD_SENDER, PhotoRules.classifyRest(400, "23514", PhotoRules.Cat.BAD_SENDER), "R2 check");
        eq(PhotoRules.Cat.OFFLINE, PhotoRules.classifyRest(502, "", PhotoRules.Cat.BAD_PATH), "5xx");
    }

    private static void timing() {
        eq(15_000L, PhotoRules.backoffMs(1), "backoff 1");
        eq(60_000L, PhotoRules.backoffMs(2), "backoff 2");
        eq(300_000L, PhotoRules.backoffMs(3), "backoff 3");
        eq(1_800_000L, PhotoRules.backoffMs(4), "backoff 4");
        eq(1_800_000L, PhotoRules.backoffMs(40), "backoff stays at 30 min");
        check(PhotoRules.needsReupload(0, NOW), "unknown upload time → reupload");
        check(!PhotoRules.needsReupload(NOW - 11 * PhotoRules.HOUR_MS, NOW), "11 h old → link");
        check(PhotoRules.needsReupload(NOW - 13 * PhotoRules.HOUR_MS, NOW), "13 h old → reupload");
        check(PhotoRules.sweepDue(0, NOW), "never swept → due");
        check(!PhotoRules.sweepDue(NOW - PhotoRules.HOUR_MS, NOW), "swept 1 h ago → not due");
        check(PhotoRules.sweepDue(NOW + PhotoRules.DAY_MS, NOW), "clock moved back → due");
    }

    // ---- Supersede ---------------------------------------------------------------------------
    private static String path(String kind, String uuid) {
        return ELDER + "/" + kind + "/" + uuid + ".jpg";
    }

    private static void supersede() {
        PhotoJob a = PhotoJob.set("contacts", "row1", ELDER, path("contacts", U1), "", "", NOW);
        PhotoJob b = PhotoJob.set("contacts", "row1", ELDER, path("contacts", U2), "", "", NOW);
        List<PhotoJob> l = PhotoJob.supersede(Collections.singletonList(a), b, NOW);
        eq(1, l.size(), "a never-run set is simply replaced");
        eq(b.jobId, l.get(0).jobId, "the new job stays");

        PhotoJob ran = a.copy();
        ran.attempts = 1;
        l = PhotoJob.supersede(Collections.singletonList(ran), b, NOW);
        eq(2, l.size(), "a set that ran leaves a delete");
        eq(PhotoJob.OP_DELETE, l.get(0).op, "delete_object first");
        eq(a.path, l.get(0).path, "for the old job's file");

        PhotoJob midRun = a.copy();
        midRun.state = PhotoJob.UPLOADING;
        PhotoJob clear = PhotoJob.clear("contacts", "row1", ELDER, "", NOW);
        l = PhotoJob.supersede(Collections.singletonList(midRun), clear, NOW);
        eq(2, l.size(), "a set superseded while uploading leaves a delete");
        check(l.get(0).op.equals(PhotoJob.OP_DELETE) && l.get(0).path.equals(a.path), "its file is deleted after the run");
        boolean stillThere = false;
        for (PhotoJob j : l) stillThere |= j.jobId.equals(midRun.jobId);
        check(!stillThere, "the running job's result finds no job to update");

        PhotoJob otherRow = PhotoJob.set("contacts", "row2", ELDER, path("contacts", U2), "", "", NOW);
        l = PhotoJob.supersede(Collections.singletonList(otherRow), clear, NOW);
        eq(2, l.size(), "another row is untouched");
        PhotoJob box = PhotoJob.set("reminders", "row1", ELDER, path("reminders", U2), "", "", NOW);
        l = PhotoJob.supersede(Collections.singletonList(box), clear, NOW);
        eq(2, l.size(), "same row id of another kind is untouched");

        PhotoJob add = PhotoJob.albumAdd(ELDER, path("album", U1), "Pilar", NOW);
        add.uploadedAt = NOW;
        PhotoJob remove = PhotoJob.albumRemove(ELDER, path("album", U1), NOW);
        l = PhotoJob.supersede(Collections.singletonList(add), remove, NOW);
        eq(1, l.size(), "album_remove replaces the pending add (R3 + S3 clean up)");
        eq(PhotoJob.OP_ALBUM_REMOVE, l.get(0).op, "the remove stays");
        supersedeOldPath();
    }

    /** The file a new face or box job deletes after its link survives the job it replaces. */
    private static void supersedeOldPath() {
        String p0 = path("contacts", U1), pa = path("contacts", U2);
        String pb = path("contacts", "3b241101-e2bb-4255-8caf-4136c566a962");
        // «Quitar foto» offline (clear of P0 waiting), then a new photo: the model gave the set no old path.
        PhotoJob clear = PhotoJob.clear("contacts", "row1", ELDER, p0, NOW);
        PhotoJob set = PhotoJob.set("contacts", "row1", ELDER, pb, "", "", NOW);
        List<PhotoJob> l = PhotoJob.supersede(Collections.singletonList(clear), set, NOW);
        eq(1, l.size(), "the waiting clear is replaced");
        eq(p0, l.get(0).oldPath, "the new set still deletes P0 after its link");
        eq(set.jobId, l.get(0).jobId, "same job id");
        eq("", set.oldPath, "the caller's job is not changed");

        // A set linked PA in this kick (done, model not updated yet): the next set deletes PA, not P0.
        PhotoJob linked = PhotoJob.set("contacts", "row1", ELDER, pa, p0, "", NOW);
        linked.state = PhotoJob.DONE;
        PhotoJob next = PhotoJob.set("contacts", "row1", ELDER, pb, p0, "", NOW);
        l = PhotoJob.supersede(Collections.singletonList(linked), next, NOW);
        eq(2, l.size(), "the done job stays until the main thread applies it");
        eq(pa, l.get(1).oldPath, "the new set deletes the just-linked PA (P0 goes with the done job)");
        PhotoJob clearAfter = PhotoJob.clear("contacts", "row1", ELDER, p0, NOW);
        eq(pa, PhotoJob.supersede(Collections.singletonList(linked), clearAfter, NOW).get(1).oldPath,
                "a clear after a fresh link deletes PA too");

        // Nothing to take over: the job is added as it is.
        PhotoJob plain = PhotoJob.set("contacts", "row1", ELDER, pb, p0, "", NOW);
        l = PhotoJob.supersede(Collections.singletonList(PhotoJob.set("contacts", "row1", ELDER, pa, p0, "", NOW)), plain, NOW);
        check(l.get(l.size() - 1) == plain, "same old path: the very same job");
        PhotoJob otherRow = PhotoJob.clear("contacts", "row2", ELDER, pa, NOW);
        l = PhotoJob.supersede(Collections.singletonList(otherRow), PhotoJob.set("contacts", "row1", ELDER, pb, "", "", NOW), NOW);
        eq("", l.get(1).oldPath, "another row's old path is never taken");
    }

    // ---- Runner with a fake cloud ------------------------------------------------------------
    private static class FakeCloud implements PhotoJob.Cloud {
        final List<String> calls = new ArrayList<>();
        final Set<String> files = new HashSet<>();
        final Set<String> rows = new HashSet<>();
        final Set<String> rowsInDb = new HashSet<>();
        int albumRows;
        PhotoRules.Cat uploadAnswer;
        /** uploadAnswer comes with an HTTP answer (a server Date), not as a dropped connection. */
        boolean uploadAnswered;
        PhotoRules.Cat linkAnswer;
        PhotoRules.Cat deleteAnswer;
        int badSenderAnswers;
        long serverDate = NOW;

        @Override public PhotoJob.Result upload(String path, byte[] jpeg) {
            calls.add("S1");
            if (uploadAnswer != null) {
                return uploadAnswered ? new PhotoJob.Result(uploadAnswer, serverDate, 0, false) : PhotoJob.Result.of(uploadAnswer);
            }
            if (!files.add(path)) return PhotoJob.Result.of(PhotoRules.Cat.ALREADY_THERE);
            return new PhotoJob.Result(PhotoRules.Cat.OK, serverDate, 0, false);
        }

        @Override public PhotoJob.Result deleteFile(String path) {
            calls.add("S3");
            if (deleteAnswer != null) return PhotoJob.Result.of(deleteAnswer);
            return PhotoJob.Result.of(files.remove(path) ? PhotoRules.Cat.OK : PhotoRules.Cat.NOT_FOUND);
        }

        @Override public PhotoJob.Result link(String kind, String rowId, String elderId, String path) {
            calls.add(path == null ? "R1null" : "R1");
            if (linkAnswer != null) return PhotoJob.Result.of(linkAnswer);
            return PhotoJob.Result.of(rowsInDb.contains(rowId) ? PhotoRules.Cat.OK : PhotoRules.Cat.ROW_MISSING);
        }

        @Override public PhotoJob.Result addAlbumRow(String uuid, String elderId, String sender) {
            calls.add("R2:" + sender);
            if (badSenderAnswers > 0) {
                badSenderAnswers--;
                return PhotoJob.Result.of(PhotoRules.Cat.BAD_SENDER);
            }
            if (rows.contains(uuid)) return PhotoJob.Result.of(PhotoRules.Cat.OK);
            if (!files.contains(path("album", uuid)) || albumRows >= PhotoRules.CAP_ALBUM_ROWS) {
                return PhotoJob.Result.of(PhotoRules.Cat.RLS_DENIED);
            }
            rows.add(uuid);
            albumRows++;
            return PhotoJob.Result.of(PhotoRules.Cat.OK);
        }

        @Override public PhotoJob.Result albumRowExists(String uuid) {
            calls.add("R2check");
            return new PhotoJob.Result(PhotoRules.Cat.OK, 0, 0, rows.contains(uuid));
        }

        @Override public PhotoJob.Result albumRowCount(String elderId) {
            calls.add("R5");
            return new PhotoJob.Result(PhotoRules.Cat.OK, serverDate, albumRows, false);
        }

        @Override public PhotoJob.Result removeAlbumRow(String uuid) {
            calls.add("R3");
            if (rows.remove(uuid)) albumRows--;
            return PhotoJob.Result.of(PhotoRules.Cat.OK);
        }
    }

    private static final PhotoJob.Bytes READY = j -> new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1};

    // ---- Reconnect: no-answer failures run at once, answered failures keep their backoff -------
    private static void reconnect() {
        // No network: S1 gets no answer at all.
        FakeCloud c = new FakeCloud();
        c.uploadAnswer = PhotoRules.Cat.OFFLINE;
        PhotoJob dropped = run(PhotoJob.albumAdd(ELDER, path("album", U1), "Pilar", NOW), c).job;
        eq(PhotoRules.Cat.OFFLINE.name(), dropped.error, "no answer → OFFLINE");
        check(dropped.unanswered, "no answer is remembered");
        eq(NOW + PhotoRules.OUTBOX_BACKOFF_MS[0], dropped.nextAt, "no answer → first backoff step");

        // The server answered with a failure (HTTP 5xx or an unknown code): also OFFLINE, but answered.
        FakeCloud c2 = new FakeCloud();
        c2.uploadAnswer = PhotoRules.Cat.OFFLINE;
        c2.uploadAnswered = true;
        PhotoJob answered = run(PhotoJob.albumAdd(ELDER, path("album", U2), "Pilar", NOW), c2).job;
        eq(PhotoRules.Cat.OFFLINE.name(), answered.error, "HTTP failure → OFFLINE");
        check(!answered.unanswered, "HTTP failure is an answered failure");

        // A later answered failure clears the flag.
        PhotoJob again = dropped.copy();
        PhotoJob.fail(again, new PhotoJob.Result(PhotoRules.Cat.OFFLINE, NOW, 0, false), NOW);
        check(!again.unanswered, "answered failure after a dropped one keeps the backoff");
        check(again.copy().unanswered == again.unanswered, "copy keeps the flag");

        // Deep in the backoff (30 min step), plus a NOT_READY job and a finished one.
        PhotoJob deep = dropped.copy();
        deep.attempts = 4;
        deep.nextAt = NOW + 30 * PhotoRules.MINUTE_MS;
        PhotoJob server = answered.copy();
        server.attempts = 4;
        server.nextAt = NOW + 30 * PhotoRules.MINUTE_MS;
        PhotoJob notReady = PhotoJob.albumAdd(ELDER, path("album", U1), "", NOW);
        PhotoJob.fail(notReady, PhotoRules.Cat.NOT_READY, NOW);
        PhotoJob failed = dropped.copy();
        failed.state = PhotoJob.FAILED;
        List<PhotoJob> before = Arrays.asList(deep, server, notReady, failed);
        List<PhotoJob> after = PhotoJob.dueOnReconnect(before, NOW + PhotoRules.MINUTE_MS);
        eq(NOW + PhotoRules.MINUTE_MS, after.get(0).nextAt, "reconnect: dropped job due now");
        eq(NOW + 30 * PhotoRules.MINUTE_MS, after.get(1).nextAt, "reconnect: HTTP-error job keeps its 30 min backoff");
        eq(NOW + PhotoRules.NOT_READY_RETRY_MS, after.get(2).nextAt, "reconnect: NOT_READY keeps its hour");
        check(after.get(3) == failed, "reconnect: a FAILED job is left alone");
        eq(NOW + 30 * PhotoRules.MINUTE_MS, deep.nextAt, "reconnect: the old list is not changed");
        eq(4, after.get(0).attempts, "reconnect: attempts kept (the cap ladder goes on)");

        // Once due, the job runs again on the next kick.
        c.uploadAnswer = null;
        PhotoJob.Outcome o = PhotoJob.run(after.get(0), NOW + PhotoRules.MINUTE_MS, NOW, c, READY);
        check(!o.idle, "reconnect: the due job runs at once");
        check(!o.job.unanswered, "a success leaves no flag behind");
        eq(PhotoJob.DONE, o.job.state, "reconnect: sent");
    }

    // ---- «Fotos enviadas a su móvil.» --------------------------------------------------------
    private static void announceSent() {
        check(!PhotoRules.announceAlbumSent(true, 1, 0), "photo A landed, photo B still preparing → not yet");
        check(!PhotoRules.announceAlbumSent(true, 0, 1), "photo B queued → not yet");
        check(PhotoRules.announceAlbumSent(true, 0, 0), "nothing preparing or queued → say it");
        check(!PhotoRules.announceAlbumSent(false, 0, 0), "nothing landed → never");
        // A lands while B is being prepared, then B is refused: still owed, so it is said then.
        boolean owed = true;
        check(!PhotoRules.announceAlbumSent(owed, 1, 0), "A landed during B's preparing");
        check(PhotoRules.announceAlbumSent(owed, 0, 0), "B refused: the owed toast is said");
    }

    // ---- Count copy (§3.5) -------------------------------------------------------------------
    private static void countCopy() {
        eq("1 foto esperando conexión. Se enviará sola.", PhotoCopy.waiting(1), "waiting singular");
        eq("3 fotos esperando conexión. Se enviarán solas.", PhotoCopy.waiting(3), "waiting plural");
        eq("Enviando 1 foto…", PhotoCopy.sending(1), "sending singular");
        eq("Enviando 2 fotos…", PhotoCopy.sending(2), "sending plural");
        eq("Tienes 1 foto de una cara o de una caja guardada solo en este móvil.", PhotoCopy.backfill(1), "backfill singular");
        eq("Tienes 4 fotos de caras o cajas guardadas solo en este móvil.", PhotoCopy.backfill(4), "backfill plural");
        eq("Mandarla a su móvil", PhotoCopy.backfillButton(1), "backfill button singular");
        eq("Mandarlas a su móvil", PhotoCopy.backfillButton(2), "backfill button plural");
        for (int n = 0; n <= 12; n++) {
            check(!PhotoCopy.waiting(n).startsWith("1 fotos") && !PhotoCopy.backfill(n).contains(" 1 fotos")
                    && !PhotoCopy.sending(n).contains(" 1 fotos"), "no «1 fotos» for " + n);
        }
    }

    private static PhotoJob.Outcome run(PhotoJob j, FakeCloud c) {
        return PhotoJob.run(j, NOW, NOW, c, READY);
    }

    private static void runner() {
        // set: upload, link, delete the old file.
        FakeCloud c = new FakeCloud();
        c.rowsInDb.add("row1");
        c.files.add(path("contacts", U2));
        PhotoJob set = PhotoJob.set("contacts", "row1", ELDER, path("contacts", U1), path("contacts", U2), "", NOW);
        PhotoJob.Outcome o = run(set, c);
        eq(PhotoJob.DONE, o.job.state, "set done");
        eq(set.path, o.linkedPath, "model gets the new path");
        eq(Arrays.asList("S1", "R1"), c.calls, "S1 then R1");
        eq(1, o.spawned.size(), "old file queued for delete");
        eq(path("contacts", U2), o.spawned.get(0).path, "the old path");
        eq(NOW, o.job.uploadedAt, "uploadedAt is the server Date of the 200");

        // waiting_row on [] (the row's own save has not landed), then linked without a new upload.
        c = new FakeCloud();
        o = run(PhotoJob.set("contacts", "row9", ELDER, path("contacts", U1), "", "", NOW), c);
        eq(PhotoJob.WAITING_ROW, o.job.state, "R1 [] → waiting_row");
        eq(0, o.job.attempts, "waiting_row is not a failure");
        check(o.linkedPath == null, "nothing linked yet");
        c.rowsInDb.add("row9");
        c.calls.clear();
        o = PhotoJob.run(o.job, NOW + PhotoRules.MINUTE_MS, NOW + PhotoRules.MINUTE_MS, c, READY);
        eq(PhotoJob.DONE, o.job.state, "linked at the next kick");
        eq(Collections.singletonList("R1"), c.calls, "no second upload while the upload is fresh");

        // A stale upload (13 h) is redone before linking.
        c = new FakeCloud();
        c.rowsInDb.add("row1");
        PhotoJob stale = PhotoJob.set("contacts", "row1", ELDER, path("contacts", U1), "", "", NOW);
        stale.uploadedAt = NOW - 13 * PhotoRules.HOUR_MS;
        stale.state = PhotoJob.WAITING_ROW;
        c.files.add(stale.path);
        o = run(stale, c);
        eq(Arrays.asList("S3", "S1", "R1"), c.calls, "stale upload: S3, S1, then R1");
        eq(NOW, o.job.uploadedAt, "fresh uploadedAt");

        // uploadedAt lost (answer lost, crash): ALREADY_THERE → redo once so the age is known.
        c = new FakeCloud();
        c.rowsInDb.add("row1");
        PhotoJob lost = PhotoJob.set("contacts", "row1", ELDER, path("contacts", U1), "", "", NOW);
        c.files.add(lost.path);
        o = run(lost, c);
        eq(Arrays.asList("S1", "S3", "S1", "R1"), c.calls, "ALREADY_THERE with no upload time: S3 and S1 again");
        eq(PhotoJob.DONE, o.job.state, "then linked");

        // A storage answer with statusCode 409 but another code never counts as uploaded.
        c = new FakeCloud();
        c.uploadAnswer = storage(400, "ResourceLocked", "locked");
        o = run(PhotoJob.set("contacts", "row1", ELDER, path("contacts", U1), "", "", NOW), c);
        eq(PhotoJob.QUEUED, o.job.state, "409-ish answer → backoff");
        eq("OFFLINE", o.job.error, "as OFFLINE");
        eq(NOW + 15_000L, o.job.nextAt, "first backoff 15 s");
        check(!c.calls.contains("R1"), "never linked without a file");

        // Failures that retrying cannot fix.
        c = new FakeCloud();
        c.uploadAnswer = PhotoRules.Cat.REFUSED;
        o = run(PhotoJob.set("contacts", "row1", ELDER, path("contacts", U1), "", "", NOW), c);
        eq(PhotoJob.FAILED, o.job.state, "REFUSED → failed");
        eq("REFUSED", o.job.error, "with its reason");
        c.uploadAnswer = PhotoRules.Cat.BAD_KEY;
        eq(PhotoJob.FAILED, run(PhotoJob.set("contacts", "row1", ELDER, path("contacts", U1), "", "", NOW), c).job.state, "BAD_KEY → failed");
        c.uploadAnswer = PhotoRules.Cat.NOT_READY;
        o = run(PhotoJob.set("contacts", "row1", ELDER, path("contacts", U1), "", "", NOW), c);
        eq(NOW + PhotoRules.HOUR_MS, o.job.nextAt, "NOT_READY → retry in an hour");
        c = new FakeCloud();
        c.linkAnswer = PhotoRules.Cat.BAD_PATH;
        eq(PhotoJob.FAILED, run(PhotoJob.set("contacts", "row1", ELDER, path("contacts", U1), "", "", NOW), c).job.state, "R1 23514 → failed");

        // TOO_BIG: re-encode once, then failed.
        c = new FakeCloud();
        c.uploadAnswer = PhotoRules.Cat.TOO_BIG;
        o = run(PhotoJob.set("contacts", "row1", ELDER, path("contacts", U1), "", "", NOW), c);
        check(o.reencode && o.job.lowQuality && PhotoJob.QUEUED.equals(o.job.state), "TOO_BIG → re-encode once");
        o = run(o.job, c);
        eq(PhotoJob.FAILED, o.job.state, "TOO_BIG again → failed");
        eq("la foto es demasiado grande", PhotoRules.reason(o.job.error), "with its copy");

        // 14 days of failures → failed.
        c = new FakeCloud();
        c.uploadAnswer = PhotoRules.Cat.OFFLINE;
        PhotoJob old = PhotoJob.set("contacts", "row1", ELDER, path("contacts", U1), "", "", NOW - 15 * PhotoRules.DAY_MS);
        eq(PhotoJob.FAILED, run(old, c).job.state, "offline for 14 days → failed");
        eq(PhotoJob.QUEUED, PhotoJob.retried(run(old, c).job, NOW).state, "«Reintentar» queues it again");

        // Not prepared yet, or not due yet → nothing happens.
        c = new FakeCloud();
        o = PhotoJob.run(PhotoJob.set("contacts", "row1", ELDER, path("contacts", U1), "", "", NOW), NOW, NOW, c, j -> null);
        check(o.idle && c.calls.isEmpty(), "no bytes yet → idle");
        PhotoJob later = PhotoJob.set("contacts", "row1", ELDER, path("contacts", U1), "", "", NOW);
        later.nextAt = NOW + 1;
        check(run(later, c).idle, "not due → idle");

        // clear: R1 null, then the old file.
        c = new FakeCloud();
        c.rowsInDb.add("row1");
        o = run(PhotoJob.clear("contacts", "row1", ELDER, path("contacts", U1), NOW), c);
        eq(PhotoJob.DONE, o.job.state, "clear done");
        eq("", o.linkedPath, "model path emptied");
        eq(1, o.spawned.size(), "old file queued for delete");
        c = new FakeCloud();
        eq(PhotoJob.DONE, run(PhotoJob.clear("contacts", "gone", ELDER, "", NOW), c).job.state, "clear of a deleted row is done");

        // delete_object: gone, missing and hidden all end the job.
        c = new FakeCloud();
        eq(PhotoJob.DONE, run(PhotoJob.delete(ELDER, path("contacts", U1), NOW), c).job.state, "NoSuchKey → done");
        c.deleteAnswer = PhotoRules.Cat.REFUSED;
        eq(PhotoJob.DONE, run(PhotoJob.delete(ELDER, path("contacts", U1), NOW), c).job.state, "S3 REFUSED is silent → done");
        c.deleteAnswer = PhotoRules.Cat.OFFLINE;
        eq(PhotoJob.QUEUED, run(PhotoJob.delete(ELDER, path("contacts", U1), NOW), c).job.state, "offline delete → backoff");

        albumRunner();
    }

    private static void albumRunner() {
        // Happy path: R5, S1, R2.
        FakeCloud c = new FakeCloud();
        PhotoJob add = PhotoJob.albumAdd(ELDER, path("album", U1), "Pilar", NOW);
        PhotoJob.Outcome o = run(add, c);
        eq(PhotoJob.DONE, o.job.state, "album add done");
        check(o.albumChanged, "album changed");
        eq(Arrays.asList("R5", "S1", "R2:Pilar"), c.calls, "R5, S1, R2");

        // Full before uploading: no file is uploaded.
        c = new FakeCloud();
        c.albumRows = 60;
        o = run(PhotoJob.albumAdd(ELDER, path("album", U2), "Pilar", NOW), c);
        eq(PhotoJob.FULL, o.job.state, "full before upload");
        check(!c.calls.contains("S1"), "no orphan upload when full");
        check(o.albumChanged, "FULL before upload re-reads the album list (R4) in this kick");
        eq("su espacio de fotos está lleno", PhotoRules.reason(o.job.error), "full copy");

        // A retry of a photo already in a full album still succeeds.
        c = new FakeCloud();
        c.albumRows = 60;
        c.rows.add(U1);
        c.files.add(path("album", U1));
        o = run(PhotoJob.albumAdd(ELDER, path("album", U1), "Pilar", NOW), c);
        eq(PhotoJob.DONE, o.job.state, "retry at the cap → done");

        // R2 refused, R2-check finds the row (a lost answer) → done.
        c = new FakeCloud() {
            @Override public PhotoJob.Result addAlbumRow(String uuid, String elderId, String sender) {
                calls.add("R2");
                rows.add(uuid);
                return PhotoJob.Result.of(PhotoRules.Cat.RLS_DENIED);
            }
        };
        o = run(PhotoJob.albumAdd(ELDER, path("album", U1), "Pilar", NOW), c);
        eq(PhotoJob.DONE, o.job.state, "R2-check finds the row → done");

        // R2 refused, no row, album full (filled meanwhile) → FULL only after the R2-check, file deleted.
        FakeCloud race = new FakeCloud() {
            @Override public PhotoJob.Result upload(String path, byte[] jpeg) {
                PhotoJob.Result r = super.upload(path, jpeg);
                albumRows = 60;
                return r;
            }
        };
        o = run(PhotoJob.albumAdd(ELDER, path("album", U2), "Pilar", NOW), race);
        eq(PhotoJob.FULL, o.job.state, "FULL after the R2-check");
        eq(Arrays.asList("R5", "S1", "R2:Pilar", "R2check", "R5", "S3"), race.calls, "R2-check then delete the unused file");
        check(o.albumChanged, "FULL after the R2-check re-reads the album list (R4) in this kick");

        // The «album full» line follows the album list only: a FULL job after photos were removed
        // (E14 clean-up) no longer shows it.
        check(!PhotoRules.albumFull(55), "55 rows: no «album full» line, even with a FULL job");
        check(!PhotoRules.albumFull(0), "empty album: no line");
        check(PhotoRules.albumFull(PhotoRules.CAP_ALBUM_ROWS), "60 rows: «album full» line");
        check(!race.files.contains(path("album", U2)), "no orphan left");

        // R2 refused, no row, room left → the file is missing: upload again and add again.
        FakeCloud missing = new FakeCloud();
        PhotoJob gone = PhotoJob.albumAdd(ELDER, path("album", U1), "Pilar", NOW);
        gone.uploadedAt = NOW;
        o = run(gone, missing);
        eq(PhotoJob.DONE, o.job.state, "missing file re-uploaded and row added");
        eq(Arrays.asList("R2:Pilar", "R2check", "R5", "S1", "R2:Pilar"), missing.calls, "S1 again, R2 again");

        // Sender refused by the cloud: cleaned again, then sent empty.
        c = new FakeCloud();
        c.badSenderAnswers = 1;
        PhotoJob odd = PhotoJob.albumAdd(ELDER, path("album", U1), "Pilar", NOW);
        o = run(odd, c);
        eq(PhotoJob.DONE, o.job.state, "23514 → retried");
        eq("", o.job.sender, "sent with no name");

        // Remove: R3 then the file.
        c = new FakeCloud();
        c.rows.add(U1);
        c.albumRows = 1;
        o = run(PhotoJob.albumRemove(ELDER, path("album", U1), NOW), c);
        eq(PhotoJob.DONE, o.job.state, "remove done");
        eq(PhotoJob.OP_DELETE, o.spawned.get(0).op, "then S3");
        check(o.albumChanged, "album changed");
    }

    // ---- Sweep -------------------------------------------------------------------------------
    private static PhotoRules.Read<PhotoRules.Listed> listed(PhotoRules.Listed... items) {
        return new PhotoRules.Read<>(true, Arrays.asList(items));
    }

    private static PhotoRules.Read<String> refs(String... values) {
        return new PhotoRules.Read<>(true, Arrays.asList(values));
    }

    private static void sweep() {
        String a = "11111111-1111-4111-8111-111111111111", b = "22222222-2222-4222-8222-222222222222";
        String c = "33333333-3333-4333-8333-333333333333", d = "44444444-4444-4444-8444-444444444444";
        String e = "55555555-5555-4555-8555-555555555555";
        long old = NOW - 25 * PhotoRules.HOUR_MS, young = NOW - 23 * PhotoRules.HOUR_MS;
        List<PhotoRules.Read<PhotoRules.Listed>> lists = Arrays.asList(
                listed(new PhotoRules.Listed(a + ".jpg", "x", old), new PhotoRules.Listed(b + ".jpg", "x", old),
                        new PhotoRules.Listed(c + ".jpg", "x", young), new PhotoRules.Listed("sub", null, 0),
                        new PhotoRules.Listed("notes.txt", "x", old)),
                listed(new PhotoRules.Listed(d + ".jpg", "x", old)),
                listed(new PhotoRules.Listed(e + ".jpg", "x", old), new PhotoRules.Listed(a + ".jpg", "x", old)));
        Set<String> pending = new HashSet<>(Collections.singletonList(path("contacts", b)));
        List<String> plan = PhotoRules.sweepPlan(ELDER, lists, refs("", "https://x/y.jpg"),
                refs(path("reminders", d)), refs(e), pending, NOW);
        eq(Arrays.asList(path("contacts", a), path("album", a)), plan, "only old, unreferenced, not pending files");
        check(!plan.contains(path("contacts", c)), "an unreferenced file younger than 24 h (server clock) is kept");
        check(!plan.contains(path("reminders", d)), "a reference from any reminder row is kept");
        check(!PhotoRules.sweepReferenceQueries(ELDER).get(1).contains("active"), "reminder references read every row (no active filter)");
        check(PhotoRules.sweepReferenceQueries(ELDER).get(1).contains("pillbox_photo_url"), "reminder refs read the box column");

        PhotoRules.Read<String> failed = new PhotoRules.Read<>(false, null);
        PhotoRules.Read<PhotoRules.Listed> failedList = new PhotoRules.Read<>(false, null);
        check(PhotoRules.sweepPlan(ELDER, lists, failed, refs(), refs(), pending, NOW).isEmpty(), "abort: contacts refs failed");
        check(PhotoRules.sweepPlan(ELDER, lists, refs(), failed, refs(), pending, NOW).isEmpty(), "abort: reminders refs failed");
        check(PhotoRules.sweepPlan(ELDER, lists, refs(), refs(), failed, pending, NOW).isEmpty(), "abort: album rows failed");
        for (int k = 0; k < 3; k++) {
            List<PhotoRules.Read<PhotoRules.Listed>> broken = new ArrayList<>(lists);
            broken.set(k, failedList);
            check(PhotoRules.sweepPlan(ELDER, broken, refs(), refs(), refs(), pending, NOW).isEmpty(), "abort: listing " + k + " failed");
        }
        check(PhotoRules.sweepPlan(ELDER, lists, refs(), refs(), refs(), pending, 0).isEmpty(), "abort: no server time");
    }

    // ---- Merge -------------------------------------------------------------------------------
    private static void merge() {
        String p1 = path("contacts", U1), p2 = path("contacts", U2);
        eq(PhotoRules.Merge.KEEP, PhotoRules.merge(p2, p1, true, null, 0, NOW), "a pending local change wins");
        eq(PhotoRules.Merge.KEEP, PhotoRules.merge(p1, p1, false, null, 0, NOW), "same value");
        eq(PhotoRules.Merge.CLEAR_LOCAL, PhotoRules.merge("", p1, false, null, 0, NOW), "removed on another device");
        eq(PhotoRules.Merge.KEEP, PhotoRules.merge("", "", false, null, 0, NOW), "legacy photo only here stays");
        eq(PhotoRules.Merge.ADOPT, PhotoRules.merge(p2, p1, false, null, 0, NOW), "another device's photo");
        eq(PhotoRules.Merge.ADOPT, PhotoRules.merge(p2, "", false, null, 0, NOW), "a photo for a row without one");
        eq(PhotoRules.Merge.KEEP, PhotoRules.merge(p1, p2, false, p2, NOW + 1000, NOW), "stale refresh right after the link");
        eq(PhotoRules.Merge.KEEP, PhotoRules.merge("", p2, false, p2, NOW + 1000, NOW), "stale empty value right after the link");
        eq(PhotoRules.Merge.ADOPT, PhotoRules.merge(p1, p2, false, p2, NOW - 1, NOW), "after the hold, the cloud wins");
    }

    // ---- Image rules -------------------------------------------------------------------------
    private static void images() {
        int[] black = new int[48 * 48];
        Arrays.fill(black, 0xFF000000);
        check(PhotoRules.looksBlank(black), "black is blank");
        int[] grey = new int[48 * 48];
        Arrays.fill(grey, 0xFF808080);
        check(PhotoRules.looksBlank(grey), "one colour is blank");
        int[] grad = new int[48 * 48];
        for (int i = 0; i < grad.length; i++) {
            int v = (i * 255) / grad.length;
            grad[i] = 0xFF000000 | (v << 16) | (v << 8) | v;
        }
        check(!PhotoRules.looksBlank(grad), "a gradient is a photo");
        check(PhotoRules.boundsOk(4096, 3906), "4096 x 3906 ok");
        check(!PhotoRules.boundsOk(4097, 10), "over MAX_SIDE");
        check(!PhotoRules.boundsOk(4096, 4096), "over MAX_PIXELS");
        check(!PhotoRules.boundsOk(0, 10), "zero size");
        check(PhotoRules.isJpegMagic(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF}), "JPEG magic");
        check(!PhotoRules.isJpegMagic(new byte[]{(byte) 0x89, 'P', 'N'}), "PNG is not JPEG");
        eq(4, PhotoRules.sampleSize(6000, 4000, 1440), "sample size");
        eq(1, PhotoRules.sampleSize(800, 600, 1600), "no sampling for small");
        eq(3, PhotoRules.ALBUM_QUALITIES.length, "quality ladder q82, q72, q62");
        check(PhotoRules.ALBUM_QUALITIES[0] == 82 && PhotoRules.ALBUM_QUALITIES[2] == PhotoRules.LOW_QUALITY, "ladder values");
    }

    // ---- HTTP transport ----------------------------------------------------------------------
    private static void http() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        Map<String, Map<String, String>> seen = new ConcurrentHashMap<>();
        AtomicInteger followed = new AtomicInteger();
        int max = PhotoRules.MAX_FILE_BYTES;
        server.createContext("/gzip", x -> {
            x.getResponseHeaders().add("Content-Encoding", "gzip");
            byte[] body = new byte[100];
            x.sendResponseHeaders(200, body.length);
            try (OutputStream os = x.getResponseBody()) { os.write(body); }
        });
        server.createContext("/big", x -> {
            x.sendResponseHeaders(200, 0); // chunked: no Content-Length to trust
            try (OutputStream os = x.getResponseBody()) {
                byte[] chunk = new byte[64 * 1024];
                for (int sent = 0; sent < max + 70_000; sent += chunk.length) os.write(chunk);
            } catch (java.io.IOException ignored) {
                // the client hung up after the cap
            }
        });
        server.createContext("/exact", x -> {
            byte[] body = new byte[max];
            body[0] = (byte) 0xFF;
            x.sendResponseHeaders(200, body.length);
            try (OutputStream os = x.getResponseBody()) { os.write(body); }
        });
        server.createContext("/rls", x -> {
            x.getRequestBody().readAllBytes();
            byte[] body = "{\"code\":\"42501\",\"message\":\"new row violates row-level security policy\"}".getBytes("UTF-8");
            x.sendResponseHeaders(401, body.length);
            try (OutputStream os = x.getResponseBody()) { os.write(body); }
        });
        server.createContext("/redirect", x -> {
            x.getResponseHeaders().add("Location", "/target");
            x.sendResponseHeaders(302, -1);
            x.close();
        });
        server.createContext("/target", x -> {
            followed.incrementAndGet();
            x.sendResponseHeaders(200, -1);
            x.close();
        });
        server.createContext("/upload", x -> {
            Map<String, String> h = new java.util.HashMap<>();
            for (String k : new String[]{"apikey", "Authorization", "Accept-Encoding", "Content-Type", "x-upsert"}) {
                String v = x.getRequestHeaders().getFirst(k);
                if (v != null) h.put(k, v);
            }
            h.put("query", String.valueOf(x.getRequestURI().getRawQuery()));
            h.put("method", x.getRequestMethod());
            seen.put(x.getRequestURI().getPath(), h);
            byte[] body = "{\"Key\":\"k\"}".getBytes("UTF-8");
            x.sendResponseHeaders(200, body.length);
            try (OutputStream os = x.getResponseBody()) { os.write(body); }
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        try {
            PhotoHttp.Response r = PhotoHttp.request(base + "/gzip", "k", "GET", null, null, max);
            check(r.encoded && r.body.length == 0, "a gzip answer is refused unread");
            r = PhotoHttp.request(base + "/big", "k", "GET", null, null, max);
            check(r.overCap && r.body.length == max + 1, "reading stops at MAX_FILE_BYTES + 1");
            r = PhotoHttp.request(base + "/exact", "k", "GET", null, null, max);
            check(!r.overCap && r.body.length == max, "exactly MAX_FILE_BYTES is accepted");
            r = PhotoHttp.request(base + "/rls", "eyJtest", "POST", null, "{}".getBytes("UTF-8"), 1024);
            eq(401, r.status, "401 to a POST");
            check(r.text().contains("42501"), "the body of a 401 to a POST is read (RLS is not a bad key)");
            r = PhotoHttp.request(base + "/redirect", "k", "GET", null, null, max);
            eq(302, r.status, "a redirect is not followed");
            eq(0, followed.get(), "the redirect target was never fetched");

            r = PhotoHttp.request(base + "/upload/a", "eyJtest", "POST", PhotoHttp.uploadHeaders(), new byte[]{1, 2}, 1024);
            Map<String, String> h = seen.get("/upload/a");
            eq(200, r.status, "upload answered");
            eq("eyJtest", h.get("apikey"), "apikey sent");
            eq("Bearer eyJtest", h.get("Authorization"), "Bearer for an eyJ key");
            eq("identity", h.get("Accept-Encoding"), "Accept-Encoding identity");
            eq("image/jpeg", h.get("Content-Type"), "JPEG content type");
            eq("false", h.get("x-upsert"), "x-upsert false");
            eq("null", h.get("query"), "no key in the URL");
            check(r.serverDate > 0 && Math.abs(r.serverDate - System.currentTimeMillis()) < PhotoRules.HOUR_MS,
                    "server Date header read (the local server sends its own)");

            PhotoHttp.request(base + "/upload/b", "sb_publishable_test", "POST", PhotoHttp.uploadHeaders(), new byte[]{1}, 1024);
            h = seen.get("/upload/b");
            eq("sb_publishable_test", h.get("apikey"), "publishable key as apikey");
            check(!h.containsKey("Authorization"), "no Bearer for a publishable key");

            r = PhotoHttp.request("http://127.0.0.1:1/nothing", "k", "GET", null, null, max);
            eq(0, r.status, "no answer → status 0 (OFFLINE)");
            r = PhotoHttp.request("file:///etc/hosts", "k", "GET", null, null, max);
            eq(0, r.status, "only http(s)");
        } finally {
            server.stop(0);
        }
    }
}
