package app.pulse.run.core

/**
 * The shared workout record, format "pulse.workout/1", that every Pulse app sends to Pulse Hub with
 * POST /api/v1/workouts. The hub treats [id] as the key, so sending the same record twice is harmless.
 *
 * device_time_ms is the device's clock at the moment of upload. The hub compares it with its own clock and shifts
 * started_at_ms by the difference, because the treadmill's console has no internet time and drifts.
 */
object WorkoutRecord {
    const val FORMAT = "pulse.workout/1"
    const val APP = "pulse-run"

    fun id(device: String, startedAtMs: Long) = "run-$device-$startedAtMs"

    /** [simulated] marks a run done on the built-in treadmill simulator, so the hub can keep it out of real history. */
    fun build(s: Session, appVersion: String, simulated: Boolean = false): MutableMap<String, Any?> {
        val main = linkedMapOf<String, Any?>(
            "format" to FORMAT,
            "id" to id(s.device, s.startedAtMs),
            "app" to APP,
            "app_version" to appVersion,
            "device" to s.device,
            "person" to linkedMapOf("id" to s.profile.id, "name" to s.profile.name),
            "activity" to "treadmill",
            "simulated" to simulated,
            "program" to linkedMapOf("kind" to s.program.kind, "name" to s.program.name),
            "started_at_ms" to s.startedAtMs,
            "device_time_ms" to null,  // filled in at upload
            "duration_s" to Math.round(s.mainSeconds),
            "moving_s" to Math.round(s.movingSeconds),
            "ended" to if (s.endedEarly) "early" else "complete",
            "distance_m" to Math.round(s.distanceM),
            "calories_kcal" to Math.round(s.kcal),
            "climb_m" to Math.round(s.climbM * 10) / 10.0,
            "hr" to if (s.maxHr > 0) linkedMapOf(
                "avg" to s.avgHr, "max" to s.maxHr,
                "zone_s" to s.zoneSeconds.map { Math.round(it) },
                "max_hr" to s.profile.effectiveMaxHr(),
            ) else null,
            "treadmill" to linkedMapOf(
                "avg_speed_kmh" to Math.round(s.avgKmh * 100) / 100.0,
                "max_speed_kmh" to Math.round(s.maxKmh * 100) / 100.0,
                "avg_incline_pct" to Math.round(s.avgGrade * 10) / 10.0,
                "max_incline_pct" to if (s.maxGrade.isInfinite()) 0.0 else Math.round(s.maxGrade * 10) / 10.0,
            ),
            "samples" to linkedMapOf(
                "fields" to listOf("t", "phase", "speed_kmh", "incline_pct", "hr", "distance_m"),
                "phases" to Session.Phase.values().map { it.code },
                "rows" to s.samples.map { r -> listOf(r[0].toLong(), r[1].toInt(), r[2], r[3], r[4].toInt(), r[5].toLong()) },
            ),
        )
        return main
    }

    /** The record as JSON, with the device clock stamped in. */
    fun stamp(json: String, deviceTimeMs: Long): String {
        val m = Json.parse(json).asMap().toMutableMap()
        m["device_time_ms"] = deviceTimeMs
        return Json.write(m)
    }

    /** A one-line summary for the history list, read back from a stored record. */
    data class Summary(val id: String, val personId: String, val personName: String, val program: String, val startedAtMs: Long,
                       val durationS: Long, val distanceM: Long, val kcal: Long, val avgHr: Int?, val simulated: Boolean = false)

    fun summary(json: String): Summary? {
        val m = try { Json.parse(json).asMap() } catch (e: Json.ParseException) { return null }
        val person = m["person"].asMap()
        return Summary(
            id = m["id"].asStr() ?: return null,
            personId = person["id"]?.toString() ?: "",
            personName = person["name"].asStr() ?: "",
            program = m["program"].asMap()["name"].asStr() ?: "",
            startedAtMs = m["started_at_ms"].asDouble()?.toLong() ?: 0,
            durationS = m["duration_s"].asDouble()?.toLong() ?: 0,
            distanceM = m["distance_m"].asDouble()?.toLong() ?: 0,
            kcal = m["calories_kcal"].asDouble()?.toLong() ?: 0,
            avgHr = m["hr"].asMap()["avg"].asDouble()?.toInt(),
            simulated = m["simulated"] == true,
        )
    }
}
