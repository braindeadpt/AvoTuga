package pt.avotuga.os;

import android.app.admin.DevicePolicyManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.telecom.TelecomManager;

/**
 * One answer to "what must she see first right now?", shared by the home status slot and the
 * title-bar takeover. Battery thresholds live only here.
 */
public final class StatusCenter {
    /** Broadcast (package-local) whenever a call, notice or maintenance state changes. */
    public static final String ACTION_CHANGED = "pt.avotuga.os.STATUS_CHANGED";

    public static final int BATTERY_LOW = 20;
    public static final int BATTERY_CRITICAL = 10;

    /** What the home status slot shows. */
    public enum Slot { CALL, NOTICE, MAINTENANCE, CALM }

    /** What the title bar of a sub-screen turns into. */
    public enum Takeover { CALL, NOTICE, BATTERY10, NONE }

    private StatusCenter() {}

    public static Slot current(Context c) {
        if (isInCall(c)) return Slot.CALL;
        if (hasPendingNotice(c)) return Slot.NOTICE;
        if (isFamilyMaintenance(c)) return Slot.MAINTENANCE;
        return Slot.CALM;
    }

    public static Takeover titleTakeover(Context c) {
        if (isInCall(c)) return Takeover.CALL;
        if (hasPendingNotice(c)) return Takeover.NOTICE;
        int pct = batteryPercent(c);
        if (pct >= 0 && pct <= BATTERY_CRITICAL && !isCharging(c)) return Takeover.BATTERY10;
        return Takeover.NONE;
    }

    @SuppressWarnings("MissingPermission")
    public static boolean isInCall(Context c) {
        try {
            TelecomManager tm = (TelecomManager) c.getSystemService(Context.TELECOM_SERVICE);
            return tm != null && tm.isInCall();
        } catch (RuntimeException e) {
            return false;
        }
    }

    public static boolean hasPendingNotice(Context c) {
        try {
            return !NoticeCenter.pendingNotices(c).isEmpty();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The family has the phone in maintenance (same rule as the home banner: device owner only). */
    public static boolean isFamilyMaintenance(Context c) {
        if (!AbueloStore.isMaintenanceModeActive(c)) return false;
        DevicePolicyManager dpm = (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
        return dpm != null && dpm.isDeviceOwnerApp(c.getPackageName());
    }

    /**
     * True while the call screen still has her attention: a call, its end card still owed or on
     * screen (3 s, or 8 s while PROBAR OTRA VEZ is offered), or the voice still talking (the
     * card's own sentence). Speech held during a call, the reminders that waited for the call and
     * the post-call reminder all wait for this, so none of them cuts the end card or its sentence.
     */
    public static boolean callScreenBusy(Context c) {
        return isInCall(c) || InCallActivity.endCardBusy() || VoiceSpeaker.isSpeaking();
    }

    /** Battery level 0-100 from the sticky intent, or -1 when unknown. */
    public static int batteryPercent(Context c) {
        return batteryPercent(stickyBattery(c));
    }

    public static int batteryPercent(Intent status) {
        if (status == null) return -1;
        int level = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        if (level < 0 || scale <= 0) return -1;
        return Math.round(level * 100f / scale);
    }

    public static boolean isCharging(Context c) {
        return isCharging(stickyBattery(c));
    }

    public static boolean isCharging(Intent status) {
        return status != null && status.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
    }

    public static Intent stickyBattery(Context c) {
        try {
            return c.getApplicationContext().registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Tells every open screen (title bars, home slot) to re-read the status. */
    public static void notifyChanged(Context c) {
        c.sendBroadcast(new Intent(ACTION_CHANGED).setPackage(c.getPackageName()));
    }
}
