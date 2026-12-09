package com.ztools.app.tools.qrcode.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * 二维码图片的三种去向。全部是阻塞 IO,必须在后台线程调用。
 *
 * - Android 10+:用 MediaStore 直接写进相册的 Pictures/瞬流,不需要任何存储权限。
 * - Android 7~9:没有无权限写相册的办法,所以改用系统"创建文档"窗口,由用户选位置,
 *   同样不需要存储权限(这里只负责把位图写进用户选好的 Uri)。
 * - 分享:先写到应用私有缓存目录,再通过 FileProvider 给接收方一个临时只读的 content:// 地址。
 */
object ImageSaver {
    const val GALLERY_FOLDER = "瞬流"
    private const val SHARE_DIR = "shared"

    @RequiresApi(Build.VERSION_CODES.Q)
    fun saveToGallery(context: Context, bitmap: Bitmap, baseName: String): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$baseName.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + GALLERY_FOLDER)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: throw IOException("无法在相册中创建文件")
        try {
            val stream = resolver.openOutputStream(uri) ?: throw IOException("无法写入相册文件")
            stream.use { writePng(bitmap, it) }
            val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            // 更新没有生效(返回 0 行)时,图片会一直停在"待处理"状态,相册里看不到。
            // 必须当作保存失败:抛出异常,由下面的 catch 删除半成品,界面也会提示失败而不是"已保存"。
            val updatedRows = resolver.update(uri, done, null, null)
            if (updatedRows < 1) throw IOException("无法把图片发布到相册(IS_PENDING 更新未生效)")
        } catch (e: Exception) {
            // 写到一半失败:删掉残留的半成品,别在相册里留下坏图
            try {
                resolver.delete(uri, null, null)
            } catch (ignored: Exception) {
                // 删除失败也无能为力
            }
            throw e
        }
        return uri
    }

    /** 写入用户通过系统"创建文档"窗口选好的位置(Android 7~9 的保存路径)。 */
    fun writeToUri(context: Context, uri: Uri, bitmap: Bitmap) {
        val stream = context.contentResolver.openOutputStream(uri) ?: throw IOException("无法写入所选位置")
        stream.use { writePng(bitmap, it) }
    }

    /** 写入缓存目录并返回可分享的 content:// 地址。每次分享前先清掉上一次留下的临时文件。 */
    fun writeShareFile(context: Context, bitmap: Bitmap, baseName: String): Uri {
        val dir = File(context.cacheDir, SHARE_DIR)
        if (!dir.exists() && !dir.mkdirs()) throw IOException("无法创建缓存目录")
        dir.listFiles()?.forEach { it.delete() }

        val file = File(dir, "$baseName.png")
        FileOutputStream(file).use { writePng(bitmap, it) }
        return FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
    }

    private fun writePng(bitmap: Bitmap, out: java.io.OutputStream) {
        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
            throw IOException("PNG 编码失败")
        }
        out.flush()
    }
}
