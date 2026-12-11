package app.pulse.run.core

/** Calories and heart-rate zones. */
object Effort {
    /** Above this speed the running equation is used; below it, walking. */
    const val RUN_FROM_KMH = 8.0

    /**
     * Gross energy per minute from the ACSM walking and running equations, which take treadmill speed and grade.
     * VO2 (ml/kg/min): walking 0.1·S + 1.8·S·G + 3.5, running 0.2·S + 0.9·S·G + 3.5, S in m/min, G a fraction.
     * Negative grades are counted as flat, because the equations aren't meant for downhill.
     */
    fun kcalPerMinute(speedKmh: Double, gradePct: Double, weightKg: Double): Double {
        if (speedKmh <= 0.0) return 0.0
        val s = speedKmh * 1000.0 / 60.0
        val g = (gradePct / 100.0).coerceAtLeast(0.0)
        val vo2 = if (speedKmh < RUN_FROM_KMH) 0.1 * s + 1.8 * s * g + 3.5 else 0.2 * s + 0.9 * s * g + 3.5
        return vo2 * weightKg / 1000.0 * 5.0
    }

    /** Zone 0 (below 50 % of max) to 5 (90 % and up), the same split the other Pulse apps use. */
    fun zone(hr: Int, maxHr: Int): Int {
        if (hr <= 0 || maxHr <= 0) return 0
        val f = hr.toDouble() / maxHr
        return when {
            f < 0.5 -> 0
            f < 0.6 -> 1
            f < 0.7 -> 2
            f < 0.8 -> 3
            f < 0.9 -> 4
            else -> 5
        }
    }

    /** Climb in metres for a stretch of belt at a grade (only uphill counts). */
    fun climbM(distanceM: Double, gradePct: Double) = if (gradePct > 0) distanceM * gradePct / 100.0 else 0.0
}

enum class Units { METRIC, IMPERIAL;
    fun speed(kmh: Double) = if (this == METRIC) kmh else kmh / 1.609344
    fun speedLabel() = if (this == METRIC) "km/h" else "mph"
    fun distance(m: Double) = if (this == METRIC) m / 1000.0 else m / 1609.344
    fun distanceLabel() = if (this == METRIC) "km" else "mi"
    fun pace(kmh: Double): String {
        if (kmh < 0.5) return "--:--"
        val perUnit = if (this == METRIC) 60.0 / kmh else 60.0 / (kmh / 1.609344)
        val total = Math.round(perUnit * 60).toInt()
        return "%d:%02d".format(total / 60, total % 60)
    }
    fun paceLabel() = if (this == METRIC) "/km" else "/mi"
}

fun formatClock(seconds: Int): String {
    val s = seconds.coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
