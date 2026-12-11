package app.pulse.run.ui

import android.graphics.Canvas
import android.graphics.RectF
import app.pulse.run.core.Profile
import app.pulse.run.core.Program
import app.pulse.run.hub.HubClient
import app.pulse.run.ui.Kit.Align

/** "Who's running?" and the ways to start: free run, programs, routes, plus history and settings. */
class HomeScreen(v: PulseView) : Screen(v) {
    private var page = 0

    override fun draw(c: Canvas) {
        val u = k.u
        val pad = 3f * u

        // Title and status
        k.circle(c, pad + 1.6f * u, 7f * u, 1.6f * u, Theme.ACC)
        k.label(c, "Pulse Run", pad + 4.6f * u, 7f * u, 6f * u, Theme.FG, Theme.bold)
        val gearR = RectF(k.w - pad - 9f * u, 2.5f * u, k.w - pad, 11.5f * u)
        k.rect(c, gearR, if (k.isPressed(gearR)) Theme.LINE else Theme.PANEL_HI)
        k.gear(c, gearR.centerX(), gearR.centerY(), 2.6f * u, Theme.FG)
        k.hit(gearR) { v.open(SettingsScreen(v)) }
        drawStatus(c, gearR.left - 2f * u, 7f * u)

        // People
        var y = 15f * u
        k.label(c, "Who's running?", pad, y, 4.2f * u, Theme.MUTE, Theme.medium)
        y += 3.5f * u
        val people = e.profiles.all + Profile.GUEST
        val tileW = (if (k.wide) 22f else 28f) * u
        val tileH = 14f * u
        val gap = 2f * u
        val perRow = maxOf(1, ((k.w - 2 * pad - tileW * 0.5f + gap) / (tileW + gap)).toInt())
        val perPage = perRow * 2 - 1
        val pages = maxOf(1, (people.size + perPage - 1) / perPage)
        page = page.coerceIn(0, pages - 1)
        val shown = people.drop(page * perPage).take(perPage)
        var col = 0; var row = 0
        fun slot(): RectF {
            val r = RectF(pad + col * (tileW + gap), y + row * (tileH + gap), pad + col * (tileW + gap) + tileW, y + row * (tileH + gap) + tileH)
            col++; if (col >= perRow) { col = 0; row++ }
            return r
        }
        for (p in shown) {
            val r = slot()
            val chosen = p.id == e.person.id
            k.rect(c, r, if (chosen) Theme.ACC else if (k.isPressed(r)) Theme.LINE else Theme.PANEL)
            val ink = if (chosen) Theme.ACC_INK else Theme.FG
            k.label(c, p.name, r.left + 2.5f * u, r.top + 5.2f * u, 4.6f * u, ink, Theme.bold, maxW = r.width() - 5f * u)
            val sub = when { p.isGuest -> "Kept on this treadmill"; p.local -> "On this treadmill only"; else -> listOfNotNull(p.age?.let { "$it" }, p.weightKg?.let { "%.0f kg".format(it) }).joinToString(" · ").ifBlank { "From the hub" } }
            k.label(c, sub, r.left + 2.5f * u, r.top + 10f * u, 3f * u, if (chosen) Theme.ACC_INK else Theme.MUTE, maxW = r.width() - 5f * u)
            k.hit(r) { e.choosePerson(p) }
        }
        val add = slot()
        k.outline(c, add, Theme.LINE)
        k.label(c, if (pages > 1) "More people" else "People", add.centerX(), add.centerY() - 2f * u, 3.6f * u, Theme.FG, Theme.medium, Align.CENTER)
        k.label(c, if (pages > 1) "Page ${page + 1} of $pages" else "Add or edit", add.centerX(), add.centerY() + 2.8f * u, 3f * u, Theme.MUTE, align = Align.CENTER)
        k.hit(add) { if (pages > 1 && page < pages - 1) page++ else if (pages > 1) page = 0 else v.open(PeopleScreen(v)); v.invalidate() }
        val rows = if (shown.size + 1 > perRow) 2 else 1
        y += rows * (tileH + gap) + 2f * u

        // Ways to start
        val cards = listOf(
            Triple("Free run", "You set speed and incline") { e.prepare(Program.FreeRun) },
            Triple("Programs", "Hills, intervals, pyramid, long climb") { v.open(ProgramsScreen(v)) },
            Triple("Routes", "Follow a GPX route's hills") { v.open(RoutesScreen(v)) },
            Triple("History", "Past runs for ${e.person.name}") { v.open(HistoryScreen(v)) },
        )
        val bottom = k.h - pad - 5f * u
        val cols = if (k.wide) 4 else 2
        val rowsN = (cards.size + cols - 1) / cols
        val cw = (k.w - 2 * pad - (cols - 1) * gap) / cols
        val ch = minOf(30f * u, (bottom - y - (rowsN - 1) * gap) / rowsN)
        cards.forEachIndexed { i, (title, sub, act) ->
            val r = RectF(pad + (i % cols) * (cw + gap), y + (i / cols) * (ch + gap), pad + (i % cols) * (cw + gap) + cw, y + (i / cols) * (ch + gap) + ch)
            val primary = i == 0
            k.rect(c, r, when { primary && k.isPressed(r) -> 0xFFE09A30.toInt(); primary -> Theme.ACC; k.isPressed(r) -> Theme.LINE; else -> Theme.PANEL })
            k.label(c, title, r.left + 3f * u, r.top + ch * 0.38f, 6f * u, if (primary) Theme.ACC_INK else Theme.FG, Theme.bold, maxW = r.width() - 6f * u)
            k.label(c, sub, r.left + 3f * u, r.top + ch * 0.7f, 3.2f * u, if (primary) Theme.ACC_INK else Theme.MUTE, maxW = r.width() - 6f * u)
            k.hit(r, action = act)
        }

        // Footer: what's waiting to upload, and the console START hint
        val pending = e.hub.pending
        val foot = buildString {
            append("Press START on the console for a free run")
            if (pending > 0) append("  ·  $pending workout${if (pending == 1) "" else "s"} waiting for the hub")
        }
        k.label(c, foot, pad, k.h - pad - 1.5f * u, 3f * u, Theme.MUTE, maxW = k.w - 2 * pad)
    }

