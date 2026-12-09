package com.ztools.app.tools.video.lossless

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.ztools.app.core.Kind
import com.ztools.app.core.Storage
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

/**
 * Lossless editing through Android's sample extractor/muxer APIs.
 * Encoded packets are copied as-is; no video or audio encoder is invoked.
 */
object VideoLosslessProcessor {
    private data class Track(val index: Int, val format: MediaFormat, val mime: String)
    private data class Timeline(val firstUs: Long, val durationUs: Long)

    private class Source(
        val descriptor: ParcelFileDescriptor,
        val extractor: MediaExtractor,
    ) : Closeable {
        override fun close() {
            runCatching { extractor.release() }
            runCatching { descriptor.close() }
        }
    }

    fun parseTimeUs(value: String): Long? {
        val parts = value.trim().split(':')
        if (parts.size !in 2..3 || parts.any { it.isBlank() }) return null
        val numbers = parts.map { it.toLongOrNull() ?: return null }
        if (numbers.any { it < 0 }) return null
        val totalSeconds = if (numbers.size == 2) {
            if (numbers[1] >= 60) return null
            numbers[0] * 60 + numbers[1]
        } else {
            if (numbers[1] >= 60 || numbers[2] >= 60) return null
            numbers[0] * 3600 + numbers[1] * 60 + numbers[2]
        }
        return totalSeconds * 1_000_000L
    }

