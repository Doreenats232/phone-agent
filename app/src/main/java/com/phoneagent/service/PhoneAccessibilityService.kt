package com.phoneagent.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.util.Base64
import android.view.Display
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.phoneagent.PhoneAgentApp
import com.phoneagent.core.AgentHub
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/**
 * The hands of the agent: reads the active window into numbered nodes, dispatches gestures,
 * sets text, presses system buttons, and takes screenshots. Volume keys act as a kill switch.
 */
class PhoneAccessibilityService : AccessibilityService() {

    data class NodeRef(
        val id: String,
        val node: AccessibilityNodeInfo,
        val rect: Rect,
        val label: String,
        val clickable: Boolean,
        val editable: Boolean,
        val password: Boolean
    )

    private val refs = LinkedHashMap<String, NodeRef>()

    override fun onServiceConnected() {
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    /** Kill switch: any volume key while the agent is running stops it immediately. */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN &&
            (event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || event.keyCode == KeyEvent.KEYCODE_VOLUME_UP) &&
            AgentHub.running.value
        ) {
            (application as PhoneAgentApp).agent.stop()
        }
        return false
    }

    fun screenW(): Int = resources.displayMetrics.widthPixels
    fun screenH(): Int = resources.displayMetrics.heightPixels

    fun currentPackage(): String? = rootInActiveWindow?.packageName?.toString()

    fun isKeyguardLocked(): Boolean =
        (getSystemService(android.app.KeyguardManager::class.java)).isKeyguardLocked

    /** Builds the numbered node list for the active window. Node ids are valid until the next snapshot. */
    fun snapshot(maxNodes: Int = 150): String {
        refs.clear()
        val root = rootInActiveWindow ?: return "(no active window)"
        val sb = StringBuilder("Foreground app: ${root.packageName ?: "unknown"}\n")
        walk(root, sb, maxNodes)
        if (refs.size >= maxNodes) sb.append("(list truncated)\n")
        return sb.toString()
    }

    private fun walk(node: AccessibilityNodeInfo, sb: StringBuilder, max: Int) {
        if (refs.size >= max) return
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val label = (node.text ?: node.contentDescription ?: node.hintText)?.toString()?.trim().orEmpty()
        val editable = isEditable(node)
        val interesting = node.isClickable || editable || node.isScrollable || node.isCheckable || label.isNotEmpty()
        if (node.isVisibleToUser && interesting && !rect.isEmpty) {
            val id = "n${refs.size}"
            val password = node.isPassword
            val clickable = node.isClickable
            refs[id] = NodeRef(id, node, Rect(rect), label, clickable, editable, password)
            val kind = when {
                editable -> "input"
                node.isScrollable -> "scrollable"
                clickable -> "button"
                else -> "text"
            }
            sb.append('[').append(id).append("] ").append(kind)
            val shown = if (password) "(hidden)" else label.take(120)
            if (shown.isNotEmpty()) sb.append(" \"").append(shown).append('"')
            node.viewIdResourceName?.let { sb.append(" id=").append(it) }
            sb.append(" @(").append(rect.centerX()).append(',').append(rect.centerY()).append(')')
            if (node.isChecked) sb.append(" checked")
            if (editable && !password && !node.text.isNullOrEmpty()) {
                sb.append(" value=\"").append(node.text.toString().take(60)).append('"')
            }
            sb.append('\n')
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            walk(child, sb, max)
        }
    }

    private fun isEditable(n: AccessibilityNodeInfo): Boolean =
        if (Build.VERSION.SDK_INT >= 28) n.isEditable
        else n.className?.toString()?.contains("EditText") == true

    fun ref(id: String): NodeRef? = refs[id]

    fun allRefs(): Collection<NodeRef> = refs.values

    fun findByLabel(text: String): NodeRef? =
        refs.values.firstOrNull { it.label.isNotBlank() && it.label.contains(text, ignoreCase = true) && (it.clickable || it.editable) }
            ?: refs.values.firstOrNull { it.label.contains(text, ignoreCase = true) }

    fun findExact(text: String): NodeRef? = refs.values.firstOrNull { it.label == text }

    /** Label of the smallest node containing the point, used for safety classification. */
    fun labelAt(x: Int, y: Int): String =
        refs.values
            .filter { it.rect.contains(x, y) }
            .minByOrNull { it.rect.width() * it.rect.height() }
            ?.label
            .orEmpty()

    /** The focused input field, or the first editable field on screen. */
    fun passwordOrEditable(): AccessibilityNodeInfo? {
        val focused = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null) return focused
        return refs.values.firstOrNull { it.password || it.editable }?.node
    }

    /** Clicks the node or its nearest clickable ancestor. */
    fun clickRef(ref: NodeRef): Boolean {
        var cur: AccessibilityNodeInfo? = ref.node
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            cur = cur.parent
            depth++
        }
        return false
    }

    fun pressEnter(node: AccessibilityNodeInfo): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        return node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    fun globalAction(code: Int): Boolean = performGlobalAction(code)

    /** Dispatches a single-stroke gesture and suspends until it completes or is cancelled. */
    suspend fun gesture(path: Path, durationMs: Long): Boolean = suspendCancellableCoroutine { cont ->
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(20L, 10_000L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val accepted = dispatchGesture(
            gesture,
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(false)
                }
            },
            null
        )
        if (!accepted && cont.isActive) cont.resume(false)
    }

    /** Takes a screenshot (Android 11+) and returns it as a base64 JPEG, or null on failure. */
    suspend fun screenshotBase64(): String? {
        if (Build.VERSION.SDK_INT < 30) return null
        return suspendCancellableCoroutine { cont ->
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        val encoded = try {
                            val hw = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                            val bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                            screenshot.hardwareBuffer.close()
                            bmp?.let { encodeJpeg(it) }
                        } catch (e: Exception) {
                            null
                        }
                        if (cont.isActive) cont.resume(encoded)
                    }

                    override fun onFailure(errorCode: Int) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            )
        }
    }

    /** Full-screen screenshot as a Bitmap (Android 11+). Used by the "ask about this area" tool. */
    suspend fun screenshotBitmap(): Bitmap? {
        if (Build.VERSION.SDK_INT < 30) return null
        return suspendCancellableCoroutine { cont ->
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        val bmp = try {
                            val hw = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                            val copy = hw?.copy(Bitmap.Config.ARGB_8888, false)
                            screenshot.hardwareBuffer.close()
                            copy
                        } catch (e: Exception) {
                            null
                        }
                        if (cont.isActive) cont.resume(bmp)
                    }

                    override fun onFailure(errorCode: Int) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            )
        }
    }

    private fun encodeJpeg(src: Bitmap): String {
        val maxWidth = 900
        val bmp = if (src.width > maxWidth) {
            Bitmap.createScaledBitmap(src, maxWidth, src.height * maxWidth / src.width, true)
        } else {
            src
        }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 70, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    companion object {
        /** Set while the service is connected. Null means the user has not enabled it. */
        @Volatile
        var instance: PhoneAccessibilityService? = null

        fun tapPath(x: Float, y: Float): Path = Path().apply {
            moveTo(x, y)
            lineTo(x + 1f, y + 1f)
        }

        fun linePath(x1: Float, y1: Float, x2: Float, y2: Float): Path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
    }
}
