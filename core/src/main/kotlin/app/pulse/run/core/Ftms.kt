package app.pulse.run.core

/**
 * Bluetooth Fitness Machine Service payloads, so apps such as Zwift can read the treadmill. Telemetry only: Pulse Run
 * accepts no control from outside, so the Control Point is not offered.
 */
object Ftms {
    const val SERVICE = 0x1826
    const val FEATURE = 0x2ACC
    const val TREADMILL_DATA = 0x2ACD

    /** Advertising service data: machine available, treadmill supported. */
    val ADVERT_DATA = byteArrayOf(0x01, 0x01, 0x00)

    private const val F_TOTAL_DISTANCE = 1 shl 2
    private const val F_INCLINATION = 1 shl 3
    private const val F_HEART_RATE = 1 shl 8
    private const val F_ELAPSED = 1 shl 10

    /** Fitness Machine Feature: total distance, inclination, heart rate, elapsed time; no target settings. */
    fun feature(): ByteArray {
        val machine = (1 shl 2) or (1 shl 3) or (1 shl 10) or (1 shl 12)
        return le(machine.toLong(), 4) + le(0, 4)
    }

    /** One Treadmill Data notification. */
    fun treadmillData(kmh: Double, distanceM: Double, inclinePct: Double, hr: Int, elapsedS: Int): ByteArray {
        val hasHr = hr in 1..254
        val flags = F_TOTAL_DISTANCE or F_INCLINATION or F_ELAPSED or (if (hasHr) F_HEART_RATE else 0)
        var out = le(flags.toLong(), 2)
        out += le(Math.round(kmh.coerceIn(0.0, 655.0) * 100), 2)                   // instantaneous speed, 0.01 km/h
        out += le(Math.round(distanceM.coerceIn(0.0, 16_777_215.0)), 3)            // total distance, m
        out += le(Math.round(inclinePct * 10).coerceIn(-32768, 32767).toLong(), 2) // inclination, 0.1 %
        val angle = Math.toDegrees(Math.atan(inclinePct / 100.0)) * 10
        out += le(Math.round(angle).toLong(), 2)                                   // ramp angle, 0.1 degree
        if (hasHr) out += byteArrayOf(hr.toByte())
        out += le(elapsedS.coerceIn(0, 65535).toLong(), 2)
        return out
    }

    private fun le(v: Long, n: Int) = ByteArray(n) { ((v shr (8 * it)) and 0xFF).toByte() }
}
