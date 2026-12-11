package app.pulse.run.ui

import android.graphics.Canvas
import android.graphics.RectF
import app.pulse.run.core.TreadmillChooser
import app.pulse.run.core.Units
import app.pulse.run.ui.Kit.Align

/** Settings for this treadmill. Two columns on a wide screen, one otherwise. */
class SettingsScreen(v: PulseView) : Screen(v) {
    private class Row(val label: String, val value: String, val action: () -> Unit)

    override fun draw(c: Canvas) {
        val u = k.u
        val pad = 3f * u
        val top = k.header(c, "Settings", { v.back() })
        val p = e.prefs
        val units = p.units
        val hubState = when {
            p.hubUrl.isBlank() -> "Not set"
            e.hub.status == app.pulse.run.hub.HubClient.Status.OK -> "${p.hubUrl}  (reached)"
            e.hub.status == app.pulse.run.hub.HubClient.Status.UNREACHABLE -> "${p.hubUrl}  (can't reach it)"
            else -> p.hubUrl
        }
        val rows = listOf(
            Row("Pulse Hub address", hubState) {
                v.host.askText("Hub address, like http://hub-name:8080", p.hubUrl, false) { s -> p.hubUrl = s; e.configureLive(); e.hub.sync(forceProfiles = true) }
            },
            Row("Sync with the hub now", "${e.hub.pending} waiting to send") { e.hub.sync(forceProfiles = true) },
            Row("Live data to the hub (MQTT)", if (p.mqttEnabled) (if (e.live.connected) "On, connected" else "On") else "Off") {
                p.mqttEnabled = !p.mqttEnabled; e.configureLive(); v.invalidate()
            },
            Row("This treadmill's name", p.device) {
                v.host.askText("Name used in the hub and Home Assistant", p.device, false) { s -> p.device = s; e.configureLive() }
            },
            Row("Heart-rate strap", if (p.hrStrapAddress.isBlank()) "None" else p.hrStrapName.ifBlank { "Chosen" } + if (e.hr.connected) ", connected" else "") {
                v.open(StrapScreen(v))
            },
            Row("Zwift and other apps (Bluetooth)", if (p.ftmsEnabled) "On" else "Off") {
                p.ftmsEnabled = !p.ftmsEnabled
                if (p.ftmsEnabled) e.ftms.start() else e.ftms.stop()
                v.invalidate()
            },
            Row("Units", if (units == Units.METRIC) "Metric (km)" else "Imperial (miles)") {
                p.units = if (units == Units.METRIC) Units.IMPERIAL else Units.METRIC; v.invalidate()
            },
            Row("Warm-up", "${p.warmupMin} min at %.1f %s".format(units.speed(p.warmupKmh), units.speedLabel())) {
                v.host.askText("Warm-up minutes (0 for none)", "${p.warmupMin}", true) { s ->
                    s.toIntOrNull()?.let { p.warmupMin = it }
                    v.host.askText("Warm-up speed in ${units.speedLabel()}", "%.1f".format(units.speed(p.warmupKmh)), true) { t ->
                        t.toDoubleOrNull()?.let { p.warmupKmh = if (units == Units.METRIC) it else it * 1.609344 }
                    }
                }
            },
            Row("Cool-down", "${p.cooldownMin} min") {
                v.host.askText("Cool-down minutes (0 for none)", "${p.cooldownMin}", true) { s -> s.toIntOrNull()?.let { p.cooldownMin = it } }
            },
            Row("Easy pace for programs", "%.1f %s".format(units.speed(p.easyKmh), units.speedLabel())) {
                v.host.askText("Comfortable speed in ${units.speedLabel()}", "%.1f".format(units.speed(p.easyKmh)), true) { s ->
                    s.toDoubleOrNull()?.let { p.easyKmh = if (units == Units.METRIC) it else it * 1.609344 }
                }
            },
            Row("Treadmill", treadmillText()) { chooseTreadmill() },
            Row("Simulator runs to the hub", if (p.simRunsToHub) "On, marked as simulated" else "Off, kept here") {
                p.simRunsToHub = !p.simRunsToHub; v.invalidate()
            },
            Row("Start when the treadmill turns on", if (p.startOnBoot) "On" else "Off") { p.startOnBoot = !p.startOnBoot; v.invalidate() },
            Row("Treadmill limits", "%.1f to %.1f %s, %.0f to %.0f %%".format(units.speed(e.belt.limits.minKph), units.speed(e.belt.limits.maxKph),
                units.speedLabel(), e.belt.limits.minGrade, e.belt.limits.maxGrade)) {},
            Row("Version", "Pulse Run ${e.appVersion()}") {},
        )
        val cols = if (k.wide) 2 else 1
        val gap = 1.2f * u
        val colW = (k.w - 2 * pad - (cols - 1) * 2f * u) / cols
        val perCol = (rows.size + cols - 1) / cols
        val rowH = minOf(11f * u, (k.h - top - pad - (perCol - 1) * gap) / perCol)
        rows.forEachIndexed { i, r ->
            val col = i / perCol
            val idx = i % perCol
            val x = pad + col * (colW + 2f * u)
            val y = top + idx * (rowH + gap)
            val rr = RectF(x, y, x + colW, y + rowH)
            k.rect(c, rr, if (k.isPressed(rr)) Theme.LINE else Theme.PANEL)
            k.label(c, r.label, rr.left + 2.5f * u, rr.centerY(), minOf(3.6f * u, rowH * 0.34f), Theme.FG, Theme.medium, maxW = rr.width() * 0.5f)
            k.label(c, r.value, rr.right - 2.5f * u, rr.centerY(), minOf(3.2f * u, rowH * 0.3f), Theme.ACC, align = Align.RIGHT, maxW = rr.width() * 0.46f)
            k.hit(rr, action = r.action)
        }
    }
}

