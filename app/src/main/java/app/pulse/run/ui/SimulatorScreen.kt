package app.pulse.run.ui

import android.graphics.Canvas
import android.graphics.RectF
import app.pulse.run.core.FitPro
import app.pulse.run.ui.Kit.Align

/**
 * The treadmill simulator's panel: what the pretend treadmill is doing, and the things a person or a fault does to a
 * real one (console keys, the safety key, a belt that moves by itself), so every safety rule can be tried at a desk.
 * Open it from the Simulator badge; it can sit over a running workout.
 */
class SimulatorScreen(v: PulseView) : Screen(v) {
    private class Action(val title: String, val sub: String, val danger: Boolean, val act: () -> Unit)

    override fun draw(c: Canvas) {
        val u = k.u
        val pad = 3f * u
        val top = k.header(c, "Treadmill simulator", { v.back() })
        val sim = e.simulator
        if (sim == null) {
            k.label(c, "The simulator is off. Pulse Run is using the motor board.", pad, top + 4f * u, 4f * u, Theme.MUTE, maxW = k.w - 2 * pad)
            return
        }
        val units = e.prefs.units
        val r = sim.read()

        k.label(c, "Nothing here moves a real belt. Use these to try what a treadmill does to the app.", pad, top + 2f * u, 3.4f * u,
            Theme.MUTE, maxW = k.w - 2 * pad)

        // What the pretend treadmill reports
        val readout = listOf(
            "BOARD" to FitPro.Mode.name(r.mode).replaceFirstChar { it.uppercase() },
            "BELT" to "%.1f %s".format(units.speed(r.actualKph), units.speedLabel()),
            "INCLINE" to "%.1f %%".format(r.actualGrade),
            "HEART RATE" to if (r.pulse > 0) "${r.pulse} bpm" else "--",
        )
        val gap = 2f * u
        val y0 = top + 6f * u
        val tw = (k.w - 2 * pad - 3 * gap) / 4
        val th = 15f * u
        readout.forEachIndexed { i, (label, value) ->
            val x = pad + i * (tw + gap)
            val box = RectF(x, y0, x + tw, y0 + th)
            k.rect(c, box, Theme.PANEL)
            k.label(c, label, box.left + 2.5f * u, box.top + 4f * u, 2.8f * u, Theme.MUTE, Theme.medium)
            k.label(c, value, box.left + 2.5f * u, box.top + 10f * u, 5f * u, Theme.FG, Theme.numbers, maxW = box.width() - 5f * u)
        }

        // Things to do to it
        val keyOut = sim.isSafetyKeyOut()
        val actions = listOf(
            Action("Press START", "The console's START key: starts a free run, or resumes", false) { sim.pressStart() },
            Action("Press STOP", "The console's STOP key: the belt stops, the app asks what next", false) { sim.pressStop() },
            if (keyOut) Action("Put the safety key back", "Resume works again 3 seconds later", false) { sim.replaceSafetyKey() }
            else Action("Pull the safety key", "The belt stops at once and Resume is blocked", true) { sim.pullSafetyKey() },
            Action("Belt moves by itself", "A fault: the belt runs and ignores Pause for 6 s, to try the alarm", true) { sim.startRunaway() },
        )
        val ay = y0 + th + 4f * u
        val cols = if (k.wide) 2 else 1
        val rows = (actions.size + cols - 1) / cols
        val aw = (k.w - 2 * pad - (cols - 1) * gap) / cols
        val ah = minOf(16f * u, (k.h - pad - 6f * u - ay - (rows - 1) * gap) / rows)
        actions.forEachIndexed { i, a ->
            val title = a.title; val sub = a.sub; val danger = a.danger
            val x = pad + (i % cols) * (aw + gap)
            val y = ay + (i / cols) * (ah + gap)
            val box = RectF(x, y, x + aw, y + ah)
            val down = k.isPressed(box)
            k.rect(c, box, when { danger && down -> 0xFF5A2522.toInt(); danger -> 0xFF3A1D1B.toInt(); down -> Theme.LINE; else -> Theme.PANEL_HI })
            k.label(c, title, box.left + 3f * u, box.top + ah * 0.36f, 4.2f * u, if (danger) Theme.BAD else Theme.FG, Theme.bold, maxW = box.width() - 6f * u)
            k.label(c, sub, box.left + 3f * u, box.top + ah * 0.7f, 3f * u, Theme.MUTE, maxW = box.width() - 6f * u)
            k.hit(box) { a.act(); v.invalidate() }
        }

        val note = when (e.state) {
            app.pulse.run.Engine.State.IDLE, app.pulse.run.Engine.State.FINISHED -> "No workout running."
            else -> "A workout is open. Press back to see it."
        }
        k.label(c, note, pad, k.h - pad - 1.5f * u, 3.2f * u, Theme.MUTE, maxW = k.w - 2 * pad)
    }

    companion object {
        /** A small "SIMULATOR" pill that opens this screen; returns its left edge. Drawn right-aligned at [right]. */
        fun badge(v: PulseView, c: Canvas, right: Float, cy: Float, size: Float): Float {
            val k = v.kit
            val u = k.u
            val text = "SIMULATOR"
            val tw = k.measure(text, size, Theme.bold)
            val r = RectF(right - tw - 4f * u, cy - size, right, cy + size)
            k.rect(c, r, if (k.isPressed(r)) 0xFF2A5F94.toInt() else Theme.BLUE, size)
            k.label(c, text, r.centerX(), cy, size, Theme.BG, Theme.bold, Align.CENTER)
            k.hit(r) { if (v.current !is SimulatorScreen) v.open(SimulatorScreen(v)) }
            return r.left
        }
    }
}