    /** Small status chips: motor board, heart rate, hub. Drawn right-aligned ending at [right]. */
    private fun drawStatus(c: Canvas, right: Float, cy: Float) {
        val u = k.u
        val items = ArrayList<Pair<String, Int>>()
        var x = right
        if (e.usingSimulator) x = SimulatorScreen.badge(v, c, x, cy, 3.2f * u) - 1.5f * u
        else items += (if (e.boardConnected) "Treadmill" else "No treadmill") to (if (e.boardConnected) Theme.OK else Theme.BAD)
        val bpm = e.heartRate
        if (e.prefs.hrStrapAddress.isNotBlank() || bpm > 0) items += (if (bpm > 0) "$bpm bpm" else "Strap") to (if (bpm > 0) Theme.BAD else Theme.MUTE)
        items += when (e.hub.status) {
            HubClient.Status.OK -> "Hub" to Theme.OK
            HubClient.Status.UNREACHABLE -> "Hub offline" to Theme.ACC
            HubClient.Status.NOT_SET -> "No hub set" to Theme.MUTE
        }
        for ((label, color) in items.reversed()) {
            val tw = k.measure(label, 3.2f * u, Theme.medium)
            val r = RectF(x - tw - 7f * u, cy - 3.2f * u, x, cy + 3.2f * u)
            k.rect(c, r, Theme.PANEL, 3.2f * u)
            k.circle(c, r.left + 2.8f * u, cy, 1.1f * u, color)
            k.label(c, label, r.left + 5f * u, cy, 3.2f * u, Theme.FG, Theme.medium)
            x = r.left - 1.5f * u
        }
    }
}