private fun SettingsScreen.treadmillText(): String {
    val using = if (e.usingSimulator) "simulator" else if (e.boardConnected) "motor board connected" else "motor board"
    return when (e.prefs.treadmillSource) {
        TreadmillChooser.Source.AUTO -> "Automatic ($using)"
        TreadmillChooser.Source.BOARD -> "Motor board only" + if (!e.boardConnected) " (not found)" else ""
        TreadmillChooser.Source.SIMULATOR -> "Simulator"
    }
}

private fun SettingsScreen.chooseTreadmill() {
    val sources = listOf(TreadmillChooser.Source.AUTO, TreadmillChooser.Source.BOARD, TreadmillChooser.Source.SIMULATOR)
    val names = listOf(
        "Automatic: the motor board when one is plugged in, the simulator otherwise",
        "Motor board only",
        "Simulator, for trying the app without a treadmill",
    )
    v.host.choose("Which treadmill", names) { i ->
        val src = sources[i]
        if (src == TreadmillChooser.Source.SIMULATOR && e.boardPlugged) {
            v.host.confirm("Use the simulator?",
                "A motor board is plugged in. While the simulator is on, Pulse Run won't drive or watch the real belt, " +
                    "and its runaway alarm won't cover it.", "Use the simulator") { e.setTreadmillSource(src) }
        } else {
            e.setTreadmillSource(src)
        }
    }
}

/** Finds Bluetooth heart-rate straps nearby and remembers the one picked. */
class StrapScreen(v: PulseView) : Screen(v) {
    override fun onShow() {
        if (e.hr.available) v.host.ensureBluetoothScanPermission { e.hr.scan() }
    }

    override fun draw(c: Canvas) {
        val u = k.u
        val pad = 3f * u
        val top = k.header(c, "Heart-rate strap", { e.hr.stopScan(); v.back() })
        if (!e.hr.available) { k.label(c, "This treadmill has no Bluetooth.", pad, top + 4f * u, 4f * u, Theme.MUTE); return }
        k.button(c, RectF(k.w - pad - 36f * u, 2f * u, k.w - pad, 11f * u), if (e.hr.scanning) "Searching…" else "Search again", enabled = !e.hr.scanning, size = 3.8f * u) {
            v.host.ensureBluetoothScanPermission { e.hr.scan() }
        }
        val note = if (e.hr.found.isEmpty()) (if (e.hr.scanning) "Wear the strap so it wakes up." else "No straps found.") else "Tap your strap."
        k.label(c, note, pad, top + 2f * u, 3.6f * u, Theme.MUTE)
        val rowH = 10f * u
        val list = e.hr.found.values.toList()
        list.forEachIndexed { i, f ->
            val r = RectF(pad, top + 6f * u + i * (rowH + 1.2f * u), k.w - pad, top + 6f * u + i * (rowH + 1.2f * u) + rowH)
            val chosen = f.address == e.prefs.hrStrapAddress
            k.rect(c, r, if (chosen) Theme.ACC else Theme.PANEL)
            k.label(c, f.name, r.left + 2.5f * u, r.centerY(), 4f * u, if (chosen) Theme.ACC_INK else Theme.FG, Theme.medium)
            k.hit(r) {
                e.prefs.hrStrapAddress = f.address
                e.prefs.hrStrapName = f.name
                e.hr.stopScan()
                e.hr.use(f.address)
                v.back()
            }
        }
        if (e.prefs.hrStrapAddress.isNotBlank()) {
            k.button(c, RectF(pad, k.h - pad - 11f * u, pad + 46f * u, k.h - pad), "Forget the strap", danger = true, size = 3.8f * u) {
                e.prefs.hrStrapAddress = ""; e.prefs.hrStrapName = ""; e.hr.disconnect(); v.invalidate()
            }
        }
    }
}
