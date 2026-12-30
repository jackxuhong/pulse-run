package app.pulse.run.ui

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import app.pulse.run.Engine.State
import app.pulse.run.core.Effort
import app.pulse.run.core.Program
import app.pulse.run.core.Session
import app.pulse.run.core.Units
import app.pulse.run.core.formatClock
import app.pulse.run.ui.Kit.Align

/** The run itself: tiles, speed and incline controls, a chart, and the stop and safety prompts. */
class WorkoutScreen(v: PulseView) : Screen(v) {

    override fun draw(c: Canvas) {
        val s = e.session ?: return
        val u = k.u
        val pad = 2.5f * u
        val units = e.prefs.units
        val r = e.reading
        val kmh = r?.actualKph ?: 0.0
        val grade = r?.actualGrade ?: 0.0

        // Top bar: phase, program, person, clock
        val barH = 11f * u
        val phase = when {
            e.state == State.READY -> "READY"
            s.phase == Session.Phase.WARMUP -> "WARM-UP"
            s.phase == Session.Phase.COOLDOWN -> "COOL-DOWN"
            e.state == State.PAUSED -> "PAUSED"
            else -> "RUNNING"
        }
        val pw = k.measure(phase, 3.4f * u, Theme.bold) + 5f * u
        val pill = RectF(pad, pad + 1f * u, pad + pw, pad + barH - 2f * u)
        k.rect(c, pill, if (phase == "RUNNING") Theme.ACC else Theme.PANEL_HI, pill.height() / 2)
        k.label(c, phase, pill.centerX(), pill.centerY(), 3.4f * u, if (phase == "RUNNING") Theme.ACC_INK else Theme.FG, Theme.bold, Align.CENTER)
        val clock = when (s.phase) {
            Session.Phase.WARMUP -> formatClock((s.settings.warmupS - s.phaseSeconds).toInt())
            Session.Phase.COOLDOWN -> formatClock((s.settings.cooldownS - s.phaseSeconds).toInt())
            else -> formatClock(s.mainSeconds.toInt())
        }
        k.label(c, clock, k.w - pad, pill.centerY(), 8f * u, Theme.FG, Theme.numbers, Align.RIGHT)
        val badgeRight = k.w - pad - k.measure(clock, 8f * u, Theme.numbers) - 3f * u
        val titleRight = if (e.usingSimulator) SimulatorScreen.badge(v, c, badgeRight, pill.centerY(), 3.2f * u) - 2f * u else badgeRight
        k.label(c, "${s.program.name}  ·  ${s.profile.name}", pill.right + 2.5f * u, pill.centerY(), 4f * u, Theme.FG, Theme.medium,
            maxW = minOf(k.w * 0.5f, titleRight - pill.right - 2.5f * u).coerceAtLeast(10f * u))

        // Progress through a plan or route
        var top = pad + barH
        s.progress()?.let { p ->
            val bar = RectF(pad, top - 1f * u, k.w - pad, top + 0.2f * u)
            k.rect(c, bar, Theme.LINE, 0.6f * u)
            k.rect(c, RectF(bar.left, bar.top, bar.left + bar.width() * p.toFloat(), bar.bottom), Theme.ACC, 0.6f * u)
            top += 1.5f * u
        }

        val bottomH = 14f * u
        val bottom = k.h - pad - bottomH
        val colW = if (k.wide) 19f * u else 0f
        val midL = pad + (if (k.wide) colW + 2f * u else 0f)
        val midR = k.w - pad - (if (k.wide) colW + 2f * u else 0f)

        // Speed and incline controls: side columns on a wide screen, a row above the buttons otherwise
        val ctrlBottom: Float
        if (k.wide) {
            control(c, RectF(pad, top, pad + colW, bottom - 2f * u), "SPEED ${units.speedLabel()}", "%.1f".format(units.speed(if (kmh > 0.05) kmh else e.belt.wantKph)),
                targetSpeedText(units), { e.nudgeSpeed(step(units)) }, { e.nudgeSpeed(-step(units)) })
            control(c, RectF(k.w - pad - colW, top, k.w - pad, bottom - 2f * u), "INCLINE %", "%.1f".format(grade),
                s.target()?.let { "Plan %.1f%s".format(it.inclinePct + e.inclineOffset, if (e.inclineOffset != 0.0) " (%+.1f)".format(e.inclineOffset) else "") } ?: "",
                { e.nudgeIncline(0.5) }, { e.nudgeIncline(-0.5) })
            ctrlBottom = bottom - 2f * u
        } else {
            val rowH = 16f * u
            val half = (k.w - 2 * pad - 2f * u) / 2
            control(c, RectF(pad, bottom - 2f * u - rowH, pad + half, bottom - 2f * u), "SPEED ${units.speedLabel()}", "%.1f".format(units.speed(kmh)),
                "", { e.nudgeSpeed(step(units)) }, { e.nudgeSpeed(-step(units)) }, horizontal = true)
            control(c, RectF(k.w - pad - half, bottom - 2f * u - rowH, k.w - pad, bottom - 2f * u), "INCLINE %", "%.1f".format(grade),
                "", { e.nudgeIncline(0.5) }, { e.nudgeIncline(-0.5) }, horizontal = true)
            ctrlBottom = bottom - 4f * u - rowH
        }

        // The part of the plan we are in, and what comes next
        val cue = if (s.phase == Session.Phase.MAIN) (s.program as? Program.Plan)?.cue(s.mainSeconds) { e.belt.limits.grade(it + e.inclineOffset) } else null
        if (cue != null) {
            k.label(c, cue, (midL + midR) / 2, top + 2.5f * u, 4.4f * u, Theme.FG, Theme.medium, Align.CENTER, midR - midL)
            top += 6f * u
        }

        // Tiles
        val hr = e.heartRate
        val zone = Effort.zone(hr, s.profile.effectiveMaxHr())
        val tiles = listOf(
            Tile("DISTANCE", "%.2f".format(units.distance(s.distanceM)), units.distanceLabel()),
            Tile("PACE", units.pace(kmh), units.paceLabel()),
            Tile("HEART RATE", if (hr > 0) "$hr" else "--", if (hr > 0) "zone $zone" else "bpm", if (hr > 0) Theme.ZONES[zone] else Theme.LINE),
            Tile("CALORIES", "${Math.round(s.kcal)}", "kcal"),
            Tile("CLIMB", "%.0f".format(if (units == Units.METRIC) s.climbM else s.climbM * 3.28084), if (units == Units.METRIC) "m" else "ft"),
            Tile("AVG SPEED", "%.1f".format(units.speed(s.avgKmh)), units.speedLabel()),
        )
        val cols = if (midR - midL > 70f * u) 3 else 2
        val rows = (tiles.size + cols - 1) / cols
        val gap = 1.6f * u
        val chartMin = 16f * u
        val tilesH = minOf(rows * 17f * u + (rows - 1) * gap, ctrlBottom - top - chartMin - gap)
        val th = (tilesH - (rows - 1) * gap) / rows
        val tw = (midR - midL - (cols - 1) * gap) / cols
        tiles.forEachIndexed { i, t ->
            val x = midL + (i % cols) * (tw + gap)
            val y = top + (i / cols) * (th + gap)
            tile(c, RectF(x, y, x + tw, y + th), t)
        }

        // Chart of speed, incline and heart rate so far
        chart(c, RectF(midL, top + tilesH + gap, midR, ctrlBottom), s)

        // Buttons
        buttons(c, RectF(pad, bottom, k.w - pad, k.h - pad), s)

        // Prompts on top
        if (!e.boardConnected) banner(c, e.boardDetail, Theme.ACC)
        if (e.state == State.STOP_ASK) stopAsk(c)
        if (e.safetyAlert) alert(c, "Safety key is out", "The belt is stopped. Put the key back, then press Resume.")
        if (e.runawayAlert) alert(c, "Belt moving with no workout", "Pulse Run told the treadmill to stop. Step off and check the console.")
        // Keep the simulator's controls in reach over the prompts, so a pulled safety key can be put back.
        if (e.usingSimulator && e.state == State.STOP_ASK) SimulatorScreen.badge(v, c, badgeRight, pill.centerY(), 3.2f * u)
    }

