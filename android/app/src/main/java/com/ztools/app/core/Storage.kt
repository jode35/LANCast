package com.ztools.app.core

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File
import java.io.IOException

object Storage {
    fun folderLabel(kind: Kind): String = when (kind) {
        Kind.VIDEO -> "Movies/瞬流"
        Kind.IMAGE -> "Pictures/瞬流"
        Kind.AUDIO -> "Music/瞬流"
    }

    fun mimeOf(ext: String, kind: Kind): String {
        val fromExt = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.lowercase())
        if (fromExt != null) return fromExt
        return when (kind) {
            Kind.VIDEO -> "video/mp4"
            Kind.AUDIO -> "audio/mpeg"
            Kind.IMAGE -> "image/jpeg"
        }
    }

    /** 把临时文件写入系统相册/音乐库（Android 10+ 无需存储权限），返回 content:// Uri */
    fun save(ctx: Context, src: File, displayName: String, mime: String, kind: Kind): Uri {
        val resolver = ctx.contentResolver
        val collection: Uri
        val relPath: String
        when (kind) {
            Kind.VIDEO -> {
                collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                relPath = Environment.DIRECTORY_MOVIES + "/瞬流"
            }
            Kind.IMAGE -> {
                collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                relPath = Environment.DIRECTORY_PICTURES + "/瞬流"
            }
            Kind.AUDIO -> {
                collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                relPath = Environment.DIRECTORY_MUSIC + "/瞬流"
            }
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("无法创建媒体文件")
        try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("无法写入媒体文件")
            out.use { o -> src.inputStream().use { i -> i.copyTo(o) } }
            val done = ContentValues()
            done.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, done, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }
}
