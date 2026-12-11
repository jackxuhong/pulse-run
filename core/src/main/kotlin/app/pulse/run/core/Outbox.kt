package app.pulse.run.core

import java.io.File

/**
 * Finished workouts on the device, in two folders:
 *  - history/  every saved workout, kept for the history screen (the newest [keep] are kept),
 *  - outbox/   workouts not yet accepted by the hub. A file leaves the outbox only after the hub says it has it.
 *
 * Guest workouts go into history only and never into the outbox, so they are never uploaded. Local-only profiles
 * also stay out of the outbox until they are promoted to the hub.
 */
class Outbox(root: File, private val keep: Int = 1000) {
    val historyDir = File(root, "history").apply { mkdirs() }
    val outboxDir = File(root, "outbox").apply { mkdirs() }

    fun save(id: String, json: String, upload: Boolean) {
        val name = safe(id) + ".json"
        writeAtomic(File(historyDir, name), json)
        if (upload) writeAtomic(File(outboxDir, name), json)
        trim()
    }

    /** Oldest first, so backlog goes up in the order it happened. */
    fun pending(): List<File> = outboxDir.listFiles { f -> f.name.endsWith(".json") }?.sortedBy { it.name.substringAfterLast('-') }
        ?: emptyList()

    fun pendingCount() = pending().size

    fun markSent(f: File) { f.delete() }

    /** Puts workouts of a profile that has just been promoted to the hub into the outbox. Simulator runs stay out. */
    fun queueHistoryFor(personId: String, rewrite: (String) -> String) {
        for (f in history()) {
            val text = f.readText()
            val s = WorkoutRecord.summary(text) ?: continue
            if (s.personId == personId && !s.simulated) writeAtomic(File(outboxDir, f.name), rewrite(text))
        }
    }

    fun history(): List<File> = historyDir.listFiles { f -> f.name.endsWith(".json") }?.sortedByDescending { it.lastModified() }
        ?: emptyList()

    fun delete(id: String) {
        File(historyDir, safe(id) + ".json").delete()
        File(outboxDir, safe(id) + ".json").delete()
    }

    private fun trim() {
        val h = history()
        if (h.size > keep) h.drop(keep).filter { !File(outboxDir, it.name).exists() }.forEach { it.delete() }
    }

    private fun writeAtomic(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    companion object {
        fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9._-]"), "_")
    }
}