    private fun step(units: Units) = if (units == Units.METRIC) 0.1 else 0.1609344

    private fun targetSpeedText(units: Units): String {
        val s = e.session ?: return ""
        val t = s.target()?.suggestKmh ?: return if (s.phase == Session.Phase.MAIN) "" else "Set %.1f".format(units.speed(e.belt.wantKph))
        return "Try %.1f".format(units.speed(t))
    }

    private data class Tile(val label: String, val value: String, val unit: String, val accent: Int = Theme.LINE)

    private fun tile(c: Canvas, r: RectF, t: Tile) {
        val u = k.u
        k.rect(c, r, Theme.PANEL)
        if (t.accent != Theme.LINE) k.rect(c, RectF(r.left, r.top, r.left + 1f * u, r.bottom), t.accent, 0.5f * u)
        val valueSize = minOf(r.height() * 0.48f, r.width() * 0.3f)
        k.label(c, t.label, r.left + 2.5f * u, r.top + r.height() * 0.2f, 2.8f * u, Theme.MUTE, Theme.medium, maxW = r.width() - 4f * u)
        k.label(c, t.value, r.left + 2.5f * u, r.top + r.height() * 0.6f, valueSize, Theme.FG, Theme.numbers, maxW = r.width() * 0.66f)
        k.label(c, t.unit, r.right - 2f * u, r.top + r.height() * 0.82f, 2.8f * u, Theme.MUTE, align = Align.RIGHT)
    }

