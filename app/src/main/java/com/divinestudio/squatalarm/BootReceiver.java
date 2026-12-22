package com.divinestudio.squatalarm;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Android forgets every alarm when the phone restarts. Put them back. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        String a = intent == null ? "" : String.valueOf(intent.getAction());
        Store.log(c, "boot/time event: " + a);
        Scheduler.armAll(c);
    }
}
