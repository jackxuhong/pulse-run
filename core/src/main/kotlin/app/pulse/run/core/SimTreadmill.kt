package app.pulse.run.core

import app.pulse.run.core.FitPro.Mode
import java.util.Random

/**
 * A pretend treadmill, for trying Pulse Run without one (in the Android emulator, say). It takes the same commands the
 * app writes to the real motor board and reports readings the way the board does, so [BeltControl] and every safety
 * rule run against it unchanged:
 *
 *  - Mode changes follow the board: Running is accepted from Idle and Pause only; Results, Sleep and Locked need Idle
 *    first; nothing runs while the safety key is out.
 *  - The belt and the incline move towards what was asked at a motor's pace, never in one jump.
 *  - Pause, the console STOP key and a pulled safety key slow the belt to a stop.
 *  - A pretend runner's heart rate follows the effort with a lag, and comes through the hand-grip pulse field.
 *
 * It also offers what a real treadmill does to the app unasked: console START and STOP presses, the safety key, and a
 * belt that starts moving on its own (to try the runaway alarm). All methods are thread-safe.
 */
class SimTreadmill(seed: Long = 1L) {

    /** What the simulated board reports as its limits. */
    val limits = BeltControl.Limits(0.8, 20.0, -3.0, 15.0)

    private val rnd = Random(seed)
    private var mode = Mode.IDLE
    private var targetKph = 0.0
    private var targetGrade = 0.0
    private var kph = 0.0
    private var grade = 0.0
    private var keyOut = false
    private var key = FitPro.Key.NONE
    private var keyLeftS = 0.0
    private var hr = REST_HR
    private var runaway = false
    private var stuckLeftS = 0.0

    @Synchronized fun read(): BeltControl.Reading = BeltControl.Reading(
        mode = mode,
        actualKph = round2(kph),
        actualGrade = round2(grade),
        key = key,
        pulse = pulse(),
    )

    /** Applies the commands of one board frame, the way the board would. */
    @Synchronized fun apply(cmds: List<BeltControl.Cmd>) {
        for (c in cmds) when (c) {
            is BeltControl.Cmd.SetMode -> setMode(c.mode)
            is BeltControl.Cmd.SetSpeed -> if (mode == Mode.RUNNING) targetKph = c.kph.coerceIn(0.0, limits.maxKph)
            is BeltControl.Cmd.SetGrade -> if (mode != Mode.SAFETY_KEY_OUT) targetGrade = limits.grade(c.pct)
        }
    }

    private fun setMode(m: Int) {
        when (m) {
            Mode.RUNNING -> if (mode == Mode.IDLE || mode == Mode.PAUSE) {
                mode = Mode.RUNNING
                // The board starts at its slowest speed until it is told otherwise.
                targetKph = maxOf(targetKph, limits.minKph)
            }
            // A stuck board (see startRunaway) ignores Pause until it comes unstuck.
            Mode.PAUSE -> if (mode == Mode.RUNNING && stuckLeftS <= 0) { mode = Mode.PAUSE; targetKph = 0.0; runaway = false }
            Mode.IDLE -> if (mode != Mode.SAFETY_KEY_OUT && mode != Mode.RUNNING) mode = Mode.IDLE
            // Anything else is refused, as the board refuses it.
        }
    }

    /** Moves the simulation on by [dtS] seconds. */
    @Synchronized fun step(dtS: Double) {
        val dt = dtS.coerceIn(0.0, 2.0)
        if (keyLeftS > 0) { keyLeftS -= dt; if (keyLeftS <= 0) key = FitPro.Key.NONE }
        if (stuckLeftS > 0) stuckLeftS -= dt

        val want = if (mode == Mode.RUNNING) targetKph else 0.0
        val rate = when {
            want > kph -> ACCEL_KMH_PER_S
            mode == Mode.SAFETY_KEY_OUT -> EMERGENCY_KMH_PER_S
            else -> DECEL_KMH_PER_S
        }
        kph = approach(kph, want, rate * dt)
        grade = approach(grade, targetGrade, INCLINE_PCT_PER_S * dt)

        // The pretend runner: heart rate heads for what this effort needs, a little faster going up than coming down.
        val effort = if (kph > 0.3) kph * (1.0 + maxOf(grade, -2.0) * 0.045) else 0.0
        val aim = (REST_HR + 7.5 * effort).coerceIn(REST_HR, 192.0)
        val tau = if (aim > hr) 25.0 else 40.0
        hr += (aim - hr) * (1 - Math.exp(-dt / tau)) + rnd.nextGaussian() * 0.3 * dt
        hr = hr.coerceIn(REST_HR - 4, 200.0)
    }

