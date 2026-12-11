package app.pulse.run.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import app.pulse.run.Engine

/** Things only the activity can do: dialogs, the file picker and permission prompts. */
interface Host {
    fun askText(title: String, initial: String, numeric: Boolean, done: (String) -> Unit)
    fun choose(title: String, items: List<String>, done: (Int) -> Unit)
    fun confirm(title: String, message: String, yes: String, done: () -> Unit)
    fun pickGpx()
    fun ensureBluetoothScanPermission(then: () -> Unit)
}

abstract class Screen(val v: PulseView) {
    val e: Engine get() = v.engine
    val k: Kit get() = v.kit
    abstract fun draw(c: Canvas)
    open fun onShow() {}
}

/** The whole interface: one view that draws the current screen and routes taps to it. */
@SuppressLint("ViewConstructor")
class PulseView(ctx: Context, val engine: Engine, val host: Host) : View(ctx) {
    val kit = Kit()
    private val stack = ArrayList<Screen>()
    private val main = Handler(Looper.getMainLooper())

    val home = HomeScreen(this)
    val workout = WorkoutScreen(this)
    val summary = SummaryScreen(this)

    init {
        stack += home
        engine.addListener { followEngine(); invalidate() }
        isHapticFeedbackEnabled = true
    }

    val current get() = stack.last()

    fun open(s: Screen) { stack += s; s.onShow(); invalidate() }
    fun back() { if (stack.size > 1) stack.removeAt(stack.size - 1); current.onShow(); invalidate() }
    fun home() { while (stack.size > 1) stack.removeAt(stack.size - 1); current.onShow(); invalidate() }

    /** Shows the workout while one is set up or running, and its summary when it ends. */
    private fun followEngine() {
        // The simulator's panel may sit over a workout, so it can be used mid-run.
        val simOverWorkout = current is SimulatorScreen && workout in stack
        when (engine.state) {
            Engine.State.READY, Engine.State.RUNNING, Engine.State.PAUSED, Engine.State.STOP_ASK ->
                if (current !== workout && !simOverWorkout) { home(); open(workout) }
            Engine.State.FINISHED -> if (workout in stack) { home(); open(summary) }
            Engine.State.IDLE -> if (workout in stack) home()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { kit.resize(w, h) }

    override fun onDraw(c: Canvas) {
        if (kit.w == 0f) kit.resize(width, height)
        kit.begin(c)
        current.draw(c)
    }

    private var repeatHit: Hit? = null
    private val repeater = object : Runnable {
        override fun run() {
            val h = repeatHit ?: return
            h.action()
            invalidate()
            main.postDelayed(this, 120)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val h = kit.hits.lastOrNull { it.rect.contains(ev.x, ev.y) }
                kit.pressed = h
                if (h != null && h.repeat) {
                    h.action()
                    repeatHit = h
                    main.postDelayed(repeater, 450)
                    performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val p = kit.pressed
                if (p != null && !p.rect.contains(ev.x, ev.y)) { kit.pressed = null; stopRepeat(); invalidate() }
            }
            MotionEvent.ACTION_UP -> {
                val p = kit.pressed
                kit.pressed = null
                val wasRepeat = repeatHit != null
                stopRepeat()
                if (p != null && !wasRepeat && p.rect.contains(ev.x, ev.y)) {
                    performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    p.action()
                }
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { kit.pressed = null; stopRepeat(); invalidate() }
        }
        return true
    }

    private fun stopRepeat() { repeatHit = null; main.removeCallbacks(repeater) }

    fun onBackPressed(): Boolean {
        if (current === workout) return true  // leave a workout with its own buttons only
        if (stack.size > 1) { back(); return true }
        return false
    }
}
