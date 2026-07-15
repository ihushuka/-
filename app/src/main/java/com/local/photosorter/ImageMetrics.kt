package com.local.photosorter

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs

object ImageMetrics {
    fun dHash(source: Bitmap): Long {
        val b = Bitmap.createScaledBitmap(source, 9, 8, true)
        var hash = 0L
        var bit = 0
        for (y in 0 until 8) for (x in 0 until 8) {
            val a = luma(b.getPixel(x, y))
            val c = luma(b.getPixel(x + 1, y))
            if (a > c) hash = hash or (1L shl bit)
            bit++
        }
        if (b !== source) b.recycle()
        return hash
    }

    fun blurVariance(source: Bitmap): Double {
        val b = Bitmap.createScaledBitmap(source, 128, 128, true)
        val values = DoubleArray(126 * 126)
        var i = 0
        var sum = 0.0
        for (y in 1 until 127) for (x in 1 until 127) {
            val center = luma(b.getPixel(x, y))
            val lap = 4 * center - luma(b.getPixel(x - 1, y)) - luma(b.getPixel(x + 1, y)) -
                luma(b.getPixel(x, y - 1)) - luma(b.getPixel(x, y + 1))
            values[i++] = lap.toDouble()
            sum += lap
        }
        val mean = sum / values.size
        val variance = values.sumOf { (it - mean) * (it - mean) } / values.size
        if (b !== source) b.recycle()
        return variance
    }

    fun blackRatio(source: Bitmap): Double {
        val b = Bitmap.createScaledBitmap(source, 64, 64, true)
        var black = 0
        for (y in 0 until 64) for (x in 0 until 64) if (luma(b.getPixel(x, y)) < 18) black++
        if (b !== source) b.recycle()
        return black / 4096.0
    }

    fun whiteRatio(source: Bitmap): Double {
        val b = Bitmap.createScaledBitmap(source, 64, 64, true)
        var white = 0
        for (y in 0 until 64) for (x in 0 until 64) {
            val p = b.getPixel(x, y)
            if (Color.red(p) > 205 && Color.green(p) > 205 && Color.blue(p) > 205 &&
                abs(Color.red(p) - Color.blue(p)) < 35) white++
        }
        if (b !== source) b.recycle()
        return white / 4096.0
    }

    private fun luma(pixel: Int): Int =
        (Color.red(pixel) * 299 + Color.green(pixel) * 587 + Color.blue(pixel) * 114) / 1000
}
