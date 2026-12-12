package com.whale.hand.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import com.whale.hand.agent.VisionClient
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

object VideoAnalyzer {

    private const val TAG = "VideoAnalyzer"
    private const val MAX_FPS = 120
    private const val MIN_FPS = 1
    private const val DEFAULT_FPS = 30
    private const val PHASE_DEDUP = "去重中"
    private const val PHASE_ANALYZE = "分析中"
    private const val JPEG_QUALITY = 85
    private const val MAX_FRAME_SIDE = 1_280
    private const val PARALLEL = 6
    private const val IN_FLIGHT = PARALLEL * 1

    private const val THUMB_W = 64
    private const val THUMB_H = 36
    private const val SCENE_DIFF_THRESHOLD = 40
    private const val PROGRESS_EVERY = 60
    private const val CODEC_TIMEOUT_US = 10_000L
    private const val MAX_IDLE = 500
    private const val FALLBACK_INTERVAL_MS = 500L
    private const val SUBTITLE_LIMIT = 4_000
    private const val SUMMARY_SUBTITLE_LIMIT = 500
    private const val SUBTITLE_BUF = 256 * 1024
    private const val SUBTITLE_MAX_SAMPLES = 5_000

    private const val ETA_WINDOW = 10

    data class FrameDesc(val timeMs: Long, val desc: String)

    data class Result(
        val durationMs: Long,
        val totalFrames: Int,
        val frames: List<FrameDesc>,
        val failedFrames: Int = 0,
        val metadata: String? = null,
        val subtitle: String? = null,
        val error: String? = null
    )