    private fun control(c: Canvas, r: RectF, label: String, value: String, note: String, plus: () -> Unit, minus: () -> Unit, horizontal: Boolean = false) {
        val u = k.u
        k.rect(c, r, Theme.PANEL)
        if (!horizontal) {
            val bh = minOf(r.width(), r.height() * 0.3f)
            k.plusMinus(c, RectF(r.left + 1.2f * u, r.top + 1.2f * u, r.right - 1.2f * u, r.top + bh), true, plus)
            k.plusMinus(c, RectF(r.left + 1.2f * u, r.bottom - bh, r.right - 1.2f * u, r.bottom - 1.2f * u), false, minus)
            val cy = (r.top + bh + r.bottom - bh) / 2
            k.label(c, label, r.centerX(), cy - 7.5f * u, 2.6f * u, Theme.MUTE, Theme.medium, Align.CENTER, r.width() - 2f * u)
            k.label(c, value, r.centerX(), cy, minOf(11f * u, r.width() * 0.42f), Theme.FG, Theme.numbers, Align.CENTER, r.width() - 2f * u)
            if (note.isNotEmpty()) k.label(c, note, r.centerX(), cy + 7.5f * u, 2.8f * u, Theme.ACC, Theme.medium, Align.CENTER, r.width() - 2f * u)
        } else {
            val bw = r.height() - 2.4f * u
            k.plusMinus(c, RectF(r.left + 1.2f * u, r.top + 1.2f * u, r.left + 1.2f * u + bw, r.bottom - 1.2f * u), false, minus)
            k.plusMinus(c, RectF(r.right - 1.2f * u - bw, r.top + 1.2f * u, r.right - 1.2f * u, r.bottom - 1.2f * u), true, plus)
            k.label(c, label, r.centerX(), r.top + r.height() * 0.25f, 2.6f * u, Theme.MUTE, Theme.medium, Align.CENTER)
            k.label(c, value, r.centerX(), r.top + r.height() * 0.62f, r.height() * 0.45f, Theme.FG, Theme.numbers, Align.CENTER)
        }
    }

