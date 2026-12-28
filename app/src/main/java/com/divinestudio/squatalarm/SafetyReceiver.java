package com.divinestudio.squatalarm;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * The safety net, every 10 minutes.
 *
 * Two things go wrong on real phones and neither is visible from inside the app:
 *  - Doze or an OEM battery saver can hold an alarm past its time, or drop it when the app is
 *    force-stopped in the background. A force-stop also cancels every alarm the app owns.
 *  - A repeating alarm set with setInexactRepeating is one of the few things Android keeps
 *    delivering to a sleeping app without any exact-alarm grant.
 *
 * So on every tick: put every alarm back into AlarmManager, and if one was due in the last ten
 * minutes and never rang, ring it now.
 */
public class SafetyReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context c, Intent intent) {
        Scheduler.armAll(c);

        long now = System.currentTimeMillis();
        long id = Scheduler.dueAlarmId(c, now, 10 * 60 * 1000L);
        if (id != 0 && !Store.ringing(c)) {
            Intent ring = new Intent(c, AlarmReceiver.class);
            ring.setAction(Scheduler.ACTION_RING);
            ring.putExtra("id", id);
            try {
                c.sendBroadcast(ring);
                Store.log(c, "safety net rang missed alarm id=" + id);
            } catch (Exception e) {
                Store.log(c, "safety net ring failed: " + e);
            }
        }
    }
}
