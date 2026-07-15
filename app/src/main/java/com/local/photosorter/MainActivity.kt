package com.local.photosorter

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { PhotoSorterApp() }
    }
}

private enum class Page { HOME, CATEGORIES, CLEANUP }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhotoSorterApp() {
    val context = LocalContext.current
    val db = remember { MediaDb(context.applicationContext) }
    var page by remember { mutableStateOf(Page.HOME) }
    var dashboard by remember { mutableStateOf(Dashboard()) }
    var scanning by remember { mutableStateOf(false) }
    var hasPermission by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    var rows by remember { mutableStateOf<List<GalleryRow>>(emptyList()) }
    var ocrDialog by remember { mutableStateOf<Pair<String, String>?>(null) }
    var dataRevision by remember { mutableStateOf(0) }
    var categorySelecting by remember { mutableStateOf(false) }
    val cleanupSelected = remember { mutableStateMapOf<Long, GalleryRow>() }
    val categorySelected = remember { mutableStateMapOf<Long, GalleryRow>() }
    val pendingDelete = remember { mutableStateListOf<Long>() }

    fun permissions(): Array<String> = if (Build.VERSION.SDK_INT >= 33) {
        buildList {
            add(Manifest.permission.READ_MEDIA_IMAGES)
            add(Manifest.permission.READ_MEDIA_VIDEO)
            if (Build.VERSION.SDK_INT >= 34) add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray()
    } else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

    fun mediaPermissionGranted(): Boolean {
        fun granted(permission: String) = ContextCompat.checkSelfPermission(context, permission) == android.content.pm.PackageManager.PERMISSION_GRANTED
        return if (Build.VERSION.SDK_INT >= 33) {
            (granted(Manifest.permission.READ_MEDIA_IMAGES) && granted(Manifest.permission.READ_MEDIA_VIDEO)) ||
                (Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))
        } else granted(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        hasPermission = mediaPermissionGranted()
    }

    val trashLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            db.remove(pendingDelete)
            pendingDelete.clear()
            cleanupSelected.clear()
            categorySelected.clear()
            dataRevision++
            Toast.makeText(context, "已移入系统回收站", Toast.LENGTH_SHORT).show()
        } else {
            pendingDelete.clear()
            Toast.makeText(context, "已取消，没有删除照片", Toast.LENGTH_SHORT).show()
        }
    }

    fun startScan() {
        if (!hasPermission) { permissionLauncher.launch(permissions()); return }
        scanning = true
        ContextCompat.startForegroundService(context, Intent(context, ScanService::class.java))
        Toast.makeText(context, "开始扫描，可切换到其他应用", Toast.LENGTH_SHORT).show()
    }

    fun trashRows(candidates: Collection<GalleryRow>) {
        val unlocked = candidates.filterNot { it.locked }
        if (unlocked.isEmpty()) {
            Toast.makeText(context, "没有可删除的照片，锁定内容已跳过", Toast.LENGTH_SHORT).show()
            return
        }
        val batch = unlocked.take(200)
        if (unlocked.size > 200) Toast.makeText(context, "每次最多处理 200 项，本次先处理前 200 项", Toast.LENGTH_LONG).show()
        pendingDelete.clear(); pendingDelete.addAll(batch.map { it.id })
        val request = MediaStore.createTrashRequest(context.contentResolver, batch.map { it.uri }, true)
        trashLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
    }

    fun setCategoryLocked(locked: Boolean) {
        if (categorySelected.isEmpty()) return
        db.setLocked(categorySelected.keys, locked)
        categorySelected.clear()
        dataRevision++
        Toast.makeText(context, if (locked) "已锁定，清理时会自动跳过" else "已解除锁定", Toast.LENGTH_SHORT).show()
    }

    LaunchedEffect(Unit) {
        while (true) {
            dashboard = withContext(Dispatchers.IO) { db.dashboard() }
            hasPermission = mediaPermissionGranted()
            if (scanning && dashboard.total > 0 && dashboard.scanned >= dashboard.total) scanning = false
            delay(1200)
        }
    }
    LaunchedEffect(page, selectedCategory, dashboard.scanned, dashboard.suggestions, dataRevision) {
        rows = withContext(Dispatchers.IO) {
            when (page) {
                Page.CATEGORIES -> if (selectedCategory == null) emptyList() else db.rows(category = selectedCategory)
                Page.CLEANUP -> db.rows(suggestionsOnly = true)
                else -> emptyList()
            }
        }
    }
    DisposableEffect(Unit) { onDispose { db.close() } }

    MaterialTheme {
        Scaffold(
            containerColor = Color(0xFFF3F6FC),
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = page == Page.HOME,
                        onClick = { page = Page.HOME },
                        icon = { Icon(Icons.Default.PhotoLibrary, null) },
                        label = { Text("概览") },
                    )
                    NavigationBarItem(
                        selected = page == Page.CATEGORIES,
                        onClick = { page = Page.CATEGORIES },
                        icon = { Icon(Icons.Default.Category, null) },
                        label = { Text("分类") },
                    )
                    NavigationBarItem(
                        selected = page == Page.CLEANUP,
                        onClick = { page = Page.CLEANUP },
                        icon = { Icon(Icons.Default.CleaningServices, null) },
                        label = { Text("清理") },
                    )
                }
            },
        ) { padding ->
            when (page) {
                Page.HOME -> HomePage(padding, dashboard, scanning, hasPermission, ::startScan) {
                    permissionLauncher.launch(permissions())
                }
                Page.CATEGORIES -> CategoryPage(
                    padding = padding,
                    d = dashboard,
                    selected = selectedCategory,
                    rows = rows,
                    selection = categorySelected,
                    selecting = categorySelecting,
                    onSelect = {
                        selectedCategory = it
                        categorySelecting = false
                        categorySelected.clear()
                    },
                    onOpen = { row ->
                        val text = db.ocrText(row.id)
                        if (text.isNotBlank()) ocrDialog = row.category to text
                    },
                    onSelectMode = {
                        categorySelecting = !categorySelecting
                        categorySelected.clear()
                    },
                    onToggle = { row ->
                        if (categorySelected.containsKey(row.id)) categorySelected.remove(row.id) else categorySelected[row.id] = row
                    },
                    onSelectAll = {
                        if (categorySelected.size == rows.size) categorySelected.clear()
                        else { categorySelected.clear(); rows.forEach { categorySelected[it.id] = it } }
                    },
                    onDelete = { trashRows(categorySelected.values) },
                    onLock = { setCategoryLocked(true) },
                    onUnlock = { setCategoryLocked(false) },
                )
                Page.CLEANUP -> CleanupPage(
                    padding = padding,
                    rows = rows,
                    selected = cleanupSelected,
                    onDelete = { trashRows(cleanupSelected.values) },
                    onToggle = { row ->
                        if (cleanupSelected.containsKey(row.id)) cleanupSelected.remove(row.id) else cleanupSelected[row.id] = row
                    },
                    onSelectAll = {
                        if (cleanupSelected.size == rows.size) cleanupSelected.clear()
                        else { cleanupSelected.clear(); rows.forEach { cleanupSelected[it.id] = it } }
                    },
                )
            }
        }
        ocrDialog?.let { (category, raw) ->
            OcrDialog(category, raw) { ocrDialog = null }
        }
    }
}

