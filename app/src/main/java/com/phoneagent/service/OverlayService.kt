package com.phoneagent.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.phoneagent.PhoneAgentApp
import com.phoneagent.core.AgentHub
import com.phoneagent.core.ChatLine
import com.phoneagent.core.PendingConfirm
import com.phoneagent.core.startForegroundCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Floating draggable bubble over every app. Tap it to open a mini chat with the live log,
 * status line, confirmation buttons, a text box, Go and Stop. Close with the X.
 */
class OverlayService : Service() {

    private lateinit var wm: WindowManager
    private lateinit var root: LinearLayout
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var bubble: com.phoneagent.overlay.RobotView
    private lateinit var menu: com.phoneagent.overlay.RadialMenu
    private lateinit var panel: LinearLayout
    private lateinit var logView: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var statusView: TextView
    private lateinit var input: EditText
    private lateinit var confirmRow: LinearLayout
    private lateinit var confirmText: TextView

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var expanded = false
    private var attached = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // Must promote to foreground before any early return.
        startForegroundCompat(
            NOTIF_ID,
            NotificationCompat.Builder(this, PhoneAgentApp.CH_OVERLAY)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("PhoneAgent bubble is on")
                .setContentText("Tap the bubble to chat")
                .setOngoing(true)
                .setSilent(true)
                .addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "Stop agent",
                    android.app.PendingIntent.getService(
                        this, 3, Intent(this, OverlayService::class.java).setAction(ACTION_STOP_AGENT),
                        android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
                    )
                )
                .build(),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        )
        if (!Settings.canDrawOverlays(this)) {
            AgentHub.log("system", "Floating bubble needs the 'Display over other apps' permission.")
            stopSelf()
            return
        }
        wm = getSystemService(WindowManager::class.java)
        buildUi()
        attached = true
        scope.launch { AgentHub.messages.collect { renderLog(it) } }
        scope.launch { AgentHub.status.collect { statusView.text = it } }
        scope.launch { AgentHub.confirm.collect { renderConfirm(it) } }
        scope.launch { AgentHub.running.collect { applyRunState(it) } }
        scope.launch {
            kotlinx.coroutines.flow.combine(AgentHub.siri, AgentHub.running) { sir, run ->
                when {
                    sir == com.phoneagent.core.SiriState.LISTENING -> com.phoneagent.overlay.RobotView.Mode.LISTENING
                    sir == com.phoneagent.core.SiriState.SPEAKING -> com.phoneagent.overlay.RobotView.Mode.SPEAKING
                    sir == com.phoneagent.core.SiriState.THINKING || run -> com.phoneagent.overlay.RobotView.Mode.THINKING
                    else -> com.phoneagent.overlay.RobotView.Mode.IDLE
                }
            }.collect { bubble.mode = it }
        }
        scope.launch {
            kotlinx.coroutines.flow.combine(AgentHub.siri, AgentHub.hideBubble) { sir, hide ->
                sir != com.phoneagent.core.SiriState.OFF || hide
            }.collect { hidden ->
                root.visibility = if (hidden) View.GONE else View.VISIBLE
                if (hidden && menu.isOpen) menu.dismiss()
            }
        }
    }

    private fun openMenu() {
        if (menu.isOpen) {
            menu.dismiss()
            return
        }
        val app = application as PhoneAgentApp
        val loc = IntArray(2)
        bubble.getLocationOnScreen(loc)
        val cx = loc[0] + bubble.width / 2
        val cy = loc[1] + bubble.height / 2
        menu.show(
            cx, cy,
            listOf(
                com.phoneagent.overlay.RadialMenu.Item("🎤", "Talk") { com.phoneagent.call.AssistantFlow.talk(app) },
                com.phoneagent.overlay.RadialMenu.Item("✂️", "Area") { startAsk(app, whole = false) },
                com.phoneagent.overlay.RadialMenu.Item("🖥️", "Screen") { startAsk(app, whole = true) },
                com.phoneagent.overlay.RadialMenu.Item("💬", "Type") { if (!expanded) toggle() },
                com.phoneagent.overlay.RadialMenu.Item("📞", "Call") { com.phoneagent.call.CallManager.start(app) },
                com.phoneagent.overlay.RadialMenu.Item("⏹", "Stop") {
                    com.phoneagent.call.AssistantFlow.cancel(app)
                    com.phoneagent.call.CallManager.end(app)
                    app.agent.stop()
                },
                com.phoneagent.overlay.RadialMenu.Item("✕", "Hide") {
                    app.settings.bubbleEnabled = false
                    stopSelf()
                }
            )
        )
    }

    /** "Ask about this": lets the user circle part of the screen (or take all of it), then opens the question panel. */
    private fun startAsk(app: PhoneAgentApp, whole: Boolean) {
        if (com.phoneagent.service.PhoneAccessibilityService.instance == null) {
            android.widget.Toast.makeText(app, "Turn on the PhoneAgent Accessibility service first.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        AgentHub.setHideBubble(true)
        suspend fun grab(rect: android.graphics.Rect?) {
            kotlinx.coroutines.delay(380)
            val shot = com.phoneagent.overlay.ScreenGrab.capture(app, rect)
            if (shot == null) {
                android.widget.Toast.makeText(app, "Couldn't capture the screen (needs Android 11+).", android.widget.Toast.LENGTH_LONG).show()
                AgentHub.setHideBubble(false)
            } else {
                com.phoneagent.overlay.AreaAsk.show(app, shot)
            }
        }
        if (whole) {
            scope.launch { grab(null) }
        } else {
            com.phoneagent.overlay.RegionPicker.show(app) { rect ->
                if (rect == null) AgentHub.setHideBubble(false) else scope.launch { grab(rect) }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_AGENT) (application as PhoneAgentApp).agent.stop()
        return START_STICKY
    }

    /**
     * While the agent is working the bubble must not block its taps, so it becomes see-through to touches and the
     * panel folds away. A pending confirmation keeps it touchable so the user can answer.
     */
    private fun applyRunState(running: Boolean) {
        if (!attached) return
        val busy = running && AgentHub.confirm.value == null
        if (busy) {
            if (expanded) toggle()
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            bubble.alpha = 0.35f
        } else {
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            bubble.alpha = 1f
        }
        runCatching { wm.updateViewLayout(root, params) }
    }

    private fun px(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        bubble = com.phoneagent.overlay.RobotView(this).apply {
            layoutParams = LinearLayout.LayoutParams(px(66), px(66))
        }
        menu = com.phoneagent.overlay.RadialMenu(application as PhoneAgentApp)

        statusView = TextView(this).apply {
            setTextColor(0xFF9FE8D8.toInt())
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val close = Button(this).apply {
            text = "X"
            setOnClickListener {
                (application as PhoneAgentApp).settings.bubbleEnabled = false
                stopSelf()
            }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(statusView)
            addView(close)
        }

        logView = TextView(this).apply {
            setTextColor(0xFFEDEDF4.toInt())
            textSize = 13f
        }
        logScroll = ScrollView(this).apply {
            addView(logView)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(260))
        }

        confirmText = TextView(this).apply {
            setTextColor(0xFFFFD27A.toInt())
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val allow = Button(this).apply {
            text = "Allow"
            setOnClickListener { AgentHub.resolveConfirm(true) }
        }
        val deny = Button(this).apply {
            text = "Deny"
            setOnClickListener { AgentHub.resolveConfirm(false) }
        }
        confirmRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            addView(confirmText)
            addView(allow)
            addView(deny)
        }

        input = EditText(this).apply {
            hint = "Ask PhoneAgent..."
            setHintTextColor(0xFF8A8A99.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val go = Button(this).apply {
            text = "Go"
            setOnClickListener {
                val text = input.text.toString().trim()
                if (text.isNotEmpty()) {
                    input.setText("")
                    (application as PhoneAgentApp).agent.submit(text, "overlay")
                }
            }
        }
        val stop = Button(this).apply {
            text = "Stop"
            setOnClickListener { (application as PhoneAgentApp).agent.stop() }
        }
        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(input)
            addView(go)
            addView(stop)
        }

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = px(16).toFloat()
                setColor(0xEE17171F.toInt())
            }
            setPadding(px(10), px(10), px(10), px(10))
            visibility = View.GONE
            addView(header)
            addView(logScroll)
            addView(confirmRow)
            addView(inputRow)
            layoutParams = LinearLayout.LayoutParams(px(300), ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(bubble)
            addView(panel)
            // Keep the agent's screen reader away from the bubble so it never taps its own buttons.
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = px(8)
            y = px(200)
        }
        wm.addView(root, params)

        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        bubble.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = e.rawX
                    downRawY = e.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - downRawX).toInt()
                    val dy = (e.rawY - downRawY).toInt()
                    if (abs(dx) > 8 || abs(dy) > 8) moved = true
                    if (moved) {
                        params.x = startX + dx
                        params.y = startY + dy
                        wm.updateViewLayout(root, params)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) openMenu()
                }
            }
            true
        }
    }

    private fun toggle() {
        expanded = !expanded
        panel.visibility = if (expanded) View.VISIBLE else View.GONE
        // The text box needs focus for the keyboard; collapse back to non-focusable.
        params.flags = if (expanded) {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        wm.updateViewLayout(root, params)
    }

    private fun renderLog(lines: List<ChatLine>) {
        logView.text = lines.takeLast(80).joinToString("\n") { line ->
            when (line.role) {
                "user" -> "> ${line.text}"
                "assistant" -> "* ${line.text}"
                "tool" -> "   ${line.text}"
                else -> "- ${line.text}"
            }
        }
        logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun renderConfirm(pending: PendingConfirm?) {
        if (pending == null) {
            confirmRow.visibility = View.GONE
            return
        }
        confirmText.text = "${pending.title}: ${pending.detail}"
        confirmRow.visibility = View.VISIBLE
        if (!expanded) toggle()
        applyRunState(AgentHub.running.value)
    }

    override fun onDestroy() {
        scope.cancel()
        if (attached) runCatching { wm.removeView(root) }
        super.onDestroy()
    }

    companion object {
        private const val NOTIF_ID = 2001
        const val ACTION_STOP_AGENT = "com.phoneagent.overlay.STOP_AGENT"

        fun start(context: Context) {
            (context.applicationContext as PhoneAgentApp).settings.bubbleEnabled = true
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, OverlayService::class.java))
            }
        }

        fun stop(context: Context) {
            (context.applicationContext as PhoneAgentApp).settings.bubbleEnabled = false
            context.stopService(Intent(context, OverlayService::class.java))
        }
    }
}
