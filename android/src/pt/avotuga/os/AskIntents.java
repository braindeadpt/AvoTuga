package pt.avotuga.os;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * PREGUNTAR: what did the person ask for? Pure Java (no Android), so it is unit-tested on the
 * JVM. Matching works on whole words of the normalized text (lower case, no accents, no
 * punctuation), never on substrings: "ahora" is not "hora" and "a tiempo" is not the weather.
 * The order of the checks matters: a fall or feeling ill first, then calls, then the rest.
 */
final class AskIntents {

    enum Kind {
        HELP, WHERE, CALL, CALL_WHO, TORCH_ON, TORCH_OFF, REPEAT, MEDS, MESSAGES, WEATHER, NEWS,
        SUMMARY, TIME_AND_DATE, TIME, DATE, BATTERY, RADIO, CAPABILITIES, THANKS, GREETING, UNKNOWN
    }

    /** A contact the person may call: index in the phone's list, name and relation as the family wrote them. */
    static final class Person {
        final int index;
        final String name;
        final String relation;

        Person(int index, String name, String relation) {
            this.index = index;
            this.name = name == null ? "" : name;
            this.relation = relation == null ? "" : relation;
        }
    }

    /** What was understood: the kind, the contact for CALL (index, -1 otherwise) and "tomorrow" for WEATHER. */
    static final class Match {
        final Kind kind;
        final int contactIndex;
        final boolean tomorrow;

        Match(Kind kind, int contactIndex, boolean tomorrow) {
            this.kind = kind;
            this.contactIndex = contactIndex;
            this.tomorrow = tomorrow;
        }
    }

    /** Words people add that never change the meaning ("olha", "por favor"...). */
    private static final Set<String> FILLERS = new CopyOnWriteArraySet<>(Arrays.asList(
            "olha", "eh", "ehh", "entao", "pronto", "ora", "venha", "pois", "la", "xiça", "xica"));

    private static final String[] CALL_VERBS = {
            "liga", "ligar", "liga me", "liga lhe", "liga me a", "ligue", "telefona", "telefonar",
            "telefona me", "marca", "marcar", "fala com", "falar com", "poe com", "poe me com",
            "chama", "chamar", "telefona para", "liga para", "ligar para"};

    private static final String[] HELP = {
            "eu cai", "cai", "cai ao chao", "cai no chao", "sinto me mal", "nao me sinto bem",
            "estou mal", "nao estou bem", "sinto me doente", "doi me*", "doem me", "estou a sufocar",
            "nao consigo respirar", "socorro", "emergencia*", "ambulancia", "nao me consigo levantar",
            "nao consigo levantar me", "tonto", "tonta", "estou tonto", "estou tonta", "me sinto tonto",
            "liga ao 112", "112", "urgencia*", "preciso de uma ambulancia"};

    /** Asking for help in general: a named contact to call wins over it ("ajuda-me a ligar à minha filha"). */
    private static final String[] HELP_SOFT = {"ajuda", "ajuda me", "preciso de ajuda", "ajudar me"};

    private static final String[] WHERE = {
            "onde estou", "perdi me", "estou perdido", "estou perdida", "nao sei onde estou",
            "onde me encontro", "em que rua estou", "que rua e esta", "onde e a minha casa",
            "nao sei onde e a minha casa", "onde fica a minha casa", "estou desorientado", "estou desorientada"};

    private AskIntents() {}

    /** Adds a word that never changes the meaning (normalized form: lower case, no accents). */
    static void addFiller(String word) {
        if (word != null && !word.trim().isEmpty()) FILLERS.add(word.trim().toLowerCase(Locale.ROOT));
    }

    // ---- Normalizing ----

