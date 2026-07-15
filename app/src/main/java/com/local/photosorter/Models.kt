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
    val locked: Boolean,
)

data class Dashboard(
    val total: Int = 0,
    val scanned: Int = 0,
    val reclaimBytes: Long = 0,
    val suggestions: Int = 0,
    val categories: List<Pair<String, Int>> = emptyList(),
)

object Categories {
    const val ID_CARD = "身份证"
    const val DRIVER = "驾驶证"
    const val CERTIFICATE = "获奖证书"
    const val OTHER_CREDENTIAL = "其他证件/卡证"
    const val SCREENSHOT_JIANGNAN = "截图·江南百景图"
    const val SCREENSHOT_ID_CARD = "截图·身份证"
    const val SCREENSHOT_DRIVER = "截图·驾驶证"
    const val SCREENSHOT_CERTIFICATE = "截图·获奖/荣誉证书"
    const val SCREENSHOT_CREDENTIAL = "截图·其他证件"
    const val SCREENSHOT_PAYMENT = "截图·支付/账单"
    const val SCREENSHOT_SHOPPING = "截图·购物/订单"
    const val SCREENSHOT_TRAVEL = "截图·行程/票据"
    const val SCREENSHOT_CHAT = "截图·聊天记录"
    const val SCREENSHOT_STUDY = "截图·学习资料"
    const val SCREENSHOT_DOCUMENT = "截图·文字/文档"
    const val SCREENSHOT = "截图·其他"
    const val PHOTO = "普通照片"
    const val SCREEN_RECORDING = "录屏"
    const val VIDEO = "视频"
    const val LIVE = "实况照片"
    const val DOCUMENT = "文档/票据"

    fun hasOcr(category: String): Boolean = category.startsWith("截图·") || category in setOf(
        ID_CARD, DRIVER, CERTIFICATE, OTHER_CREDENTIAL, DOCUMENT,
    )

    fun isProtected(category: String): Boolean = category in setOf(
        ID_CARD, DRIVER, CERTIFICATE, OTHER_CREDENTIAL, DOCUMENT,
        SCREENSHOT_ID_CARD, SCREENSHOT_DRIVER, SCREENSHOT_CERTIFICATE, SCREENSHOT_CREDENTIAL,
        SCREENSHOT_PAYMENT, SCREENSHOT_TRAVEL,
    )
}

object Suggestions {
    const val NONE = "保留"
    const val DUPLICATE = "重复照片"
    const val BLURRY = "严重模糊"
    const val BLACK = "黑屏/误触"
    const val LARGE_RECORDING = "大文件录屏"
}
