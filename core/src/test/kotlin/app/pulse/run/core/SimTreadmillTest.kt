package app.pulse.run.core

import app.pulse.run.core.BeltControl.Cmd
import app.pulse.run.core.BeltControl.Event
import app.pulse.run.core.BeltControl.Reading
import app.pulse.run.core.FitPro.Mode
import app.pulse.run.core.TreadmillChooser.Source
import app.pulse.run.core.TreadmillChooser.Use
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The simulator driven by the real belt rules, five cycles a second, the way the app runs it. */
class SimTreadmillTest {

    private class Rig {
        val sim = SimTreadmill()
        val belt = BeltControl()
        var t = 10_000L
        var reading: Reading = sim.read()
        val events = ArrayList<Event>()
        val cmds = ArrayList<Cmd>()
        var sessionActive = false

        init {
            val l = sim.limits
            belt.setLimits(BeltControl.Limits.fromBoard(l.minKph, l.maxKph, l.minGrade, l.maxGrade))
        }

        fun run(seconds: Double, each: (Reading) -> Unit = {}) {
            repeat(Math.round(seconds / 0.2).toInt()) {
                val out = belt.tick(reading, t, sessionActive)
                events += out.events
                cmds += out.cmds
                sim.apply(out.cmds)
                sim.step(0.2)
                t += 200
                reading = sim.read()
                each(reading)
            }
        }

        fun start(kph: Double) { sessionActive = true; assertTrue(belt.start(kph)) }
    }

    @Test fun reportsLimitsTheBeltRulesAccept() {
        val l = SimTreadmill().limits
        assertEquals(l, BeltControl.Limits.fromBoard(l.minKph, l.maxKph, l.minGrade, l.maxGrade))
    }

    @Test fun staysStillUntilStarted() {
        val r = Rig()
        r.run(10.0) { assertEquals(0.0, it.actualKph, 0.0) }
        assertEquals(Mode.IDLE, r.reading.mode)
        assertTrue(r.cmds.none { it is Cmd.SetMode || it is Cmd.SetSpeed })
    }

    @Test fun speedRampsUpLikeAMotor() {
        val r = Rig()
        r.start(10.0)
        var last = 0.0
        var reachedAt = -1.0
        var t = 0.0
        r.run(40.0) {
            t += 0.2
            assertTrue("jumped from $last to ${it.actualKph}", it.actualKph - last <= SimTreadmill.ACCEL_KMH_PER_S * 0.2 + 1e-6)
            assertTrue(it.actualKph <= 10.0 + 1e-9)
            if (reachedAt < 0 && it.actualKph >= 9.99) reachedAt = t
            last = it.actualKph
        }
        assertEquals(Mode.RUNNING, r.reading.mode)
        assertEquals(10.0, r.reading.actualKph, 0.01)
        // Held back by the belt rules' gentle ramp, not the motor, so it takes a good 12 seconds or more.
        assertTrue("reached 10 km/h after $reachedAt s", reachedAt in 12.0..25.0)
    }

    @Test fun inclineMovesSlowly() {
        val r = Rig()
        r.start(5.0)
        r.belt.setGrade(8.0)
        r.run(2.0)
        assertTrue(r.reading.actualGrade in 0.5..1.5)
        r.run(20.0)
        assertEquals(8.0, r.reading.actualGrade, 0.01)
        r.belt.setGrade(50.0)  // clamped to the simulated board's 15 %
        r.run(30.0)
        assertEquals(15.0, r.reading.actualGrade, 0.01)
    }

    @Test fun pauseSlowsTheBeltToAStop() {
        val r = Rig()
        r.start(8.0)
        r.run(25.0)
        r.belt.pause(); r.sessionActive = false
        var last = r.reading.actualKph
        r.run(6.0) { assertTrue(it.actualKph <= last + 1e-9); last = it.actualKph }
        assertEquals(0.0, r.reading.actualKph, 0.0)
        assertEquals(Mode.PAUSE, r.reading.mode)
        assertTrue(Event.RUNAWAY !in r.events)
    }