    suspend fun merge(context: Context, inputs: List<Uri>) = onIo {
        require(inputs.size >= 2) { "至少选择两个视频" }
        val formats = inputs.map { readTracks(context, it) }
        val reference = formats.first()
        require(reference.isNotEmpty()) { "未找到可合并的音视频轨道" }
        formats.drop(1).forEachIndexed { index, tracks ->
            require(matchTracks(reference, tracks) != null) {
                "第 ${index + 2} 个视频的编码参数或音视频轨道与第一个视频不同，无法无损拼接"
            }
        }
        val orientations = inputs.map { readRotation(context, it) }
        require(orientations.all { it == orientations.first() }) { "视频方向不同，无法无损拼接" }
        val temp = temporary(context, "zmerge", "mp4")
        try {
            val muxer = MediaMuxer(temp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var started = false
            try {
                val outputTrackIds = reference.map { muxer.addTrack(it.format) }
                orientations.firstOrNull()?.takeIf { it in setOf(90, 180, 270) }?.let(muxer::setOrientationHint)
                muxer.start()
                started = true
                var offsetUs = 0L
                inputs.forEachIndexed { inputIndex, uri ->
                    val inputTracks = formats[inputIndex]
                    val trackMatch = matchTracks(reference, inputTracks)
                        ?: throw IOException("视频音轨不兼容")
                    val timeline = measureTimeline(context, uri, inputTracks)
                    openSource(context, uri).use { source ->
                        val outputByInput = reference.indices.associate { referencePosition ->
                            inputTracks[trackMatch[referencePosition]].index to outputTrackIds[referencePosition]
                        }
                        source.extractor.selectAll(inputTracks)
                        copySamples(
                            source.extractor,
                            outputByInput,
                            muxer,
                            timeOffsetUs = offsetUs - timeline.firstUs,
                            endUs = null,
                        )
                    }
                    offsetUs += timeline.durationUs
                }
            } finally {
                if (started) runCatching { muxer.stop() }
                runCatching { muxer.release() }
            }
            save(context, temp, "ztools_merged", "mp4", "video/mp4", Kind.VIDEO)
        } finally {
            temp.delete()
        }
    }

    suspend fun trim(context: Context, input: Uri, startUs: Long, endUs: Long) = onIo {
        require(startUs >= 0 && endUs > startUs) { "结束时间必须晚于开始时间" }
        val tracks = readTracks(context, input)
        require(tracks.any { it.mime.startsWith("video/") }) { "所选文件没有视频轨道" }
        require(tracks.isNotEmpty()) { "未找到可截取的音视频轨道" }
        val temp = temporary(context, "ztrim", "mp4")
        try {
            val muxer = MediaMuxer(temp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var started = false
            try {
                val outputIds = tracks.map { muxer.addTrack(it.format) }
                readRotation(context, input).takeIf { it in setOf(90, 180, 270) }?.let(muxer::setOrientationHint)
                muxer.start()
                started = true
                openSource(context, input).use { source ->
                    source.extractor.selectAll(tracks)
                    if (startUs > 0) source.extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    val firstUs = source.extractor.sampleTime.takeIf { it >= 0 } ?: startUs
                    val outputByInput = tracks.indices.associate { tracks[it].index to outputIds[it] }
                    val count = copySamples(
                        source.extractor,
                        outputByInput,
                        muxer,
                        timeOffsetUs = -firstUs,
                        endUs = endUs,
                    )
                    require(count > 0) { "这个时间范围内没有可截取的样本" }
                }
            } finally {
                if (started) runCatching { muxer.stop() }
                runCatching { muxer.release() }
            }
            save(context, temp, "ztools_trimmed", "mp4", "video/mp4", Kind.VIDEO)
        } finally {
            temp.delete()
        }
    }

    suspend fun extractAudio(context: Context, input: Uri) = onIo {
        val tracks = readTracks(context, input).filter { it.mime.startsWith("audio/") }
        require(tracks.isNotEmpty()) { "所选视频没有音频轨道" }
        val temp = temporary(context, "zaudio", "m4a")
        try {
            val muxer = MediaMuxer(temp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var started = false
            try {
                val outputIds = tracks.map { muxer.addTrack(it.format) }
                muxer.start()
                started = true
                openSource(context, input).use { source ->
                    source.extractor.selectAll(tracks)
                    val firstUs = source.extractor.sampleTime.takeIf { it >= 0 } ?: 0L
                    val outputByInput = tracks.indices.associate { tracks[it].index to outputIds[it] }
                    val count = copySamples(
                        source.extractor,
                        outputByInput,
                        muxer,
                        timeOffsetUs = -firstUs,
                        endUs = null,
                    )
                    require(count > 0) { "没有找到可提取的音频样本" }
                }
            } finally {
                if (started) runCatching { muxer.stop() }
                runCatching { muxer.release() }
            }
            save(context, temp, "ztools_audio", "m4a", "audio/mp4", Kind.AUDIO)
        } finally {
            temp.delete()
        }
    }

    private suspend fun <T> onIo(block: () -> T): T = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { block() }

    private fun openSource(context: Context, uri: Uri): Source {
        val descriptor = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw IOException("无法读取所选视频")
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(descriptor.fileDescriptor)
            return Source(descriptor, extractor)
        } catch (e: Exception) {
            runCatching { extractor.release() }
            runCatching { descriptor.close() }
            throw IOException("无法打开视频：${e.message ?: "格式不受支持"}", e)
        }
    }

    private fun readTracks(context: Context, uri: Uri): List<Track> = openSource(context, uri).use { source ->
        val extractor = source.extractor
        (0 until extractor.trackCount).mapNotNull { index ->
            val format = extractor.getTrackFormat(index)
            val mime = runCatching { format.getString("mime") }.getOrNull() ?: return@mapNotNull null
            if (mime.startsWith("video/") || mime.startsWith("audio/")) Track(index, format, mime) else null
        }
    }

    /** Returns, for every reference track, the matching position in [candidate], or null. */
    private fun matchTracks(reference: List<Track>, candidate: List<Track>): List<Int>? {
        if (reference.size != candidate.size) return null
        val unused = candidate.indices.toMutableSet()
        val result = mutableListOf<Int>()
        for (track in reference) {
            val match = unused.firstOrNull { sameFormat(track.format, candidate[it].format) } ?: return null
            result += match
            unused -= match
        }
        return result
    }

    private fun sameFormat(a: MediaFormat, b: MediaFormat): Boolean {
        val keys = listOf(
            "mime", "width", "height", "frame-rate", "profile", "level",
            "sample-rate", "channel-count", "channel-mask", "aac-profile",
            "pcm-encoding", "rotation-degrees", "color-format", "language",
        )
        for (key in keys) {
            val hasA = runCatching { a.containsKey(key) }.getOrDefault(false)
            val hasB = runCatching { b.containsKey(key) }.getOrDefault(false)
            if (hasA != hasB) return false
            if (hasA) {
                val left = runCatching { a.getString(key) }.getOrNull()
                    ?: runCatching { a.getInteger(key).toString() }.getOrNull()
                    ?: runCatching { a.getLong(key).toString() }.getOrNull()
                val right = runCatching { b.getString(key) }.getOrNull()
                    ?: runCatching { b.getInteger(key).toString() }.getOrNull()
                    ?: runCatching { b.getLong(key).toString() }.getOrNull()
                if (left != right) return false
            }
        }
        for (key in listOf("csd-0", "csd-1", "csd-2")) {
            val left = runCatching { a.getByteBuffer(key)?.toByteArray() }.getOrNull()
            val right = runCatching { b.getByteBuffer(key)?.toByteArray() }.getOrNull()
            if (!left.contentEqualsNullable(right)) return false
        }
        return true
    }

    private fun ByteBuffer.toByteArray(): ByteArray {
        val copy = duplicate()
        return ByteArray(copy.remaining()).also(copy::get)
    }

    private fun ByteArray?.contentEqualsNullable(other: ByteArray?): Boolean =
        if (this == null || other == null) this == null && other == null else contentEquals(other)

    private fun MediaExtractor.selectAll(tracks: List<Track>) = tracks.forEach { selectTrack(it.index) }

    private fun measureTimeline(context: Context, uri: Uri, tracks: List<Track>): Timeline = openSource(context, uri).use { source ->
        val extractor = source.extractor
        extractor.selectAll(tracks)
        var first = Long.MAX_VALUE
        var last = 0L
        var declaredDuration = 0L
        var sampleCount = 0
        tracks.forEach { track ->
            declaredDuration = max(declaredDuration, runCatching { track.format.getLong("durationUs") }.getOrDefault(0L))
        }
        while (extractor.sampleTrackIndex >= 0) {
            val time = extractor.sampleTime
            if (time >= 0) {
                first = minOf(first, time)
                last = max(last, time)
                sampleCount++
            }
            if (!extractor.advance()) break
        }
        if (sampleCount == 0) throw IOException("视频没有可读取的媒体样本")
        val step = tracks.maxOf { track ->
            if (track.mime.startsWith("video/")) {
                val frameRate = runCatching { track.format.getInteger("frame-rate") }.getOrDefault(30).coerceAtLeast(1)
                1_000_000L / frameRate
            } else {
                val rate = runCatching { track.format.getInteger("sample-rate") }.getOrDefault(48_000).coerceAtLeast(1)
                1024_000_000L / rate
            }
        }
        val observed = last - first + step
        Timeline(first, max(declaredDuration, observed).coerceAtLeast(1L))
    }

    private fun copySamples(
        extractor: MediaExtractor,
        outputByInputTrack: Map<Int, Int>,
        muxer: MediaMuxer,
        timeOffsetUs: Long,
        endUs: Long?,
    ): Int {
        var capacity = 1 shl 20
        for (i in 0 until extractor.trackCount) {
            val format = runCatching { extractor.getTrackFormat(i) }.getOrNull() ?: continue
            val maximum = runCatching { format.getInteger("max-input-size") }.getOrDefault(0)
            capacity = max(capacity, maximum.coerceAtMost(32 shl 20))
        }
        val buffer = ByteBuffer.allocateDirect(capacity)
        val info = MediaCodec.BufferInfo()
        var copied = 0
        while (extractor.sampleTrackIndex >= 0) {
            val trackIndex = extractor.sampleTrackIndex
            val time = extractor.sampleTime
            if (endUs != null && time > endUs) break
            val outputTrack = outputByInputTrack[trackIndex]
            if (outputTrack != null) {
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size > 0) {
                    if (size > buffer.capacity()) throw IOException("视频单帧过大，无法安全复制")
                    buffer.position(0)
                    buffer.limit(size)
                    info.set(0, size, max(0L, time + timeOffsetUs), extractor.sampleFlags)
                    muxer.writeSampleData(outputTrack, buffer, info)
                    copied++
                }
            }
            if (!extractor.advance()) break
        }
        return copied
    }

    private fun readRotation(context: Context, uri: Uri): Int = runCatching {
        MediaMetadataRetriever().use { retriever ->
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        }
    }.getOrDefault(0)

    private fun temporary(context: Context, prefix: String, extension: String): File =
        File.createTempFile(prefix, ".$extension", context.cacheDir)

    private fun save(context: Context, temp: File, prefix: String, extension: String, mime: String, kind: Kind) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        Storage.save(context, temp, "${prefix}_$stamp.$extension", mime, kind)
    }
}
