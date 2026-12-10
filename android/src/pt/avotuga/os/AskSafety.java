package pt.avotuga.os;

import android.content.Context;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Safety net for PREGUNTAR: when she says she has fallen, feels ill, is lost or is being asked
 * for codes or money, the family still gets an alert in its app.
 *
 * The screen already shows its own giant 112 and family buttons; this only tells the family.
 * The phrase is checked here, on the phone (AskSafetyRules), and only the kind of situation
 * leaves the phone: the cloud writes a fixed sentence for it (at most one per kind every 10
 * minutes). The spoken words are never sent.
 */
final class AskSafety {
    private AskSafety() {}

    /** Tells the family in the background when the phrase matches a safety rule; never blocks the answer. */
    static void report(Context c, AskIntents.Match m, String utterance) {
        if (utterance == null || utterance.trim().isEmpty()) return;
        if (!CloudApi.isConfigured(c)) return;
        AskSafetyRules.Hit hit = AskSafetyRules.match(utterance);
        if (hit == null) return;
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                JSONObject body = new JSONObject()
                        .put("p_elder_id", AbueloStore.elderId(app))
                        .put("p_kind", hit.kind)
                        .put("p_serious", hit.serious);
                CloudApi.Response r = CloudApi.rest(app, "POST", "rpc/elder_alert_raise", body.toString(), null);
                Log.i(AskWeb.TAG, "family alert -> HTTP " + r.code);
            } catch (JSONException e) {
                Log.w(AskWeb.TAG, "family alert not sent");
            }
        }, "ask-safety").start();
    }
}
