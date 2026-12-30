package app.pulse.run.core

/** What the program asks for at a moment of the main part. Pace is a suggestion only; incline is driven. */
data class Target(val inclinePct: Double, val suggestKmh: Double?, val label: String)

/** A stretch of a guided plan. [paceFactor] scales the runner's easy pace into a suggestion. */
data class Step(val seconds: Int, val inclinePct: Double, val paceFactor: Double, val label: String)

sealed class Program {
    abstract val kind: String
    abstract val name: String

    /** Guidance for the main part, or null when the runner drives everything. */
    abstract fun target(mainSeconds: Double, mainDistanceM: Double, easyKmh: Double): Target?

    /** True once the main part is complete and cool-down should start. */
    abstract fun isComplete(mainSeconds: Double, mainDistanceM: Double): Boolean

    /** 0..1 progress through the main part, or null when open-ended. */
    abstract fun progress(mainSeconds: Double, mainDistanceM: Double): Double?

    /** How far the main part goes: metres for a route, seconds for a plan, or null when open-ended. */
    open val length: Double? = null
    val byDistance get() = this is RouteRun

    /** The incline at [pos] along the main part, in the unit of [length]; level before the start and after the end. */
    fun inclineAt(pos: Double): Double =
        if (pos < 0 || pos >= (length ?: 0.0)) 0.0 else target(pos, pos, 1.0)?.inclinePct ?: 0.0

    /** The steepest it gets, so a chart can keep one scale. */
    val maxIncline: Double by lazy { length?.let { l -> (0 until 500).maxOf { inclineAt(l * it / 500) } } ?: 0.0 }

    object FreeRun : Program() {
        override val kind = "free"
        override val name = "Free run"
        override fun target(mainSeconds: Double, mainDistanceM: Double, easyKmh: Double): Target? = null
        override fun isComplete(mainSeconds: Double, mainDistanceM: Double) = false
        override fun progress(mainSeconds: Double, mainDistanceM: Double): Double? = null
    }

    class Plan(override val name: String, val steps: List<Step>) : Program() {
        override val kind = "plan"
        val totalSeconds = steps.sumOf { it.seconds }
        override val length = totalSeconds.toDouble()

        fun stepAt(t: Double): Pair<Int, Step>? {
            var acc = 0
            steps.forEachIndexed { i, s -> acc += s.seconds; if (t < acc) return i to s }
            return null
        }

        /**
         * The part at [t] in words: its name, the time left in it and what comes next. [driven] turns a step's incline
         * into what the treadmill will do. Null once the plan is over.
         */
        fun cue(t: Double, driven: (Double) -> Double = { it }): String? {
            val (i, s) = stepAt(t) ?: return null
            // Steps alike in name and incline are one part to the runner
            var last = i
            while (last + 1 < steps.size && steps[last + 1].label == s.label && steps[last + 1].inclinePct == s.inclinePct) last++
            val left = Math.ceil(steps.take(last + 1).sumOf { it.seconds } - t).toInt()
            val next = steps.getOrNull(last + 1)?.let { n ->
                val g = driven(n.inclinePct)
                "  ·  next: ${n.label}" + if (g != driven(s.inclinePct)) " %.1f%%".format(g) else ""
            } ?: ""
            return "${s.label}  ·  ${formatClock(left)} left$next"
        }

        override fun target(mainSeconds: Double, mainDistanceM: Double, easyKmh: Double): Target? {
            val (_, s) = stepAt(mainSeconds) ?: return null
            return Target(s.inclinePct, easyKmh * s.paceFactor, s.label)
        }

        override fun isComplete(mainSeconds: Double, mainDistanceM: Double) = mainSeconds >= totalSeconds
        override fun progress(mainSeconds: Double, mainDistanceM: Double) = (mainSeconds / totalSeconds).coerceIn(0.0, 1.0)
    }

    class RouteRun(val route: Route) : Program() {
        override val kind = "route"
        override val name = route.name
        override val length = route.lengthM
        override fun target(mainSeconds: Double, mainDistanceM: Double, easyKmh: Double) =
            Target(route.gradeAt(mainDistanceM), null, "%.1f km to go".format((route.lengthM - mainDistanceM).coerceAtLeast(0.0) / 1000))
        override fun isComplete(mainSeconds: Double, mainDistanceM: Double) = mainDistanceM >= route.lengthM
        override fun progress(mainSeconds: Double, mainDistanceM: Double) = (mainDistanceM / route.lengthM).coerceIn(0.0, 1.0)
    }
}

