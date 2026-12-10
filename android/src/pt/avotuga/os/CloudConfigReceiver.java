package pt.avotuga.os;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Connects the phone to the family's Supabase project over USB, without typing anything on it:
 *
 *   adb shell am broadcast -n pt.avotuga.os/.CloudConfigReceiver \
 *       -a pt.avotuga.os.SET_CLOUD --es url https://xxxx.supabase.co \
 *       --es key <anon key> --es elder_id carmen
 *
 * The manifest protects it with android.permission.DUMP, which the ADB shell holds and normal
 * apps cannot get, so no other app on the phone can point it at another server.
 * scripts/connect_cloud.sh sends it with the values from .env (never committed).
 */
public final class CloudConfigReceiver extends BroadcastReceiver {
    public static final String ACTION_SET = "pt.avotuga.os.SET_CLOUD";
    public static final String ACTION_CLEAR = "pt.avotuga.os.CLEAR_CLOUD";
    /**
     * Sets or clears the family panel's secret number over USB (setup and recovery):
     *   adb shell am broadcast -n pt.avotuga.os/.CloudConfigReceiver \
     *       -a pt.avotuga.os.SET_FAMILY_PIN --es pin 1234
     *   ... -a pt.avotuga.os.SET_FAMILY_PIN --ez clear true
     * Same DUMP protection as SET_CLOUD. The number is never logged.
     */
    public static final String ACTION_SET_FAMILY_PIN = "pt.avotuga.os.SET_FAMILY_PIN";
    private static final String TAG = "AbueloSync";

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_CLEAR.equals(action)) {
            AbueloStore.setSupabaseConfig(context, "", "");
            Log.i(TAG, "cloud config cleared over ADB");
            setResultCode(1);
            setResultData("cleared");
            return;
        }
        if (ACTION_SET_FAMILY_PIN.equals(action)) {
            if (intent.getBooleanExtra("clear", false)) {
                AbueloStore.clearFamilyPin(context);
                Log.i(TAG, "family panel number cleared over ADB");
                setResultCode(1);
                setResultData("cleared");
            } else if (AbueloStore.setFamilyPin(context, intent.getStringExtra("pin"))) {
                Log.i(TAG, "family panel number set over ADB");
                setResultCode(1);
                setResultData("ok");
            } else {
                setResultCode(0);
                setResultData("rejected: pin must be 4 digits");
            }
            return;
        }
        if (!ACTION_SET.equals(action)) return;

        String url = intent.getStringExtra("url");
        String key = intent.getStringExtra("key");
        String elderId = intent.getStringExtra("elder_id");
        String problem = null;
        if (url == null || !(url.trim().startsWith("https://") || allowsDevHttp(context, url.trim()))) {
            problem = "url must start with https:// (http only to 10.0.2.2/127.0.0.1/localhost in a DEV_LOCAL build)";
        }
        else if (key == null || key.trim().length() < 20) problem = "key missing or too short";
        else if (elderId == null || !elderId.trim().matches("[a-z0-9_-]{1,40}")) problem = "elder_id missing or invalid";
        if (problem != null) {
            Log.w(TAG, "cloud config rejected: " + problem);
            setResultCode(0);
            setResultData("rejected: " + problem);
            return;
        }

        AbueloStore.setSupabaseConfig(context, url, key);
        AbueloStore.setElderId(context, elderId);
        Log.i(TAG, "cloud config saved over ADB for elder " + elderId.trim());
        AbueloCoreService.requestSyncNow(context);
        setResultCode(1);
        setResultData("saved for " + elderId.trim() + "; first sync started (adb logcat -s AbueloSync)");
    }

    /** Hosts a DEV_LOCAL build may reach over plain http (emulator host alias and loopback). */
    private static final java.util.Set<String> DEV_HTTP_HOSTS =
            new java.util.HashSet<>(java.util.Arrays.asList("10.0.2.2", "127.0.0.1", "localhost"));

    /** True only in the DEV_LOCAL build (build.sh adds this meta-data to a generated manifest copy). */
    static boolean isDevLocalBuild(Context c) {
        try {
            android.content.pm.ApplicationInfo ai = c.getPackageManager().getApplicationInfo(
                    c.getPackageName(), android.content.pm.PackageManager.GET_META_DATA);
            return ai.metaData != null && ai.metaData.getBoolean("dev_local", false);
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** http:// is accepted only by a DEV_LOCAL build and only for the local development hosts. */
    static boolean allowsDevHttp(Context c, String url) {
        if (url == null || !url.startsWith("http://")) return false;
        android.net.Uri u = android.net.Uri.parse(url);
        return u.getHost() != null && DEV_HTTP_HOSTS.contains(u.getHost()) && isDevLocalBuild(c);
    }
}
