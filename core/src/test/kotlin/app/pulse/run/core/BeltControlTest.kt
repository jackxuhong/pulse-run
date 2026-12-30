package app.pulse.run.core

import app.pulse.run.core.BeltControl.Cmd
import app.pulse.run.core.BeltControl.Event
import app.pulse.run.core.BeltControl.Reading
import app.pulse.run.core.FitPro.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BeltControlTest {
    private val limits = BeltControl.Limits(1.6, 19.0, -3.0, 12.0)

    @Test fun neverStartsByItself() {
        val b = BeltControl(limits)
        val out = b.tick(Reading(Mode.IDLE, 0.0, 0.0), 1000, sessionActive = false)
        assertTrue(out.cmds.none { it is Cmd.SetMode || it is Cmd.SetSpeed })
    }

    @Test fun writesRunningAloneThenRampsSpeed() {
        val b = BeltControl(limits)
        b.start(10.0)
        val first = b.tick(Reading(Mode.IDLE, 0.0, 0.0), 1000, true)
        assertEquals(listOf(Cmd.SetMode(Mode.RUNNING)), first.cmds)
        var t = 1000L
        var last = 0.0
        repeat(40) {
            t += 1000
            val out = b.tick(Reading(Mode.RUNNING, last, 0.0), t, true)
            out.cmds.filterIsInstance<Cmd.SetSpeed>().forEach {
                assertTrue("ramp too steep: $last -> ${it.kph}", it.kph - maxOf(last, limits.minKph) <= BeltControl.RAMP_KMH_PER_S + 1e-9)
                last = it.kph
            }
        }
        assertEquals(10.0, last, 1e-9)
    }

    @Test fun clampsToBoardLimits() {
        val b = BeltControl(limits)
        b.start(50.0)
        assertEquals(19.0, b.wantKph, 0.0)
        b.setGrade(30.0)
        assertEquals(12.0, b.wantGrade, 0.0)
        b.setGrade(-10.0)
        assertEquals(-3.0, b.wantGrade, 0.0)
    }

    @Test fun resultsGoesThroughIdle() {
        val b = BeltControl(limits)
        b.start(3.0)
        assertEquals(listOf(Cmd.SetMode(Mode.IDLE)), b.tick(Reading(Mode.RESULTS, 0.0, 0.0), 1000, true).cmds)
        assertEquals(listOf(Cmd.SetMode(Mode.RUNNING)), b.tick(Reading(Mode.IDLE, 0.0, 0.0), 2000, true).cmds)
    }

    @Test fun pauseStopsBelt() {
        val b = BeltControl(limits)
        b.start(5.0)
        b.pause()
        assertEquals(listOf(Cmd.SetMode(Mode.PAUSE)), b.tick(Reading(Mode.RUNNING, 5.0, 0.0), 1000, false).cmds)
    }

    @Test fun safetyKeyLatchesAndRefusesSpeed() {
        val b = BeltControl(limits)
        b.start(5.0)
        val out = b.tick(Reading(Mode.SAFETY_KEY_OUT, 0.0, 0.0), 1000, true)
        assertTrue(Event.SAFETY_KEY_OUT in out.events)
        assertTrue(out.cmds.isEmpty())
        assertFalse(b.start(5.0))
        // The board reports the key in bursts: a reading in between must not clear the latch.
        b.tick(Reading(Mode.IDLE, 0.0, 0.0), 1500, false)
        assertTrue(b.safetyKeyOut)
        b.tick(Reading(Mode.SAFETY_KEY_OUT, 0.0, 0.0), 2000, false)
        b.tick(Reading(Mode.IDLE, 0.0, 0.0), 2500, false)
        val back = b.tick(Reading(Mode.IDLE, 0.0, 0.0), 5600, false)
        assertTrue(Event.SAFETY_KEY_BACK in back.events)
        assertTrue(b.start(5.0))
    }

    @Test fun runawayIsPausedAndReported() {
        val b = BeltControl(limits)
        b.tick(Reading(Mode.IDLE, 4.0, 0.0), 2000, false)
        val out = b.tick(Reading(Mode.IDLE, 4.0, 0.0), 5100, false)
        assertTrue(Event.RUNAWAY in out.events)
        assertEquals(listOf(Cmd.SetMode(Mode.PAUSE)), out.cmds)
        // and again a second later while it keeps moving
        assertEquals(listOf(Cmd.SetMode(Mode.PAUSE)), b.tick(Reading(Mode.IDLE, 4.0, 0.0), 6200, false).cmds)
    }

    @Test fun consoleStopStopsAndIsReported() {
        val b = BeltControl(limits)
        b.start(6.0)
        val out = b.tick(Reading(Mode.RUNNING, 6.0, 0.0, key = FitPro.Key.STOP), 1000, true)
        assertTrue(Event.KEY_STOP in out.events)
        assertFalse(b.wantRunning)
        assertEquals(listOf(Cmd.SetMode(Mode.PAUSE)), out.cmds)
        // a held key is one press
        assertTrue(Event.KEY_STOP !in b.tick(Reading(Mode.PAUSE, 0.0, 0.0, key = FitPro.Key.STOP), 1300, true).events)
    }

    @Test fun aStopTapBetweenTwoPollsStillStops() {
        for (left in listOf(Mode.PAUSE, Mode.RESULTS, Mode.IDLE)) {
            val b = BeltControl(limits)
            b.start(6.0)
            // Before the belt has run, Pause or Idle is only where it starts from.
            assertEquals(listOf(Cmd.SetMode(Mode.RUNNING)), b.tick(Reading(Mode.PAUSE, 0.0, 0.0), 1000, true).cmds)
            b.tick(Reading(Mode.RUNNING, 6.0, 0.0), 2000, true)
            assertTrue(b.tick(Reading(Mode.UNKNOWN, 6.0, 0.0), 2200, true).events.isEmpty())
            b.tick(Reading(Mode.RUNNING, 6.0, 0.0), 3000, true)
            // The board paused itself and the key was never seen.
            assertEquals(listOf(Event.KEY_STOP), b.tick(Reading(left, 5.0, 0.0), 4000, true).events)
            for (t in 4200L..9000L step 200) {
                val out = b.tick(Reading(left, 0.0, 0.0), t, false)
                assertTrue("never started again", out.events.isEmpty() && out.cmds.none { it is Cmd.SetMode || it is Cmd.SetSpeed })
            }
            assertTrue(b.start(6.0))
            assertTrue(b.tick(Reading(left, 0.0, 0.0), 10000, true).cmds.single() is Cmd.SetMode)
        }
    }

    @Test fun boardLimitsAreSanityChecked() {
        val l = BeltControl.Limits.fromBoard(0.0, 400.0, -50.0, 15.0)
        assertEquals(0.5, l.minKph, 0.0)
        assertEquals(25.0, l.maxKph, 0.0)
        assertEquals(-6.0, l.minGrade, 0.0)
        assertEquals(15.0, l.maxGrade, 0.0)
    }
}

class BeltSlowdownTest {
    @Test fun aBeltSlowingAfterAStopIsNotARunaway() {
        val b = BeltControl(BeltControl.Limits(1.6, 19.0, -3.0, 12.0))
        var kph = 12.0
        var t = 0L
        repeat(12) {
            t += 500
            val out = b.tick(Reading(Mode.PAUSE, kph, 0.0), t, false)
            assertTrue(Event.RUNAWAY !in out.events)
            kph = maxOf(0.0, kph - 1.0)
        }
    }
}
