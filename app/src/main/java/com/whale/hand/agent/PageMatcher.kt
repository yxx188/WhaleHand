package com.whale.hand.agent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

object PageMatcher {

    private const val TAG = "PageMatcher"
    private const val HAMMING_STRONG = 8
    private const val HAMMING_WEAK = 14

    data class Match(
        val pkg: PackageStore.WhPackage,
        val page: PackageStore.Page,
        val distance: Int,
        val keywordHits: Int,
        val featureHits: Int,
        val strong: Boolean
    )

    private val refHashCache = ConcurrentHashMap<String, Long>()

    fun match(
        ctx: Context,
        currentPkg: String,
        jpeg: ByteArray?,
        ocrText: String? = null,
        dumpText: String? = null
    ): Match? {
        if (currentPkg.isBlank()) return null
        val pkgs = PackageStore.list(ctx).filter { it.appPackage == currentPkg }
        if (pkgs.isEmpty()) return null

        val shotHash = jpeg?.let { runCatching { dHashOfBytes(it) }.getOrNull() }
        var best: Match? = null

        for (p in pkgs) {
            for (page in p.pages.values) {
                val refHash = refHashOf(p, page) ?: continue
                val dist = if (shotHash != null) hamming(shotHash, refHash) else HAMMING_WEAK + 1
                val kwHits = if (ocrText.isNullOrBlank()) 0 else
                    page.ocrKeywords.count { it.isNotBlank() && ocrText.contains(it, ignoreCase = true) }
                val featHits = if (dumpText.isNullOrBlank()) 0 else
                    page.features.count { it.text.isNotBlank() && dumpText.contains(it.text, ignoreCase = true) }

                val hasDynamic = page.features.any { it.dynamic }
                val strongLimit = if (hasDynamic) HAMMING_STRONG + 8 else HAMMING_STRONG
                val weakLimit = if (hasDynamic) HAMMING_WEAK + 8 else HAMMING_WEAK
                val strong = dist <= strongLimit && (page.ocrKeywords.isEmpty() || kwHits >= 1)
                if (!strong && dist > weakLimit) continue

                val m = Match(p, page, dist, kwHits, featHits, strong)
                if (best == null || better(m, best!!)) best = m
            }
        }
        return best
    }

    private fun better(a: Match, b: Match): Boolean {
        if (a.strong != b.strong) return a.strong
        if (a.distance != b.distance) return a.distance < b.distance
        return a.keywordHits + a.featureHits > b.keywordHits + b.featureHits
    }

    fun dHash(bitmap: Bitmap, size: Int = 8): Long {
        val small = Bitmap.createScaledBitmap(bitmap, size + 1, size, true)
        var hash = 0L
        try {
            for (y in 0 until size) {
                for (x in 0 until size) {
                    val l = gray(small.getPixel(x, y))
                    val r = gray(small.getPixel(x + 1, y))
                    hash = (hash shl 1) or if (l > r) 1L else 0L
                }
            }
        } finally {
            if (small !== bitmap) runCatching { small.recycle() }
        }
        return hash
    }

    private fun gray(c: Int): Int {
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
    }

    fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    private fun dHashOfBytes(jpeg: ByteArray): Long? {
        val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return null
        return try {
            dHash(bmp)
        } finally {
            runCatching { bmp.recycle() }
        }
    }

    private fun refHashOf(p: PackageStore.WhPackage, page: PackageStore.Page): Long? {
        if (page.refImage.isBlank()) return null
        val key = p.id + "/" + page.id
        refHashCache[key]?.let { return it }
        val f = File(p.dir, page.refImage)
        if (!f.exists()) return null
        val bmp = runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull() ?: return null
        return try {
            val h = dHash(bmp)
            refHashCache[key] = h
            h
        } finally {
            runCatching { bmp.recycle() }
        }
    }

    fun invalidate() {
        refHashCache.clear()
    }
}