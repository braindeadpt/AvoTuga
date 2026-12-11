package pt.avotuga.os;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * The family panel's pure rules (no Android types, checked on a plain JVM by
 * tools/family_rules_selftest.sh): the secret number's salted hash and its lockout, the avatar
 * index, the family's tile order and the limits of an expired-notice row for the cloud.
 */
final class FamilyRules {
    /** The secret number is always 4 digits: four dots on the gate. */
    static final int PIN_LENGTH = 4;
    /** Wrong numbers in a row before the gate locks. */
    static final int MAX_WRONG_PINS = 3;
    /** The first lock lasts 5 minutes; each later one doubles (10, 20, 40 …) up to 24 hours. */
    static final long FIRST_LOCKOUT_MS = 5 * 60_000L;
    static final long MAX_LOCKOUT_MS = 24 * 3_600_000L;
    /** Rounds counted at most (far past the 24-hour cap; keeps the counter from overflowing). */
    static final int MAX_LOCK_ROUNDS = 1_000;
    /** Settings.Global.BOOT_COUNT could not be read. */
    static final int UNKNOWN_BOOT = -1;
    /** A stored deadline this close to the one worked out now is not written again. */
    static final long LOCK_REWRITE_SLACK_MS = 2_000L;
    /**
     * The time left is written again once it is this much below the stored one (about once a
     * minute while the gate shows a lock), so a reboot pauses the lock near where it stood.
     */
    static final long LOCK_LEFT_REWRITE_MS = 60_000L;

    /** Initials colours avatar_1 … avatar_5. */
    static final int AVATAR_COUNT = 5;

    /** Same shape as the backend's tile_order_ok (migration 012): at most 24 short keys. */
    static final int MAX_TILE_KEYS = 24;
    private static final String CUSTOM_PREFIX = "custom:";
    private static final Pattern TILE_KEY =
            Pattern.compile("^([a-z][a-z0-9_]{0,23}|custom:[A-Za-z0-9._:-]{1,160})$");

    /** Column limits of elder_expired_notices (migration 012). */
    static final int NOTICE_ID_MAX = 80;
    static final int NOTICE_SENDER_MAX = 60;
    static final int NOTICE_PHONE_MAX = 32;
    static final int NOTICE_COUNT_MAX = 99;
    private static final Pattern NOTICE_ID = Pattern.compile("^[A-Za-z0-9:._-]{1,80}$");
    /** A row the cloud would refuse as too old (it keeps 7 days): leave a margin of one hour. */
    static final long NOTICE_UPLOAD_WINDOW_MS = 7 * 24 * 3_600_000L - 3_600_000L;
    /** After a refused upload (table missing, no connection) the next try waits this long. */
    static final long NOTICE_RETRY_MS = 30 * 60_000L;

    private static final String HASH_VERSION = "v1";
    private static final int HASH_ITERATIONS = 20_000;
    private static final int SALT_BYTES = 16;
    private static final int HASH_BITS = 256;

    private FamilyRules() {}

    // ---- Secret number ------------------------------------------------------------------------

    static boolean isValidPin(String pin) {
        if (pin == null || pin.length() != PIN_LENGTH) return false;
        for (int i = 0; i < pin.length(); i++) {
            char ch = pin.charAt(i);
            if (ch < '0' || ch > '9') return false;
        }
        return true;
    }

    /** "v1:iterations:salt:hash" (Base64), never the number itself. Null for an invalid number. */
    static String newPinRecord(String pin, SecureRandom random) {
        if (!isValidPin(pin)) return null;
        byte[] salt = new byte[SALT_BYTES];
        random.nextBytes(salt);
        byte[] hash = pbkdf2(pin, salt, HASH_ITERATIONS);
        if (hash == null) return null;
        Base64.Encoder b64 = Base64.getEncoder();
        return HASH_VERSION + ":" + HASH_ITERATIONS + ":" + b64.encodeToString(salt) + ":" + b64.encodeToString(hash);
    }

