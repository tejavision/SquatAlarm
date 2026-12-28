package com.divinestudio.squatalarm;

import android.Manifest;
import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import androidx.webkit.WebViewAssetLoader;
import androidx.credentials.CredentialManager;
import androidx.credentials.CredentialManagerCallback;
import androidx.credentials.GetCredentialRequest;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.exceptions.GetCredentialException;
import androidx.credentials.CustomCredential;
import com.google.android.libraries.identity.googleid.GetGoogleIdOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;


/**
 * The only screen. A WebView draws the interface and this class does everything a web page
 * cannot: real alarms, the full-screen ring, the camera permission, battery exemption,
 * Google sign-in. 5.4 dropped the ad banner: it earned nothing on a sideloaded build and its SDK
 * was the only third-party code running during startup.
 */
public class MainActivity extends Activity {

    private static final int REQ_PERM = 41;
    // Web OAuth client of his Firebase project squat-alarm-64441.
    private static final String WEB_CLIENT_ID =
            "981380589561-o7q2jskdena6aah2f8mqskci79jpuupl.apps.googleusercontent.com";

    private WebView web;
    private WebViewAssetLoader assetLoader;
    private LinearLayout root;
    private boolean pageReady = false;
    private boolean ringPending = false;
    private boolean askedExact = false;
    private PermissionRequest pendingGrant;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Crash.install(this);
        try {
            startUi();
        } catch (Throwable t) {
            // 5.4: never close silently. Save it, show it, let him copy it.
            Crash.save(this, t);
            Store.log(this, "startup failed: " + t);
            showCrash("Squat Alarm could not finish starting.", t);
            return;
        }
        String previous = Crash.last(this);
        if (previous != null && previous.length() > 0) {
            Store.log(this, "showing the previous crash");
            showCrash("The last time the app opened it closed early. Here is what it hit.", previous);
        }
    }

    private void startUi() {
        Store.log(this, "onCreate");

        // Come up over the lock screen and wake the screen.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                    | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
            if (km != null) km.requestDismissKeyguard(this, null);
        }
        Notifier.ensureChannel(this);

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF06060C);

        // 6.0: serve the bundled page over an https origin instead of file://, so the pose model
        // and its weight files can be fetched from inside the WebView (file:// fetch is blocked).
        assetLoader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        web.setBackgroundColor(0xFF06060C);
        web.addJavascriptInterface(new Bridge(), "Native");

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest request) {
                boolean cam = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
                if (cam) {
                    request.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
                } else {
                    pendingGrant = request;
                    requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_PERM);
                }
            }

            @Override
            public void onPermissionRequestCanceled(PermissionRequest request) {
                pendingGrant = null;
            }
        });

        web.setWebViewClient(new WebViewClient() {
            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(
                    WebView v, android.webkit.WebResourceRequest request) {
                return assetLoader.shouldInterceptRequest(request.getUrl());
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                pageReady = true;
                Store.log(MainActivity.this, "ui ready");
                if (ringPending || Store.ringing(MainActivity.this)) sendRing();
            }
        });

        web.loadUrl("https://appassets.androidplatform.net/assets/index.html");
        root.addView(web, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);

        askStartupPermissions();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent i) {
        if (i == null) return;
        boolean ring = i.getBooleanExtra("ring", false) || Store.ringing(this);
        if (ring) {
            ringPending = true;
            sendRing();
        }
    }

    private void sendRing() {
        if (!pageReady) return;
        ringPending = false;
        web.post(() -> web.evaluateJavascript("window.onNativeRing&&window.onNativeRing()", null));
    }

    private void js(String code) {
        web.post(() -> {
            try { web.evaluateJavascript(code, null); } catch (Exception ignored) {}
        });
    }

    // ---------------- permissions ----------------

    private void askStartupPermissions() {
        java.util.ArrayList<String> ask = new java.util.ArrayList<>();
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ask.add(Manifest.permission.CAMERA);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ask.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!ask.isEmpty()) requestPermissions(ask.toArray(new String[0]), REQ_PERM);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == REQ_PERM && pendingGrant != null) {
            if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                pendingGrant.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
            } else {
                pendingGrant.deny();
            }
            pendingGrant = null;
        }
        js("window.onNative&&window.onNative()");
    }

    private boolean ignoringBattery() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void openBatterySettings() {
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
            catch (Exception ignored) {}
        }
    }

    private void openFsiSettings() {
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT);
                i.setData(Uri.parse("package:" + getPackageName()));
                startActivity(i);
                return;
            } catch (Exception ignored) {}
        }
        try {
            Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(i);
        } catch (Exception ignored) {}
    }

    private void openExactSettings() {
        Intent i = Scheduler.exactAlarmSettings(this);
        if (i != null) {
            try { startActivity(i); return; } catch (Exception ignored) {}
        }
        Toast.makeText(this, "This Android version has no exact-alarm switch.", Toast.LENGTH_LONG).show();
    }

    /**
     * 5.3: without this the alarm is only an inexact one and Doze may hold it for a long time.
     * Asked once per app run, right after the first alarm is saved, so it happens at the moment
     * the user cares instead of behind a button they never press.
     */
    private void askForAlarmPermissions() {
        runOnUiThread(() -> {
            try {
                if (!Scheduler.canExact(MainActivity.this)) {
                    if (!askedExact) {
                        askedExact = true;
                        Store.log(MainActivity.this, "exact-alarm grant missing, opening settings");
                        openExactSettings();
                    }
                    return;
                }
                if (!ignoringBattery()) openBatterySettings();
            } catch (Exception e) {
                Store.log(MainActivity.this, "permission prompt failed: " + e);
            }
        });
    }

    // ---------------- js bridge ----------------

    class Bridge {

        @JavascriptInterface
        public String getState() {
            try {
                JSONObject o = new JSONObject();
                JSONArray list = Store.alarms(MainActivity.this);
                for (int i = 0; i < list.length(); i++) {
                    JSONObject a = list.optJSONObject(i);
                    if (a == null) continue;
                    a.put("next", Scheduler.nextFor(a.optInt("hour", 6), a.optInt("minute", 0), a.optInt("days", 0)));
                }
                o.put("alarms", list);
                o.put("ringing", Store.ringing(MainActivity.this));
                o.put("ringTarget", Store.ringTarget(MainActivity.this));
                o.put("ringLabel", Store.ringLabel(MainActivity.this));
                o.put("name", Store.profileName(MainActivity.this));
                o.put("email", Store.profileEmail(MainActivity.this));
                o.put("cam", checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED);
                o.put("notif", Build.VERSION.SDK_INT < 33
                        || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED);
                o.put("exact", Scheduler.canExact(MainActivity.this));
                o.put("fsi", Notifier.canFullScreen(MainActivity.this));
                o.put("batt", ignoringBattery());
                o.put("ourNext", Store.sp(MainActivity.this).getLong("ourNext", 0));
                o.put("androidNext", Scheduler.androidNext(MainActivity.this));
                o.put("androidOurs", Scheduler.androidNextIsOurs(MainActivity.this));
                o.put("sdk", Build.VERSION.SDK_INT);
                return o.toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public int saveAlarm(String json) {
            if (Store.ringing(MainActivity.this)) return -1;   // locked while ringing
            try {
                JSONObject in = new JSONObject(json);
                JSONArray a = Store.alarms(MainActivity.this);
                long id = in.optLong("id", 0);
                if (id == 0) id = System.currentTimeMillis() % 1000000;
                in.put("id", id);
                in.put("enabled", true);
                boolean replaced = false;
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i);
                    if (o != null && o.optLong("id") == id) { a.put(i, in); replaced = true; break; }
                }
                if (!replaced) a.put(in);
                Store.saveAlarms(MainActivity.this, a);
                Scheduler.armAll(MainActivity.this);
                Store.log(MainActivity.this, "saved alarm " + id + " " + in.optInt("hour") + ":" + in.optInt("minute"));
                askForAlarmPermissions();
                return (int) id;
            } catch (Exception e) {
                Store.log(MainActivity.this, "save failed: " + e);
                return -1;
            }
        }

        @JavascriptInterface
        public void deleteAlarm(int id) {
            if (Store.ringing(MainActivity.this)) return;
            JSONArray a = Store.alarms(MainActivity.this);
            JSONArray out = new JSONArray();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && o.optLong("id") != id) out.put(o);
            }
            Store.saveAlarms(MainActivity.this, out);
            Scheduler.disarm(MainActivity.this, id);
            Scheduler.armAll(MainActivity.this);
        }

        @JavascriptInterface
        public void setEnabled(int id, boolean on) {
            if (Store.ringing(MainActivity.this)) return;
            JSONArray a = Store.alarms(MainActivity.this);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && o.optLong("id") == id) {
                    try { o.put("enabled", on); } catch (Exception ignored) {}
                }
            }
            Store.saveAlarms(MainActivity.this, a);
            Scheduler.armAll(MainActivity.this);
        }

        @JavascriptInterface
        public void dismiss() {
            Intent i = new Intent(MainActivity.this, AlarmService.class);
            i.setAction(AlarmService.ACTION_STOP);
            try { startService(i); } catch (Exception ignored) {}
            Store.setRinging(MainActivity.this, false, 0, "", 10);
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(Notifier.ID);
            Store.log(MainActivity.this, "dismissed by user");
        }

        @JavascriptInterface
        public void test(int target) {
            Store.setRinging(MainActivity.this, true, 0, "Test", target);
            Intent i = new Intent(MainActivity.this, AlarmReceiver.class);
            i.setAction(Scheduler.ACTION_RING);
            i.putExtra("id", 0L);
            sendBroadcast(i);
            sendRing();
        }

        @JavascriptInterface
        public void requestPermissions() {
            runOnUiThread(() -> {
                askStartupPermissions();
                if (!Scheduler.canExact(MainActivity.this)) openExactSettings();
                else if (!Notifier.canFullScreen(MainActivity.this)) openFsiSettings();
                else if (!ignoringBattery()) openBatterySettings();
            });
        }

        @JavascriptInterface public void openFsi() { runOnUiThread(MainActivity.this::openFsiSettings); }
        @JavascriptInterface public void openBattery() { runOnUiThread(MainActivity.this::openBatterySettings); }
        @JavascriptInterface public void openExact() { runOnUiThread(MainActivity.this::openExactSettings); }

        /** Torch for a dark room. The WebView's own torch constraint is tried first; this is the
         *  fallback for when the camera stack refuses it. No extra permission: CAMERA is enough. */
        @JavascriptInterface
        public void torch(final boolean on) {
            runOnUiThread(() -> {
                try {
                    android.hardware.camera2.CameraManager cm =
                            (android.hardware.camera2.CameraManager) getSystemService(CAMERA_SERVICE);
                    if (cm == null) return;
                    for (String id : cm.getCameraIdList()) {
                        android.hardware.camera2.CameraCharacteristics ch = cm.getCameraCharacteristics(id);
                        Boolean flash = ch.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE);
                        Integer facing = ch.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING);
                        if (flash != null && flash && facing != null
                                && facing == android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK) {
                            cm.setTorchMode(id, on);
                            Store.log(MainActivity.this, "torch " + (on ? "on" : "off") + " (native)");
                            return;
                        }
                    }
                    Store.log(MainActivity.this, "torch: this phone reports no flash unit");
                } catch (Exception e) {
                    Store.log(MainActivity.this, "torch failed: " + e);
                }
            });
        }

        @JavascriptInterface
        public void log(String m) {
            try { Store.log(MainActivity.this, "js: " + m); } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public String getLog() { return Store.getLog(MainActivity.this); }

        @JavascriptInterface
        public void clearLog() { Store.clearLog(MainActivity.this); }

        @JavascriptInterface
        public void signIn() {
            runOnUiThread(() -> {
                try {
                    CredentialManager cm = CredentialManager.create(MainActivity.this);
                    GetGoogleIdOption opt = new GetGoogleIdOption.Builder()
                            .setFilterByAuthorizedAccounts(false)
                            .setServerClientId(WEB_CLIENT_ID)
                            .setAutoSelectEnabled(false)
                            .build();
                    GetCredentialRequest req = new GetCredentialRequest.Builder()
                            .addCredentialOption(opt).build();
                    cm.getCredentialAsync(MainActivity.this, req, null, getMainExecutor(),
                            new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
                                @Override
                                public void onResult(GetCredentialResponse r) {
                                    try {
                                        if (r.getCredential() instanceof CustomCredential) {
                                            GoogleIdTokenCredential g =
                                                    GoogleIdTokenCredential.createFrom(r.getCredential().getData());
                                            Store.setProfile(MainActivity.this, g.getDisplayName(), g.getId());
                                            Store.log(MainActivity.this, "signed in as " + g.getId());
                                            js("window.onNative&&window.onNative()");
                                        }
                                    } catch (Exception e) {
                                        js("window.onSignInError&&window.onSignInError('Could not read the Google account')");
                                    }
                                }

                                @Override
                                public void onError(GetCredentialException e) {
                                    Store.log(MainActivity.this, "sign-in error: " + e.getMessage());
                                    js("window.onSignInError&&window.onSignInError("
                                            + JSONObject.quote(String.valueOf(e.getMessage())) + ")");
                                }
                            });
                } catch (Exception e) {
                    js("window.onSignInError&&window.onSignInError("
                            + JSONObject.quote(String.valueOf(e.getMessage())) + ")");
                }
            });
        }

        @JavascriptInterface
        public void signOut() {
            Store.setProfile(MainActivity.this, "", "");
            js("window.onNative&&window.onNative()");
        }
    }

    // ---------------- crash screen ----------------

    /**
     * A plain native screen: the error in monospace, a Copy button and a way into the app.
     * It is built by hand so it cannot itself depend on the WebView or on any library.
     */
    private void showCrash(String headline, Throwable t) {
        java.io.StringWriter sw = new java.io.StringWriter();
        t.printStackTrace(new java.io.PrintWriter(sw));
        showCrash(headline, sw.toString());
    }

    private void showCrash(String headline, final String detail) {
        try {
            float d = getResources().getDisplayMetrics().density;
            int pad = (int) (18 * d);

            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackgroundColor(0xFF06060C);
            box.setPadding(pad, pad + (int) (24 * d), pad, pad);

            TextView title = new TextView(this);
            title.setText("Squat Alarm");
            title.setTextColor(0xFFEEF0FF);
            title.setTextSize(22);
            box.addView(title);

            TextView head = new TextView(this);
            head.setText(headline);
            head.setTextColor(0xFFB9BED6);
            head.setTextSize(14);
            head.setPadding(0, (int) (6 * d), 0, (int) (12 * d));
            box.addView(head);

            TextView body = new TextView(this);
            body.setText(detail);
            body.setTextColor(0xFFEEF0FF);
            body.setTextSize(11);
            body.setTypeface(android.graphics.Typeface.MONOSPACE);
            body.setTextIsSelectable(true);
            ScrollView sc = new ScrollView(this);
            sc.addView(body);
            box.addView(sc, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            Button copy = new Button(this);
            copy.setText("Copy the error");
            copy.setOnClickListener(v -> {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Squat Alarm error", detail));
                    Toast.makeText(this, "Copied. Paste it anywhere.", Toast.LENGTH_LONG).show();
                } catch (Exception e) {
                    Toast.makeText(this, "Copy failed: " + e, Toast.LENGTH_LONG).show();
                }
            });
            box.addView(copy);

            Button open = new Button(this);
            open.setText("Open the app anyway");
            open.setOnClickListener(v -> {
                Crash.clear(this);
                recreate();
            });
            box.addView(open);

            Button reset = new Button(this);
            reset.setText("Clear this message");
            reset.setOnClickListener(v -> {
                Crash.clear(this);
                Toast.makeText(this, "Cleared. Reopen the app.", Toast.LENGTH_SHORT).show();
            });
            box.addView(reset);

            setContentView(box);
        } catch (Throwable ignored) {
            // If even this fails there is nothing left to try.
        }
    }

    // ---------------- lifecycle ----------------

    @Override
    public void onBackPressed() {
        if (Store.ringing(this)) return;      // no escape while it rings
        moveTaskToBack(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 5.3: a force-stop or an OEM cleanup can cancel every alarm this app owns, and the app
        // is opened far more often than the phone is rebooted. Re-arm on every open.
        try { Scheduler.armAll(this); } catch (Exception ignored) {}
        js("window.onNative&&window.onNative()");
    }

    @Override
    protected void onPause() {
        super.onPause();
        // 6.3: tell the page, so it can stop the camera and the torch when the app leaves the screen.
        js("window.onAppPause&&window.onAppPause()");
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
    }
}
