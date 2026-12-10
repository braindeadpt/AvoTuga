package pt.avotuga.os;

import java.net.URI;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pure rules of family photo sync on her phone: object paths, local file names, the sender name,
 * content bounds, answer categories, backoff, the metered budget and which local files may be
 * removed. No Android and no org.json, so a plain JVM self-test runs every rule
 * (tools/FamilyPhotoRulesSelfTest.java). The cloud is treated as hostile: every value from it is
 * checked here before it becomes a path, a file name or a caption.
 */
final class FamilyPhotoRules {
    private FamilyPhotoRules() {}

    // --- constants (shared contract; the names match the family apps) --------------------------

    static final String BUCKET = "family-photos";
    static final String KIND_CONTACTS = "contacts";
    static final String KIND_REMINDERS = "reminders";
    static final String KIND_ALBUM = "album";

    static final int MAX_FILE_BYTES = 1_048_576;
    static final int MAX_SIDE = 4096;
    static final long MAX_PIXELS = 16_000_000L;
    static final int SENDER_MAX = 10;
    static final int CAP_ALBUM_ROWS = 60;

    /** FACE_LOCAL: centre-cropped square. */
    static final int FACE_LOCAL_PX = 320;
    static final int FACE_LOCAL_QUALITY = 85;
    /** BOX_LOCAL: long edge at most this. */
    static final int BOX_LOCAL_PX = 1024;
    static final int BOX_LOCAL_QUALITY = 85;
    /** ALBUM_LOCAL: long edge at most this. */
    static final int ALBUM_LOCAL_PX = 1600;
    static final int ALBUM_LOCAL_QUALITY = 82;

    static final long MINUTE_MS = 60_000L;
    static final long HOUR_MS = 60 * MINUTE_MS;
    static final long PHONE_ALBUM_POLL_MS = 3 * MINUTE_MS;
    static final long PHONE_ALBUM_FULL_MS = 6 * HOUR_MS;
    /**
     * An album check counts as due this much before its mark: the idle sync also comes every
     * 3 min, and a run landing a few ms early must not push the check to 6 min.
     */
    static final long PHONE_ALBUM_POLL_SLACK_MS = 15_000L;
    /** No elder_photos table on this cloud yet: look again after this long. */
    static final long PHONE_NOT_READY_MS = HOUR_MS;
    static final int PHONE_DOWNLOADS_PER_RUN = 12;
    static final long[] PHONE_BACKOFF_NET = {MINUTE_MS, 5 * MINUTE_MS, 30 * MINUTE_MS, 6 * HOUR_MS};
    static final long[] PHONE_BACKOFF_MISSING = {30 * MINUTE_MS, 6 * HOUR_MS};
    static final long PHONE_METERED_BUDGET = 31_457_280L;
    static final long PHONE_GC_AGE_MS = HOUR_MS;

    static final int CONNECT_TIMEOUT_MS = 8_000;
    static final int READ_TIMEOUT_MS = 20_000;
    /** A whole download, however slowly the bytes drip in, ends after this. */
    static final long DOWNLOAD_DEADLINE_MS = 60_000L;
    /** Most bytes read from any REST answer or error body. */
    static final int MAX_TEXT_BYTES = 256 * 1024;
    /** Most entries kept in the rejected list and in the backoff map. */
    static final int MAX_STATE_ENTRIES = 400;

    static final String ALBUM_PREFIX = "familia_";
    static final String JPG = ".jpg";
    static final String PART = ".part";

    private static final String UUID_RE = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final Pattern PATH = Pattern.compile(
            "^[A-Za-z0-9_-]{1,64}/(contacts|reminders|album)/" + UUID_RE + "\\.jpg$");
    private static final Pattern UUID = Pattern.compile("^" + UUID_RE + "$");
    private static final Pattern ELDER_ID = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    private static final Pattern ALBUM_NAME = Pattern.compile("^familia_(" + UUID_RE + ")\\.jpg$");
    private static final Pattern ROW_FILE = Pattern.compile("^[A-Za-z0-9_-]{1,64}_(" + UUID_RE + ")\\.jpg$");
    private static final int SAFE_ROW_ID_MAX = 64;