    private fun chart(c: Canvas, r: RectF, s: Session) {
        val u = k.u
        if (r.height() < 8f * u) return
        k.rect(c, r, Theme.PANEL)
        val inner = RectF(r.left + 2f * u, r.top + 2f * u, r.right - 2f * u, r.bottom - 2f * u)
        if (s.inclineAhead(0.0) != null) { planChart(c, inner, s); return }
        val rows = s.samples
        if (rows.size < 2) {
            k.label(c, if (e.state == State.READY) "Press Start, or START on the console" else "The chart fills in as you go",
                r.centerX(), r.centerY(), 3.4f * u, Theme.MUTE, align = Align.CENTER, maxW = r.width() - 4f * u)
            return
        }
        val span = maxOf(rows.last()[0], 300.0)
        val maxKmh = maxOf(8.0, rows.maxOf { it[2] } * 1.15)
        val maxG = maxOf(6.0, rows.maxOf { it[3] } + 1)
        fun x(t: Double) = (inner.left + inner.width() * (t / span)).toFloat()
        // incline as a filled area
        val area = Path()
        area.moveTo(x(rows.first()[0]), inner.bottom)
        for (row in rows) area.lineTo(x(row[0]), (inner.bottom - inner.height() * (row[3].coerceAtLeast(0.0) / maxG)).toFloat())
        area.lineTo(x(rows.last()[0]), inner.bottom)
        area.close()
        k.fillPath(c, area, 0x334FA3FF)
        // heart rate
        val hrRows = rows.filter { it[4] > 0 }
        if (hrRows.size > 1) {
            val p = Path()
            hrRows.forEachIndexed { i, row -> val y = (inner.bottom - inner.height() * ((row[4] - 50) / 150.0).coerceIn(0.0, 1.0)).toFloat(); if (i == 0) p.moveTo(x(row[0]), y) else p.lineTo(x(row[0]), y) }
            k.path(c, p, 0xAAFF6159.toInt(), 0.35f * u)
        }
        // speed
        val sp = Path()
        rows.forEachIndexed { i, row -> val y = (inner.bottom - inner.height() * (row[2] / maxKmh)).toFloat(); if (i == 0) sp.moveTo(x(row[0]), y) else sp.lineTo(x(row[0]), y) }
        k.path(c, sp, Theme.ACC, 0.5f * u)
        // phase marks
        var last = -1.0
        for (row in rows) {
            if (row[1] != last && last >= 0) k.line(c, x(row[0]), inner.top, x(row[0]), inner.bottom, Theme.LINE, 0.25f * u)
            last = row[1]
        }
        k.label(c, "speed", inner.left, inner.top + 1.5f * u, 2.6f * u, Theme.ACC)
        k.label(c, "incline", inner.left + 10f * u, inner.top + 1.5f * u, 2.6f * u, Theme.BLUE)
        if (hrRows.size > 1) k.label(c, "heart rate", inner.left + 21f * u, inner.top + 1.5f * u, 2.6f * u, Theme.BAD)
    }

