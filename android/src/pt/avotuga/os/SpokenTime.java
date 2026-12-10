package pt.avotuga.os;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/**
 * Times and days as people say them in Spain («las cinco y cuarto de la tarde»), never «17:15».
 * Pure Java (no Context), so it also runs in the JVM self-test.
 */
public final class SpokenTime {
    private static final Locale SPANISH = new Locale("es", "ES");
    private static final String[] HOUR_WORDS = {"doce", "una", "dos", "tres", "cuatro", "cinco", "seis", "siete",
            "ocho", "nueve", "diez", "once", "doce"};
    private static final int DAYS_NAMED_BY_WEEKDAY = 6;
    private static final String[] MINUTE_WORDS = {"", "uno", "dos", "tres", "cuatro", "cinco", "seis", "siete",
            "ocho", "nueve", "diez", "once", "doce", "trece", "catorce", "quince", "dieciséis", "diecisiete",
            "dieciocho", "diecinueve", "veinte", "veintiuno", "veintidós", "veintitrés", "veinticuatro",
            "veinticinco", "veintiséis", "veintisiete", "veintiocho", "veintinueve"};

    /** Part-of-day words for the title bar (one word) and the home band (phrase). */
    public static final String WORD_MORNING = "MAÑANA";
    public static final String WORD_MIDDAY = "MEDIODÍA";
    public static final String WORD_AFTERNOON = "TARDE";
    public static final String WORD_NIGHT = "NOCHE";
    public static final String PHRASE_MORNING = "POR LA MAÑANA";
    public static final String PHRASE_MIDDAY = "A MEDIODÍA";
    public static final String PHRASE_AFTERNOON = "POR LA TARDE";
    public static final String PHRASE_NIGHT = "POR LA NOCHE";

    private SpokenTime() {}

    /** «Son las cinco y cuarto de la tarde. Hoy es martes, 8 de diciembre.» */
    public static String now(Calendar now) {
        String day = new SimpleDateFormat("EEEE, d 'de' MMMM", SPANISH).format(now.getTime());
        return timeSentence(now) + " Hoy es " + day + ".";
    }

    /** «Son las cinco y cuarto de la tarde.» / «Es la una y media de la tarde.» */
    public static String timeSentence(Calendar when) {
        String t = time(when);
        String verb = t.startsWith("la una") ? "Es " : "Son ";
        return verb + t + ".";
    }

    /** «las cinco y cuarto de la tarde», «las doce y media del mediodía». */
    public static String time(Calendar when) {
        int h = when.get(Calendar.HOUR_OF_DAY);
        int m = when.get(Calendar.MINUTE);
        int shown = m > 30 ? (h + 1) % 24 : h;
        int h12 = shown % 12 == 0 ? 12 : shown % 12;
        String hour = h12 == 1 ? "la una" : "las " + HOUR_WORDS[h12];
        return hour + minutesPhrase(m) + partOfDayForSpeech(shown);
    }

    /** «hoy, a las cinco y cuarto de la tarde», «ayer, a la una del mediodía», «el lunes, a las…». */
    public static String whenPhrase(long millis) {
        Calendar when = Calendar.getInstance();
        when.setTimeInMillis(millis);
        return relativeDay(when, Calendar.getInstance()) + ", a " + time(when);
    }

    /** «hoy», «ayer», «el lunes» (this past week), «el 30 de noviembre», «el 30 de noviembre de 2025». */
    public static String relativeDay(Calendar when, Calendar now) {
        int days = daysBetween(when, now);
        if (days == 0) return "hoy";
        if (days == 1) return "ayer";
        if (days == -1) return "mañana";
        if (days > 1 && days <= DAYS_NAMED_BY_WEEKDAY) {
            return "el " + new SimpleDateFormat("EEEE", SPANISH).format(when.getTime());
        }
        boolean sameYear = when.get(Calendar.YEAR) == now.get(Calendar.YEAR);
        String pattern = sameYear ? "d 'de' MMMM" : "d 'de' MMMM 'de' yyyy";
        return "el " + new SimpleDateFormat(pattern, SPANISH).format(when.getTime());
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

    /** 0 morning, 1 midday, 2 afternoon, 3 night. */
    private static int dayPart(Calendar when) {
        int minutes = when.get(Calendar.HOUR_OF_DAY) * 60 + when.get(Calendar.MINUTE);
        if (minutes >= 6 * 60 && minutes < 13 * 60) return 0;
        if (minutes >= 13 * 60 && minutes < 15 * 60 + 30) return 1;
        if (minutes >= 15 * 60 + 30 && minutes < 21 * 60) return 2;
        return 3;
    }

    private static String minutesPhrase(int m) {
        if (m == 0) return "";
        if (m == 15) return " y cuarto";
        if (m == 30) return " y media";
        if (m == 45) return " menos cuarto";
        if (m < 30) return " y " + minuteWord(m);
        return " menos " + minuteWord(60 - m);
    }

    /** Minutes 1-29 in words («veintidós»), so a time on screen never mixes words and digits. */
    static String minuteWord(int m) {
        return m >= 1 && m < MINUTE_WORDS.length ? MINUTE_WORDS[m] : String.valueOf(m);
    }

    /** The speech wording keeps its own ranges (madrugada, mediodía at 12), as the clock tap always said. */
    private static String partOfDayForSpeech(int shownHour) {
        if (shownHour == 0 || shownHour >= 21) return " de la noche";
        if (shownHour <= 5) return " de la madrugada";
        if (shownHour <= 11) return " de la mañana";
        if (shownHour == 12) return " del mediodía";
        return " de la tarde";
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