    /** True when pin is the number the record was made from. A damaged record never matches. */
    static boolean pinMatches(String record, String pin) {
        if (record == null || !isValidPin(pin)) return false;
        String[] parts = record.split(":");
        if (parts.length != 4 || !HASH_VERSION.equals(parts[0])) return false;
        try {
            int iterations = Integer.parseInt(parts[1]);
            if (iterations < 1 || iterations > 1_000_000) return false;
            byte[] salt = Base64.getDecoder().decode(parts[2]);
            byte[] want = Base64.getDecoder().decode(parts[3]);
            byte[] got = pbkdf2(pin, salt, iterations);
            return got != null && MessageDigest.isEqual(want, got);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static byte[] pbkdf2(String pin, byte[] salt, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(pin.toCharArray(), salt, iterations, HASH_BITS);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            return null;
        } finally {
            spec.clearPassword();
        }
    }

    /** How long the lock of a round lasts (round 1 = the first lock): 5 min doubling, capped at 24 h. */
    static long lockoutMs(int round) {
        if (round <= 1) return FIRST_LOCKOUT_MS;
        long ms = FIRST_LOCKOUT_MS;
        for (int i = 1; i < round && ms < MAX_LOCKOUT_MS; i++) ms *= 2;
        return Math.min(ms, MAX_LOCKOUT_MS);
    }

    /**
     * A lock of the gate, measured on two clocks: the wall clock (survives a reboot, but anyone in
     * Settings can move it) and elapsedRealtime (cannot be moved, but starts again at 0 on every
     * boot). bootCount says which boot the elapsed deadline belongs to. leftAtWriteMs is what was
     * left when the lock was last written: after a reboot the lock never has less than that, so
     * moving the clock forward and then rebooting cannot end it early (0 = not known, an older lock).
     */
    static final class PinLock {
        static final PinLock NONE = new PinLock(0L, 0L, 0L, UNKNOWN_BOOT, 0L);

        final long durationMs;
        final long untilWallMs;
        final long untilElapsedMs;
        final int bootCount;
        final long leftAtWriteMs;

        PinLock(long durationMs, long untilWallMs, long untilElapsedMs, int bootCount, long leftAtWriteMs) {
            this.durationMs = durationMs;
            this.untilWallMs = untilWallMs;
            this.untilElapsedMs = untilElapsedMs;
            this.bootCount = bootCount;
            this.leftAtWriteMs = leftAtWriteMs;
        }

        boolean active() {
            return durationMs > 0;
        }

        /** What is left on the elapsed clock of the boot the lock was worked out in (0 when none). */
        long leftMs(long nowElapsedMs) {
            return active() ? Math.max(0L, untilElapsedMs - nowElapsedMs) : 0L;
        }
    }

    /** What a wrong number leaves behind: the count in this round, the rounds so far and any lock. */
    static final class WrongPin {
        final int failures;
        final int rounds;
        final PinLock lock;

        WrongPin(int failures, int rounds, PinLock lock) {
            this.failures = failures;
            this.rounds = rounds;
            this.lock = lock;
        }

        boolean locked() {
            return lock.active();
        }
    }

    /**
     * The third wrong number in a row locks the gate for the next round's time and starts the
     * count of this round again. The rounds stay: only a right number (or a new number set over
     * USB) clears them, so each later lock lasts twice as long.
     */
    static WrongPin afterWrongPin(int failuresBefore, int roundsBefore, long nowWallMs, long nowElapsedMs,
                                  int bootCount) {
        int failures = Math.max(0, failuresBefore) + 1;
        int rounds = Math.max(0, Math.min(MAX_LOCK_ROUNDS, roundsBefore));
        if (failures < MAX_WRONG_PINS) return new WrongPin(failures, rounds, PinLock.NONE);
        int round = Math.min(MAX_LOCK_ROUNDS, rounds + 1);
        long d = lockoutMs(round);
        return new WrongPin(0, round, new PinLock(d, nowWallMs + d, nowElapsedMs + d, bootCount, d));
    }

    /**
     * The stored lock as it stands now, anchored to this boot; NONE once it is over.
     * <ul>
     * <li>Same boot: it lasts until the later of the two deadlines, so moving the clock forward
     * does not shorten it.</li>
     * <li>Another boot (the boot count changed, or more is left on the elapsed clock than the
     * lock lasts, which a running boot cannot show): elapsedRealtime started again, so the wall
     * clock deadline rules, but never with less than was left at the last write (a reboot pauses
     * the lock, it never shortens it), and the result is anchored to the new boot's elapsed clock.</li>
     * <li>Never more than the lock's own duration from now: a clock moved back can stretch a lock
     * at most once to its full length (the caller writes the result back), never forever.</li>
     * </ul>
     */
    static PinLock currentLock(PinLock stored, long nowWallMs, long nowElapsedMs, int bootCount) {
        if (stored == null || !stored.active()) return PinLock.NONE;
        long d = Math.min(stored.durationMs, MAX_LOCKOUT_MS);
        long wallLeft = stored.untilWallMs - nowWallMs;
        long elapsedLeft = stored.untilElapsedMs - nowElapsedMs;
        boolean sameBoot = bootCount == stored.bootCount && elapsedLeft <= d;
        long left = sameBoot ? Math.max(wallLeft, elapsedLeft)
                : Math.max(wallLeft, Math.min(Math.max(0L, stored.leftAtWriteMs), d));
        if (left <= 0) return PinLock.NONE;
        left = Math.min(left, d);
        return new PinLock(d, nowWallMs + left, nowElapsedMs + left, bootCount, left);
    }

    /** True when the lock worked out now differs from the stored one enough to write it back. */
    static boolean lockChanged(PinLock stored, PinLock now) {
        if (stored.active() != now.active()) return true;
        if (!now.active()) return false;
        return stored.bootCount != now.bootCount || stored.durationMs != now.durationMs
                || Math.abs(stored.untilWallMs - now.untilWallMs) > LOCK_REWRITE_SLACK_MS
                || Math.abs(stored.untilElapsedMs - now.untilElapsedMs) > LOCK_REWRITE_SLACK_MS
                || Math.abs(stored.leftAtWriteMs - now.leftAtWriteMs) > LOCK_LEFT_REWRITE_MS;
    }

    /**
     * Back in front after a trip the panel itself started (one of its screens, Settings, an app):
     * ask for the number again when the trip was too long, or when the phone's own lock screen came
     * up while away. A lock screen that was already up when the trip began (the panel shown over it)
     * does not count, or every return would ask again.
     */
    static boolean relockOnReturn(boolean tripTooLong, boolean keyguardNow, boolean keyguardAtDeparture) {
        return tripTooLong || (keyguardNow && !keyguardAtDeparture);
    }

    /** How the gate says the wait: «20 minutos», «1 hora», «1 hora y 20 minutos» (minutes rounded up). */
    static final class Wait {
        final int hours;
        final int minutes;

        Wait(int hours, int minutes) {
            this.hours = hours;
            this.minutes = minutes;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Wait && ((Wait) o).hours == hours && ((Wait) o).minutes == minutes;
        }

        @Override
        public int hashCode() {
            return hours * MINUTES_PER_HOUR + minutes;
        }

        @Override
        public String toString() {
            return hours + " h " + minutes + " min";
        }
    }

    private static final long MINUTE_MS = 60_000L;
    private static final int MINUTES_PER_HOUR = 60;

    /** The wait to show for what is left of a lock: the real time, never less than what is left. */
    static Wait waitFor(long leftMs) {
        int minutes = minutesLeft(leftMs);
        return new Wait(minutes / MINUTES_PER_HOUR, minutes % MINUTES_PER_HOUR);
    }

    /** Whole minutes left of a lock, rounded up (at least 1 while it lasts, 0 once over). */
    static int minutesLeft(long leftMs) {
        if (leftMs <= 0) return 0;
        return (int) Math.min(Integer.MAX_VALUE, (leftMs + MINUTE_MS - 1) / MINUTE_MS);
    }

    // ---- Avatars --------------------------------------------------------------------------------

    /** The stored index when it is 0-4, otherwise the position's colour (how the phone picked it before). */
    static int avatarIndex(Integer stored, int position) {
        if (stored != null && stored >= 0 && stored < AVATAR_COUNT) return stored;
        return Math.floorMod(position, AVATAR_COUNT);
    }

    // ---- Tile order -----------------------------------------------------------------------------

    /** The family's order as tile keys: unknown shapes and repeats dropped, at most 24 kept. */
    static List<String> cleanTileOrder(List<String> raw) {
        if (raw == null || raw.isEmpty()) return Collections.emptyList();
        Set<String> keys = new LinkedHashSet<>();
        for (String k : raw) {
            if (k == null) continue;
            String t = k.trim();
            // Item ids of family buttons keep their case; built-in keys are lowercase words.
            t = t.regionMatches(true, 0, CUSTOM_PREFIX, 0, CUSTOM_PREFIX.length())
                    ? CUSTOM_PREFIX + t.substring(CUSTOM_PREFIX.length()) : t.toLowerCase(Locale.ROOT);
            if (TILE_KEY.matcher(t).matches()) keys.add(t);
            if (keys.size() == MAX_TILE_KEYS) break;
        }
        return Collections.unmodifiableList(new ArrayList<>(keys));
    }

    /** Splits a stored "a,b,c" list (the phone keeps the order as one string). */
    static List<String> splitTileOrder(String stored) {
        if (stored == null || stored.trim().isEmpty()) return Collections.emptyList();
        List<String> raw = new ArrayList<>();
        for (String part : stored.split(",")) raw.add(part);
        return cleanTileOrder(raw);
    }

    static String joinTileOrder(List<String> keys) {
        return String.join(",", cleanTileOrder(keys));
    }

    // ---- Expired notices for the cloud ------------------------------------------------------------

    /** What the family sees for anyone who is not in her contacts (privacy text, 2026-12-09). */
    static final String UNKNOWN_SENDER = "número desconhecido";

    /** The known flag an expired-notice row uploads: the sender is in her contacts and has a name to show. */
    static boolean uploadKnown(boolean contact, String label) {
        return contact && !clip(label, NOTICE_SENDER_MAX).isEmpty();
    }

    /**
     * The sender an expired-notice row uploads: a contact's name as her phone shows it, otherwise
     * only «número desconocido» (never a stranger's number or a company's sender name).
     */
    static String uploadSender(boolean known, String label) {
        return known ? clip(label, NOTICE_SENDER_MAX) : UNKNOWN_SENDER;
    }

    /** The number an expired-notice row uploads: a contact's only, "" for anyone else. */
    static String uploadPhone(boolean known, String phone) {
        return known ? clip(phone, NOTICE_PHONE_MAX) : "";
    }

    static boolean uploadableNoticeId(String id) {
        return id != null && NOTICE_ID.matcher(id).matches();
    }

    /** The cloud keeps 7 days: a row expired before the window (or in the future) is not sent. */
    static boolean insideUploadWindow(long expiredAtMs, long nowMs) {
        return expiredAtMs > 0 && expiredAtMs >= nowMs - NOTICE_UPLOAD_WINDOW_MS && expiredAtMs <= nowMs + 60_000L;
    }

    /** Control characters the cloud refuses (U+0000) or that mean nothing on screen; new lines stay. */
    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F]");

