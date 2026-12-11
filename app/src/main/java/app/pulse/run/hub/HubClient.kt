package app.pulse.run.hub

import android.os.Handler
import android.os.Looper
import android.util.Log
import app.pulse.run.Prefs
import app.pulse.run.core.Outbox
import app.pulse.run.core.WorkoutRecord
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Pulse Hub over plain HTTP on the home network. The app always reaches out; the hub never calls in.
 *  - GET  /api/v1/profiles  at startup and every few minutes, cached on the device.
 *  - POST /api/v1/workouts  for each workout in the outbox, oldest first. The hub keys on the record id, so a retry
 *    after a lost reply does no harm; a 409 (already have it) counts as sent.
 */
class HubClient(private val prefs: Prefs, private val outbox: Outbox, private val onChange: () -> Unit) {
    enum class Status { NOT_SET, OK, UNREACHABLE }

    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "pulse-hub").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    @Volatile var status = Status.NOT_SET; private set
    @Volatile var lastError = ""; private set
    @Volatile var pending = 0; private set

    private val periodic = object : Runnable {
        override fun run() { sync(); main.postDelayed(this, PERIOD_MS) }
    }

    fun start() { main.removeCallbacks(periodic); main.post(periodic) }
    fun stop() { main.removeCallbacks(periodic) }

    /** Fetches profiles if due and sends any waiting workouts. Safe to call often. */
    fun sync(forceProfiles: Boolean = false) {
        io.execute {
            pending = outbox.pendingCount()
            val base = prefs.hubUrl
            if (base.isBlank()) { status = Status.NOT_SET; post(); return@execute }
            try {
                if (forceProfiles || System.currentTimeMillis() - prefs.profilesFetchedAt > PROFILES_EVERY_MS) fetchProfiles(base)
                for (f in outbox.pending()) if (!send(base, f)) break
                status = Status.OK
                lastError = ""
            } catch (e: Exception) {
                status = Status.UNREACHABLE
                lastError = e.javaClass.simpleName
                Log.i(TAG, "hub unreachable: $e")
            }
            pending = outbox.pendingCount()
            post()
        }
    }

    private fun post() = main.post(onChange)

    private fun fetchProfiles(base: String) {
        val c = open("$base/api/v1/profiles", "GET")
        try {
            if (c.responseCode != 200) throw java.io.IOException("profiles: HTTP ${c.responseCode}")
            val body = c.inputStream.bufferedReader().readText()
            val book = prefs.profiles
            if (book.mergeHub(body)) {
                prefs.profiles = book
                prefs.profilesFetchedAt = System.currentTimeMillis()
            }
        } finally { c.disconnect() }
    }

    /** Returns false to stop for now (hub refused or a network problem); true to go on to the next file. */
    private fun send(base: String, f: File): Boolean {
        val body = WorkoutRecord.stamp(f.readText(), System.currentTimeMillis()).toByteArray(Charsets.UTF_8)
        val c = open("$base/api/v1/workouts", "POST")
        try {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use { it.write(body) }
            val code = c.responseCode
            return when (code) {
                200, 201, 202, 204, 409 -> { outbox.markSent(f); true }
                400, 422 -> {
                    // The hub can't read this one; keep it in history, move it aside so it doesn't block the rest.
                    Log.w(TAG, "hub rejected ${f.name}: HTTP $code")
                    f.renameTo(File(f.parentFile, f.name + ".rejected"))
                    true
                }
                else -> throw java.io.IOException("workouts: HTTP $code")
            }
        } finally { c.disconnect() }
    }

    private fun open(url: String, method: String): HttpURLConnection {
        val u = URL(if ("://" in url) url else "http://$url")
        val c = u.openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 4000
        c.readTimeout = 10000
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("User-Agent", "pulse-run")
        return c
    }

    companion object {
        private const val TAG = "PulseHub"
        private const val PERIOD_MS = 60_000L
        private const val PROFILES_EVERY_MS = 10 * 60_000L
    }
}
