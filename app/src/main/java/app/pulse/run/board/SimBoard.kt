package app.pulse.run.board

import app.pulse.run.core.SimTreadmill

/**
 * Runs [SimTreadmill] in place of the motor board, on a thread of its own and at the same pace as [UsbBoard], so
 * the rest of the app can't tell the difference (apart from the badge that says so).
 */
class SimBoard(val sim: SimTreadmill, private val listener: Board.Listener) : Board {
    @Volatile private var running = false
    private var thread: Thread? = null

    override fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "pulse-sim").apply { isDaemon = true; start() }
    }

    override fun stop() {
        running = false
        thread?.interrupt()
        thread = null
    }

    private fun loop() {
        listener.onLimits(sim.limits)
        listener.onConnection(true, "Simulated treadmill")
        var last = System.currentTimeMillis()
        var reading = sim.read()
        listener.onReading(reading, last)
        try {
            while (running) {
                val now = System.currentTimeMillis()
                val out = listener.commands(reading, now)
                if (out.events.isNotEmpty()) listener.onEvents(out.events)
                sim.apply(out.cmds)
                sim.step((now - last) / 1000.0)
                last = now
                reading = sim.read()
                listener.onReading(reading, now)
                Thread.sleep(UsbBoard.POLL_MS)
            }
        } catch (e: InterruptedException) {
            // stopped
        }
        listener.onConnection(false, "Simulator stopped")
    }
}
