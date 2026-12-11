package app.pulse.run.hub

import android.util.Log
import app.pulse.run.core.Json
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.util.concurrent.Executors

/**
 * Live state to the MQTT broker on Pulse Hub, which Home Assistant on the main network reads. Topics:
 *   pulse/run/<device>/availability   online / offline (retained, offline is the last will)
 *   pulse/run/<device>/state          JSON with the current workout, about every two seconds while one runs
 * and Home Assistant discovery configs under homeassistant/sensor/, so the sensors appear on their own.
 * No login is sent: the broker sits on the home network and the app only publishes.
 */
class LivePublisher {
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "pulse-mqtt").apply { isDaemon = true } }
    private var client: MqttClient? = null
    private var target = ""
    private var device = "treadmill"
    private var lastConnectTry = 0L
    @Volatile var connected = false; private set

    private val base get() = "pulse/run/$device"

    fun configure(host: String?, port: Int, device: String, enabled: Boolean) {
        val t = if (enabled && host != null) "tcp://$host:$port" else ""
        io.execute {
            if (t == target && device == this.device) return@execute
            disconnectNow()
            target = t
            this.device = device
            lastConnectTry = 0
        }
    }

    fun publish(state: Map<String, Any?>) {
        io.execute {
            if (target.isBlank()) return@execute
            if (!ensure()) return@execute
            try {
                client?.publish("$base/state", MqttMessage(Json.write(state).toByteArray()).apply { qos = 0; isRetained = true })
            } catch (e: Exception) {
                Log.i(TAG, "publish failed: $e"); disconnectNow()
            }
        }
    }

    fun close() { io.execute { disconnectNow() } }

    private fun ensure(): Boolean {
        client?.let { if (it.isConnected) return true }
        val now = System.currentTimeMillis()
        if (now - lastConnectTry < 30_000) return false
        lastConnectTry = now
        return try {
            val c = MqttClient(target, "pulse-run-$device", MemoryPersistence())
            val opts = MqttConnectOptions().apply {
                isCleanSession = true
                connectionTimeout = 5
                keepAliveInterval = 30
                isAutomaticReconnect = true
                setWill("$base/availability", "offline".toByteArray(), 1, true)
            }
            c.connect(opts)
            c.publish("$base/availability", MqttMessage("online".toByteArray()).apply { qos = 1; isRetained = true })
            announce(c)
            client = c
            connected = true
            true
        } catch (e: Exception) {
            Log.i(TAG, "broker unreachable: $e")
            connected = false
            false
        }
    }

    /** Home Assistant discovery: one sensor per value in the state message. */
    private fun announce(c: MqttClient) {
        val dev = linkedMapOf("identifiers" to listOf("pulse_run_$device"), "name" to "Pulse Run ($device)", "manufacturer" to "Pulse", "model" to "Pulse Run")
        val sensors = listOf(
            Sensor("state", "Status", null, null, "{{ value_json.state }}"),
            Sensor("person", "Runner", null, null, "{{ value_json.person }}"),
            Sensor("phase", "Phase", null, null, "{{ value_json.phase }}"),
            Sensor("speed", "Speed", "km/h", "speed", "{{ value_json.speed_kmh }}"),
            Sensor("incline", "Incline", "%", null, "{{ value_json.incline_pct }}"),
            Sensor("heart_rate", "Heart rate", "bpm", null, "{{ value_json.hr }}"),
            Sensor("distance", "Distance", "m", "distance", "{{ value_json.distance_m }}"),
            Sensor("elapsed", "Elapsed", "s", "duration", "{{ value_json.elapsed_s }}"),
            Sensor("calories", "Calories", "kcal", null, "{{ value_json.calories_kcal }}"),
        )
        for (s in sensors) {
            val id = "pulse_run_${device}_${s.key}"
            val cfg = linkedMapOf<String, Any?>(
                "name" to s.name, "unique_id" to id, "object_id" to id,
                "state_topic" to "$base/state", "value_template" to s.template,
                "availability_topic" to "$base/availability", "device" to dev,
            )
            if (s.unit != null) { cfg["unit_of_measurement"] = s.unit; cfg["state_class"] = "measurement" }
            if (s.deviceClass != null) cfg["device_class"] = s.deviceClass
            c.publish("homeassistant/sensor/$id/config", MqttMessage(Json.write(cfg).toByteArray()).apply { qos = 1; isRetained = true })
        }
    }

    private data class Sensor(val key: String, val name: String, val unit: String?, val deviceClass: String?, val template: String)

    private fun disconnectNow() {
        val c = client ?: return
        try {
            if (c.isConnected) {
                c.publish("$base/availability", MqttMessage("offline".toByteArray()).apply { qos = 1; isRetained = true })
                c.disconnect(1000)
            }
            c.close()
        } catch (e: Exception) {}
        client = null
        connected = false
    }

    companion object { private const val TAG = "PulseMqtt" }
}
