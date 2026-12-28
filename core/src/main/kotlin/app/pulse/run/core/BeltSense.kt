package app.pulse.run.core

import app.pulse.run.core.FitPro.Mode

/**
 * The belt's speed, on boards that don't report it. Some FitPro boards answer ActualKph with 0.00 at every speed. For
 * those the speed is worked out: the belt heads for the board's own target while it runs, and for zero otherwise, at a
 * motor's pace. A speed the board does report always wins.
 *
 * This is only an estimate. Distance, and whether a belt that should be still is moving, come from the board's
 * distance counter, which does work; see [BeltControl.Reading.odometerM].
 */
class BeltSense {
    private var kph = 0.0
    private var lastMs = 0L

    fun kph(mode: Int, boardActual: Double, boardTarget: Double, nowMs: Long): Double {
        val dt = if (lastMs == 0L) 0.0 else ((nowMs - lastMs) / 1000.0).coerceIn(0.0, 2.0)
        lastMs = nowMs
        val want = if (mode == Mode.RUNNING) boardTarget.coerceIn(0.0, 25.0) else 0.0
        kph = when {
            boardActual > 0 -> boardActual
            want > kph -> minOf(want, kph + UP_KMH_PER_S * dt)
            else -> maxOf(want, kph - DOWN_KMH_PER_S * dt)
        }
        return Math.round(kph * 100) / 100.0
    }

    companion object {
        const val UP_KMH_PER_S = 1.2
        const val DOWN_KMH_PER_S = 2.0
    }
}
