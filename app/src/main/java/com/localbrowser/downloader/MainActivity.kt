package com.localbrowser.downloader

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VideoSettings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.localbrowser.downloader.core.model.BrowserTab
import com.localbrowser.downloader.core.model.DetectedResource
import com.localbrowser.downloader.core.model.DownloadStatus
import com.localbrowser.downloader.core.model.LocalFileItem
import com.localbrowser.downloader.core.model.ResourceType
import com.localbrowser.downloader.core.rules.LocalRulesEngine
import com.localbrowser.downloader.engines.detection.ResourceDetector
import com.localbrowser.downloader.updater.model.UpdateChannel
import com.localbrowser.downloader.updater.model.UpdateCheckItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as App
        val initialUrl = intent?.dataString ?: "https://www.google.com"
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF38BDF8),
                    background = Color(0xFF0F172A),
                    surface = Color(0xFF1E293B),
                    onBackground = Color(0xFFF1F5F9),
                    onSurface = Color(0xFFF1F5F9)
                )
            ) {
                MainAppScreen(app = app, initialUrl = initialUrl)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainAppScreen(app: App, initialUrl: String) {
    var selectedTabIndex by remember { mutableIntStateOf(0) }
    var playingFilePath by remember { mutableStateOf<String?>(null) }

    if (playingFilePath != null) {
        MediaPlayerOverlay(
            filePath = playingFilePath!!,
            onClose = { playingFilePath = null }
        )
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar(containerColor = Color(0xFF0B1120)) {
                NavigationBarItem(
                    selected = selectedTabIndex == 0,
                    onClick = { selectedTabIndex = 0 },
                    icon = { Icon(Icons.Default.Language, contentDescription = null) },
                    label = { Text("المتصفح") }
                )
                NavigationBarItem(
                    selected = selectedTabIndex == 1,
                    onClick = { selectedTabIndex = 1 },
                    icon = { Icon(Icons.Default.Download, contentDescription = null) },
                    label = { Text("التنزيلات") }
                )
                NavigationBarItem(
                    selected = selectedTabIndex == 2,
                    onClick = { selectedTabIndex = 2 },
                    icon = { Icon(Icons.Default.Folder, contentDescription = null) },
                    label = { Text("الملفات") }
                )
                NavigationBarItem(
                    selected = selectedTabIndex == 3,
                    onClick = { selectedTabIndex = 3 },
                    icon = { Icon(Icons.Default.VideoSettings, contentDescription = null) },
                    label = { Text("الاستوديو") }
                )
                NavigationBarItem(
                    selected = selectedTabIndex == 4,
                    onClick = { selectedTabIndex = 4 },
                    icon = { Icon(Icons.Default.SystemUpdate, contentDescription = null) },
                    label = { Text("المحركات") }
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (selectedTabIndex) {
                0 -> BrowserScreen(app = app, initialUrl = initialUrl, onGoToDownloads = { selectedTabIndex = 1 })
                1 -> DownloadsScreen(app = app, onPlayFile = { playingFilePath = it })
                2 -> FilesScreen(app = app, onPlayFile = { playingFilePath = it })
                3 -> StudioScreen(app = app)
                4 -> EnginesUpdaterScreen(app = app)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(app: App, initialUrl: String, onGoToDownloads: () -> Unit) {
    val scope = rememberCoroutineScope()
    val tabs = remember { mutableStateListOf(BrowserTab(url = initialUrl, title = "الرئيسية")) }
    var activeTabId by remember { mutableStateOf(tabs.first().id) }
    val activeTab = tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()

    var addressText by remember { mutableStateOf(activeTab.url) }
    var adBlockEnabled by remember { mutableStateOf(true) }
    var desktopMode by remember { mutableStateOf(false) }
    var incognitoMode by remember { mutableStateOf(false) }
    var showDetectedSheet by remember { mutableStateOf(false) }

    val detectedResources = remember { mutableStateListOf<DetectedResource>() }
    val selectedUrls = remember { mutableStateListOf<String>() }
    var filterType by remember { mutableStateOf<ResourceType?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    fun addUniqueResource(res: DetectedResource) {
        if (detectedResources.none { it.url == res.url }) {
            detectedResources.add(res)
        }
    }

    fun navigate(input: String) {
        val trimmed = input.trim()
        val url = when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.contains(".") && !trimmed.contains(" ") -> "https://$trimmed"
            else -> "https://www.google.com/search?q=${java.net.URLEncoder.encode(trimmed, "UTF-8")}"
        }
        addressText = url
        webViewRef?.loadUrl(url)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Tab bar
        LazyRow(
            modifier = Modifier.fillMaxWidth().background(Color(0xFF0B1120)).padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items(tabs, key = { it.id }) { tab ->
                FilterChip(
                    selected = tab.id == activeTab.id,
                    onClick = {
                        activeTabId = tab.id
                        addressText = tab.url
                        webViewRef?.loadUrl(tab.url)
                    },
                    label = { Text(tab.title.take(16), maxLines = 1) },
                    trailingIcon = if (tabs.size > 1) {
                        {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "إغلاق",
                                modifier = Modifier.clickable {
                                    tabs.remove(tab)
                                    if (activeTabId == tab.id) {
                                        activeTabId = tabs.first().id
                                        addressText = tabs.first().url
                                    }
                                }
                            )
                        }
                    } else null
                )
            }
            item {
                IconButton(onClick = {
                    val newTab = BrowserTab(url = "https://www.google.com", title = "تبويب جديد", isIncognito = incognitoMode)
                    tabs.add(newTab)
                    activeTabId = newTab.id
                    addressText = newTab.url
                    webViewRef?.loadUrl(newTab.url)
                }) {
                    Icon(Icons.Default.Add, contentDescription = "تبويب جديد")
                }
            }
        }

        // Address bar
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { webViewRef?.goBack() }) {
                Icon(Icons.Default.ArrowBack, contentDescription = "رجوع")
            }
            IconButton(onClick = { webViewRef?.goForward() }) {
                Icon(Icons.Default.ArrowForward, contentDescription = "تقدم")
            }
            OutlinedTextField(
                value = addressText,
                onValueChange = { addressText = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("ابحث في جوجل أو أدخل رابط...") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { navigate(addressText) }),
                trailingIcon = {
                    IconButton(onClick = { navigate(addressText) }) {
                        Icon(Icons.Default.Search, contentDescription = "انتقال")
                    }
                }
            )
            IconButton(onClick = { webViewRef?.reload() }) {
                Icon(Icons.Default.Refresh, contentDescription = "تحديث")
            }
        }

        // Quick toggles + Detect button
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = {
                    webViewRef?.evaluateJavascript(ResourceDetector.DOM_SCAN_JS) { raw ->
                        val pageUrl = webViewRef?.url ?: activeTab.url
                        ResourceDetector.parseJsScanResult(raw, pageUrl).forEach { addUniqueResource(it) }
                        showDetectedSheet = true
                    } ?: run { showDetectedSheet = true }
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("اكتشف محتويات الصفحة (${detectedResources.size})")
            }
            FilterChip(
                selected = adBlockEnabled,
                onClick = { adBlockEnabled = !adBlockEnabled },
                label = { Text("مانع إعلانات") }
            )
            FilterChip(
                selected = desktopMode,
                onClick = {
                    desktopMode = !desktopMode
                    webViewRef?.settings?.userAgentString = if (desktopMode) {
                        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/120.0.0.0 Safari/537.36"
                    } else null
                    webViewRef?.reload()
                },
                label = { Text("سطح المكتب") }
            )
        }

        // WebView
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    settings.setSupportMultipleWindows(false)
                    CookieManager.getInstance().setAcceptCookie(!incognitoMode)

                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                            val reqUrl = request?.url?.toString() ?: return null
                            if (adBlockEnabled && LocalRulesEngine.isAdOrTracker(reqUrl)) {
                                return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                            }
                            val res = ResourceDetector.fromInterceptedRequest(reqUrl, "", addressText)
                            if (res != null) {
                                post { addUniqueResource(res) }
                            }
                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val reqUrl = request?.url?.toString() ?: return false
                            return LocalRulesEngine.isPopupSuspicious(reqUrl)
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            if (!url.isNullOrBlank()) {
                                addressText = url
                                val idx = tabs.indexOfFirst { it.id == activeTabId }
                                if (idx >= 0) {
                                    tabs[idx] = tabs[idx].copy(url = url, title = view?.title ?: url)
                                }
                            }
                        }
                    }
                    webChromeClient = WebChromeClient()
                    loadUrl(activeTab.url)
                    webViewRef = this
                }
            }
        )
    }

    if (showDetectedSheet) {
        ModalBottomSheet(onDismissRequest = { showDetectedSheet = false }) {
            val filtered = if (filterType == null) detectedResources else detectedResources.filter { it.type == filterType }
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                Text("المحتويات المكتشفة (${filtered.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "ملاحظة: بعض الموارد قد تكون محمية (DRM) ولا يمكن تنزيلها.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF94A3B8)
                )
                Spacer(Modifier.height(8.dp))

                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        FilterChip(selected = filterType == null, onClick = { filterType = null }, label = { Text("الكل") })
                    }
                    items(ResourceType.entries) { t ->
                        val count = detectedResources.count { it.type == t }
                        if (count > 0) {
                            FilterChip(
                                selected = filterType == t,
                                onClick = { filterType = t },
                                label = { Text("${t.labelAr} ($count)") }
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                    OutlinedButton(onClick = {
                        selectedUrls.clear()
                        selectedUrls.addAll(filtered.filterNot { it.isProtectedOrDrm }.map { it.url })
                    }) { Text("تحديد الكل") }
                    OutlinedButton(onClick = { selectedUrls.clear() }) { Text("إلغاء التحديد") }
                    Button(
                        enabled = selectedUrls.isNotEmpty(),
                        onClick = {
                            val batch = detectedResources.filter { it.url in selectedUrls }.map { it.url to it.type }
                            app.downloadEngine.enqueueBatch(batch)
                            selectedUrls.clear()
                            showDetectedSheet = false
                            onGoToDownloads()
                        }
                    ) { Text("تنزيل المحدد (${selectedUrls.size})") }
                }

                LazyColumn(modifier = Modifier.height(320.dp)) {
                    items(filtered, key = { it.url }) { res ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = res.url in selectedUrls,
                                enabled = !res.isProtectedOrDrm,
                                onCheckedChange = { checked ->
                                    if (checked) selectedUrls.add(res.url) else selectedUrls.remove(res.url)
                                }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(res.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                                Text(
                                    "${res.type.labelAr}${if (res.isProtectedOrDrm) " • محمي" else ""}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (res.isProtectedOrDrm) Color(0xFFF87171) else Color(0xFF38BDF8)
                                )
                            }
                            if (!res.isProtectedOrDrm) {
                                IconButton(onClick = {
                                    scope.launch {
                                        app.downloadEngine.enqueue(res.url, res.title, res.type)
                                        showDetectedSheet = false
                                        onGoToDownloads()
                                    }
                                }) {
                                    Icon(Icons.Default.Download, contentDescription = "تنزيل")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DownloadsScreen(app: App, onPlayFile: (String) -> Unit) {
    val tasks by app.downloadEngine.tasks.collectAsState()
    var manualUrl by remember { mutableStateOf("") }
    var wifiOnly by remember { mutableStateOf(app.downloadEngine.wifiOnly) }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("مدير التنزيلات", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = manualUrl,
                onValueChange = { manualUrl = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("ألصق رابط مباشر للتنزيل...") }
            )
            Spacer(Modifier.width(8.dp))
            Button(
                enabled = manualUrl.isNotBlank(),
                onClick = {
                    app.downloadEngine.enqueue(manualUrl.trim())
                    manualUrl = ""
                }
            ) { Text("إضافة") }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Wi-Fi فقط")
                Spacer(Modifier.width(8.dp))
                Switch(checked = wifiOnly, onCheckedChange = {
                    wifiOnly = it
                    app.downloadEngine.wifiOnly = it
                })
            }
            TextButton(onClick = { app.downloadEngine.clearCompleted() }) {
                Text("مسح المكتملة")
            }
        }

        if (tasks.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("لا توجد تنزيلات حالياً", color = Color(0xFF94A3B8))
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(tasks, key = { it.id }) { task ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))) {
                        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                            Text(task.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            LinearProgressIndicator(progress = { task.progress }, modifier = Modifier.fillMaxWidth())
                            Spacer(Modifier.height(4.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "${task.stage} • ${LocalRulesEngine.formatBytes(task.downloadedBytes)} / ${LocalRulesEngine.formatBytes(task.totalBytes)}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Row {
                                    if (task.status == DownloadStatus.COMPLETED) {
                                        IconButton(onClick = {
                                            val target = task.publicUri ?: File(task.targetDirPath, task.fileName).absolutePath
                                            onPlayFile(target)
                                        }) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = "تشغيل")
                                        }
                                    } else if (task.status == DownloadStatus.RUNNING || task.status == DownloadStatus.QUEUED) {
                                        IconButton(onClick = { app.downloadEngine.pause(task.id) }) {
                                            Icon(Icons.Default.Pause, contentDescription = "إيقاف")
                                        }
                                    } else if (task.status == DownloadStatus.PAUSED || task.status == DownloadStatus.FAILED) {
                                        IconButton(onClick = { app.downloadEngine.resume(task.id) }) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = "استكمال")
                                        }
                                    }
                                    IconButton(onClick = { app.downloadEngine.cancel(task.id) }) {
                                        Icon(Icons.Default.Close, contentDescription = "إلغاء")
                                    }
                                }
                            }
                            task.publicPath?.let { path ->
                                Text("المسار: $path", style = MaterialTheme.typography.bodySmall, color = Color(0xFF94A3B8))
                            }
                            task.errorMessage?.let {
                                Text(it, color = Color(0xFFF87171), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FilesScreen(app: App, onPlayFile: (String) -> Unit) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var refreshKey by remember { mutableIntStateOf(0) }

    val files = remember(refreshKey, searchQuery) {
        val raw = app.downloadDir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") } ?: emptyList()
        val sizeGroups = raw.groupBy { it.length() }
        raw.filter { searchQuery.isBlank() || it.name.contains(searchQuery, ignoreCase = true) }
            .sortedByDescending { it.lastModified() }
            .map {
                LocalFileItem(
                    name = it.name,
                    path = it.absolutePath,
                    sizeBytes = it.length(),
                    lastModified = it.lastModified(),
                    type = LocalRulesEngine.classifyResource(it.name),
                    isDuplicate = (sizeGroups[it.length()]?.size ?: 0) > 1 && it.length() > 0L
                )
            }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("مدير الملفات (${files.size})", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            IconButton(onClick = { refreshKey++ }) { Icon(Icons.Default.Refresh, contentDescription = "تحديث") }
        }
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            singleLine = true,
            placeholder = { Text("بحث في الملفات...") }
        )

        if (files.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("المجلد فارغ", color = Color(0xFF94A3B8))
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(files, key = { it.path }) { item ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                                Text(
                                    "${item.type.labelAr} • ${LocalRulesEngine.formatBytes(item.sizeBytes)}${if (item.isDuplicate) " • محتمل مكرر" else ""}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (item.isDuplicate) Color(0xFFFBBF24) else Color(0xFF94A3B8)
                                )
                            }
                            if (item.type == ResourceType.VIDEO || item.type == ResourceType.AUDIO) {
                                IconButton(onClick = { onPlayFile(item.path) }) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = "تشغيل")
                                }
                            }
                            IconButton(onClick = {
                                val f = File(item.path)
                                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "*/*"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(intent, "مشاركة"))
                            }) { Icon(Icons.Default.Share, contentDescription = "مشاركة") }
                            IconButton(onClick = {
                                File(item.path).delete()
                                refreshKey++
                            }) { Icon(Icons.Default.Delete, contentDescription = "حذف") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun StudioScreen(app: App) {
    val scope = rememberCoroutineScope()
    var statusText by remember { mutableStateOf("جاهز لمعالجة الفيديو والصوت محلياً عبر Media3 وMediaMuxer.") }
    val videoFiles = remember {
        app.downloadDir.listFiles()?.filter {
            it.isFile && LocalRulesEngine.classifyResource(it.name) == ResourceType.VIDEO
        } ?: emptyList()
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("استوديو الوسائط", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))) {
            Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                Text("المحركات المتاحة:", fontWeight = FontWeight.SemiBold)
                Text("• Media3 Transformer: متاح (ضغط، إزالة صوت، قص)")
                Text("• Android MediaMuxer: متاح (استخراج الصوت M4A)")
                Text("• FFmpeg Runtime: ${if (app.mediaProcessor.isExternalFfmpegAvailable()) "مثبت" else "غير مثبت (يُستخدم بديل Media3)"}")
            }
        }
        Text(statusText, color = Color(0xFF38BDF8))

        if (videoFiles.isEmpty()) {
            Text("نزّل ملف فيديو أولاً لاستخدام أدوات المعالجة.", color = Color(0xFF94A3B8))
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(videoFiles, key = { it.absolutePath }) { file ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))) {
                        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                            Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    statusText = "جاري ضغط ${file.name}..."
                                    scope.launch {
                                        val out = File(app.downloadDir, "compressed_${file.name}")
                                        val res = app.mediaProcessor.compressVideo(file, out)
                                        statusText = res.message
                                    }
                                }) { Text("ضغط") }
                                OutlinedButton(onClick = {
                                    statusText = "جاري إزالة الصوت..."
                                    scope.launch {
                                        val out = File(app.downloadDir, "muted_${file.name}")
                                        val res = app.mediaProcessor.compressVideo(file, out, removeAudio = true)
                                        statusText = res.message
                                    }
                                }) { Text("إزالة الصوت") }
                                OutlinedButton(onClick = {
                                    statusText = "جاري استخراج الصوت..."
                                    scope.launch {
                                        val out = File(app.downloadDir, "${file.nameWithoutExtension}.m4a")
                                        val res = withContext(Dispatchers.IO) {
                                            app.mediaProcessor.extractAudioTrack(file, out)
                                        }
                                        statusText = res.message
                                    }
                                }) { Text("استخراج صوت") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun EnginesUpdaterScreen(app: App) {
    val scope = rememberCoroutineScope()
    var repoUrl by remember { mutableStateOf(app.updateManager.repositoryBaseUrl) }
    var channel by remember { mutableStateOf(app.updateManager.channel) }
    var wifiOnly by remember { mutableStateOf(app.updateManager.wifiOnlyUpdates) }
    var statusMessage by remember { mutableStateOf("اضغط \"فحص التحديثات\" للتحقق من المستودع.") }
    var items by remember { mutableStateOf<List<UpdateCheckItem>>(emptyList()) }

    val installed = remember(statusMessage) { app.updateManager.loadInstalledStates() }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("نظام تحديث المحركات المستقل", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))) {
            Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("حالة المحركات:", fontWeight = FontWeight.SemiBold)
                Text("• yt-dlp runtime: ${if (app.extractorEngine.isYtDlpRuntimeAvailable()) "مثبت" else "غير مثبت (يُستخدم HLS/DASH/HTML)"}")
                Text("• site-rules: v${app.extractorEngine.currentSiteRulesVersion()}")
                Text("• Media3 Player & Transformer: 1.4.1 (مدمج)")
                Text("• OkHttp Download Engine: 4.12.0 (مدمج)")
                installed.values.forEach { st ->
                    Text("• ${st.id}: v${st.version}${st.previousVersion?.let { " (سابق: $it)" } ?: ""}")
                }
            }
        }

        OutlinedTextField(
            value = repoUrl,
            onValueChange = {
                repoUrl = it
                app.updateManager.repositoryBaseUrl = it
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("رابط مستودع المحركات (GitHub)") }
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            UpdateChannel.entries.forEach { ch ->
                FilterChip(
                    selected = channel == ch,
                    onClick = {
                        channel = ch
                        app.updateManager.channel = ch
                    },
                    label = { Text(ch.labelAr) }
                )
            }
            Spacer(Modifier.weight(1f))
            Text("Wi-Fi")
            Switch(checked = wifiOnly, onCheckedChange = {
                wifiOnly = it
                app.updateManager.wifiOnlyUpdates = it
            })
        }

        Button(onClick = {
            statusMessage = "جاري فحص التحديثات..."
            scope.launch {
                val res = app.updateManager.checkForUpdates()
                res.onSuccess {
                    items = it
                    statusMessage = "تم الفحص: ${it.size} محرك في المستودع."
                }.onFailure {
                    statusMessage = it.message ?: "تعذر فحص التحديثات"
                }
            }
        }, modifier = Modifier.fillMaxWidth()) {
            Text("فحص التحديثات")
        }

        Text(statusMessage, color = Color(0xFF38BDF8), style = MaterialTheme.typography.bodySmall)

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items, key = { it.packageInfo.id }) { item ->
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${item.packageInfo.name} (${item.packageInfo.version})", fontWeight = FontWeight.Medium)
                            Text(
                                "المثبت: ${item.installedVersion ?: "غير مثبت"} • ${if (item.hasUpdate) "تحديث متاح" else "محدّث"}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (item.hasUpdate) {
                            Button(onClick = {
                                scope.launch {
                                    val r = app.updateManager.installUpdate(item.packageInfo)
                                    statusMessage = r.message
                                }
                            }) { Text("تحديث") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MediaPlayerOverlay(filePath: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val mediaUri = remember(filePath) {
        if (filePath.startsWith("content://") || filePath.startsWith("file://") || filePath.startsWith("http")) {
            android.net.Uri.parse(filePath)
        } else {
            android.net.Uri.fromFile(File(filePath))
        }
    }
    val displayTitle = remember(filePath) {
        if (filePath.startsWith("content://")) filePath.substringAfterLast('/') else File(filePath).name
    }
    val player = remember(mediaUri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(mediaUri))
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player) {
        onDispose { player.release() }
    }

    Column(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Row(
            modifier = Modifier.fillMaxWidth().background(Color(0xFF0F172A)).padding(8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(displayTitle, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White)
            }
        }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx -> PlayerView(ctx).apply { this.player = player } }
        )
    }
}
