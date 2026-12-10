package pt.avotuga.os;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Plain-JVM checks of FamilyPhotoRules (family photo sync on her phone). Compiled without
 * android.jar, so the rules stay free of Android types. Test elders only: fotos_prueba, fotos_otra.
 */
public final class FamilyPhotoRulesSelfTest {
    private static int failures = 0;
    private static int checks = 0;

    private static final String ME = "fotos_prueba";
    private static final String OTHER = "fotos_otra";
    private static final String U1 = "0b6c1f7e-3d2a-4c5b-9e8f-1a2b3c4d5e6f";
    private static final String U2 = "9f8e7d6c-5b4a-4321-8fed-cba987654321";

    public static void main(String[] args) {
        paths();
        fileNames();
        senderNames();
        content();
        answers();
        bases();
        timestamps();
        backoff();
        budget();
        faceAndBoxCleanUp();
        albumCleanUp();
        if (failures > 0) {
            System.out.println("FAMILY PHOTO RULES SELFTEST FAILED: " + failures + " of " + checks);
            System.exit(1);
        }
        System.out.println(checks + " checks passed");
        System.out.println("FAMILY PHOTO RULES SELFTEST OK");
    }

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("FAIL: " + what);
        }
    }

    private static void eq(String what, Object want, Object got) {
        check(what + " (want " + want + ", got " + got + ")", want == null ? got == null : want.equals(got));
    }

    private static void paths() {
        String face = ME + "/contacts/" + U1 + ".jpg";
        check("own face path ok", FamilyPhotoRules.validPath(ME, "contacts", face));
        check("own box path ok", FamilyPhotoRules.validPath(ME, "reminders", ME + "/reminders/" + U1 + ".jpg"));
        check("own album path ok", FamilyPhotoRules.validPath(ME, "album", ME + "/album/" + U1 + ".jpg"));
        check("other elder refused", !FamilyPhotoRules.validPath(ME, "contacts", OTHER + "/contacts/" + U1 + ".jpg"));
        check("elder prefix refused", !FamilyPhotoRules.validPath("fotos", "contacts", face));
        check("'..' refused", !FamilyPhotoRules.validPath(ME, "contacts", ME + "/contacts/../" + U1 + ".jpg"));
        check("'..' as elder refused", !FamilyPhotoRules.validPath("..", "contacts", "../contacts/" + U1 + ".jpg"));
        check("http URL refused", !FamilyPhotoRules.validPath(ME, "contacts", "https://x/y.jpg"));
        check("URL to own path refused", !FamilyPhotoRules.validPath(ME, "contacts", "https://h/" + face));
        check("uppercase uuid refused",
                !FamilyPhotoRules.validPath(ME, "contacts", ME + "/contacts/" + U1.toUpperCase() + ".jpg"));
        check(".jpeg refused", !FamilyPhotoRules.validPath(ME, "contacts", ME + "/contacts/" + U1 + ".jpeg"));
        check(".png refused", !FamilyPhotoRules.validPath(ME, "contacts", ME + "/contacts/" + U1 + ".png"));
        check("wrong kind refused", !FamilyPhotoRules.validPath(ME, "contacts", ME + "/reminders/" + U1 + ".jpg"));
        check("unknown kind refused", !FamilyPhotoRules.validPath(ME, "secret", ME + "/secret/" + U1 + ".jpg"));
        check("\"null\" refused", !FamilyPhotoRules.validPath(ME, "contacts", "null"));
        check("empty refused", !FamilyPhotoRules.validPath(ME, "contacts", ""));
        check("java null refused", !FamilyPhotoRules.validPath(ME, "contacts", null));
        check("leading slash refused", !FamilyPhotoRules.validPath(ME, "contacts", "/" + face));
        check("trailing newline refused", !FamilyPhotoRules.validPath(ME, "contacts", face + "\n"));
        check("space refused", !FamilyPhotoRules.validPath(ME, "contacts", " " + face));
        check("short uuid refused", !FamilyPhotoRules.validPath(ME, "contacts", ME + "/contacts/0b6c1f7e.jpg"));
        check("bad own elder id refused", !FamilyPhotoRules.validPath("a b", "contacts", "a b/contacts/" + U1 + ".jpg"));
        check("65-char elder refused", !FamilyPhotoRules.validElderId(repeat('a', 65)));
        check("64-char elder ok", FamilyPhotoRules.validElderId(repeat('a', 64)));
        check("accented elder refused", !FamilyPhotoRules.validElderId("ánxel"));
        eq("uuidOf", U1, FamilyPhotoRules.uuidOf(face));
        eq("uuidOf invalid", "", FamilyPhotoRules.uuidOf("https://x/y.jpg"));
        eq("objectPath", face, FamilyPhotoRules.objectPath(ME, "contacts", U1));
    }

    private static void fileNames() {
        eq("face file", "row-1_" + U1 + ".jpg", FamilyPhotoRules.faceFileName("row-1", U1));
        eq("box file", "a_b_c_" + U1 + ".jpg", FamilyPhotoRules.boxFileName("a/b.c", U1));
        eq("safe row id of '../x'", "___x", FamilyPhotoRules.safeRowId("../x"));
        eq("long row id cut", 64, FamilyPhotoRules.safeRowId(repeat('r', 300)).length());
        eq("empty row id gives no file", "", FamilyPhotoRules.faceFileName("", U1));
        eq("bad uuid gives no file", "", FamilyPhotoRules.faceFileName("row", "nope"));
        check("row file name", FamilyPhotoRules.isRowFileName("row-1_" + U1 + ".jpg"));
        check("own camera name is no row file", !FamilyPhotoRules.isRowFileName("AVOTUGA_20261209_101010.jpg"));
        check("file of row", FamilyPhotoRules.isFileOfRow("abc_" + U1 + ".jpg", "abc"));
        check("longer row id is not this row", !FamilyPhotoRules.isFileOfRow("abc_def_" + U1 + ".jpg", "abc"));
        check(".part is not the row's file", !FamilyPhotoRules.isFileOfRow("abc_" + U1 + ".jpg.part", "abc"));

        List<String> names = Arrays.asList("abc_" + U1 + ".jpg", "abc_" + U2 + ".jpg", "abc_def_" + U2 + ".jpg",
                "abc_" + U2 + ".jpg.part", "notes.txt");
        Map<String, Long> mt = new HashMap<>();
        mt.put("abc_" + U1 + ".jpg", 1000L);
        mt.put("abc_" + U2 + ".jpg", 5000L);
        mt.put("abc_def_" + U2 + ".jpg", 9000L);
        mt.put("abc_" + U2 + ".jpg.part", 9999L);
        eq("newest file of row", "abc_" + U2 + ".jpg", FamilyPhotoRules.newestFileOfRow(names, "abc", mt));
        eq("no file of row", "", FamilyPhotoRules.newestFileOfRow(names, "zzz", mt));

        eq("album file", "familia_" + U1 + ".jpg", FamilyPhotoRules.albumFileName(U1));
        eq("album file of bad uuid", "", FamilyPhotoRules.albumFileName("../" + U1));
        check("synced album name", FamilyPhotoRules.isSyncedAlbumName("familia_" + U1 + ".jpg"));
        check("own photo is not synced", !FamilyPhotoRules.isSyncedAlbumName("AVOTUGA_" + U1 + ".jpg"));
        check("legacy own is not synced", !FamilyPhotoRules.isSyncedAlbumName("AVOTUGA_" + U1 + ".jpg"));
        check("hand-copied is not synced", !FamilyPhotoRules.isSyncedAlbumName("foto_familia.jpg"));
        check("uppercase uuid is not synced", !FamilyPhotoRules.isSyncedAlbumName("familia_" + U1.toUpperCase() + ".jpg"));
        check(".part is not synced", !FamilyPhotoRules.isSyncedAlbumName("familia_" + U1 + ".jpg.part"));
        eq("album uuid", U1, FamilyPhotoRules.albumUuidOf("familia_" + U1 + ".jpg"));
    }

    private static void senderNames() {
        eq("plain", "Pilar", FamilyPhotoRules.cleanSender("Pilar"));
        eq("U+202E stripped", "Pilar", FamilyPhotoRules.cleanSender("Pi\u202Elar"));
        eq("U+200B stripped", "Pilar", FamilyPhotoRules.cleanSender("Pi\u200Blar"));
        eq("U+2066..2069 stripped", "Pilar", FamilyPhotoRules.cleanSender("\u2066Pilar\u2069"));
        eq("emoji stripped", "Pilar", FamilyPhotoRules.cleanSender("Pilar \uD83D\uDE00"));
        eq("José Mª kept", "José Mª", FamilyPhotoRules.cleanSender("José Mª"));
        eq("NFC composes", "José", FamilyPhotoRules.cleanSender("Jose\u0301"));
        eq("apostrophe and hyphen kept", "O'Neil-Ruí", FamilyPhotoRules.cleanSender("O'Neil-Ruí"));
        eq("Greek kept", "Ελένη", FamilyPhotoRules.cleanSender("Ελένη"));
        eq("Cyrillic kept", "Ольга", FamilyPhotoRules.cleanSender("Ольга"));
        eq("11 letters to 10", "Abcdefghij", FamilyPhotoRules.cleanSender("Abcdefghijk"));
        eq("cut then trimmed", "Ana Maria", FamilyPhotoRules.cleanSender("Ana Maria Luz"));
        eq("spaces collapsed", "Ana Luz", FamilyPhotoRules.cleanSender("  Ana   Luz  "));
        eq("controls stripped", "AnaLuz", FamilyPhotoRules.cleanSender("Ana\n\tLuz"));
        eq("nbsp stripped", "AnaLuz", FamilyPhotoRules.cleanSender("Ana\u00A0Luz"));
        eq("line separator stripped", "AnaLuz", FamilyPhotoRules.cleanSender("Ana\u2028Luz"));
        eq("hangul filler stripped", "Ana", FamilyPhotoRules.cleanSender("\u3164Ana\u115F"));
        eq("braille blank stripped", "Ana", FamilyPhotoRules.cleanSender("\u2800Ana"));
        eq("grapheme joiner stripped", "Ana", FamilyPhotoRules.cleanSender("A\u034Fna"));
        eq("tag characters stripped", "Ana", FamilyPhotoRules.cleanSender("Ana\uDB40\uDC41"));
        eq("digits and symbols stripped", "Pilar", FamilyPhotoRules.cleanSender("Pilar 600 000 002 <>"));
        eq("only symbols is empty", "", FamilyPhotoRules.cleanSender("\u260E 112 !!"));
        eq("null is empty", "", FamilyPhotoRules.cleanSender(null));
        eq("supplementary letter counts once",
                10, FamilyPhotoRules.cleanSender(repeatCp(0x1D400, 12)).codePointCount(0,
                        FamilyPhotoRules.cleanSender(repeatCp(0x1D400, 12)).length()));
    }

    private static void content() {
        byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0};
        byte[] png = {(byte) 0x89, 'P', 'N', 'G'};
        check("jpeg magic", FamilyPhotoRules.isJpegMagic(jpeg, 4));
        check("png refused", !FamilyPhotoRules.isJpegMagic(png, 4));
        check("too short refused", !FamilyPhotoRules.isJpegMagic(jpeg, 2));
        check("null refused", !FamilyPhotoRules.isJpegMagic(null, 0));
        check("bounds 4096x3000 ok", FamilyPhotoRules.boundsOk(4096, 3000));
        check("bounds 4000x4000 ok", FamilyPhotoRules.boundsOk(4000, 4000));
        check("bounds 4096x4096 refused (pixels)", !FamilyPhotoRules.boundsOk(4096, 4096));
        check("bounds 4097 refused", !FamilyPhotoRules.boundsOk(4097, 10));
        check("bounds 0 refused", !FamilyPhotoRules.boundsOk(0, 10));
        check("bounds negative refused", !FamilyPhotoRules.boundsOk(-1, -1));
        check("encoding none ok", FamilyPhotoRules.contentEncodingOk(null));
        check("encoding empty ok", FamilyPhotoRules.contentEncodingOk(""));
        check("encoding identity ok", FamilyPhotoRules.contentEncodingOk(" Identity "));
        check("encoding gzip refused", !FamilyPhotoRules.contentEncodingOk("gzip"));
        check("encoding br refused", !FamilyPhotoRules.contentEncodingOk("br"));
        check("length unknown ok", FamilyPhotoRules.contentLengthOk(-1));
        check("length at cap ok", FamilyPhotoRules.contentLengthOk(1_048_576));
        check("length over cap refused", !FamilyPhotoRules.contentLengthOk(1_048_577));
        eq("face sample of 4000x3000", 8, FamilyPhotoRules.sampleSize(4000, 3000, "contacts"));
        eq("album sample of 4000x3000", 2, FamilyPhotoRules.sampleSize(4000, 3000, "album"));
        eq("box sample of 1000x800", 1, FamilyPhotoRules.sampleSize(1000, 800, "reminders"));
        eq("album scale of 2000x1500", 0.8f, FamilyPhotoRules.scaleToFit(2000, 1500, "album"));
        eq("never enlarges", 1f, FamilyPhotoRules.scaleToFit(64, 64, "album"));
        eq("face scale by short side", 0.5f, FamilyPhotoRules.scaleToFit(800, 640, "contacts"));
        eq("quality album", 82, FamilyPhotoRules.quality("album"));
        eq("quality face", 85, FamilyPhotoRules.quality("contacts"));
    }

    private static void answers() {
        // Codes of the real storage-api v1.103 bodies recorded in the contract.
        eq("S2 200", "OK", FamilyPhotoRules.storageCategory(200, null));
        eq("NoSuchKey", "NOT_FOUND", FamilyPhotoRules.storageCategory(400, "NoSuchKey"));
        eq("NoSuchBucket", "NOT_READY", FamilyPhotoRules.storageCategory(400, "NoSuchBucket"));
        eq("Invalid Compact JWS", "BAD_KEY", FamilyPhotoRules.storageCategory(400, "AccessDenied"));
        eq("HTTP 401", "BAD_KEY", FamilyPhotoRules.storageCategory(401, null));
        eq("KeyAlreadyExists on a download", "OFFLINE", FamilyPhotoRules.storageCategory(400, "KeyAlreadyExists"));
        eq("InvalidKey", "OFFLINE", FamilyPhotoRules.storageCategory(400, "InvalidKey"));
        eq("ResourceLocked", "OFFLINE", FamilyPhotoRules.storageCategory(423, "ResourceLocked"));
        eq("plain-text body", "OFFLINE", FamilyPhotoRules.storageCategory(400, null));
        eq("5xx", "OFFLINE", FamilyPhotoRules.storageCategory(503, "NoSuchKey"));
        eq("redirect", "OFFLINE", FamilyPhotoRules.storageCategory(302, null));
        eq("R4 200", "OK", FamilyPhotoRules.restCategory(200, null));
        eq("R5 206", "OK", FamilyPhotoRules.restCategory(206, null));
        eq("no table PGRST205", "NOT_READY", FamilyPhotoRules.restCategory(404, "PGRST205"));
        eq("no table 42P01", "NOT_READY", FamilyPhotoRules.restCategory(404, "42P01"));
        eq("other project JWT", "BAD_KEY", FamilyPhotoRules.restCategory(401, "PGRST301"));
        eq("expired JWT", "BAD_KEY", FamilyPhotoRules.restCategory(401, "PGRST303"));
        eq("grant refusal", "OFFLINE", FamilyPhotoRules.restCategory(401, "42501"));
        eq("REST 500", "OFFLINE", FamilyPhotoRules.restCategory(500, null));
        eq("range 0-0/12", 12L, FamilyPhotoRules.contentRangeTotal("0-0/12"));
        eq("range */0", 0L, FamilyPhotoRules.contentRangeTotal("*/0"));
        eq("range unknown total", -1L, FamilyPhotoRules.contentRangeTotal("0-0/*"));
        eq("range missing", -1L, FamilyPhotoRules.contentRangeTotal(null));
        eq("range junk", -1L, FamilyPhotoRules.contentRangeTotal("0-0/1e3"));
        eq("range negative", -1L, FamilyPhotoRules.contentRangeTotal("0-0/-1"));
    }

    private static void bases() {
        check("https ok", FamilyPhotoRules.baseAllowed("https://abc.supabase.co", false));
        check("http refused on release", !FamilyPhotoRules.baseAllowed("http://10.0.2.2:55321", false));
        check("http emulator alias on dev", FamilyPhotoRules.baseAllowed("http://10.0.2.2:55321", true));
        check("http loopback on dev", FamilyPhotoRules.baseAllowed("http://127.0.0.1:55321", true));
        check("http localhost on dev", FamilyPhotoRules.baseAllowed("http://localhost:55321", true));
        check("http other host refused on dev", !FamilyPhotoRules.baseAllowed("http://example.com", true));
        check("user info refused", !FamilyPhotoRules.baseAllowed("https://u:p@abc.supabase.co", false));
        check("query refused", !FamilyPhotoRules.baseAllowed("https://abc.supabase.co?x=1", false));
        check("ftp refused", !FamilyPhotoRules.baseAllowed("ftp://abc.supabase.co", true));
        check("empty refused", !FamilyPhotoRules.baseAllowed("", true));
        check("junk refused", !FamilyPhotoRules.baseAllowed("::::", true));
    }

    private static void timestamps() {
        eq("created_at with ms Z", 1765242945653L, FamilyPhotoRules.parseTimestampMs("2025-12-09T01:15:45.653Z"));
        eq("created_at with offset", 1765242945520L, FamilyPhotoRules.parseTimestampMs("2025-12-09T01:15:45.52+00:00"));
        eq("created_at with space", 1765242945000L, FamilyPhotoRules.parseTimestampMs("2025-12-09 01:15:45+00:00"));
        eq("junk is 0", 0L, FamilyPhotoRules.parseTimestampMs("ayer"));
        eq("mtime in the past kept", 1000L, FamilyPhotoRules.albumMtime(1000L, 5000L));
        eq("mtime in the future clamped", 5000L, FamilyPhotoRules.albumMtime(9000L, 5000L));
        eq("mtime unknown is now", 5000L, FamilyPhotoRules.albumMtime(0L, 5000L));
    }

    private static void backoff() {
        long m = 60_000L;
        long h = 60 * m;
        eq("net 1", m, FamilyPhotoRules.backoffMs(FamilyPhotoRules.PHONE_BACKOFF_NET, 1));
        eq("net 2", 5 * m, FamilyPhotoRules.backoffMs(FamilyPhotoRules.PHONE_BACKOFF_NET, 2));
        eq("net 3", 30 * m, FamilyPhotoRules.backoffMs(FamilyPhotoRules.PHONE_BACKOFF_NET, 3));
        eq("net 4", 6 * h, FamilyPhotoRules.backoffMs(FamilyPhotoRules.PHONE_BACKOFF_NET, 4));
        eq("net 9 stays 6 h", 6 * h, FamilyPhotoRules.backoffMs(FamilyPhotoRules.PHONE_BACKOFF_NET, 9));
        eq("missing 1", 30 * m, FamilyPhotoRules.backoffMs(FamilyPhotoRules.PHONE_BACKOFF_MISSING, 1));
        eq("missing 2", 6 * h, FamilyPhotoRules.backoffMs(FamilyPhotoRules.PHONE_BACKOFF_MISSING, 2));
        eq("missing 7 stays 6 h (never permanent)", 6 * h,
                FamilyPhotoRules.backoffMs(FamilyPhotoRules.PHONE_BACKOFF_MISSING, 7));
        eq("n 0 treated as first", m, FamilyPhotoRules.backoffMs(FamilyPhotoRules.PHONE_BACKOFF_NET, 0));
        long mark = 1_000_000L;
        check("album check due at its mark", FamilyPhotoRules.albumCheckDue(mark, mark));
        check("album check due 5 s early (idle sync jitter)", FamilyPhotoRules.albumCheckDue(mark - 5_000L, mark));
        check("album check not due 1 min early", !FamilyPhotoRules.albumCheckDue(mark - m, mark));
        check("first album check due", FamilyPhotoRules.albumCheckDue(mark, 0L));
    }

    private static void budget() {
        ZoneId madrid = ZoneId.of("Europe/Madrid");
        long beforeMidnight = LocalDateTime.of(2026, 12, 9, 23, 59, 59).atZone(madrid).toInstant().toEpochMilli();
        long afterMidnight = beforeMidnight + 2_000L;
        String d1 = FamilyPhotoRules.budgetDay(beforeMidnight, madrid);
        String d2 = FamilyPhotoRules.budgetDay(afterMidnight, madrid);
        eq("day before local midnight", "2026-12-09", d1);
        eq("day after local midnight", "2026-12-10", d2);
        // 23:30 UTC is already the next day in Madrid: the budget follows the local day.
        long utcLate = LocalDateTime.of(2026, 12, 9, 23, 30).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli();
        eq("local day, not UTC", "2026-12-10", FamilyPhotoRules.budgetDay(utcLate, madrid));
        long full = FamilyPhotoRules.PHONE_METERED_BUDGET;
        eq("same day keeps bytes", full, FamilyPhotoRules.budgetUsed(d1, full, d1));
        eq("rollover resets", 0L, FamilyPhotoRules.budgetUsed(d1, full, d2));
        eq("no stored day is 0", 0L, FamilyPhotoRules.budgetUsed("", 123L, d1));
        check("metered under budget allowed", FamilyPhotoRules.budgetAllows(true, full - 1));
        check("metered at budget stops", !FamilyPhotoRules.budgetAllows(true, full));
        check("unmetered ignores budget", FamilyPhotoRules.budgetAllows(false, full * 10));
        check("after rollover allowed again",
                FamilyPhotoRules.budgetAllows(true, FamilyPhotoRules.budgetUsed(d1, full, d2)));
    }

    private static void faceAndBoxCleanUp() {
        long now = 10L * 3_600_000L;
        long old = now - 2 * 3_600_000L;
        long young = now - 60_000L;
        String referenced = "row1_" + U1 + ".jpg";
        String unreferencedOld = "row1_" + U2 + ".jpg";
        String unreferencedYoung = "row2_" + U2 + ".jpg";
        String inFlight = "row3_" + U2 + ".jpg";
        String stalePart = "row4_" + U1 + ".jpg.part";
        String youngPart = "row5_" + U1 + ".jpg.part";
        List<String> names = Arrays.asList(referenced, unreferencedOld, unreferencedYoung, inFlight, stalePart,
                youngPart, "AVOTUGA_20261209_101010.jpg", "AVOTUGA_20251010_101010.jpg", "foto_abuela.jpg",
                "row1_" + U1 + ".JPG", "notes.txt", "row1_" + U1 + ".jpg.bak");
        Map<String, Long> mt = new HashMap<>();
        for (String n : names) mt.put(n, old);
        mt.put(unreferencedYoung, young);
        mt.put(youngPart, young);
        Set<String> refs = new HashSet<>(Collections.singletonList(referenced));
        Set<String> flying = new HashSet<>(Collections.singletonList(inFlight));
        List<String> stale = FamilyPhotoRules.staleFiles(names, refs, flying, mt, now);
        eq("face/box stale set", Arrays.asList(unreferencedOld, stalePart), stale);
        for (String s : stale) {
            check("never own or hand-copied: " + s, !s.startsWith("AVOTUGA_") && !s.startsWith("AVOTUGA_")
                    && !s.startsWith("foto_"));
        }
        Map<String, Long> noTimes = new HashMap<>();
        eq("no mtime, nothing deleted", Collections.emptyList(),
                FamilyPhotoRules.staleFiles(names, refs, flying, noTimes, now));
        reuseByUuid();
    }

    /** A second row with the same photo copies a local file instead of downloading it again. */
    private static void reuseByUuid() {
        List<String> names = Arrays.asList("rowB_" + U1 + ".jpg", "rowA_" + U1 + ".jpg", "rowC_" + U2 + ".jpg",
                "rowD_" + U2 + ".jpg.part", "foto_" + U2 + ".jpeg", "rowE_" + U2.toUpperCase() + ".jpg");
        eq("reuse picks a file with the uuid", "rowA_" + U1 + ".jpg", FamilyPhotoRules.rowFileWithUuid(names, U1));
        eq("reuse order-independent", "rowA_" + U1 + ".jpg",
                FamilyPhotoRules.rowFileWithUuid(Arrays.asList("rowA_" + U1 + ".jpg", "rowB_" + U1 + ".jpg"), U1));
        eq("reuse of another uuid", "rowC_" + U2 + ".jpg", FamilyPhotoRules.rowFileWithUuid(names, U2));
        eq("reuse never a .part or foreign name", "",
                FamilyPhotoRules.rowFileWithUuid(Arrays.asList("rowD_" + U2 + ".jpg.part",
                        "foto_" + U2 + ".jpeg", "x_" + U2 + ".jpg.bak", "_" + U2 + ".jpg", "a/b_" + U2 + ".jpg",
                        "rowE_" + U2.toUpperCase() + ".jpg", "rowF_x" + U2 + ".jpg"), U2));
        eq("reuse nothing for a missing uuid", "",
                FamilyPhotoRules.rowFileWithUuid(names, "11111111-2222-4333-8444-555555555555"));
        eq("reuse nothing for a bad uuid", "", FamilyPhotoRules.rowFileWithUuid(names, "../" + U1));
        eq("reuse nothing for an empty folder", "",
                FamilyPhotoRules.rowFileWithUuid(Collections.<String>emptyList(), U1));
    }

    private static void albumCleanUp() {
        long now = 10L * 3_600_000L;
        long old = now - 2 * 3_600_000L;
        String listed = "familia_" + U1 + ".jpg";
        String removed = "familia_" + U2 + ".jpg";
        String oldPart = "familia_" + U2 + ".jpg.part";
        String u3 = "11111111-2222-4333-8444-555555555555";
        String flying = "familia_" + u3 + ".jpg";
        List<String> names = Arrays.asList(listed, removed, oldPart, flying, "AVOTUGA_" + U2 + ".jpg",
                "AVOTUGA_" + U2 + ".jpg", "foto_familia.jpg", "familia_nieta.jpg", "Familia_" + U2 + ".jpg",
                "familia_" + U2.toUpperCase() + ".jpg");
        Map<String, Long> mt = new HashMap<>();
        for (String n : names) mt.put(n, old);
        Set<String> listedUuids = new HashSet<>(Collections.singletonList(U1));
        Set<String> inFlight = new HashSet<>(Collections.singletonList(flying));
        List<String> stale = FamilyPhotoRules.staleAlbumFiles(names, listedUuids, inFlight, mt, now);
        eq("album stale set", Arrays.asList(removed, oldPart), stale);
        List<String> emptyList = FamilyPhotoRules.staleAlbumFiles(names, new HashSet<>(), new HashSet<>(), mt, now);
        eq("empty album list removes only synced files", Arrays.asList(removed, oldPart, flying, listed),
                sortedCopy(emptyList, Arrays.asList(removed, oldPart, flying, listed)));
        for (String s : emptyList) {
            check("album GC never touches " + s, FamilyPhotoRules.isSyncedAlbumName(s.replace(".part", "")));
        }
        mt.put(oldPart, now - 60_000L);
        check("young album .part kept",
                !FamilyPhotoRules.staleAlbumFiles(names, listedUuids, inFlight, mt, now).contains(oldPart));
    }

    /** got, in the order of want when it holds the same names (so the check ignores order). */
    private static List<String> sortedCopy(List<String> got, List<String> want) {
        return new HashSet<>(got).equals(new HashSet<>(want)) && got.size() == want.size() ? want : got;
    }

    private static String repeat(char c, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append(c);
        return b.toString();
    }

    private static String repeatCp(int cp, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.appendCodePoint(cp);
        return b.toString();
    }
}
