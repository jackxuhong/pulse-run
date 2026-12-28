package app.pulse.run.board

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.util.Log
import app.pulse.run.core.BeltControl
import app.pulse.run.core.BeltSense
import app.pulse.run.core.FitPro
import app.pulse.run.core.FitPro.Field

/**
 * Talks to the motor board over USB on a thread of its own. Each cycle it asks [Listener.commands] what to write,
 * sends one frame (a mode change always alone), reads the reply and hands the reading back.
 *
 * Startup: read the board's identity (for unlocking), clear the idle lockout the board powers up with, wake it if it
 * sleeps, and read its speed and incline limits. A SecurityBlock reply at any time triggers an unlock, at most every
 * few seconds. If the board stops answering, the device is closed and opened again.
 */
class UsbBoard(private val ctx: Context, private val listener: Board.Listener) : Board {

    private val usb = ctx.getSystemService(Context.USB_SERVICE) as UsbManager
    @Volatile private var running = false
    private var thread: Thread? = null
    private var conn: UsbDeviceConnection? = null
    private var iface: UsbInterface? = null
    private var epIn: UsbEndpoint? = null
    private var epOut: UsbEndpoint? = null
    private var identity: FitPro.Identity? = null
    private var lastUnlockMs = 0L
    private var permissionAsked = false

    private val reads = listOf(Field.KPH, Field.DISTANCE, Field.KEY_OBJECT, Field.PULSE, Field.WORKOUT_MODE, Field.ACTUAL_KPH, Field.ACTUAL_INCLINE)
    private val sense = BeltSense()
    private var lastLogMs = 0L