    /**
     * The chart of a plan or route: a marker for now a third of the way in, what was done on its left and the incline
     * to come on its right. Plans move by time and routes by distance, so the hills keep their shape at any speed.
     */
    private fun planChart(c: Canvas, r: RectF, s: Session) {
        val u = k.u
        val h = r.height() - 4f * u  // the labels go above
        val byDistance = s.program.byDistance
        val ahead = if (byDistance) 1000.0 else 600.0
        val now = r.left + r.width() / 3
        fun x(d: Double) = (now + (r.right - now) * (d / ahead)).toFloat()
        val rows = s.samples.map { (if (byDistance) it[5] - s.totalDistanceM else it[0] - s.activeSeconds) to it }.filter { it.first in -ahead / 2..0.0 }
        val maxKmh = maxOf(8.0, s.maxKmh * 1.15)
        val maxG = maxOf(6.0, s.program.maxIncline + maxOf(0.0, e.inclineOffset) + 1)
        fun yG(g: Double) = (r.bottom - h * (g / maxG).coerceIn(0.0, 1.0)).toFloat()

        // Still to come: the plan as the treadmill will follow it, with the runner's own change on top
        val n = 200
        val line = Path()
        for (i in 0..n) {
            val d = ahead * i / n
            val y = yG(e.belt.limits.grade(s.inclineAhead(d, e.inclineOffset) ?: 0.0))
            if (i == 0) line.moveTo(x(d), y) else line.lineTo(x(d), y)
        }
        val area = Path(line)
        area.lineTo(r.right, r.bottom); area.lineTo(now, r.bottom); area.close()
        k.fillPath(c, area, 0x334FA3FF)
        k.path(c, line, Theme.BLUE, 0.4f * u)

        // Done
        if (rows.size > 1) {
            val done = Path()
            done.moveTo(x(rows.first().first), r.bottom)
            for ((d, row) in rows) done.lineTo(x(d), yG(row[3]))
            done.lineTo(x(rows.last().first), r.bottom)
            done.close()
            k.fillPath(c, done, 0x804FA3FF.toInt())
            val hr = rows.filter { it.second[4] > 0 }
            if (hr.size > 1) k.path(c, trace(hr.map { (d, row) -> x(d) to (r.bottom - h * ((row[4] - 50) / 150.0).coerceIn(0.0, 1.0)).toFloat() }), 0xAAFF6159.toInt(), 0.35f * u)
            k.path(c, trace(rows.map { (d, row) -> x(d) to (r.bottom - h * (row[2] / maxKmh).coerceIn(0.0, 1.0)).toFloat() }), Theme.ACC, 0.5f * u)
        }

        k.line(c, now, r.top, now, r.bottom, Theme.FG, 0.4f * u)
        k.label(c, "now", now + 1f * u, r.top + 1.5f * u, 2.6f * u, Theme.FG)
        k.label(c, "speed", r.left, r.top + 1.5f * u, 2.6f * u, Theme.ACC)
        if (rows.any { it.second[4] > 0 }) k.label(c, "heart rate", r.left + 10f * u, r.top + 1.5f * u, 2.6f * u, Theme.BAD)
        val units = e.prefs.units
        val far = if (byDistance) "%.1f %s".format(units.distance(ahead), units.distanceLabel()) else "${(ahead / 60).toInt()} min"
        k.label(c, "incline, next $far", r.right, r.top + 1.5f * u, 2.6f * u, Theme.BLUE, align = Align.RIGHT)
    }

    private fun trace(points: List<Pair<Float, Float>>) = Path().apply {
        points.forEachIndexed { i, (px, py) -> if (i == 0) moveTo(px, py) else lineTo(px, py) }
    }

    private fun buttons(c: Canvas, r: RectF, s: Session) {
        val u = k.u
        val gap = 2f * u
        val items = ArrayList<Triple<String, Int, () -> Unit>>()  // 0 normal, 1 primary, 2 danger
        when (e.state) {
            State.READY -> { items += Triple("Back", 0) { e.cancelReady() }; items += Triple("Start", 1) { e.start() } }
            State.RUNNING -> {
                if (s.phase == Session.Phase.WARMUP) items += Triple("Skip warm-up", 0) { e.skipWarmup() }
                if (s.phase == Session.Phase.MAIN) items += Triple("Cool down", 0) { e.coolDown() }
                items += Triple("Pause", 0) { e.pause() }
                items += Triple("Stop", 2) { e.requestStop() }
            }
            State.PAUSED -> {
                items += Triple("End", 2) { e.end() }
                if (s.phase != Session.Phase.COOLDOWN) items += Triple("Cool down", 0) { e.coolDown() }
                items += Triple("Resume", 1) { e.resume() }
            }
            else -> {}
        }
        if (items.isEmpty()) return
        val bw = (r.width() - (items.size - 1) * gap) / items.size
        items.forEachIndexed { i, (label, kind, act) ->
            val b = RectF(r.left + i * (bw + gap), r.top, r.left + i * (bw + gap) + bw, r.bottom)
            k.button(c, b, label, primary = kind == 1, danger = kind == 2, enabled = !(e.safetyAlert && label == "Resume"), size = 5f * u, action = act)
        }
    }

