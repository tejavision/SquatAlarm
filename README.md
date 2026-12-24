# SquatAlarm

**An Android alarm that will not stop until you do the squats.** Set a time and a rep count (5 to 50). When it rings, the phone wakes, opens the front camera and counts your reps; it keeps ringing until the count is done. Push-ups or claps work instead. Built for people who sleep through a normal alarm.

**[Download SquatAlarm 5.2 APK](https://github.com/tejavision/SquatAlarm/releases/latest/download/SquatAlarm-5.2.apk)** - one click, install on Android 8 or newer.

There are no screenshots here yet. The ring screen is a full-screen camera view with the live rep count and a progress bar, and it stays on top of the lock screen until the reps are done.

## Download

[SquatAlarm 5.2 APK](https://github.com/tejavision/SquatAlarm/releases/latest/download/SquatAlarm-5.2.apk) — Android 8 and newer (the exact-alarm fixes need 12+). It is a direct download, not a Play Store release, so Android will ask you to allow installs from this source.

## What it does

- **Fires on time on Android 12+.** Uses `setAlarmClock` with the exact-alarm permission, falls back to an inexact alarm if the permission is refused, and re-arms every alarm after a reboot or a time change.
- **Rings over the lock screen.** A high-importance full-screen-intent notification starts a foreground service that plays the alarm stream, vibrates and holds a wake lock until the alarm is dismissed.
- **Counts the squats on the front camera**, inside a WebView that is granted camera access, with a live count and a progress bar.
- **Shows you that Android actually holds the alarm.** The alarm list reads the next alarm back from the system, so you are not trusting the app's own word.
- Demo videos for the exercises ship inside the app, so the ring screen works offline.

## Build

JDK 17 and the Android SDK with platform 35 and build-tools 35.0.0.

```
gradle assembleRelease
```

`BUILD-NOTES.md` is the engineering log: what was broken in the 4.x builds (inexact alarms held by Doze, a camera screen that could never open on Android 10+), what 5.x changed, and how it was built.

## Feedback

Found a bug, or a rep count that does not count? [Open an issue](https://github.com/tejavision/SquatAlarm/issues/new) with your phone model and Android version, and say which exercise you used.

## Status

Not on Google Play. The banner uses Google's test ad unit, so no real ads are served. No signing key is in this repository, so the APK on the releases page was built on a development machine: a build from this source gets a different key and will not install over it.