@Composable
private fun HomePage(
    padding: PaddingValues,
    d: Dashboard,
    scanning: Boolean,
    hasPermission: Boolean,
    onScan: () -> Unit,
    onPermission: () -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = RoundedCornerShape(16.dp), color = Color(0xFFE4EDFF)) {
                    Icon(Icons.Default.PhotoLibrary, null, Modifier.padding(12.dp), tint = Color(0xFF2667FF))
                }
                Column(Modifier.padding(start = 12.dp)) {
                    Text("相册管家", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Text("本地识别 · 隐私安全 · 删除前确认", color = Color(0xFF667085))
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF2667FF)), shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.fillMaxWidth().padding(22.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.AutoAwesome, null, tint = Color.White)
                        Spacer(Modifier.size(10.dp))
                        Text("${d.scanned} / ${d.total} 项已识别", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("发现 ${d.suggestions} 项可检查，预计可释放 ${formatBytes(d.reclaimBytes)}", color = Color(0xFFE8EEFF))
                    Spacer(Modifier.height(18.dp))
                    Button(onClick = onScan, enabled = !scanning) {
                        if (scanning) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.size(8.dp)) }
                        Text(if (scanning) "正在后台扫描" else if (d.scanned > 0) "扫描新增内容" else "开始首次扫描")
                    }
                }
            }
        }
        if (!hasPermission) item {
            NoticeCard("需要读取照片和视频", "请选择“允许访问所有照片和视频”，否则只能整理你手动选中的内容。", "授权", onPermission)
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatCard("分类", d.categories.size.toString(), Modifier.weight(1f))
                StatCard("待检查", d.suggestions.toString(), Modifier.weight(1f))
                StatCard("可释放", formatBytes(d.reclaimBytes), Modifier.weight(1f))
            }
        }
        item {
            NoticeCard("本地文字分类", "截图直接按系统截图相册识别，再用文字细分为游戏、证件、聊天、订单、账单、行程和学习资料；OCR 内容加密保存且不会上传。", null, null)
        }
        item {
            NoticeCard("第一次扫描建议", "保持手机充电并关闭红米系统的省电限制。2 万多项内容可以中途停止，下次只补扫未完成和新增内容。", null, null)
        }
    }
}

