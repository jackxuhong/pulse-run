package app.pulse.run.core

import app.pulse.run.core.FitPro.Field
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FitProTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test fun readsActualSpeedAndIncline() {
        // Read fields 16 and 17 with an empty write section.
        val f = FitPro.readWrite(emptyMap(), listOf(Field.ACTUAL_INCLINE, Field.ACTUAL_KPH))
        assertArrayEquals(bytes(0x04, 0x09, 0x02, 0x00, 0x03, 0x00, 0x00, 0x03, 0x15), f)
    }

    @Test fun writesModeAlone() {
        val f = FitPro.readWrite(mapOf(Field.WORKOUT_MODE to 2.0), emptyList())
        // write section: 2 mask bytes (max id 12), bit 4 of byte 1, value 02; read section 00
        assertArrayEquals(bytes(0x04, 0x09, 0x02, 0x02, 0x00, 0x10, 0x02, 0x00), f.copyOf(8))
        assertTrue(FitPro.isValid(f))
    }

    @Test fun encodesSpeedAndNegativeGrade() {
        assertArrayEquals(bytes(0xF4, 0x01), Field.KPH.encode(5.0))
        assertArrayEquals(bytes(0xD4, 0xFE), Field.GRADE.encode(-3.0))
        assertEquals(-3.0, Field.GRADE.decode(bytes(0xD4, 0xFE), 0), 1e-9)
        assertEquals(5.0, Field.KPH.decode(bytes(0xF4, 0x01), 0), 1e-9)
    }

    @Test fun writeValuesFollowFieldOrder() {
        val f = FitPro.readWrite(mapOf(Field.GRADE to 2.0, Field.KPH to 6.5), emptyList())
        // mask byte 0 = 0b11, then KPH (650 = 0x028A) then GRADE (200 = 0x00C8)
        assertArrayEquals(bytes(0x04, 0x0B, 0x02, 0x01, 0x03, 0x8A, 0x02, 0xC8, 0x00, 0x00), f.copyOf(10))
    }

    @Test fun parsesResponse() {
        val reads = listOf(Field.ACTUAL_KPH, Field.ACTUAL_INCLINE, Field.WORKOUT_MODE)
        // header: dev 4, len, cmd 2, status 2; then mode(12), kph(16), incline(17) in id order
        val body = bytes(0x04, 0x00, 0x02, 0x02, 0x02, 0xF4, 0x01, 0x64, 0x00)
        val frame = body + byteArrayOf(0)
        frame[1] = frame.size.toByte()
        frame[frame.size - 1] = FitPro.checksum(frame, frame.size - 1)
        val v = FitPro.parse(frame, frame.size, reads)!!
        assertEquals(2.0, v[Field.WORKOUT_MODE]!!, 0.0)
        assertEquals(5.0, v[Field.ACTUAL_KPH]!!, 1e-9)
        assertEquals(1.0, v[Field.ACTUAL_INCLINE]!!, 1e-9)
    }

    @Test fun rejectsBadChecksumAndShortReplies() {
        val f = FitPro.readWrite(emptyMap(), listOf(Field.ACTUAL_KPH))
        f[f.size - 1] = (f[f.size - 1] + 1).toByte()
        assertFalse(FitPro.isValid(f))
        assertNull(FitPro.parse(bytes(0x04, 0x05, 0x02, 0x08, 0x13), 5, listOf(Field.ACTUAL_KPH)))
        assertTrue(FitPro.isSecurityBlock(bytes(0x04, 0x05, 0x02, 0x08, 0x13)))
    }

    @Test fun keyObjectIdleAndPressed() {
        val idle = bytes(0, 0, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0, 0, 0, 0)
        assertEquals(FitPro.Key.NONE, FitPro.keyCode(idle, 0))
        val stop = bytes(1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x15, 0, 0x20, 0)
        assertEquals(FitPro.Key.STOP, FitPro.keyCode(stop, 0))
    }

    @Test fun refusesFirmwareCommands() {
        try { FitPro.buildFrame(9, ByteArray(0)); throw AssertionError("built Update") } catch (e: IllegalArgumentException) {}
        try { FitPro.buildFrame(56, ByteArray(0)); throw AssertionError("built bootloader") } catch (e: IllegalArgumentException) {}
    }

    @Test fun securityRequestShape() {
        val req = FitPro.verifySecurityRequest(FitPro.Identity(80, 0x12345678L, 39915L, 370357L, 3))
        assertEquals(40, req.size)
        assertEquals(144, req[2].toInt() and 0xFF)
        assertEquals(24, req[3 + 32].toInt())
        assertTrue(FitPro.isValid(req))
        // The fix-up for that one part number changes the hash.
        val a = FitPro.securityHash(0x12345678L, 39915L, 370357L)
        val b = FitPro.securityHash(0x12345678L, 39915L, 374677L)
        assertArrayEquals(b, a)
        // Bit 0 of the serial is 0, so byte 0 is 1 xor ((1 * model) & 0xFF).
        assertEquals((1 xor ((1 * 39915) and 0xFF)).toByte(), FitPro.securityHash(0x12345678L, 39915L, 1L)[0])
    }
}
