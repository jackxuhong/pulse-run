package app.pulse.run.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiscTest {
    @Test fun jsonRoundTrip() {
        val text = Json.write(linkedMapOf("a" to 1, "b" to listOf(1.5, "x\"y\n"), "c" to null, "d" to true, "e" to Double.NaN))
        assertEquals("{\"a\":1,\"b\":[1.5,\"x\\\"y\\n\"],\"c\":null,\"d\":true,\"e\":null}", text)
        val back = Json.parse(text).asMap()
        assertEquals("x\"y\n", back["b"].asList()[1])
        assertEquals(1L, back["a"])
    }

    @Test fun profilesFromHubKeepOnlyWhatTheAppNeeds() {
        val book = ProfileBook(localOnly = listOf(Profile("local-1", "Visitor")))
        val ok = book.mergeHub("""{"profiles":[{"id":"1","name":"Ana","age":34,"weight_kg":61.5,"email":"x@example.com","sex":"female"},{"id":"guest","name":"Guest"},{"name":"no id"}]}""")
        assertTrue(ok)
        assertEquals(listOf("1", "local-1"), book.all.map { it.id })
        val saved = book.toJson()
        assertFalse(saved.contains("example.com"))
        val again = ProfileBook.fromJson(saved)
        assertEquals(61.5, again.find("1")!!.weightKg!!, 0.0)
        assertTrue(again.find("local-1")!!.local)
        assertFalse(book.mergeHub("not json"))
        assertEquals(1, book.hub.size)  // a bad download keeps the cache
    }

    @Test fun maxHrFallsBackToAge() {
        assertEquals(180, Profile("a", "A", age = 40).effectiveMaxHr())
        assertEquals(170, Profile("a", "A", age = 40, maxHr = 170).effectiveMaxHr())
    }

    @Test fun caloriesFollowAcsm() {
        // Walking 5 km/h flat, 70 kg: VO2 = 0.1*83.33+3.5 = 11.83 -> 4.14 kcal/min
        assertEquals(4.14, Effort.kcalPerMinute(5.0, 0.0, 70.0), 0.01)
        // Running 10 km/h at 1 %, 70 kg: S=166.67, VO2 = 33.33+1.5+3.5 = 38.33 -> 13.42 kcal/min
        assertEquals(13.42, Effort.kcalPerMinute(10.0, 1.0, 70.0), 0.01)
        assertEquals(Effort.kcalPerMinute(5.0, 0.0, 70.0), Effort.kcalPerMinute(5.0, -3.0, 70.0), 1e-9)
    }

    @Test fun zones() {
        assertEquals(0, Effort.zone(80, 180))
        assertEquals(3, Effort.zone(130, 180))
        assertEquals(5, Effort.zone(175, 180))
    }

    @Test fun plansFillTheirLength() {
        for (n in Plans.names) for (min in listOf(10, 25, 60)) {
            val p = Plans.build(n, min, 3)
            assertEquals("$n $min", min * 60, p.totalSeconds)
            assertTrue(p.steps.all { it.inclinePct in 0.0..12.0 })
        }
        assertEquals(12.0, Plans.build("Long climb", 30, 5).steps.last().inclinePct, 0.0)
    }

    @Test fun rollingHillsIsACircuit() {
        val p = Plans.build("Rolling hills", 60, 4)
        assertEquals(18, p.steps.size)  // two laps of nine
        assertEquals(10.0, p.steps.maxOf { it.inclinePct }, 0.0)
        for (t in 0 until 1800) assertEquals(p.inclineAt(t.toDouble()), p.inclineAt(t + 1800.0), 0.0)
        assertTrue(p.steps.filter { it.label == "The wall" }.all { it.seconds in 60..120 })
        assertEquals(9, Plans.build("Rolling hills", 30, 1).steps.size)
    }

    @Test fun aPlanSaysWhereYouAre() {
        val hills = Plans.build("Hills", 10, 3)
        assertEquals("Flat  ·  2:00 left  ·  next: Hill 8.0%", hills.cue(0.0))
        assertEquals("Hill  ·  0:01 left  ·  next: Flat 3.0%", hills.cue(239.5) { it + 2 })
        assertEquals("Easy  ·  1:15 left  ·  next: Fast", Plans.build("Intervals", 30, 3).cue(45.0))
        assertEquals("Hold  ·  7:00 left", Plans.build("Long climb", 30, 3).cue(1380.0))  // steps alike are one part
        assertNull(hills.cue(600.0))
    }

    @Test fun units() {
        assertEquals("6:00", Units.METRIC.pace(10.0))
        assertEquals("1:02:03", formatClock(3723))
        assertEquals(1.0, Units.IMPERIAL.distance(1609.344), 1e-9)
    }

    @Test fun gpxRoute() {
        val gpx = """<?xml version="1.0"?><gpx><trk><name>Test hill</name><trkseg>
            <trkpt lat="45.0000" lon="-75.0000"><ele>100</ele></trkpt>
            <trkpt lat="45.0009" lon="-75.0000"><ele>105</ele></trkpt>
            <trkpt lat="45.0018" lon="-75.0000"><ele>110</ele></trkpt>
            <trkpt lat="45.0027" lon="-75.0000"><ele>110</ele></trkpt>
            </trkseg></trk></gpx>"""
        val r = Route.fromGpx(gpx.byteInputStream(), "file")
        assertEquals("Test hill", r.name)
        assertEquals(300.0, r.lengthM, 1.0)
        assertEquals(5.0, r.gradeAt(10.0), 0.2)
        assertEquals(0.0, r.gradeAt(250.0), 0.5)  // the bend at 200 m is rounded off
        assertEquals(10.0, r.climbM, 1e-6)
        val rev = r.reversed()
        assertEquals(0.0, rev.gradeAt(10.0), 0.5)
        assertEquals(-5.0, rev.gradeAt(150.0), 0.5)
        val tb = r.thereAndBack()
        assertEquals(600.0, tb.lengthM, 2.0)
        assertEquals(100.0, tb.elevationAt(tb.lengthM), 1e-6)
    }

    @Test fun aBumpyRouteChangesInclineOncePerStretch() {
        // 2 km at 3 %, with a bump of a metre every 40 m, and a point every 10 m
        val d = DoubleArray(201) { it * 10.0 }
        val r = Route("bumpy", d, DoubleArray(201) { d[it] * 0.03 + if (it % 4 == 2) 1.0 else 0.0 })
        val g = (0 until 2000).map { r.gradeAt(it.toDouble()) }
        assertTrue(g.all { it in 2.0..4.0 && it * 2 % 1.0 == 0.0 })
        assertTrue(g.zipWithNext().withIndex().all { (i, p) -> p.first == p.second || (i + 1) % 100 == 0 })
        assertEquals(60.0, g.sum() / 100, 3.0)  // the climb is kept
        assertEquals(g.last(), r.gradeAt(9999.0), 0.0)
        assertEquals(0.0, Route("dot", doubleArrayOf(0.0, 0.5), doubleArrayOf(1.0, 9.0)).gradeAt(0.2), 0.0)
    }

    @Test fun gpxWithoutElevationIsRefused() {
        val gpx = """<gpx><trk><trkseg><trkpt lat="1" lon="1"/><trkpt lat="1.001" lon="1"/></trkseg></trk></gpx>"""
        try { Route.fromGpx(gpx.byteInputStream(), "f"); throw AssertionError() } catch (e: IllegalArgumentException) {}
    }

    @Test fun freeRunHasNoTarget() {
        assertNull(Program.FreeRun.target(10.0, 10.0, 6.0))
    }
}