/**
 * The built-in plans, named to match Pulse Ride. Each is built for a length in minutes and a level from 1 to 5, which
 * sets how steep the hills are. Inclines stay within 0..12 % here and are clamped again to the board's own limits.
 */
object Plans {
    val names = listOf("Hills", "Rolling hills", "Intervals", "Pyramid", "Long climb")

    fun build(name: String, minutes: Int, level: Int): Program.Plan {
        val total = minutes.coerceIn(10, 120) * 60
        val lv = level.coerceIn(1, 5)
        val steps = when (name) {
            "Hills" -> hills(total, lv)
            "Rolling hills" -> rolling(total, lv)
            "Intervals" -> intervals(total, lv)
            "Pyramid" -> pyramid(total, lv)
            "Long climb" -> longClimb(total, lv)
            else -> throw IllegalArgumentException("unknown plan $name")
        }
        return Program.Plan(name, fit(steps, total))
    }

    private fun peak(level: Int) = 2.0 + 2.0 * level  // 4 % at level 1 up to 12 % at level 5

    private fun hills(total: Int, lv: Int): List<Step> {
        val out = ArrayList<Step>()
        while (out.sumOf { it.seconds } < total) {
            out += Step(120, 1.0, 1.0, "Flat")
            out += Step(120, peak(lv), 0.85, "Hill")
        }
        return out
    }

    /**
     * Stride's Rolling hills: uneven ground, no two hills the same. Its two descents are level here. Over 30
     * minutes it goes round again, so a long run gets more hills, not longer ones.
     */
    private fun rolling(total: Int, lv: Int): List<Step> {
        class Part(val share: Int, val height: Double, val pace: Double, val label: String)  // height: 1 is the peak
        val lap = listOf(
            Part(9, 0.42, 1.0, "First rise"),
            Part(7, 0.0, 1.05, "Level ground"),
            Part(12, 0.68, 0.95, "The long one"),
            Part(6, 0.1, 1.05, "Short recovery"),
            Part(5, 1.0, 0.85, "The wall"),
            Part(9, 0.2, 1.05, "Over the top"),
            Part(8, 0.58, 0.95, "One more"),
            Part(7, 0.0, 1.05, "Breather"),
            Part(12, 0.32, 1.0, "The last drag"),
        )
        val laps = (total + 1799) / 1800
        val shares = laps * lap.sumOf { it.share }
        var done = 0
        return (0 until laps).flatMap { lap }.map { p ->
            val from = total * done / shares
            done += p.share
            Step(total * done / shares - from, round1(peak(lv) * p.height), p.pace, p.label)
        }
    }

    private fun intervals(total: Int, lv: Int): List<Step> {
        val out = ArrayList<Step>()
        val fast = 1.25 + 0.05 * lv
        while (out.sumOf { it.seconds } < total) {
            out += Step(120, 1.0, 1.0, "Easy")
            out += Step(60, 1.0, fast, "Fast")
        }
        return out
    }

    private fun pyramid(total: Int, lv: Int): List<Step> {
        val levels = 9
        val up = (0 until levels).map { 1.0 + (peak(lv) - 1.0) * it / (levels - 1) }
        val inclines = up + up.dropLast(1).reversed()
        val each = total / inclines.size
        return inclines.mapIndexed { i, g -> Step(each, round1(g), if (i < levels) 0.95 else 1.0, if (i < levels - 1) "Up" else if (i == levels - 1) "Top" else "Down") }
    }

    private fun longClimb(total: Int, lv: Int): List<Step> {
        val stepS = 60
        val n = total / stepS
        val climbFor = (n * 0.75).toInt().coerceAtLeast(1)
        return (0 until n).map { i ->
            if (i < climbFor) Step(stepS, round1(0.5 + (peak(lv) - 0.5) * i / climbFor), 0.9, "Climb")
            else Step(stepS, peak(lv), 0.85, "Hold")
        }
    }

    /** Trims or stretches the last step so the plan is exactly [total] seconds. */
    private fun fit(steps: List<Step>, total: Int): List<Step> {
        val out = ArrayList<Step>()
        var acc = 0
        for (s in steps) {
            if (acc >= total) break
            val take = minOf(s.seconds, total - acc)
            out += s.copy(seconds = take)
            acc += take
        }
        if (acc < total && out.isNotEmpty()) out[out.size - 1] = out.last().copy(seconds = out.last().seconds + total - acc)
        return out
    }

    private fun round1(v: Double) = Math.round(v * 10) / 10.0
}