@Composable
private fun CategoryPage(
    padding: PaddingValues,
    d: Dashboard,
    selected: String?,
    rows: List<GalleryRow>,
    selection: Map<Long, GalleryRow>,
    selecting: Boolean,
    onSelect: (String?) -> Unit,
    onOpen: (GalleryRow) -> Unit,
    onSelectMode: () -> Unit,
    onToggle: (GalleryRow) -> Unit,
    onSelectAll: () -> Unit,
    onDelete: () -> Unit,
    onLock: () -> Unit,
    onUnlock: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(padding)) {
        Surface(color = Color.White, shadowElevation = 3.dp) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                if (selected != null) {
                    TextButton(onClick = { onSelect(null) }) { Text("‹ 全部分类") }
                    Text(selected, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onSelectMode) { Text(if (selecting) "完成" else "选择") }
                } else {
                    Icon(Icons.Default.AutoAwesome, null, tint = Color(0xFF2667FF))
                    Text("智能分类", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (selected == null) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                item {
                    Surface(shape = RoundedCornerShape(18.dp), color = Color(0xFFEAF1FF)) {
                        Text("已将 ${d.scanned} 项内容整理为 ${d.categories.size} 个分类", Modifier.fillMaxWidth().padding(16.dp), color = Color(0xFF315A9B))
                    }
                }
                items(d.categories, key = { it.first }) { (name, count) ->
                    val tint = categoryTint(name)
                    Card(
                        Modifier.fillMaxWidth().clickable { onSelect(name) },
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                    ) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Surface(shape = RoundedCornerShape(13.dp), color = tint.copy(alpha = 0.14f)) {
                                Icon(Icons.Default.Folder, null, Modifier.padding(10.dp), tint = tint)
                            }
                            Text(name, Modifier.padding(start = 14.dp).weight(1f), fontWeight = FontWeight.Medium)
                            Surface(shape = RoundedCornerShape(20.dp), color = Color(0xFFF1F4F9)) {
                                Text("$count", Modifier.padding(horizontal = 11.dp, vertical = 5.dp), color = Color(0xFF536176))
                            }
                        }
                    }
                }
            }
        } else {
            Surface(color = Color(0xFFF8FAFF)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text(if (selecting) "已选 ${selection.size} 项，锁定内容不可删除" else "${rows.size} 项 · 点击图片可查看识别文字", color = Color(0xFF667085))
                    if (selecting) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = onSelectAll) { Text(if (selection.size == rows.size) "取消全选" else "全选") }
                            TextButton(onClick = onLock, enabled = selection.isNotEmpty()) { Icon(Icons.Default.Lock, null); Spacer(Modifier.size(4.dp)); Text("锁定") }
                            TextButton(onClick = onUnlock, enabled = selection.isNotEmpty()) { Icon(Icons.Default.LockOpen, null); Spacer(Modifier.size(4.dp)); Text("解锁") }
                            TextButton(onClick = onDelete, enabled = selection.isNotEmpty()) { Icon(Icons.Default.DeleteSweep, null); Spacer(Modifier.size(4.dp)); Text("删除") }
                        }
                    }
                }
            }
            if (rows.isEmpty()) {
                EmptyState("这个分类暂时没有照片")
            } else {
                LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    items(rows, key = { it.id }) { row ->
                        MediaRow(row, selecting, selection.containsKey(row.id), { onOpen(row) }, { onToggle(row) })
                    }
                }
            }
        }
    }
}

@Composable
private fun CleanupPage(
    padding: PaddingValues,
    rows: List<GalleryRow>,
    selected: Map<Long, GalleryRow>,
    onDelete: () -> Unit,
    onToggle: (GalleryRow) -> Unit,
    onSelectAll: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(padding)) {
        Surface(color = Color.White, shadowElevation = 3.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("清理建议", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text("已选 ${selected.size} 项 · ${formatBytes(selected.values.sumOf { it.size })}", color = Color.Gray)
                    }
                    Button(onClick = onDelete, enabled = selected.isNotEmpty(), shape = RoundedCornerShape(14.dp)) {
                        Icon(Icons.Default.DeleteSweep, null); Spacer(Modifier.size(6.dp)); Text("移入回收站")
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onSelectAll, enabled = rows.isNotEmpty()) { Text(if (selected.size == rows.size) "取消全选" else "一键全选") }
                    Text("共 ${rows.size} 项待检查", color = Color(0xFF667085))
                }
            }
        }
        Surface(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), shape = RoundedCornerShape(14.dp), color = Color(0xFFFFF5D8)) {
            Text("证件、账单、票据及手动锁定的照片会自动跳过。每次最多确认 200 项。", Modifier.padding(12.dp), color = Color(0xFF8A6400))
        }
        if (rows.isEmpty()) {
            EmptyState("暂时没有需要清理的照片")
        } else {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                items(rows, key = { it.id }) { row ->
                    MediaRow(row, true, selected.containsKey(row.id), {}, { onToggle(row) })
                }
            }
        }
    }
}

