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
- **Free run**, **programs** (Hills, Intervals, Pyramid, Long climb, each with a length and a level) and **routes**
  from GPX files, forwards, reversed, or there and back. Programs and routes drive the incline; pace is only
  suggested.
- **Warm-up and cool-down** around every run, left out of your stats.
- **People** come from Pulse Hub and are kept on the treadmill, so it works when the hub is down. You can also add
  people kept on this treadmill only. Guest runs stay on the treadmill.
- **Offline first.** Finished runs wait in an outbox and go to the hub when it can be reached, oldest first.
- **Heart rate** from a Bluetooth strap, or the hand grips as a fallback, with zones.
- **Zwift and other apps** can follow the run over Bluetooth (Fitness Machine Service, read only).
- **Live data** to the hub's MQTT broker, with Home Assistant discovery.
- **Layouts that fit any screen.** Everything is drawn from the screen's real size, so nothing is stretched.

## Install

Download the APK from the latest build (Actions, then the newest run, then *pulse-run-apk*) or from a release, and
install it on the console with `adb install pulse-run-*.apk`. Plug in the motor board's USB cable and tick
*Always open Pulse Run* when Android asks.

Release builds are signed with the debug key so they install without extra setup. To use your own key, add a
`signingConfigs` block in `app/build.gradle.kts`; never commit the keystore.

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
workouts, programs, routes, calories and the shared workout record. The `app` module is the Android side: USB,
Bluetooth, the hub link, and the screens, drawn with plain Android Canvas (no AppCompat or Compose) so it runs well
on an old console.

## Talking to the hub

Pulse Run always starts the connection; the hub never calls in. See
[docs/workout-record.md](docs/workout-record.md) for the record it sends and the two endpoints it uses.

## Credits

Written from scratch. The FitPro protocol details (framing, field ids, the unlock step and board quirks) come from
public notes on the protocol; no code was copied.

## Licence

MIT. See [LICENSE](LICENSE).