    private val permissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { permissionAsked = false }
    }

    override fun start() {
        if (running) return
        running = true
        ctx.registerReceiver(permissionReceiver, IntentFilter(ACTION_PERMISSION))
        thread = Thread({ loop() }, "pulse-board").apply { isDaemon = true; start() }
    }

    override fun stop() {
        running = false
        thread?.interrupt()
        thread = null
        try { ctx.unregisterReceiver(permissionReceiver) } catch (e: Exception) {}
    }

    private fun findDevice(): UsbDevice? = find(usb)

    private fun loop() {
        var reading: BeltControl.Reading? = null
        var silentSinceMs = 0L
        while (running) {
            try {
                if (conn == null) {
                    reading = null
                    if (!open()) { sleep(2000); continue }
                    silentSinceMs = 0
                }
                val now = System.currentTimeMillis()
                val out = listener.commands(reading, now)
                val writes = HashMap<Field, Double>()
                for (c in out.cmds) when (c) {
                    is BeltControl.Cmd.SetMode -> writes[Field.WORKOUT_MODE] = c.mode.toDouble()
                    is BeltControl.Cmd.SetSpeed -> writes[Field.KPH] = c.kph
                    is BeltControl.Cmd.SetGrade -> writes[Field.GRADE] = c.pct
                }
                if (out.events.isNotEmpty()) listener.onEvents(out.events)
                val reply = exchange(FitPro.readWrite(writes, reads))
                if (reply == null) {
                    if (silentSinceMs == 0L) silentSinceMs = now
                    if (now - silentSinceMs > 3000) { close("The motor board stopped answering"); sleep(2000) }
                    continue
                }
                silentSinceMs = 0
                if (FitPro.isSecurityBlock(reply.first, reply.second)) { unlock(); continue }
                val v = FitPro.parse(reply.first, reply.second, reads)
                if (v == null) {
                    // A refused frame (often a mode the board won't take right now) has no data; try again next cycle.
                    sleep(POLL_MS)
                    continue
                }
                val mode = v[Field.WORKOUT_MODE]!!.toInt()
                val kph = sense.kph(mode, v[Field.ACTUAL_KPH]!!, v[Field.KPH]!!, System.currentTimeMillis())
                if (mode == FitPro.Mode.RUNNING && now - lastLogMs >= 5000) {
                    lastLogMs = now
                    Log.i(TAG, "running: board speed ${v[Field.ACTUAL_KPH]}, target ${v[Field.KPH]}, used $kph, distance ${v[Field.DISTANCE]}")
                }
                reading = BeltControl.Reading(
                    mode = mode,
                    actualKph = kph,
                    actualGrade = v[Field.ACTUAL_INCLINE]!!,
                    key = v[Field.KEY_OBJECT]!!.toInt(),
                    pulse = v[Field.PULSE]!!.toInt(),
                    odometerM = v[Field.DISTANCE]!!,
                )
                listener.onReading(reading, System.currentTimeMillis())
                sleep(POLL_MS)
            } catch (e: InterruptedException) {
                break
            } catch (e: Exception) {
                Log.w(TAG, "board loop", e)
                close("Motor board error: ${e.javaClass.simpleName}")
                sleep(2000)
            }
        }
        close("Stopped")
    }

    private fun open(): Boolean {
        val dev = findDevice()
        if (dev == null) { listener.onConnection(false, "Motor board not found"); return false }
        if (!usb.hasPermission(dev)) {
            if (!permissionAsked) {
                permissionAsked = true
                val flags = if (android.os.Build.VERSION.SDK_INT >= 31) 0x02000000 else 0  // FLAG_MUTABLE on newer Android
                usb.requestPermission(dev, PendingIntent.getBroadcast(ctx, 0, Intent(ACTION_PERMISSION).setPackage(ctx.packageName), flags))
            }
            listener.onConnection(false, "Waiting for USB permission")
            return false
        }
        val i = (0 until dev.interfaceCount).map { dev.getInterface(it) }.firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_HID }
            ?: dev.getInterface(0)
        var inEp: UsbEndpoint? = null
        var outEp: UsbEndpoint? = null
        for (e in 0 until i.endpointCount) {
            val ep = i.getEndpoint(e)
            if (ep.type != UsbConstants.USB_ENDPOINT_XFER_INT) continue
            if (ep.direction == UsbConstants.USB_DIR_IN) inEp = ep else outEp = ep
        }
        if (inEp == null || outEp == null) { listener.onConnection(false, "Motor board has no data endpoints"); return false }
        val c = usb.openDevice(dev) ?: run { listener.onConnection(false, "Could not open the motor board"); return false }
        if (!c.claimInterface(i, true)) { c.close(); listener.onConnection(false, "Could not claim the motor board"); return false }
        conn = c; iface = i; epIn = inEp; epOut = outEp
        drain()
        setup()
        listener.onConnection(true, "Motor board connected")
        return true
    }

    private fun setup() {
        identity = readIdentity()
        if (identity?.let { FitPro.needsUnlock(it.softwareVersion) } == true) unlock()
        // Writes that the board may refuse go one at a time, so one refusal can't block the others.
        exchange(FitPro.readWrite(mapOf(Field.IDLE_MODE_LOCKOUT to 0.0), emptyList()))
        val m = exchange(FitPro.readWrite(emptyMap(), listOf(Field.WORKOUT_MODE)))
        val mode = m?.let { FitPro.parse(it.first, it.second, listOf(Field.WORKOUT_MODE)) }?.get(Field.WORKOUT_MODE)?.toInt()
        if (mode == FitPro.Mode.SLEEP || mode == FitPro.Mode.LOCKED) exchange(FitPro.readWrite(mapOf(Field.WORKOUT_MODE to FitPro.Mode.IDLE.toDouble()), emptyList()))
        val lf = listOf(Field.MAX_GRADE, Field.MIN_GRADE, Field.MAX_KPH, Field.MIN_KPH)
        val r = exchange(FitPro.readWrite(emptyMap(), lf))
        val v = r?.let { FitPro.parse(it.first, it.second, lf) }
        listener.onLimits(BeltControl.Limits.fromBoard(v?.get(Field.MIN_KPH), v?.get(Field.MAX_KPH), v?.get(Field.MIN_GRADE), v?.get(Field.MAX_GRADE)))
    }

    private fun readIdentity(): FitPro.Identity? {
        val d = exchange(FitPro.deviceInfoRequest()) ?: return null
        val s = exchange(FitPro.systemInfoRequest()) ?: return null
        val v = exchange(FitPro.versionInfoRequest()) ?: return null
        if (d.second < 10 || s.second < 15 || v.second < 5) return null
        return FitPro.Identity(
            softwareVersion = d.first[4].toInt() and 0xFF,
            serial = FitPro.u32(d.first, 6),
            model = FitPro.u32(s.first, 7),
            partNumber = FitPro.u32(s.first, 11),
            libraryVersion = v.first[4].toInt() and 0xFF,
        )
    }

    private fun unlock() {
        val now = System.currentTimeMillis()
        if (now - lastUnlockMs < 5000) { sleep(POLL_MS); return }
        lastUnlockMs = now
        val id = identity ?: readIdentity().also { identity = it } ?: return
        if (!FitPro.needsUnlock(id.softwareVersion)) return
        val r = exchange(FitPro.verifySecurityRequest(id))
        Log.i(TAG, "unlock: ${r?.let { FitPro.hex(it.first, it.second) } ?: "no reply"}")
    }

    /** Sends one frame, padded to a full report, and waits for the reply. Returns the buffer and its length. */
    private fun exchange(frame: ByteArray): Pair<ByteArray, Int>? {
        val c = conn ?: return null
        val out = ByteArray(FitPro.MAX_FRAME)
        frame.copyInto(out)
        if (c.bulkTransfer(epOut, out, out.size, IO_TIMEOUT_MS) < 0) return null
        val buf = ByteArray(FitPro.MAX_FRAME)
        val deadline = System.currentTimeMillis() + IO_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val n = c.bulkTransfer(epIn, buf, buf.size, IO_TIMEOUT_MS)
            if (n <= 0) return null
            // Skip stray reports that don't answer this command.
            if (buf[2] == frame[2] && FitPro.isValid(buf, n)) return buf to n
        }
        return null
    }

    private fun drain() {
        val c = conn ?: return
        val buf = ByteArray(FitPro.MAX_FRAME)
        repeat(8) { if (c.bulkTransfer(epIn, buf, buf.size, 30) <= 0) return }
    }

    private fun close(why: String) {
        val c = conn ?: return
        try { iface?.let { c.releaseInterface(it) } } catch (e: Exception) {}
        try { c.close() } catch (e: Exception) {}
        conn = null
        listener.onConnection(false, why)
    }

    private fun sleep(ms: Long) { try { Thread.sleep(ms) } catch (e: InterruptedException) { running = false } }

    companion object {
        /** True when a motor board is plugged in, whether or not the app may open it yet. */
        fun isPlugged(ctx: Context): Boolean = try {
            find(ctx.getSystemService(Context.USB_SERVICE) as UsbManager) != null
        } catch (e: Exception) { false }

        private fun find(usb: UsbManager): UsbDevice? = usb.deviceList.values.firstOrNull { it.vendorId == VID && it.productId == PID }

        const val VID = 0x213C
        const val PID = 0x0002
        const val POLL_MS = 200L
        const val IO_TIMEOUT_MS = 1000
        private const val TAG = "PulseBoard"
        private const val ACTION_PERMISSION = "app.pulse.run.USB_PERMISSION"
    }
}
