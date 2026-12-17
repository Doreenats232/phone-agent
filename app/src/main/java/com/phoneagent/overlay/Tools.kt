package com.phoneagent.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.Base64
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.phoneagent.PhoneAgentApp
import com.phoneagent.call.AssistantFlow
import com.phoneagent.core.AgentHub
import com.phoneagent.service.PhoneAccessibilityService
import com.phoneagent.voice.OneShotListener
import java.io.ByteArrayOutputStream
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

private fun fullScreenParams(focusable: Boolean): WindowManager.LayoutParams {
    var flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
    if (!focusable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
    return WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        flags,
        PixelFormat.TRANSLUCENT
    ).apply {
        if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }
}

/** The fan of round buttons that pops out of the bubble. */
class RadialMenu(private val app: PhoneAgentApp) {

    class Item(val emoji: String, val label: String, val onClick: () -> Unit)

    private var root: FrameLayout? = null
    val isOpen get() = root != null

    fun show(centerX: Int, centerY: Int, items: List<Item>) {
        if (root != null) return
        val wm = app.getSystemService(WindowManager::class.java)
        val dm = app.resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels
        val radius = dp(app, 112)
        val size = dp(app, 52)
        val pad = dp(app, 10)

        val container = FrameLayout(app).apply {
            setBackgroundColor(0x55000000)
            setOnClickListener { dismiss() }
        }

        // Which half-circle has room: face away from the nearest edges.
        val start: Float
        val end: Float
        when {
            centerY < radius + dp(app, 70) -> { start = 0f; end = 180f }
            centerY > h - radius - dp(app, 90) -> { start = 180f; end = 360f }
            centerX < w / 2 -> { start = -90f; end = 90f }
            else -> { start = 90f; end = 270f }
        }
        val step = if (items.size > 1) (end - start) / (items.size - 1) else 0f
        val buttons = ArrayList<View>()
        items.forEachIndexed { i, item ->
            val angle = Math.toRadians((start + step * i).toDouble())
            val tx = (centerX + radius * cos(angle)).toFloat().coerceIn(pad + size / 2f, w - pad - size / 2f)
            val ty = (centerY + radius * sin(angle)).toFloat().coerceIn(pad + size / 2f, h - pad - size / 2f - dp(app, 20))
            val btn = LinearLayout(app).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                val circle = TextView(app).apply {
                    text = item.emoji
                    textSize = 22f
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(0xFF0C2A3A.toInt())
                        setStroke(dp(app, 2), 0xFF27D3FF.toInt())
                    }
                    layoutParams = LinearLayout.LayoutParams(size, size)
                }
                val label = TextView(app).apply {
                    text = item.label
                    setTextColor(Color.WHITE)
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    setShadowLayer(4f, 0f, 1f, Color.BLACK)
                    gravity = Gravity.CENTER
                }
                addView(circle)
                addView(label)
                setOnClickListener {
                    dismiss()
                    item.onClick()
                }
            }
            val lp = FrameLayout.LayoutParams(dp(app, 72), ViewGroup.LayoutParams.WRAP_CONTENT)
            container.addView(btn, lp)
            btn.scaleX = 0f
            btn.scaleY = 0f
            btn.alpha = 0f
            btn.post {
                btn.x = centerX - btn.width / 2f
                btn.y = centerY - size / 2f
                btn.animate().x(tx - btn.width / 2f).y(ty - size / 2f).scaleX(1f).scaleY(1f).alpha(1f)
                    .setStartDelay(i * 28L).setDuration(260).setInterpolator(OvershootInterpolator(1.3f)).start()
            }
            buttons += btn
        }
        runCatching { wm.addView(container, fullScreenParams(false)) }.onFailure { return }
        root = container
    }

    fun dismiss() {
        val r = root ?: return
        root = null
        r.animate().alpha(0f).setDuration(140).withEndAction {
            runCatching { app.getSystemService(WindowManager::class.java).removeView(r) }
        }.start()
    }
}

/** Full-screen layer where the user draws around the part of the screen they want to ask about. */
object RegionPicker {

    fun show(app: PhoneAgentApp, onResult: (Rect?) -> Unit) {
        val wm = app.getSystemService(WindowManager::class.java)
        lateinit var view: PickerView
        view = PickerView(app) { rect ->
            runCatching { wm.removeView(view) }
            onResult(rect)
        }
        runCatching { wm.addView(view, fullScreenParams(false)) }.onFailure { onResult(null) }
    }

