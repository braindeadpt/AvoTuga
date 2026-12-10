package pt.avotuga.os;

import android.util.Log;

import java.util.List;

/**
 * PREGUNTAR: three headlines from free Spanish RSS feeds (titles only, no links), kept 30
 * minutes. Feeds checked on 2026-12-08: El Mundo (53 KB) and ABC (150 KB) portadas first, Europa
 * Press (11 KB) last because its certificate chains to Sectigo's new R46 root and the Android 14
 * emulator failed its TLS handshake (SSLHandshakeException). RTVE's temas_noticias.xml answers but is
 * frozen in 2022, and the big portadas (El País 600 KB, 20minutos 1 MB) are left out on purpose.
 * A feed whose newest item is over 2 days old is skipped.
 */
final class AskNews {
    static final int HEADLINES = 3;
    private static final long CACHE_MS = 30 * 60_000L;
    private static final int MAX_BYTES = 400 * 1024;
    private static final long MAX_FEED_AGE_MS = 2 * 24 * 3_600_000L;
    private static final String[][] FEEDS = {
            {"El Mundo", "https://e00-elmundo.uecdn.es/elmundo/rss/portada.xml"},
            {"ABC", "https://www.abc.es/rss/2.0/portada/"},
            {"Europa Press", "https://www.europapress.es/rss/rss.aspx"},
    };

    private static String cachedSpoken;
    private static long cachedAt;

    private AskNews() {}

    /** The headlines ready to read aloud, or a kind sentence when no feed answered. Network. */
    static synchronized String spoken() {
        long now = System.currentTimeMillis();
        if (cachedSpoken != null && now - cachedAt < CACHE_MS) return cachedSpoken;
        for (String[] feed : FEEDS) {
            String xml = AskWeb.get(feed[1], MAX_BYTES);
            if (xml != null && !AskRss.isFresh(xml, now, MAX_FEED_AGE_MS)) {
                Log.w(AskWeb.TAG, "news: " + feed[0] + " feed is stale, skipped");
                continue;
            }
            List<String> titles = AskRss.headlines(xml, HEADLINES);
            if (titles.size() >= 2) {
                Log.i(AskWeb.TAG, "news: " + titles.size() + " headlines from " + feed[0]);
                cachedSpoken = AskRss.spoken(titles, feed[0]);
                cachedAt = now;
                return cachedSpoken;
            }
        }
        return cachedSpoken != null ? cachedSpoken : AskRss.spoken(java.util.Collections.emptyList(), "");
    }
}
