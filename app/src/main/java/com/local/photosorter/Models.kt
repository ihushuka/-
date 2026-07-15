package com.local.photosorter

import android.net.Uri

data class MediaItem(
    val id: Long,
    val uri: Uri,
    val name: String,
    val mime: String,
    val path: String,
    val width: Int,
    val height: Int,
    val size: Long,
    val duration: Long,
    val takenAt: Long,
)

data class ScanResult(
    val category: String,
    val suggestion: String,
    val risk: Int,
    val hash: Long?,
    val blur: Double?,
    val encryptedText: String?,
)

data class GalleryRow(
    val id: Long,
    val uri: Uri,
    val name: String,
    val category: String,
    val suggestion: String,
    val risk: Int,
    val size: Long,
    val takenAt: Long,
)

data class Dashboard(
    val total: Int = 0,
    val scanned: Int = 0,
    val reclaimBytes: Long = 0,
    val suggestions: Int = 0,
    val categories: List<Pair<String, Int>> = emptyList(),
)

object Categories {
    const val JIANGNAN = "江南百景图"
    const val SELFIE = "自拍（推测）"
    const val PORTRAIT = "他拍/人像（推测）"
    const val GROUP = "合照"
    const val ID_CARD = "身份证"
    const val DRIVER = "驾驶证"
    const val CERTIFICATE = "获奖证书"
    const val SCREENSHOT = "普通截图"
    const val PHOTO = "普通照片"
    const val SCREEN_RECORDING = "录屏"
    const val VIDEO = "视频"
    const val LIVE = "实况照片"
    const val DOCUMENT = "文档/票据"
}

object Suggestions {
    const val NONE = "保留"
    const val DUPLICATE = "重复照片"
    const val BLURRY = "严重模糊"
    const val BLACK = "黑屏/误触"
    const val LARGE_RECORDING = "大文件录屏"
}
