package com.divinestudio.squatalarm;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.io.PrintWriter;
import java.io.StringWriter;

/**
 * Keeps the last crash instead of letting it disappear.
 *
 * 5.3 closed silently during startup and there was nothing to look at. This writes the stack
 * trace, the Android version and the phone model to the app's own storage before the process
 * dies, and the next launch puts it on screen with a Copy button.
 */
public final class Crash {

    private static final String P = "squat_crash";

    private Crash() {}

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(P, Context.MODE_PRIVATE);
    }

    /** Installs a handler that saves the trace, then lets Android do what it normally does. */
    static void install(final Context context) {
        final Context app = context.getApplicationContext();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try { save(app, error); } catch (Throwable ignored) { }
            if (previous != null) previous.uncaughtException(thread, error);
        });
    }

    static void save(Context c, Throwable e) {
        StringWriter sw = new StringWriter();
        sw.write("Squat Alarm crash\n");
        sw.write("Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\n");
        sw.write(Build.MANUFACTURER + " " + Build.MODEL + "\n");
        sw.write("when: " + new java.util.Date().toString() + "\n\n");
        e.printStackTrace(new PrintWriter(sw));
        String text = sw.toString();
        if (text.length() > 12000) text = text.substring(0, 12000);
        sp(c).edit().putString("last", text).apply();
    }

    static String last(Context c) {
        return sp(c).getString("last", "");
    }

    static void clear(Context c) {
        sp(c).edit().remove("last").apply();
    }
}
