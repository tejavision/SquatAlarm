package com.divinestudio.squatalarm;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import org.json.JSONObject;

/**
 * Fires at the alarm time. Three things must happen here, in this order:
 *  1. mark the app as ringing, so the UI opens the ring screen;
 *  2. post the full-screen-intent notification (this is what opens the camera screen
 *     over the lock screen);
 *  3. start the foreground service that actually makes the sound.
 */
public class AlarmReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context c, Intent intent) {
        long id = intent.getLongExtra("id", 0);
        JSONObject a = Store.find(c, id);
        String label = a == null ? "" : a.optString("label", "");
        int target = a == null ? 10 : a.optInt("target", 10);

        Store.setRinging(c, true, id, label, target);
        Store.setFired(c, id);
        Store.log(c, "ALARM FIRED id=" + id + " label=" + label);

        Notifier.ensureChannel(c);
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            try {
                nm.notify(Notifier.ID, Notifier.build(c, true));
                Store.log(c, "full-screen notification posted, allowed=" + Notifier.canFullScreen(c));
            } catch (Exception e) {
                Store.log(c, "notification failed: " + e);
            }
        }

        Intent svc = new Intent(c, AlarmService.class);
        svc.setAction(AlarmService.ACTION_START);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) c.startForegroundService(svc);
            else c.startService(svc);
        } catch (Exception e) {
            Store.log(c, "service start failed: " + e);
        }

        // Keep a repeating alarm repeating.
        if (a != null) {
            long next = Scheduler.nextFor(a.optInt("hour", 6), a.optInt("minute", 0), a.optInt("days", 0));
            Scheduler.arm(c, id, next);
        }
    }
}
