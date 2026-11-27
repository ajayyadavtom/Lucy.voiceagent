package com.lucy.voiceagent

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * AutomationAccessibilityService: Fast, non-blocking accessibility service with strict
 * 5-second timeouts, screen reading, scrolling, clicking, and WhatsApp automation.
 */
class AutomationAccessibilityService : AccessibilityService() {

    companion object {
        var instance: AutomationAccessibilityService? = null
            private set
    }

    private val serviceScope = CoroutineScope(Dispatchers.Default + Job())
    @Volatile
    private var isWhatsAppAutomationPending = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Timber.i("AutomationAccessibilityService connected")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                accessibilityButtonController.registerAccessibilityButtonCallback(
                    object : AccessibilityButtonController.AccessibilityButtonCallback() {
                        override fun onClicked(controller: AccessibilityButtonController?) {
                            super.onClicked(controller)
                            Timber.i("Accessibility Shortcut Button Clicked -> Launching VoiceTriggerActivity")
                            VoiceTriggerActivity.launch(this@AutomationAccessibilityService)
                        }
                    }
                )
            } catch (e: Exception) {
                Timber.e(e, "Error registering accessibility button callback")
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Minimal handling to avoid main thread lag
    }

    override fun onInterrupt() {
        Timber.w("AutomationAccessibilityService interrupted")
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance == this) {
            instance = null
        }
    }

    fun triggerWhatsAppSendAutomation(contactName: String) {
        if (isWhatsAppAutomationPending) return
        isWhatsAppAutomationPending = true

        serviceScope.launch {
            val startTime = System.currentTimeMillis()
            val timeoutMs = 5000L

            try {
                while (System.currentTimeMillis() - startTime < timeoutMs && isWhatsAppAutomationPending) {
                    val clicked = withContext(Dispatchers.IO) {
                        tryClickWhatsAppSendButton()
                    }
                    if (clicked) {
                        Timber.i("WhatsApp Send button clicked successfully for %s", contactName)
                        break
                    }
                    delay(300L)
                }
            } finally {
                isWhatsAppAutomationPending = false
            }
        }
    }

    private fun tryClickWhatsAppSendButton(): Boolean {
        val rootNode = rootInActiveWindow ?: return false
        return searchAndClickSendNode(rootNode)
    }

    private fun searchAndClickSendNode(node: AccessibilityNodeInfo): Boolean {
        val viewId = node.viewIdResourceName ?: ""
        if (viewId == "com.whatsapp:id/send") {
            if (node.isClickable) {
                node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                return true
            } else {
                var parent: AccessibilityNodeInfo? = node.parent
                while (parent != null) {
                    if (parent.isClickable) {
                        parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        return true
                    }
                    parent = parent.parent
                }
            }
        }

        val contentDesc = node.contentDescription?.toString()?.lowercase() ?: ""
        val text = node.text?.toString()?.lowercase() ?: ""

        val isSendMatch = contentDesc.contains("send") || contentDesc.contains("పంపు") ||
                contentDesc.contains("పంపించు") || text.contains("send") || text.contains("పంపు")

        if (isSendMatch) {
            if (node.isClickable) {
                node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                return true
            } else {
                var parent: AccessibilityNodeInfo? = node.parent
                while (parent != null) {
                    if (parent.isClickable) {
                        parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        return true
                    }
                    parent = parent.parent
                }
            }
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (searchAndClickSendNode(child)) {
                return true
            }
        }
        return false
    }

    fun readCurrentScreenText(): String {
        val rootNode = rootInActiveWindow ?: return "Screen content is currently unavailable."
        val sb = StringBuilder()
        traverseNodes(rootNode, sb, 0, 25)
        val result = sb.toString().trim()
        return if (result.isNotBlank()) result.take(3500) else "No readable text found on screen."
    }

    private fun traverseNodes(node: AccessibilityNodeInfo, sb: StringBuilder, depth: Int, maxDepth: Int) {
        if (depth > maxDepth) return
        val text = node.text?.toString()?.trim() ?: ""
        val desc = node.contentDescription?.toString()?.trim() ?: ""
        val isClickable = node.isClickable

        val line = when {
            text.isNotBlank() && desc.isNotBlank() && text != desc -> "$text ($desc)"
            text.isNotBlank() -> text
            desc.isNotBlank() -> desc
            else -> ""
        }

        if (line.isNotBlank()) {
            val prefix = if (isClickable) "[btn] " else ""
            sb.append(prefix).append(line).append("\n")
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            traverseNodes(child, sb, depth + 1, maxDepth)
        }
    }

    fun clickElementByText(targetText: String): Boolean {
        val rootNode = rootInActiveWindow ?: return false
        return searchAndClickTextNode(rootNode, targetText.lowercase().trim())
    }

    private fun searchAndClickTextNode(node: AccessibilityNodeInfo, targetText: String): Boolean {
        val text = node.text?.toString()?.lowercase() ?: ""
        val desc = node.contentDescription?.toString()?.lowercase() ?: ""

        if ((text.contains(targetText) || desc.contains(targetText)) && targetText.isNotEmpty()) {
            if (node.isClickable) {
                node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                return true
            } else {
                var parent: AccessibilityNodeInfo? = node.parent
                while (parent != null) {
                    if (parent.isClickable) {
                        parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        return true
                    }
                    parent = parent.parent
                }
            }
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (searchAndClickTextNode(child, targetText)) {
                return true
            }
        }
        return false
    }

    fun clickFirstVideoResult(): Boolean {
        val rootNode = rootInActiveWindow ?: return false
        return searchAndClickFirstVideoNode(rootNode)
    }

    private fun searchAndClickFirstVideoNode(node: AccessibilityNodeInfo): Boolean {
        val viewId = node.viewIdResourceName ?: ""
        val text = node.text?.toString() ?: ""
        if (node.isClickable && (viewId.contains("title") || viewId.contains("thumbnail") || text.length > 5)) {
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            return true
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (searchAndClickFirstVideoNode(child)) return true
        }
        return false
    }

    fun scrollScreen(direction: String): Boolean {
        val rootNode = rootInActiveWindow ?: return false
        return scrollNodeRecursive(rootNode, direction.lowercase())
    }

    private fun scrollNodeRecursive(node: AccessibilityNodeInfo, direction: String): Boolean {
        val action = if (direction == "up") AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        if (node.isScrollable) {
            return node.performAction(action)
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (scrollNodeRecursive(child, direction)) return true
        }
        return false
    }
}
