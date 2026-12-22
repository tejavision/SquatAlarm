package com.divinestudio.squatalarm;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;

/** Makes the noise and keeps the phone awake while the alarm rings. */
public class AlarmService extends Service {

    public static final String ACTION_START = "start";
    public static final String ACTION_STOP = "stop";

    private Ringtone ringtone;
    private Vibrator vibrator;
    private PowerManager.WakeLock wake;

    @Override
    public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action) || !Store.ringing(this)) {
            stopEverything();
            return START_NOT_STICKY;
        }
        startForeground(Notifier.ID, Notifier.build(this, true));
        startNoise();
        return START_STICKY;
    }

    private void startNoise() {
        if (wake == null) {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "squat:ring");
                wake.setReferenceCounted(false);
                wake.acquire(15 * 60 * 1000L);
            }
        }
        if (ringtone == null) {
            try {
                Uri u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
                if (u == null) u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
                ringtone = RingtoneManager.getRingtone(this, u);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    ringtone.setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build());
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) ringtone.setLooping(true);
                ringtone.play();
                Store.log(this, "ringtone playing");
            } catch (Exception e) {
                Store.log(this, "ringtone failed: " + e);
            }
        }
        if (vibrator == null) {
            vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (vibrator != null && vibrator.hasVibrator()) {
                long[] pattern = {0, 700, 500, 700, 500, 1200, 800};
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0));
                } else {
                    vibrator.vibrate(pattern, 0);
                }
            }
        }
    }

    private void stopEverything() {
        try { if (ringtone != null) { ringtone.stop(); ringtone = null; } } catch (Exception ignored) {}
        try { if (vibrator != null) { vibrator.cancel(); vibrator = null; } } catch (Exception ignored) {}
        try { if (wake != null && wake.isHeld()) wake.release(); wake = null; } catch (Exception ignored) {}
        Store.setRinging(this, false, 0, "", 10);
        stopForeground(true);
        stopSelf();
        Store.log(this, "alarm stopped");
    }

    @Override
    public void onDestroy() {
        stopEverything();
        super.onDestroy();
    }
}
