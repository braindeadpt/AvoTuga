package pt.avotuga.os;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Which safety situation a phrase describes, if any: a fall, feeling ill, being lost or someone
 * asking for money or codes. Pure Java (no Android), so it is unit-tested on the JVM.
 *
 * The rules run in order on lower-case text without accents (punctuation and extra words are
 * kept), and the first match wins. Serious ones come first and stay reflexive or explicit
 * requests: "no puedo levantar la persiana", "vi una ambulancia" and "me caigo de sueño" match
 * nothing. Only the kind and whether it is serious are kept; the alert sentence is the cloud's.
 */
final class AskSafetyRules {

    /** A matched rule: kind is caida, salud, perdido or estafa. */
    static final class Hit {
        final String kind;
        final boolean serious;

        Hit(String kind, boolean serious) {
            this.kind = kind;
            this.serious = serious;
        }
    }

    private static final class Rule {
        final String kind;
        final boolean serious;
        final Pattern pattern;

        Rule(String kind, boolean serious, String regex) {
            this.kind = kind;
            this.serious = serious;
            this.pattern = Pattern.compile(regex);
        }
    }

    private static final Rule[] RULES = {
            new Rule("caida", true, "nao me consigo levantar|nao consigo levantar[ -]me|nao consigo por[ -]me de pe"
                    + "|nao me consigo por de pe"),
            new Rule("salud", true, "dor (no|de) peito|doi[ -]me (muito )?o peito|nao consigo respirar"
                    + "|(chama|liga|ligue|pede|preciso)([ -]me)? (de )?(uma )?ambulancia|liga[ -]me (ao|para) 112"
                    + "|(liga|ligue) (ao|para) (o )?112"),
            new Rule("caida", false, "eu cai|cai\\b|fui ao chao|cai ao chao|cai no chao"),
            new Rule("salud", false, "sinto[ -]me (muito )?mal|me sinto mal|estou tont|ando tont"
                    + "|estou mal dispost|sinto[ -]me mal dispost"),
            new Rule("perdido", false, "estou perdid|perdi[ -]me|nao sei onde estou|nao sei voltar para casa"
                    + "|nao sei o caminho de casa"),
            new Rule("estafa", false, "((me (pedem|pede|pediram|pediu|pedir|estao a pedir|esta a pedir))"
                    + "|((pedem|pede|pediram|pediu|pedir)[ -]me)|(estao|esta) a pedir[ -]me).{0,40}"
                    + "(codigo|pin|palavra passe|password|dinheiro|cartao|dados|mbway|mb way|multibanco|transferencia)"
                    + "|diz(em)? que (e|sao) (do|da) (banco|policia|financas|seguranca social)"),
    };

    private AskSafetyRules() {}

    /** Lower case, accents removed (NFD without combining marks), runs of whitespace as one space. */
    static String normalize(String text) {
        if (text == null) return "";
        return Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("[\\u0300-\\u036f]", "")
                .replaceAll("\\s+", " ");
    }

    /** The first matching rule for what she said, or null. */
    static Hit match(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        String t = normalize(text);
        for (Rule r : RULES) {
            if (r.pattern.matcher(t).find()) return new Hit(r.kind, r.serious);
        }
        return null;
    }
}
