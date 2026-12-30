package app.pulse.run.core

import app.pulse.run.core.FitPro.Mode

/**
 * Decides what to write to the motor board, from what the app wants and what the board last reported. It holds
 * every safety rule in one place, so the rules can be tested without a treadmill:
 *
 *  - The belt only runs after an explicit [start]. Nothing here starts it on its own.
 *  - Speeds and inclines are clamped to the limits the board reports.
 *  - Speed rises at most [RAMP_KMH_PER_S]; it may drop at once.
 *  - Mode changes travel in a frame of their own, and Running is written before any speed.
 *  - Safety key out (mode 8) is latched: the belt is stopped and no speed is written until the key has been back for
 *    [DMK_CLEAR_MS] and the app starts again.
 *  - Runaway: a belt moving with no workout running is paused, again every second, and reported. The speed and the
 *    board's distance counter are both watched, because some boards never report a speed.
 *  - The console's STOP key stops the belt (the board pauses itself); START is reported for the app to act on. The key
 *    only shows while it is held, so a quick tap falls between two polls. A board that leaves Running by itself therefore
 *    counts as STOP too, and is never sent back to Running without a new [start].
 */
class BeltControl(limits: Limits = Limits.DEFAULT) {

    data class Limits(val minKph: Double, val maxKph: Double, val minGrade: Double, val maxGrade: Double) {
        fun kph(v: Double) = v.coerceIn(minKph, maxKph)
        fun grade(v: Double) = v.coerceIn(minGrade, maxGrade)

        companion object {
            /** Used until the board's own limits are read; deliberately narrow. */
            val DEFAULT = Limits(1.6, 16.0, 0.0, 10.0)

            /** Board limits, kept inside sane bounds in case a reading is garbled. */
            fun fromBoard(minKph: Double?, maxKph: Double?, minGrade: Double?, maxGrade: Double?): Limits {
                val lo = (minKph ?: DEFAULT.minKph).coerceIn(0.5, 5.0)
                val hi = (maxKph ?: DEFAULT.maxKph).coerceIn(lo + 1.0, 25.0)
                val glo = (minGrade ?: DEFAULT.minGrade).coerceIn(-6.0, 0.0)
                val ghi = (maxGrade ?: DEFAULT.maxGrade).coerceIn(0.0, 20.0)
                return Limits(lo, hi, glo, ghi)
            }
        }
    }

    data class Reading(val mode: Int, val actualKph: Double, val actualGrade: Double, val key: Int = FitPro.Key.NONE, val pulse: Int = 0,
        /** The board's distance counter in whole metres, or negative when there is none. */
        val odometerM: Double = -1.0)

    sealed class Cmd {
        data class SetMode(val mode: Int) : Cmd()
        data class SetSpeed(val kph: Double) : Cmd()
        data class SetGrade(val pct: Double) : Cmd()
    }

    enum class Event { KEY_STOP, KEY_START, SAFETY_KEY_OUT, SAFETY_KEY_BACK, RUNAWAY }

    /** What to send this cycle. A mode write is always alone; speed and grade may share a frame. */
    data class Output(val cmds: List<Cmd>, val events: List<Event>)

    var limits = limits; private set
    var wantRunning = false; private set
    var wantKph = 0.0; private set
    var wantGrade = 0.0; private set
    var safetyKeyOut = false; private set
    var runawayActive = false; private set
    var lastReading: Reading? = null; private set

    private var beltRan = false  // the board has reported Running since the last start
    private var sentKph = 0.0
    private var sentGrade = Double.NaN
    private var lastTickMs = 0L
    private var lastModeWriteMs = Long.MIN_VALUE / 2
    private var lastKey = FitPro.Key.NONE
    private var dmkClearSinceMs = -1L
    private var movingSinceMs = -1L
    private var lastRunawayWriteMs = Long.MIN_VALUE / 2
    private var prevKph = 0.0
    private var drivenMs = -1L
    private var odoAnchorM = -1.0
    private var odoLastM = -1.0
    private var odoAdvancedMs = 0L

    fun setLimits(l: Limits) {
        limits = l
        wantKph = if (wantKph > 0) l.kph(wantKph) else wantKph
        wantGrade = l.grade(wantGrade)
    }

    /** Starts (or resumes) the belt at [kph]. Refused while the safety key is out. */
    fun start(kph: Double): Boolean {
        if (safetyKeyOut) return false
        wantRunning = true
        beltRan = false
        wantKph = limits.kph(kph)
        sentKph = 0.0
        return true
    }

    /** Stops the belt (board Pause). The workout itself carries on in the app. */
    fun pause() { wantRunning = false }

    fun setSpeed(kph: Double) { if (!safetyKeyOut) wantKph = limits.kph(kph) }
    fun setGrade(pct: Double) { wantGrade = limits.grade(pct) }

