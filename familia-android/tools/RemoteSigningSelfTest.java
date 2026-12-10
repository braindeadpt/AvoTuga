package pt.avotuga.familia;

/**
 * JVM self-test of RemoteSigning against the two test vectors of docs/REMOTE_ORDERS.md §2
 * (elder "demo", code ABCD-EFGH-JKLM-NPQR, issued_at 1765200000000).
 *
 *   bash familia-android/tools/remote_signing_selftest.sh
 *
 * Exit code 0 = every check passed.
 */
public final class RemoteSigningSelfTest {
    private RemoteSigningSelfTest() {}

    private static int failures;

    public static void main(String[] args) {
        String code = RemoteSigning.normalizeCode("abcd-efgh jklm-npqr");
        check("normalize", "ABCDEFGHJKLMNPQR", code);
        check("invalid letter O", null, RemoteSigning.normalizeCode("ABCD-EFGH-JKLM-NPQO"));
        check("too short", null, RemoteSigning.normalizeCode("ABCD-EFGH-JKLM"));
        check("display", "ABCD-EFGH-JKLM-NPQR", RemoteSigning.displayCode(code));

        check("vector 1 open_app", "oxCsDrJwBaMuhI6K35nyYlPWWMcVPuKwtBUYRSP1SGE=",
                RemoteSigning.sign(code, "3f2b8c1e-5d6a-4b7c-9e8f-0a1b2c3d4e5f", "demo", "open_app",
                        "com.google.android.youtube", "", "{}", 1765200000000L));
        String args2 = RemoteSigning.argsJson("emoji", "📻");
        check("args json", "{\"emoji\":\"📻\"}", args2);
        check("vector 2 add_button", "5nyvQizqQy54zEgYYU5UlOwuxwWd7TJVPy4uiCv4qnI=",
                RemoteSigning.sign(code, "9a8b7c6d-1111-2222-3333-444455556666", "demo", "add_button",
                        "https://www.rtve.es/play/radio/", "RADIO NACIONAL", args2, 1765200000000L));

        check("args order", "{\"url\":\"https://x.es/\",\"label\":\"RADIO\",\"add_button\":true}",
                RemoteSigning.argsJson("url", "https://x.es/", "label", "RADIO", "add_button", true));
        check("null skipped", "{\"add_button\":false}",
                RemoteSigning.argsJson("label", null, "add_button", false));
        check("empty args", "{}", RemoteSigning.argsJson());
        check("escape", "{\"k\":\"a\\\"b\\\\c\\n\"}", RemoteSigning.argsJson("k", "a\"b\\c\n"));
        String id = RemoteSigning.newId();
        check("uuid v4", true, id.matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"));
        check("one line", "Abre la radio y pon RNE", RemoteSigning.oneLine("  Abre la radio\n y   pon RNE ", 300));
        check("cut", "ABCDEFGHIJKLMNOPQR", RemoteSigning.oneLine("ABCDEFGHIJKLMNOPQRSTUV", 18));

        System.out.println(failures == 0 ? "ALL OK" : failures + " FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }

    private static void check(String name, Object expected, Object got) {
        boolean ok = expected == null ? got == null : expected.equals(got);
        if (!ok) failures++;
        System.out.println((ok ? "OK   " : "BAD  ") + name + (ok ? "" : "  expected=" + expected + " got=" + got));
    }
}
