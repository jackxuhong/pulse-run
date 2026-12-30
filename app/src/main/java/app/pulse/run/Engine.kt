package app.pulse.run

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.pulse.run.ble.FtmsServer
import app.pulse.run.ble.HrStrap
import app.pulse.run.board.Board
import app.pulse.run.board.SimBoard
import app.pulse.run.board.UsbBoard
import app.pulse.run.core.BeltControl
import app.pulse.run.core.Json
import app.pulse.run.core.Outbox
import app.pulse.run.core.Profile
import app.pulse.run.core.Program
import app.pulse.run.core.Session
import app.pulse.run.core.SimTreadmill
import app.pulse.run.core.TreadmillChooser
import app.pulse.run.core.WorkoutRecord
import app.pulse.run.hub.HubClient
import app.pulse.run.hub.LivePublisher
import java.io.File

/**
 * The running app: one workout at a time, the motor board, heart rate, and the links to the hub. Everything here runs
 * on the main thread except the board loop, which reaches the belt rules through [boardListener] under a lock.
 */
class Engine(private val ctx: Context) {
    enum class State { IDLE, READY, RUNNING, PAUSED, STOP_ASK, FINISHED }

    val prefs = Prefs(ctx)
    val outbox = Outbox(File(ctx.filesDir, "workouts"))
    val routesDir = File(ctx.filesDir, "routes").apply { mkdirs() }
    val belt = BeltControl()
    private val lock = Any()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = ArrayList<() -> Unit>()

    var state = State.IDLE; private set
    var session: Session? = null; private set
    var lastSaved: Session? = null; private set
    var lastSavedUploads = false; private set
    var person: Profile = Profile.GUEST

    // Board state, written by the board thread.
    @Volatile var boardConnected = false; private set
    @Volatile var boardDetail = "Looking for the motor board"; private set
    @Volatile var reading: BeltControl.Reading? = null; private set

    var safetyAlert = false; private set
    var runawayAlert = false; private set
    /** Seconds left before an unanswered stop question stops the belt, or 0 once it has stopped. */
    var stopAskLeft = 0; private set
    private var stopAskBeltStopped = false
    private var resumeKmh = 0.0
    var inclineOffset = 0.0; private set

    val hr = HrStrap(ctx) { changed() }
    val ftms = FtmsServer(ctx)
    val hub = HubClient(prefs, outbox) { reloadProfiles(); changed() }
    val live = LivePublisher()

    // The treadmill in use: the motor board or the simulator, picked by [chooser] and checked every second.
    private var chooser = TreadmillChooser(prefs.treadmillSource, System.currentTimeMillis())
    private var board: Board? = null
    @Volatile private var boardGen = 0
    /** The simulator, while it is the treadmill in use; null otherwise. */
    @Volatile var simulator: SimTreadmill? = null; private set
    val usingSimulator get() = simulator != null
    /** True when a motor board is plugged in, whether or not it is the one in use. */
    var boardPlugged = false; private set
    private var sessionSimulated = false
    var lastSavedSimulated = false; private set

    var profiles = prefs.profiles; private set

    fun addListener(l: () -> Unit) { listeners += l }
    fun changed() { listeners.forEach { it() } }

    fun startServices() {
        reloadProfiles()
        profiles.find(prefs.lastPerson)?.let { person = it }
        chooser = TreadmillChooser(prefs.treadmillSource, System.currentTimeMillis())
        checkTreadmill()
        if (prefs.ftmsEnabled) ftms.start()
        configureLive()
        hub.start()
        hub.sync(forceProfiles = true)
        main.removeCallbacks(ticker)
        main.post(ticker)
    }

    fun stopServices() {
        main.removeCallbacks(ticker)
        synchronized(lock) { belt.pause() }
        board?.stop()
        board = null
        simulator = null
        boardGen++
        hr.disconnect()
        ftms.stop()
        hub.stop()
        live.close()
    }

    fun configureLive() = live.configure(prefs.hubHost(), prefs.mqttPort, prefs.device, prefs.mqttEnabled)

    fun reloadProfiles() {
        profiles = prefs.profiles
        // Keep the chosen person in step with the hub (an edited weight, say); fall back to Guest if they're gone.
        if (!person.isGuest) person = profiles.find(person.id) ?: Profile.GUEST
    }

    fun choosePerson(p: Profile) {
        if (state == State.RUNNING || state == State.PAUSED || state == State.STOP_ASK) return
        person = p
        prefs.lastPerson = p.id
        changed()
    }

    // ---- workout flow

