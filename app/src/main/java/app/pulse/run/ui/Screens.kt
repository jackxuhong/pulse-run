package app.pulse.run.ui

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import app.pulse.run.core.Plans
import app.pulse.run.core.Profile
import app.pulse.run.core.Program
import app.pulse.run.core.Route
import app.pulse.run.core.Units
import app.pulse.run.core.WorkoutRecord
import app.pulse.run.core.formatClock
import app.pulse.run.ui.Kit.Align
import java.io.File
import java.text.DateFormat
import java.util.Date

/** The finished run. */
class SummaryScreen(v: PulseView) : Screen(v) {
    override fun draw(c: Canvas) {
        val u = k.u
        val pad = 3f * u
        val top = k.header(c, "Run finished", null)
        val s = e.lastSaved
        val units = e.prefs.units
        val note = when {
            s == null -> "Too short to save."
            s.profile.isGuest -> "Saved on this treadmill. Guest runs are not sent to the hub."
            e.lastSavedSimulated && !e.lastSavedUploads -> "A simulator run, saved on this treadmill only (see Settings to send these to the hub)."
            s.profile.local -> "Saved on this treadmill for ${s.profile.name}."
            e.hub.pending == 0 -> "Saved and sent to the hub."
            else -> "Saved. It will go to the hub when the hub can be reached."
        }
        k.label(c, note, pad, top + 2f * u, 3.6f * u, Theme.MUTE, maxW = k.w - 2 * pad)
        if (s != null) {
            val stats = listOf(
                "TIME" to formatClock(s.mainSeconds.toInt()),
                "DISTANCE" to "%.2f %s".format(units.distance(s.distanceM), units.distanceLabel()),
                "CALORIES" to "${Math.round(s.kcal)} kcal",
                "AVG PACE" to "${units.pace(s.avgKmh)} ${units.paceLabel()}",
                "CLIMB" to if (units == Units.METRIC) "%.0f m".format(s.climbM) else "%.0f ft".format(s.climbM * 3.28084),
                "HEART RATE" to if (s.maxHr > 0) "${s.avgHr} avg · ${s.maxHr} max" else "--",
            )
            val cols = if (k.wide) 3 else 2
            val gap = 2f * u
            val tw = (k.w - 2 * pad - (cols - 1) * gap) / cols
            val th = 18f * u
            stats.forEachIndexed { i, (l, value) ->
                val x = pad + (i % cols) * (tw + gap)
                val y = top + 7f * u + (i / cols) * (th + gap)
                val r = RectF(x, y, x + tw, y + th)
                k.rect(c, r, Theme.PANEL)
                k.label(c, l, r.left + 2.5f * u, r.top + 4f * u, 2.8f * u, Theme.MUTE, Theme.medium)
                k.label(c, value, r.left + 2.5f * u, r.top + 11.5f * u, 6.5f * u, Theme.FG, Theme.numbers, maxW = r.width() - 5f * u)
            }
            if (s.endedEarly) k.label(c, "Ended before the program finished.", pad, k.h - pad - 17f * u, 3.2f * u, Theme.MUTE)
        }
        k.button(c, RectF(k.w - pad - 40f * u, k.h - pad - 12f * u, k.w - pad, k.h - pad), "Done", primary = true, size = 5f * u) {
            e.cancelReady(); v.home()
        }
    }
}

/** Past runs on this treadmill for the chosen person (Guest included, kept locally). */
class HistoryScreen(v: PulseView) : Screen(v) {
    private var page = 0
    private var items: List<WorkoutRecord.Summary> = emptyList()

    override fun onShow() {
        items = e.outbox.history().mapNotNull { f -> try { WorkoutRecord.summary(f.readText()) } catch (x: Exception) { null } }
            .filter { it.personId == e.person.id }
            .sortedByDescending { it.startedAtMs }
    }

