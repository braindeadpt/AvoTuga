package pt.avotuga.familia;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Pure rules of family photo sync: names, limits, object paths, the sender name, how cloud answers
 * are classified, backoff, the sweep plan and the cross-device merge. No android.* and no org.json,
 * so tools/photo_rules_selftest.sh runs it on a plain JVM. The numbers are the shared contract of
 * all three apps (family Android, family iOS, her phone); change them only there.
 */
final class PhotoRules {
    private PhotoRules() {}

    // ---- Contract constants ------------------------------------------------------------------
    static final String BUCKET = "family-photos";
    static final String KIND_CONTACTS = "contacts";
    static final String KIND_REMINDERS = "reminders";
    static final String KIND_ALBUM = "album";
    static final List<String> KINDS = Collections.unmodifiableList(
            java.util.Arrays.asList(KIND_CONTACTS, KIND_REMINDERS, KIND_ALBUM));

    static final int MAX_FILE_BYTES = 1_048_576;
    static final int ALBUM_TARGET_BYTES = 921_600;
    static final int FACE_PX = 512;
    static final int FACE_QUALITY = 85;
    static final int BOX_MAX_PX = 1024;
    static final int BOX_QUALITY = 85;
    static final int ALBUM_MAX_PX = 1600;
    /** ALBUM_UPLOAD: try each quality until the file is at most ALBUM_TARGET_BYTES. */
    static final int[] ALBUM_QUALITIES = {82, 72, 62};
    /** A TOO_BIG answer re-encodes once at this quality. */
    static final int LOW_QUALITY = 62;
    static final int MAX_SIDE = 4096;
    static final long MAX_PIXELS = 16_000_000L;
    static final int THUMB_PX = 256;
    static final int CAP_ALBUM_ROWS = 60;
    static final int SENDER_MAX = 10;
    static final int PICK_MAX = 10;

    static final int BLANK_SAMPLE_PX = 48;
    static final double BLANK_MEAN_MAX = 12;
    static final double BLANK_SD_MAX = 6;

    static final long SECOND_MS = 1_000L;
    static final long MINUTE_MS = 60 * SECOND_MS;
    static final long HOUR_MS = 60 * MINUTE_MS;
    static final long DAY_MS = 24 * HOUR_MS;
    /** OUTBOX_BACKOFF: 15 s, 1 min, 5 min, 30 min, then every 30 min. */
    static final long[] OUTBOX_BACKOFF_MS = {15 * SECOND_MS, MINUTE_MS, 5 * MINUTE_MS, 30 * MINUTE_MS};
    /** After this long since the job was made (or retried by hand) a job is FAILED. */
    static final long OUTBOX_GIVE_UP_MS = 14 * DAY_MS;
    /** NOT_READY (the cloud has no photo storage yet) is retried hourly. */
    static final long NOT_READY_RETRY_MS = HOUR_MS;
    static final long SWEEP_EVERY_MS = DAY_MS;
    static final long SWEEP_GRACE_MS = DAY_MS;
    static final long REUPLOAD_BEFORE_LINK_MS = 12 * HOUR_MS;
    /** A cloud value that differs from what this device just linked is ignored this long (stale refresh). */
    static final long LINK_HOLD_MS = 5 * MINUTE_MS;

    // ---- Object paths ------------------------------------------------------------------------
    private static final Pattern ELDER_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final Pattern UUID_RE = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    /** The same regex as the database, the phone and the iPhone app (matched against the whole value). */
    private static final Pattern PATH = Pattern.compile(
            "[A-Za-z0-9_-]{1,64}/(contacts|reminders|album)/"
                    + "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.jpg");

    /** A new lowercase uuid v4 for a new photo (every retry of that photo reuses it). */
    static String newUuid() {
        return UUID.randomUUID().toString().toLowerCase(Locale.ROOT);
    }

    static boolean isValidElderId(String elderId) {
        return elderId != null && ELDER_ID.matcher(elderId).matches();
    }

