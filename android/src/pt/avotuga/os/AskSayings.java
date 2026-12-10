package pt.avotuga.os;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * PREGUNTAR: the sentences it says, in plain Spanish for someone of 85. Pure Java (no Android)
 * and with the clock passed in, so every sentence is unit-tested on the JVM.
 */
final class AskSayings {
    private static final String[] HOURS = {"doze", "uma", "duas", "três", "quatro", "cinco", "seis", "sete",
            "oito", "nove", "dez", "onze", "doze"};
    private static final String[] NUMBERS = {"zero", "um", "dois", "três", "quatro", "cinco", "seis", "sete",
            "oito", "nove", "dez", "onze", "doze", "treze", "catorze", "quinze", "dezasseis", "dezassete",
            "dezoito", "dezanove", "vinte", "vinte e um", "vinte e dois", "vinte e três", "vinte e quatro",
            "vinte e cinco", "vinte e seis", "vinte e sete", "vinte e oito", "vinte e nove"};
    private static final String[] MONTHS = {"janeiro", "fevereiro", "março", "abril", "maio", "junho", "julho",
            "agosto", "setembro", "outubro", "novembro", "dezembro"};
    private static final String[] WEEKDAYS = {"segunda-feira", "terça-feira", "quarta-feira", "quinta-feira",
            "sexta-feira", "sábado", "domingo"};

    /** A medicine reminder for today: its time, what it is and whether she already said she took it. */
    static final class Pill {
        final int hour;
        final int minute;
        final String title;
        final boolean confirmed;
        final boolean fasting;

        Pill(int hour, int minute, String title, boolean confirmed, boolean fasting) {
            this.hour = hour;
            this.minute = minute;
            this.title = title == null ? "" : title.trim();
            this.confirmed = confirmed;
            this.fasting = fasting;
        }
    }

    /** A pending missed call or message, as the home screen card shows it. */
    static final class Notice {
        final boolean call;
        final String who;
        final String timeHm;
        final int count;
        final String body;

        Notice(boolean call, String who, String timeHm, int count, String body) {
            this.call = call;
            this.who = who == null || who.trim().isEmpty() ? "um número desconhecido" : who.trim();
            this.timeHm = timeHm == null ? "" : timeHm;
            this.count = Math.max(1, count);
            this.body = body == null ? "" : body.trim();
        }
    }

    private AskSayings() {}

    // ---- Time and date ----

    /** "São cinco e um quarto da tarde.", "É uma menos dez da tarde.", "São doze da noite." */
    static String spokenTime(int hour24, int minute) {
        int shown = minute > 30 ? (hour24 + 1) % 24 : hour24;
        int h12 = shown % 12 == 0 ? 12 : shown % 12;
        StringBuilder sb = new StringBuilder(h12 == 1 ? "É uma" : "São " + HOURS[h12]);
        if (minute == 0) {
            sb.append(shown == 0 || shown == 12 ? "" : " em ponto");
        } else if (minute == 15) {
            sb.append(" e um quarto");
        } else if (minute == 30) {
            sb.append(" e meia");
        } else if (minute == 45) {
            sb.append(" menos um quarto");
        } else if (minute < 30) {
            sb.append(" e ").append(NUMBERS[minute]);
        } else {
            sb.append(" menos ").append(NUMBERS[60 - minute]);
        }
        return sb.append(' ').append(partOfDay(shown)).append('.').toString();
    }

    private static String partOfDay(int hour24) {
        if (hour24 == 0 || hour24 >= 21) return "da noite";
        if (hour24 <= 5) return "da madrugada";
        if (hour24 <= 11) return "da manhã";
        if (hour24 == 12) return "do meio-dia";
        return "da tarde";
    }

    /** "Hoje é terça-feira, 8 de dezembro de 2026." plus the holiday of today or tomorrow, if any. */
    static String spokenDate(LocalDate today) {
        StringBuilder sb = new StringBuilder("Hoje é ").append(dayName(today)).append(", ")
                .append(today.getDayOfMonth()).append(" de ").append(MONTHS[today.getMonthValue() - 1])
                .append(" de ").append(today.getYear()).append('.');
        String h = holiday(today);
        if (h != null) {
            sb.append(" É feriado nacional: ").append(h).append('.');
        } else {
            String t = holiday(today.plusDays(1));
            if (t != null) sb.append(" Amanhã é feriado: ").append(t).append('.');
        }
        return sb.toString();
    }

    static String dayName(LocalDate d) {
        return WEEKDAYS[d.getDayOfWeek().getValue() - 1];
    }

    /** "Bom dia" until 12:59, "Boa tarde" until 18:59, then "Boa noite". */
    static String greeting(int hour24) {
        if (hour24 >= 6 && hour24 < 12) return "Bom dia";
        if (hour24 >= 12 && hour24 < 19) return "Boa tarde";
        return "Boa noite";
    }

    // ---- National holidays of Portugal (the same every year; Good Friday and Corpus Christi move) ----

    /** Name of the national holiday on that day, or null. Municipal holidays are not included. */
    static String holiday(LocalDate d) {
        int m = d.getMonthValue();
        int day = d.getDayOfMonth();
        if (m == 1 && day == 1) return "Ano Novo";
        if (m == 4 && day == 25) return "o 25 de Abril, Dia da Liberdade";
        if (m == 5 && day == 1) return "o Dia do Trabalhador";
        if (m == 6 && day == 10) return "o Dia de Portugal";
        if (m == 8 && day == 15) return "a Assunção de Nossa Senhora";
        if (m == 10 && day == 5) return "a Implantação da República";
        if (m == 11 && day == 1) return "o Dia de Todos os Santos";
        if (m == 12 && day == 1) return "a Restauração da Independência";
        if (m == 12 && day == 8) return "a Imaculada Conceição";
        if (m == 12 && day == 25) return "o Natal";
        if (d.equals(easterSunday(d.getYear()).minusDays(2))) return "a Sexta-feira Santa";
        if (d.equals(easterSunday(d.getYear()).plusDays(60))) return "o Corpo de Deus";
        return null;
    }

