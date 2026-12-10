package pt.avotuga.os;

import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** After approvals, hidden apps or home buttons change: refresh the kiosk list and redraw the home screen. */
final class RemoteState {
    private RemoteState() {}

    static void changed(Context c) {
        AbueloDeviceAdminReceiver.enforceKioskShield(c);
        // The redraw ping must never hold up the order's report: a busy system can block
        // sendBroadcast for minutes, so it goes out on its own short-lived thread.
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                app.sendBroadcast(new Intent(FamilySyncClient.ACTION_SYNCED).setPackage(app.getPackageName()));
            } catch (RuntimeException e) {
                Log.w(CloudApi.TAG, "home redraw ping failed: " + e.getClass().getSimpleName());
            }
        }, "remote-redraw").start();
    }
}
