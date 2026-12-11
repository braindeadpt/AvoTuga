package pt.avotuga.familia;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * The one line of an expired notice in «Avisos que já não aparecem»: who, what and when, never the text
 * of a message (the cloud does not keep it). «Mensagem de Pilar · ontem 10:32»,
 * «Chamada perdida de Manolo (2 vezes) · hoy 9:05», «Mensagem de número desconhecido · lunes 8 dic, 18:40».
 * Anyone not in her contacts is only «número desconhecido», even if an older cloud row still
 * carries a number or a sender name (privacy text, 2026-12-09).
 * Plain Java, so tools/HomeV2SelfTest runs it on a JVM.
 */
final class NoticeText {
    private NoticeText() {}

    private static final Locale ES = Locale.forLanguageTag("pt-PT");

    static final String UNKNOWN = "número desconhecido";

    /** Who sent it: a contact's name as her phone shows it (its number if it has none); else «número desconhecido». */
    static String who(boolean known, String sender, String phone) {
        if (!known) return UNKNOWN;
        String s = sender == null ? "" : sender.trim();
        if (!s.isEmpty()) return s;
        String p = phone == null ? "" : phone.trim();
        return p.isEmpty() ? UNKNOWN : p;
    }

    /** The number to call back: a contact's only (never a stranger's, even from an older row). */
    static String dialable(boolean known, String phone) {
        if (!known) return "";
        StringBuilder d = new StringBuilder();
        for (int i = 0; phone != null && i < phone.length(); i++) {
            char ch = phone.charAt(i);
            if (Character.isDigit(ch) || (ch == '+' && d.length() == 0)) d.append(ch);
        }
        return d.length() >= 3 ? d.toString() : "";
    }

    static String title(boolean isCall, boolean known, String sender, String phone, int count) {
        String who = who(known, sender, phone);
        return isCall ? "Chamada perdida de " + who + (count > 1 ? " (" + count + " vezes)" : "")
                : "Mensagem de " + who;
    }

    /** «hoy 9:05», «ontem 10:32», «lunes 8 dic, 18:40»; "" when the time is unknown. */
    static String when(long atMs, long nowMs, TimeZone tz) {
        if (atMs <= 0) return "";
        SimpleDateFormat hm = new SimpleDateFormat("H:mm", ES);
        hm.setTimeZone(tz);
        String time = hm.format(new Date(atMs));
        long days = dayIndex(nowMs, tz) - dayIndex(atMs, tz);
        if (days == 0) return "hoje " + time;
        if (days == 1) return "ontem " + time;
        SimpleDateFormat day = new SimpleDateFormat("EEEE d MMM", ES);
        day.setTimeZone(tz);
        return day.format(new Date(atMs)).replace(".", "") + ", " + time;
    }

    static String line(boolean isCall, boolean known, String sender, String phone, int count, long atMs, long nowMs,
                       TimeZone tz) {
        String title = title(isCall, known, sender, phone, count);
        String when = when(atMs, nowMs, tz);
        return when.isEmpty() ? title : title + " · " + when;
    }

    /** Days since the epoch in that time zone (calendar days, so 23:59 → 0:01 is one day). */
    private static long dayIndex(long ms, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz, ES);
        c.setTimeInMillis(ms);
        return Math.floorDiv(ms + c.get(Calendar.ZONE_OFFSET) + c.get(Calendar.DST_OFFSET), 86_400_000L);
    }
}