    fun prepare(program: Program) {
        if (state == State.RUNNING || state == State.PAUSED || state == State.STOP_ASK) return
        session = Session(person, program, prefs.device, System.currentTimeMillis(), prefs.sessionSettings())
        inclineOffset = 0.0
        state = State.READY
        changed()
    }

    fun cancelReady() {
        if (state == State.READY || state == State.FINISHED) { session = null; state = State.IDLE; changed() }
    }

    /** The explicit start: on-screen Start or the console's START key. */
    fun start() {
        val s = session ?: return
        if (state != State.READY) return
        val kmh = s.autoSpeed(0.0) ?: s.settings.easyKmh.coerceAtMost(s.settings.warmupKmh + 1.0)
        val ok = synchronized(lock) { belt.start(kmh) }
        if (!ok) { changed(); return }
        // The workout begins now, not when it was chosen.
        session = Session(s.profile, s.program, s.device, System.currentTimeMillis(), s.settings)
        sessionSimulated = usingSimulator
        state = State.RUNNING
        lastTickMs = 0
        changed()
    }

    fun pause() {
        if (state != State.RUNNING && state != State.STOP_ASK) return
        resumeKmh = synchronized(lock) { belt.wantKph.also { belt.pause() } }
        state = State.PAUSED
        stopAskLeft = 0
        changed()
    }

    fun resume() {
        if (state != State.PAUSED && state != State.STOP_ASK) return
        val kmh = if (state == State.STOP_ASK && !stopAskBeltStopped) resumeKmh else resumeKmh.coerceAtLeast(1.0)
        val ok = synchronized(lock) { if (stopAskBeltStopped || state == State.PAUSED) belt.start(kmh) else { belt.setSpeed(kmh); true } }
        if (!ok) { changed(); return }
        state = State.RUNNING
        stopAskLeft = 0
        changed()
    }

    /**
     * The on-screen Stop: slow to cool-down pace and ask Resume, Cool down or End. A second Stop, or no answer within
     * a minute, stops the belt.
     */
    fun requestStop() {
        when (state) {
            State.RUNNING -> {
                val s = session ?: return
                resumeKmh = synchronized(lock) { belt.wantKph }
                synchronized(lock) { belt.setSpeed(minOf(belt.wantKph, s.settings.cooldownFloorKmh)) }
                stopAskBeltStopped = false
                stopAskLeft = 60
                state = State.STOP_ASK
            }
            State.STOP_ASK -> stopBeltForQuestion()
            State.READY -> cancelReady()
            else -> {}
        }
        changed()
    }

    private fun stopBeltForQuestion() {
        synchronized(lock) { belt.pause() }
        stopAskBeltStopped = true
        stopAskLeft = 0
    }

    fun coolDown() {
        val s = session ?: return
        if (state != State.RUNNING && state != State.STOP_ASK && state != State.PAUSED) return
        val now = reading?.actualKph ?: 0.0
        s.startCooldown(if (now > 0.5) now else resumeKmh)
        if (s.isFinished) { finish(); return }
        val kmh = s.autoSpeed(if (now > 0.5) now else resumeKmh) ?: s.settings.cooldownFloorKmh
        val ok = synchronized(lock) { if (state == State.RUNNING || (state == State.STOP_ASK && !stopAskBeltStopped)) { belt.setSpeed(kmh); true } else belt.start(kmh) }
        if (ok) state = State.RUNNING
        stopAskLeft = 0
        changed()
    }

    fun end() {
        val s = session ?: return
        if (state == State.READY) { cancelReady(); return }
        if (state == State.IDLE || state == State.FINISHED) return
        s.end()
        finish()
    }

    fun skipWarmup() { session?.skipWarmup(); changed() }

    fun nudgeSpeed(deltaKmh: Double) {
        if (state != State.RUNNING) return
        synchronized(lock) { belt.setSpeed(belt.wantKph + deltaKmh) }
        changed()
    }

    fun nudgeIncline(delta: Double) {
        if (state != State.RUNNING && state != State.PAUSED) return
        val s = session
        if (s?.target() != null) inclineOffset = (inclineOffset + delta).coerceIn(-6.0, 6.0)
        else synchronized(lock) { belt.setGrade(belt.wantGrade + delta) }
        applyTarget()
        changed()
    }

    private fun applyTarget() {
        val t = session?.target() ?: return
        synchronized(lock) { belt.setGrade(t.inclinePct + inclineOffset) }
    }