    static boolean isValidUuid(String uuid) {
        return uuid != null && UUID_RE.matcher(uuid).matches();
    }

    /** "<elder>/<kind>/<uuid>.jpg", or "" when a part is not valid. */
    static String objectPath(String elderId, String kind, String uuid) {
        String p = elderId + "/" + kind + "/" + uuid + ".jpg";
        return isValidPath(elderId, kind, p) ? p : "";
    }

    /** Valid shape, first segment equals elderId and second segment equals kind. */
    static boolean isValidPath(String elderId, String kind, String path) {
        if (path == null || elderId == null || kind == null || !PATH.matcher(path).matches()) return false;
        String[] parts = path.split("/", -1);
        return parts.length == 3 && parts[0].equals(elderId) && parts[1].equals(kind);
    }

    /** The uuid of a valid path, or "". */
    static String uuidOf(String path) {
        if (path == null || !PATH.matcher(path).matches()) return "";
        String name = path.substring(path.lastIndexOf('/') + 1);
        return name.substring(0, name.length() - ".jpg".length());
    }

    /** The trimmed cloud value of a photo column as a path for (elderId, kind); "" for null or invalid. */
    static String cloudPath(String elderId, String kind, String raw) {
        String v = raw == null ? "" : raw.trim();
        return isValidPath(elderId, kind, v) ? v : "";
    }

    // ---- Sender name -------------------------------------------------------------------------
    /**
     * Code points the database refuses in elder_photos.sender_name although some of them are
     * letters or marks by category (Hangul fillers, the combining grapheme joiner, Khmer vowels
     * inherent, the Mongolian vowel separator, the braille blank, interlinear annotations, tags).
     */
    private static boolean refusedByCloud(int cp) {
        return cp == 0x00AD || cp == 0x034F || cp == 0x061C || cp == 0x115F || cp == 0x1160
                || cp == 0x17B4 || cp == 0x17B5 || cp == 0x180E || (cp >= 0x200B && cp <= 0x200F)
                || cp == 0x2028 || cp == 0x2029 || (cp >= 0x202A && cp <= 0x202E)
                || (cp >= 0x2060 && cp <= 0x206F) || cp == 0x2800 || cp == 0x3164 || cp == 0xFEFF
                || cp == 0xFFA0 || (cp >= 0xFFF9 && cp <= 0xFFFB) || (cp >= 0xE0000 && cp <= 0xE007F);
    }

    private static boolean allowedSenderChar(int cp) {
        if (cp == ' ' || cp == '.' || cp == '\'' || cp == '-') return true;
        if (refusedByCloud(cp)) return false;
        switch (Character.getType(cp)) {
            case Character.UPPERCASE_LETTER:
            case Character.LOWERCASE_LETTER:
            case Character.TITLECASE_LETTER:
            case Character.MODIFIER_LETTER:
            case Character.OTHER_LETTER:
            case Character.NON_SPACING_MARK:
            case Character.ENCLOSING_MARK:
            case Character.COMBINING_SPACING_MARK:
                return true;
            default:
                return false;
        }
    }

