# Shared workout record and hub API

Every Pulse app sends finished workouts to Pulse Hub in one format, `pulse.workout/1`.

## Endpoints

| Call | What it does |
|---|---|
| `GET /api/v1/profiles` | Returns `{"profiles":[{"id","name","age","weight_kg","sex","max_hr"}]}`. Apps cache it and work offline from the cache. Other fields the hub keeps (such as email) are ignored by the apps and never stored on a device. |
| `POST /api/v1/workouts` | Takes one record. The hub keys on `id`, so sending the same record twice is harmless. Replies 200/201 when stored, 409 when it already has it. |

Apps always start the connection. Guest workouts, and workouts of people kept on one device only, are never sent.
Runs done on Pulse Run's built-in treadmill simulator carry `"simulated": true`. They stay on the device unless
*Simulator runs to the hub* is switched on in its settings, and the hub should keep them out of real history.

## Record

```json
{
  "format": "pulse.workout/1",
  "id": "run-treadmill-1765400000000",
  "app": "pulse-run",
  "app_version": "1.0.0",
  "device": "treadmill",
  "person": {"id": "7", "name": "Sam"},
  "activity": "treadmill",
  "simulated": false,
  "program": {"kind": "plan", "name": "Hills"},
  "started_at_ms": 1765400000000,
  "device_time_ms": 1765403600000,
  "duration_s": 1800,
  "moving_s": 1795,
  "ended": "complete",
  "distance_m": 4210,
  "calories_kcal": 312,
  "climb_m": 96.4,
  "hr": {"avg": 142, "max": 168, "zone_s": [0, 60, 420, 900, 400, 20], "max_hr": 185},
  "treadmill": {"avg_speed_kmh": 8.4, "max_speed_kmh": 9.5, "avg_incline_pct": 4.1, "max_incline_pct": 8.0},
  "samples": {
    "fields": ["t", "phase", "speed_kmh", "incline_pct", "hr", "distance_m"],
    "phases": ["warmup", "main", "cooldown", "finished"],
    "rows": [[0, 0, 3.0, 0.0, 98, 0], [1, 0, 3.1, 0.0, 99, 1]]
  }
}
```

- Stats (`duration_s` through `treadmill`) cover the main part only; warm-up and cool-down are not counted.
- `samples.rows` has one row a second for every phase, with `phase` an index into `samples.phases`. `hr` is 0 when
  there was no reading.
- `hr` is null when there was no heart rate at all.
- `ended` is `complete`, or `early` when a program or route was stopped before it finished.
- **Clock correction.** `device_time_ms` is the device's clock when the record was sent. The hub compares it with its
  own clock and shifts `started_at_ms` by the difference, because some consoles have no internet time and drift.

## Live data (MQTT)

| Topic | Payload |
|---|---|
| `pulse/run/<device>/availability` | `online` / `offline` (retained, offline is the last will) |
| `pulse/run/<device>/state` | `{"state","person","phase","program","speed_kmh","incline_pct","hr","distance_m","elapsed_s","calories_kcal"}` |

Home Assistant discovery configs are published under `homeassistant/sensor/pulse_run_<device>_<key>/config`.
