# PhoneDropWarning

[简体中文](README.md) · **English**

A phone can slip out of a jacket pocket and disappear into soft snow without a sound. PhoneDropWarning is an Android app that plays a sound you choose when it detects a likely drop, so you can turn back and follow the sound.

**This is a local debug build with a Simplified Chinese interface.** It has not been released or tested on a physical phone. Screen-off alerts may be late or missed. The first field tests will check detection and audibility during hiking, skiing, and everyday movement.

The [architecture and data flow diagram](ARCHITECTURE.md), [privacy requirements](PRIVACY.md), [device test plan](TESTING.md), and [local development guide](LOCAL-DEVELOPMENT.md) are in Chinese.

## How to use the debug build

1. **Before heading out**, choose a sensitivity and preview a built-in sound, especially if you have headphones connected. You can also choose one of three backgrounds (雪岭, 夕照, 星夜) or a custom solid color. These choices last only for the current app process.
2. **Start monitoring manually.** The app waits for an accelerometer reading before showing that monitoring is active. It can run without a gyroscope. Without an accelerometer, monitoring cannot start.
3. **Follow the sound.** A likely drop will trigger one repeating alert, even if the phone rolls several times.
4. **Silence the alert** in the app or from its notification. Volume buttons can also stop the sound when the alert screen has input focus. Monitoring resumes once the phone settles.
5. **End monitoring** to stop playback, release the sensors, and clear the detection window. Monitoring stays off after a restart.

The app is intended to detect the phone dropping. It cannot tell whether its owner has fallen or been injured.

## Choosing a sensitivity

| Setting | When to try it | Trade-off |
| --- | --- | --- |
| Conservative | Bumps and jumps cause frequent alerts | May miss brief slips |
| Balanced | A first outing or mixed activities | Starting point for evaluating false alarms and missed drops |
| Sensitive | A phone often slips from a low pocket when standing up | Gentle placement may also trigger an alert |

Sensitivity changes the detection thresholds. It does not set a minimum drop height or change the playback volume.

## What stays on the phone

**Everyday monitoring** uses only accelerometer and gyroscope readings and relative sample timing. It keeps short-lived detection state in memory and saves no raw samples or drop history.

**Test mode** is the only way to save real motion samples. Stop monitoring first. Choose an action, a height, and an environment as reminders for the attempt. These selections stay in memory and do not affect detection. Each recording starts manually after a three-second countdown and lasts up to 15 seconds. You can finish early or cancel. Leaving the test page or turning off the screen cancels an unfinished recording.

Completed recordings contain only the three-axis readings and relative sample timing for each sensor, including samples from missed drops. They stay in private storage on the phone until deleted. The app requires no account, microphone, or network access. Recordings are excluded from backup, export, and upload.

## Comparing the three settings

Use a protected test device and a thick mat in a controlled setting. Select one recording and confirm whether the phone actually dropped before reviewing all three predictions. Your answer stays in memory. Try fresh drops as well as ordinary actions such as standing up or gently setting the phone down.

Delete individual recordings or clear all of them. Batch comparisons, automatic calibration, and applying custom thresholds are still planned. Replay is silent. Use live monitoring to check alert timing and audibility.

## Why soft snow is difficult

An [Android accelerometer](https://developer.android.com/develop/sensors-and-location/sensors/sensors_motion) reads about 1 g at rest and close to 0 g in ideal free fall. A phone released from rest 10 cm above the ground would fall for about 143 ms, or roughly 14 samples at a requested 100 Hz. At 1 m and 2 m the ideal times are about 452 ms and 639 ms.

The detector considers the depth and duration of low acceleration, how support returns, how the phone rotates, and whether movement settles. A phone can land flat or sink into soft snow, so neither a strong impact nor a spin is required. A phone sliding along fabric may remain supported throughout the motion and look much like a phone being put down deliberately.

## Android design and validation

| Area | Implementation and checks |
| --- | --- |
| App and detection | A Jetpack Compose interface and a pure Kotlin detector support live monitoring and local replay. On the configured Windows setup, `dev.cmd verify` runs unit tests, Lint, a debug build, and signature verification. |
| Screen off | Start a foreground service from the visible app. Check for wake-up sensors. [Processor sleep](https://source.android.com/docs/core/interaction/sensors/suspend-mode) can delay or drop samples, so compare actual alert timing after locking and unplugging the phone. |
| Service declaration | Monitoring and playback use the [foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types) `specialUse` and `mediaPlayback`. The app does not request `WAKE_LOCK`. |
| Sound and controls | Test silent mode, Do Not Disturb, headphones, and snow covering the speaker. Respect system audio settings. [Lock-screen notifications](https://developer.android.com/develop/ui/compose/notifications/create-notification) may be hidden or require unlocking. |
| First trial | Compare detection, sound output, and whether a person heard the alert. Check privacy controls and deletion behavior before distributing a signed test APK. |

## Feedback and license

If you have a scenario the design should handle, describe the movement and expected result in [Issues](https://github.com/lenokyxz-cloud/PhoneDropWarning/issues). Please keep personal details, locations, device identifiers, logs, and real sensor traces out of public reports. Repository test fixtures will use synthetic signals only.

Licensed under the [Apache License 2.0](LICENSE).
