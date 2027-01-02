package com.lumiai.voice

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class UmiAccessibilityService : AccessibilityService() {

    companion object {
        var instance: UmiAccessibilityService? = null

        fun isEnabled(): Boolean = instance != null

        fun scrollDown(): Boolean = instance?.performSwipe(upwardFinger = true) == true
        fun scrollUp(): Boolean = instance?.performSwipe(upwardFinger = false) == true
        fun tapCenter(): Boolean = instance?.performTapNormalized(0.5f, 0.45f) == true
        fun goBack(): Boolean = instance?.performGlobalAction(GLOBAL_ACTION_BACK) == true
        fun goHome(): Boolean = instance?.performGlobalAction(GLOBAL_ACTION_HOME) == true

        fun tapByText(target: String): Boolean = instance?.findAndClickByText(target) == true
        fun typeAndSendMessage(message: String): Boolean = instance?.fillInputAndClickSend(message) == true
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // ไม่เก็บข้อมูลหน้าจอใด ๆ — ทำงานเฉพาะตอนผู้ใช้สั่งด้วยเสียงเท่านั้น
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance == this) instance = null
        super.onDestroy()
    }

    private fun performSwipe(upwardFinger: Boolean): Boolean {
        return try {
            val dm = resources.displayMetrics
            val x = dm.widthPixels * 0.5f
            val startY = if (upwardFinger) dm.heightPixels * 0.78f else dm.heightPixels * 0.28f
            val endY = if (upwardFinger) dm.heightPixels * 0.24f else dm.heightPixels * 0.78f
            val path = Path().apply {
                moveTo(x, startY)
                lineTo(x, endY)
            }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 320))
                .build()
            dispatchGesture(gesture, null, null)
        } catch (_: Exception) {
            false
        }
    }

    private fun performTapNormalized(nx: Float, ny: Float): Boolean {
        return try {
            val dm = resources.displayMetrics
            val x = dm.widthPixels * nx
            val y = dm.heightPixels * ny
            val path = Path().apply { moveTo(x, y) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
                .build()
            dispatchGesture(gesture, null, null)
        } catch (_: Exception) {
            false
        }
    }

    private fun findAndClickByText(target: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val clean = target.trim().lowercase()
        if (clean.isEmpty()) return false
        val found = findNodeMatching(root) { node ->
            val txt = node.text?.toString()?.lowercase().orEmpty()
            val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
            txt.contains(clean) || desc.contains(clean)
        } ?: return false
        return clickSelfOrParent(found)
    }

    private fun fillInputAndClickSend(message: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val editNode = findNodeMatching(root) { node ->
            node.isEditable || node.className?.toString()?.contains("EditText", ignoreCase = true) == true
        } ?: return false

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, message)
        }
        val setOk = editNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!setOk) return false

        // รอเล็กน้อยให้ปุ่มส่งปรากฏ แล้วกดปุ่มส่ง
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            try {
                val activeRoot = rootInActiveWindow ?: return@postDelayed
                val sendKeywords = listOf("ส่ง", "send", "전송", "보내기")
                val sendBtn = findNodeMatching(activeRoot) { node ->
                    val txt = node.text?.toString()?.lowercase().orEmpty()
                    val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
                    val viewId = node.viewIdResourceName?.lowercase().orEmpty()
                    sendKeywords.any { kw -> txt == kw || desc.contains(kw) } || viewId.contains("send")
                }
                if (sendBtn != null) {
                    clickSelfOrParent(sendBtn)
                }
            } catch (_: Exception) {
            }
        }, 250L)
        return true
    }

    private fun findNodeMatching(
        root: AccessibilityNodeInfo?,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (root == null) return null
        if (predicate(root)) return root
        for (i in 0 until root.childCount) {
            val child = root.getChild(i) ?: continue
            val result = findNodeMatching(child, predicate)
            if (result != null) return result
        }
        return null
    }

    private fun clickSelfOrParent(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var hops = 0
        while (cur != null && hops < 5) {
            if (cur.isClickable) {
                return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            cur = cur.parent
            hops++
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }
}
