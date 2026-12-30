package app.pulse.run.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SessionTest {
    private val runner = Profile("p1", "Runner", age = 40, weightKg = 70.0)

    @Test fun warmupAndCooldownAreNotCounted() {
        val s = Session(runner, Program.FreeRun, "t1", 0, Session.Settings(warmupS = 60, cooldownS = 60))
        repeat(60) { s.tick(1.0, 3.0, 0.0, 100, true) }
        assertEquals(Session.Phase.MAIN, s.phase)
        repeat(600) { s.tick(1.0, 9.0, 1.0, 150, true) }
        s.startCooldown(9.0)
        repeat(60) { s.tick(1.0, 4.0, 0.0, 120, true) }
        assertEquals(Session.Phase.FINISHED, s.phase)
        assertEquals(600.0, s.mainSeconds, 1e-6)
        assertEquals(1500.0, s.distanceM, 1e-6)
        assertEquals(150, s.avgHr)
        assertEquals(15.0, s.climbM, 1e-6)
        assertTrue(s.kcal > 100 && s.kcal < 150)
        assertEquals(720, s.samples.size)
        assertEquals(false, s.endedEarly)
    }

    @Test fun pausedTimeIsNotCounted() {
        val s = Session(runner, Program.FreeRun, "t1", 0, Session.Settings(warmupS = 0))
        repeat(10) { s.tick(1.0, 6.0, 0.0, 0, true) }
        repeat(30) { s.tick(1.0, 0.0, 0.0, 0, false) }
        assertEquals(10.0, s.mainSeconds, 1e-6)
    }

    @Test fun cooldownOnlyLowersSpeed() {
        val s = Session(runner, Program.FreeRun, "t1", 0, Session.Settings(warmupS = 0, cooldownS = 100, cooldownFloorKmh = 3.0))
        repeat(120) { s.tick(1.0, 10.0, 0.0, 0, true) }
        s.startCooldown(10.0)
        var current = 10.0
        repeat(100) {
            val a = s.autoSpeed(current)!!
            assertTrue(a <= current + 1e-9)
            current = a
            s.tick(1.0, current, 0.0, 0, true)
        }
        assertEquals(3.0, current, 0.2)
        // starting cool-down slower than the floor never speeds the belt up
        val slow = Session(runner, Program.FreeRun, "t1", 0, Session.Settings(warmupS = 0, cooldownFloorKmh = 3.0))
        repeat(120) { slow.tick(1.0, 2.0, 0.0, 0, true) }
        slow.startCooldown(2.0)
        assertTrue(slow.autoSpeed(2.0)!! <= 2.0)
    }

    @Test fun planMovesToCooldownWhenDone() {
        val plan = Plans.build("Hills", 10, 3)
        val s = Session(runner, plan, "t1", 0, Session.Settings(warmupS = 0))
        repeat(599) { s.tick(1.0, 6.0, s.target()!!.inclinePct, 0, true) }
        assertEquals(Session.Phase.MAIN, s.phase)
        s.tick(1.0, 6.0, 0.0, 0, true)
        assertEquals(Session.Phase.COOLDOWN, s.phase)
        assertNull(s.target())
    }

    @Test fun stoppingAPlanEarlyIsMarked() {
        val s = Session(runner, Plans.build("Pyramid", 30, 2), "t1", 0, Session.Settings(warmupS = 0))
        repeat(120) { s.tick(1.0, 6.0, 1.0, 0, true) }
        s.startCooldown(6.0)
        assertTrue(s.endedEarly)
    }

    @Test fun recordHasTheSharedShape() {
        val s = Session(runner, Program.FreeRun, "tm", 1_700_000_000_000, Session.Settings(warmupS = 0, cooldownS = 0))
        repeat(120) { s.tick(1.0, 8.0, 2.0, 140, true) }
        s.end()
        val json = Json.write(WorkoutRecord.build(s, "1.0.0"))
        val m = Json.parse(json).asMap()
        assertEquals("pulse.workout/1", m["format"])
        assertEquals("run-tm-1700000000000", m["id"])
        assertEquals("p1", m["person"].asMap()["id"])
        assertEquals(120L, m["duration_s"])
        assertEquals(6, m["samples"].asMap()["fields"].asList().size)
        val stamped = Json.parse(WorkoutRecord.stamp(json, 42L)).asMap()
        assertEquals(42L, stamped["device_time_ms"])
        assertEquals(267L, WorkoutRecord.summary(json)!!.distanceM)
    }
}

class OutboxTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun guestsStayLocal() {
        val o = Outbox(tmp.root)
        o.save("run-a-1", "{\"id\":\"run-a-1\"}", upload = true)
        o.save("run-a-2", "{\"id\":\"run-a-2\"}", upload = false)
        assertEquals(2, o.history().size)
        assertEquals(1, o.pendingCount())
        o.markSent(o.pending().first())
        assertEquals(0, o.pendingCount())
        assertEquals(2, o.history().size)
    }

    @Test fun backlogIsOldestFirst() {
        val o = Outbox(tmp.root)
        o.save("run-a-1700000002000", "{}", true)
        o.save("run-a-1700000001000", "{}", true)
        assertEquals("run-a-1700000001000.json", o.pending().first().name)
    }

    @Test fun promotedProfileQueuesItsHistory() {
        val o = Outbox(tmp.root)
        o.save("run-a-1", "{\"id\":\"run-a-1\",\"person\":{\"id\":\"local-x\",\"name\":\"Sam\"}}", upload = false)
        o.save("run-a-2", "{\"id\":\"run-a-2\",\"person\":{\"id\":\"other\",\"name\":\"Kim\"}}", upload = false)
        o.queueHistoryFor("local-x") { it.replace("local-x", "hub-7") }
        assertEquals(1, o.pendingCount())
        assertTrue(o.pending().first().readText().contains("hub-7"))
    }
}

class InclineAheadTest {
    private val plan = Program.Plan("p", listOf(Step(120, 1.0, 1.0, "Flat"), Step(120, 6.0, 0.85, "Hill")))
    private val route = Program.RouteRun(Route("r", doubleArrayOf(0.0, 500.0, 1000.0), doubleArrayOf(0.0, 20.0, 20.0)))
    private fun session(p: Program) = Session(Profile.GUEST, p, "t", 0, Session.Settings(warmupS = 60, warmupKmh = 3.6))

    @Test fun aPlanComesAfterTheWarmUpAndMovesWithTime() {
        val s = session(plan)
        assertEquals(0.0, s.inclineAhead(30.0)!!, 0.0)
        assertEquals(1.0, s.inclineAhead(61.0)!!, 0.0)
        assertEquals(6.0, s.inclineAhead(185.0)!!, 0.0)
        repeat(60 + 100) { s.tick(1.0, 6.0, 0.0, 0, true) }
        assertEquals(1.0, s.inclineAhead(0.0)!!, 0.0)
        assertEquals(6.0, s.inclineAhead(25.0)!!, 0.0)
        assertEquals(7.5, s.inclineAhead(25.0, 1.5)!!, 0.0)
        assertEquals("cool-down is level, whatever the change", 0.0, s.inclineAhead(141.0, 1.5)!!, 0.0)
    }

    @Test fun aRouteMovesWithDistance() {
        val s = session(route)
        assertEquals(0.0, s.inclineAhead(59.0)!!, 0.0)   // 60 s of warm-up at 1 m/s
        assertEquals(4.0, s.inclineAhead(61.0)!!, 0.0)
        repeat(60) { s.tick(1.0, 3.6, 0.0, 0, true) }
        repeat(100) { s.tick(1.0, 18.0, 4.0, 0, true) }  // 500 m
        assertEquals(500.0, s.distanceM, 6.0)
        assertEquals(4.0, s.inclineAhead(-100.0)!!, 0.0)
        assertEquals("a flat stretch keeps the runner's change", 1.0, s.inclineAhead(150.0, 1.0)!!, 0.0)
        assertEquals(0.0, s.inclineAhead(600.0)!!, 0.0)
        assertEquals(4.0, route.maxIncline, 0.0)
    }

    @Test fun aFreeRunHasNothingAhead() { assertEquals(null, session(Program.FreeRun).inclineAhead(10.0)) }
}
