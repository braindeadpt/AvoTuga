package pt.avotuga.os;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/**
 * Times and days as people say them in Spain («las cinco y cuarto de la tarde»), never «17:15».
 * Pure Java (no Context), so it also runs in the JVM self-test.
 */
public final class SpokenTime {
    private static final Locale PORTUGUESE = new Locale("pt", "PT");
    private static final String[] HOUR_WORDS = {"doze", "uma", "duas", "três", "quatro", "cinco", "seis", "sete",
            "oito", "nove", "dez", "onze", "doze"};
    private static final int DAYS_NAMED_BY_WEEKDAY = 6;
    private static final String[] MINUTE_WORDS = {"", "um", "dois", "três", "quatro", "cinco", "seis", "sete",
            "oito", "nove", "dez", "onze", "doze", "treze", "catorze", "quinze", "dezasseis", "dezassete",
            "dezoito", "dezanove", "vinte", "vinte e um", "vinte e dois", "vinte e três", "vinte e quatro",
            "vinte e cinco", "vinte e seis", "vinte e sete", "vinte e oito", "vinte e nove"};

    /** Part-of-day words for the title bar (one word) and the home band (phrase). */
    public static final String WORD_MORNING = "MANHÃ";
    public static final String WORD_MIDDAY = "MEIO-DIA";
    public static final String WORD_AFTERNOON = "TARDE";
    public static final String WORD_NIGHT = "NOITE";
    public static final String PHRASE_MORNING = "DE MANHÃ";
    public static final String PHRASE_MIDDAY = "AO MEIO-DIA";
    public static final String PHRASE_AFTERNOON = "À TARDE";
    public static final String PHRASE_NIGHT = "À NOITE";

    private SpokenTime() {}

    /** «Son las cinco y cuarto de la tarde. Hoy es martes, 8 de diciembre.» */
    public static String now(Calendar now) {
        String day = new SimpleDateFormat("EEEE, d 'de' MMMM", PORTUGUESE).format(now.getTime());
        return timeSentence(now) + " Hoje é " + day + ".";
    }

    /** «Son las cinco y cuarto de la tarde.» / «Es la una y media de la tarde.» */
    public static String timeSentence(Calendar when) {
        String t = time(when);
        String verb = t.startsWith("uma") ? "É " : "São ";
        return verb + t + ".";
    }

    /** «las cinco y cuarto de la tarde», «las doce y media del mediodía». */
    public static String time(Calendar when) {
        int h = when.get(Calendar.HOUR_OF_DAY);
        int m = when.get(Calendar.MINUTE);
        int shown = m > 30 ? (h + 1) % 24 : h;
        int h12 = shown % 12 == 0 ? 12 : shown % 12;
        String hour = h12 == 1 ? "uma" : HOUR_WORDS[h12];
        return hour + minutesPhrase(m) + partOfDayForSpeech(shown);
    }

    /** «hoy, a las cinco y cuarto de la tarde», «ayer, a la una del mediodía», «el lunes, a las…». */
    public static String whenPhrase(long millis) {
        Calendar when = Calendar.getInstance();
        when.setTimeInMillis(millis);
        String t = time(when);
        return relativeDay(when, Calendar.getInstance()) + ", " + (t.startsWith("uma") ? "à " : "às ") + t;
    }

    /** «hoje», «ontem», «na segunda-feira»/«no sábado» (this past week), «dia 30 de novembro». */
    public static String relativeDay(Calendar when, Calendar now) {
        int days = daysBetween(when, now);
        if (days == 0) return "hoje";
        if (days == 1) return "ontem";
        if (days == -1) return "amanhã";
        if (days > 1 && days <= DAYS_NAMED_BY_WEEKDAY) {
            String wd = new SimpleDateFormat("EEEE", PORTUGUESE).format(when.getTime());
            // Weekdays ending in "-feira" are feminine; sábado and domingo are masculine.
            return (wd.endsWith("feira") ? "na " : "no ") + wd;
        }
        boolean sameYear = when.get(Calendar.YEAR) == now.get(Calendar.YEAR);
        String pattern = sameYear ? "d 'de' MMMM" : "d 'de' MMMM 'de' yyyy";
        return "dia " + new SimpleDateFormat(pattern, PORTUGUESE).format(when.getTime());
    }

    /** «MAÑANA» 06:00-12:59, «MEDIODÍA» 13:00-15:29, «TARDE» 15:30-20:59, «NOCHE» 21:00-05:59. */
    public static String dayPartWord(Calendar when) {
        switch (dayPart(when)) {
            case 0: return WORD_MORNING;
            case 1: return WORD_MIDDAY;
            case 2: return WORD_AFTERNOON;
            default: return WORD_NIGHT;
        }
    }

    /** «POR LA MAÑANA», «A MEDIODÍA», «POR LA TARDE», «POR LA NOCHE» (same ranges as dayPartWord). */
    public static String dayPartPhrase(Calendar when) {
        switch (dayPart(when)) {
            case 0: return PHRASE_MORNING;
            case 1: return PHRASE_MIDDAY;
            case 2: return PHRASE_AFTERNOON;
            default: return PHRASE_NIGHT;
        }
    }

    /** 0 morning, 1 midday, 2 afternoon, 3 night — Portuguese day rhythm (lunch around 12:30-14:00). */
    private static int dayPart(Calendar when) {
        int minutes = when.get(Calendar.HOUR_OF_DAY) * 60 + when.get(Calendar.MINUTE);
        if (minutes >= 6 * 60 && minutes < 12 * 60) return 0;
        if (minutes >= 12 * 60 && minutes < 14 * 60) return 1;
        if (minutes >= 14 * 60 && minutes < 20 * 60) return 2;
        return 3;
    }

    private static String minutesPhrase(int m) {
        if (m == 0) return "";
        if (m == 15) return " e um quarto";
        if (m == 30) return " e meia";
        if (m == 45) return " menos um quarto";
        if (m < 30) return " e " + minuteWord(m);
        return " menos " + minuteWord(60 - m);
    }

    /** Minutes 1-29 in words («veintidós»), so a time on screen never mixes words and digits. */
    static String minuteWord(int m) {
        return m >= 1 && m < MINUTE_WORDS.length ? MINUTE_WORDS[m] : String.valueOf(m);
    }

    /** The speech wording keeps its own ranges (madrugada, mediodía at 12), as the clock tap always said. */
    private static String partOfDayForSpeech(int shownHour) {
        if (shownHour == 0 || shownHour >= 21) return " da noite";
        if (shownHour <= 5) return " da madrugada";
        if (shownHour <= 11) return " da manhã";
        if (shownHour == 12) return " do meio-dia";
        return " da tarde";
    }

    private static int daysBetween(Calendar when, Calendar now) {
        Calendar a = startOfDay(when);
        Calendar b = startOfDay(now);
        long diff = b.getTimeInMillis() - a.getTimeInMillis();
        return (int) Math.round(diff / 86_400_000.0);
    }

    private static Calendar startOfDay(Calendar c) {
        Calendar d = (Calendar) c.clone();
        d.set(Calendar.HOUR_OF_DAY, 0);
        d.set(Calendar.MINUTE, 0);
        d.set(Calendar.SECOND, 0);
        d.set(Calendar.MILLISECOND, 0);
        return d;
    }
}
