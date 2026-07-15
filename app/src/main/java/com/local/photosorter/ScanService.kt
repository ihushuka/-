package com.local.photosorter

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentUris
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.IBinder
import android.provider.MediaStore
import android.util.Size
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ScanService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val db by lazy { MediaDb(this) }
    private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, notification("准备扫描…", 0, 0))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!running) {
            running = true
            scope.launch { scan() }
        }
        return START_NOT_STICKY
    }

    private suspend fun scan() {
        val classifier = Classifier()
        try {
            val all = withContext(Dispatchers.IO) { queryMedia() }
            var done = 0
            for (item in all) {
                if (!currentCoroutineContext().isActive) break
                db.register(item)
                if (db.needsScan(item)) {
                    val bitmap = if (item.mime.startsWith("image/")) loadThumbnail(item) else null
                    val result = classifier.classify(item, bitmap)
                    db.save(item, result)
                    bitmap?.recycle()
                }
                done++
                if (done % 10 == 0 || done == all.size) {
                    getSystemService(NotificationManager::class.java).notify(
                        NOTIFICATION_ID, notification("正在识别 $done / ${all.size}", done, all.size),
                    )
                    sendBroadcast(Intent(ACTION_PROGRESS).setPackage(packageName).putExtra("done", done).putExtra("total", all.size))
                }
            }
            db.markDuplicates()
            sendBroadcast(Intent(ACTION_FINISHED).setPackage(packageName))
            getSystemService(NotificationManager::class.java).notify(
                NOTIFICATION_ID, notification("扫描完成，共 ${all.size} 项", all.size, all.size),
            )
        } catch (e: Exception) {
            sendBroadcast(Intent(ACTION_ERROR).setPackage(packageName).putExtra("message", e.message ?: "未知错误"))
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification("扫描暂停：${e.message}", 0, 0))
        } finally {
            classifier.close()
            running = false
            stopForeground(STOP_FOREGROUND_DETACH)
            stopSelf()
        }
    }

    private fun queryMedia(): List<MediaItem> {
        val result = mutableListOf<MediaItem>()
        queryCollection(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false, result)
        queryCollection(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, result)
        return result.sortedByDescending { it.takenAt }
    }

    private fun queryCollection(uri: android.net.Uri, video: Boolean, out: MutableList<MediaItem>) {
        val projection = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_TAKEN,
        ) + if (video) arrayOf(MediaStore.Video.Media.DURATION) else emptyArray()
        contentResolver.query(uri, projection, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                out += MediaItem(
                    id = if (video) -id - 1 else id,
                    uri = ContentUris.withAppendedId(uri, id),
                    name = c.getString(1) ?: "未命名",
                    mime = c.getString(2) ?: if (video) "video/*" else "image/*",
                    path = c.getString(3) ?: "",
                    width = c.getInt(4), height = c.getInt(5), size = c.getLong(6),
                    takenAt = c.getLong(7), duration = if (video) c.getLong(8) else 0,
                )
            }
        }
    }

    private fun loadThumbnail(item: MediaItem): Bitmap? = runCatching {
        // A larger source materially improves OCR for dense Chinese screenshot text.
        contentResolver.loadThumbnail(item.uri, Size(1600, 1600), null)
    }.getOrNull()

    private fun notification(text: String, progress: Int, total: Int) =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("相册管家")
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(total > 0 && progress < total)
            .apply { if (total > 0) setProgress(total, progress, false) }
            .build()

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "相册扫描进度", NotificationManager.IMPORTANCE_LOW),
            )
        }
    }

    override fun onDestroy() {
        scope.cancel()
        db.close()
        super.onDestroy()
    }

    companion object {
        const val ACTION_PROGRESS = "com.local.photosorter.PROGRESS"
        const val ACTION_FINISHED = "com.local.photosorter.FINISHED"
        const val ACTION_ERROR = "com.local.photosorter.ERROR"
        private const val CHANNEL_ID = "photo_scan"
        private const val NOTIFICATION_ID = 41
    }
}