    private class PickerView(ctx: Context, val finish: (Rect?) -> Unit) : View(ctx) {
        private val path = Path()
        private val dim = 0x99000000.toInt()
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(ctx, 4).toFloat()
            color = 0xFF27D3FF.toInt()
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(ctx, 3).toFloat()
            color = 0xFF38BDF8.toInt()
        }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = dp(ctx, 16).toFloat()
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(6f, 0f, 2f, Color.BLACK)
        }
        private var minX = 0f
        private var minY = 0f
        private var maxX = 0f
        private var maxY = 0f
        private var drawing = false
        private var locked: RectF? = null
        private var hint = "Draw around the area you want to ask about"
        private val cancelRect = RectF()

        override fun onDraw(c: Canvas) {
            val l = locked
            if (l != null) {
                c.save()
                c.clipOutRect(l)
                c.drawColor(dim)
                c.restore()
                c.drawRoundRect(l, dp(context, 10).toFloat(), dp(context, 10).toFloat(), frame)
            } else {
                c.drawColor(dim)
                if (drawing) c.drawPath(path, stroke)
            }
            c.drawText(hint, width / 2f, dp(context, 96).toFloat(), text)
            val s = dp(context, 52).toFloat()
            cancelRect.set(width - s - dp(context, 16), dp(context, 56).toFloat(), width - dp(context, 16).toFloat(), dp(context, 56) + s)
            c.drawText("✕ Cancel", cancelRect.centerX() - dp(context, 24), cancelRect.centerY() + dp(context, 6), text)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (locked != null) return true
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    if (e.y < dp(context, 130) && e.x > width / 2f) {
                        finish(null)
                        return true
                    }
                    path.reset()
                    path.moveTo(e.rawX, e.rawY)
                    minX = e.rawX; maxX = e.rawX; minY = e.rawY; maxY = e.rawY
                    drawing = true
                    hint = "Release when you've circled it"
                }
                MotionEvent.ACTION_MOVE -> {
                    path.lineTo(e.rawX, e.rawY)
                    minX = min(minX, e.rawX); maxX = max(maxX, e.rawX)
                    minY = min(minY, e.rawY); maxY = max(maxY, e.rawY)
                }
                MotionEvent.ACTION_UP -> {
                    drawing = false
                    val pad = dp(context, 10).toFloat()
                    val r = RectF(max(0f, minX - pad), max(0f, minY - pad), min(width.toFloat(), maxX + pad), min(height.toFloat(), maxY + pad))
                    if (r.width() < dp(context, 50) || r.height() < dp(context, 40)) {
                        hint = "Too small. Try drawing a bigger area"
                        path.reset()
                    } else {
                        locked = r
                        postDelayed({ finish(Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())) }, 380)
                    }
                }
            }
            invalidate()
            return true
        }
    }
}

/** Turns a screenshot (whole screen or a rectangle) into a small JPEG for the AI, plus a preview bitmap. */
object ScreenGrab {

    class Shot(val preview: Bitmap, val base64: String)

    suspend fun capture(app: PhoneAgentApp, rect: Rect?): Shot? {
        val svc = PhoneAccessibilityService.instance ?: return null
        val full = svc.screenshotBitmap() ?: return null
        var bmp = full
        if (rect != null) {
            val l = rect.left.coerceIn(0, full.width - 2)
            val t = rect.top.coerceIn(0, full.height - 2)
            val w = rect.width().coerceIn(2, full.width - l)
            val h = rect.height().coerceIn(2, full.height - t)
            bmp = Bitmap.createBitmap(full, l, t, w, h)
        }
        val scale = 1100f / max(bmp.width, bmp.height)
        if (scale < 1f) bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
        return Shot(bmp, Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
    }
}

/** The small panel for typing or speaking a question about the captured area. */
object AreaAsk {

    private var root: View? = null
    private var listener: OneShotListener? = null

