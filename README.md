# Pulse Run

Pulse Run is an Android app for the console of a treadmill with a FitPro (iFit) USB motor board. It drives the belt
and incline, runs guided programs and GPX routes, reads a Bluetooth heart-rate strap, and sends finished workouts to
[Pulse Hub](https://github.com/jackxuhong/pulse-hub). It is one of the Pulse apps:

| App | What it runs on |
|---|---|
| **Pulse Run** | Treadmill console (Android 7.0 and up) |
| [Pulse Ride](https://github.com/jackxuhong/pulse-ride) | Exercise bike tablet (Windows) |
| [Pulse Timer](https://github.com/jackxuhong/pulse-timer) | Gym timer (Windows) |
| [Pulse Hub](https://github.com/jackxuhong/pulse-hub) | Home server: profiles, history, reports, live data |

## What it does

- **Belt and incline control** over USB, with the console's own START and STOP keys followed.
- **Safety first.** See [SAFETY.md](SAFETY.md). The belt starts only when you press Start, speed rises gently, the
  safety key is respected, and a belt that moves with no workout running is stopped and flagged.
- **Free run**, **programs** (Hills, Rolling hills, Intervals, Pyramid, Long climb, each with a length and a level)
  and **routes** from GPX files, forwards, reversed, or there and back. A program shows the part you are in, the time
  left in it and what comes next. Programs and routes drive the incline; pace is only
  suggested.
- **Warm-up and cool-down** around every run, left out of your stats.
- **People** come from Pulse Hub and are kept on the treadmill, so it works when the hub is down. You can also add
  people kept on this treadmill only. Guest runs stay on the treadmill.
- **Offline first.** Finished runs wait in an outbox and go to the hub when it can be reached, oldest first.
- **Heart rate** from a Bluetooth strap, or the hand grips as a fallback, with zones. The strap is connected only during
  a workout, so other apps can use it the rest of the time.
- **Zwift and other apps** can follow the run over Bluetooth (Fitness Machine Service, read only).
- **Live data** to the hub's MQTT broker, with Home Assistant discovery.
- **Layouts that fit any screen.** Everything is drawn from the screen's real size, so nothing is stretched.
- **A built-in treadmill simulator**, so the whole app can be tried without a treadmill, for example in the Android
  emulator. See below.

## Install

Download the APK from the latest build (Actions, then the newest run, then *pulse-run-apk*) or from a release, and
install it on the console with `adb install pulse-run-*.apk`. Plug in the motor board's USB cable and tick
*Always open Pulse Run* when Android asks.

To update, install the newer APK over the old one with `adb install -r pulse-run-*.apk`; everything on the console is
kept. Builds up to and including commit `5580d5f` each had a different key, so moving on from one of those needs one
uninstall: follow [the update steps](https://github.com/jackxuhong/pulse-home/blob/main/operations/devices.md#pulse-run-update)
first, because uninstalling deletes the runs on the console.

## Try it without a treadmill (Android emulator on a Mac)

Pulse Run has a simulated treadmill. It takes the same commands as the real motor board, so the belt speeds up and
slows down at a motor's pace, the incline moves gradually, distance and calories add up, and a pretend runner's heart
rate follows the effort. Every safety rule runs against it unchanged.

1. Install [Android Studio](https://developer.android.com/studio) and open **Device Manager**.
2. Create a virtual device. A tablet in landscape suits the app best (the console is 1024 x 600). Pick a system image
   for Android 7.0 (API 24) or newer; on an Apple silicon Mac choose an **arm64-v8a** image.
3. Start the emulator.
4. Download the APK: on GitHub open **Actions**, the newest **Build** run, and download **pulse-run-apk** (you need to
   be signed in). Unzip it.
5. Drag the `.apk` file onto the emulator window, or run `adb install -r pulse-run-main.apk`.
6. Open Pulse Run. With no motor board found, it switches to the simulator after about 6 seconds and shows a blue
   **SIMULATOR** badge at the top right.
7. Pick a person (or Guest), tap **Free run**, then **Start**. Use **+** and **-** for speed and incline, or try a
   program or a route.
8. Tap the **SIMULATOR** badge (also during a run) for what a real treadmill does to the app: the console's START and
   STOP keys, pulling and replacing the safety key, and a belt that moves by itself, to see the runaway alarm.

Settings, **Treadmill** chooses between *Automatic* (the motor board whenever one is plugged in, the simulator
otherwise), *Motor board only* and *Simulator*. Runs done on the simulator are saved on the device and marked as
simulated; they only go to the hub if **Simulator runs to the hub** is on. To reach a hub running on the Mac itself
from the emulator, use the address `http://10.0.2.2:<port>`.

## Set up

On the console, open Settings (the gear on the home screen):

1. **Pulse Hub address**, such as `http://your-hub:8080`. Profiles download from there, and runs upload there.
2. **Live data to the hub** sends the run to the MQTT broker on the same host, port 1883.
3. **Heart-rate strap**: wear it, then pick it from the list.
4. Warm-up, cool-down, your easy pace for programs, units, and whether to start when the console turns on.

## Build

```
./gradlew :core:test            # protocol, safety and workout logic; no Android SDK needed
./gradlew :app:assembleDebug    # needs the Android SDK (ANDROID_HOME)
```

The `core` module is plain Kotlin and holds the logic worth testing: the motor-board protocol, the belt safety rules,
the treadmill simulator, workouts, programs, routes, calories and the shared workout record. The `app` module is the Android side: USB,
Bluetooth, the hub link, and the screens, drawn with plain Android Canvas (no AppCompat or Compose) so it runs well
on an old console.

### Signing

Android only installs an update signed with the same key as the installed app, so every build on GitHub uses one release
key, and the build fails if the APK has any other. The key is in two repository secrets, `PULSE_KEYSTORE_BASE64` and
`PULSE_KEYSTORE_PASSWORD`. **Keep a backup of both outside GitHub:** secrets can't be read back, and without the key
every console needs an uninstall again. Never commit the keystore.

A local build uses your own debug key unless `PULSE_KEYSTORE` (path to the keystore) and `PULSE_KEYSTORE_PASSWORD` are
set. In a fork, set the two secrets to your own key (alias `pulse-run`) and put its fingerprint in
`.github/workflows/build.yml`.

## Talking to the hub

Pulse Run always starts the connection; the hub never calls in. See
[Pulse Home](https://github.com/jackxuhong/pulse-home) for the
[record it sends](https://github.com/jackxuhong/pulse-home/blob/main/architecture/workout-record.md) and
[how a device works with the hub](https://github.com/jackxuhong/pulse-home/blob/main/architecture/device-integration.md).

## Credits

Written from scratch. The FitPro protocol details (framing, field ids, the unlock step and board quirks) come from
public notes on the protocol; no code was copied.
The Rolling hills program follows the one in [STRIDE](https://github.com/keranm/strideApp).

## Licence

MIT. See [LICENSE](LICENSE).
