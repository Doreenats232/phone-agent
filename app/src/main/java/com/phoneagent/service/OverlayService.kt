package com.phoneagent.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.view.VelocityTracker
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ValueAnimator
import android.view.animation.LinearInterpolator
import kotlin.math.hypot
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
    private lateinit var bubble: com.phoneagent.overlay.JellyView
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
                .setContentTitle("Titan bubble is on")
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
        ui.postDelayed(idleTick, 45_000L)
        scope.launch { AgentHub.messages.collect { renderLog(it) } }
        scope.launch { AgentHub.status.collect { statusView.text = it } }
        scope.launch { AgentHub.confirm.collect { renderConfirm(it) } }
        scope.launch { AgentHub.running.collect { applyRunState(it) } }
        scope.launch {
            kotlinx.coroutines.flow.combine(AgentHub.siri, AgentHub.running) { sir, run ->
                when {
                    sir == com.phoneagent.core.SiriState.LISTENING -> com.phoneagent.overlay.JellyView.Mode.LISTENING
                    sir == com.phoneagent.core.SiriState.SPEAKING -> com.phoneagent.overlay.JellyView.Mode.SPEAKING
                    sir == com.phoneagent.core.SiriState.THINKING || run -> com.phoneagent.overlay.JellyView.Mode.THINKING
                    else -> com.phoneagent.overlay.JellyView.Mode.IDLE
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
        if (running) { lastTouch = SystemClock.uptimeMillis(); stopMotion() }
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
        bubble = com.phoneagent.overlay.JellyView(this).apply {
            layoutParams = LinearLayout.LayoutParams(px(76), px(76))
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
        var tracker: VelocityTracker? = null
        var lastMx = 0f
        var dirX = 0
        var flips = 0
        var flipStart = 0L
        bubble.setOnTouchListener { _, e ->
            lastTouch = SystemClock.uptimeMillis()
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    stopMotion()
                    bubble.wake()
                    downRawX = e.rawX
                    downRawY = e.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    lastMx = e.rawX
                    dirX = 0
                    flips = 0
                    tracker?.recycle()
                    tracker = VelocityTracker.obtain()
                    tracker?.addMovement(e)
                }
                MotionEvent.ACTION_MOVE -> {
                    tracker?.addMovement(e)
                    val dx = (e.rawX - downRawX).toInt()
                    val dy = (e.rawY - downRawY).toInt()
                    if (!moved && (abs(dx) > 8 || abs(dy) > 8)) {
                        moved = true
                        bubble.flash(com.phoneagent.overlay.JellyView.Mood.SURPRISED, 900)
                    }
                    if (moved) {
                        params.x = startX + dx
                        params.y = startY + dy
                        wm.updateViewLayout(root, params)
                        // shake detection: quick left-right reversals make it dizzy
                        val ddx = e.rawX - lastMx
                        if (abs(ddx) > px(6)) {
                            val sgn = if (ddx > 0) 1 else -1
                            if (sgn != dirX) {
                                if (dirX != 0) {
                                    val now = SystemClock.uptimeMillis()
                                    if (now - flipStart > 900) { flips = 0; flipStart = now }
                                    flips++
                                }
                                dirX = sgn
                            }
                            lastMx = e.rawX
                        }
                        if (flips >= 5) {
                            bubble.flash(com.phoneagent.overlay.JellyView.Mood.DIZZY, 2600)
                            flips = 0
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    tracker?.addMovement(e)
                    tracker?.computeCurrentVelocity(1000)
                    val vx = tracker?.xVelocity ?: 0f
                    val vy = tracker?.yVelocity ?: 0f
                    tracker?.recycle()
                    tracker = null
                    if (!moved) {
                        if (e.action == MotionEvent.ACTION_UP) openMenu()
                    } else if (hypot(vx, vy) > px(900)) {
                        fling(vx, vy)
                    }
                }
            }
            true
        }
    }

    private val ui = Handler(Looper.getMainLooper())
    private var motion: Runnable? = null
    private var climbAnim: Animator? = null
    private var lastTouch = SystemClock.uptimeMillis()

    private fun maxX(): Int = (resources.displayMetrics.widthPixels - px(76)).coerceAtLeast(0)
    private fun maxY(): Int = (resources.displayMetrics.heightPixels - px(76) - px(96)).coerceAtLeast(0)

    private fun stopMotion() {
        motion?.let { ui.removeCallbacks(it) }
        motion = null
        climbAnim?.cancel()
        climbAnim = null
        if (::bubble.isInitialized) bubble.stretch = 0f
    }

    private fun applyPos() {
        runCatching { wm.updateViewLayout(root, params) }
    }

    /** Thrown bubble: slides, bounces off the screen edges with a squash, slows down, and gets dizzy. */
    private fun fling(vx0: Float, vy0: Float) {
        stopMotion()
        var x = params.x.toFloat()
        var y = params.y.toFloat()
        var vx = vx0
        var vy = vy0
        bubble.flash(com.phoneagent.overlay.JellyView.Mood.DIZZY, 2800)
        val r = object : Runnable {
            override fun run() {
                val dt = 0.016f
                x += vx * dt
                y += vy * dt
                val mx = maxX().toFloat()
                val my = maxY().toFloat()
                if (x < 0f) { x = 0f; vx = -vx * 0.7f; bubble.stretch = -0.25f }
                if (x > mx) { x = mx; vx = -vx * 0.7f; bubble.stretch = -0.25f }
                if (y < 0f) { y = 0f; vy = -vy * 0.7f; bubble.stretch = 0.25f }
                if (y > my) { y = my; vy = -vy * 0.7f; bubble.stretch = 0.25f }
                vx *= 0.985f
                vy *= 0.985f
                bubble.stretch *= 0.9f
                params.x = x.toInt()
                params.y = y.toInt()
                applyPos()
                if (hypot(vx, vy) > 80f) ui.postDelayed(this, 16) else { motion = null; bubble.stretch = 0f }
            }
        }
        motion = r
        ui.post(r)
    }

    /** Free time: walks to the screen edge and climbs it like a mountain climber. */
    private fun startClimb() {
        if (expanded || menu.isOpen || AgentHub.running.value || root.visibility != View.VISIBLE) return
        stopMotion()
        val edgeX = if (params.x > maxX() / 2) maxX() else 0
        val top = (maxY() * 0.12f).toInt()
        val bot = (maxY() * 0.7f).toInt()
        val targetY = if (params.y > (top + bot) / 2) top else bot
        val toEdge = ValueAnimator.ofInt(params.x, edgeX).setDuration(700)
        toEdge.addUpdateListener { params.x = it.animatedValue as Int; applyPos() }
        val climb = ValueAnimator.ofInt(params.y, targetY).setDuration(7000)
        climb.interpolator = LinearInterpolator()
        climb.addUpdateListener { params.y = it.animatedValue as Int; applyPos() }
        val set = AnimatorSet()
        set.playSequentially(toEdge, climb)
        var cancelled = false
        set.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(animation: Animator) { cancelled = true }
            override fun onAnimationEnd(animation: Animator) {
                if (!cancelled) bubble.flash(com.phoneagent.overlay.JellyView.Mood.HAPPY, 1500)
                climbAnim = null
            }
        })
        bubble.flash(com.phoneagent.overlay.JellyView.Mood.CLIMBING, 8000)
        climbAnim = set
        set.start()
    }

    private val idleTick = object : Runnable {
        override fun run() {
            val quiet = SystemClock.uptimeMillis() - lastTouch > 60_000L
            if (quiet && AgentHub.siri.value == com.phoneagent.core.SiriState.OFF) startClimb()
            ui.postDelayed(this, 45_000L)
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
        ui.removeCallbacks(idleTick)
        stopMotion()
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
