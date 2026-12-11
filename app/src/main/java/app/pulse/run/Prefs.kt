package app.pulse.run

import android.content.Context
import android.content.SharedPreferences
import app.pulse.run.core.ProfileBook
import app.pulse.run.core.Session
import app.pulse.run.core.TreadmillChooser
import app.pulse.run.core.Units

/** Device settings. Nothing here is filled in by default except harmless values: the hub address is set on the device. */
class Prefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("pulse_run", Context.MODE_PRIVATE)

    /** Hub base address, such as http://hub-host:8080. Empty means no hub. */
    var hubUrl: String
        get() = sp.getString("hub_url", "") ?: ""
        set(v) = sp.edit().putString("hub_url", v.trim().trimEnd('/')).apply()

    /** Name of this machine in records and live topics. */
    var device: String
        get() = sp.getString("device", "treadmill") ?: "treadmill"
        set(v) = sp.edit().putString("device", v.trim().lowercase().replace(Regex("[^a-z0-9_-]"), "-").ifBlank { "treadmill" }).apply()

    var mqttEnabled: Boolean
        get() = sp.getBoolean("mqtt", true)
        set(v) = sp.edit().putBoolean("mqtt", v).apply()

    var mqttPort: Int
        get() = sp.getInt("mqtt_port", 1883)
        set(v) = sp.edit().putInt("mqtt_port", v).apply()

    var ftmsEnabled: Boolean
        get() = sp.getBoolean("ftms", true)
        set(v) = sp.edit().putBoolean("ftms", v).apply()

    /** Which treadmill to drive: the motor board, the simulator, or the board when there is one (the default). */
    var treadmillSource: TreadmillChooser.Source
        get() = TreadmillChooser.Source.of(sp.getString("treadmill", null))
        set(v) = sp.edit().putString("treadmill", v.code).apply()

    /** Whether runs done on the simulator go to the hub (marked as simulated). Off, so test runs stay out of history. */
    var simRunsToHub: Boolean
        get() = sp.getBoolean("sim_to_hub", false)
        set(v) = sp.edit().putBoolean("sim_to_hub", v).apply()

    var startOnBoot: Boolean
        get() = sp.getBoolean("boot", true)
        set(v) = sp.edit().putBoolean("boot", v).apply()

    var units: Units
        get() = if (sp.getString("units", "metric") == "imperial") Units.IMPERIAL else Units.METRIC
        set(v) = sp.edit().putString("units", if (v == Units.IMPERIAL) "imperial" else "metric").apply()

    var hrStrapAddress: String
        get() = sp.getString("hr_strap", "") ?: ""
        set(v) = sp.edit().putString("hr_strap", v).apply()

    var hrStrapName: String
        get() = sp.getString("hr_strap_name", "") ?: ""
        set(v) = sp.edit().putString("hr_strap_name", v).apply()

    var warmupMin: Int
        get() = sp.getInt("warmup_min", 3)
        set(v) = sp.edit().putInt("warmup_min", v.coerceIn(0, 15)).apply()

    var cooldownMin: Int
        get() = sp.getInt("cooldown_min", 3)
        set(v) = sp.edit().putInt("cooldown_min", v.coerceIn(0, 15)).apply()

    var warmupKmh: Double
        get() = sp.getFloat("warmup_kmh", 3.0f).toDouble()
        set(v) = sp.edit().putFloat("warmup_kmh", v.coerceIn(1.0, 8.0).toFloat()).apply()

    /** The runner's comfortable pace, which plans scale into suggestions. */
    var easyKmh: Double
        get() = sp.getFloat("easy_kmh", 6.0f).toDouble()
        set(v) = sp.edit().putFloat("easy_kmh", v.coerceIn(2.0, 18.0).toFloat()).apply()

    var lastPerson: String
        get() = sp.getString("last_person", "") ?: ""
        set(v) = sp.edit().putString("last_person", v).apply()

    var planMinutes: Int
        get() = sp.getInt("plan_minutes", 30)
        set(v) = sp.edit().putInt("plan_minutes", v.coerceIn(10, 120)).apply()

    var planLevel: Int
        get() = sp.getInt("plan_level", 3)
        set(v) = sp.edit().putInt("plan_level", v.coerceIn(1, 5)).apply()

    var profiles: ProfileBook
        get() = ProfileBook.fromJson(sp.getString("profiles", null))
        set(v) = sp.edit().putString("profiles", v.toJson()).apply()

    var profilesFetchedAt: Long
        get() = sp.getLong("profiles_at", 0)
        set(v) = sp.edit().putLong("profiles_at", v).apply()

    fun sessionSettings() = Session.Settings(
        warmupS = warmupMin * 60,
        cooldownS = cooldownMin * 60,
        warmupKmh = warmupKmh,
        cooldownFloorKmh = minOf(warmupKmh, 3.0),
        easyKmh = easyKmh,
    )

    /** Host part of the hub address, where the MQTT broker also runs. */
    fun hubHost(): String? {
        val u = hubUrl
        if (u.isBlank()) return null
        return try { java.net.URL(if ("://" in u) u else "http://$u").host.ifBlank { null } } catch (e: Exception) { null }
    }
}
