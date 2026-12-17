# PhoneDropWarning

[简体中文](README.md) · **English**

A phone can slip out of a jacket pocket and disappear into soft snow without a sound. PhoneDropWarning is an Android app that plays a sound you choose when it detects a likely drop, so you can turn back and follow the sound.

**v0.3.1 is a debug APK with a Simplified Chinese interface.** Physical device testing is still pending. Screen-off alerts may be late or missed. Detection and audibility in snow remain unverified.

The [local development guide](LOCAL-DEVELOPMENT.md) is in Chinese.

## How to use the debug build

1. **Before heading out**, choose a sensitivity and preview a built-in sound, especially if you have headphones connected. You can also choose one of three backgrounds (雪岭, 夕照, 星夜) or a custom solid color. The app remembers your preferences on this phone.
2. **Start monitoring manually.** The app waits for an accelerometer reading before showing that monitoring is active. It can run without a gyroscope. Without an accelerometer, monitoring cannot start.
3. **Follow the sound.** A likely drop triggers one repeating alert, even if the phone rolls several times. It has no automatic timeout. Audio interruptions may leave it silent.
4. **Silence the alert** in the app or from its notification. Volume buttons can also stop the sound when the alert screen has input focus. Monitoring resumes once the phone settles.
5. **End monitoring** to stop playback, release the sensors, and clear the detection window. Monitoring stays off after a restart.

The app is intended to detect the phone dropping. It cannot tell whether its owner has fallen or been injured.

## Sound settings

Normal mode uses the system media volume by default. Outdoor mode requires your confirmation and uses the system alarm volume. Each mode remembers its own playback level from 10% to 100%. Both respect system volume and Do Not Disturb settings and require no additional permissions.

Fade-in is off by default. You can choose a three- or five-second fade-in for alerts. **Previews start at the full level you selected.** Lower the corresponding system volume before trying a new sound.

## Choosing a sensitivity

| Setting | When to try it | Trade-off |
| --- | --- | --- |
| Conservative | Bumps and jumps cause frequent alerts | May miss brief slips |
| Balanced | A first outing or mixed activities | Starting point for evaluating false alarms and missed drops |
| Sensitive | A phone often slips from a low pocket when standing up | Gentle placement may also trigger an alert |

Sensitivity changes the detection thresholds. It does not set a minimum drop height or change the playback volume.

## What stays on the phone

**Everyday monitoring saves no motion history by default.** To investigate possible false alarms, enable **记录报警** before starting a session. This choice lasts for that session only. The app keeps up to two seconds of recent motion in memory and discards older samples. An alert adds up to one second of motion after the trigger. Silencing the alert or ending monitoring early shortens that interval.

The app saves the alert clip, relative trigger time, and sensitivity used. Ending monitoring clears the buffer and resets the recording switch. After silencing the alert, label the action and actual outcome on the home screen or later in **测试校正 → 记录**. Custom actions from existing records appear as shortcuts until their last source record is deleted.

**Manual tests** require you to stop monitoring first. Choose an action, height, surface, expected result, and duration. Save a plan to reuse, edit, or delete later. Custom plan names, actions, and surfaces are limited to 24 UTF-16 code units each. Keep personal information out of these fields.

Start each test manually. A three-second countdown precedes a 5-, 10-, or 15-second recording. Finish early to save it, or cancel to discard it. Leaving the test page or turning off the screen cancels an unfinished test.

Both kinds of records contain three-axis readings and relative sample times. Manual tests also include the selected test conditions. The app keeps originals in private storage, excludes them from backup, and creates a copy only when you confirm an export. It requires no account, microphone, or network access.

## Comparing the three settings

Use a protected test device and a thick mat in a controlled setting. Mark the actual outcome separately from your prediction. Select a waveform interval to compare the three settings and inspect acceleration and angular speed statistics. The app saves your labels and interval while keeping the full recording.

The presets for waving up and down (上下挥舞), putting the phone in a pocket (放入口袋) and lowering the forearm (小臂放下) assume no landing and no expected alert. After confirming the outcome, tap **查看触发依据** to inspect the first trigger at each setting. The evidence explains the detector's decision but cannot establish whether you let go of the phone.

Balanced requires at least 40 continuous milliseconds at or below 0.24 g. Conservative requires 60 ms at or below 0.20 g. Rotation, braking and settling cannot override these checks. Sensitive has no minimum near-weightless duration for ordinary detection.

**A rebound can allow up to 60 ms of extra review.** The usual review window ends 220 ms after support first returns. To qualify for 280 ms, the same event must include at least 100 continuous milliseconds of near-weightlessness (≤0.20 g on Conservative, ≤0.24 g otherwise) before support returns. Acceleration must then reach at least 1.8 g, possibly on the first supported sample, and fall below 0.80 g within the original 220 ms. Further rebounds never restart the clock. The detector triggers as soon as the existing low-acceleration, integrated deficit and support checks pass.

Filter recordings and delete one, several, or all. Deleting recordings removes their labels and leaves separately saved plans intact. Older recordings start uncategorized and can be labeled later. Manual tests and replay are silent. There is no batch recording or automatic tuning. Use live monitoring to check alert timing and audibility.

## Exporting alert clips and manual tests

An alert marked **没有掉落** (no drop) remains a live false alarm in the **仅误报** filter even if the current replay no longer triggers. Use manual recordings to evaluate missed drops, since the alert recorder cannot capture them.

Go to **测试校正 → 记录 → 导出**. In multi-select mode, only selected records are exported. Otherwise the current filter applies, or all recordings if no filter is active. Damaged records are skipped. Confirm the scope and pick a local folder in the system Save As dialog. No new permissions are required.

The [export format](docs/EXPORT.md) is a single unencrypted UTF-8 `.jsonl` file with one line per recording and a final completion marker. Each record includes the **full recorded waveform** in original order with relative time in ns and raw readings in m/s² and rad/s, plus the review interval, expected and actual outcomes, and the reasons for each setting's first trigger. Alert clips also include the original sensitivity and relative trigger time.

Preset actions and surfaces retain their names. Custom labels always become temporary category numbers specific to that file. Local record numbers, plan names, current preferences, absolute timestamps, device details, and personal identifiers are omitted. Waveforms may still reveal movement patterns. A file provider may sync the copy. Manage it separately, including any partial file left after an interruption. Deleting the original in the app leaves the copy intact.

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