    // --- paths and names --------------------------------------------------------------------------

    /** Elder ids that can appear in an object path (the only ones photos work for). */
    static boolean validElderId(String elderId) {
        return elderId != null && ELDER_ID.matcher(elderId).matches();
    }

    static boolean isUuid(String s) {
        return s != null && UUID.matcher(s).matches();
    }

    /** The object path of a row: the shared regex, in her own folder and of the expected kind. */
    static boolean validPath(String ownElderId, String kind, String value) {
        if (value == null || !validElderId(ownElderId) || !PATH.matcher(value).matches()) return false;
        int first = value.indexOf('/');
        int second = value.indexOf('/', first + 1);
        return value.substring(0, first).equals(ownElderId) && value.substring(first + 1, second).equals(kind);
    }

    /** The file uuid of a valid path, or "". */
    static String uuidOf(String path) {
        if (path == null || !PATH.matcher(path).matches()) return "";
        return path.substring(path.lastIndexOf('/') + 1, path.length() - JPG.length());
    }

    static String objectPath(String elderId, String kind, String uuid) {
        return elderId + "/" + kind + "/" + uuid + JPG;
    }

    /** A row id as a file-name part: [^A-Za-z0-9-] becomes "_", at most 64 characters; "" if empty. */
    static String safeRowId(String rowId) {
        if (rowId == null || rowId.isEmpty()) return "";
        String s = rowId.replaceAll("[^A-Za-z0-9-]", "_");
        return s.length() > SAFE_ROW_ID_MAX ? s.substring(0, SAFE_ROW_ID_MAX) : s;
    }

    static String faceFileName(String rowId, String uuid) {
        return rowFileName(rowId, uuid);
    }

    static String boxFileName(String rowId, String uuid) {
        return rowFileName(rowId, uuid);
    }

    private static String rowFileName(String rowId, String uuid) {
        String safe = safeRowId(rowId);
        if (safe.isEmpty() || !isUuid(uuid)) return "";
        return safe + "_" + uuid + JPG;
    }

    /** True for a face or box file this sync wrote: <safeRowId>_<uuid>.jpg. */
    static boolean isRowFileName(String name) {
        return name != null && ROW_FILE.matcher(name).matches();
    }

    /** True when name is exactly <safeRowId of rowId>_<uuid>.jpg (not a longer row id sharing the prefix). */
    static boolean isFileOfRow(String name, String rowId) {
        String safe = safeRowId(rowId);
        if (safe.isEmpty() || name == null || !name.startsWith(safe + "_")) return false;
        String rest = name.substring(safe.length() + 1);
        return rest.endsWith(JPG) && isUuid(rest.substring(0, rest.length() - JPG.length()));
    }

    /** The newest file of this row among names (by mtime), so a face never blinks to initials; "" if none. */
    static String newestFileOfRow(Collection<String> names, String rowId, Map<String, Long> mtimes) {
        String best = "";
        long bestAt = Long.MIN_VALUE;
        for (String n : names) {
            if (!isFileOfRow(n, rowId)) continue;
            Long at = mtimes.get(n);
            long t = at == null ? 0L : at;
            if (best.isEmpty() || t > bestAt) {
                best = n;
                bestAt = t;
            }
        }
        return best;
    }

    /**
     * A face or box file of any row that holds this uuid's photo (<safeRowId>_<uuid>.jpg, never a
     * .part), so a second row with the same photo copies it instead of downloading it again; ""
     * if none. The smallest matching name wins, so the choice does not depend on listing order.
     */
    static String rowFileWithUuid(Collection<String> names, String uuid) {
        if (!isUuid(uuid)) return "";
        String suffix = "_" + uuid + JPG;
        String best = "";
        for (String n : names) {
            if (!isRowFileName(n) || !n.endsWith(suffix)) continue;
            if (best.isEmpty() || n.compareTo(best) < 0) best = n;
        }
        return best;
    }

    static String albumFileName(String uuid) {
        return isUuid(uuid) ? ALBUM_PREFIX + uuid + JPG : "";
    }

