package com.local.photosorter

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.tasks.await

class Classifier {
    private val chinese = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    private val faces = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setMinFaceSize(0.08f)
            .build(),
    )

    suspend fun classify(item: MediaItem, bitmap: Bitmap?): ScanResult {
        val lower = (item.path + "/" + item.name).lowercase()
        if (item.mime.startsWith("video/")) {
            val recording = listOf("screenrecord", "screen_record", "录屏", "screenrecorder").any(lower::contains)
            val category = if (recording) Categories.SCREEN_RECORDING else Categories.VIDEO
            val large = recording && (item.size >= 500L * 1024 * 1024 || item.duration >= 20L * 60 * 1000)
            return ScanResult(category, if (large) Suggestions.LARGE_RECORDING else Suggestions.NONE, if (large) 1 else 0, null, null, null)
        }
        if (bitmap == null) return ScanResult(Categories.PHOTO, Suggestions.NONE, 0, null, null, null)

        val hash = ImageMetrics.dHash(bitmap)
        val blur = ImageMetrics.blurVariance(bitmap)
        val black = ImageMetrics.blackRatio(bitmap)
        val screenshot = listOf("screenshot", "截屏", "截图", "pictures/screenshots").any(lower::contains)
        val live = listOf("motion", "livephoto", "live_photo").any(lower::contains)
        val aspect = maxOf(bitmap.width, bitmap.height).toDouble() / minOf(bitmap.width, bitmap.height).coerceAtLeast(1)
        // Chinese identity/driver cards are usually landscape around 1.59:1; certificates are often paper-white.
        val likelyDocument = screenshot || ImageMetrics.whiteRatio(bitmap) > 0.32 || aspect in 1.45..1.72
        val text = if (likelyDocument) recognize(bitmap) else ""
        val category = when {
            isIdCard(text) -> Categories.ID_CARD
            isDriverLicense(text) -> Categories.DRIVER
            isCertificate(text) -> Categories.CERTIFICATE
            isJiangnan(text, lower) -> Categories.JIANGNAN
            live -> Categories.LIVE
            screenshot -> Categories.SCREENSHOT
            likelyDocument && text.length > 35 -> Categories.DOCUMENT
            else -> faceCategory(bitmap)
        }

        // Important/document categories are never offered as blur deletions.
        val protected = category in setOf(Categories.ID_CARD, Categories.DRIVER, Categories.CERTIFICATE, Categories.DOCUMENT)
        val suggestion = when {
            black > 0.94 -> Suggestions.BLACK
            !protected && blur < 28.0 -> Suggestions.BLURRY
            else -> Suggestions.NONE
        }
        val risk = when (suggestion) {
            Suggestions.BLACK -> 1
            Suggestions.BLURRY -> 2
            else -> 0
        }
        val encrypted = if (text.isNotBlank() && category in setOf(
                Categories.ID_CARD, Categories.DRIVER, Categories.CERTIFICATE, Categories.DOCUMENT,
            )) SecureText.encrypt(text.take(6000)) else null
        return ScanResult(category, suggestion, risk, hash, blur, encrypted)
    }

    private suspend fun recognize(bitmap: Bitmap): String = runCatching {
        chinese.process(InputImage.fromBitmap(bitmap, 0)).await().text
    }.getOrDefault("")

    private suspend fun faceCategory(bitmap: Bitmap): String = runCatching {
        val found = faces.process(InputImage.fromBitmap(bitmap, 0)).await()
        if (found.size >= 2) Categories.GROUP
        else {
            val face = found.firstOrNull()
            if (face == null) Categories.PHOTO
            else {
                val area = face.boundingBox.width().toDouble() * face.boundingBox.height() / (bitmap.width * bitmap.height).toDouble()
                val centerX = face.boundingBox.centerX().toDouble() / bitmap.width
                if (area > 0.13 && centerX in 0.25..0.75) Categories.SELFIE else Categories.PORTRAIT
            }
        }
    }.getOrDefault(Categories.PHOTO)

    private fun isIdCard(t: String): Boolean =
        (t.contains("居民身份证") || t.contains("公民身份号码") || t.contains("签发机关")) &&
            Regex("\\d{17}[0-9Xx]").containsMatchIn(t.replace(" ", ""))

    private fun isDriverLicense(t: String): Boolean =
        listOf("机动车驾驶证", "准驾车型", "档案编号", "驾驶证号").count(t::contains) >= 2

    private fun isCertificate(t: String): Boolean =
        listOf("荣誉证书", "获奖证书", "一等奖", "二等奖", "三等奖", "特等奖", "荣获").any(t::contains)

    private fun isJiangnan(t: String, path: String): Boolean {
        val hits = listOf("江南百景图", "应天府", "苏州府", "杭州府", "鸡鸣山", "补天石", "知府").count(t::contains)
        return t.contains("江南百景图") || hits >= 2 || (path.contains("jiangnan") && path.contains("screenshot"))
    }

    fun close() {
        chinese.close()
        faces.close()
    }
}