@Composable
private fun MediaRow(row: GalleryRow, selectable: Boolean, checked: Boolean, onOpen: () -> Unit, onToggle: () -> Unit) {
    val canSelect = selectable
    Card(
        Modifier.fillMaxWidth().clickable { if (canSelect) onToggle() else if (!selectable) onOpen() },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = if (row.locked) Color(0xFFFFFAEA) else Color.White),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(row.uri, row.name, Modifier.size(72.dp).background(Color(0xFFE5E7EB), RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop)
            Column(Modifier.padding(horizontal = 12.dp).weight(1f)) {
                Text(row.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Text("${row.category} · ${formatBytes(row.size)}", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                if (row.suggestion != Suggestions.NONE) Text(row.suggestion, color = if (row.risk <= 1) Color(0xFF287D3C) else Color(0xFF9A6700))
                if (row.locked) Text("已锁定 · 清理时自动跳过", color = Color(0xFF9A6700), style = MaterialTheme.typography.bodySmall)
            }
            if (selectable) Checkbox(checked, onCheckedChange = { onToggle() })
            else {
                if (Categories.hasOcr(row.category)) Icon(Icons.Default.ImageSearch, "查看识别文字", tint = Color(0xFF7B8798))
                if (row.locked) Icon(Icons.Default.Lock, "已锁定", tint = Color(0xFFD08A00))
            }
        }
    }
}

@Composable
private fun EmptyState(text: String) {
    Column(Modifier.fillMaxWidth().padding(42.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(shape = RoundedCornerShape(22.dp), color = Color(0xFFEAF1FF)) {
            Icon(Icons.Default.PhotoLibrary, null, Modifier.padding(18.dp), tint = Color(0xFF6B8FD6))
        }
        Text(text, Modifier.padding(top = 14.dp), color = Color(0xFF667085))
    }
}

private fun categoryTint(name: String): Color {
    val colors = listOf(Color(0xFF3267D6), Color(0xFF8A56C2), Color(0xFF1B8A78), Color(0xFFE0783B), Color(0xFFC14E72))
    return colors[(name.hashCode() and Int.MAX_VALUE) % colors.size]
}

@Composable
private fun OcrDialog(category: String, raw: String, onClose: () -> Unit) {
    var revealed by remember { mutableStateOf(false) }
    val masked = remember(raw) { raw.replace(Regex("(?<!\\d)(\\d{6})\\d{8}(\\d{3}[0-9Xx])(?!\\d)"), "\$1********\$2") }
    AlertDialog(
        onDismissRequest = onClose,
        icon = { Icon(Icons.Default.ImageSearch, null) },
        title = { Text("$category · 识别文字") },
        text = {
            LazyColumn(Modifier.height(320.dp)) {
                item { Text(if (revealed) raw else masked) }
            }
        },
        confirmButton = { TextButton(onClick = { revealed = !revealed }) { Text(if (revealed) "隐藏证件号" else "显示完整文字") } },
        dismissButton = { TextButton(onClick = onClose) { Text("关闭") } },
    )
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(vertical = 16.dp, horizontal = 12.dp)) {
            Text(value, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(label, color = Color.Gray, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun NoticeCard(title: String, body: String, action: String?, onAction: (() -> Unit)?) {
    Surface(shape = RoundedCornerShape(16.dp), color = Color.White) {
        Column(Modifier.padding(16.dp)) {
            Text(title, fontWeight = FontWeight.Bold)
            Text(body, color = Color(0xFF667085), modifier = Modifier.padding(top = 5.dp))
            if (action != null && onAction != null) TextButton(onClick = onAction) { Text(action) }
        }
    }
}

private fun formatBytes(value: Long): String = when {
    value >= 1024L * 1024 * 1024 -> String.format(Locale.CHINA, "%.1f GB", value / (1024.0 * 1024 * 1024))
    value >= 1024L * 1024 -> String.format(Locale.CHINA, "%.0f MB", value / (1024.0 * 1024))
    value >= 1024 -> String.format(Locale.CHINA, "%.0f KB", value / 1024.0)
    else -> "$value B"
}
