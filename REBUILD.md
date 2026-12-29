# Rebuilding Perfect Alarm

For an agent who has never seen this project. Read this, then the code. `BUILD-NOTES.md` is the
long engineering history; this file is only what you need to produce a working signed APK.

## What the app is

`com.divinestudio.squatalarm` — an alarm that will not stop until the user does the exercises. A
scheduled alarm opens a full-screen WebView (`app/src/main/assets/index.html`) over the lock
screen, opens the front camera, counts reps with a bundled TensorFlow.js MoveNet pose model, and
rings until the set is done. Repo: `tejavision/SquatAlarm` (public).

## Toolchain that works (verified 28-29 Dec 2026)

- JDK 17 (`JAVA_HOME` to a JDK 17; the build uses `sourceCompatibility 17`).
- Gradle **8.11.1** (no wrapper in the repo — run the distribution directly).
- Android SDK: **platform android-35** and **build-tools 35.0.0** (34.0.0 is only used for the
  `aapt2` checks). `compileSdk 35`, `minSdk 26`, `targetSdk 35`.
- AGP is resolved by the version in `build.gradle` through `pluginManagement` in
  `settings.gradle`; nothing is pinned in a wrapper properties file, so use the Gradle above.

Direct SDK zips (faster than `sdkmanager`, which times out on a slow box):

```
https://dl.google.com/android/repository/platform-35_r02.zip
https://dl.google.com/android/repository/build-tools_r35_linux.zip   # unzips as android-15
https://dl.google.com/android/repository/platform-34-ext7_r03.zip
https://dl.google.com/android/repository/build-tools_r34-linux.zip   # unzips as android-14
```

Unzip each into `$ANDROID_HOME/platforms/android-35` and `$ANDROID_HOME/build-tools/35.0.0`.
Write `local.properties` with `sdk.dir=<ANDROID_HOME>`.

## Build

```
export JAVA_HOME=<jdk17> ANDROID_HOME=<sdk> GRADLE_USER_HOME=<scratch>
<gradle-8.11.1>/bin/gradle assembleRelease --no-daemon --console=plain
```

Output: `app/build/outputs/apk/release/app-release.apk`. First run is about 80 s on a warm
dependency cache, about 35 s incremental. `gradle.properties` already sets `-Xmx1200m`,
`org.gradle.parallel=false`, `org.gradle.workers.max=1` and `android.builder.sdkDownload=false`
because the build box is small: leave those alone.

## Signing key — the one thing that must never be lost

Every release since 5.3 is signed with one key. If a build is signed with a different key Android
refuses to install it over the existing app, and the user has to uninstall and lose his alarms.

- Alias `squat`, store and key password in `keystore.properties` at the repo root.
- `keystore.properties` (root, git-ignored) must contain:

  ```
  storeFile=keys/squat-release.jks
  storePassword=<password>
  keyAlias=squat
  keyPassword=<password>
  ```

- The keystore itself belongs at `keys/squat-release.jks` (git-ignored). `app/build.gradle` reads
  `keystore.properties` from the root and signs the release build only if that file exists —
  without it you get an unsigned APK and no error.
- Certificate SHA-256: `02:E4:D0:E4:40:3F:9F:53:B4:5B:58:D6:DC:38:72:D5:BA:11:E4:9F:04:EB:C0:4A:1E:2A:66:ED:3A:60:DC:9B`
  (CN=Divine Studio, valid to 2056).
- **Backup copy: private repo `tejavision/teja-backup`, folder `keys/squatalarm/`** — the `.jks`,
  the `keystore.properties` and a short README. Restore both files from there before building a
  release. If that folder is missing, stop and ask: do not generate a new key.

## Pose model files and weight shards

All inside `app/src/main/assets/`, all bundled in the APK, nothing downloaded at runtime:

```
assets/tf.min.js                     TensorFlow.js runtime
assets/posedet.js                    @tensorflow-models/pose-detection bundle
assets/movenet/model.json            SinglePose Lightning graph
assets/movenet/group1-shard1of2.bin  Lightning weights, 2 shards, ~4.6 MB total
assets/movenet/group1-shard2of2.bin
assets/movenet-thunder/model.json    SinglePose Thunder graph
assets/movenet-thunder/group1-shard*of*.bin   Thunder weights, ~13 MB total
assets/demo/{sq,pu,cl,wu}.mp4        demo clips shown in the corner of the ring screen
```

The page starts on Lightning (`modelUrl:'movenet/model.json'`) and upgrades itself to Thunder if
inference is fast enough. The model URL is relative to the page, so the assets must keep these
paths.

`app/build.gradle` has `androidResources { noCompress 'mp4', 'wav', 'ogg', 'bin' }`. The `.bin`
shards **must** stay uncompressed or the WebView fetch of the weight files fails.

## How the WebView is wired

`MainActivity` serves the assets over `https://appassets.androidplatform.net/assets/...` using
`androidx.webkit.WebViewAssetLoader` (`addPathHandler("/assets/", AssetsPathHandler)`,
`shouldInterceptRequest` → `assetLoader.shouldInterceptRequest`), then loads
`https://appassets.androidplatform.net/assets/index.html`.

A `file://` page cannot `fetch` the weight shards, so this origin is load-bearing: keep the loader,
keep the URL, and keep `androidx.webkit:webkit` in the dependencies. The activity also grants the
WebView's `onPermissionRequest` to the camera (and the app asks for `CAMERA` at runtime) — without
both, `getUserMedia` fails and the ring screen shows the "camera is blocked" card.

The JavaScript talks to Java through `window.Native` (torch, dismiss, log, save alarm, …). The page
uses the name `Native`, not `N` — a mismatch here silently disables saving and scheduling.

## Releasing

1. Bump `versionCode` (integer, always higher than the published one) and `versionName` in
   `app/build.gradle`.
2. Build, then verify: `aapt2 dump badging` (package, versionCode, versionName, minSdk, targetSdk),
   `apksigner verify --print-certs` (cert SHA-256 must match the one above), `unzip -l` for the
   assets you expect.
3. **Replace the APK in `release/` before tagging.** `.github/workflows/release.yml` attaches
   everything matching `release/*.apk` to the new tag's release, so a stale file there ships the
   wrong build. Keep exactly one APK in `release/`.
4. Tag `v<versionName>` and push the tag (or publish a release from the web UI with the APK
   attached). Then download the published asset and compare its md5 with the local file — GitHub
   sometimes stores an upload as `Name (2).apk`, and that URL 404s.

## Checking a build without a phone

There is no emulator (no KVM). What can be verified:

- APK metadata and signing as above.
- The page itself in headless Chrome: serve `app/src/main/assets` over a local HTTP server, stub
  `window.Native`, feed a `<canvas>.captureStream()` of a real frame (or a demo clip) into the
  `<video>` so `getUserMedia` is not needed, then drive the UI and screenshot it. The pose model
  runs in the page, so rep counting and the skeleton overlay can be exercised for real.
- Everything on-device (camera, torch, alarms, ring-over-lock-screen) can only be checked by the
  user. Say so plainly instead of claiming it works.
