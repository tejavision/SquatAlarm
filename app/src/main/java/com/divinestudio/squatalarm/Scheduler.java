package com.divinestudio.squatalarm;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;

/**
 * Arms real alarms.
 *
 * Android 12+ rules that this class exists to satisfy:
 *  - SCHEDULE_EXACT_ALARM must be granted, otherwise setAlarmClock / setExactAndAllowWhileIdle
 *    throw SecurityException. We ask for it and fall back to an inexact alarm if it is refused.
 *  - setAlarmClock is the strongest form: it survives Doze, shows the system alarm icon and is
 *    the one Android lets through to a background app.
 *  - Every alarm has to be re-armed after a reboot or a package update.
 */
public class Scheduler {

    public static final String ACTION_RING = "com.divinestudio.squatalarm.RING";

    static AlarmManager am(Context c) {
        return (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    }

    public static boolean canExact(Context c) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AlarmManager a = am(c);
            return a != null && a.canScheduleExactAlarms();
        }
        return true;
    }

    static PendingIntent ringIntent(Context c, long id) {
        Intent i = new Intent(c, AlarmReceiver.class);
        i.setAction(ACTION_RING);
        i.putExtra("id", id);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(c, (int) (id & 0x7fffffff), i, flags);
    }

    static PendingIntent showIntent(Context c) {
        Intent i = new Intent(c, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(c, 4242, i, flags);
    }

    /** Next wall-clock time for an alarm's hour/minute/day mask, strictly in the future. */
    public static long nextFor(int hour, int minute, int days) {
        Calendar now = Calendar.getInstance();
        Calendar c = (Calendar) now.clone();
        c.set(Calendar.HOUR_OF_DAY, hour);
        c.set(Calendar.MINUTE, minute);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        if (!c.after(now)) c.add(Calendar.DAY_OF_YEAR, 1);
        if (days == 0) return c.getTimeInMillis();
        // day mask: bit 0 = Monday ... bit 6 = Sunday (Calendar: Sunday = 1)
        for (int i = 0; i < 8; i++) {
            int calDay = c.get(Calendar.DAY_OF_WEEK);          // 1..7, Sunday first
            int idx = (calDay + 5) % 7;                        // Monday = 0
            if ((days & (1 << idx)) != 0 && c.getTimeInMillis() > now.getTimeInMillis()) {
                return c.getTimeInMillis();
            }
            c.add(Calendar.DAY_OF_YEAR, 1);
        }
        return c.getTimeInMillis();
    }

    public static void arm(Context c, long id, long at) {
        AlarmManager a = am(c);
        if (a == null) return;
        PendingIntent pi = ringIntent(c, id);
        String how;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                a.setAlarmClock(new AlarmManager.AlarmClockInfo(at, showIntent(c)), pi);
                how = "setAlarmClock";
            } else {
                a.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                how = "setExactAndAllowWhileIdle";
            }
        } catch (SecurityException e) {
            // No exact-alarm permission: still ring, just not to the second.
            a.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            how = "INEXACT (exact-alarm permission missing)";
        }
        Store.log(c, "armed id=" + id + " at=" + at + " via " + how);
    }

    public static void disarm(Context c, long id) {
        AlarmManager a = am(c);
        if (a != null) a.cancel(ringIntent(c, id));
    }

    /** Re-arms every enabled alarm from now. Called on save, on boot and on time change. */
    public static void armAll(Context c) {
        JSONArray a = Store.alarms(c);
        long soonest = Long.MAX_VALUE;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            long id = o.optLong("id");
            if (!o.optBoolean("enabled", true)) { disarm(c, id); continue; }
            long at = nextFor(o.optInt("hour", 6), o.optInt("minute", 0), o.optInt("days", 0));
            arm(c, id, at);
            if (at < soonest) soonest = at;
        }
        Store.sp(c).edit().putLong("ourNext", soonest == Long.MAX_VALUE ? 0 : soonest).apply();
        Store.log(c, "armAll done, " + a.length() + " alarm(s)");
    }

    public static long androidNext(Context c) {
        AlarmManager a = am(c);
        if (a == null) return 0;
        AlarmManager.AlarmClockInfo i = a.getNextAlarmClock();
        return i == null ? 0 : i.getTriggerTime();
    }

    public static boolean androidNextIsOurs(Context c) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return true;
        AlarmManager a = am(c);
        if (a == null) return false;
        AlarmManager.AlarmClockInfo i = a.getNextAlarmClock();
        if (i == null) return false;
        PendingIntent p = i.getShowIntent();
        return p != null && p.getCreatorPackage() != null
                && p.getCreatorPackage().equals(c.getPackageName());
    }

    public static Intent exactAlarmSettings(Context c) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM);
            i.setData(Uri.parse("package:" + c.getPackageName()));
            return i;
        }
        return null;
    }
}