    /** Strips control characters and cuts text to the column's limit without splitting a surrogate pair. */
    static String clip(String s, int max) {
        if (s == null) return "";
        String t = CONTROL_CHARS.matcher(s).replaceAll("").trim();
        if (t.length() <= max) return t;
        int end = max;
        if (Character.isHighSurrogate(t.charAt(end - 1))) end--;
        return t.substring(0, end);
    }

    /** At most this many rows are retried one by one in one sync (it runs under the sync lock). */
    static final int NOTICE_ROW_RETRY_MAX = 10;

    /**
     * After a refused batch: go row by row only when the server judged the rows (bad request,
     * refused by a row policy, conflict). A missing table (404), a bad key (401), a server error
     * or no network refuse every row alike, so the batch waits NOTICE_RETRY_MS instead.
     */
    static boolean retryRowByRow(int batchCode) {
        return batchCode == 400 || batchCode == 403 || batchCode == 409 || batchCode == 422;
    }

    /**
     * True when a row needs no more tries: it was stored (2xx), or the server refused that row for
     * good (4xx other than timeout and rate limit) while other rows passed, so the refusal is about
     * the row and not about the phone. When no row passed, nothing is marked: wait and try again.
     */
    static boolean rowDone(int code, boolean anotherRowPassed) {
        if (code >= 200 && code < 300) return true;
        if (!anotherRowPassed) return false;
        return code >= 400 && code < 500 && code != 408 && code != 429;
    }

    // ---- Profile switch -------------------------------------------------------------------------

    /** The phone now serves another elder than the one stamped (a first stamp is not a switch). */
    static boolean isProfileSwitch(String stampedId, String currentId) {
        if (stampedId == null || stampedId.isEmpty() || currentId == null || currentId.isEmpty()) return false;
        return !stampedId.equals(currentId);
    }

    /** A notice that reached the phone before the last profile switch belongs to the previous elder. */
    static boolean belongsToProfile(long arrivedAtMs, long profileSinceMs) {
        return arrivedAtMs >= profileSinceMs;
    }

    static int clampCount(int count) {
        return Math.max(1, Math.min(NOTICE_COUNT_MAX, count));
    }

    /** The cloud refuses a call or message that happened after it expired: never send it so. */
    static long happenedAtForUpload(long timestampMs, long expiredAtMs) {
        return Math.min(timestampMs, expiredAtMs);
    }
}
