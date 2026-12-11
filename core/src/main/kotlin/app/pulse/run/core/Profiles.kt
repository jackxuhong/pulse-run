package app.pulse.run.core

/**
 * A person who runs on the treadmill. Profiles come from Pulse Hub and are cached on the device, so the app works
 * offline. A profile made on the device stays local ([local] = true) until it is promoted to the hub; the hub never
 * hears about it on its own. The guest profile is never uploaded.
 */
data class Profile(
    val id: String,
    val name: String,
    val age: Int? = null,
    val weightKg: Double? = null,
    val sex: Sex = Sex.UNSPECIFIED,
    val maxHr: Int? = null,
    val local: Boolean = false,
) {
    enum class Sex { MALE, FEMALE, UNSPECIFIED }

    val isGuest get() = id == GUEST_ID

    /** Heart-rate max for zones: the stored one, or 220 minus age, or a cautious default. */
    fun effectiveMaxHr(): Int = maxHr ?: age?.let { 220 - it } ?: 185

    /** Weight for calorie estimates when none is set. */
    fun effectiveWeightKg(): Double = weightKg ?: 75.0

    fun toJson(): Map<String, Any?> = linkedMapOf(
        "id" to id, "name" to name, "age" to age, "weight_kg" to weightKg,
        "sex" to sex.name.lowercase(), "max_hr" to maxHr, "local" to local,
    )

    companion object {
        const val GUEST_ID = "guest"
        val GUEST = Profile(GUEST_ID, "Guest", local = true)

        fun fromJson(o: Map<String, Any?>, local: Boolean = false): Profile? {
            val id = o["id"]?.toString()?.takeIf { it.isNotBlank() } ?: return null
            val name = o["name"].asStr()?.takeIf { it.isNotBlank() } ?: return null
            val sex = when (o["sex"].asStr()?.lowercase()) {
                "male", "m" -> Sex.MALE; "female", "f" -> Sex.FEMALE; else -> Sex.UNSPECIFIED
            }
            return Profile(
                id = id, name = name,
                age = o["age"].asDouble()?.toInt()?.takeIf { it in 5..110 },
                weightKg = o["weight_kg"].asDouble()?.takeIf { it in 20.0..300.0 },
                sex = sex,
                maxHr = o["max_hr"].asDouble()?.toInt()?.takeIf { it in 100..230 },
                local = (o["local"] as? Boolean) ?: local,
            )
        }
    }
}

/**
 * The device's list of people: the hub's profiles as last downloaded, plus local ones. Merging a fresh hub list
 * replaces every hub profile and keeps local ones untouched. Only the fields the app needs are kept, so the hub's
 * other details (such as email) never land on the device.
 */
class ProfileBook(hub: List<Profile> = emptyList(), localOnly: List<Profile> = emptyList()) {
    var hub: List<Profile> = hub; private set
    var localOnly: List<Profile> = localOnly.map { it.copy(local = true) }; private set

    val all: List<Profile> get() = hub + localOnly

    fun find(id: String): Profile? = if (id == Profile.GUEST_ID) Profile.GUEST else all.firstOrNull { it.id == id }

    /** Takes the body of GET /api/v1/profiles: {"profiles":[...]} or a bare array. Returns false if it is unusable. */
    fun mergeHub(body: String): Boolean {
        val parsed = try { Json.parse(body) } catch (e: Json.ParseException) { return false }
        val list = (parsed as? List<*>) ?: parsed.asMap()["profiles"] as? List<*> ?: return false
        hub = list.mapNotNull { Profile.fromJson(it.asMap(), local = false) }.filter { !it.isGuest }
        return true
    }

    fun addLocal(name: String, age: Int?, weightKg: Double?, sex: Profile.Sex): Profile {
        val p = Profile("local-" + System.currentTimeMillis().toString(36), name.trim(), age, weightKg, sex, local = true)
        localOnly = localOnly + p
        return p
    }

    fun updateLocal(p: Profile) { localOnly = localOnly.map { if (it.id == p.id) p.copy(local = true) else it } }
    fun removeLocal(id: String) { localOnly = localOnly.filter { it.id != id } }

    fun toJson(): String = Json.write(linkedMapOf("hub" to hub.map { it.toJson() }, "local" to localOnly.map { it.toJson() }))

    companion object {
        fun fromJson(text: String?): ProfileBook {
            if (text.isNullOrBlank()) return ProfileBook()
            val o = try { Json.parse(text).asMap() } catch (e: Json.ParseException) { return ProfileBook() }
            return ProfileBook(
                o["hub"].asList().mapNotNull { Profile.fromJson(it.asMap(), false) },
                o["local"].asList().mapNotNull { Profile.fromJson(it.asMap(), true) },
            )
        }
    }
}
