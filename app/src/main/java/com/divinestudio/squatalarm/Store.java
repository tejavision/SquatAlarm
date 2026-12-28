package com.divinestudio.squatalarm;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Everything the app remembers, plus a small diagnostics log. */
public class Store {

    private static final String P = "squat";
    private static final int LOG_MAX = 120;

    static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(P, Context.MODE_PRIVATE);
    }

    // ---------- alarms ----------
    static JSONArray alarms(Context c) {
        try {
            return new JSONArray(sp(c).getString("alarms", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    static void saveAlarms(Context c, JSONArray a) {
        sp(c).edit().putString("alarms", a.toString()).apply();
    }

    static JSONObject find(Context c, long id) {
        JSONArray a = alarms(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && o.optLong("id") == id) return o;
        }
        return null;
    }

    // ---------- ring state ----------
    static boolean ringing(Context c) {
        return sp(c).getBoolean("ringing", false);
    }

    static void setRinging(Context c, boolean on, long id, String label, int target) {
        SharedPreferences.Editor e = sp(c).edit();
        e.putBoolean("ringing", on);
        if (on) {
            e.putLong("ringId", id);
            e.putString("ringLabel", label == null ? "" : label);
            e.putInt("ringTarget", target);
        }
        e.apply();
    }

    static long ringId(Context c) { return sp(c).getLong("ringId", 0); }
    static String ringLabel(Context c) { return sp(c).getString("ringLabel", ""); }
    static int ringTarget(Context c) { return sp(c).getInt("ringTarget", 10); }

    // ---------- profile ----------
    static void setProfile(Context c, String name, String email) {
        sp(c).edit().putString("pName", name == null ? "" : name)
                .putString("pEmail", email == null ? "" : email).apply();
    }

    static String profileName(Context c) { return sp(c).getString("pName", ""); }
    static String profileEmail(Context c) { return sp(c).getString("pEmail", ""); }

    // ---------- last fire ----------
    /** Remembers the last alarm that actually rang, so the safety net does not ring it twice. */
    static void setFired(Context c, long id) {
        sp(c).edit().putLong("lastFiredId", id)
                .putLong("lastFiredAt", System.currentTimeMillis()).apply();
    }

    /** When this alarm last rang, or 0 if it has not rung since the app was installed. */
    static long lastFiredAt(Context c, long id) {
        if (sp(c).getLong("lastFiredId", -1) != id) return 0;
        return sp(c).getLong("lastFiredAt", 0);
    }

    // ---------- diagnostics ----------
    static void log(Context c, String msg) {
        String t = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        String line = t + "  " + msg + "\n";
        String old = sp(c).getString("log", "");
        String merged = line + old;
        if (merged.length() > 8000) merged = merged.substring(0, 8000);
        sp(c).edit().putString("log", merged).apply();
    }

    static String getLog(Context c) { return sp(c).getString("log", ""); }
    static void clearLog(Context c) { sp(c).edit().putString("log", "").apply(); }
}
