# Pulse Run: notes for AI agents

Android app (Kotlin) for a treadmill console with a FitPro USB motor board. See [README.md](README.md) for what it does.

**It moves a real belt with a person on it.** Read [SAFETY.md](SAFETY.md) before touching belt, incline, USB or workout
state code. Its rules live in `core/.../BeltControl.kt` with unit tests. Don't loosen a rule, a limit or its test unless
the user asks for exactly that, and keep SAFETY.md and the code in step.

## Shared documents

This repo is one of the `pulse-*` apps. Documents that more than one of them depends on live in
[pulse-home](https://github.com/jackxuhong/pulse-home), normally cloned beside this repo at `../pulse-home`. Read them
there before changing anything that crosses repos:

- `architecture/overview.md`: how the apps fit together; `decisions.md`: why
- `architecture/api.md`: every hub API call
- `architecture/workout-record.md`: the `pulse.workout/1` format
- `architecture/device-integration.md`: people, outbox, clock correction, MQTT topics
- `requirements/`: what each app must do, and `open-items.md` for known gaps
- `operations/`: install, upgrade, back up, release

Keep it that way:

- **Don't add shared documents or copies of them here.** Put them in pulse-home and link to them. Only what this app
  alone needs belongs in this repo.
- A change to the API, the workout record or live data goes into pulse-home first, then the hub, then the device apps.
- This repo is public: no real names, workout data, passwords or home-network addresses, in tests and examples too.

## Layout

- `core/`: plain Kotlin, no Android. Motor-board protocol, belt safety, simulator, workouts, programs, routes, outbox,
  workout record. Logic worth testing goes here.
- `app/`: the Android side. `Engine.kt` ties it together; `board/` USB and simulator, `ble/` heart rate and Zwift,
  `hub/` uploads and MQTT, `ui/` screens drawn on plain Canvas (no AppCompat or Compose).

## Commands

```sh
./gradlew :core:test            # no Android SDK needed
./gradlew :app:assembleDebug    # needs ANDROID_HOME
```

## Rules for changes

- It must run on Android 7.0 (`minSdk` 24) on an old, slow console. `targetSdk` 28 is on purpose; don't raise it.
- It must work with the hub unreachable: save on the device first, then send from the outbox.
- The hub and outside apps never control the treadmill.
- Try changes on the built-in simulator. Say clearly when something hasn't been tried on the real treadmill.
- Never commit a keystore, and never change the signing key or its fingerprint in the workflow: consoles could then
  update only by uninstalling, which deletes their runs. See "Signing" in the README.