    private fun banner(c: Canvas, text: String, color: Int) {
        val u = k.u
        val r = RectF(k.w * 0.25f, k.h * 0.02f, k.w * 0.75f, k.h * 0.02f + 8f * u)
        k.rect(c, r, 0xEE172127.toInt())
        k.outline(c, r, color)
        k.label(c, text, r.centerX(), r.centerY(), 3.4f * u, color, Theme.medium, Align.CENTER, r.width() - 4f * u)
    }

    private fun dim(c: Canvas) { k.rect(c, RectF(0f, 0f, k.w, k.h), 0xC00E1417.toInt(), 0f); k.hit(RectF(0f, 0f, k.w, k.h)) {} }

    private fun stopAsk(c: Canvas) {
        val u = k.u
        dim(c)
        val r = RectF(k.w * 0.15f, k.h * 0.2f, k.w * 0.85f, k.h * 0.8f)
        k.rect(c, r, Theme.PANEL)
        k.label(c, "Stop the run?", r.centerX(), r.top + r.height() * 0.17f, 6f * u, Theme.FG, Theme.bold, Align.CENTER)
        val note = if (e.stopAskLeft > 0) "Slowed down for now. The belt stops in ${e.stopAskLeft} s, or press Stop again." else "The belt is stopped."
        k.label(c, note, r.centerX(), r.top + r.height() * 0.33f, 3.4f * u, Theme.MUTE, align = Align.CENTER, maxW = r.width() - 6f * u)
        val gap = 2f * u
        val bw = (r.width() - 6f * u - 2 * gap) / 3
        val by = r.top + r.height() * 0.5f
        val bh = r.height() * 0.3f
        val labels = listOf("Resume", "Cool down", "End")
        labels.forEachIndexed { i, l ->
            val b = RectF(r.left + 3f * u + i * (bw + gap), by, r.left + 3f * u + i * (bw + gap) + bw, by + bh)
            k.button(c, b, l, primary = i == 0, danger = i == 2, enabled = !(e.safetyAlert && i < 2), size = 4.6f * u) {
                when (i) { 0 -> e.resume(); 1 -> e.coolDown(); else -> e.end() }
            }
        }
        if (e.stopAskLeft > 0) {
            val sr = RectF(r.right - 22f * u, r.top + 3f * u, r.right - 3f * u, r.top + 11f * u)
            k.button(c, sr, "Stop now", danger = true, size = 3.4f * u) { e.requestStop() }
        }
    }

    private fun alert(c: Canvas, title: String, body: String) {
        val u = k.u
        val r = RectF(k.w * 0.12f, k.h * 0.3f, k.w * 0.88f, k.h * 0.62f)
        k.rect(c, r, 0xF23A1D1B.toInt())
        k.outline(c, r, Theme.BAD, 0.6f * u)
        k.label(c, title, r.centerX(), r.top + r.height() * 0.35f, 6f * u, Theme.BAD, Theme.bold, Align.CENTER, r.width() - 6f * u)
        k.label(c, body, r.centerX(), r.top + r.height() * 0.68f, 3.4f * u, Theme.FG, align = Align.CENTER, maxW = r.width() - 6f * u)
    }
}
