package com.local.photosorter

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.tasks.await

class Classifier {
    private val chinese = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())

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
        val screenshot = isScreenshot(item)
        val live = listOf("motion", "livephoto", "live_photo").any(lower::contains)
        val aspect = maxOf(bitmap.width, bitmap.height).toDouble() / minOf(bitmap.width, bitmap.height).coerceAtLeast(1)
        val likelyDocument = !screenshot && (ImageMetrics.whiteRatio(bitmap) > 0.32 || aspect in 1.45..1.72)

        // The system album/path decides whether an image is a screenshot. OCR only decides its subtype.
        val text = if (screenshot || likelyDocument) recognize(bitmap) else ""
        val category = when {
            screenshot -> classifyScreenshot(text)
            isIdCard(text) -> Categories.ID_CARD
            isDriverLicense(text) -> Categories.DRIVER
            isCertificate(text) -> Categories.CERTIFICATE
            isOtherCredential(text) -> Categories.OTHER_CREDENTIAL
            likelyDocument && compact(text).length > 35 -> Categories.DOCUMENT
            live -> Categories.LIVE
            else -> Categories.PHOTO
        }

        val protected = Categories.isProtected(category)
        val suggestion = when {
            black > 0.94 -> Suggestions.BLACK
            !screenshot && !protected && blur < 28.0 -> Suggestions.BLURRY
            else -> Suggestions.NONE
        }
        val risk = when (suggestion) {
            Suggestions.BLACK -> 1
            Suggestions.BLURRY -> 2
            else -> 0
        }
        val encrypted = if (text.isNotBlank() && Categories.hasOcr(category)) {
            SecureText.encrypt(text.take(6000))
        } else null
        return ScanResult(category, suggestion, risk, hash, blur, encrypted)
    }

    private fun isScreenshot(item: MediaItem): Boolean {
        val path = item.path.replace('\\', '/').trim('/').lowercase()
        val segments = path.split('/').filter(String::isNotBlank)
        val albumMatch = segments.any { it in setOf("screenshot", "screenshots", "截屏", "截图") }
        if (albumMatch) return true

        // Some Redmi/MIUI versions expose an empty relative path. Only then use the system filename.
        if (path.isNotBlank()) return false
        val name = item.name.lowercase()
        return listOf("screenshot_", "screenshot-", "截屏_", "截图_").any(name::startsWith)
    }

    private fun classifyScreenshot(raw: String): String {
        val text = compact(raw)
        return when {
            isJiangnan(text) -> Categories.SCREENSHOT_JIANGNAN
            isIdCard(text) -> Categories.SCREENSHOT_ID_CARD
            isDriverLicense(text) -> Categories.SCREENSHOT_DRIVER
            isCertificate(text) -> Categories.SCREENSHOT_CERTIFICATE
            isOtherCredential(text) -> Categories.SCREENSHOT_CREDENTIAL
            isPayment(text) -> Categories.SCREENSHOT_PAYMENT
            isShopping(text) -> Categories.SCREENSHOT_SHOPPING
            isTravel(text) -> Categories.SCREENSHOT_TRAVEL
            isChat(text) -> Categories.SCREENSHOT_CHAT
            isStudy(text) -> Categories.SCREENSHOT_STUDY
            text.length >= 35 -> Categories.SCREENSHOT_DOCUMENT
            else -> Categories.SCREENSHOT
        }
    }

    private suspend fun recognize(bitmap: Bitmap): String = runCatching {
        chinese.process(InputImage.fromBitmap(bitmap, 0)).await().text
    }.getOrDefault("")

    private fun compact(text: String): String = text
        .replace(Regex("[\\s　]+"), "")
        .replace("丨", "I")

    private fun hits(text: String, words: List<String>): Int = words.count(text::contains)

    private fun isIdCard(raw: String): Boolean {
        val text = compact(raw)
        val keywordHits = hits(text, listOf("居民身份证", "中华人民共和国", "公民身份号码", "签发机关", "有效期限", "住址", "民族"))
        val number = Regex("\\d{6}\\d{8}\\d{3}[0-9Xx]").containsMatchIn(text)
        return keywordHits >= 2 || (keywordHits >= 1 && number)
    }

    private fun isDriverLicense(raw: String): Boolean {
        val text = compact(raw)
        return text.contains("机动车驾驶证") ||
            hits(text, listOf("准驾车型", "档案编号", "证号", "初次领证日期", "有效期限", "机动车驾驶人")) >= 2
    }

    private fun isCertificate(raw: String): Boolean {
        val text = compact(raw)
        return listOf("荣誉证书", "获奖证书", "结业证书", "毕业证书", "资格证书").any(text::contains) ||
            hits(text, listOf("一等奖", "二等奖", "三等奖", "特等奖", "荣获", "特发此证", "兹证明", "证书编号")) >= 2
    }

    private fun isOtherCredential(raw: String): Boolean {
        val text = compact(raw)
        return listOf(
            "护照", "社会保障卡", "医保卡", "机动车行驶证", "户口簿", "出生医学证明",
            "学生证", "工作证", "居住证", "营业执照", "不动产权证", "专业技术资格证",
        ).any(text::contains)
    }

    private fun isJiangnan(raw: String): Boolean {
        val text = compact(raw)
        if (text.contains("江南百景图")) return true
        val places = hits(text, listOf("应天府", "苏州府", "杭州府", "徽州府", "扬州府", "松江府", "鸡鸣山"))
        val gameTerms = hits(text, listOf("补天石", "知府", "严大人", "建筑画池", "探险", "居民", "繁荣度", "环境", "铜钱"))
        return places >= 1 && places + gameTerms >= 2
    }

    private fun isPayment(text: String): Boolean =
        listOf("支付成功", "付款成功", "交易成功", "转账成功", "微信支付", "支付宝", "收款", "账单详情").any(text::contains) ||
            hits(text, listOf("交易单号", "支付方式", "付款金额", "收款方", "转账", "人民币")) >= 2

    private fun isShopping(text: String): Boolean =
        listOf("淘宝", "天猫", "京东", "拼多多", "购物车", "确认收货").any(text::contains) ||
            hits(text, listOf("订单", "待发货", "物流", "实付款", "商品", "退款", "收货地址")) >= 2

    private fun isTravel(text: String): Boolean =
        listOf("登机牌", "电子客票", "火车票", "铁路12306", "携程旅行").any(text::contains) ||
            hits(text, listOf("航班", "车次", "出发", "到达", "行程", "酒店", "座位号", "检票口")) >= 2

    private fun isChat(text: String): Boolean =
        listOf("撤回了一条消息", "以下为新消息", "语音通话", "视频通话", "微信聊天记录").any(text::contains) ||
            hits(text, listOf("微信", "QQ", "朋友圈", "发送给", "聊天记录", "语音")) >= 2

    private fun isStudy(text: String): Boolean =
        hits(text, listOf("题目", "答案", "解析", "课程", "考试", "申论", "行测", "笔记", "知识点", "成语", "学习", "错题")) >= 2

    fun close() = chinese.close()

    companion object {
        const val VERSION = 2
    }
}