    private fun finish() {
        val s = session ?: return
        synchronized(lock) { belt.pause(); belt.setGrade(0.0) }
        state = State.FINISHED
        stopAskLeft = 0
        if (s.isWorthSaving()) {
            // Runs on the simulator are kept here and marked, and only go to the hub when that is switched on.
            val upload = !s.profile.isGuest && !s.profile.local && (!sessionSimulated || prefs.simRunsToHub)
            outbox.save(WorkoutRecord.id(s.device, s.startedAtMs), Json.write(WorkoutRecord.build(s, appVersion(), sessionSimulated)), upload)
            lastSavedUploads = upload
            lastSavedSimulated = sessionSimulated
            lastSaved = s
            if (upload) hub.sync()
        } else {
            lastSaved = null
        }
        publishLive()
        changed()
    }

    fun appVersion(): String = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?" } catch (e: Exception) { "?" }

    // ---- once a second

    private var lastTickMs = 0L
    private var lastOdometerM = -1.0
    private var tickCount = 0
    private var stoppedS = 0.0

    private val ticker = object : Runnable {
        override fun run() {
            tick()
            main.postDelayed(this, 1000)
        }
    }

    val heartRate: Int get() = hr.bpm.takeIf { it > 0 } ?: reading?.pulse?.takeIf { it in 30..240 } ?: 0

    private fun tick() {
        val now = System.currentTimeMillis()
        val dt = if (lastTickMs == 0L) 1.0 else (now - lastTickMs) / 1000.0
        lastTickMs = now
        tickCount++
        checkTreadmill()
        useStrap(dt)
        val r = reading
        val s = session
        // Metres since the last tick, by the board's counter. It goes back to 0 now and then; that isn't distance.
        val odo = r?.odometerM ?: -1.0
        val metres = if (odo < 0) null else if (lastOdometerM < 0) 0.0 else (odo - lastOdometerM).takeIf { it in 0.0..(7 * dt + 3) } ?: 0.0
        lastOdometerM = odo
        if (s != null && usingSimulator && (state == State.RUNNING || state == State.STOP_ASK || state == State.PAUSED)) sessionSimulated = true

        if (s != null && (state == State.RUNNING || state == State.STOP_ASK || state == State.PAUSED)) {
            val moving = (r?.actualKph ?: 0.0) > 0.3 && r?.mode == app.pulse.run.core.FitPro.Mode.RUNNING
            val phaseChanged = s.tick(dt, if (moving) r!!.actualKph else 0.0, r?.actualGrade ?: 0.0, heartRate, moving || (state == State.RUNNING && !boardConnected), metres)
            if (state == State.RUNNING) {
                applyTarget()
                if (s.phase == Session.Phase.COOLDOWN) {
                    val cur = synchronized(lock) { belt.wantKph }
                    s.autoSpeed(cur)?.let { a -> synchronized(lock) { belt.setSpeed(a); belt.setGrade(0.0) } }
                }
                if (phaseChanged && s.phase == Session.Phase.MAIN && s.target() == null) synchronized(lock) { belt.setGrade(0.0) }
            }
            if (s.isFinished) finish()
            if (state == State.STOP_ASK && !stopAskBeltStopped) {
                stopAskLeft--
                if (stopAskLeft <= 0) stopBeltForQuestion()
            }
        }
        if (runawayAlert && (r == null || !synchronized(lock) { belt.runawayActive })) runawayAlert = false

        if (prefs.ftmsEnabled && s != null && state != State.IDLE) {
            ftms.publish(r?.actualKph ?: 0.0, s.totalDistanceM, r?.actualGrade ?: 0.0, heartRate, s.activeSeconds.toInt())
        }
        if (tickCount % 2 == 0) publishLive()
        changed()
    }

    /**
     * The strap is ours only during a workout, so other apps can have it the rest of the time. A workout left paused
     * for [STRAP_LET_GO_S] counts as walked away from; the strap comes back when it goes on.
     */
    private fun useStrap(dt: Double) {
        val stopped = state == State.PAUSED || (state == State.STOP_ASK && stopAskBeltStopped)
        stoppedS = if (stopped) stoppedS + dt else 0.0
        val wanted = state == State.RUNNING || state == State.STOP_ASK || state == State.PAUSED
        hr.use(if (wanted && stoppedS < STRAP_LET_GO_S) prefs.hrStrapAddress else "")
    }

    private fun publishLive() {
        val s = session
        val r = reading
        live.publish(linkedMapOf(
            "state" to state.name.lowercase(),
            "person" to if (state == State.IDLE) "" else s?.profile?.name ?: "",
            "phase" to (s?.phase?.code ?: ""),
            "program" to (s?.program?.name ?: ""),
            "speed_kmh" to Math.round((r?.actualKph ?: 0.0) * 10) / 10.0,
            "incline_pct" to Math.round((r?.actualGrade ?: 0.0) * 10) / 10.0,
            "hr" to heartRate,
            "distance_m" to Math.round(s?.distanceM ?: 0.0),
            "elapsed_s" to Math.round(s?.mainSeconds ?: 0.0),
            "calories_kcal" to Math.round(s?.kcal ?: 0.0),
        ))
    }

