# PhoneDropWarning

[简体中文](README.md) · **English**

A phone can slip out of a jacket pocket and disappear into soft snow without a sound. PhoneDropWarning is a proposed Android app that would play a sound you choose as soon as it detects a likely drop, so you can turn back and follow the sound.

**This project is in the design stage.** The repository contains the first design documents. There is no Android source code, installable APK, or measured detection rate yet. The first tests will cover hiking, skiing, and everyday movement, with particular attention to screen-off operation and whether a person can actually hear a phone in snow.

The detailed [architecture and data flow diagram](ARCHITECTURE.md), [privacy requirements](PRIVACY.md), and [device test plan](TESTING.md) are in Chinese.

## How it would work

1. **Before heading out**, choose a sound and sensitivity. Preview the sound, especially if you have headphones connected. The first version will offer built-in sounds and locally generated tones so it never needs access to personal audio files.
2. **Start monitoring manually.** The app will wait for an accelerometer reading before showing that monitoring is active. If the gyroscope is missing, it will offer reduced functionality. Without an accelerometer, monitoring cannot start.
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

**Everyday monitoring** will process only accelerometer and gyroscope readings and relative sample timing. The proposed design keeps up to three seconds of derived motion data in memory. It does not save raw samples or a history of drops.

**Test mode** is the only way to save real motion samples. The user must start each recording explicitly. A test captures the entire attempt, including a drop the detector missed. The proposed limit is 15 seconds per attempt, with options to finish early or cancel.

Completed recordings stay in private storage on the phone until deleted. The app will not collect phone models, device identifiers, location, or wall-clock timestamps. It requires no account, microphone, or network access. Recordings and calibration settings are excluded from backup, export, and upload.

## Calibrating the detector

Use a protected test device and a thick mat in a controlled setting. Confirm what happened before reviewing the prediction. Replay the same attempt at all three sensitivity levels, then compare any proposed thresholds with the current settings. Try fresh drops as well as ordinary actions such as standing up or gently setting the phone down.

Applying a suggestion and keeping a recording are separate choices. Deleting a recording leaves the thresholds you accepted in place. You can also restore defaults or clear both recordings and calibration settings. Replay is silent. Live tests are still necessary to check alert timing and audibility.

## Why soft snow is difficult

An [Android accelerometer](https://developer.android.com/develop/sensors-and-location/sensors/sensors_motion) reads about 1 g at rest and close to 0 g in ideal free fall. A phone released from rest 10 cm above the ground would fall for about 143 ms, or roughly 14 samples at a requested 100 Hz. At 1 m and 2 m the ideal times are about 452 ms and 639 ms.

The detector will look for a brief low reading and then consider how support returns, how the phone rotates, and whether movement settles. A phone can land flat or sink into soft snow, so neither a strong impact nor a spin is required. A phone sliding along fabric may remain supported throughout the motion and look much like a phone being put down deliberately.

## Android design and validation

| Area | Plan |
| --- | --- |
| App and detection | Build the UI with Jetpack Compose. Keep the Kotlin detector independent of Android storage, audio, and networking. Feed it samples from SensorManager or a local test replay. |
| Screen off | Start a foreground service from the visible app. Check for wake-up sensors. [Processor sleep](https://source.android.com/docs/core/interaction/sensors/suspend-mode) can delay or drop samples, so compare actual alert timing after locking and unplugging the phone. |
| Service declaration | Evaluate the [specialUse foreground service type](https://developer.android.com/develop/background-work/services/fgs/service-types) for monitoring and document its purpose before distribution. |
| Sound and controls | Test silent mode, Do Not Disturb, headphones, and snow covering the speaker. Respect system audio settings. [Lock-screen notifications](https://developer.android.com/develop/ui/compose/notifications/create-notification) may be hidden or require unlocking. |
| First trial | Compare detection, sound output, and whether a person heard the alert. Check privacy controls and deletion behavior before distributing a signed test APK. |

## Feedback and license

If you have a scenario the design should handle, describe the movement and expected result in [Issues](https://github.com/lenokyxz-cloud/PhoneDropWarning/issues). Please keep personal details, locations, device identifiers, logs, and real sensor traces out of public reports. Repository test fixtures will use synthetic signals only.

Licensed under the [Apache License 2.0](LICENSE).
