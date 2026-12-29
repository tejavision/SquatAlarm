# Squat Alarm 5.0 — rebuild state (22 Dec 2026, 2:55pm)

## Why this exists
He reported the 19 Dec app (v4/v4.1, `com.divinestudio.squatalarm`) never rang at the set time and
never opened the camera. The original source and signing key were saved to `/downloads` of a
previous session (`squatalarm-v4-source-a2acb44f.tgz`, `squat-24db79af.jks`); `/downloads` is
per-session scratch and is now empty, so both are gone. This directory is the rebuilt app.

## What was recovered from the build transcript (observations, agent 01MA4Y0338NKSMJMVQ3KF4DYPV)
- v4 `app/build.gradle` (Firebase + AdMob + signing), manifest, `Ads.java`, `GoogleAuth.java`.
- v2 Java: Store, Scheduler, Core, Ringer, AlarmService, AlarmReceiver, BootReceiver, MainActivity.
- The v2 HTML/CSS shell, his brand palette (`#06060c` bg, `#2d7bff` blue, `#8b5cf6` violet).
- AdMob publisher `ca-app-pub-4102483251830662` with units 4536787902 / 9791471242 / 2675719357.
- Firebase project `squat-alarm-64441` (project number 981380589561); web OAuth client
  `981380589561-o7q2jskdena6aah2f8mqskci79jpuupl.apps.googleusercontent.com`.
- NOT recoverable: `detector.js` (never written by a recorded command), the demo mp4s, the voice
  clips, the alarm wavs, `google-services.json`, the old keystore.

## Root causes of the two reported bugs (found in the recovered v2/v4 code)
1. **Never rang.** v2 `Scheduler` used `AlarmManager.set()` / `setRepeating()` style scheduling
   without `setAlarmClock`/`setExactAndAllowWhileIdle`, and the manifest had no
   `SCHEDULE_EXACT_ALARM`, so on Android 12+ the alarm was inexact and Doze could hold it for
   hours. Nothing re-armed alarms after a reboot either.
2. **Camera screen never opened.** The ring path relied on starting an activity from the
   background. On Android 10+ that is blocked, and with no `USE_FULL_SCREEN_INTENT`
   notification there was no route to the screen; without `POST_NOTIFICATIONS` (13+) even the
   notification would not appear. The WebView also had no `onPermissionRequest` grant, so
   `getUserMedia` could never have got the camera even when the screen did open.

## What 5.0 does (this source)
- `Scheduler`: `setAlarmClock` (falls back to `setExactAndAllowWhileIdle`, then to an inexact
  alarm if the exact permission is refused), `canScheduleExactAlarms()` check,
  `nextFor()` day-mask maths, `armAll()` on save/boot/time change, `getNextAlarmClock()`
  read back so the UI can prove Android holds it.
- `AlarmReceiver`: marks ringing, posts the high-importance full-screen-intent notification,
  starts `AlarmService` as a foreground service (allowed from an exact alarm), re-arms repeats.
- `AlarmService`: foreground service (`mediaPlayback`), loops the system alarm ringtone on
  `USAGE_ALARM`, repeating vibration, partial wake lock for 15 min.
- `Notifier`: channel `alarm_ring` at IMPORTANCE_HIGH, `setFullScreenIntent(..., true)`,
  `CATEGORY_ALARM`, `canUseFullScreenIntent()` check (API 34+).
- `MainActivity`: `setShowWhenLocked` + `setTurnScreenOn` + keyguard dismiss, WebView
  `onPermissionRequest` granting `RESOURCE_VIDEO_CAPTURE`, runtime CAMERA +
  POST_NOTIFICATIONS requests, exact-alarm settings intent, battery-optimisation request,
  FSI settings intent, back button dead while ringing, Google sign-in via Credential Manager
  with the web client id (no Firebase dependency), AdMob banner on Google test units.
- UI: loading screen, alarm list with an "Android confirmed" banner, edit sheet with the squat
  stepper hard-clamped 5..50 (locked while ringing, `saveAlarm` returns -1), optional
  push-ups/claps, ring screen with camera, live count, progress bar, demo video slot,
  warm-up timers, guest/Google profile, diagnostics log.

## Build (not yet run to completion — box was I/O-bound this run)
Toolchain already downloaded and unpacked at `/workspace/tc` (scratch; re-download if gone):
`jdk` (Temurin 17), `gradle` (8.11.1), `sdk/build-tools/35.0.0`, `sdk/platforms/android-35`.

```bash
export JAVA_HOME=/workspace/tc/jdk; export PATH=$JAVA_HOME/bin:$PATH
cd /workspace/squatalarm
/workspace/tc/gradle/bin/gradle assembleRelease --no-daemon \
  -Dorg.gradle.jvmargs="-Xmx1200m -XX:MaxMetaspaceSize=384m"
# APK: app/build/outputs/apk/release/app-release.apk
/workspace/tc/sdk/build-tools/35.0.0/apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
/workspace/tc/sdk/build-tools/35.0.0/aapt2 dump badging app/build/outputs/apk/release/app-release.apk
```
Keystore: `keys/squat-release.jks`, alias `squat`. The keystore file and its password are NOT in this
repo on purpose (the repo is public). They are held by the agent workspace that built 5.0; every
future update must be signed with that same key or Android refuses to install the update over this
version.