    /** Run once per board reply. [sessionActive] is true while a workout is running and not paused. */
    fun tick(r: Reading, nowMs: Long, sessionActive: Boolean): Output {
        val cmds = ArrayList<Cmd>()
        val events = ArrayList<Event>()
        val dtS = if (lastTickMs == 0L) 0.0 else ((nowMs - lastTickMs) / 1000.0).coerceIn(0.0, 2.0)
        lastTickMs = nowMs
        lastReading = r

        // Console keys, on the press only.
        if (r.key != lastKey && r.key != FitPro.Key.NONE) {
            when (r.key) {
                FitPro.Key.STOP -> { wantRunning = false; events += Event.KEY_STOP }
                FitPro.Key.START -> events += Event.KEY_START
            }
        }
        lastKey = r.key
        if (wantRunning && r.mode == Mode.RUNNING) beltRan = true
        else if (wantRunning && beltRan && r.mode != Mode.UNKNOWN && r.mode != Mode.SAFETY_KEY_OUT) {
            wantRunning = false
            events += Event.KEY_STOP
        }

        // Safety key: latch on the first sighting, clear only after it has stayed back for a while.
        if (r.mode == Mode.SAFETY_KEY_OUT) {
            if (!safetyKeyOut) events += Event.SAFETY_KEY_OUT
            safetyKeyOut = true
            wantRunning = false
            dmkClearSinceMs = -1
        } else if (safetyKeyOut && r.mode != Mode.UNKNOWN) {
            if (dmkClearSinceMs < 0) dmkClearSinceMs = nowMs
            if (nowMs - dmkClearSinceMs >= DMK_CLEAR_MS) { safetyKeyOut = false; events += Event.SAFETY_KEY_BACK }
        }

        // Runaway: belt moving while nothing here asked for it. A belt that is still slowing down after a stop is not
        // a runaway, so the clock only runs while the speed holds or rises.
        val moving = r.actualKph > RUNAWAY_KMH
        val slowing = prevKph - r.actualKph > 0.05
        prevKph = r.actualKph
        val counting = odometerMoving(r.odometerM, nowMs, wantRunning || sessionActive)
        if (moving && slowing && !runawayActive && !counting) movingSinceMs = -1
        else if ((moving || counting) && !wantRunning && !sessionActive && r.mode != Mode.SAFETY_KEY_OUT) {
            if (movingSinceMs < 0) movingSinceMs = nowMs
            if (counting || nowMs - movingSinceMs >= RUNAWAY_MS) {
                if (!runawayActive) events += Event.RUNAWAY
                runawayActive = true
                if (nowMs - lastRunawayWriteMs >= 1000) {
                    lastRunawayWriteMs = nowMs
                    lastModeWriteMs = nowMs
                    return Output(listOf(Cmd.SetMode(Mode.PAUSE)), events)
                }
            }
        } else {
            movingSinceMs = -1
            if (!moving && !counting) runawayActive = false
        }

        // Mode first, alone.
        val modeCmd = when {
            wantRunning && r.mode != Mode.RUNNING -> when (r.mode) {
                Mode.RESULTS, Mode.SLEEP, Mode.LOCKED -> Mode.IDLE  // these refuse Running directly
                Mode.SAFETY_KEY_OUT -> null
                else -> Mode.RUNNING
            }
            !wantRunning && r.mode == Mode.RUNNING -> Mode.PAUSE
            else -> null
        }
        if (modeCmd != null) {
            if (nowMs - lastModeWriteMs >= MODE_RETRY_MS || modeCmd == Mode.PAUSE) {
                lastModeWriteMs = nowMs
                cmds += Cmd.SetMode(modeCmd)
            }
            return Output(cmds, events)
        }

        if (wantRunning && r.mode == Mode.RUNNING && !safetyKeyOut) {
            val target = limits.kph(wantKph)
            val base = if (sentKph <= 0.0) maxOf(r.actualKph, limits.minKph) else sentKph
            val next = if (target > base) minOf(target, base + RAMP_KMH_PER_S * maxOf(dtS, MIN_STEP_S)) else target
            if (Math.abs(next - sentKph) >= 0.01) {
                sentKph = round2(next)
                cmds += Cmd.SetSpeed(sentKph)
            }
        } else if (!wantRunning) {
            sentKph = 0.0
        }

        if (!safetyKeyOut) {
            val g = limits.grade(wantGrade)
            if (sentGrade.isNaN() || Math.abs(g - sentGrade) >= 0.05) {
                sentGrade = round2(g)
                cmds += Cmd.SetGrade(sentGrade)
            }
        }
        return Output(cmds, events)
    }

    /**
     * True while the distance counter goes up by itself: at least [ODO_METRES] since the belt had time to roll out after
     * a workout. It stays true until the counter has been still for [ODO_STILL_MS].
     */
    private fun odometerMoving(m: Double, nowMs: Long, driven: Boolean): Boolean {
        if (driven || drivenMs < 0) drivenMs = nowMs
        if (m != odoLastM) { odoLastM = m; odoAdvancedMs = nowMs }
        if (m < 0 || m < odoAnchorM || odoAnchorM < 0 || nowMs - drivenMs < ROLL_OUT_MS || nowMs - odoAdvancedMs >= ODO_STILL_MS) odoAnchorM = m
        return m - odoAnchorM >= ODO_METRES
    }

    /** Call when the board stops answering or is reopened, so everything is written again. */
    fun resync() { sentKph = 0.0; sentGrade = Double.NaN; lastModeWriteMs = Long.MIN_VALUE / 2 }

    private fun round2(v: Double) = Math.round(v * 100) / 100.0

    companion object {
        const val RAMP_KMH_PER_S = 0.5
        const val RUNAWAY_KMH = 0.3
        const val RUNAWAY_MS = 3000L
        const val DMK_CLEAR_MS = 3000L
        const val ROLL_OUT_MS = 15000L
        const val ODO_METRES = 2.0
        const val ODO_STILL_MS = 8000L
        const val MODE_RETRY_MS = 600L
        private const val MIN_STEP_S = 0.25
    }
}
