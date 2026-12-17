package com.phoneagent.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import com.phoneagent.core.AgentHub
import com.phoneagent.core.SiriState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.random.Random
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Siri-style layered waves. Height follows the microphone level while listening. */
class WaveView(context: Context) : View(context) {

    var state: SiriState = SiriState.LISTENING

    private val paints = Array(4) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (3.2f - it * 0.5f) * context.resources.displayMetrics.density
            strokeCap = Paint.Cap.ROUND
        }
    }
    private val path = Path()
    private var amp = 0.1f
    private var phase = 0f
    private var last = SystemClock.uptimeMillis()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val shader = LinearGradient(
            0f, 0f, w.toFloat(), 0f,
            intArrayOf(0xFF38BDF8.toInt(), 0xFF17789A.toInt(), 0xFF27D3FF.toInt(), 0xFFEC4899.toInt()),
            null, Shader.TileMode.CLAMP
        )
        paints.forEach { it.shader = shader }
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = (now - last).coerceIn(1, 64) / 1000f
        last = now
        val t = now / 1000f
        val target = when (state) {
            SiriState.LISTENING -> 0.10f + AgentHub.micLevel.value * 0.9f
            SiriState.THINKING -> 0.22f + 0.08f * sin(t * 6f)
            SiriState.SPEAKING -> 0.38f + 0.28f * abs(sin(t * 5.3f)) * (0.6f + 0.4f * sin(t * 2.1f))
            else -> 0.05f
        }
        amp += (target - amp) * 0.22f
        phase += dt * when (state) {
            SiriState.THINKING -> 9f
            SiriState.SPEAKING -> 7f
            else -> 4.5f
        }
        val w = width.toFloat()
        val h = height.toFloat()
        val mid = h / 2f
        for ((i, p) in paints.withIndex()) {
            path.reset()
            val freq = 1.3f + i * 0.6f
            val ph = phase * (1f + i * 0.35f) + i * 1.9f
            val a = amp * h * 0.46f * (1f - i * 0.2f)
            var x = 0f
            while (x <= w) {
                val env = sin(PI * x / w).toFloat()
                val y = mid + sin(x / w * 2f * PI.toFloat() * freq + ph) * a * env
                if (x == 0f) path.moveTo(x, y) else path.lineTo(x, y)
                x += 5f
            }
            p.alpha = 255 - i * 60
            canvas.drawPath(path, p)
        }
        postInvalidateOnAnimation()
    }
}

/** The floating bubble: a jelly character with random limbs, moods, and idle antics. */
class JellyView(context: Context) : View(context) {

    enum class Mode { IDLE, LISTENING, THINKING, SPEAKING }
    enum class Mood { NONE, HAPPY, SURPRISED, SAD, DIZZY, CLIMBING }

    var mode: Mode = Mode.IDLE
        set(v) {
            if (field != v) {
                if (v == Mode.IDLE) flash(Mood.HAPPY, 1800)
                field = v
                wake()
            }
        }

    /** Squash and stretch set by the physics, -0.3..0.3. */
    var stretch: Float = 0f

    private var mood = Mood.NONE
    private var moodUntil = 0L
    private var lastActive = SystemClock.uptimeMillis()

    private var limbMask = 0
    private var limbStart = 0L
    private var limbDur = 1400L
    private var nextLimb = SystemClock.uptimeMillis() + 2500L

