package pt.avotuga.os;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PREGUNTAR: headlines from a free Spanish RSS feed, titles only (no links, no bodies), cleaned
 * up to be read aloud slowly. Pure Java so it is unit-tested on the JVM.
 *
 * Headlines about killings, shootings and the like are skipped while there are enough others:
 * this is someone of 85 asking what is new before breakfast, not a newsroom.
 */
final class AskRss {
    private static final Pattern ITEM = Pattern.compile("<item[\\s>].*?</item>", Pattern.DOTALL);
    private static final Pattern TITLE = Pattern.compile("<title[^>]*>(.*?)</title>", Pattern.DOTALL);
    private static final Pattern PUB_DATE = Pattern.compile("<pubDate>\\s*([^<]+?)\\s*</pubDate>");
    private static final Pattern NUMERIC_ENTITY = Pattern.compile("&#(x?)([0-9a-fA-F]+);");
    private static final String[] GRIM = {"mort", "morreu", "assassin", "esfaque", "tiroteio", "cadáver", "cadaver",
            "violac", "violad", "matou", "mata ", "degol", "decapit", "suicid", "atentado", "massacre", "crime",
            "homicid"};
    /** Longest headline read out; longer ones are cut at a word boundary. */
    static final int MAX_TITLE_CHARS = 140;

    private AskRss() {}

    /**
     * True when the newest item is at most maxAgeMs old (a feed can stop updating and keep
     * serving years-old news: RTVE's temas_noticias.xml was frozen in June 2022 on 2026-12-08).
     * A feed without readable dates counts as fresh.
     */
    static boolean isFresh(String xml, long nowMs, long maxAgeMs) {
        long newest = newestMs(xml);
        return newest < 0 || nowMs - newest <= maxAgeMs;
    }

    /** Newest RSS pubDate (RFC 1123, e.g. "Tue, 08 Dec 2026 08:59:49 GMT") in epoch ms, or -1. */
    static long newestMs(String xml) {
        if (xml == null) return -1;
        long newest = -1;
        Matcher m = PUB_DATE.matcher(xml);
        while (m.find()) {
            try {
                long t = ZonedDateTime.parse(m.group(1), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli();
                newest = Math.max(newest, t);
            } catch (DateTimeParseException ignored) {
                // an odd date on one item: the others decide
            }
        }
        return newest;
    }

    /** Up to {@code max} clean titles, calm ones first, in feed order. */
    static List<String> headlines(String xml, int max) {
        List<String> calm = new ArrayList<>();
        List<String> grim = new ArrayList<>();
        if (xml == null) return calm;
        Matcher items = ITEM.matcher(xml);
        while (items.find() && calm.size() < max) {
            Matcher t = TITLE.matcher(items.group());
            if (!t.find()) continue;
            String title = clean(t.group(1));
            if (title.length() < 12 || isLiveBlog(title) || calm.contains(title) || grim.contains(title)) continue;
            (isGrim(title) ? grim : calm).add(title);
        }
        List<String> out = new ArrayList<>(calm);
        for (String g : grim) {
            if (out.size() >= max) break;
            out.add(g);
        }
        return out.size() > max ? out.subList(0, max) : out;
    }

    /** CDATA, tags and entities out; " | Section" and " - Source" tails cut; long titles shortened. */
    static String clean(String raw) {
        String s = raw.replace("<![CDATA[", "").replace("]]>", "");
        s = s.replaceAll("<[^>]+>", " ");
        s = unescape(s).replaceAll("\\s+", " ").trim();
        int bar = s.indexOf(" | ");
        if (bar > 20) s = s.substring(0, bar);
        if (s.length() > MAX_TITLE_CHARS) {
            int cut = s.lastIndexOf(' ', MAX_TITLE_CHARS);
            s = s.substring(0, cut > 40 ? cut : MAX_TITLE_CHARS);
        }
        while (s.endsWith(".") || s.endsWith(":") || s.endsWith(",")) s = s.substring(0, s.length() - 1);
        return s.trim();
    }

    static String unescape(String s) {
        String out = s.replace("&quot;", "\"").replace("&apos;", "'").replace("&#039;", "'")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
                .replace("&laquo;", "«").replace("&raquo;", "»").replace("&ldquo;", "“").replace("&rdquo;", "”");
        Matcher m = NUMERIC_ENTITY.matcher(out);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int code;
            try {
                code = Integer.parseInt(m.group(2), m.group(1).isEmpty() ? 10 : 16);
            } catch (NumberFormatException e) {
                code = ' ';
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(new String(Character.toChars(code))));
        }
        m.appendTail(sb);
        return sb.toString().replace("&amp;", "&");
    }

    private static boolean isLiveBlog(String t) {
        String low = t.toLowerCase(Locale.ROOT);
        return low.contains("última hora") || low.contains("ultima hora") || low.contains("em direto")
                || low.contains("ao minuto") || low.startsWith("direto");
    }

    static boolean isGrim(String t) {
        String low = t.toLowerCase(new Locale("pt", "PT"));
        for (String g : GRIM) if (low.contains(g)) return true;
        return false;
    }

    /** The headlines as one slow reading: numbered, with a pause between them. */
    static String spoken(List<String> titles, String source) {
        if (titles.isEmpty()) return "Agora não consigo trazer as notícias. Tente daqui a pouco.";
        StringBuilder sb = new StringBuilder("As notícias de ").append(source).append(". ");
        String[] ordinals = {"Primeira", "Segunda", "Terceira", "Quarta", "Quinta"};
        for (int i = 0; i < titles.size(); i++) {
            sb.append(i < ordinals.length ? ordinals[i] : "Outra").append(": ").append(titles.get(i)).append(". ");
        }
        return sb.append("Se quiser que as repita, diga «repete».").toString();
    }
}
