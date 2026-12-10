package pt.avotuga.os;

import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * Device Owner package primitives for the remote orders: hide/unhide, bring back a system app
 * that is on the phone, look up labels, launch intents and handlers. Every method may block;
 * call them from the remote worker thread only.
 */
final class PackageOps {
    private static final String TAG = CloudApi.TAG;

    private PackageOps() {}

    static DevicePolicyManager dpm(Context c) {
        return c.getSystemService(DevicePolicyManager.class);
    }

    static ComponentName admin(Context c) {
        return AbueloDeviceAdminReceiver.component(c);
    }

    static boolean isDeviceOwner(Context c) {
        return AbueloDeviceAdminReceiver.isDeviceOwner(c);
    }

    /** Installed and visible for this user. */
    static boolean isInstalled(Context c, String pkg) {
        try {
            c.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** Known to the phone at all (also hidden, or present for the system but not this user). */
    static boolean existsOnPhone(Context c, String pkg) {
        try {
            c.getPackageManager().getPackageInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    static boolean isHidden(Context c, String pkg) {
        try {
            return isDeviceOwner(c) && dpm(c).isApplicationHidden(admin(c), pkg);
        } catch (RuntimeException e) {
            return false;
        }
    }

    static boolean setHidden(Context c, String pkg, boolean hidden) {
        try {
            return isDeviceOwner(c) && dpm(c).setApplicationHidden(admin(c), pkg, hidden);
        } catch (RuntimeException e) {
            Log.w(TAG, "setApplicationHidden refused: " + e.getClass().getSimpleName());
            return false;
        }
    }

    static boolean installExisting(Context c, String pkg) {
        try {
            return isDeviceOwner(c) && dpm(c).installExistingPackage(admin(c), pkg);
        } catch (RuntimeException e) {
            Log.w(TAG, "installExistingPackage refused: " + e.getClass().getSimpleName());
            return false;
        }
    }

    static boolean isSystemApp(Context c, String pkg) {
        try {
            ApplicationInfo ai = c.getPackageManager().getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES);
            return (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** The app's name as the phone shows it, or the package when unknown. */
    static String appLabel(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    static Intent launchIntent(Context c, String pkg) {
        return c.getPackageManager().getLaunchIntentForPackage(pkg);
    }

    /** Lists packages that act as a home screen or dialer, other than this app. */
    static List<String> handlersOf(Context c, Intent intent) {
        List<String> out = new ArrayList<>();
        for (android.content.pm.ResolveInfo ri : c.getPackageManager().queryIntentActivities(intent,
                PackageManager.MATCH_ALL)) {
            String p = ri.activityInfo == null ? null : ri.activityInfo.packageName;
            if (p != null && !p.equals(c.getPackageName()) && !out.contains(p)) out.add(p);
        }
        return out;
    }
}