    fun show(app: PhoneAgentApp, shot: ScreenGrab.Shot) {
        dismiss(app, keepHidden = true)
        val wm = app.getSystemService(WindowManager::class.java)

        val thumb = ImageView(app).apply {
            setImageBitmap(shot.preview)
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            background = GradientDrawable().apply { cornerRadius = dp(app, 12).toFloat(); setColor(0xFF05080F.toInt()) }
            layoutParams = LinearLayout.LayoutParams(dp(app, 84), dp(app, 84)).apply { rightMargin = dp(app, 12) }
        }
        val heading = TextView(app).apply {
            text = "Ask about this"
            setTextColor(0xFFEAF6FF.toInt())
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
        }
        val sub = TextView(app).apply {
            text = "Pick a quick question, or type or speak your own."
            setTextColor(0xFF8FB4CC.toInt())
            textSize = 12.5f
        }
        val headText = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(heading)
            addView(sub)
        }
        val close = TextView(app).apply {
            text = "✕"
            setTextColor(0xFF8FB4CC.toInt())
            textSize = 17f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(app, 40), dp(app, 40))
            setOnClickListener { dismiss(app) }
        }
        val headRow = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(thumb)
            addView(headText)
            addView(close)
        }

        val input = EditText(app).apply {
            hint = "Ask about this..."
            setHintTextColor(0xFF6F93A8.toInt())
            setTextColor(Color.WHITE)
            textSize = 15f
            maxLines = 3
            background = GradientDrawable().apply {
                cornerRadius = dp(app, 22).toFloat()
                setColor(0xFF0C1524.toInt())
                setStroke(dp(app, 1), 0xFF17324A.toInt())
            }
            setPadding(dp(app, 16), dp(app, 10), dp(app, 16), dp(app, 10))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        fun send(question: String) {
            val q = question.trim().ifEmpty { "What is this and what should I do about it?" }
            dismiss(app, keepHidden = true)
            AssistantFlow.askImage(app, q, shot.base64)
            AgentHub.setHideBubble(false)
        }

        fun round(label: String, fillColor: Int, onClick: () -> Unit) = TextView(app).apply {
            text = label
            textSize = 19f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(fillColor) }
            layoutParams = LinearLayout.LayoutParams(dp(app, 46), dp(app, 46)).apply { leftMargin = dp(app, 8) }
            setOnClickListener { onClick() }
        }
        val mic = round("🎤", 0xFF17789A.toInt()) {}
        mic.setOnClickListener {
            listener?.cancel()
            mic.text = "…"
            val l = OneShotListener(app, { t -> mic.text = "🎤"; send(t) }, { r ->
                mic.text = "🎤"
                Toast.makeText(app, r, Toast.LENGTH_SHORT).show()
            })
            listener = l
            l.start()
        }
        val go = round("➤", 0xFF27D3FF.toInt()) { send(input.text.toString()) }

        val chips = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(app, 10), 0, dp(app, 10))
            listOf(
                "What does this say?", "Explain this", "Translate to English",
                "What should I reply?", "What should I do?", "Is this a scam?"
            ).forEach { q ->
                addView(TextView(app).apply {
                    text = q
                    textSize = 13f
                    setTextColor(0xFFEAF6FF.toInt())
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(dp(app, 14), dp(app, 8), dp(app, 14), dp(app, 8))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(app, 20).toFloat()
                        setColor(0xFF0C2A3A.toInt())
                        setStroke(dp(app, 1), 0x8827D3FF.toInt())
                    }
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(app, 8) }
                    setOnClickListener { send(q) }
                })
            }
        }
        val chipScroll = HorizontalScrollView(app).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        }
        val inputRow = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(input)
            addView(mic)
            addView(go)
        }

        val card = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(app, 16), dp(app, 14), dp(app, 16), dp(app, 14))
            background = GradientDrawable().apply {
                cornerRadius = dp(app, 28).toFloat()
                setColor(0xF20C1524.toInt())
                setStroke(dp(app, 1), 0x6627D3FF.toInt())
            }
            addView(headRow)
            addView(chipScroll)
            addView(inputRow)
        }
        val container = FrameLayout(app).apply {
            setPadding(dp(app, 12), 0, dp(app, 12), dp(app, 10))
            addView(card)
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        container.translationY = dp(app, 300).toFloat()
        runCatching { wm.addView(container, params) }.onFailure {
            AgentHub.setHideBubble(false)
            return
        }
        container.animate().translationY(0f).setDuration(300).setInterpolator(OvershootInterpolator(0.9f)).start()
        root = container
    }

    fun dismiss(app: PhoneAgentApp, keepHidden: Boolean = false) {
        listener?.cancel()
        listener = null
        val r = root ?: run {
            if (!keepHidden) AgentHub.setHideBubble(false)
            return
        }
        root = null
        runCatching { app.getSystemService(WindowManager::class.java).removeView(r) }
        if (!keepHidden) AgentHub.setHideBubble(false)
    }
}