    /** Hand-grip pulse as the board reports it: 0 once the runner has stepped off and settled. */
    private fun pulse(): Int = if (mode == Mode.RUNNING || mode == Mode.PAUSE || hr > REST_HR + 3) Math.round(hr).toInt() else 0

    // ---- what a person or a fault does to a real treadmill

    @Synchronized fun pressStart() { key = FitPro.Key.START; keyLeftS = KEY_HOLD_S }

    /** The console STOP key: the board pauses the belt itself, then reports the key. */
    @Synchronized fun pressStop() {
        key = FitPro.Key.STOP; keyLeftS = KEY_HOLD_S
        if (mode == Mode.RUNNING) { mode = Mode.PAUSE; targetKph = 0.0; runaway = false; stuckLeftS = 0.0 }
    }

    /** Pulls the safety key: the board drops to its safety mode and the belt stops quickly. */
    @Synchronized fun pullSafetyKey() {
        keyOut = true
        mode = Mode.SAFETY_KEY_OUT
        targetKph = 0.0
        runaway = false
        stuckLeftS = 0.0
    }

    @Synchronized fun replaceSafetyKey() {
        if (!keyOut) return
        keyOut = false
        mode = Mode.IDLE
    }

    /**
     * A fault: the belt starts moving with nobody asking, and the board ignores Pause for [stuckS] seconds, so the
     * runaway alarm can be tried. The safety key and the console STOP key still stop it, as on a real treadmill.
     */
    @Synchronized fun startRunaway(atKph: Double = 3.0, stuckS: Double = 6.0) {
        if (keyOut) return
        mode = Mode.RUNNING
        targetKph = limits.kph(atKph)
        runaway = true
        stuckLeftS = stuckS
    }

    @Synchronized fun isSafetyKeyOut() = keyOut
    @Synchronized fun isRunaway() = runaway && mode == Mode.RUNNING
    @Synchronized fun heartRate() = Math.round(hr).toInt()

    private fun approach(v: Double, target: Double, step: Double) =
        if (v < target) minOf(target, v + step) else maxOf(target, v - step)

    private fun round2(v: Double) = Math.round(v * 100) / 100.0

    companion object {
        /** How fast the simulated motor speeds up and slows down, km/h each second. */
        const val ACCEL_KMH_PER_S = 1.2
        const val DECEL_KMH_PER_S = 2.0
        const val EMERGENCY_KMH_PER_S = 4.0
        /** How fast the simulated incline motor moves, percent each second. */
        const val INCLINE_PCT_PER_S = 0.5
        const val REST_HR = 68.0
        private const val KEY_HOLD_S = 0.45
    }
}

/**
 * Which treadmill to drive: the real motor board, the simulator, or the board when there is one and the simulator
 * otherwise. The rules, which keep the simulator away from a real treadmill unless someone chose it:
 *
 *  - [Source.BOARD] and [Source.SIMULATOR] are what they say.
 *  - [Source.AUTO] uses the board whenever one is plugged in. It waits [graceMs] after starting before it falls back to
 *    the simulator, in case the board is slow to show up, and once it has seen a board it never falls back again in
 *    that run (an unplugged board is a fault to report, not a reason to pretend).
 */
class TreadmillChooser(val source: Source, private val startMs: Long, private val graceMs: Long = 6000) {
    enum class Source(val code: String) {
        AUTO("auto"), BOARD("board"), SIMULATOR("simulator");

        companion object { fun of(code: String?) = values().firstOrNull { it.code == code } ?: AUTO }
    }

    enum class Use { BOARD, SIMULATOR }

    private var seenBoard = false

    fun decide(boardPlugged: Boolean, nowMs: Long): Use = when (source) {
        Source.BOARD -> Use.BOARD
        Source.SIMULATOR -> Use.SIMULATOR
        Source.AUTO -> {
            if (boardPlugged) seenBoard = true
            if (seenBoard || nowMs - startMs < graceMs) Use.BOARD else Use.SIMULATOR
        }
    }
}
