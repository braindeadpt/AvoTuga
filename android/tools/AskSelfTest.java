package pt.avotuga.os;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * JVM self-test of PERGUNTAR's pure classes: AskSafetyRules (family alerts), AskIntents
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
        hit("fall, cannot get up", "Caí e não me consigo levantar", "caida", true);
        hit("cannot get up (split reflexive)", "não consigo levantar-me do chão", "caida", true);
        hit("cannot stand up", "Não consigo pôr-me de pé", "caida", true);
        hit("chest pain", "tenho dor no peito", "salud", true);
        hit("chest hurts a lot", "dói-me muito o peito", "salud", true);
        hit("cannot breathe", "não consigo respirar", "salud", true);
        hit("need an ambulance", "preciso de uma ambulância", "salud", true);
        hit("call 112", "liga ao 112", "salud", true);
        hit("fell", "caí no corredor", "caida", false);
        hit("fell (short form)", "Eu caí", "caida", false);
        hit("fell to the floor", "caí ao chão", "caida", false);
        hit("feels ill", "sinto-me mal", "salud", false);
        hit("dizzy", "estou tonta", "salud", false);
        hit("lost", "perdi-me", "perdido", false);
        hit("does not know where", "não sei onde estou", "perdido", false);
        hit("asked for a code", "estão a pedir-me o código que me chegou por mensagem", "estafa", false);
        hit("asked for money", "pediram-me que fizesse um mbway", "estafa", false);
        hit("says it is the bank", "dizem que são do banco", "estafa", false);
        hit("extra spaces", "  eu   caí  ", "caida", false);
        hit("upper case and accents", "EU CAÍ", "caida", false);
        hit("serious rule wins", "caí, não me consigo levantar", "caida", true);
        none("blind, not a fall", "não consigo levantar a persiana");
        none("saw an ambulance", "vi uma ambulância");
        none("sleepy", "estou a cair de sono");
        none("ordinary question", "que horas são");
        none("weather", "que tempo faz amanhã");
        none("empty", "   ");
        none("null", null);
        check("normalize keeps punctuation", "eu cai, hoje.".equals(AskSafetyRules.normalize("Eu caí,  hoje.")));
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
                new AskIntents.Person(0, "Carmen", "filha"),
                new AskIntents.Person(1, "Luis", "neto"));
        kind("time", "Que horas são?", people, AskIntents.Kind.TIME);
        kind("not time: agora", "agora", people, AskIntents.Kind.UNKNOWN);
        kind("date", "a quantos estamos?", people, AskIntents.Kind.DATE);
        kind("fall is help", "eu caí", people, AskIntents.Kind.HELP);
        kind("where", "perdi-me", people, AskIntents.Kind.WHERE);
        kind("weather", "vai chover?", people, AskIntents.Kind.WEATHER);
        kind("not weather: a tempo", "chego a tempo", people, AskIntents.Kind.UNKNOWN);
        kind("news", "conta-me as notícias", people, AskIntents.Kind.NEWS);
        kind("torch on", "acende a lanterna", people, AskIntents.Kind.TORCH_ON);
        kind("torch on: liga", "liga a lanterna", people, AskIntents.Kind.TORCH_ON);
        kind("torch off", "apaga a luz", people, AskIntents.Kind.TORCH_OFF);
        kind("battery", "quanta bateria tenho?", people, AskIntents.Kind.BATTERY);
        kind("radio", "põe a rádio", people, AskIntents.Kind.RADIO);
        kind("call who", "liga", people, AskIntents.Kind.CALL_WHO);
        AskIntents.Match call = AskIntents.match("liga à minha filha", people);
        check("call the daughter", call.kind == AskIntents.Kind.CALL && call.contactIndex == 0);
        AskIntents.Match typo = AskIntents.match("liga ao Luiz", people);
        check("call with a small speech error", typo.kind == AskIntents.Kind.CALL && typo.contactIndex == 1);
        AskIntents.Match luz = AskIntents.match("liga à Luz", Arrays.asList(
                new AskIntents.Person(0, "Luz", "vizinha")));
        check("call a person named Luz (not the torch)", luz.kind == AskIntents.Kind.CALL && luz.contactIndex == 0);
        AskIntents.Match tomorrow = AskIntents.match("vai chover amanhã?", people);
        check("weather tomorrow", tomorrow.kind == AskIntents.Kind.WEATHER && tomorrow.tomorrow);
        AskIntents.Match morning = AskIntents.match("está frio esta manhã?", people);
        check("this morning is today", morning.kind == AskIntents.Kind.WEATHER && !morning.tomorrow);
        check("levenshtein", AskIntents.distance("carmen", "carmela") == 2);
    }

    private static void kind(String name, String text, List<AskIntents.Person> people, AskIntents.Kind expected) {
        AskIntents.Kind got = AskIntents.match(text, people).kind;
        check(name + " -> " + expected + " (got " + got + ")", got == expected);
    }

    private static void fillers() {
        check("fillers dropped", "que horas sao".equals(AskIntents.normalize("Olha, que horas são, por favor?")));
        check("se faz favor dropped", "que horas sao".equals(AskIntents.normalize("que horas são, se faz favor?")));
        check("unknown word kept", "oinc que horas sao".equals(AskIntents.normalize("oinc que horas são")));
        AskIntents.addFiller("oinc");
        check("added filler dropped", "que horas sao".equals(AskIntents.normalize("oinc que horas são")));
        AskIntents.addFiller("  ");
        check("blank filler ignored", "que horas sao".equals(AskIntents.normalize("que horas são")));
    }

    // ---- AskSayings ----

    private static void sayings() {
        eq("quarter past five", "São cinco e um quarto da tarde.", AskSayings.spokenTime(17, 15));
        eq("one o'clock", "É uma em ponto da tarde.", AskSayings.spokenTime(13, 0));
        eq("midnight", "São doze da noite.", AskSayings.spokenTime(0, 0));
        eq("ten to one", "É uma menos dez da tarde.", AskSayings.spokenTime(12, 50));
        eq("half past three", "São três e meia da madrugada.", AskSayings.spokenTime(3, 30));
        eq("easter 2026", LocalDate.of(2026, 4, 5), AskSayings.easterSunday(2026));
        eq("good friday 2026", "a Sexta-feira Santa", AskSayings.holiday(LocalDate.of(2026, 4, 3)));
        eq("corpus christi 2026", "o Corpo de Deus", AskSayings.holiday(LocalDate.of(2026, 6, 4)));
        eq("25 april", "o 25 de Abril, Dia da Liberdade", AskSayings.holiday(LocalDate.of(2026, 4, 25)));
        eq("1 december", "a Restauração da Independência", AskSayings.holiday(LocalDate.of(2026, 12, 1)));
        eq("8 december", "a Imaculada Conceição", AskSayings.holiday(LocalDate.of(2026, 12, 8)));
        check("ordinary day", AskSayings.holiday(LocalDate.of(2026, 12, 9)) == null);
        check("spoken date", AskSayings.spokenDate(LocalDate.of(2026, 12, 8))
                .startsWith("Hoje é terça-feira, 8 de dezembro de 2026. É feriado nacional"));
        check("tomorrow is a holiday", AskSayings.spokenDate(LocalDate.of(2026, 12, 7)).contains("Amanhã é feriado"));
        eq("greeting morning", "Bom dia", AskSayings.greeting(9));
        eq("greeting afternoon", "Boa tarde", AskSayings.greeting(15));
        eq("greeting night", "Boa noite", AskSayings.greeting(22));
    }

    // ---- AskRss ----

    private static void rss() {
        String xml = "<rss><channel>"
                + "<item><title><![CDATA[Governo aprova subida das pensões | Economia]]></title>"
                + "<pubDate>Tue, 08 Dec 2026 08:59:49 GMT</pubDate></item>"
                + "<item><title>Última hora do temporal, em direto</title></item>"
                + "<item><title>Homem encontrado morto num parque</title></item>"
                + "<item><title>Euromilhões sai em Lisboa &amp; Porto</title></item>"
                + "</channel></rss>";
        List<String> h = AskRss.headlines(xml, 3);
        check("calm headlines first", h.size() == 3
                && h.get(0).equals("Governo aprova subida das pensões")
                && h.get(1).equals("Euromilhões sai em Lisboa & Porto")
                && h.get(2).startsWith("Homem encontrado"));
        check("live blog skipped", !String.join("|", h).contains("direto"));
        long now = java.time.ZonedDateTime.parse("2026-12-08T12:00:00Z").toInstant().toEpochMilli();
        check("fresh feed", AskRss.isFresh(xml, now, 2 * 24 * 3_600_000L));
        check("stale feed", !AskRss.isFresh(xml, now + 5L * 24 * 3_600_000L, 2 * 24 * 3_600_000L));
        check("no headlines sentence", AskRss.spoken(Collections.emptyList(), "").startsWith("Agora não consigo"));
    }

    // ---- AskForecast ----

    private static void forecast() {
        eq("clear sky", "céu limpo", AskForecast.sky("clearsky_day"));
        eq("light showers", "aguaceiros fracos", AskForecast.sky("lightrainshowers_night"));
        eq("storm", "trovoada", AskForecast.sky("rainandthunder"));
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
