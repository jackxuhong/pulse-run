package app.pulse.run.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface

/** The Pulse palette, shared with Pulse Ride and Pulse Timer: amber on dark slate. */
object Theme {
    const val BG = 0xFF0E1417.toInt()
    const val PANEL = 0xFF172127.toInt()
    const val PANEL_HI = 0xFF1E2A31.toInt()
    const val LINE = 0xFF26333A.toInt()
    const val FG = 0xFFEEF3F4.toInt()
    const val MUTE = 0xFF8798A0.toInt()
    const val ACC = 0xFFFFB547.toInt()
    const val ACC_INK = 0xFF241703.toInt()
    const val OK = 0xFF5FD38D.toInt()
    const val BAD = 0xFFFF6159.toInt()
    const val BLUE = 0xFF4FA3FF.toInt()
    val ZONES = intArrayOf(LINE, 0xFF8AA7B6.toInt(), BLUE, OK, ACC, BAD)

    val sans: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    val bold: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    val numbers: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
}

/** An area that does something when tapped. [repeat] keeps firing while held, for + and - buttons. */
class Hit(val rect: RectF, val repeat: Boolean = false, val action: () -> Unit)

/**
 * Drawing helpers. Every size is in units of [u], one hundredth of the screen's shorter side, and every position is
 * worked out from the screen's actual width and height each frame. Nothing is drawn at a fixed size and scaled, so the
 * layout reflows to any screen without stretching.
 */
class Kit {
    var w = 0f; private set
    var h = 0f; private set
    var u = 1f; private set
    val hits = ArrayList<Hit>()
    var pressed: Hit? = null

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    val text = Paint(Paint.ANTI_ALIAS_FLAG)

    fun resize(width: Int, height: Int) {
        w = width.toFloat(); h = height.toFloat()
        u = minOf(w, h) / 100f
    }

    /** True when the screen is wide enough for side-by-side layouts. */
    val wide get() = w / h > 1.25f

    fun begin(c: Canvas) {
        hits.clear()
        c.drawColor(Theme.BG)
    }

    fun hit(r: RectF, repeat: Boolean = false, action: () -> Unit) { hits += Hit(RectF(r), repeat, action) }

    fun isPressed(r: RectF) = pressed?.rect?.let { it.left == r.left && it.top == r.top && it.right == r.right && it.bottom == r.bottom } == true

    fun rect(c: Canvas, r: RectF, color: Int, radius: Float = 2.2f * u) {
        fill.color = color
        c.drawRoundRect(r, radius, radius, fill)
    }

    fun outline(c: Canvas, r: RectF, color: Int, width: Float = 0.35f * u, radius: Float = 2.2f * u) {
        stroke.color = color; stroke.strokeWidth = width
        c.drawRoundRect(r, radius, radius, stroke)
    }

    fun line(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, color: Int, width: Float = 0.3f * u) {
        stroke.color = color; stroke.strokeWidth = width
        c.drawLine(x1, y1, x2, y2, stroke)
    }

    fun path(c: Canvas, p: Path, color: Int, width: Float) { stroke.color = color; stroke.strokeWidth = width; c.drawPath(p, stroke) }
    fun fillPath(c: Canvas, p: Path, color: Int) { fill.color = color; c.drawPath(p, fill) }
    fun circle(c: Canvas, x: Float, y: Float, r: Float, color: Int) { fill.color = color; c.drawCircle(x, y, r, fill) }

    enum class Align { LEFT, CENTER, RIGHT }

    /** Draws text with its vertical centre at [cy], shrinking it to fit [maxW] if needed. */
    fun label(c: Canvas, s: String, x: Float, cy: Float, size: Float, color: Int, face: Typeface = Theme.sans,
              align: Align = Align.LEFT, maxW: Float = 0f) {
        text.typeface = face
        text.textSize = size
        text.color = color
        if (maxW > 0) {
            val tw = text.measureText(s)
            if (tw > maxW) text.textSize = size * maxW / tw
        }
        text.textAlign = when (align) { Align.LEFT -> Paint.Align.LEFT; Align.CENTER -> Paint.Align.CENTER; Align.RIGHT -> Paint.Align.RIGHT }
        val fm = text.fontMetrics
        c.drawText(s, x, cy - (fm.ascent + fm.descent) / 2, text)
    }

