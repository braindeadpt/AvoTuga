package pt.avotuga.os;

import org.json.JSONException;
import org.json.JSONObject;

/** One row of elder_commands (docs/REMOTE_ORDERS.md §1) and the outcome the phone reports for it. */
final class RemoteOrder {
    final String id;
    final String elderId;
    final String kind;
    final String target;
    final String label;
    /** JSON as text, exactly as signed. */
    final String args;
    final long issuedAt;
    final String sig;

    private RemoteOrder(String id, String elderId, String kind, String target, String label,
                         String args, long issuedAt, String sig) {
        this.id = id;
        this.elderId = elderId;
        this.kind = kind;
        this.target = target;
        this.label = label;
        this.args = args;
        this.issuedAt = issuedAt;
        this.sig = sig;
    }

    /** Reads a row as PostgREST (or scripts/remote_order.py sign) returns it; text fields default to "". */
    static RemoteOrder fromJson(JSONObject o) {
        return new RemoteOrder(text(o, "id"), text(o, "elder_id"), text(o, "kind"), text(o, "target"),
                text(o, "label"), o.has("args") && !o.isNull("args") ? o.optString("args") : "{}",
                o.optLong("issued_at", 0L), text(o, "sig"));
    }

    private static String text(JSONObject o, String key) {
        return o.isNull(key) ? "" : o.optString(key, "");
    }

    /** args parsed as an object; empty when it is not a JSON object. */
    JSONObject argsJson() {
        try {
            return new JSONObject(args);
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    /** What the phone answers: status done / failed / rejected and a Spanish sentence for the family. */
    static final class Outcome {
        static final String DONE = "done";
        static final String FAILED = "failed";
        static final String REJECTED = "rejected";

        final String status;
        final String result;

        private Outcome(String status, String result) {
            this.status = status;
            this.result = result;
        }

        static Outcome done(String result) {
            return new Outcome(DONE, result);
        }

        static Outcome failed(String result) {
            return new Outcome(FAILED, result);
        }

        static Outcome rejected(String result) {
            return new Outcome(REJECTED, result);
        }

        /** Rebuilds a stored outcome (unknown statuses become failed). */
        static Outcome of(String status, String result) {
            boolean known = DONE.equals(status) || FAILED.equals(status) || REJECTED.equals(status);
            return new Outcome(known ? status : FAILED, result);
        }

        boolean isDone() {
            return DONE.equals(status);
        }
    }
}