    override fun draw(c: Canvas) {
        val u = k.u
        val pad = 3f * u
        val top = k.header(c, "History · ${e.person.name}", { v.back() })
        val units = e.prefs.units
        if (items.isEmpty()) {
            k.label(c, "No runs on this treadmill yet.", pad, top + 5f * u, 4f * u, Theme.MUTE)
            return
        }
        val rowH = 11f * u
        val gap = 1.2f * u
        val perPage = maxOf(1, ((k.h - top - pad - 13f * u) / (rowH + gap)).toInt())
        val pages = (items.size + perPage - 1) / perPage
        page = page.coerceIn(0, pages - 1)
        val df = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        items.drop(page * perPage).take(perPage).forEachIndexed { i, s ->
            val r = RectF(pad, top + i * (rowH + gap), k.w - pad, top + i * (rowH + gap) + rowH)
            k.rect(c, r, Theme.PANEL)
            k.label(c, df.format(Date(s.startedAtMs)), r.left + 2.5f * u, r.centerY() - 2f * u, 3.6f * u, Theme.FG, Theme.medium, maxW = r.width() * 0.4f)
            k.label(c, s.program, r.left + 2.5f * u, r.centerY() + 2.6f * u, 3f * u, Theme.MUTE, maxW = r.width() * 0.4f)
            val stats = "${formatClock(s.durationS.toInt())}   %.2f %s   ${s.kcal} kcal%s".format(units.distance(s.distanceM.toDouble()), units.distanceLabel(),
                s.avgHr?.let { "   $it bpm" } ?: "")
            k.label(c, stats, r.right - 2.5f * u, r.centerY(), 3.8f * u, Theme.FG, Theme.numbers, Align.RIGHT, r.width() * 0.55f)
        }
        if (pages > 1) {
            val by = k.h - pad - 10f * u
            k.button(c, RectF(pad, by, pad + 30f * u, k.h - pad), "Newer", enabled = page > 0) { page--; v.invalidate() }
            k.label(c, "${page + 1} / $pages", k.w / 2, by + 5f * u, 3.6f * u, Theme.MUTE, align = Align.CENTER)
            k.button(c, RectF(k.w - pad - 30f * u, by, k.w - pad, k.h - pad), "Older", enabled = page < pages - 1) { page++; v.invalidate() }
        }
    }
}

/** Draws a list of inclines over time (a plan) or elevation over distance (a route). */
private fun profileChart(k: Kit, c: Canvas, r: RectF, values: List<Pair<Double, Double>>, fill: Int, lineColor: Int) {
    k.rect(c, r, Theme.PANEL)
    if (values.size < 2) return
    val inner = RectF(r.left + 2f * k.u, r.top + 2f * k.u, r.right - 2f * k.u, r.bottom - 2f * k.u)
    val x0 = values.first().first; val x1 = values.last().first
    val lo = minOf(0.0, values.minOf { it.second }); val hi = maxOf(lo + 1, values.maxOf { it.second })
    fun px(x: Double) = (inner.left + inner.width() * ((x - x0) / (x1 - x0))).toFloat()
    fun py(y: Double) = (inner.bottom - inner.height() * ((y - lo) / (hi - lo))).toFloat()
    val p = Path()
    p.moveTo(px(x0), inner.bottom)
    values.forEach { p.lineTo(px(it.first), py(it.second)) }
    p.lineTo(px(x1), inner.bottom)
    p.close()
    k.fillPath(c, p, fill)
    val l = Path()
    values.forEachIndexed { i, it -> if (i == 0) l.moveTo(px(it.first), py(it.second)) else l.lineTo(px(it.first), py(it.second)) }
    k.path(c, l, lineColor, 0.4f * k.u)
}

/** Guided plans: pick one, its length and its level. Incline follows the plan; pace is only suggested. */
class ProgramsScreen(v: PulseView) : Screen(v) {
    private var chosen = Plans.names.first()
    private val blurbs = mapOf(
        "Hills" to "Two minutes up, two minutes flat, over and over.",
        "Rolling hills" to "Uneven ground, no two hills the same. Over 30 minutes, they come round again.",
        "Intervals" to "Easy stretches with one-minute faster bursts. Pace is a suggestion; you set the speed.",
        "Pyramid" to "The incline steps up to a peak and back down.",
        "Long climb" to "A steady climb for most of the run, then a hold at the top.",
    )