    fun analyze(
        ctx: Context,
        uri: Uri,
        question: String = "",
        onProgress: (mediaTimeMs: Long, durationMs: Long, done: Int, total: Int, etaSec: Int) -> Unit,
        isCancelled: () -> Boolean = { false },
        onPhase: (String) -> Unit = {},
        confirmFrames: (Int) -> Boolean = { true }
    ): Result {
        val retriever = MediaMetadataRetriever()
        val pool = Executors.newFixedThreadPool(PARALLEL)
        val sem = Semaphore(IN_FLIGHT)
        val descs = Collections.synchronizedList(ArrayList<FrameDesc>())
        val failed = AtomicInteger(0)
        val doneCount = AtomicInteger(0)
        val submittedTotal = AtomicInteger(0)
        val completions = Collections.synchronizedList(ArrayList<Long>())
        val startAt = System.currentTimeMillis()

        var metadata: String? = null
        var subtitle: String? = null
        var prevThumb: Bitmap? = null

        return try {
            retriever.setDataSource(ctx, uri)
            val duration = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION
            )?.toLongOrNull() ?: 0L
            metadata = buildMetadata(
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            )
            if (duration <= 0L) {
                pool.shutdown()
                return Result(0, 0, emptyList(), metadata = metadata, error = "读不到视频时长")
            }
            subtitle = extractSubtitle(ctx, uri)

            val rate = readFrameRate(ctx, uri).coerceIn(MIN_FPS, MAX_FPS)
            val keep = ArrayList<Long>(1024)
            var cancelled = false

            onPhase(PHASE_DEDUP)
            var samples = 0
            val stepMs = (1000L / rate).coerceAtLeast(1L)
            var nextMs = 0L
            val seqOk = sampleSequence(ctx, uri, { timeMs, thumb ->
                if (timeMs >= nextMs) {
                    nextMs = timeMs + stepMs
                    val prev = prevThumb
                    if (prev == null || thumbDiff(prev, thumb) > SCENE_DIFF_THRESHOLD) {
                        keep.add(timeMs)
                        prevThumb = thumb
                        runCatching { prev?.recycle() }
                    } else {
                        runCatching { thumb.recycle() }
                    }
                } else {
                    runCatching { thumb.recycle() }
                }
                if (samples % PROGRESS_EVERY == 0) {
                    onProgress(timeMs, duration, 0, 0, 0)
                }
                samples++
                !isCancelled()
            }, isCancelled)

            if (!seqOk && !isCancelled()) {
                Log.w(TAG, "sequence decode unusable, fallback to retriever")
                runCatching { prevThumb?.recycle() }
                prevThumb = null
                keep.clear()
                samples = 0
                var fallbackAt = 0L
                while (fallbackAt < duration) {
                    if (isCancelled()) {
                        cancelled = true
                        break
                    }
                    val raw = runCatching {
                        retriever.getScaledFrameAtTime(
                            fallbackAt * 1000L,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            THUMB_W,
                            THUMB_H
                        )
                    }.getOrNull()
                    val cur = if (raw == null) null else fitThumb(raw)
                    if (cur !== raw) runCatching { raw?.recycle() }
                    if (cur != null) {
                        val prev = prevThumb
                        if (prev == null) {
                            keep.add(fallbackAt)
                            prevThumb = cur
                        } else if (thumbDiff(prev, cur) > SCENE_DIFF_THRESHOLD) {
                            keep.add(fallbackAt)
                            runCatching { prev.recycle() }
                            prevThumb = cur
                        } else {
                            runCatching { cur.recycle() }
                        }
                    }
                    if (samples % PROGRESS_EVERY == 0) {
                        onProgress(fallbackAt, duration, 0, 0, 0)
                    }
                    samples++
                    fallbackAt += FALLBACK_INTERVAL_MS
                }
            }
            if (isCancelled()) cancelled = true

            val picks: List<Long> = keep
            Log.d(
                TAG,
                "dedup mode=" + (if (seqOk) "seq" else "retriever") +
                    " fps=" + rate + " samples=" + samples +
                    " keep=" + keep.size + " send=" + picks.size
            )
            if (!cancelled && picks.size > 1000 && !confirmFrames(picks.size)) {
                pool.shutdownNow()
                return Result(
                    duration, picks.size, emptyList(),
                    metadata = metadata, subtitle = subtitle,
                    error = "已取消（帧数超限未确认）"
                )
            }
            onPhase(PHASE_ANALYZE)

            val totalSec = (duration / 1000).toInt()
            var i = 0
            while (i < picks.size) {
                if (cancelled || isCancelled()) {
                    cancelled = true
                    break
                }
                val tsMs = picks[i]
                if (!acquireSlot(sem, isCancelled)) {
                    cancelled = true
                    break
                }
                val bmp = runCatching {
                    retriever.getFrameAtTime(tsMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                }.getOrNull()
                val jpeg = if (bmp != null) encodeOriginal(bmp) else null
                if (bmp != null) runCatching { bmp.recycle() }

                if (jpeg == null) {
                    failed.incrementAndGet()
                    sem.release()
                } else {
                    val sec = (tsMs / 1000).toInt()
                    submittedTotal.incrementAndGet()
                    pool.submit {
                        try {
                            if (isCancelled()) return@submit
                            val desc = runCatching {
                                VisionClient.describeVideoFrame(jpeg, sec, totalSec, question)
                            }.getOrElse {
                                failed.incrementAndGet()
                                ""
                            }
                            if (desc.isNotBlank()) {
                                descs.add(FrameDesc(tsMs, desc.replace("\n", " ")))
                            }
                        } finally {
                            sem.release()
                            val done = doneCount.incrementAndGet()
                            recordCompletion(completions)
                            if (!isCancelled()) {
                                val totalNow = submittedTotal.get()
                                onProgress(
                                    tsMs, duration, done, totalNow,
                                    etaSeconds(done, totalNow, completions, startAt)
                                )
                            }
                        }
                    }
                    if (!isCancelled()) {
                        onProgress(tsMs, duration, doneCount.get(), submittedTotal.get(), 0)
                    }
                }
                i++
            }

            if (cancelled) {
                pool.shutdownNow()
            } else {
                pool.shutdown()
            }
            var waitedMs = 0L
            while (!pool.awaitTermination(300L, TimeUnit.MILLISECONDS)) {
                waitedMs += 300L
                if (isCancelled()) {
                    cancelled = true
                    break
                }
                if (waitedMs >= 120_000L) break
            }
            if (cancelled) {
                pool.shutdownNow()
                runCatching { pool.awaitTermination(3L, TimeUnit.SECONDS) }
            }

            val snapshot = synchronized(descs) { ArrayList(descs).sortedBy { it.timeMs } }
            if (cancelled) {
                Result(
                    duration, submittedTotal.get(), snapshot,
                    failedFrames = failed.get(),
                    metadata = metadata, subtitle = subtitle, error = "已取消"
                )
            } else {
                Result(
                    duration, submittedTotal.get(), snapshot,
                    failedFrames = failed.get(),
                    metadata = metadata, subtitle = subtitle
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "analyze failed", e)
            runCatching { pool.shutdownNow() }
            Result(
                0, 0, emptyList(),
                metadata = metadata, subtitle = subtitle,
                error = e.message ?: "视频解析失败"
            )
        } finally {
            runCatching { prevThumb?.recycle() }
            runCatching { retriever.release() }
        }
    }

    private fun sampleSequence(
        ctx: Context,
        uri: Uri,
        onFrame: (timeMs: Long, thumb: Bitmap) -> Boolean,
        isCancelled: () -> Boolean
    ): Boolean {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(ctx, uri, null)
            var track = -1
            var trackFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = runCatching { extractor.getTrackFormat(i) }.getOrNull() ?: continue
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (!mime.startsWith("video/", true)) continue
                track = i
                trackFormat = format
                break
            }
            if (track < 0) return false
            val format = trackFormat ?: return false
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.isEmpty()) return false
            val frameW = runCatching { format.getInteger(MediaFormat.KEY_WIDTH) }.getOrDefault(0)
            val frameH = runCatching { format.getInteger(MediaFormat.KEY_HEIGHT) }.getOrDefault(0)
            if (frameW <= 0 || frameH <= 0) return false
            val crop = cropRectOf(format, frameW, frameH)
            extractor.selectTrack(track)

            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()

