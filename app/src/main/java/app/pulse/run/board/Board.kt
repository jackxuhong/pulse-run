package app.pulse.run.board

import app.pulse.run.core.BeltControl

/** A treadmill the app can drive: the real motor board over USB, or the simulator. Both report through [Listener]. */
interface Board {
    interface Listener {
        /** Called on the board thread. Must be quick. */
        fun commands(reading: BeltControl.Reading?, nowMs: Long): BeltControl.Output
        fun onReading(reading: BeltControl.Reading, nowMs: Long)
        fun onLimits(limits: BeltControl.Limits)
        fun onConnection(connected: Boolean, detail: String)
        fun onEvents(events: List<BeltControl.Event>)
    }

    fun start()
    fun stop()
}
