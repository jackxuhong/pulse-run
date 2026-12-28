package app.pulse.run.core

/**
 * One workout from START to the end of cool-down. It is fed one reading per second and keeps:
 *  - the phase (warm-up, main, cool-down), moving on by time or when the program completes,
 *  - stats for the main part only, since warm-up and cool-down are not counted,
 *  - a per-second sample of every phase, for the hub.
 */
class Session(
    val profile: Profile,
    val program: Program,
    val device: String,
    val startedAtMs: Long,
    val settings: Settings = Settings(),
) {
    data class Settings(
        val warmupS: Int = 180,
        val cooldownS: Int = 180,
        val warmupKmh: Double = 3.0,
        val cooldownFloorKmh: Double = 2.5,
        val easyKmh: Double = 6.0,
    )

    enum class Phase(val code: String) { WARMUP("warmup"), MAIN("main"), COOLDOWN("cooldown"), FINISHED("finished") }

    var phase = if (settings.warmupS > 0) Phase.WARMUP else Phase.MAIN; private set
    var endedEarly = false; private set

    var phaseSeconds = 0.0; private set
    var activeSeconds = 0.0; private set      // all phases, not paused
    var totalDistanceM = 0.0; private set     // all phases

    // Main-part stats.
    var mainSeconds = 0.0; private set
    var movingSeconds = 0.0; private set
    var distanceM = 0.0; private set
    var kcal = 0.0; private set
    var climbM = 0.0; private set
    var maxKmh = 0.0; private set
    var maxGrade = Double.NEGATIVE_INFINITY; private set
    private var speedTimeSum = 0.0
    private var gradeTimeSum = 0.0
    private var hrSum = 0.0
    private var hrSeconds = 0.0
    var maxHr = 0; private set
    val zoneSeconds = DoubleArray(6)
    private var cooldownStartKmh = 0.0

    val samples = ArrayList<DoubleArray>()  // t, phase index, kmh, grade, hr, distance
    private var lastSampleT = -1.0

    val avgHr get() = if (hrSeconds > 0) (hrSum / hrSeconds).toInt() else 0
    val avgKmh get() = if (movingSeconds > 0) speedTimeSum / movingSeconds else 0.0
    val avgGrade get() = if (movingSeconds > 0) gradeTimeSum / movingSeconds else 0.0
    val isFinished get() = phase == Phase.FINISHED

    /** Guidance for the main part (null in free run, warm-up and cool-down). */
    fun target(): Target? = if (phase == Phase.MAIN) program.target(mainSeconds, distanceM, settings.easyKmh) else null

    /**
     * The program's incline [ahead] of now, in seconds for a plan and metres for a route, with what is left of the
     * warm-up in front of it, and the runner's own [offset] on top. Null when nothing is planned (a free run).
     */
    fun inclineAhead(ahead: Double, offset: Double = 0.0): Double? {
        val length = program.length ?: return null
        val left = settings.warmupS - phaseSeconds
        val pos = ahead + when (phase) {
            Phase.WARMUP -> if (program.byDistance) -left * settings.warmupKmh / 3.6 else -left
            Phase.MAIN -> if (program.byDistance) distanceM else mainSeconds
            else -> return 0.0
        }
        return if (pos < 0 || pos >= length) 0.0 else program.inclineAt(pos) + offset
    }

    fun progress(): Double? = program.progress(mainSeconds, distanceM)

    /**
     * The speed the app should hold during warm-up and cool-down. In cool-down it only ever lowers: it falls from the
     * speed at the start of cool-down to the floor, and never goes above what the runner is doing now.
     */
    fun autoSpeed(currentKmh: Double): Double? = when (phase) {
        Phase.WARMUP -> settings.warmupKmh
        Phase.COOLDOWN -> {
            val f = if (settings.cooldownS > 0) (phaseSeconds / settings.cooldownS).coerceIn(0.0, 1.0) else 1.0
            val planned = cooldownStartKmh + (settings.cooldownFloorKmh - cooldownStartKmh) * f
            minOf(currentKmh, maxOf(planned, minOf(settings.cooldownFloorKmh, cooldownStartKmh)))
        }
        else -> null
    }

    /**
     * Feeds [dtS] seconds of belt at [kmh] and [grade] %. [running] is false while paused. [metres] is what the board's
     * distance counter says was covered, if it has one. Returns true on a phase change.
     */
    fun tick(dtS: Double, kmh: Double, grade: Double, hr: Int, running: Boolean, metres: Double? = null): Boolean {
        if (phase == Phase.FINISHED || dtS <= 0 || !running) return false
        val dt = dtS.coerceAtMost(2.0)
        val speed = kmh.coerceAtLeast(0.0)
        val d = metres ?: (speed / 3.6 * dt)
        activeSeconds += dt
        phaseSeconds += dt
        totalDistanceM += d

        if (phase == Phase.MAIN) {
            mainSeconds += dt
            distanceM += d
            climbM += Effort.climbM(d, grade)
            kcal += Effort.kcalPerMinute(speed, grade, profile.effectiveWeightKg()) * dt / 60.0
            if (speed > 0.3) {
                movingSeconds += dt
                speedTimeSum += speed * dt
                gradeTimeSum += grade * dt
                maxKmh = maxOf(maxKmh, speed)
                maxGrade = maxOf(maxGrade, grade)
            }
            if (hr in 30..240) {
                hrSum += hr * dt; hrSeconds += dt
                maxHr = maxOf(maxHr, hr)
                zoneSeconds[Effort.zone(hr, profile.effectiveMaxHr())] += dt
            }
        }

        if (activeSeconds - lastSampleT >= 1.0 || lastSampleT < 0) {
            lastSampleT = Math.floor(activeSeconds)
            samples += doubleArrayOf(Math.floor(activeSeconds), phase.ordinal.toDouble(), round(speed, 2), round(grade, 1),
                if (hr in 30..240) hr.toDouble() else 0.0, Math.round(totalDistanceM).toDouble())
        }

        return advance(speed)
    }

    private fun advance(speed: Double): Boolean = when (phase) {
        Phase.WARMUP -> if (phaseSeconds >= settings.warmupS) { enter(Phase.MAIN, speed); true } else false
        Phase.MAIN -> if (program.isComplete(mainSeconds, distanceM)) { startCooldown(speed); true } else false
        Phase.COOLDOWN -> if (phaseSeconds >= settings.cooldownS) { enter(Phase.FINISHED, speed); true } else false
        Phase.FINISHED -> false
    }

    private fun enter(p: Phase, speed: Double) {
        phase = p
        phaseSeconds = 0.0
        if (p == Phase.COOLDOWN) cooldownStartKmh = speed
    }

    fun skipWarmup() { if (phase == Phase.WARMUP) enter(Phase.MAIN, 0.0) }

    /** Moves to cool-down now. A program stopped before it completed is recorded as ended early. */
    fun startCooldown(currentKmh: Double) {
        if (phase == Phase.FINISHED || phase == Phase.COOLDOWN) return
        if (phase == Phase.MAIN && !program.isComplete(mainSeconds, distanceM) && program !is Program.FreeRun) endedEarly = true
        if (settings.cooldownS <= 0) enter(Phase.FINISHED, currentKmh) else enter(Phase.COOLDOWN, currentKmh)
    }

    /** Ends the workout at once, skipping any cool-down left. */
    fun end() {
        if (phase == Phase.MAIN && !program.isComplete(mainSeconds, distanceM) && program !is Program.FreeRun) endedEarly = true
        if (phase == Phase.WARMUP) endedEarly = true
        enter(Phase.FINISHED, 0.0)
    }

    /** Worth keeping: at least a minute of the main part, or some distance. */
    fun isWorthSaving() = mainSeconds >= 60 || distanceM >= 200

    private fun round(v: Double, places: Int): Double { val f = Math.pow(10.0, places.toDouble()); return Math.round(v * f) / f }
}
