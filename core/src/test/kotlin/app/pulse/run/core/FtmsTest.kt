package app.pulse.run.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class FtmsTest {
    @Test fun treadmillDataLayout() {
        val d = Ftms.treadmillData(10.0, 1234.0, 2.0, 150, 600)
        // flags 0x050C: distance, inclination, heart rate, elapsed
        assertEquals(0x0C, d[0].toInt() and 0xFF)
        assertEquals(0x05, d[1].toInt() and 0xFF)
        assertArrayEquals(byteArrayOf(0xE8.toByte(), 0x03), d.copyOfRange(2, 4))        // 1000 = 10.00 km/h
        assertArrayEquals(byteArrayOf(0xD2.toByte(), 0x04, 0x00), d.copyOfRange(4, 7))  // 1234 m
        assertArrayEquals(byteArrayOf(0x14, 0x00), d.copyOfRange(7, 9))                 // 2.0 %
        assertEquals(150, d[11].toInt() and 0xFF)
        assertArrayEquals(byteArrayOf(0x58, 0x02), d.copyOfRange(12, 14))               // 600 s
        assertEquals(14, d.size)
        assertEquals(13, Ftms.treadmillData(5.0, 0.0, -1.0, 0, 1).size)
    }
}