    fun measure(s: String, size: Float, face: Typeface = Theme.sans): Float {
        text.typeface = face; text.textSize = size
        return text.measureText(s)
    }

    /** A button with a label; [primary] is amber with dark text. */
    fun button(c: Canvas, r: RectF, label: String, primary: Boolean = false, enabled: Boolean = true, danger: Boolean = false,
               repeat: Boolean = false, size: Float = 4.2f * u, action: () -> Unit) {
        val down = isPressed(r)
        val bg = when {
            !enabled -> Theme.PANEL
            primary -> if (down) 0xFFE09A30.toInt() else Theme.ACC
            danger -> if (down) 0xFF5A2522.toInt() else 0xFF3A1D1B.toInt()
            else -> if (down) Theme.LINE else Theme.PANEL_HI
        }
        rect(c, r, bg)
        val fg = when { !enabled -> Theme.MUTE; primary -> Theme.ACC_INK; danger -> Theme.BAD; else -> Theme.FG }
        label(c, label, r.centerX(), r.centerY(), size, fg, Theme.medium, Align.CENTER, r.width() - 2 * u)
        if (enabled) hit(r, repeat, action)
    }

    /** A plus or minus drawn as lines, so it is sharp at any size. */
    fun plusMinus(c: Canvas, r: RectF, plus: Boolean, action: () -> Unit) {
        val down = isPressed(r)
        rect(c, r, if (down) Theme.LINE else Theme.PANEL_HI)
        val s = minOf(r.width(), r.height()) * 0.18f
        line(c, r.centerX() - s, r.centerY(), r.centerX() + s, r.centerY(), Theme.FG, 0.8f * u)
        if (plus) line(c, r.centerX(), r.centerY() - s, r.centerX(), r.centerY() + s, Theme.FG, 0.8f * u)
        hit(r, true, action)
    }

    fun gear(c: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        stroke.color = color; stroke.strokeWidth = r * 0.28f
        c.drawCircle(cx, cy, r * 0.55f, stroke)
        for (i in 0 until 8) {
            val a = Math.PI * i / 4
            c.drawLine(cx + (r * 0.75f * Math.cos(a)).toFloat(), cy + (r * 0.75f * Math.sin(a)).toFloat(),
                cx + (r * Math.cos(a)).toFloat(), cy + (r * Math.sin(a)).toFloat(), stroke)
        }
    }

    fun heart(c: Canvas, cx: Float, cy: Float, s: Float, color: Int) {
        val p = Path()
        p.moveTo(cx, cy + s * 0.9f)
        p.cubicTo(cx - s * 1.4f, cy - s * 0.1f, cx - s * 0.7f, cy - s * 1.2f, cx, cy - s * 0.4f)
        p.cubicTo(cx + s * 0.7f, cy - s * 1.2f, cx + s * 1.4f, cy - s * 0.1f, cx, cy + s * 0.9f)
        p.close()
        fillPath(c, p, color)
    }

    fun back(c: Canvas, r: RectF, action: () -> Unit) {
        val down = isPressed(r)
        rect(c, r, if (down) Theme.LINE else Theme.PANEL_HI)
        val s = r.height() * 0.2f
        val p = Path()
        p.moveTo(r.centerX() + s * 0.5f, r.centerY() - s)
        p.lineTo(r.centerX() - s * 0.5f, r.centerY())
        p.lineTo(r.centerX() + s * 0.5f, r.centerY() + s)
        path(c, p, Theme.FG, 0.7f * u)
        hit(r, false, action)
    }

    /** A titled header bar with a back button. Returns the y where content starts. */
    fun header(c: Canvas, title: String, onBack: (() -> Unit)?): Float {
        val hb = 11f * u
        var x = 3f * u
        if (onBack != null) {
            back(c, RectF(x, 2f * u, x + hb - 2f * u, hb), onBack)
            x += hb + 1f * u
        }
        label(c, title, x, 2f * u + (hb - 2f * u) / 2, 5.4f * u, Theme.FG, Theme.bold)
        return hb + 3f * u
    }
}
