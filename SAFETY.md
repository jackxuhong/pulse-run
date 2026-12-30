# Safety

A treadmill can hurt someone. These rules live in one place, `core/.../BeltControl.kt`, and have unit tests.

- **The belt never starts by itself.** It starts only on Start (on screen or the console's START key), at the
  warm-up speed.
- **Gentle speed-up.** Speed rises at most 0.5 km/h each second. It may drop at once.
- **Board limits.** Speed and incline are kept inside the limits the motor board reports, and those readings are
  themselves kept inside sane bounds.
- **STOP on the console always stops the belt.** The app then asks: Resume, Cool down or End. A quick tap can be over
  before the app sees the key, so a motor board that stops running by itself counts as STOP, and the belt stays stopped
  until Resume. Before 1.3.0 the app missed such a tap and could start the belt again.
- **Stop on screen slows first.** It eases to cool-down pace and asks the same question. Pressing Stop again, or
  giving no answer for 60 seconds, stops the belt.
- **Pause stops the belt.**
- **Safety key.** When the key is pulled, the belt stops, no speed is sent, and Resume stays off until the key has
  been back for 3 seconds.
- **Runaway belt.** If the belt keeps moving faster than 0.3 km/h for 3 seconds with no workout running, the app
  tells the board to stop, again every second, and shows an alarm.
  Some boards (the NordicTrack Elite 900's, for one) always report a speed of 0. There the app watches the board's
  distance counter: 2 metres or more with no workout running, once the belt has had 15 seconds to roll out after one,
  counts as a runaway. Versions before 1.1.2 had no working alarm on such a board.
- **Cool-down only slows the belt.** It never speeds it up.
- **Lost connection.** If the motor board stops answering, the workout pauses and the app reconnects.
- **No firmware commands.** The app refuses to build the board's update or bootloader commands.
- **Outside apps can't drive the belt.** The Bluetooth fitness service only reports; it offers no control.
- **The simulator never stands in for a real board by itself.** On *Automatic* a plugged-in motor board always wins,
  and once a board has been seen the app never falls back to the simulator in that run. Choosing *Simulator* while a
  board is plugged in asks first. Switching treadmills pauses the run and clears what the old one was told, so the new
  one only moves after Resume or Start. The simulator's own tests drive it through these same rules (safety key,
  console STOP, runaway belt).

Always use the treadmill's own safety key clip. The app is an aid, not a replacement for it.
