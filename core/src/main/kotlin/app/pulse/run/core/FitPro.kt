package app.pulse.run.core

/**
 * Frames for the treadmill's motor board, which speaks the FitPro protocol over a raw 64-byte USB HID pipe.
 *
 * Written from the protocol's public description (framing, field ids and sizes, value encodings, the security
 * hash). This file builds and reads frames only; the USB side is in the app.
 *
 * Request:  [device] [length] [command] [payload...] [checksum]
 * Response: [device] [length] [command] [status] [data...] [checksum]
 */
object FitPro {
    const val MAX_FRAME = 64
    const val DEVICE_TREADMILL = 4

    object Cmd {
        const val READ_WRITE = 2
        const val DEVICE_INFO = 129
        const val SYSTEM_INFO = 130
        const val VERSION_INFO = 132
        const val VERIFY_SECURITY = 144
        // Never build Update (9) or EnterBootloader (56): they are firmware operations, and 02 04 09 0F resets the
        // board. buildFrame refuses them.
        internal val FORBIDDEN = setOf(9, 56)
    }

    object Status {
        const val DONE = 2
        const val SECURITY_BLOCK = 8
    }

    /** WorkoutMode (field 12) values. */
    object Mode {
        const val UNKNOWN = 0
        const val IDLE = 1
        const val RUNNING = 2
        const val PAUSE = 3
        const val RESULTS = 4
        const val SAFETY_KEY_OUT = 8  // "DMK": reported in bursts, so callers latch it
        const val SLEEP = 12
        const val LOCKED = 14

        fun name(m: Int) = when (m) {
            IDLE -> "idle"; RUNNING -> "running"; PAUSE -> "pause"; RESULTS -> "results"
            SAFETY_KEY_OUT -> "safety key out"; SLEEP -> "sleep"; LOCKED -> "locked"; else -> "mode $m"
        }
    }

    /** Physical keys, from the first two bytes of KeyObject (field 7). */
    object Key {
        const val NONE = 0
        const val STOP = 1
        const val START = 2
    }

    /**
     * The fields this app uses. [size] is the on-wire width in bytes, [scale] turns the raw integer into the unit,
     * [signed] says whether the raw value is two's complement.
     */
    enum class Field(val id: Int, val size: Int, val scale: Double = 1.0, val signed: Boolean = false, val writable: Boolean = false) {
        KPH(0, 2, 0.01, writable = true),                 // target speed, km/h
        GRADE(1, 2, 0.01, signed = true, writable = true), // target incline, %
        DISTANCE(6, 4),                                    // whole metres; back to 0 when the board ends a workout
        KEY_OBJECT(7, 14),
        PULSE(10, 4),                                      // byte 0 is bpm (hand grips, where fitted)
        WORKOUT_MODE(12, 1, writable = true),
        ACTUAL_KPH(16, 2, 0.01),                           // always 0 on some boards; see BeltSense
        ACTUAL_INCLINE(17, 2, 0.01, signed = true),
        MAX_GRADE(27, 2, 0.01, signed = true),
        MIN_GRADE(28, 2, 0.01, signed = true),
        MAX_KPH(30, 2, 0.01),
        MIN_KPH(31, 2, 0.01),
        IDLE_MODE_LOCKOUT(95, 1, writable = true),
        ;

        fun encode(value: Double): ByteArray {
            val raw = Math.round(value / scale)
            return ByteArray(size) { i -> ((raw shr (8 * i)) and 0xFF).toByte() }
        }

        fun decode(b: ByteArray, off: Int): Double {
            var raw = 0L
            for (i in 0 until size) raw = raw or ((b[off + i].toLong() and 0xFF) shl (8 * i))
            if (signed) {
                val sign = 1L shl (size * 8 - 1)
                if (raw and sign != 0L) raw -= 1L shl (size * 8)
            }
            return raw * scale
        }
    }

    fun checksum(frame: ByteArray, upTo: Int): Byte {
        var sum = 0
        for (i in 0 until upTo) sum += frame[i].toInt() and 0xFF
        return sum.toByte()
    }

    fun buildFrame(command: Int, content: ByteArray, device: Int = DEVICE_TREADMILL): ByteArray {
        require(command !in Cmd.FORBIDDEN) { "command $command is a firmware operation" }
        val length = content.size + 4
        require(length <= MAX_FRAME) { "frame of $length bytes is over $MAX_FRAME" }
        val f = ByteArray(length)
        f[0] = device.toByte()
        f[1] = length.toByte()
        f[2] = command.toByte()
        content.copyInto(f, 3)
        f[length - 1] = checksum(f, length - 1)
        return f
    }

    /** One section of a ReadWriteData payload: a byte count, then a bitmask of field ids, then (writes only) values. */
    private fun section(fields: List<Field>): ByteArray {
        if (fields.isEmpty()) return byteArrayOf(0)
        val n = fields.maxOf { it.id } / 8 + 1
        val out = ByteArray(1 + n)
        out[0] = n.toByte()
        for (f in fields) out[1 + f.id / 8] = (out[1 + f.id / 8].toInt() or (1 shl (f.id % 8))).toByte()
        return out
    }

