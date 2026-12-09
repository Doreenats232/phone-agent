package com.phoneagent.service

import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay

/**
 * Unlocks a standard (non-secure-hardware) PIN keyguard:
 * swipe up to reveal the PIN pad, type the PIN into the field, then press OK/Enter.
 * Falls back to tapping keypad digit buttons when the field refuses text.
 */
object Unlocker {

    suspend fun unlock(svc: PhoneAccessibilityService, pin: String): String {
        if (!svc.isKeyguardLocked()) return "Phone is already unlocked."

        val w = svc.screenW().toFloat()
        val h = svc.screenH().toFloat()
        svc.gesture(PhoneAccessibilityService.linePath(w / 2, h * 0.92f, w / 2, h * 0.30f), 280)
        delay(900)

        svc.snapshot()
        val field = svc.passwordOrEditable()
        var typed = false
        if (field != null) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, pin)
            }
            typed = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }

        if (!typed) {
            for (digit in pin) {
                svc.snapshot()
                val key = svc.findExact(digit.toString())
                    ?: return "Could not find the PIN pad. Secure lock screens block automation on this device."
                svc.clickRef(key)
                delay(140)
            }
        }

        svc.snapshot()
        val submit = svc.allRefs().firstOrNull {
            it.label.equals("OK", true) || it.label.equals("Enter", true) ||
                it.label.equals("Done", true) || it.label.equals("Unlock", true)
        }
        if (submit != null) {
            svc.clickRef(submit)
        } else if (field != null) {
            svc.pressEnter(field)
        }
        delay(1200)
        return if (!svc.isKeyguardLocked()) "Unlocked." else "Still locked. Check the PIN or the lock-screen type."
    }
}
