package com.phoneagent.overlay

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.phoneagent.PhoneAgentApp
import com.phoneagent.call.AssistantFlow
import com.phoneagent.core.AgentHub
import com.phoneagent.core.SiriState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** The bar that slides up from the bottom of the screen when the assistant is called, like Siri. */
object SiriOverlay {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var started = false
    private var gen = 0

    private var root: FrameLayout? = null
    private var wave: WaveView? = null
    private var title: TextView? = null
    private var body: TextView? = null
    private var actions: LinearLayout? = null
    private var currentReply = ""

    fun start(app: PhoneAgentApp) {
        if (started) return
        started = true
        scope.launch {
            combine(AgentHub.siri, AgentHub.status, AgentHub.messages) { s, st, msgs ->
                Triple(s, st, msgs.lastOrNull { it.role == "assistant" }?.text.orEmpty())
            }.collect { (s, st, reply) -> render(app, s, st, reply) }
        }
    }

    private fun px(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    private fun render(app: PhoneAgentApp, s: SiriState, status: String, reply: String) {
        if (s == SiriState.OFF) {
            hide(app)
            return
        }
        if (!Settings.canDrawOverlays(app)) return
        ensure(app)
        currentReply = reply
        wave?.state = s
        when (s) {
            SiriState.LISTENING -> {
                title?.text = "Listening..."
                body?.text = "Go ahead, I'm listening."
                actions?.visibility = View.GONE
            }
            SiriState.THINKING -> {
                title?.text = "Working on it..."
                body?.text = if (status.isBlank() || status == "Idle") "One moment" else status
                actions?.visibility = View.GONE
            }
            SiriState.SPEAKING -> {
                title?.text = ""
                body?.text = reply
                actions?.visibility = View.GONE
            }
            else -> {
                title?.text = "Here you go"
                body?.text = reply.ifBlank { "Done." }
                actions?.visibility = View.VISIBLE
            }
        }
        title?.visibility = if (title?.text.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    private fun pill(c: Context, label: String, onClick: () -> Unit) = TextView(c).apply {
        text = label
        setTextColor(0xFFEDE9FE.toInt())
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(px(c, 16), px(c, 8), px(c, 16), px(c, 8))
        background = GradientDrawable().apply {
            cornerRadius = px(c, 20).toFloat()
            setColor(0xFF2B2160.toInt())
            setStroke(px(c, 1), 0x88A78BFA.toInt())
        }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = px(c, 8) }
    }

    private fun ensure(app: PhoneAgentApp) {
        if (root != null) return
        val wm = app.getSystemService(WindowManager::class.java)

        val waveView = WaveView(app).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(app, 64)) }
        val titleView = TextView(app).apply {
            setTextColor(0xFFF5F0FF.toInt())
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
        }
        val bodyView = TextView(app).apply {
            setTextColor(0xFFC9BFEE.toInt())
            textSize = 14.5f
            setLineSpacing(0f, 1.1f)
            setTextIsSelectable(true)
        }
        val scroll = object : ScrollView(app) {
            override fun onMeasure(w: Int, h: Int) {
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(px(app, 190), MeasureSpec.AT_MOST))
            }
        }.apply { addView(bodyView) }

        val copy = pill(app, "Copy") {
            val cm = app.getSystemService(ClipboardManager::class.java)
            cm.setPrimaryClip(ClipData.newPlainText("PhoneAgent", currentReply))
            Toast.makeText(app, "Copied", Toast.LENGTH_SHORT).show()
        }
        val speak = pill(app, "Read aloud") {
            app.speaker.forceSpeak = true
            app.speaker.speak(currentReply)
            app.speaker.forceSpeak = false
        }
        val actionRow = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            setPadding(0, px(app, 10), 0, 0)
            addView(copy)
            addView(speak)
        }
        val close = TextView(app).apply {
            text = "✕"
            setTextColor(0xFFC9BFEE.toInt())
            textSize = 16f
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(px(app, 40), px(app, 40), Gravity.TOP or Gravity.END)
            setOnClickListener { AssistantFlow.cancel(app) }
        }

        val column = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(app, 18), px(app, 10), px(app, 18), px(app, 16))
            addView(waveView)
            addView(titleView)
            addView(scroll)
            addView(actionRow)
        }
        val card = FrameLayout(app).apply {
            background = GradientDrawable().apply {
                cornerRadius = px(app, 28).toFloat()
                setColor(0xF2120C2A.toInt())
                setStroke(px(app, 1), 0x66A78BFA.toInt())
            }
            addView(column)
            addView(close)
        }
        val container = FrameLayout(app).apply {
            setPadding(px(app, 12), 0, px(app, 12), px(app, 10))
            addView(card)
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM }

        container.translationY = px(app, 260).toFloat()
        container.alpha = 0f
        runCatching { wm.addView(container, params) }.onFailure { return }
        container.animate().translationY(0f).alpha(1f).setDuration(320).setInterpolator(OvershootInterpolator(0.9f)).start()

        root = container
        wave = waveView
        title = titleView
        body = bodyView
        actions = actionRow
        gen++
    }

    private fun hide(app: PhoneAgentApp) {
        val r = root ?: return
        val my = ++gen
        r.animate().translationY(px(app, 260).toFloat()).alpha(0f).setDuration(220).setInterpolator(DecelerateInterpolator()).withEndAction {
            if (gen == my && root === r) {
                runCatching { app.getSystemService(WindowManager::class.java).removeView(r) }
                root = null
                wave = null
                title = null
                body = null
                actions = null
            }
        }.start()
    }
}