    /**
     * What the signature field keeps while typing: NFC, only letters, marks, space, '.', ''' and
     * '-', at most SENDER_MAX code points. Spaces are kept as typed (cleanSender trims on use).
     */
    static String filterSenderInput(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFC);
        StringBuilder out = new StringBuilder();
        int count = 0;
        for (int i = 0; i < n.length() && count < SENDER_MAX; ) {
            int cp = n.codePointAt(i);
            i += Character.charCount(cp);
            if (!allowedSenderChar(cp)) continue;
            out.appendCodePoint(cp);
            count++;
        }
        return out.toString();
    }

    /** The sender name as sent and shown: NFC, allowed characters only, spaces collapsed, at most SENDER_MAX. */
    static String cleanSender(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFC);
        StringBuilder kept = new StringBuilder();
        for (int i = 0; i < n.length(); ) {
            int cp = n.codePointAt(i);
            i += Character.charCount(cp);
            if (allowedSenderChar(cp)) kept.appendCodePoint(cp);
        }
        String collapsed = kept.toString().replaceAll(" {2,}", " ").trim();
        if (collapsed.codePointCount(0, collapsed.length()) > SENDER_MAX) {
            collapsed = collapsed.substring(0, collapsed.offsetByCodePoints(0, SENDER_MAX)).trim();
        }
        return collapsed;
    }

    // ---- Image checks ------------------------------------------------------------------------
    /** Decode bounds of every downloaded image (MAX_SIDE / MAX_PIXELS). */
    static boolean boundsOk(int width, int height) {
        return width > 0 && height > 0 && width <= MAX_SIDE && height <= MAX_SIDE
                && (long) width * height <= MAX_PIXELS;
    }

    static boolean isJpegMagic(byte[] b) {
        return b != null && b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF;
    }

    /** BLANK: mean luminance under 12/255 or standard deviation under 6 on the 48 px sample (ARGB pixels). */
    static boolean looksBlank(int[] argb) {
        if (argb == null || argb.length == 0) return true;
        double sum = 0;
        double sumSq = 0;
        for (int p : argb) {
            double y = 0.299 * ((p >> 16) & 0xFF) + 0.587 * ((p >> 8) & 0xFF) + 0.114 * (p & 0xFF);
            sum += y;
            sumSq += y * y;
        }
        double mean = sum / argb.length;
        double sd = Math.sqrt(Math.max(0, sumSq / argb.length - mean * mean));
        return mean < BLANK_MEAN_MAX || sd < BLANK_SD_MAX;
    }

    /** inSampleSize so the decoded long edge is at least targetPx (a power of two). */
    static int sampleSize(int width, int height, int targetPx) {
        int sample = 1;
        int longest = Math.max(width, height);
        while (longest / (sample * 2) >= targetPx) sample *= 2;
        return sample;
    }

    // ---- Answer categories -------------------------------------------------------------------
    enum Cat {
        OK, ALREADY_THERE, REFUSED, BAD_KEY, NOT_READY, NOT_FOUND, TOO_BIG, BAD_TYPE, OFFLINE,
        /** R1 touched no row: the row's own save has not landed yet. */
        ROW_MISSING,
        /** R1 refused by the path check (23514): a bug. */
        BAD_PATH,
        /** R2 refused by row level security or a grant (42501): run the R2-check. */
        RLS_DENIED,
        /** R2 refused by the sender check (23514). */
        BAD_SENDER,
        /** The album already holds CAP_ALBUM_ROWS rows. */
        FULL
    }

    /** Parsed error body of a Storage answer (null fields when absent). */
    static final class StorageError {
        final boolean json;
        final String code;
        final String message;

        StorageError(boolean json, String code, String message) {
            this.json = json;
            this.code = code;
            this.message = message;
        }
    }

    /**
     * Storage S1-S4 by `code` only (never by statusCode). status 0 = no answer (network). err may be
     * null for a 2xx answer.
     */
    static Cat classifyStorage(int status, StorageError err) {
        if (status == 0) return Cat.OFFLINE;
        if (status >= 200 && status < 300) return Cat.OK;
        if (status == 401) return Cat.BAD_KEY;
        if (status >= 500) return Cat.OFFLINE;
        if (err == null || !err.json || err.code == null) return Cat.OFFLINE;
        String msg = err.message == null ? "" : err.message;
        switch (err.code) {
            case "KeyAlreadyExists": return Cat.ALREADY_THERE;
            case "AccessDenied":
                return msg.startsWith("new row violates row-level security") || msg.equals("Access denied")
                        ? Cat.REFUSED : Cat.BAD_KEY;
            case "NoSuchBucket": return Cat.NOT_READY;
            case "NoSuchKey": return Cat.NOT_FOUND;
            case "EntityTooLarge": return Cat.TOO_BIG;
            case "InvalidMimeType": return Cat.BAD_TYPE;
            default: return Cat.OFFLINE;
        }
    }

    /**
     * PostgREST answers (R1-R6) by their `code`. checkCat is what a 23514 means for this call
     * (BAD_PATH for R1, BAD_SENDER for R2). A 2xx is OK; the caller decides ROW_MISSING on [].
     */
    static Cat classifyRest(int status, String code, Cat checkCat) {
        if (status == 0) return Cat.OFFLINE;
        if (status >= 200 && status < 300) return Cat.OK;
        String c = code == null ? "" : code;
        if (c.equals("PGRST301") || c.equals("PGRST303")) return Cat.BAD_KEY;
        if (c.equals("42501")) return Cat.RLS_DENIED;
        if (c.equals("PGRST205") || c.equals("42P01")) return Cat.NOT_READY;
        if (c.equals("23514")) return checkCat;
        if (status == 401) return Cat.BAD_KEY;
        return Cat.OFFLINE;
    }

    /**
     * The «album full» line: only from the album list (R4 rows shown), never from a FULL job. A FULL
     * job stays until it is retried or removed, while photos can be removed meanwhile.
     */
    static boolean albumFull(int shownRows) {
        return shownRows >= CAP_ALBUM_ROWS;
    }

    /**
     * «Fotos enviadas a su móvil.» for one grandparent: a photo of hers landed since the last time
     * it was said (owed), and none of hers is still being prepared or waiting in the outbox. A
     * photo that lands while others of the same pick are still being prepared only owes it.
     */
    static boolean announceAlbumSent(boolean owed, int preparing, int pendingAdds) {
        return owed && preparing <= 0 && pendingAdds <= 0;
    }

    /** Spanish reason after «No se pudo enviar la foto: …». */
    static String reason(String category) {
        if (category == null) return "no hay conexión";
        switch (category) {
            case "NOT_READY": return "la nube todavía no está preparada para fotos";
            case "REFUSED":
            case "FULL": return "su espacio de fotos está lleno";
            case "TOO_BIG": return "la foto es demasiado grande";
            case "BAD_KEY": return "la clave de la nube no es válida";
            default: return "no hay conexión";
        }
    }

    // ---- Timing ------------------------------------------------------------------------------
    /** Wait before the next try after `attempts` failed tries (1 = the first failure). */
    static long backoffMs(int attempts) {
        int i = Math.max(1, attempts) - 1;
        return OUTBOX_BACKOFF_MS[Math.min(i, OUTBOX_BACKOFF_MS.length - 1)];
    }

    /** True when the upload must be redone before linking (no known upload time, or older than 12 h). */
    static boolean needsReupload(long uploadedAtMs, long serverNowMs) {
        return uploadedAtMs <= 0 || serverNowMs - uploadedAtMs > REUPLOAD_BEFORE_LINK_MS;
    }

    static boolean sweepDue(long lastSweepMs, long nowMs) {
        return lastSweepMs <= 0 || nowMs - lastSweepMs >= SWEEP_EVERY_MS || nowMs < lastSweepMs;
    }

    // ---- Sweep -------------------------------------------------------------------------------
    /** One entry of an S4 listing: name relative to the folder, id (null for a folder), created_at. */
    static final class Listed {
        final String name;
        final String id;
        final long createdAtMs;

        Listed(String name, String id, long createdAtMs) {
            this.name = name;
            this.id = id;
            this.createdAtMs = createdAtMs;
        }
    }

    /** A cloud read for the sweep: ok false when it failed or was not a JSON array. */
    static final class Read<T> {
        final boolean ok;
        final List<T> items;

        Read(boolean ok, List<T> items) {
            this.ok = ok;
            this.items = items == null ? Collections.<T>emptyList() : items;
        }
    }

    /** R6, in this order: contacts, reminders (every row, also inactive ones), album rows. */
    static List<String> sweepReferenceQueries(String elderEncoded) {
        List<String> q = new ArrayList<>();
        q.add("elder_contacts?elder_id=eq." + elderEncoded + "&select=id,photo_url");
        q.add("elder_reminders?elder_id=eq." + elderEncoded + "&select=id,pillbox_photo_url");
        q.add("elder_photos?elder_id=eq." + elderEncoded + "&select=id");
        return q;
    }

    /**
     * The sweep plan of one elder. listings: S4 of contacts, reminders and album (in KINDS order);
     * refs: the photo column values of R6 contacts and reminders, and the album row ids. Returns
     * the full paths to delete: listed, valid for that elder and kind, unreferenced, not used by
     * any outbox job, and older than SWEEP_GRACE by the server clock. Any failed read → nothing.
     */
    static List<String> sweepPlan(String elderId, List<Read<Listed>> listings, Read<String> contactRefs,
                                  Read<String> reminderRefs, Read<String> albumIds,
                                  Set<String> pendingPaths, long serverNowMs) {
        List<String> out = new ArrayList<>();
        if (listings == null || listings.size() != KINDS.size()) return out;
        for (Read<Listed> r : listings) if (r == null || !r.ok) return out;
        if (contactRefs == null || !contactRefs.ok || reminderRefs == null || !reminderRefs.ok
                || albumIds == null || !albumIds.ok || serverNowMs <= 0) return out;
        java.util.HashSet<String> referenced = new java.util.HashSet<>();
        for (String v : contactRefs.items) referenced.add(v == null ? "" : v.trim());
        for (String v : reminderRefs.items) referenced.add(v == null ? "" : v.trim());
        for (String id : albumIds.items) {
            if (id != null) referenced.add(elderId + "/" + KIND_ALBUM + "/" + id.trim().toLowerCase(Locale.ROOT) + ".jpg");
        }
        for (int k = 0; k < KINDS.size(); k++) {
            String kind = KINDS.get(k);
            for (Listed l : listings.get(k).items) {
                if (l == null || l.id == null || l.name == null) continue;
                String path = elderId + "/" + kind + "/" + l.name;
                if (!isValidPath(elderId, kind, path)) continue;
                if (referenced.contains(path) || pendingPaths.contains(path)) continue;
                if (l.createdAtMs <= 0 || serverNowMs - l.createdAtMs <= SWEEP_GRACE_MS) continue;
                out.add(path);
            }
        }
        return out;
    }

    // ---- Cross-device merge (§2.6, family side) ----------------------------------------------
    enum Merge { KEEP, CLEAR_LOCAL, ADOPT }

    /**
     * What to do with a face or box value read from the cloud. cloud is already passed through
     * cloudPath. heldPath/heldUntil: the value this device linked or cleared last and until when a
     * different cloud value counts as a stale refresh (heldPath null = no hold).
     */
    static Merge merge(String cloud, String localObject, boolean jobPending, String heldPath,
                       long heldUntilMs, long nowMs) {
        String c = cloud == null ? "" : cloud;
        String local = localObject == null ? "" : localObject;
        if (jobPending) return Merge.KEEP;
        if (heldPath != null && nowMs < heldUntilMs && !heldPath.equals(c)) return Merge.KEEP;
        if (c.equals(local)) return Merge.KEEP;
        if (c.isEmpty()) return local.isEmpty() ? Merge.KEEP : Merge.CLEAR_LOCAL;
        return Merge.ADOPT;
    }

    /** All paths and old paths of the given values, for "is this path still used by a job". */
    static Set<String> nonEmpty(Collection<String> values) {
        java.util.HashSet<String> s = new java.util.HashSet<>();
        for (String v : values) if (v != null && !v.isEmpty()) s.add(v);
        return s;
    }
}
