package pt.avotuga.os;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * PREGUNTAR: turns the MET Norway hourly forecast into plain Spanish with practical advice
 * (umbrella when it rains, coat below 12 degrees). Pure Java: the Android side parses the JSON
 * into {@link Point}s, everything here is unit-tested on the JVM. Times are UTC in the data and
 * the day is the Madrid day.
 */
final class AskForecast {
    static final ZoneId MADRID = ZoneId.of("Europe/Lisbon");
    /** Below this the advice is to put a coat on (brief: coat if < 12 C). */
    static final int COAT_BELOW_C = 12;
    static final int VERY_COLD_BELOW_C = 5;
    static final int HOT_FROM_C = 32;
    /** Rain in an hour that counts (mm); drizzle under this is ignored. */
    static final double RAIN_MM = 0.2;
    private static final int DAY_FROM_HOUR = 8;
    private static final int DAY_UNTIL_HOUR = 21;

    /** One forecast hour: start (epoch ms, UTC), temperature, rain in that hour (mm) and MET symbol code. */
    static final class Point {
        final long epochMs;
        final double tempC;
        final double rainMm;
        final String symbol;

        Point(long epochMs, double tempC, double rainMm, String symbol) {
            this.epochMs = epochMs;
            this.tempC = tempC;
            this.rainMm = rainMm;
            this.symbol = symbol == null ? "" : symbol;
        }
    }

    /** What one day looks like: min/max, main sky, whether and when it rains, and the hour now. */
    static final class Day {
        final int min;
        final int max;
        final String sky;
        final String rainWhen;   // "" when it does not rain
        final boolean snow;
        final boolean storm;
        final Integer nowTemp;   // null for tomorrow
        final String nowSky;

        Day(int min, int max, String sky, String rainWhen, boolean snow, boolean storm, Integer nowTemp, String nowSky) {
            this.min = min;
            this.max = max;
            this.sky = sky;
            this.rainWhen = rainWhen;
            this.snow = snow;
            this.storm = storm;
            this.nowTemp = nowTemp;
            this.nowSky = nowSky;
        }

        boolean rains() {
            return !rainWhen.isEmpty();
        }
    }

    private AskForecast() {}

    // ---- Symbols ----

    /** MET Norway symbol code ("lightrainshowers_day") in plain Spanish ("chubascos flojos"). */
    static String sky(String symbol) {
        String s = symbol.replace("_day", "").replace("_night", "").replace("_polartwilight", "");
        if (s.contains("thunder")) return "trovoada";
        if (s.contains("sleet")) return "água-neve";
        if (s.contains("snow")) return s.startsWith("heavy") ? "muita neve" : "neve";
        if (s.contains("rainshowers")) return s.startsWith("light") ? "aguaceiros fracos" : "aguaceiros";
        if (s.contains("rain")) {
            if (s.startsWith("light")) return "chuva fraca";
            return s.startsWith("heavy") ? "chuva forte" : "chuva";
        }
        switch (s) {
            case "clearsky": return "céu limpo";
            case "fair": return "quase limpo";
            case "partlycloudy": return "nuvens e abertas";
            case "cloudy": return "nublado";
            case "fog": return "nevoeiro";
            default: return "";
        }
    }

    private static boolean isWet(String symbol) {
        return symbol.contains("rain") || symbol.contains("sleet") || symbol.contains("snow") || symbol.contains("thunder");
    }

    // ---- Summarising a day ----

    /** The day of {@code date} (Madrid), from {@code nowMs} on when it is today; null without data. */
    static Day summarize(List<Point> points, LocalDate date, long nowMs) {
        List<Point> hours = new ArrayList<>();
        Point current = null;
        for (Point p : points) {
            ZonedDateTime t = Instant.ofEpochMilli(p.epochMs).atZone(MADRID);
            if (!t.toLocalDate().equals(date)) continue;
            if (p.epochMs + 3_600_000L <= nowMs) continue; // that hour is over
            hours.add(p);
            if (current == null) current = p;
        }
        if (hours.isEmpty()) return null;
        boolean isToday = Instant.ofEpochMilli(nowMs).atZone(MADRID).toLocalDate().equals(date);
        double min = Double.MAX_VALUE;
        double max = -Double.MAX_VALUE;
        Map<String, Integer> skyCount = new HashMap<>();
        boolean morning = false;
        boolean afternoon = false;
        boolean night = false;
        boolean snow = false;
        boolean storm = false;
        for (Point p : hours) {
            int h = Instant.ofEpochMilli(p.epochMs).atZone(MADRID).getHour();
            min = Math.min(min, p.tempC);
            max = Math.max(max, p.tempC);
            boolean daytime = h >= DAY_FROM_HOUR && h < DAY_UNTIL_HOUR;
            if (daytime || hours.size() < 4) skyCount.merge(sky(p.symbol), 1, Integer::sum);
            if (p.rainMm >= RAIN_MM || isWet(p.symbol)) {
                if (h >= 7 && h < 14) morning = true;
                else if (h >= 14 && h < 21) afternoon = true;
                else night = true;
            }
            snow |= p.symbol.contains("snow") || p.symbol.contains("sleet");
            storm |= p.symbol.contains("thunder");
        }
        String sky = mostCommon(skyCount);
        return new Day((int) Math.round(min), (int) Math.round(max), sky, rainWhen(morning, afternoon, night),
                snow, storm, isToday ? (int) Math.round(current.tempC) : null, isToday ? sky(current.symbol) : "");
    }