    @Test fun safetyKeyStopsTheBeltAndBlocksARestart() {
        val r = Rig()
        r.start(8.0)
        r.run(20.0)
        r.sim.pullSafetyKey()
        val before = r.cmds.size
        r.run(4.0)
        assertTrue(Event.SAFETY_KEY_OUT in r.events)
        assertEquals(0.0, r.reading.actualKph, 0.0)
        assertTrue("no speed may be written while the key is out", r.cmds.drop(before).none { it is Cmd.SetSpeed || it == Cmd.SetMode(Mode.RUNNING) })
        assertFalse(r.belt.start(5.0))

        r.sim.replaceSafetyKey()
        r.run(1.0)
        assertFalse(r.belt.start(5.0))  // not until it has been back a while
        r.run(3.0)
        assertTrue(Event.SAFETY_KEY_BACK in r.events)
        assertTrue(r.belt.start(5.0))
        r.run(15.0)
        assertEquals(5.0, r.reading.actualKph, 0.01)
    }

    @Test fun consoleKeysAreReportedOnce() {
        val r = Rig()
        r.sim.pressStart()
        r.run(2.0)
        assertEquals(1, r.events.count { it == Event.KEY_START })
        assertEquals(0.0, r.reading.actualKph, 0.0)  // START alone never moves the belt

        r.start(6.0)
        r.run(15.0)
        r.sim.pressStop()
        r.run(5.0)
        assertEquals(1, r.events.count { it == Event.KEY_STOP })
        assertFalse(r.belt.wantRunning)
        assertEquals(0.0, r.reading.actualKph, 0.0)
    }

    @Test fun runawayBeltRaisesTheAlarmAndIsStopped() {
        val r = Rig()
        r.sim.startRunaway(3.0, stuckS = 6.0)
        var pausesSent = 0
        r.run(5.0) { }
        assertTrue("alarm within about 3 seconds of moving", Event.RUNAWAY in r.events)
        assertTrue(r.belt.runawayActive)
        pausesSent = r.cmds.count { it == Cmd.SetMode(Mode.PAUSE) }
        assertTrue(pausesSent >= 1)
        r.run(10.0)
        assertEquals(0.0, r.reading.actualKph, 0.0)
        assertEquals(Mode.PAUSE, r.reading.mode)
        r.run(1.0)
        assertFalse(r.belt.runawayActive)
    }

    @Test fun heartRateFollowsTheEffort() {
        val r = Rig()
        assertEquals("no pulse before anyone runs", 0, r.reading.pulse)
        r.start(5.0)
        r.run(240.0)
        val walking = r.reading.pulse
        r.belt.setSpeed(11.0)
        r.run(240.0)
        val running = r.reading.pulse
        r.belt.setGrade(6.0)
        r.run(240.0)
        val climbing = r.reading.pulse
        assertTrue("walking $walking", walking in 95..120)
        assertTrue("running $running", running in 140..165)
        assertTrue("climbing $climbing > running $running", climbing > running + 10)
        assertTrue(climbing <= 192)

        r.belt.pause(); r.sessionActive = false
        r.run(60.0)
        assertTrue("recovering ${r.reading.pulse}", r.reading.pulse in 70 until climbing - 30)
    }

    @Test fun autoUsesTheBoardWheneverOneIsPlugged() {
        val c = TreadmillChooser(Source.AUTO, startMs = 0, graceMs = 6000)
        assertEquals(Use.BOARD, c.decide(boardPlugged = false, nowMs = 1000))  // still looking
        assertEquals(Use.SIMULATOR, c.decide(false, 7000))
        assertEquals(Use.BOARD, c.decide(true, 9000))
        assertEquals("never falls back once a board was seen", Use.BOARD, c.decide(false, 60_000))

        val withBoard = TreadmillChooser(Source.AUTO, 0)
        assertEquals(Use.BOARD, withBoard.decide(true, 0))
        assertEquals(Use.BOARD, withBoard.decide(false, 30_000))
    }

    @Test fun chosenSourceIsKept() {
        assertEquals(Use.SIMULATOR, TreadmillChooser(Source.SIMULATOR, 0).decide(true, 0))
        assertEquals(Use.BOARD, TreadmillChooser(Source.BOARD, 0).decide(false, 60_000))
        assertEquals(Source.AUTO, Source.of(null))
        assertEquals(Source.SIMULATOR, Source.of("simulator"))
        assertEquals(Source.AUTO, Source.of("garbage"))
    }

    @Test fun simulatedRunsAreMarked() {
        val s = Session(Profile("1", "Ana"), Program.FreeRun, "treadmill", 1_000L)
        val json = Json.write(WorkoutRecord.build(s, "1.1.0", simulated = true))
        assertTrue(WorkoutRecord.summary(json)!!.simulated)
        assertFalse(WorkoutRecord.summary(Json.write(WorkoutRecord.build(s, "1.1.0")))!!.simulated)
    }
}