    override fun draw(c: Canvas) {
        val u = k.u
        val pad = 3f * u
        val top = k.header(c, "Programs", { v.back() })
        val listW = if (k.wide) 34f * u else k.w - 2 * pad
        val bh = 11f * u
        Plans.names.forEachIndexed { i, n ->
            val r = if (k.wide) RectF(pad, top + i * (bh + 1.5f * u), pad + listW, top + i * (bh + 1.5f * u) + bh)
                    else RectF(pad + i * ((k.w - 2 * pad) / Plans.names.size), top, pad + (i + 1) * ((k.w - 2 * pad) / Plans.names.size) - 1.5f * u, top + bh)
            k.button(c, r, n, primary = n == chosen, size = 4.2f * u) { chosen = n; v.invalidate() }
        }
        val px = if (k.wide) pad + listW + 3f * u else pad
        val py = if (k.wide) top else top + bh + 3f * u
        val minutes = e.prefs.planMinutes
        val level = e.prefs.planLevel
        val plan = Plans.build(chosen, minutes, level)
        k.label(c, blurbs[chosen] ?: "", px, py + 2f * u, 3.4f * u, Theme.MUTE, maxW = k.w - px - pad)
        val chartR = RectF(px, py + 6f * u, k.w - pad, k.h - pad - 30f * u)
        var t = 0.0
        val pts = ArrayList<Pair<Double, Double>>()
        for (s in plan.steps) { pts += t to s.inclinePct; t += s.seconds; pts += t to s.inclinePct }
        profileChart(k, c, chartR, pts, 0x334FA3FF, Theme.BLUE)
        k.label(c, "peak %.1f %%".format(plan.steps.maxOf { it.inclinePct }), chartR.right - 2f * u, chartR.top + 3f * u, 3f * u, Theme.MUTE, align = Align.RIGHT)

        val sy = k.h - pad - 26f * u
        stepper(c, RectF(px, sy, px + (k.w - px - pad) / 2 - 1f * u, sy + 11f * u), "Length", "$minutes min",
            { e.prefs.planMinutes = minutes - 5 }, { e.prefs.planMinutes = minutes + 5 })
        stepper(c, RectF(px + (k.w - px - pad) / 2 + 1f * u, sy, k.w - pad, sy + 11f * u), "Level", "$level of 5",
            { e.prefs.planLevel = level - 1 }, { e.prefs.planLevel = level + 1 })
        k.button(c, RectF(k.w - pad - 46f * u, k.h - pad - 12f * u, k.w - pad, k.h - pad), "Get ready", primary = true, size = 5f * u) {
            e.prepare(Plans.build(chosen, e.prefs.planMinutes, e.prefs.planLevel))
        }
        val warm = e.prefs.warmupMin; val cool = e.prefs.cooldownMin
        k.label(c, "Plus $warm min warm-up and $cool min cool-down, not counted in your stats.", pad, k.h - pad - 6f * u, 3f * u, Theme.MUTE,
            maxW = k.w - 52f * u)
    }

    private fun stepper(c: Canvas, r: RectF, label: String, value: String, minus: () -> Unit, plus: () -> Unit) {
        val u = k.u
        k.rect(c, r, Theme.PANEL)
        val b = r.height() - 2f * u
        k.plusMinus(c, RectF(r.left + 1f * u, r.top + 1f * u, r.left + 1f * u + b, r.bottom - 1f * u), false, minus)
        k.plusMinus(c, RectF(r.right - 1f * u - b, r.top + 1f * u, r.right - 1f * u, r.bottom - 1f * u), true, plus)
        k.label(c, label, r.centerX(), r.top + r.height() * 0.3f, 2.6f * u, Theme.MUTE, align = Align.CENTER)
        k.label(c, value, r.centerX(), r.top + r.height() * 0.66f, 4.2f * u, Theme.FG, Theme.medium, Align.CENTER)
    }
}

/** GPX routes stored on the treadmill; follow one forwards, reversed, or there and back. */
class RoutesScreen(v: PulseView) : Screen(v) {
    private var routes: List<Pair<File, Route>> = emptyList()
    private var chosen = 0
    private var direction = 0
    private var error = ""

