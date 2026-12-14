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
            intArrayOf(0xFF38BDF8.toInt(), 0xFF7C5CFF.toInt(), 0xFFA855F7.toInt(), 0xFFEC4899.toInt()),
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

/** The floating bubble: a little animated robot head that blinks, looks around and reacts to what the assistant is doing. */
class RobotView(context: Context) : View(context) {

    enum class Mode { IDLE, LISTENING, THINKING, SPEAKING }

    var mode: Mode = Mode.IDLE

    private val d = context.resources.displayMetrics.density
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.7f * d; strokeCap = Paint.Cap.ROUND }
    private val rect = RectF()

    override fun onDraw(c: Canvas) {
        val t = SystemClock.uptimeMillis() / 1000f
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f

        val pulse = when (mode) {
            Mode.IDLE -> 0.45f + 0.1f * sin(t * 1.6f)
            Mode.LISTENING -> 0.7f + 0.3f * sin(t * 6f)
            Mode.THINKING -> 0.6f + 0.25f * sin(t * 10f)
            Mode.SPEAKING -> 0.65f + 0.25f * sin(t * 9f)
        }
        val glowColor = if (mode == Mode.LISTENING) 0xFF38BDF8.toInt() else 0xFF8B5CF6.toInt()
        glow.shader = RadialGradient(
            cx, h / 2f, w / 2f,
            intArrayOf(Color.argb((pulse * 150).toInt().coerceIn(0, 255), Color.red(glowColor), Color.green(glowColor), Color.blue(glowColor)), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, h / 2f, w / 2f, glow)

        c.save()
        c.translate(0f, sin(t * 2f) * 1.6f * d)

        val headL = w * 0.17f
        val headR = w * 0.83f
        val headT = h * 0.30f
        val headB = h * 0.80f

        // antenna
        stroke.color = 0xFFA78BFA.toInt()
        c.drawLine(cx, headT, cx, headT - 7f * d, stroke)
        val blinkFast = if (mode == Mode.THINKING) 9f else 3f
        fill.shader = null
        fill.color = if (sin(t * blinkFast) > 0f) 0xFF38BDF8.toInt() else 0xFFEC4899.toInt()
        c.drawCircle(cx, headT - 8.5f * d, 3f * d, fill)

        // ears
        fill.color = 0xFF7C5CFF.toInt()
        rect.set(headL - 4f * d, h * 0.45f, headL + 1f * d, h * 0.65f)
        c.drawRoundRect(rect, 2f * d, 2f * d, fill)
        rect.set(headR - 1f * d, h * 0.45f, headR + 4f * d, h * 0.65f)
        c.drawRoundRect(rect, 2f * d, 2f * d, fill)

        // head
        fill.color = 0xFF2B2160.toInt()
        rect.set(headL, headT, headR, headB)
        c.drawRoundRect(rect, 13f * d, 13f * d, fill)
        stroke.color = 0xFFA78BFA.toInt()
        c.drawRoundRect(rect, 13f * d, 13f * d, stroke)

        // face screen
        fill.color = 0xFF0F0A1F.toInt()
        rect.set(headL + 4.5f * d, headT + 4.5f * d, headR - 4.5f * d, headB - 4.5f * d)
        c.drawRoundRect(rect, 9f * d, 9f * d, fill)

        // eyes
        val phase = t % 3.8f
        val blink = if (phase < 0.16f) max(0.12f, abs(phase - 0.08f) / 0.08f) else 1f
        val r = when (mode) {
            Mode.LISTENING -> 5.4f
            else -> 4.3f
        } * d
        val look = when (mode) {
            Mode.IDLE -> sin(t * 0.9f) * 1.6f * d
            Mode.THINKING -> sin(t * 5f) * 3.2f * d
            else -> 0f
        }
        val ey = h * 0.50f
        val eyeH = r * 2f * blink
        fill.color = if (mode == Mode.LISTENING) 0xFF38BDF8.toInt() else 0xFF67E8F9.toInt()
        for (side in intArrayOf(-1, 1)) {
            val ex = cx + side * w * 0.155f + look
            rect.set(ex - r, ey - eyeH / 2f, ex + r, ey + eyeH / 2f)
            c.drawRoundRect(rect, r, r, fill)
        }

        // mouth
        val my = h * 0.67f
        when (mode) {
            Mode.SPEAKING -> {
                val mh = 1.6f * d + abs(sin(t * 14f)) * 4.2f * d
                rect.set(cx - 5f * d, my - mh / 2f, cx + 5f * d, my + mh / 2f)
                fill.color = 0xFFEC4899.toInt()
                c.drawRoundRect(rect, 2.5f * d, 2.5f * d, fill)
            }
            Mode.LISTENING -> {
                fill.color = 0xFF38BDF8.toInt()
                c.drawCircle(cx, my, 2.6f * d, fill)
            }
            Mode.THINKING -> {
                fill.color = 0xFFA78BFA.toInt()
                for (i in -1..1) {
                    val a = 0.35f + 0.65f * max(0f, sin(t * 8f - i * 1.1f))
                    fill.alpha = (a * 255).toInt()
                    c.drawCircle(cx + i * 5f * d, my, 1.5f * d, fill)
                }
                fill.alpha = 255
            }
            Mode.IDLE -> {
                stroke.color = 0xFFA78BFA.toInt()
                stroke.strokeWidth = 1.5f * d
                rect.set(cx - 5f * d, my - 4f * d, cx + 5f * d, my + 3f * d)
                c.drawArc(rect, 20f, 140f, false, stroke)
                stroke.strokeWidth = 1.7f * d
            }
        }
        c.restore()
        postInvalidateDelayed(33)
    }
}
