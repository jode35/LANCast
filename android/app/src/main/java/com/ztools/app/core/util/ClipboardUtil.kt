package com.ztools.app.core.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

object ClipboardUtil {
    /** 读取剪贴板里的文字;剪贴板为空或不是文字时返回 null。 */
    fun readText(context: Context): String? {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        return try {
            val clip = manager.primaryClip ?: return null
            if (clip.itemCount == 0) return null
            val text = clip.getItemAt(0).coerceToText(context)?.toString()
            if (text.isNullOrBlank()) null else text
        } catch (e: SecurityException) {
            null
        }
    }

    fun copyText(context: Context, text: String): Boolean {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        return try {
            manager.setPrimaryClip(ClipData.newPlainText("瞬流", text))
            true
        } catch (e: SecurityException) {
            false
        }
    }
}
