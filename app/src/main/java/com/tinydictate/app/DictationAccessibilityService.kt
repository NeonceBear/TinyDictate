package com.tinydictate.app

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Inserts offline-transcribed text into the focused text field that was active
 * when dictation started. Zero clipboard usage. Refuses password fields and
 * aborts safely if the user switched apps/windows mid-dictation.
 */
class DictationAccessibilityService : AccessibilityService() {

    data class TargetWindow(
        val windowId: Int,
        val packageName: String?
    )

    enum class InsertResult {
        INSERTED,
        NO_SERVICE,
        NO_TARGET_FIELD,
        PASSWORD_BLOCKED,
        WINDOW_CHANGED,
        FAILED
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Never reads screen content or keylogs in the background.
    }

    override fun onInterrupt() {
        // Nothing to interrupt.
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    private fun captureActiveTarget(): TargetWindow? {
        val node = findEditableFocusedNode() ?: return null
        return try {
            if (node.isPassword) return null
            TargetWindow(
                windowId = node.windowId,
                packageName = node.packageName?.toString()
            )
        } finally {
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }

    private fun insertTextAtCursor(rawText: String, expectedTarget: TargetWindow?): InsertResult {
        val text = rawText.trim()
        if (text.isEmpty()) return InsertResult.FAILED

        val node = findEditableFocusedNode() ?: return InsertResult.NO_TARGET_FIELD
        return try {
            // 1. Refuse password fields completely (never overwrite or echo masked characters)
            if (node.isPassword) {
                return InsertResult.PASSWORD_BLOCKED
            }

            // 2. Refuse if user switched app/window since dictation began
            if (expectedTarget != null) {
                val currentPkg = node.packageName?.toString()
                if (node.windowId != expectedTarget.windowId || currentPkg != expectedTarget.packageName) {
                    return InsertResult.WINDOW_CHANGED
                }
            }

            // 3. Guard against placeholder / hint text being treated as real content
            val rawCurrent = node.text?.toString() ?: ""
            val hintText = node.hintText?.toString()
            val isHint = node.isShowingHintText ||
                (!hintText.isNullOrEmpty() && rawCurrent == hintText)
            val baseText = if (isHint) "" else rawCurrent

            // 4. If cursor position is unknown (-1), append to the END instead of index 0
            val rawStart = node.textSelectionStart
            val rawEnd = node.textSelectionEnd
            val selStart: Int
            val selEnd: Int
            if (rawStart < 0 || rawEnd < 0) {
                selStart = baseText.length
                selEnd = baseText.length
            } else {
                selStart = rawStart.coerceIn(0, baseText.length)
                selEnd = rawEnd.coerceIn(selStart, baseText.length)
            }

            val prefix = if (selStart > 0 && !baseText[selStart - 1].isWhitespace()) " " else ""
            val toInsert = "$prefix$text"
            val updated = StringBuilder(baseText)
                .replace(selStart, selEnd, toInsert)
                .toString()

            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, updated)
            }

            if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                val cursorPos = selStart + toInsert.length
                val selArgs = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursorPos)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursorPos)
                }
                node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
                InsertResult.INSERTED
            } else {
                InsertResult.FAILED
            }
        } finally {
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }

    private fun findEditableFocusedNode(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null && focused.isEditable) {
            return focused
        }
        return null
    }

    companion object {
        @Volatile
        private var instance: DictationAccessibilityService? = null

        fun isConnected(): Boolean = instance != null

        fun captureTarget(): TargetWindow? {
            return instance?.captureActiveTarget()
        }

        fun insertText(text: String, expectedTarget: TargetWindow?): InsertResult {
            val service = instance ?: return InsertResult.NO_SERVICE
            return service.insertTextAtCursor(text, expectedTarget)
        }
    }
}
