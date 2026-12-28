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
 *  - setAlarmClock / setExactAndAllowWhileIdle need an exact-alarm grant, otherwise they throw
 *    SecurityException. The manifest asks for both SCHEDULE_EXACT_ALARM and USE_EXACT_ALARM;
 *    USE_EXACT_ALARM is granted at install to an alarm-clock app, which is why the alarm no
 *    longer depends on the user finding the "Alarms & reminders" switch.
 *  - If a grant is still missing, fall back to an exact idle-piercing alarm first and only then
 *    to an inexact one, and say which one was used in the diagnostics log.
 *  - Every alarm has to be re-armed after a reboot or a package update, and a 10-minute
 *    repeating check re-arms anything the system or an aggressive battery saver dropped.
 */
public class Scheduler {

    public static final String ACTION_RING = "com.divinestudio.squatalarm.RING";
    public static final String ACTION_SAFETY = "com.divinestudio.squatalarm.SAFETY";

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

    static PendingIntent safetyIntent(Context c) {
        Intent i = new Intent(c, SafetyReceiver.class);
        i.setAction(ACTION_SAFETY);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(c, 777, i, flags);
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
            a.setAlarmClock(new AlarmManager.AlarmClockInfo(at, showIntent(c)), pi);
            how = "setAlarmClock";
        } catch (SecurityException e1) {
            try {
                // Exact and allowed through Doze; the next best thing to an alarm clock.
                a.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                how = "setExactAndAllowWhileIdle (no exact-alarm grant)";
            } catch (SecurityException e2) {
                a.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                how = "INEXACT (no exact-alarm grant)";
            }
        }
        Store.log(c, "armed id=" + id + " at=" + at + " via " + how);
    }

    public static void disarm(Context c, long id) {
        AlarmManager a = am(c);
        if (a != null) a.cancel(ringIntent(c, id));
    }

    /**
     * A repeating, permission-free check every 10 minutes. It re-arms every alarm and rings any
     * alarm that was due but never fired, which is the case when Doze, an OEM battery saver or a
     * force-stop swallowed the real alarm.
     */
    public static void armSafetyNet(Context c) {
        AlarmManager a = am(c);
        if (a == null) return;
        try {
            long first = System.currentTimeMillis() + 5 * 60 * 1000L;
            a.setInexactRepeating(AlarmManager.RTC_WAKEUP, first, 10 * 60 * 1000L, safetyIntent(c));
        } catch (Exception e) {
            Store.log(c, "safety net failed: " + e);
        }
    }

    /** Re-arms every enabled alarm from now. Called on save, on boot, on resume and on time change. */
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
        armSafetyNet(c);
        Store.log(c, "armAll done, " + a.length() + " alarm(s)");
    }

    /** True when this calendar day is allowed by the day mask (bit 0 = Monday). */
    static boolean dayMatches(long when, int days) {
        if (days == 0) return true;                 // one-off: any day
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(when);
        int idx = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7;
        return (days & (1 << idx)) != 0;
    }

    /**
     * The id of an enabled alarm whose time has passed within the last {@code window} ms and
     * which has not rung already, or 0 when there is none.
     */
    public static long dueAlarmId(Context c, long now, long window) {
        JSONArray a = Store.alarms(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null || !o.optBoolean("enabled", true)) continue;
            long id = o.optLong("id");
            Calendar cal = Calendar.getInstance();
            cal.setTimeInMillis(now);
            cal.set(Calendar.HOUR_OF_DAY, o.optInt("hour", 6));
            cal.set(Calendar.MINUTE, o.optInt("minute", 0));
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);
            for (int back = 0; back < 2; back++) {
                long cand = cal.getTimeInMillis();
                if (cand <= now && now - cand <= window && dayMatches(cand, o.optInt("days", 0))) {
                    long fired = Store.lastFiredAt(c, id);
                    if (fired == 0 || now - fired > 12 * 60 * 1000L) return id;
                }
                cal.add(Calendar.DAY_OF_YEAR, -1);
            }
        }
        return 0;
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