    private val d = context.resources.displayMetrics.density
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFakeBoldText = true; textAlign = Paint.Align.CENTER }
    private val rect = RectF()
    private val path = Path()
    private val dark = 0xFF1B1233.toInt()
    private val limbColor = 0xFF9A6BFF.toInt()
    private val baseAngle = floatArrayOf(215f, 325f, 105f, 75f)

    fun flash(m: Mood, ms: Long) {
        mood = m
        moodUntil = SystemClock.uptimeMillis() + ms
        wake()
    }

    fun wake() {
        lastActive = SystemClock.uptimeMillis()
    }

    private fun limb(c: Canvas, slot: Int, ext: Float, ang: Float, bl: Float, br: Float, bb: Float, cx: Float, h: Float) {
        if (ext <= 0.03f) return
        val w = width.toFloat()
        val sx = when (slot) { 0 -> bl; 1 -> br; 2 -> cx - w * 0.12f; else -> cx + w * 0.12f }
        val sy = if (slot < 2) h * 0.55f else bb - 2f * d
        val len = (if (slot < 2) 13f else 12f) * d * ext
        val r = Math.toRadians(ang.toDouble())
        val ex = sx + cos(r).toFloat() * len
        val ey = sy + sin(r).toFloat() * len
        line.color = limbColor
        line.strokeWidth = 3.4f * d
        c.drawLine(sx, sy, ex, ey, line)
        fill.shader = null
        fill.color = 0xFFC9A8FF.toInt()
        c.drawCircle(ex, ey, 2.6f * d, fill)
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val t = now / 1000f
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f

        if (mood != Mood.NONE && now > moodUntil) mood = Mood.NONE
        val sleeping = mood == Mood.NONE && mode == Mode.IDLE && now - lastActive > 30_000L
        val eff = mood

        // random limbs
        if (limbMask == 0 && now >= nextLimb && !sleeping) {
            limbMask = Random.nextInt(1, 16)
            limbStart = now
            limbDur = 1000L + Random.nextLong(1300L)
        } else if (limbMask != 0 && now - limbStart > limbDur) {
            limbMask = 0
            nextLimb = now + 1800L + Random.nextLong(4500L)
        }

        // glow
        val pulse = when (mode) {
            Mode.IDLE -> 0.4f + 0.1f * sin(t * 1.6f)
            Mode.LISTENING -> 0.7f + 0.3f * sin(t * 6f)
            Mode.THINKING -> 0.55f + 0.25f * sin(t * 10f)
            Mode.SPEAKING -> 0.6f + 0.25f * sin(t * 9f)
        }
        val gc = if (mode == Mode.LISTENING) 0xFF38BDF8.toInt() else 0xFFB26BFF.toInt()
        glow.shader = RadialGradient(
            cx, h / 2f, w / 2f,
            intArrayOf(Color.argb((pulse * 140).toInt().coerceIn(0, 255), Color.red(gc), Color.green(gc), Color.blue(gc)), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, h / 2f, w / 2f, glow)

        c.save()
        val breathe = 1f + 0.035f * sin(t * (if (sleeping) 1.2f else 2.2f))
        val sx = breathe * (1f + stretch)
        val sy = (2f - breathe) * (1f - stretch)
        c.translate(cx, h * 0.78f)
        c.scale(sx, sy)
        if (eff == Mood.CLIMBING) c.rotate(sin(t * 5f) * 6f)
        c.translate(-cx, -h * 0.78f)
        c.translate(0f, sin(t * 2f) * 1.4f * d)

        val bl = w * 0.22f
        val br = w * 0.78f
        val bt = h * 0.26f
        val bb = h * 0.76f

        // limbs behind body
        for (slot in 0..3) {
            var ext = 0f
            var ang = baseAngle[slot]
            val ph = sin(t * 5f + (if (slot % 2 == 0) 0f else PI.toFloat()))
            when {
                eff == Mood.CLIMBING -> {
                    ext = 1f
                    ang = if (slot < 2) (if (slot == 0) 245f else 295f) + ph * 22f else baseAngle[slot] + ph * 26f
                }
                eff == Mood.DIZZY -> { ext = 1f; ang = baseAngle[slot] + sin(t * 14f + slot) * 45f }
                eff == Mood.SURPRISED -> { ext = 1f; ang = when (slot) { 0 -> 190f; 1 -> 350f; else -> baseAngle[slot] } }
                eff == Mood.HAPPY && slot < 2 -> { ext = 1f; ang = (if (slot == 0) 235f else 305f) + sin(t * 12f + slot) * 24f }
                (limbMask shr slot) and 1 == 1 -> {
                    val p = ((now - limbStart).toFloat() / limbDur).coerceIn(0f, 1f)
                    ext = sin(PI.toFloat() * p)
                    ang = baseAngle[slot] + sin(t * 10f + slot) * 18f
                }
            }
            limb(c, slot, ext, ang, bl, br, bb, cx, h)
        }

        // body
        fill.shader = LinearGradient(0f, bt, w, bb, 0xFFFF8AD8.toInt(), 0xFF7C4DFF.toInt(), Shader.TileMode.CLAMP)
        val rt = 24f * d
        val rb = 16f * d
        path.reset()
        rect.set(bl, bt, br, bb)
        path.addRoundRect(rect, floatArrayOf(rt, rt, rt, rt, rb, rb, rb, rb), Path.Direction.CW)
        c.drawPath(path, fill)
        fill.shader = null
        fill.color = 0x40FFFFFF
        rect.set(bl + 5f * d, bt + 4f * d, bl + 16f * d, bt + 9f * d)
        c.drawRoundRect(rect, 3f * d, 3f * d, fill)

        // face
        val ey = h * 0.46f
        val gap = w * 0.115f
        val look = when {
            eff == Mood.CLIMBING -> 0f
            mode == Mode.THINKING -> sin(t * 5f) * 2.4f * d
            mode == Mode.IDLE -> sin(t * 0.9f) * 1.4f * d
            else -> 0f
        }
        val lookY = if (eff == Mood.CLIMBING) -2.4f * d else 0f
        val phase = t % 3.8f
        val blink = if (phase < 0.16f) max(0.12f, abs(phase - 0.08f) / 0.08f) else 1f
        val er = when {
            eff == Mood.SURPRISED -> 5.4f
            mode == Mode.LISTENING -> 5f
            else -> 4.2f
        } * d

        line.color = Color.WHITE
        line.strokeWidth = 1.8f * d
        for (side in intArrayOf(-1, 1)) {
            val ex = cx + side * gap
            when {
                sleeping -> c.drawLine(ex - 3.6f * d, ey, ex + 3.6f * d, ey, line)
                eff == Mood.HAPPY -> {
                    rect.set(ex - 3.6f * d, ey - 2.5f * d, ex + 3.6f * d, ey + 4.5f * d)
                    c.drawArc(rect, 200f, 140f, false, line)
                }
                eff == Mood.DIZZY -> {
                    c.drawCircle(ex, ey, 3.8f * d, line)
                    fill.color = Color.WHITE
                    c.drawCircle(ex + cos(t * 12f) * 1.8f * d, ey + sin(t * 12f) * 1.8f * d, 1.1f * d, fill)
                }
                else -> {
                    fill.color = Color.WHITE
                    val eh = er * 2.6f * blink
                    rect.set(ex - er, ey - eh / 2f, ex + er, ey + eh / 2f)
                    c.drawRoundRect(rect, er, er, fill)
                    fill.color = dark
                    val pr = if (eff == Mood.SURPRISED) er * 0.45f else er * 0.62f
                    c.drawCircle(ex + look, ey + eh * 0.2f + lookY, pr, fill)
                }
            }
        }
        if (eff == Mood.SAD) {
            line.color = dark
            line.strokeWidth = 1.5f * d
            c.drawLine(cx - gap - 4f * d, ey - 8f * d, cx - gap + 4f * d, ey - 10.5f * d, line)
            c.drawLine(cx + gap - 4f * d, ey - 10.5f * d, cx + gap + 4f * d, ey - 8f * d, line)
        }

        // mouth
        val my = h * 0.62f
        line.color = dark
        line.strokeWidth = 1.9f * d
        fill.color = dark
        when {
            sleeping -> c.drawCircle(cx, my, 1.6f * d, fill)
            eff == Mood.SURPRISED -> c.drawCircle(cx, my, 2.8f * d, fill)
            eff == Mood.DIZZY -> {
                path.reset()
                path.moveTo(cx - 6f * d, my)
                for (i in 1..6) path.lineTo(cx - 6f * d + i * 2f * d, my + (if (i % 2 == 0) 0f else 2f * d))
                c.drawPath(path, line.apply { style = Paint.Style.STROKE })
            }
            eff == Mood.SAD -> {
                rect.set(cx - 5f * d, my - 1f * d, cx + 5f * d, my + 5f * d)
                c.drawArc(rect, 200f, 140f, false, line)
            }
            eff == Mood.HAPPY || eff == Mood.CLIMBING -> {
                rect.set(cx - 6f * d, my - 5f * d, cx + 6f * d, my + 3f * d)
                c.drawArc(rect, 20f, 140f, false, line)
            }
            mode == Mode.SPEAKING -> {
                val mh = 1.6f * d + abs(sin(t * 14f)) * 4.4f * d
                rect.set(cx - 4.5f * d, my - mh / 2f, cx + 4.5f * d, my + mh / 2f)
                c.drawRoundRect(rect, 2.5f * d, 2.5f * d, fill)
            }
            mode == Mode.LISTENING -> c.drawCircle(cx, my, 2.3f * d, fill)
            mode == Mode.THINKING -> for (i in -1..1) {
                fill.alpha = ((0.35f + 0.65f * max(0f, sin(t * 8f - i * 1.1f))) * 255).toInt()
                c.drawCircle(cx + i * 4.5f * d, my, 1.4f * d, fill)
                fill.alpha = 255
            }
            else -> {
                rect.set(cx - 5f * d, my - 4f * d, cx + 5f * d, my + 2.5f * d)
                c.drawArc(rect, 25f, 130f, false, line)
            }
        }

        // extras
        if (sleeping) {
            text.color = 0xFFD8C8FF.toInt()
            val a = ((t * 0.8f) % 1f)
            text.alpha = ((1f - a) * 255).toInt()
            text.textSize = (7f + a * 4f) * d
            c.drawText("Z", cx + w * 0.2f + a * 4f * d, bt - a * 8f * d, text)
            text.alpha = 255
        }
        if (eff == Mood.DIZZY) {
            fill.color = 0xFFFFB020.toInt()
            for (k in 0..1) {
                val a = t * 6f + k * PI.toFloat()
                c.drawCircle(cx + cos(a) * w * 0.17f, bt - 2f * d + sin(a) * 2.6f * d, 1.9f * d, fill)
            }
        }
        c.restore()
        postInvalidateDelayed(33)
    }
}
