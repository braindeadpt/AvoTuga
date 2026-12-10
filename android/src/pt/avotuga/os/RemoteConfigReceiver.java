package pt.avotuga.os;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Remote-control setup over USB (docs/REMOTE_ORDERS.md §5). Protected by android.permission.DUMP
 * in the manifest, which only the ADB shell holds:
 *
 *   am broadcast -n pt.avotuga.os/.RemoteConfigReceiver -a pt.avotuga.os.SET_PAIRING --es code XXXX-XXXX-XXXX-XXXX
 *   am broadcast -n ... -a pt.avotuga.os.TEST_ORDER --es json '<elder_commands row>'
 *   am broadcast -n ... -a pt.avotuga.os.DEV --es ask_text "qué tiempo hace"   (DEV_LOCAL build)
 *
 * TEST_ORDER runs the same verification and execution as a cloud order (no claim/report); its
 * log lines are under the AbueloRemote tag.
 */
public final class RemoteConfigReceiver extends BroadcastReceiver {
    static final String ACTION_SET_PAIRING = "pt.avotuga.os.SET_PAIRING";
    static final String ACTION_TEST_ORDER = "pt.avotuga.os.TEST_ORDER";
    static final String ACTION_DEV = "pt.avotuga.os.DEV";
    private static final String TAG = CloudApi.TAG;
    /** Background broadcasts may take ~60 s; answer well before that and let the order finish. */
    private static final long ANSWER_WITHIN_MS = 25_000L;

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? "" : String.valueOf(intent.getAction());
        switch (action) {
            case ACTION_SET_PAIRING:
                setPairing(context, intent.getStringExtra("code"));
                break;
            case ACTION_DEV:
                if (intent.hasExtra(AskActivity.EXTRA_DEV_TEXT)) {
                    askText(context, intent.getStringExtra(AskActivity.EXTRA_DEV_TEXT));
                    break;
                }
                answer(0, "rejected: unknown DEV extra");
                break;
            case ACTION_TEST_ORDER:
                testOrder(context, intent.getStringExtra("json"));
                break;
            default:
                answer(0, "unknown action");
        }
    }

    private void setPairing(Context c, String code) {
        if (!RemoteStore.setPairingCode(c, code)) {
            answer(0, "rejected: code must be 16 characters of " + RemoteSigning.ALPHABET);
            return;
        }
        Log.i(TAG, "pairing code set over ADB");
        answer(1, "pairing code saved");
    }

    /** DEV_LOCAL build only: opens PREGUNTAR and feeds it the text as if it had been heard. */
    private void askText(Context c, String text) {
        if (!CloudConfigReceiver.isDevLocalBuild(c)) {
            answer(0, "rejected: ask_text only in the DEV_LOCAL build");
            return;
        }
        c.startActivity(new Intent(c, AskActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(AskActivity.EXTRA_DEV_TEXT, text == null ? "" : text));
        answer(1, "ask text sent");
    }

    private void testOrder(Context c, String json) {
        JSONObject row;
        try {
            row = new JSONObject(json == null ? "" : json);
        } catch (JSONException e) {
            answer(0, "rejected: json is not a JSON object");
            return;
        }
        final PendingResult pending = goAsync();
        final AtomicBoolean answered = new AtomicBoolean(false);
        final Future<RemoteOrder.Outcome> future = RemoteOrders.submitTestOrder(c, row);
        final Handler main = new Handler(Looper.getMainLooper());
        main.postDelayed(() -> {
            if (answered.compareAndSet(false, true)) {
                pending.setResult(2, "still running (adb logcat -s " + TAG + ")", null);
                pending.finish();
            }
        }, ANSWER_WITHIN_MS);
        new Thread(() -> {
            String text;
            int code;
            try {
                RemoteOrder.Outcome out = future.get();
                text = out.status + " - " + out.result;
                code = out.isDone() ? 1 : 0;
            } catch (Exception e) {
                text = "failed - " + e.getClass().getSimpleName();
                code = 0;
            }
            if (answered.compareAndSet(false, true)) {
                pending.setResult(code, text, null);
                pending.finish();
            }
        }, "remote-test-answer").start();
    }

    void answer(int code, String data) {
        setResultCode(code);
        setResultData(data);
    }
}