    override fun onShow() {
        error = ""
        routes = (e.routesDir.listFiles { f -> f.name.endsWith(".gpx", true) } ?: emptyArray()).sortedBy { it.name.lowercase() }.mapNotNull { f ->
            try { f to f.inputStream().use { Route.fromGpx(it, f.nameWithoutExtension) } } catch (x: Exception) { error = "Couldn't read ${f.name}"; null }
        }
        chosen = chosen.coerceIn(0, maxOf(0, routes.size - 1))
    }

    override fun draw(c: Canvas) {
        val u = k.u
        val pad = 3f * u
        val top = k.header(c, "Routes", { v.back() })
        k.button(c, RectF(k.w - pad - 40f * u, 2f * u, k.w - pad, 11f * u), "Add GPX file", size = 3.8f * u) { v.host.pickGpx() }
        if (routes.isEmpty()) {
            k.label(c, if (error.isNotEmpty()) error else "No routes yet. Add a GPX file with elevations.", pad, top + 5f * u, 4f * u, Theme.MUTE)
            return
        }
        val units = e.prefs.units
        val listW = if (k.wide) 42f * u else k.w - 2 * pad
        val rowH = 11f * u
        val maxRows = maxOf(1, ((if (k.wide) k.h - top - pad else 3 * (rowH + 1.2f * u)) / (rowH + 1.2f * u)).toInt())
        routes.take(maxRows).forEachIndexed { i, (_, r) ->
            val rr = RectF(pad, top + i * (rowH + 1.2f * u), pad + listW, top + i * (rowH + 1.2f * u) + rowH)
            k.rect(c, rr, if (i == chosen) Theme.ACC else if (k.isPressed(rr)) Theme.LINE else Theme.PANEL)
            val ink = if (i == chosen) Theme.ACC_INK else Theme.FG
            k.label(c, r.name, rr.left + 2.5f * u, rr.centerY() - 2f * u, 3.6f * u, ink, Theme.medium, maxW = rr.width() - 5f * u)
            k.label(c, "%.1f %s · %.0f m climb".format(units.distance(r.lengthM), units.distanceLabel(), r.climbM), rr.left + 2.5f * u,
                rr.centerY() + 2.6f * u, 3f * u, if (i == chosen) Theme.ACC_INK else Theme.MUTE)
            k.hit(rr) { chosen = i; v.invalidate() }
        }
        val base = routes[chosen].second
        val route = when (direction) { 1 -> base.reversed(); 2 -> base.thereAndBack(); else -> base }
        val px = if (k.wide) pad + listW + 3f * u else pad
        val py = if (k.wide) top else top + minOf(routes.size, maxRows) * (rowH + 1.2f * u) + 2f * u
        val dirs = listOf("As recorded", "Reversed", "There and back")
        val dw = (k.w - px - pad - 2 * 1.5f * u) / 3
        dirs.forEachIndexed { i, d ->
            k.button(c, RectF(px + i * (dw + 1.5f * u), py, px + i * (dw + 1.5f * u) + dw, py + 10f * u), d, primary = i == direction, size = 3.6f * u) {
                direction = i; v.invalidate()
            }
        }
        val chartR = RectF(px, py + 12f * u, k.w - pad, k.h - pad - 15f * u)
        val n = 120
        profileChart(k, c, chartR, (0..n).map { val d = route.lengthM * it / n; d to route.elevationAt(d) }, 0x335FD38D, Theme.OK)
        k.label(c, "%.1f %s".format(units.distance(route.lengthM), units.distanceLabel()), chartR.left + 2f * u, chartR.top + 3f * u, 3f * u, Theme.MUTE)
        k.button(c, RectF(k.w - pad - 46f * u, k.h - pad - 12f * u, k.w - pad, k.h - pad), "Get ready", primary = true, size = 5f * u) {
            e.prepare(Program.RouteRun(route))
        }
        k.label(c, "Incline follows the route; you set the speed.", px, k.h - pad - 6f * u, 3f * u, Theme.MUTE, maxW = k.w - px - 52f * u)
    }
}