            val info = MediaCodec.BufferInfo()
            var colorFormat = 0
            var stride = frameW
            var sliceHeight = frameH
            var inputDone = false
            var outputDone = false
            var stopped = false
            var emitted = false
            var idle = 0
            while (!outputDone && !stopped) {
                if (isCancelled()) break
                var progressed = false
                if (!inputDone) {
                    val inIndex = decoder.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIndex >= 0) {
                        val input = decoder.getInputBuffer(inIndex)
                        val size = if (input == null) -1 else extractor.readSampleData(input, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(
                                inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            val ptsUs = extractor.sampleTime
                            decoder.queueInputBuffer(
                                inIndex, 0, size, if (ptsUs < 0L) 0L else ptsUs, 0
                            )
                            extractor.advance()
                        }
                        progressed = true
                    }
                }
                val outIndex = decoder.dequeueOutputBuffer(info, CODEC_TIMEOUT_US)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val out = runCatching { decoder.outputFormat }.getOrNull()
                        if (out != null) {
                            colorFormat = runCatching {
                                out.getInteger(MediaFormat.KEY_COLOR_FORMAT)
                            }.getOrDefault(0)
                            val strideNow = runCatching {
                                out.getInteger(MediaFormat.KEY_STRIDE)
                            }.getOrDefault(0)
                            val sliceNow = runCatching {
                                out.getInteger(MediaFormat.KEY_SLICE_HEIGHT)
                            }.getOrDefault(0)
                            if (strideNow > 0) stride = strideNow
                            if (sliceNow > 0) sliceHeight = sliceNow
                        }
                        progressed = true
                    }
                    outIndex >= 0 -> {
                        progressed = true
                        val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        if (info.size > 0) {
                            val thumb = decodeThumb(
                                decoder, outIndex, colorFormat, stride, sliceHeight, crop
                            )
                            if (thumb != null) {
                                emitted = true
                                if (!onFrame(info.presentationTimeUs / 1000L, thumb)) {
                                    stopped = true
                                }
                            } else if (!emitted) {
                                return false
                            }
                        }
                        decoder.releaseOutputBuffer(outIndex, false)
                        if (eos) outputDone = true
                    }
                }
                if (progressed) idle = 0 else idle++
                if (idle >= MAX_IDLE) break
            }
            return emitted
        } catch (e: Exception) {
            Log.w(TAG, "sequence decode failed: " + (e.message ?: e.javaClass.simpleName))
            return false
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun decodeThumb(
        codec: MediaCodec,
        index: Int,
        colorFormat: Int,
        stride: Int,
        sliceHeight: Int,
        crop: Rect
    ): Bitmap? {
        val image = runCatching { codec.getOutputImage(index) }.getOrNull()
        if (image != null) {
            val luma = runCatching { imageLuma(image, crop) }.getOrNull()
            if (luma != null) return lumaToThumb(luma)
        }
        val buf = runCatching { codec.getOutputBuffer(index) }.getOrNull() ?: return null
        val luma = runCatching {
            bufferLuma(buf, colorFormat, stride, sliceHeight, crop)
        }.getOrNull() ?: return null
        return lumaToThumb(luma)
    }

    private fun imageLuma(image: Image, crop: Rect): IntArray? {
        val planes = image.planes
        if (planes.size <= 0) return null
        val plane = planes[0]
        val buf = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        if (rowStride <= 0 || pixelStride <= 0) return null
        val w = image.width
        val h = image.height
        if (w <= 0 || h <= 0) return null
        val left = if (crop.left in 0 until w) crop.left else 0
        val top = if (crop.top in 0 until h) crop.top else 0
        val srcW = if (crop.width() in 1..(w - left)) crop.width() else w - left
        val srcH = if (crop.height() in 1..(h - top)) crop.height() else h - top
        val cap = if (buf.limit() < buf.capacity()) buf.limit() else buf.capacity()
        if (cap < rowStride) return null
        val out = IntArray(THUMB_W * THUMB_H)
        for (ty in 0 until THUMB_H) {
            var sy = top + ((ty * 2 + 1) * srcH / (THUMB_H * 2))
            if (sy > h - 1) sy = h - 1
            val rowBase = sy * rowStride
            for (tx in 0 until THUMB_W) {
                var sx = left + ((tx * 2 + 1) * srcW / (THUMB_W * 2))
                if (sx > w - 1) sx = w - 1
                val off = rowBase + sx * pixelStride
                out[ty * THUMB_W + tx] =
                    if (off >= 0 && off < cap) buf.get(off).toInt() and 0xFF else 0
            }
        }
        return out
    }

    private fun bufferLuma(
        buf: ByteBuffer,
        colorFormat: Int,
        strideIn: Int,
        sliceHeight: Int,
        crop: Rect
    ): IntArray? {
        if (!isLinearYuv(colorFormat)) return null
        val cap = if (buf.limit() < buf.capacity()) buf.limit() else buf.capacity()
        val srcW = crop.width()
        val srcH = crop.height()
        val stride = if (strideIn > 0) strideIn else srcW
        if (cap < stride || srcW <= 0 || srcH <= 0) return null
        val rows = if (sliceHeight > 0) sliceHeight else srcH
        val out = IntArray(THUMB_W * THUMB_H)
        for (ty in 0 until THUMB_H) {
            var sy = crop.top + ((ty * 2 + 1) * srcH / (THUMB_H * 2))
            if (sy >= rows) sy = rows - 1
            if (sy < crop.top) sy = crop.top
            val rowBase = sy * stride
            for (tx in 0 until THUMB_W) {
                var sx = crop.left + ((tx * 2 + 1) * srcW / (THUMB_W * 2))
                if (sx >= stride) sx = stride - 1
                val off = rowBase + sx
                out[ty * THUMB_W + tx] =
                    if (off >= 0 && off < cap) buf.get(off).toInt() and 0xFF else 0
            }
        }
        return out
    }

    private fun lumaToThumb(luma: IntArray): Bitmap? = runCatching {
        val px = IntArray(luma.size)
        for (i in luma.indices) {
            val v = luma[i] and 0xFF
            px[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val bmp = Bitmap.createBitmap(THUMB_W, THUMB_H, Bitmap.Config.ARGB_8888)
        bmp.setPixels(px, 0, THUMB_W, 0, 0, THUMB_W, THUMB_H)
        bmp
    }.getOrNull()

    private fun isLinearYuv(colorFormat: Int): Boolean =
        colorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar ||
            colorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar ||
            colorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420PackedPlanar ||
            colorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420PackedSemiPlanar ||
            colorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible

    private fun cropRectOf(format: MediaFormat, width: Int, height: Int): Rect {
        val left = intOr(format, "crop-left", 0).coerceIn(0, width - 1)
        val top = intOr(format, "crop-top", 0).coerceIn(0, height - 1)
        val right = (intOr(format, "crop-right", width - 1) + 1).coerceIn(left + 1, width)
        val bottom = (intOr(format, "crop-bottom", height - 1) + 1).coerceIn(top + 1, height)
        return Rect(left, top, right, bottom)
    }

    private fun intOr(format: MediaFormat, key: String, def: Int): Int =
        runCatching { format.getInteger(key) }.getOrDefault(def)

    fun answer(question: String, result: Result): String {
        if (question.isBlank()) return ""
        if (result.frames.isEmpty() && result.subtitle.isNullOrBlank()) return ""
        val timeline = summarize(result)
        val metaRaw = result.metadata
        val metaLine = if (metaRaw.isNullOrBlank()) "" else metaRaw.trim()
        val subtitleText = result.subtitle?.trim().orEmpty()

        val prompt = buildString {
            append("用户看了一段视频，问题是：「").append(question.take(300)).append("」\n\n")
            if (metaLine.isNotEmpty()) append("视频信息：").append(metaLine).append('\n')
            if (subtitleText.isNotEmpty()) {
                append("视频字幕/文字（可靠的画面文字证据，优先参考）：\n")
                append(subtitleText.take(1500)).append("\n\n")
            }
            append("下面是视频逐帧画面的描述（含时间点）：\n")
            append(timeline.take(6000)).append("\n\n")
            append("请根据这些描述回答用户的问题：\n")
            append("- 如果画面里的人物/作品能确认，直接说名字和依据（画面文字、特征）\n")
            append("- 如果信息不足以下结论，明确说「画面里看不出来」，不要编造\n")
            append("- 回答控制在 200 字以内，直接给结论，不要复述过程\n")
        }

        return runCatching {
            val msgs = org.json.JSONArray().put(
                org.json.JSONObject().put("role", "user").put("content", prompt)
            )
            com.whale.hand.agent.LlmClient.chat(msgs, 0.3).trim()
        }.getOrDefault("")
    }

    fun summarize(result: Result): String {
        val sb = StringBuilder()
        val metaRaw = result.metadata
        if (!metaRaw.isNullOrBlank()) {
            sb.append(metaRaw.trim()).append('\n')
        }
        val subtitleText = result.subtitle?.trim().orEmpty()
        val valid = result.frames.filter { it.desc.isNotBlank() }
        if (valid.isEmpty()) {
            sb.append("视频分析没成功")
                .append(result.error?.let { "：" + it } ?: "（视觉模型没有返回内容）")
            appendSubtitle(sb, subtitleText)
            return sb.toString().trimEnd()
        }

        sb.append("视频时长 ").append(fmtDuration(result.durationMs))
        sb.append("，分析了 ").append(valid.size).append(" 帧")
        if (result.failedFrames > 0) {
            sb.append("（").append(result.failedFrames).append(" 帧失败）")
        }
        sb.append("：\n")

        appendSubtitle(sb, subtitleText)

        val deduped = valid.distinctBy { it.timeMs to it.desc }
        val step = if (deduped.size > 40) 2 else 1
        var i = 0
        while (i < deduped.size) {
            val f = deduped[i]
            sb.append("· ").append(fmtTime(f.timeMs)).append(" ").append(f.desc).append('\n')
            i += step
        }
        return sb.toString().trimEnd()
    }

    private fun buildMetadata(title: String?, artist: String?): String? {
        val parts = ArrayList<String>(2)
        if (!title.isNullOrBlank()) parts.add("视频标题：" + title.trim().take(80))
        if (!artist.isNullOrBlank()) parts.add("作者：" + artist.trim().take(80))
        return if (parts.isEmpty()) null else parts.joinToString("｜")
    }

    private fun extractSubtitle(ctx: Context, uri: Uri): String? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(ctx, uri, null)
            var track = -1
            for (i in 0 until extractor.trackCount) {
                val format = runCatching { extractor.getTrackFormat(i) }.getOrNull() ?: continue
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty().lowercase()
                if (mime.startsWith("text/") || mime.contains("ttml")) {
                    track = i
                    break
                }
            }
            if (track < 0) return null
            extractor.selectTrack(track)

            val sb = StringBuilder()
            val buf = ByteBuffer.allocate(SUBTITLE_BUF)
            var samples = 0
            while (samples < SUBTITLE_MAX_SAMPLES) {
                buf.clear()
                val size = extractor.readSampleData(buf, 0)
                if (size <= 0) break
                buf.position(0)
                val bytes = ByteArray(size)
                buf.get(bytes, 0, size)
                sb.append(String(bytes, Charsets.UTF_8))
                if (sb.length >= SUBTITLE_LIMIT * 3) break
                if (!extractor.advance()) break
                samples++
            }
            val cleaned = cleanSubtitle(sb.toString())
            if (cleaned.isBlank()) null else cleaned.take(SUBTITLE_LIMIT)
        } catch (e: Exception) {
            Log.w(TAG, "subtitle extract failed: " + (e.message ?: e.javaClass.simpleName))
            null
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun cleanSubtitle(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when {
                ch == '\r' -> Unit
                ch == '\n' -> if (sb.isNotEmpty() && sb.last() != '\n') sb.append('\n')
                Character.isISOControl(ch) -> Unit
                ch == '\uFFFD' -> Unit
                else -> sb.append(ch)
            }
        }
        return sb.toString().replace(Regex("\\n{2,}"), "\n").trim()
    }

    private fun thumbDiff(a: Bitmap, b: Bitmap): Int {
        if (a.width != THUMB_W || a.height != THUMB_H ||
            b.width != THUMB_W || b.height != THUMB_H
        ) return 0
        return runCatching {
            val pa = IntArray(THUMB_W * THUMB_H)
            val pb = IntArray(THUMB_W * THUMB_H)
            a.getPixels(pa, 0, THUMB_W, 0, 0, THUMB_W, THUMB_H)
            b.getPixels(pb, 0, THUMB_W, 0, 0, THUMB_W, THUMB_H)
            var sum = 0L
            for (i in pa.indices) {
                val x = pa[i]
                val y = pb[i]
                sum += kotlin.math.abs(((x shr 16) and 0xFF) - ((y shr 16) and 0xFF))
                sum += kotlin.math.abs(((x shr 8) and 0xFF) - ((y shr 8) and 0xFF))
                sum += kotlin.math.abs((x and 0xFF) - (y and 0xFF))
            }
            (sum / (pa.size * 3)).toInt()
        }.getOrDefault(0)
    }

    private fun fitThumb(bmp: Bitmap): Bitmap? {
        if (bmp.width == THUMB_W && bmp.height == THUMB_H) return bmp
        return runCatching {
            Bitmap.createScaledBitmap(bmp, THUMB_W, THUMB_H, true)
        }.getOrNull()
    }

    private fun readFrameRate(ctx: Context, uri: Uri): Int {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(ctx, uri, null)
            var fps = 0
            for (i in 0 until extractor.trackCount) {
                val format = runCatching { extractor.getTrackFormat(i) }.getOrNull() ?: continue
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty().lowercase()
                if (!mime.startsWith("video/")) continue
                fps = frameRateOf(format)
                break
            }
            if (fps <= 0) DEFAULT_FPS else fps.coerceIn(MIN_FPS, MAX_FPS)
        } catch (e: Exception) {
            Log.w(TAG, "fps read failed: " + (e.message ?: e.javaClass.simpleName))
            DEFAULT_FPS
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun frameRateOf(format: MediaFormat): Int {
        val asInt = runCatching { format.getInteger(MediaFormat.KEY_FRAME_RATE) }.getOrDefault(0)
        if (asInt > 0) return asInt
        val asFloat = runCatching { format.getFloat(MediaFormat.KEY_FRAME_RATE) }.getOrDefault(0f)
        if (asFloat > 0f) return (asFloat + 0.5f).toInt()
        val asText = runCatching { format.getString(MediaFormat.KEY_FRAME_RATE) }.getOrNull()
        val parsed = asText?.toFloatOrNull() ?: 0f
        return if (parsed > 0f) (parsed + 0.5f).toInt() else 0
    }

    private fun acquireSlot(sem: Semaphore, isCancelled: () -> Boolean): Boolean {
        while (true) {
            if (isCancelled()) return false
            val ok = runCatching {
                sem.tryAcquire(200L, TimeUnit.MILLISECONDS)
            }.getOrDefault(false)
            if (ok) return true
        }
    }

    private fun recordCompletion(list: MutableList<Long>) {
        synchronized(list) {
            list.add(System.currentTimeMillis())
            while (list.size > ETA_WINDOW) list.removeAt(0)
        }
    }

    private fun etaSeconds(
        done: Int,
        total: Int,
        completions: List<Long>,
        startAt: Long
    ): Int {
        val remain = (total - done).coerceAtLeast(0)
        if (remain <= 0) return 0
        val avgMs = synchronized(completions) {
            val n = completions.size
            when {
                n >= 2 -> (completions[n - 1] - completions[0]) / (n - 1)
                done > 0 -> {
                    val elapsed = System.currentTimeMillis() - startAt
                    if (elapsed > 0L) elapsed / done else 0L
                }
                else -> 0L
            }
        }
        if (avgMs <= 0L) return 0
        val eta = (avgMs * remain + 999L) / 1000L
        return eta.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    }

    private fun appendSubtitle(sb: StringBuilder, subtitle: String) {
        if (subtitle.isBlank()) return
        sb.append("【视频字幕/文字】\n")
        sb.append(subtitle.take(SUMMARY_SUBTITLE_LIMIT).trim()).append('\n')
    }

    private fun encodeOriginal(bmp: Bitmap): ByteArray? = runCatching {
        val longest = kotlin.math.max(bmp.width, bmp.height)
        val scaled = if (longest <= MAX_FRAME_SIDE) {
            bmp
        } else {
            val w: Int
            val h: Int
            if (bmp.width >= bmp.height) {
                w = MAX_FRAME_SIDE
                h = (bmp.height.toLong() * MAX_FRAME_SIDE / bmp.width).toInt().coerceAtLeast(1)
            } else {
                h = MAX_FRAME_SIDE
                w = (bmp.width.toLong() * MAX_FRAME_SIDE / bmp.height).toInt().coerceAtLeast(1)
            }
            Bitmap.createScaledBitmap(bmp, w, h, true)
        }
        try {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            out.toByteArray()
        } finally {
            if (scaled !== bmp) runCatching { scaled.recycle() }
        }
    }.getOrNull()

    private fun fmtDuration(ms: Long): String {
        val s = ms / 1000
        val m = s / 60
        val sec = s % 60
        return if (m > 0) "${m} 分 ${sec} 秒" else "${sec} 秒"
    }

    private fun fmtTime(ms: Long): String {
        val s = ms / 1000
        val m = s / 60
        val sec = s % 60
        return "%d:%02d".format(m, sec)
    }
}