    private static String mostCommon(Map<String, Integer> counts) {
        String best = "";
        int n = 0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (!e.getKey().isEmpty() && e.getValue() > n) {
                best = e.getKey();
                n = e.getValue();
            }
        }
        return best;
    }

    private static String rainWhen(boolean morning, boolean afternoon, boolean night) {
        if (morning && afternoon) return "o dia todo";
        if (morning) return "de manhã";
        if (afternoon) return "à tarde";
        if (night) return "à noite";
        return "";
    }

    // ---- Sentences ----

    /** Full answer for "que tempo faz?" (today) or "e amanhã?" (tomorrow). */
    static String spoken(Day d, boolean tomorrow, String place) {
        if (d == null) return "Agora não tenho o tempo. Tente outra vez daqui a pouco.";
        String where = place == null || place.isEmpty() ? "" : " em " + place;
        StringBuilder sb = new StringBuilder();
        if (tomorrow) {
            sb.append("Amanhã").append(where).append(": ").append(skyOr(d.sky, "tempo variável"))
                    .append(", com máxima de ").append(d.max).append(" graus e mínima de ").append(d.min).append(". ");
        } else {
            sb.append("Agora").append(where).append(" estão ").append(d.nowTemp).append(" graus");
            if (!d.nowSky.isEmpty()) sb.append(" e está ").append(withArticle(d.nowSky));
            sb.append(". No resto do dia, entre ").append(d.min).append(" e ").append(d.max).append(" graus. ");
        }
        sb.append(rainSentence(d, tomorrow)).append(' ').append(advice(d, tomorrow));
        return sb.toString().trim();
    }

    /** One sentence for the day summary: "Hoje, nuvens e abertas, entre 3 e 14 graus; não vai chover." */
    static String oneLine(Day d) {
        if (d == null) return "";
        String rain = d.rains() ? "vai chover " + d.rainWhen : "não vai chover";
        return "O tempo de hoje: " + skyOr(d.sky, "variável") + ", entre " + d.min + " e " + d.max
                + " graus; " + rain + ". " + advice(d, false);
    }

    private static String rainSentence(Day d, boolean tomorrow) {
        String when = tomorrow ? "Amanhã" : "Hoje";
        if (d.storm) return "Pode haver trovoada " + d.rainWhen + ".";
        if (d.snow) return "Pode nevar " + d.rainWhen + ".";
        if (d.rains()) return "Vai chover " + d.rainWhen + ".";
        return when + " não vai chover.";
    }

    /** Umbrella if it rains, coat below 12 degrees, water if it is very hot; "" when nothing applies. */
    static String advice(Day d, boolean tomorrow) {
        List<String> tips = new ArrayList<>();
        if (d.rains() || d.snow || d.storm) tips.add("leve o guarda-chuva se sair");
        int coldest = d.nowTemp == null || tomorrow ? d.min : Math.min(d.nowTemp, d.max);
        if (coldest < VERY_COLD_BELOW_C) tips.add("agasalhe-se bem, que está muito frio");
        else if (coldest < COAT_BELOW_C) tips.add("leve o casaco, que está fresco");
        if (d.max >= HOT_FROM_C) tips.add("beba água e não saia nas horas de mais sol");
        if (tips.isEmpty()) return "";
        return AskSayings.capitalize(String.join(" e ", tips)) + ".";
    }

    private static String skyOr(String sky, String other) {
        return sky.isEmpty() ? other : sky;
    }

    /** "céu limpo" -> "céu limpo"; "nevoeiro" -> "com nevoeiro"; "chuva" -> "a chover". */
    private static String withArticle(String sky) {
        if (sky.contains("chuva") || sky.contains("aguaceiros")) return "a chover";
        if (sky.equals("neve") || sky.equals("muita neve")) return "a nevar";
        if (sky.equals("nuvens e abertas")) return "com nuvens e abertas";
        if (sky.equals("nevoeiro") || sky.equals("trovoada") || sky.equals("água-neve")) return "com " + sky;
        return sky;
    }
}
