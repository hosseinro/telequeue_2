package ir.telequeue.app

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

class TelegramPasteAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var lastPastedText: String? = null
    private var lastPastedAt: Long = 0L
    private var sawNonEmptyAfterPaste: Boolean = false
    private var isWatching: Boolean = false

    companion object {
        @Volatile
        var instance: TelegramPasteAccessibilityService? = null
            private set

        private val IGNORED_PACKAGES = setOf(
            "ir.telequeue.app",
            "com.android.systemui"
        )

        private val KNOWN_HINT_TEXTS = setOf(
            "message",
            "پیام",
            "broadcast",
            "caption",
            "reply"
        )
    }

    private val watchRunnable = object : Runnable {
        override fun run() {
            if (!QueueStateCoordinator.isRunning) {
                isWatching = false
                return
            }
            checkAndPasteNextIfCleared()
            if (QueueStateCoordinator.isRunning) {
                handler.postDelayed(this, 260L)
            } else {
                isWatching = false
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        stopWatching()
    }

    override fun onInterrupt() {
        stopWatching()
        QueueStateCoordinator.stop()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (!QueueStateCoordinator.isRunning) return
        val pkg = event.packageName?.toString()
        if (pkg != null && pkg in IGNORED_PACKAGES) return

        ensureWatching()
        checkAndPasteNextIfCleared()
    }

    fun pasteNow(text: String): Boolean {
        val editNode = findBottomMostTelegramInputNode() ?: return false
        val ok = pasteIntoNode(editNode, text)
        if (ok) {
            ensureWatching()
        }
        return ok
    }

    fun stopWatching() {
        isWatching = false
        handler.removeCallbacks(watchRunnable)
    }

    private fun ensureWatching() {
        if (!isWatching && QueueStateCoordinator.isRunning) {
            isWatching = true
            handler.removeCallbacks(watchRunnable)
            handler.postDelayed(watchRunnable, 260L)
        }
    }

    private fun checkAndPasteNextIfCleared() {
        if (!QueueStateCoordinator.isRunning || !QueueStateCoordinator.waitingForClear) return

        val elapsed = System.currentTimeMillis() - lastPastedAt
        // مهلت کوتاه بلافاصله پس از جایگذاری تا متن در تلگرام بنشیند
        if (elapsed < 380L) return

        val editNode = findBottomMostTelegramInputNode() ?: return
        editNode.refresh()
        val currentText = extractActualText(editNode)

        if (currentText.isNotEmpty()) {
            sawNonEmptyAfterPaste = true
            return
        }

        // اگر فیلد خالی شده (یا پس از ارسال پاک شده یا کاربر خالی کرده) پیام بعدی را جایگذاری کن
        if (sawNonEmptyAfterPaste || elapsed >= 550L) {
            val nextMsg = QueueStateCoordinator.consumeNextOnClear(this)
            if (nextMsg != null) {
                pasteIntoNode(editNode, nextMsg)
            } else {
                stopWatching()
            }
        }
    }

    private fun pasteIntoNode(node: AccessibilityNodeInfo, text: String): Boolean {
        lastPastedText = text
        lastPastedAt = System.currentTimeMillis()
        sawNonEmptyAfterPaste = false

        node.refresh()
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val setSuccess = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (setSuccess) {
            sawNonEmptyAfterPaste = true
            return true
        }

        // روش پشتیبان با کلیپ‌بورد و ACTION_PASTE
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("TeleQueue", text))
        val pasteSuccess = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        if (pasteSuccess) {
            sawNonEmptyAfterPaste = true
        }
        return pasteSuccess
    }

    private fun extractActualText(node: AccessibilityNodeInfo): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText) {
            return ""
        }
        val raw = node.text?.toString()?.trim() ?: ""
        if (raw.isEmpty()) return ""

        val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            node.hintText?.toString()?.trim()
        } else {
            null
        }
        if (hint != null && raw == hint) return ""
        if (raw.lowercase() in KNOWN_HINT_TEXTS && raw != lastPastedText?.trim()) return ""
        return raw
    }

    private fun findBottomMostTelegramInputNode(): AccessibilityNodeInfo? {
        val candidates = mutableListOf<AccessibilityNodeInfo>()

        // جستجو در تمام پنجره‌های فعال (در اندروید ۱۱ وجود کیبورد یا دکمه شناور می‌تواند rootInActiveWindow را تغییر دهد)
        val windowList = windows
        if (windowList != null) {
            for (win in windowList) {
                if (win.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val root = win.root ?: continue
                val pkg = root.packageName?.toString()
                if (pkg != null && pkg in IGNORED_PACKAGES) continue
                collectEditableNodes(root, candidates)
            }
        }

        if (candidates.isEmpty()) {
            val activeRoot = rootInActiveWindow
            val pkg = activeRoot?.packageName?.toString()
            if (activeRoot != null && (pkg == null || pkg !in IGNORED_PACKAGES)) {
                collectEditableNodes(activeRoot, candidates)
            }
        }

        if (candidates.isEmpty()) return null

        // کادر تایپ چت تلگرام همیشه پایین‌ترین فیلد متنی قابل ویرایش روی صفحه است
        val rect = Rect()
        return candidates.maxByOrNull { node ->
            node.getBoundsInScreen(rect)
            rect.bottom
        }
    }

    private fun collectEditableNodes(
        node: AccessibilityNodeInfo?,
        out: MutableList<AccessibilityNodeInfo>
    ) {
        if (node == null) return
        if (node.isEditable && node.isVisibleToUser) {
            out.add(node)
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectEditableNodes(child, out)
        }
    }
}
