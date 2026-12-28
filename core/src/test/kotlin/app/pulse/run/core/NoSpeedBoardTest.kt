package app.pulse.run.core

import app.pulse.run.core.BeltControl.Cmd
import app.pulse.run.core.BeltControl.Event
import app.pulse.run.core.FitPro.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A board that always reports a speed of 0, as the NordicTrack Elite 900's does, but counts distance. */
class NoSpeedBoardTest {
    private val b = BeltControl(BeltControl.Limits(1.0, 19.3, 0.0, 12.0))
    private val sense = BeltSense()
    private var mode = Mode.IDLE
    private var target = 0.0
    private var realKph = 0.0
    private var metres = 0.0
    private var now = 1000L
    private var decel = 2.0
    private val events = ArrayList<Event>()
    private val cmds = ArrayList<Cmd>()
    private lateinit var r: BeltControl.Reading

    /** Runs the belt and the poll loop; [stuckKph] is a belt that turns whatever the board says. */
    private fun run(seconds: Int, active: Boolean, stuckKph: Double? = null, eachSecond: () -> Unit = {}) {
        repeat(seconds * 5) { i ->
            now += 200
            val want = stuckKph ?: if (mode == Mode.RUNNING) target else 0.0
            realKph = if (want > realKph) minOf(want, realKph + 0.3) else maxOf(want, realKph - decel * 0.2)
            metres += realKph / 3.6 * 0.2
            r = BeltControl.Reading(mode, sense.kph(mode, 0.0, target, now), 0.0, odometerM = Math.floor(metres))
            val out = b.tick(r, now, active)
            events += out.events
            cmds += out.cmds
            for (c in out.cmds) when (c) {
                is Cmd.SetMode -> mode = c.mode
                is Cmd.SetSpeed -> target = c.kph
                is Cmd.SetGrade -> {}
            }
            if (i % 5 == 4) eachSecond()
        }
    }

    @Test fun aRunCountsTimeAndTheBoardsDistance() {
        val s = Session(Profile.GUEST, Program.FreeRun, "t", 0, Session.Settings(warmupS = 10))
        var last = Math.floor(metres)
        b.start(6.0)
        run(130, true) {
            s.tick(1.0, r.actualKph, 0.0, 0, r.actualKph > 0.3 && r.mode == Mode.RUNNING, r.odometerM - last)
            last = r.odometerM
        }
        assertEquals(6.0, r.actualKph, 0.01)
        assertEquals(118.0, s.mainSeconds, 3.0)
        assertEquals(Math.floor(metres), s.totalDistanceM, 2.0)
        assertTrue(s.kcal > 0 && s.isWorthSaving())
        assertTrue(events.isEmpty())
    }

    @Test fun rollingOutAfterAStopIsNotARunaway() {
        for (d in listOf(0.8, 1.5, 4.0)) {
            decel = d
            b.start(12.0)
            run(60, true)
            b.pause()
            run(60, false)
            assertEquals(0.0, realKph, 0.0)
            assertEquals(0.0, r.actualKph, 0.0)
            assertTrue("$d", events.isEmpty())
        }
    }

    @Test fun aBeltThatMovesByItselfIsARunawayAtAnySpeed() {
        for (kph in listOf(1.0, 3.0, 12.0)) {
            run(30, false)
            events.clear(); cmds.clear()
            run(12, false, stuckKph = kph)
            assertEquals("$kph", listOf(Event.RUNAWAY), events)
            assertTrue(cmds.count { it == Cmd.SetMode(Mode.PAUSE) } >= 3)
            assertTrue(b.runawayActive)
            run(20, false)
            assertFalse("cleared once still", b.runawayActive)
        }
    }

    @Test fun aBeltThatKeepsGoingAfterAStopIsARunaway() {
        b.start(5.0)
        run(30, true)
        b.pause()
        run(25, false, stuckKph = 5.0)
        assertEquals(listOf(Event.RUNAWAY), events)
    }

    @Test fun aReportedSpeedWins() {
        val x = BeltSense()
        x.kph(Mode.RUNNING, 0.0, 8.0, 1000)
        assertEquals(5.5, x.kph(Mode.RUNNING, 5.5, 8.0, 1200), 0.0)
    }
}