    // ---- console keys and safety events

    private fun onEvents(events: List<BeltControl.Event>) {
        for (e in events) when (e) {
            BeltControl.Event.KEY_STOP -> when (state) {
                // The board has already paused the belt; ask what next.
                State.RUNNING, State.STOP_ASK -> {
                    if (state == State.RUNNING) resumeKmh = synchronized(lock) { belt.wantKph }
                    stopAskBeltStopped = true; stopAskLeft = 0; state = State.STOP_ASK
                }
                State.PAUSED -> end()
                State.READY -> cancelReady()
                else -> {}
            }
            BeltControl.Event.KEY_START -> when (state) {
                State.READY -> start()
                State.PAUSED, State.STOP_ASK -> resume()
                State.IDLE, State.FINISHED -> { prepare(Program.FreeRun); start() }
                else -> {}
            }
            BeltControl.Event.SAFETY_KEY_OUT -> {
                safetyAlert = true
                if (state == State.RUNNING || state == State.STOP_ASK) {
                    resumeKmh = synchronized(lock) { belt.wantKph }
                    state = State.PAUSED
                }
            }
            BeltControl.Event.SAFETY_KEY_BACK -> safetyAlert = false
            BeltControl.Event.RUNAWAY -> runawayAlert = true
        }
        changed()
    }

    // ---- which treadmill

    /**
     * Picks the treadmill to drive and switches when the choice changes. With the setting on Auto, a motor board
     * that is plugged in always wins over the simulator.
     */
    private fun checkTreadmill() {
        boardPlugged = UsbBoard.isPlugged(ctx)
        val use = chooser.decide(boardPlugged, System.currentTimeMillis())
        val current = when {
            board == null -> null
            simulator != null -> TreadmillChooser.Use.SIMULATOR
            else -> TreadmillChooser.Use.BOARD
        }
        if (use != current) switchTo(use)
    }

    private fun switchTo(use: TreadmillChooser.Use) {
        // Never carry a moving belt across: pause the workout, and forget everything the old treadmill was told, so the
        // new one only moves after an explicit Resume or Start.
        if (state == State.RUNNING || state == State.STOP_ASK) pause()
        board?.stop()
        boardGen++
        reading = null
        boardConnected = false
        synchronized(lock) { belt.pause(); belt.resync(); belt.setLimits(BeltControl.Limits.DEFAULT) }
        val listener = boardListener(boardGen)
        if (use == TreadmillChooser.Use.SIMULATOR) {
            val sim = SimTreadmill(System.currentTimeMillis())
            simulator = sim
            board = SimBoard(sim, listener)
            boardDetail = "Simulated treadmill"
        } else {
            simulator = null
            board = UsbBoard(ctx, listener)
            boardDetail = "Looking for the motor board"
        }
        board?.start()
        changed()
    }

    /** The Treadmill setting. Not changed during a workout; returns false then. */
    fun setTreadmillSource(source: TreadmillChooser.Source): Boolean {
        if (state == State.RUNNING || state == State.PAUSED || state == State.STOP_ASK) return false
        prefs.treadmillSource = source
        chooser = TreadmillChooser(source, System.currentTimeMillis())
        checkTreadmill()
        changed()
        return true
    }

    /** Callbacks from one board; [gen] lets the callbacks of a board that has been switched away be ignored. */
    private fun boardListener(gen: Int) = object : Board.Listener {
        private val current get() = gen == boardGen
        override fun commands(reading: BeltControl.Reading?, nowMs: Long): BeltControl.Output {
            if (reading == null || !current) return BeltControl.Output(emptyList(), emptyList())
            val active = state == State.RUNNING || state == State.STOP_ASK
            return synchronized(lock) { belt.tick(reading, nowMs, active) }
        }
        override fun onReading(reading: BeltControl.Reading, nowMs: Long) { if (current) this@Engine.reading = reading }
        override fun onLimits(limits: BeltControl.Limits) { if (current) synchronized(lock) { belt.setLimits(limits) } }
        override fun onConnection(connected: Boolean, detail: String) {
            if (!current) return
            boardConnected = connected
            boardDetail = detail
            if (!connected) { reading = null; synchronized(lock) { belt.resync() } }
            main.post { if (current && !connected && state == State.RUNNING) pause(); changed() }
        }
        override fun onEvents(events: List<BeltControl.Event>) { main.post { if (current) this@Engine.onEvents(events) } }
    }

    private companion object {
        const val STRAP_LET_GO_S = 120.0
    }
}
