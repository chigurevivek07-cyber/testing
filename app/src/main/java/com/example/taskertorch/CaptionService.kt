package com.example.taskertorch

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Reads the text that Telegram shows on the screen (this is where the live captions are).
 * It does nothing unless a capture was started in the app, and it only ever looks at Telegram.
 */
class CaptionService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var readScheduled = false
    private val readRunnable = Runnable {
        readScheduled = false
        readScreen()
    }

    // Also read the screen once a second while a capture runs. A paused video sends no events at all,
    // so without this the app could not notice that the video stopped moving.
    private val pollRunnable = object : Runnable {
        override fun run() {
            if (CaptionSession.active) readScreen()
            handler.postDelayed(this, POLL_MS)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        CaptionSession.serviceConnected = true
        handler.removeCallbacks(pollRunnable)
        handler.postDelayed(pollRunnable, POLL_MS)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        CaptionSession.serviceConnected = false
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !CaptionSession.active) return
        val packageName = event.packageName?.toString() ?: return
        if (packageName !in TELEGRAM_PACKAGES) return

        CaptionSession.noteEvent(packageName)
        // Captions change many times a second: read the screen at most every READ_DELAY_MS.
        if (!readScheduled) {
            readScheduled = true
            handler.postDelayed(readRunnable, READ_DELAY_MS)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(readRunnable)
        handler.removeCallbacks(pollRunnable)
        CaptionSession.serviceConnected = false
        super.onDestroy()
    }

    // ------------------------------------------------------------------ reading the screen

    private fun readScreen() {
        if (!CaptionSession.active) return

        val texts = ArrayList<CaptionSession.NodeText>()
        try {
            val roots = windows.mapNotNull { it.root }.ifEmpty { listOfNotNull(rootInActiveWindow) }
            for (root in roots) {
                if (root.packageName?.toString() in TELEGRAM_PACKAGES) collect(root, texts, 0)
                release(root)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        CaptionSession.onScreenTexts(texts)
    }

    /** Walks the screen's tree of views and collects every visible text. */
    private fun collect(node: AccessibilityNodeInfo, out: MutableList<CaptionSession.NodeText>, depth: Int) {
        if (depth > MAX_DEPTH) return

        if (node.isVisibleToUser) {
            val text = node.text?.toString()?.trim().orEmpty()
            val description = node.contentDescription?.toString()?.trim().orEmpty()
            val value = text.ifEmpty { description }
            if (value.isNotEmpty()) {
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                out.add(CaptionSession.NodeText(keyOf(node, bounds), value))
            }
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collect(child, out, depth + 1)
            release(child)
        }
    }

    /**
     * A name for "this box on the screen": its kind, its id if it has one, and how far down the
     * bottom edge is (rounded, because a caption box grows and moves a little).
     */
    private fun keyOf(node: AccessibilityNodeInfo, bounds: Rect): String {
        val kind = node.className?.toString()?.substringAfterLast('.') ?: "View"
        val id = node.viewIdResourceName?.substringAfterLast('/') ?: ""
        return "$kind|$id|y${bounds.bottom / 40}"
    }

    @Suppress("DEPRECATION")
    private fun release(node: AccessibilityNodeInfo?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) node?.recycle()
    }

    companion object {
        private val TELEGRAM_PACKAGES = setOf(
            "org.telegram.messenger",      // Telegram from the Play Store
            "org.telegram.messenger.web",  // Telegram from telegram.org
            "org.thunderdog.challegram"    // Telegram X
        )
        private const val READ_DELAY_MS = 250L
        private const val POLL_MS = 1000L
        private const val MAX_DEPTH = 40
    }
}
