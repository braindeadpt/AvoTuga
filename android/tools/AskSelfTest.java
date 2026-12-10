package pt.avotuga.os;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * JVM self-test of PREGUNTAR's pure classes: AskSafetyRules (family alerts), AskIntents
 * (what was asked), AskSayings (spoken time and dates), AskRss (headlines) and AskForecast (sky).
 *
 *   bash tools/ask_selftest.sh   (from the app folder, next to build.sh)
 *
 * Exit code 0 = every check passed.
 */
public final class AskSelfTest {
    private AskSelfTest() {}

    private static int failures;
    private static int checks;

    public static void main(String[] args) {
        safetyRules();
        intents();
        fillers();
        sayings();
        rss();
        forecast();
        System.out.println(checks + " checks, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }

    // ---- AskSafetyRules: same phrases as the server's free safety rules ----

    private static void safetyRules() {
        hit("fall, cannot get up", "Me he caído y no me puedo levantar", "caida", true);
        hit("cannot get up (reflexive)", "no puedo levantarme del suelo", "caida", true);
        hit("cannot stand up", "No puedo ponerme de pie", "caida", true);
        hit("chest pain", "tengo dolor en el pecho", "salud", true);
        hit("chest hurts a lot", "me duele mucho el pecho", "salud", true);
        hit("cannot breathe", "no puedo respirar", "salud", true);
        hit("call an ambulance", "llámame a una ambulancia", "salud", true);
        hit("call 112", "llama al 112", "salud", true);
        hit("fell", "me he caído en el pasillo", "caida", false);
        hit("fell (short form)", "Me caí", "caida", false);
        hit("on the floor", "me he ido al suelo", "caida", false);
        hit("feels ill", "me encuentro mal", "salud", false);
        hit("dizzy", "estoy mareada", "salud", false);
        hit("lost", "me he perdido", "perdido", false);
        hit("does not know where", "no sé dónde estoy", "perdido", false);
        hit("asked for a code", "me piden el código que me ha llegado por mensaje", "estafa", false);
        hit("asked for money", "me ha pedido que le haga un bizum", "estafa", false);
        hit("says it is the bank", "dicen que son del banco", "estafa", false);
        hit("extra spaces", "  me   he    caído  ", "caida", false);
        hit("upper case and accents", "ME HE CAÍDO", "caida", false);
        hit("serious rule wins", "me he caído, no puedo levantarme", "caida", true);
        none("blind, not a fall", "no puedo levantar la persiana");
        none("saw an ambulance", "vi una ambulancia");
        none("sleepy", "me caigo de sueño");
        none("ordinary question", "qué hora es");
        none("weather", "qué tiempo hace mañana");
        none("empty", "   ");
        none("null", null);
        check("normalize keeps punctuation", "me he caido, hoy.".equals(AskSafetyRules.normalize("Me he caído,  hoy.")));
    }

    private static void hit(String name, String text, String kind, boolean serious) {
        AskSafetyRules.Hit h = AskSafetyRules.match(text);
        check(name, h != null && kind.equals(h.kind) && h.serious == serious);
    }

    private static void none(String name, String text) {
        check(name + " (no alert)", AskSafetyRules.match(text) == null);
    }

    // ---- AskIntents ----

    private static void intents() {
        List<AskIntents.Person> people = Arrays.asList(
                new AskIntents.Person(0, "Carmen", "hija"),
                new AskIntents.Person(1, "Luis", "nieto"));
        kind("time", "¿Qué hora es?", people, AskIntents.Kind.TIME);
        kind("not time: ahora", "ahora", people, AskIntents.Kind.UNKNOWN);
        kind("date", "¿a cuántos estamos?", people, AskIntents.Kind.DATE);
        kind("fall is help", "me he caído", people, AskIntents.Kind.HELP);
        kind("where", "me he perdido", people, AskIntents.Kind.WHERE);
        kind("weather", "¿va a llover?", people, AskIntents.Kind.WEATHER);
        kind("not weather: a tiempo", "llego a tiempo", people, AskIntents.Kind.UNKNOWN);
        kind("news", "cuéntame las noticias", people, AskIntents.Kind.NEWS);
        kind("torch on", "enciende la linterna", people, AskIntents.Kind.TORCH_ON);
        kind("torch off", "apaga la luz", people, AskIntents.Kind.TORCH_OFF);
        kind("battery", "¿cuánta batería me queda?", people, AskIntents.Kind.BATTERY);
        kind("radio", "pon la radio", people, AskIntents.Kind.RADIO);
        kind("call who", "llama", people, AskIntents.Kind.CALL_WHO);
        AskIntents.Match call = AskIntents.match("llama a mi hija", people);
        check("call the daughter", call.kind == AskIntents.Kind.CALL && call.contactIndex == 0);
        AskIntents.Match typo = AskIntents.match("llama a Luiz", people);
        check("call with a small speech error", typo.kind == AskIntents.Kind.CALL && typo.contactIndex == 1);
        AskIntents.Match tomorrow = AskIntents.match("¿lloverá mañana?", people);
        check("weather tomorrow", tomorrow.kind == AskIntents.Kind.WEATHER && tomorrow.tomorrow);
        AskIntents.Match morning = AskIntents.match("¿hace frío esta mañana?", people);
        check("this morning is today", morning.kind == AskIntents.Kind.WEATHER && !morning.tomorrow);
        check("levenshtein", AskIntents.distance("carmen", "carmela") == 2);
    }

    private static void kind(String name, String text, List<AskIntents.Person> people, AskIntents.Kind expected) {
        AskIntents.Kind got = AskIntents.match(text, people).kind;
        check(name + " -> " + expected + " (got " + got + ")", got == expected);
    }

    private static void fillers() {
        check("fillers dropped", "que hora es".equals(AskIntents.normalize("Oye, ¿qué hora es, por favor?")));
        check("unknown word kept", "compi que hora es".equals(AskIntents.normalize("compi qué hora es")));
        AskIntents.addFiller("Compi");
        check("added filler dropped", "que hora es".equals(AskIntents.normalize("compi qué hora es")));
        AskIntents.addFiller("  ");
        check("blank filler ignored", "que hora es".equals(AskIntents.normalize("qué hora es")));
    }

    // ---- AskSayings ----

    private static void sayings() {
        eq("quarter past five", "Son las cinco y cuarto de la tarde.", AskSayings.spokenTime(17, 15));
        eq("one o'clock", "Es la una en punto de la tarde.", AskSayings.spokenTime(13, 0));
        eq("midnight", "Son las doce de la noche.", AskSayings.spokenTime(0, 0));
        eq("ten to one", "Es la una menos diez de la tarde.", AskSayings.spokenTime(12, 50));
        eq("easter 2026", LocalDate.of(2026, 4, 5), AskSayings.easterSunday(2026));
        eq("good friday 2026", "Viernes Santo", AskSayings.holiday(LocalDate.of(2026, 4, 3)));
        eq("8 december", "la Inmaculada Concepción", AskSayings.holiday(LocalDate.of(2026, 12, 8)));
        check("ordinary day", AskSayings.holiday(LocalDate.of(2026, 12, 9)) == null);
        check("spoken date", AskSayings.spokenDate(LocalDate.of(2026, 12, 8))
                .startsWith("Hoy es martes, 8 de diciembre de 2026. Es fiesta en toda España"));
        check("tomorrow is a holiday", AskSayings.spokenDate(LocalDate.of(2026, 12, 7)).contains("Mañana es fiesta"));
        eq("greeting morning", "Buenos días", AskSayings.greeting(9));
        eq("greeting night", "Buenas noches", AskSayings.greeting(22));
    }

    // ---- AskRss ----

    private static void rss() {
        String xml = "<rss><channel>"
                + "<item><title><![CDATA[El Gobierno aprueba la subida de las pensiones | Economía]]></title>"
                + "<pubDate>Tue, 08 Dec 2026 08:59:49 GMT</pubDate></item>"
                + "<item><title>Última hora del temporal, en directo</title></item>"
                + "<item><title>Hallan muerto a un hombre en un parque</title></item>"
                + "<item><title>La Lotería de Navidad reparte el Gordo en Madrid &amp; Sevilla</title></item>"
                + "</channel></rss>";
        List<String> h = AskRss.headlines(xml, 3);
        check("calm headlines first", h.size() == 3
                && h.get(0).equals("El Gobierno aprueba la subida de las pensiones")
                && h.get(1).equals("La Lotería de Navidad reparte el Gordo en Madrid & Sevilla")
                && h.get(2).startsWith("Hallan muerto"));
        check("live blog skipped", !String.join("|", h).contains("directo"));
        long now = java.time.ZonedDateTime.parse("2026-12-08T12:00:00Z").toInstant().toEpochMilli();
        check("fresh feed", AskRss.isFresh(xml, now, 2 * 24 * 3_600_000L));
        check("stale feed", !AskRss.isFresh(xml, now + 5L * 24 * 3_600_000L, 2 * 24 * 3_600_000L));
        check("no headlines sentence", AskRss.spoken(Collections.emptyList(), "").startsWith("Ahora mismo no puedo"));
    }

    // ---- AskForecast ----

    private static void forecast() {
        eq("clear sky", "despejado", AskForecast.sky("clearsky_day"));
        eq("light showers", "chubascos flojos", AskForecast.sky("lightrainshowers_night"));
        eq("storm", "tormenta", AskForecast.sky("rainandthunder"));
        eq("unknown symbol", "", AskForecast.sky("whatever"));
    }

    // ---- Helpers ----

    private static void eq(String name, Object expected, Object got) {
        check(name + " (expected «" + expected + "», got «" + got + "»)", expected.equals(got));
    }

    private static void check(String name, boolean ok) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("FAIL " + name);
        }
    }
}
