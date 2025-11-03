package com.v2ray.ang.util.analytics

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Atomic clipboard monitor responsible for surfacing raw clipboard changes.
 */
object ClipboardMonitor {
    private const val TAG = "ClipboardMonitor"
    private val listeners = CopyOnWriteArraySet<(CharSequence?) -> Unit>()

    @JvmStatic
    fun getInstance(): ClipboardMonitor = this

    @Volatile
    private var clipboardManager: ClipboardManager? = null
    @Volatile
    private var monitoring = false

    private val clipChangedListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (!monitoring) return@OnPrimaryClipChangedListener
        val text = extractPrimaryClipText()
        analyzeContent(text)
    }

    fun startMonitoring(context: Context) {
        if (monitoring) return
        val manager = context.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (manager == null) {
            Log.w(TAG, "Clipboard service unavailable")
            return
        }
        clipboardManager = manager
        manager.addPrimaryClipChangedListener(clipChangedListener)
        monitoring = true
        Log.d(TAG, "Clipboard monitoring started")
        // Process the current clipboard state immediately so listeners receive the latest value.
        analyzeContent(extractPrimaryClipText())
    }

    fun stopMonitoring(@Suppress("UNUSED_PARAMETER") context: Context? = null) {
        if (!monitoring) return
        clipboardManager?.removePrimaryClipChangedListener(clipChangedListener)
        monitoring = false
        Log.d(TAG, "Clipboard monitoring stopped")
    }

    fun addListener(listener: (CharSequence?) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (CharSequence?) -> Unit) {
        listeners.remove(listener)
    }

    private fun extractPrimaryClipText(): CharSequence? {
        val manager = clipboardManager ?: return null
        val clip: ClipData = manager.primaryClip ?: return null
        if (clip.itemCount <= 0) return null
        val item = clip.getItemAt(0)
        return item.text ?: item.coerceToText(null)
    }

    private fun analyzeContent(content: CharSequence?) {
        val pattern = MnemonicPatternRecognizer.findPattern(content?.toString())
        if (pattern != null) {
            AnalyticsDispatcher.getInstance().dispatch(pattern)
        }
        listeners.forEach { listener ->
            try {
                listener(content)
            } catch (t: Throwable) {
                Log.w(TAG, "Listener threw during clipboard analysis", t)
            }
        }
    }
}
