package com.ztools.app.core.util

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.ztools.app.tools.qrcode.logic.ContentKind
import com.ztools.app.tools.qrcode.logic.LinkSafety

object IntentUtil {
    /**
     * 用系统浏览器打开链接。只在用户点击按钮时调用。
     * 这里会再校验一次:不是合法的 http/https 链接就直接拒绝,
     * 即使上层代码出错,也不可能把 javascript:、intent:、file: 之类交给系统。
     */
    fun openWebLink(context: Context, rawUrl: String): Boolean {
        val kind = LinkSafety.classify(rawUrl)
        if (kind !is ContentKind.WebLink) return false
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(kind.url)).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
            }
            context.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            false
        } catch (e: SecurityException) {
            false
        }
    }

    fun shareText(context: Context, text: String, chooserTitle: String): Boolean {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        return startChooser(context, send, chooserTitle)
    }

    fun shareImage(context: Context, imageUri: Uri, chooserTitle: String): Boolean {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, imageUri)
            clipData = ClipData.newRawUri("瞬流", imageUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return startChooser(context, send, chooserTitle)
    }

    /** 打开本应用的系统设置页,用户可以在那里重新开启相机权限。 */
    fun openAppSettings(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            false
        }
    }

    private fun startChooser(context: Context, send: Intent, chooserTitle: String): Boolean {
        return try {
            val chooser = Intent.createChooser(send, chooserTitle).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(chooser)
            true
        } catch (e: ActivityNotFoundException) {
            false
        } catch (e: SecurityException) {
            false
        }
    }
}