    /** Gregorian Easter Sunday (anonymous Gregorian algorithm, Meeus/Jones/Butcher). */
    static LocalDate easterSunday(int year) {
        int a = year % 19;
        int b = year / 100;
        int c = year % 100;
        int d = b / 4;
        int e = b % 4;
        int f = (b + 8) / 25;
        int g = (b - f + 1) / 3;
        int h = (19 * a + b - d - g + 15) % 30;
        int i = c / 4;
        int k = c % 4;
        int l = (32 + 2 * e + 2 * i - h - k) % 7;
        int m = (a + 11 * h + 22 * l) / 451;
        int month = (h + l - 7 * m + 114) / 31;
        int day = ((h + l - 7 * m + 114) % 31) + 1;
        return LocalDate.of(year, month, day);
    }

    // ---- Medicines ----

    /** Today's reminders, in time order, saying which ones she already confirmed. */
    static String pills(List<Pill> today, LocalDateTime now) {
        if (today.isEmpty()) return "Hoje não tem nenhum aviso de medicamentos apontado.";
        List<String> parts = new ArrayList<>();
        for (Pill p : today) {
            String c = clock(p.hour, p.minute);
            String when = (c.startsWith("uma") ? "à " : "às ") + c;
            boolean past = p.hour * 60 + p.minute <= now.getHour() * 60 + now.getMinute();
            if (p.fasting) {
                parts.add(capitalize(when) + ", " + p.title + ": lembre-se de ir em jejum");
            } else if (p.confirmed) {
                parts.add(capitalize(when) + ", " + p.title + ": já me disse que o tomou");
            } else if (past) {
                parts.add(capitalize(when) + ", " + p.title + ": não me consta que o tenha tomado");
            } else {
                parts.add(capitalize(when) + ", " + p.title + ": ainda não é altura");
            }
        }
        String head = today.size() == 1 ? "Hoje tem um aviso. " : "Hoje tem " + today.size() + " avisos. ";
        String tail = anyMissed(today, now)
                ? " Se tiver dúvidas, não tome outra vez sem perguntar à sua família." : "";
        return head + String.join(". ", parts) + "." + tail;
    }

    private static boolean anyMissed(List<Pill> today, LocalDateTime now) {
        for (Pill p : today) {
            if (!p.fasting && !p.confirmed && p.hour * 60 + p.minute <= now.getHour() * 60 + now.getMinute()) {
                return true;
            }
        }
        return false;
    }

    /** "nove", "três e meia", "uma e dez": the time without the part of day, for lists. */
    static String clock(int hour24, int minute) {
        String t = spokenTime(hour24, minute);
        String core = t.startsWith("É ") ? t.substring("É ".length())
                : t.substring("São ".length());
        return core.substring(0, core.lastIndexOf(" d")).replace(" em ponto", "").trim();
    }

    // ---- Missed calls and messages ----

    static String notices(List<Notice> list, int maxBodies) {
        if (list.isEmpty()) return "Não tem chamadas perdidas nem mensagens novas.";
        List<String> parts = new ArrayList<>();
        int bodies = 0;
        for (Notice n : list) {
            if (n.call) {
                String times = n.count > 1 ? n.count + " chamadas perdidas" : "uma chamada perdida";
                parts.add("Tem " + times + " de " + n.who + (n.timeHm.isEmpty() ? "" : ", às " + n.timeHm));
            } else if (bodies < maxBodies && !n.body.isEmpty()) {
                bodies++;
                parts.add("Mensagem de " + n.who + ". Diz: " + n.body);
            } else {
                parts.add("Tem uma mensagem de " + n.who);
            }
        }
        return String.join(". ", parts) + ". Para ligar de volta, toque no aviso do início.";
    }

    /** One short line for the day summary: "Tem 2 chamadas perdidas e 1 mensagem." or "". */
    static String noticesShort(List<Notice> list) {
        int calls = 0;
        int msgs = 0;
        for (Notice n : list) {
            if (n.call) calls += n.count;
            else msgs++;
        }
        if (calls == 0 && msgs == 0) return "";
        List<String> parts = new ArrayList<>();
        if (calls > 0) parts.add(calls == 1 ? "uma chamada perdida" : calls + " chamadas perdidas");
        if (msgs > 0) parts.add(msgs == 1 ? "uma mensagem" : msgs + " mensagens");
        return "Tem " + String.join(" e ", parts) + ". Se quiser, diga «mensagens» e eu leio-as.";
    }

    // ---- Help texts ----

    static String capabilities(String name) {
        return (name.isEmpty() ? "" : name + ", ") + "pode pedir-me: as horas, que dia é, o tempo, as notícias, "
                + "os seus medicamentos de hoje, as suas mensagens, ligar à família, a lanterna, a rádio "
                + "ou onde está. Toque no botão verde e diga-me com as suas palavras.";
    }

    static String fallback() {
        return "Isso não sei fazer. Posso dizer-lhe as horas, o tempo e as notícias, "
                + "lembrar-lhe os seus medicamentos, ligar à família, acender a lanterna ou dizer-lhe onde está. "
                + "Toque no botão verde e peça-me.";
    }

    static String capitalize(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