    /** True only for album files this sync wrote: familia_<lowercase uuid>.jpg. */
    static boolean isSyncedAlbumName(String name) {
        return name != null && ALBUM_NAME.matcher(name).matches();
    }

    /** The uuid of a synced album file name, or "". */
    static String albumUuidOf(String name) {
        if (!isSyncedAlbumName(name)) return "";
        return name.substring(ALBUM_PREFIX.length(), name.length() - JPG.length());
    }

    // --- sender name ------------------------------------------------------------------------------

    /**
     * NFC; keep letters (L*), marks (M*), the plain space, '.', '\'' and '-' only (this drops
     * controls, other spaces, bidi and zero-width characters, emoji and symbols); also drop the
     * invisible letters and marks the
     * database refuses; collapse spaces, trim, cut to SENDER_MAX code points, trim again.
     */
    static String cleanSender(String raw) {
        if (raw == null) return "";
        String s = Normalizer.normalize(raw, Normalizer.Form.NFC);
        StringBuilder kept = new StringBuilder();
        boolean lastSpace = false;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == ' ') {
                if (!lastSpace) kept.append(' ');
                lastSpace = true;
                continue;
            }
            if (!senderCodePointOk(cp)) continue;
            kept.appendCodePoint(cp);
            lastSpace = false;
        }
        String collapsed = kept.toString().trim();
        if (collapsed.codePointCount(0, collapsed.length()) > SENDER_MAX) {
            collapsed = collapsed.substring(0, collapsed.offsetByCodePoints(0, SENDER_MAX));
        }
        return collapsed.trim();
    }

    private static boolean senderCodePointOk(int cp) {
        if (cp == '.' || cp == '\'' || cp == '-') return true;
        if (isInvisible(cp)) return false;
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

    /** Letters and marks that draw nothing (the database's sender check refuses them too). */
    private static boolean isInvisible(int cp) {
        return cp == 0x00AD || cp == 0x034F || cp == 0x061C || cp == 0x115F || cp == 0x1160
                || cp == 0x17B4 || cp == 0x17B5 || cp == 0x180E || cp == 0x2800 || cp == 0x3164
                || cp == 0xFEFF || cp == 0xFFA0
                || (cp >= 0x200B && cp <= 0x200F) || (cp >= 0x2028 && cp <= 0x202E)
                || (cp >= 0x2060 && cp <= 0x206F) || (cp >= 0xFFF9 && cp <= 0xFFFB)
                || (cp >= 0xE0000 && cp <= 0xE007F);
    }

    // --- content checks ---------------------------------------------------------------------------

    /** JPEG start of image: FF D8 FF. */
    static boolean isJpegMagic(byte[] b, int len) {
        return b != null && len >= 3 && b.length >= 3
                && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF;
    }

    /** Decode bounds: both sides 1..MAX_SIDE and at most MAX_PIXELS pixels. */
    static boolean boundsOk(int w, int h) {
        return w > 0 && h > 0 && w <= MAX_SIDE && h <= MAX_SIDE && (long) w * h <= MAX_PIXELS;
    }

    /** A Content-Encoding header that keeps the bytes as stored: none or identity. */
    static boolean contentEncodingOk(String header) {
        if (header == null) return true;
        String v = header.trim();
        return v.isEmpty() || v.equalsIgnoreCase("identity");
    }

    /** A declared Content-Length within the cap (-1 means not declared). */
    static boolean contentLengthOk(long declared) {
        return declared <= MAX_FILE_BYTES;
    }

    /** Local target long edge (or square side for faces) of a kind. */
    static int targetPx(String kind) {
        if (KIND_CONTACTS.equals(kind)) return FACE_LOCAL_PX;
        if (KIND_REMINDERS.equals(kind)) return BOX_LOCAL_PX;
        return ALBUM_LOCAL_PX;
    }

    static int quality(String kind) {
        if (KIND_CONTACTS.equals(kind)) return FACE_LOCAL_QUALITY;
        if (KIND_REMINDERS.equals(kind)) return BOX_LOCAL_QUALITY;
        return ALBUM_LOCAL_QUALITY;
    }

    /**
     * Largest power-of-two sample that keeps the decoded picture at least the target: the short
     * side for a face (it is cropped square), the long side otherwise.
     */
    static int sampleSize(int w, int h, String kind) {
        int target = targetPx(kind);
        int side = KIND_CONTACTS.equals(kind) ? Math.min(w, h) : Math.max(w, h);
        int sample = 1;
        while (side / (sample * 2) >= target) sample *= 2;
        return sample;
    }

    /** Scale factor (at most 1, never enlarges) that brings the long side within the kind's target. */
    static float scaleToFit(int w, int h, String kind) {
        int target = targetPx(kind);
        int side = KIND_CONTACTS.equals(kind) ? Math.min(w, h) : Math.max(w, h);
        return side <= target ? 1f : (float) target / side;
    }

    // --- answers ----------------------------------------------------------------------------------

    static final String OK = "OK";
    static final String NOT_FOUND = "NOT_FOUND";
    static final String NOT_READY = "NOT_READY";
    static final String BAD_KEY = "BAD_KEY";
    static final String OFFLINE = "OFFLINE";
    static final String REJECTED = "REJECTED";

    /**
     * Category of a Storage download (S2) answer, by the JSON code only. 200 is OK; NoSuchKey is
     * NOT_FOUND; NoSuchBucket is NOT_READY; HTTP 401 or any AccessDenied is BAD_KEY (a download is
     * never refused by policy: a hidden file answers NoSuchKey); a redirect, 5xx, another code or a
     * body that is not JSON (code null) is OFFLINE.
     */
    static String storageCategory(int http, String code) {
        if (http == 200) return OK;
        if (http == 401) return BAD_KEY;
        if (http >= 300 && http < 400) return OFFLINE;
        if (http >= 500 || code == null) return OFFLINE;
        switch (code) {
            case "NoSuchKey": return NOT_FOUND;
            case "NoSuchBucket": return NOT_READY;
            case "AccessDenied": return BAD_KEY;
            default: return OFFLINE;
        }
    }

    /**
     * Category of a REST answer (R4, R5): 200 is OK; 404 with PGRST205 or 42P01 (no table yet) is
     * NOT_READY; 401 with PGRST301/PGRST303 is BAD_KEY; anything else is OFFLINE.
     */
    static String restCategory(int http, String code) {
        if (http == 200 || http == 206) return OK;
        if (http == 404 && ("PGRST205".equals(code) || "42P01".equals(code))) return NOT_READY;
        if (http == 401 && code != null && code.startsWith("PGRST3")) return BAD_KEY;
        return OFFLINE;
    }

    /** Total of a Content-Range header ("0-0/12", "*\/0"); -1 when missing or unreadable. */
    static long contentRangeTotal(String header) {
        if (header == null) return -1;
        int slash = header.lastIndexOf('/');
        if (slash < 0 || slash == header.length() - 1) return -1;
        String total = header.substring(slash + 1).trim();
        if (total.isEmpty() || total.length() > 12) return -1;
        for (int i = 0; i < total.length(); i++) {
            if (total.charAt(i) < '0' || total.charAt(i) > '9') return -1;
        }
        return Long.parseLong(total);
    }

    /**
     * The cloud base a download may go to: https anywhere; plain http only on a dev build and only
     * to the emulator host alias or loopback. No user info, query or fragment.
     */
    static boolean baseAllowed(String base, boolean devBuild) {
        if (base == null || base.isEmpty()) return false;
        try {
            URI u = new URI(base);
            String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
            String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
            if (host.isEmpty() || u.getRawUserInfo() != null || u.getRawQuery() != null
                    || u.getRawFragment() != null) {
                return false;
            }
            if ("https".equals(scheme)) return true;
            return devBuild && "http".equals(scheme)
                    && ("10.0.2.2".equals(host) || "127.0.0.1".equals(host) || "localhost".equals(host));
        } catch (java.net.URISyntaxException e) {
            return false;
        }
    }

    /** PostgREST timestamptz to epoch ms; 0 when empty or unreadable. */
    static long parseTimestampMs(String ts) {
        if (ts == null || ts.isEmpty()) return 0L;
        try {
            return OffsetDateTime.parse(ts).toInstant().toEpochMilli();
        } catch (DateTimeParseException e) {
            try {
                return OffsetDateTime.parse(ts.replace(' ', 'T')).toInstant().toEpochMilli();
            } catch (DateTimeParseException e2) {
                return 0L;
            }
        }
    }

    /** Album file mtime: the sent time, never in the future and never before 1970. */
    static long albumMtime(long createdAtMs, long nowMs) {
        if (createdAtMs <= 0) return nowMs;
        return Math.min(createdAtMs, nowMs);
    }

    /** The album check may run: its mark is reached, or less than the slack away. */
    static boolean albumCheckDue(long nowMs, long nextCheckAtMs) {
        return nowMs >= nextCheckAtMs - PHONE_ALBUM_POLL_SLACK_MS;
    }

    // --- backoff and budget -----------------------------------------------------------------------

    /** Delay after the n-th failure in a row (n >= 1); the last step repeats. */
    static long backoffMs(long[] schedule, int n) {
        int i = Math.max(0, Math.min(n - 1, schedule.length - 1));
        return schedule[i];
    }

    /** The local day a metered budget belongs to (yyyy-MM-dd). */
    static String budgetDay(long nowMs, ZoneId zone) {
        return LocalDate.from(Instant.ofEpochMilli(nowMs).atZone(zone)).toString();
    }

    /** Bytes already used today: a budget kept for another day counts as 0. */
    static long budgetUsed(String storedDay, long storedBytes, String today) {
        return today.equals(storedDay) ? Math.max(0L, storedBytes) : 0L;
    }

    /** An album download may start: always on an unmetered network, under the budget otherwise. */
    static boolean budgetAllows(boolean metered, long usedToday) {
        return !metered || usedToday < PHONE_METERED_BUDGET;
    }

    // --- local clean-up ---------------------------------------------------------------------------

    /**
     * Face or box files that may be deleted: only names this sync wrote (<safeRowId>_<uuid>.jpg, or
     * such a name plus .part), not referenced by the saved contacts or reminders, not in flight,
     * and at least PHONE_GC_AGE_MS old. Anything else in the folder is never returned.
     */
    static List<String> staleFiles(Collection<String> names, Set<String> referenced, Set<String> inFlight,
                                   Map<String, Long> mtimes, long nowMs) {
        List<String> out = new ArrayList<>();
        for (String n : names) {
            String base = n.endsWith(PART) ? n.substring(0, n.length() - PART.length()) : n;
            if (!isRowFileName(base) || referenced.contains(base) || inFlight.contains(base)) continue;
            Long at = mtimes.get(n);
            if (at == null || nowMs - at < PHONE_GC_AGE_MS) continue;
            out.add(n);
        }
        Collections.sort(out);
        return out;
    }

    /**
     * Album files that may be deleted after a successful album list: only familia_<uuid>.jpg files
     * whose uuid the list no longer has, and familia_<uuid>.jpg.part files older than
     * PHONE_GC_AGE_MS; never one in flight. Her own photos and any other file are never returned.
     */
    static List<String> staleAlbumFiles(Collection<String> names, Set<String> listedUuids, Set<String> inFlight,
                                        Map<String, Long> mtimes, long nowMs) {
        List<String> out = new ArrayList<>();
        for (String n : names) {
            boolean part = n.endsWith(PART);
            String base = part ? n.substring(0, n.length() - PART.length()) : n;
            if (!isSyncedAlbumName(base) || inFlight.contains(base)) continue;
            if (part) {
                Long at = mtimes.get(n);
                if (at != null && nowMs - at >= PHONE_GC_AGE_MS) out.add(n);
            } else if (!listedUuids.contains(albumUuidOf(base))) {
                out.add(n);
            }
        }
        Collections.sort(out);
        return out;
    }

    /** First 8 characters of a uuid, the only part of a path a log line may show. */
    static String shortId(String uuid) {
        return uuid == null ? "" : uuid.substring(0, Math.min(8, uuid.length()));
    }
}