    /**
     * A ReadWriteData frame that writes [writes] (field -> value) and reads [reads]. The board refuses a whole frame
     * over one field it won't take, so WorkoutMode changes should travel alone.
     */
    fun readWrite(writes: Map<Field, Double>, reads: List<Field>): ByteArray {
        val w = writes.keys.sortedBy { it.id }
        w.forEach { require(it.writable) { "${it.name} is read-only" } }
        val r = reads.distinct().sortedBy { it.id }
        val values = w.flatMap { it.encode(writes.getValue(it)).toList() }.toByteArray()
        return buildFrame(Cmd.READ_WRITE, section(w) + values + section(r))
    }

    /** True when the frame's length byte fits and its checksum matches. */
    fun isValid(frame: ByteArray, received: Int = frame.size): Boolean {
        if (received < 4) return false
        val len = frame[1].toInt() and 0xFF
        if (len < 4 || len > received) return false
        return frame[len - 1] == checksum(frame, len - 1)
    }

    fun status(frame: ByteArray): Int = if (frame.size > 3) frame[3].toInt() and 0xFF else -1

    fun isSecurityBlock(frame: ByteArray, received: Int = frame.size) =
        isValid(frame, received) && (frame[2].toInt() and 0xFF) == Cmd.READ_WRITE && status(frame) == Status.SECURITY_BLOCK

    /**
     * Values of [reads] from a ReadWriteData response, in ascending field order after the 4-byte header. Returns
     * null if the frame is malformed or too short for what was asked (the board answers a refusal with no data).
     */
    fun parse(frame: ByteArray, received: Int, reads: List<Field>): Map<Field, Double>? {
        if (!isValid(frame, received)) return null
        val len = frame[1].toInt() and 0xFF
        val r = reads.distinct().sortedBy { it.id }
        if (4 + r.sumOf { it.size } + 1 > len) return null
        val out = HashMap<Field, Double>()
        var off = 4
        for (f in r) {
            out[f] = when (f) {
                Field.PULSE -> (frame[off].toInt() and 0xFF).toDouble()
                Field.KEY_OBJECT -> keyCode(frame, off).toDouble()
                else -> f.decode(frame, off)
            }
            off += f.size
        }
        return out
    }

    /** KeyObject's key code: a little-endian u16; FF FF in the following bytes means nothing is pressed. */
    fun keyCode(b: ByteArray, off: Int): Int {
        val idle = (2 until 10).all { b[off + it].toInt() and 0xFF == 0xFF }
        return if (idle) Key.NONE else (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)
    }

    // ---- unlocking a board that answers with SecurityBlock

    data class Identity(val softwareVersion: Int, val serial: Long, val model: Long, val partNumber: Long, val libraryVersion: Int)

    fun deviceInfoRequest() = buildFrame(Cmd.DEVICE_INFO, ByteArray(0))
    fun systemInfoRequest() = buildFrame(Cmd.SYSTEM_INFO, byteArrayOf(0, 0))
    fun versionInfoRequest() = buildFrame(Cmd.VERSION_INFO, byteArrayOf(0, 0))

    fun u32(b: ByteArray, off: Int): Long =
        (0 until 4).fold(0L) { acc, i -> acc or ((b[off + i].toLong() and 0xFF) shl (8 * i)) }

    /** Boards at software version 75 or below have no security and don't support the command. */
    fun needsUnlock(softwareVersion: Int) = softwareVersion > 75

    /** The 32-byte hash VerifySecurity expects, from numbers the board reports about itself. */
    fun securityHash(serial: Long, model: Long, partNumberReported: Long): ByteArray {
        val m = model.toInt()
        // One production run reports a part number its own hash doesn't use.
        val part = (if (partNumberReported == 370357L && model == 39915L) 374677L else partNumberReported).toInt()
        val sn = serial.toInt()
        val hash = ByteArray(32)
        for (b in 0 until 32) {
            var h = (b + 1) and 0xFF
            if ((sn ushr b) and 1 == 1) {
                val p = if (b < 16) ((part shl 16) or (part ushr 16)) ushr b else part ushr b
                h = h xor (p and 0xFF)
            } else {
                h = h xor ((h * (b + m)) and 0xFF)
            }
            hash[b] = h.toByte()
        }
        return hash
    }

    fun verifySecurityRequest(id: Identity): ByteArray {
        val content = ByteArray(36)
        securityHash(id.serial, id.model, id.partNumber).copyInto(content, 0)
        val v = 8 * id.libraryVersion
        for (i in 0 until 4) content[32 + i] = ((v shr (8 * i)) and 0xFF).toByte()
        return buildFrame(Cmd.VERIFY_SECURITY, content)
    }

    fun hex(b: ByteArray, len: Int = b.size) = (0 until minOf(len, b.size)).joinToString(" ") { "%02X".format(b[it]) }
}
