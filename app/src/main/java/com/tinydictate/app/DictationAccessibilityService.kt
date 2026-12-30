package com.tinydictate.app

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Inserts offline-transcribed text into ANY currently focused text field,
 * regardless of which keyboard app (Gboard, Samsung, SwiftKey, etc.) is active.
 */
class DictationAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // We only query the active focused input node on demand when inserting text.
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

    fun insertTextAtCursor(rawText: String): Boolean {
        val text = rawText.trim()
        if (text.isEmpty()) return false

        val node = findTargetInputNode() ?: return false
        try {
            val currentText = node.text?.toString() ?: ""
            val isHint = node.isShowingHintText
            val baseText = if (isHint) "" else currentText

            val selStart = node.textSelectionStart.coerceIn(0, baseText.length)
            val selEnd = node.textSelectionEnd.coerceIn(selStart, baseText.length)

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
                return true
            }

            // Fallback: copy to clipboard and invoke ACTION_PASTE (helps WebViews / custom editors)
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("TinyDictate", toInsert))
            return node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        } finally {
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }

    private fun findTargetInputNode(): AccessibilityNodeInfo? {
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

        fun insertText(context: Context, text: String): Boolean {
            val service = instance
            if (service != null && service.insertTextAtCursor(text)) {
                return true
            }
            // Safe fallback: put text on clipboard so the user never loses what they spoke
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("TinyDictate", text.trim()))
            return false
        }
    }
}