    /** Lower case, accents and ñ folded ("año" -> "ano"), punctuation dropped, fillers removed. */
    static String normalize(String raw) {
        if (raw == null) return "";
        String s = Normalizer.normalize(raw.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replaceAll("[^a-z0-9 ]+", " ")
                .replaceAll("\\b(se faz favor|por favor|faz favor|fazia favor)\\b", " ")
                .trim();
        List<String> kept = new ArrayList<>();
        for (String w : s.split("\\s+")) {
            if (!w.isEmpty() && !FILLERS.contains(w)) kept.add(w);
        }
        return String.join(" ", kept);
    }

    static List<String> tokens(String normalized) {
        if (normalized.isEmpty()) return Collections.emptyList();
        return Arrays.asList(normalized.split(" "));
    }

    /**
     * True when the phrase's words appear one after another. A word ending in "*" matches any word
     * starting with it ("llov*" matches "llovera").
     */
    static boolean hasPhrase(List<String> words, String phrase) {
        String[] p = phrase.split(" ");
        for (int i = 0; i + p.length <= words.size(); i++) {
            boolean all = true;
            for (int j = 0; j < p.length && all; j++) all = wordMatches(words.get(i + j), p[j]);
            if (all) return true;
        }
        return false;
    }

    private static boolean wordMatches(String word, String pattern) {
        if (pattern.endsWith("*")) return word.startsWith(pattern.substring(0, pattern.length() - 1));
        return word.equals(pattern);
    }

    static boolean hasAny(List<String> words, String... phrases) {
        for (String p : phrases) if (hasPhrase(words, p)) return true;
        return false;
    }

    // ---- Matching ----

    static Match match(String utterance, List<Person> people) {
        List<String> w = tokens(normalize(utterance));
        if (w.isEmpty()) return simple(Kind.UNKNOWN);
        if (hasAny(w, WHERE)) return simple(Kind.WHERE);
        boolean callVerb = hasAny(w, CALL_VERBS);
        int who = findPerson(w, people);
        // Help shows two giant buttons (a named contact, or the first one, and 112); nothing is automatic.
        if (hasAny(w, HELP)) return new Match(Kind.HELP, who, false);
        // Torch before calls: in Portuguese "liga a lanterna" would otherwise hit the call verb "liga".
        Kind torch = torchKind(w);
        if (torch != null) return simple(torch);
        if (callVerb) return who >= 0 ? new Match(Kind.CALL, who, false) : simple(Kind.CALL_WHO);
        if (hasAny(w, HELP_SOFT)) return new Match(Kind.HELP, who, false);
        if (isRepeat(w)) return simple(Kind.REPEAT);
        if (hasAny(w, "comprimido*", "medicament*", "remedio*", "pilula*", "xarope", "sintrom", "tomei",
                "ja tomei", "tomar", "tenho de tomar", "tenho que tomar", "tenho tomar")) {
            return simple(Kind.MEDS);
        }
        if (hasAny(w, "mensag*", "sms", "chamada perdida", "chamadas perdidas", "quem me ligou",
                "ligou me", "ligaram me", "nao atendida*", "aviso*", "whatsapp")) {
            return simple(Kind.MESSAGES);
        }
        if (isWeather(w)) return new Match(Kind.WEATHER, -1, isTomorrow(w));
        if (hasAny(w, "noticia*", "jornal", "jornais", "titulares", "telejornal", "atualidade", "que se passa",
                "que passa no mundo", "que passa em portugal", "que aconteceu", "o que aconteceu")) {
            return simple(Kind.NEWS);
        }
        if (hasAny(w, "bom dia", "boa tarde", "boa noite", "resumo", "que tenho hoje", "que ha hoje",
                "como vai o dia", "o meu dia", "que faco hoje", "o que faco hoje")) {
            return simple(Kind.SUMMARY);
        }
        boolean time = hasAny(w, "hora", "horas", "que horas", "horas sao", "sao que horas");
        boolean date = hasAny(w, "que dia", "dia e hoje", "a quantos estamos", "em que dia estamos", "data",
                "que data", "que mes", "em que mes", "que ano", "em que ano", "feriado", "dia da semana");
        if (time && date) return simple(Kind.TIME_AND_DATE);
        if (time) return simple(Kind.TIME);
        if (date) return simple(Kind.DATE);
        if (hasAny(w, "bateria", "carga", "carregar", "carregado", "carregada", "pilha")) return simple(Kind.BATTERY);
        if (hasAny(w, "radio", "estacao", "antena", "tsf", "renascenca", "radio comercial", "radio renascenca",
                "antena 1", "antena um")) {
            return simple(Kind.RADIO);
        }
        if (hasAny(w, "que posso pedir", "que podes fazer", "que sabes fazer", "que sabes", "para que serves",
                "como funciona", "como funciona isto", "como te uso", "que te peco", "que te posso pedir",
                "o que fazes", "o que e que fazes")) {
            return simple(Kind.CAPABILITIES);
        }
        if (hasAny(w, "obrigado", "obrigada", "muito obrigado", "muito obrigada")) return simple(Kind.THANKS);
        if (hasAny(w, "ola", "boas")) return simple(Kind.GREETING);
        return simple(Kind.UNKNOWN);
    }

    private static Match simple(Kind k) {
        return new Match(k, -1, false);
    }

    private static Kind torchKind(List<String> w) {
        boolean torch = hasAny(w, "lanterna", "lanternas");
        boolean light = hasAny(w, "luz", "luzes");
        boolean off = hasAny(w, "apaga*", "tira*", "desliga*");
        // No "liga*" here: «liga a Luz» may be a call to a person named Luz — calls win that phrasing.
        boolean on = hasAny(w, "acende*", "poe", "poe me", "da me", "preciso", "acende me", "da");
        if (torch) return off ? Kind.TORCH_OFF : Kind.TORCH_ON;
        if (light && off) return Kind.TORCH_OFF;
        if (light && on) return Kind.TORCH_ON;
        return null;
    }

    private static boolean isRepeat(List<String> w) {
        return hasAny(w, "repete", "repete o", "repete me", "repetir", "podes repetir", "pode repetir", "outra vez",
                "mais devagar", "mais alto", "nao percebi", "nao te percebo", "nao entendi", "nao te entendo",
                "nao te ouvi", "nao te ouco", "como disseste", "que disseste", "o que disseste", "que disse",
                "como e que e");
    }

    private static boolean isWeather(List<String> w) {
        if (hasAny(w, "chov*", "chuva", "chuve*", "guarda chuva", "casaco", "agasalho", "frio", "calor",
                "temperatura", "graus", "neva", "nevar*", "neve", "trovoada", "tormenta", "vento", "que tempo",
                "o tempo", "tempo faz", "tempo vai", "vai estar", "vai fazer", "esta bom", "faz sol",
                "esta sol", "vai chover", "como esta o tempo")) {
            return !hasAny(w, "a tempo", "quanto tempo", "muito tempo", "pouco tempo", "ao tempo", "tempo livre",
                    "ha muito", "ha pouco") || hasAny(w, "chov*", "chuva", "guarda chuva", "frio", "calor");
        }
        return hasAny(w, "tempo") && !hasAny(w, "a tempo", "quanto tempo", "muito tempo", "pouco tempo",
                "ao tempo", "tempo livre");
    }

    /** "amanhã" (normalized "amanha") as the day after — in Portuguese distinct from "manhã" (morning). */
    private static boolean isTomorrow(List<String> w) {
        return hasPhrase(w, "amanha");
    }

    // ---- Who to call ----

    /** Index of the contact the words name (by name or relation, forgiving small speech errors), or -1. */
    static int findPerson(List<String> words, List<Person> people) {
        int best = -1;
        int bestScore = 0;
        for (Person p : people) {
            int score = Math.max(scoreWords(words, p.name), scoreWords(words, p.relation));
            if (score > bestScore) {
                bestScore = score;
                best = p.index;
            }
        }
        return best;
    }

    /** 2 = a word of the label heard exactly, 1 = heard with a small error, 0 = not heard. */
    private static int scoreWords(List<String> words, String label) {
        int score = 0;
        for (String part : tokens(normalize(label))) {
            if (part.length() < 3 || "com".equals(part) || "aos".equals(part) || "das".equals(part)
                    || "dos".equals(part) || "para".equals(part)) continue;
            String stem = singular(part);
            for (String w : words) {
                String ws = singular(w);
                if (ws.equals(stem)) return 2;
                if (stem.length() >= 4 && Math.abs(ws.length() - stem.length()) <= 1
                        && distance(ws, stem) <= (stem.length() >= 7 ? 2 : 1)) score = 1;
            }
        }
        return score;
    }

    /** "hijos" -> "hijo", "nietas" -> "nieta": the family often writes the relation in plural. */
    private static String singular(String w) {
        return w.length() > 4 && w.endsWith("s") ? w.substring(0, w.length() - 1) : w;
    }

    /** Levenshtein distance (short words only). */
    static int distance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }
}
