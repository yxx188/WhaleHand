package com.whale.hand.agent

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

object OcrHelper {

    private const val TAG = "OcrHelper"
    private const val TIMEOUT_SEC = 3L

    @Volatile
    private var recognizer: TextRecognizer? = null

    private fun recognizer(): TextRecognizer {
        val r = recognizer
        if (r != null) return r
        return synchronized(this) {
            recognizer ?: TextRecognition.getClient(
                ChineseTextRecognizerOptions.Builder().build()
            ).also { recognizer = it }
        }
    }

    data class OcrResult(val text: String, val elapsedMs: Long)

    fun recognizeJpeg(jpeg: ByteArray): OcrResult? {
        val start = System.currentTimeMillis()
        val bmp = runCatching { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) }.getOrNull()
            ?: return null
        return try {
            val text = recognizeBitmap(bmp) ?: return null
            OcrResult(text, System.currentTimeMillis() - start)
        } finally {
            runCatching { bmp.recycle() }
        }
    }

    fun recognizeBitmap(bitmap: Bitmap): String? {
        return runCatching {
            val image = InputImage.fromBitmap(bitmap, 0)
            val latch = CountDownLatch(1)
            val out = AtomicReference<String?>(null)
            recognizer().process(image)
                .addOnSuccessListener { result ->
                    out.set(result.text)
                    latch.countDown()
                }
                .addOnFailureListener { e ->
                    Log.e(TAG, "ocr failed", e)
                    latch.countDown()
                }
            if (!latch.await(TIMEOUT_SEC, TimeUnit.SECONDS)) {
                Log.e(TAG, "ocr timeout")
                return@runCatching null
            }
            out.get()?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    fun flatten(text: String): String = text
        .replace("\r", "")
        .split("\n")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString(" · ")

    fun close() {
        synchronized(this) {
            runCatching { recognizer?.close() }
            recognizer = null
        }
    }
}