/** People: the hub's profiles (edited on the hub) and people kept on this treadmill only. */
class PeopleScreen(v: PulseView) : Screen(v) {
    override fun draw(c: Canvas) {
        val u = k.u
        val pad = 3f * u
        val top = k.header(c, "People", { v.back() })
        k.button(c, RectF(k.w - pad - 46f * u, 2f * u, k.w - pad, 11f * u), "Add a person", primary = true, size = 3.8f * u) { add() }
        val all = e.profiles.all
        if (all.isEmpty()) k.label(c, "No profiles yet. Set the hub address in Settings to load them, or add a person here.", pad, top + 4f * u, 3.6f * u, Theme.MUTE, maxW = k.w - 2 * pad)
        val rowH = 10f * u
        all.forEachIndexed { i, p ->
            val r = RectF(pad, top + i * (rowH + 1.2f * u), k.w - pad, top + i * (rowH + 1.2f * u) + rowH)
            if (r.bottom > k.h - pad) return@forEachIndexed
            k.rect(c, r, if (k.isPressed(r)) Theme.LINE else Theme.PANEL)
            k.label(c, p.name, r.left + 2.5f * u, r.centerY(), 4f * u, Theme.FG, Theme.medium, maxW = r.width() * 0.4f)
            val facts = listOfNotNull(p.age?.let { "age $it" }, p.weightKg?.let { "%.0f kg".format(it) },
                if (p.local) "on this treadmill only, tap to edit" else "from the hub").joinToString(" · ")
            k.label(c, facts, r.right - 2.5f * u, r.centerY(), 3.2f * u, Theme.MUTE, align = Align.RIGHT, maxW = r.width() * 0.55f)
            if (p.local) k.hit(r) { edit(p) }
        }
    }

    private fun save(book: app.pulse.run.core.ProfileBook) { e.prefs.profiles = book; e.reloadProfiles(); v.invalidate() }

    private fun add() {
        v.host.askText("Name", "", false) { name ->
            if (name.isBlank()) return@askText
            val book = e.prefs.profiles
            val p = book.addLocal(name, null, null, Profile.Sex.UNSPECIFIED)
            save(book)
            edit(p)
        }
    }

    private fun edit(p: Profile) {
        val fields = listOf("Name: ${p.name}", "Age: ${p.age ?: "not set"}", "Weight: ${p.weightKg?.let { "%.1f kg".format(it) } ?: "not set"}",
            "Sex: ${p.sex.name.lowercase()}", "Remove ${p.name}")
        v.host.choose(p.name, fields) { i ->
            val book = e.prefs.profiles
            val cur = book.localOnly.firstOrNull { it.id == p.id } ?: return@choose
            when (i) {
                0 -> v.host.askText("Name", cur.name, false) { s -> if (s.isNotBlank()) { book.updateLocal(cur.copy(name = s.trim())); save(book) } }
                1 -> v.host.askText("Age", cur.age?.toString() ?: "", true) { s -> book.updateLocal(cur.copy(age = s.toIntOrNull()?.takeIf { it in 5..110 })); save(book) }
                2 -> v.host.askText("Weight in kg", cur.weightKg?.toString() ?: "", true) { s -> book.updateLocal(cur.copy(weightKg = s.toDoubleOrNull()?.takeIf { it in 20.0..300.0 })); save(book) }
                3 -> v.host.choose("Sex (for calorie estimates)", listOf("Female", "Male", "Not set")) { j ->
                    book.updateLocal(cur.copy(sex = when (j) { 0 -> Profile.Sex.FEMALE; 1 -> Profile.Sex.MALE; else -> Profile.Sex.UNSPECIFIED })); save(book)
                }
                4 -> v.host.confirm("Remove ${cur.name}?", "Their runs stay in history on this treadmill.", "Remove") {
                    book.removeLocal(cur.id); save(book)
                    if (e.person.id == cur.id) e.choosePerson(Profile.GUEST)
                }
            }
        }
    }
}