## Done
- Built and signed: `release/SquatAlarm-5.0.apk` (5.2 MB, com.divinestudio.squatalarm 5.0, targetSdk 35).
- Published as a GitHub release asset: https://github.com/tejavision/SquatAlarm/releases/download/v5.0/SquatAlarm-5.0.apk

## Still to do
1. Run the Gradle build; fix whatever compile errors it reports (AdMob/Credential Manager APIs are
   the likely spots).
2. Re-download demo clips into `app/src/main/assets/demo/{sq,pu,cl,wu}.mp4` (the UI hides the
   element if a clip is missing). Original sources were Wikimedia Commons
   (`Squat_-_exercise_demonstration_video.webm`, `Push-up_-_exercise_demonstration_video.webm`) and
   Mixkit free stock (`assets.mixkit.co/videos/<id>/<id>-720.mp4`).
3. Publish: repo `tejavision/SquatAlarm` + release asset, plain APK URL. SSH push works after
   `ssh-keygen -t ed25519 -N '' -f ~/.ssh/id_ed25519` (Instinct-managed key authenticates as
   tejavision); repo creation needs the browser or the GitHub API.
4. Replace the AdMob test app id/unit with his real ones only once the app is on Play; test units
   are the correct choice for a sideloaded build he will actually tap.

## 6.4 — skeleton overlay
The ring screen now draws a canvas over the camera: bones between shoulders, elbows, wrists, hips,
knees and ankles, a dot on each joint, and the joint that decides the current rep ringed with its
live value and the threshold it is judged against (knee for squats and wall sit, elbow for
push-ups, ankles for jumping jacks and skipping).

- It draws the keypoints the counter already received. There is no second inference pass, so it
  cannot change a count and is not claimed to make counting more accurate.
- Only those six joint pairs are ever drawn. No face points, no frames stored, nothing uploaded.
- The 2D canvas is sized to the screen at device pixel ratio, capped at 2. If the rolling average
  draw time goes over 2 ms it drops to every second set of keypoints and comes back up if the
  phone turns out to be fast enough; both moves are logged to Diagnostics.
- `Bones on/off` in the ring controls hides it, and the choice is kept in localStorage.
- Keypoints are normalised to 0..1 right after inference. Before this, the skipping and wall-sit
  rules compared against 0.02 in raw pixel coordinates, which made the wall sit read "sitting"
  almost always and skipping count on any wobble. Both thresholds now mean what they say.

# 6.5 (29 Dec 2026) — both cameras, framing guidance, counting at distance

His voice note that morning: the skeleton is not picking up his bones, the workout is not counting,
only half his legs are in view, head/wrists/shoulders are not tracked, the camera is blurry, and he
wants to choose front or back.

1. **Camera choice.** `startCam()` asks for `facingMode` `back` (new default) or `user`, at
   1280x720 with continuous autofocus where the device offers it. The choice is saved in
   `localStorage` (`tfCam`) and applies to the ring screen and the test alarm. A "Camera: back/front"
   button on the ring screen switches mid-set without losing the reps already counted. The preview
   is mirrored for the front camera only, and the model is fed the unmirrored frame; keypoints are
   mirrored after unmapping so the bones sit on the body in both modes. The torch is only used on
   the back camera (a front camera has no flash, and the native fallback would light the wrong way).
2. **Framing guidance.** A `#guide` strip under the exercise hint says what to fix in plain words:
   "Only your top half is in view. Step back until your feet are visible, and prop the phone up
   instead of holding it", "You are small in the frame. Move closer", "Too dark to see you", "The
   picture is soft. Wipe the lens". Each condition must hold for several frames, and the message
   clears as soon as the picture is usable, so one bad frame cannot leave a warning on screen.
3. **Skeleton.** Joints are drawn from score 0.12 upward, dimmed by confidence, instead of the whole
   skeleton vanishing below 0.3. The last drawing is kept for 1.2 s when a frame finds nobody. A pose
   call that stalls for 2.5 s is abandoned instead of freezing the overlay for the rest of the set.
   Claps are now counted from the wrists (distance in shoulder widths) instead of the movement
   fallback, so push-ups and claps need only the upper body.
4. **Counting at distance.** The frame handed to the model is cropped to the body found in the
   previous frame (square crop, so joint angles are not distorted), which makes a person 2-3 m away
   as large in the 256x256 input as one at arm's length. The "joint is seen" score floor drops from
   0.22 to 0.13 when the body fills less than half the frame, and the skipping hop threshold is now a
   fraction of body height instead of a fixed 2% of the frame.

Verified in headless Chrome (no device): the pose model runs, the skeleton aligns on a still frame,
squats count at arm's length and at 42% frame height (3 reps each in the same window), the framing
message appears when the legs are cut out of frame, camera switching restarts the stream with the
right facing mode and keeps the count, and each guidance branch was exercised directly.
Not verifiable without his phone: the real camera, the torch, autofocus, alarms and the lock screen.
