package com.watchai.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.watchai.app.call.CallPhase
import com.watchai.app.call.SessionStateHolder
import com.watchai.app.call.SessionUiState
import com.watchai.app.call.WatchAiSessionService
import com.watchai.app.data.AiProviderType
import com.watchai.app.data.OtaState
import com.watchai.app.data.OtaUpdateManager
import com.watchai.app.data.SettingsStore
import com.watchai.app.data.WatchAiConfig
import kotlinx.coroutines.launch
import java.io.File

private val BgDark = Color(0xFF0B1020)
private val CardDark = Color(0xFF141B2D)
private val AccentCyan = Color(0xFF38BDF8)
private val AccentGreen = Color(0xFF22C55E)
private val AccentRed = Color(0xFFEF4444)
private val AccentPurple = Color(0xFFA855F7)

class MainActivity : ComponentActivity() {

    private lateinit var settingsStore: SettingsStore

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val denied = results.filterValues { !it }.keys
        if (denied.isEmpty()) {
            WatchAiSessionService.startBridge(this)
        } else {
            Toast.makeText(this, "請允許麥克風與藍牙權限以啟用手錶通話", Toast.LENGTH_LONG).show()
        }
    }

    private val roleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        Toast.makeText(this, "已返回撥號攔截設定", Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settingsStore = (application as WatchAiApplication).settingsStore
        requestRequiredPermissions()

        setContent {
            val colors = darkColorScheme(
                primary = AccentCyan,
                background = BgDark,
                surface = CardDark,
                onBackground = Color.White,
                onSurface = Color.White
            )

            MaterialTheme(colorScheme = colors) {
                var selectedTab by remember { mutableIntStateOf(0) }
                var config by remember { mutableStateOf(settingsStore.load()) }
                val uiState by SessionStateHolder.state.collectAsState()
                val otaState by OtaUpdateManager.state.collectAsState()
                val scope = rememberCoroutineScope()

                LaunchedEffect(Unit) {
                    OtaUpdateManager.checkForUpdates(this@MainActivity, autoDownload = true)
                }

                Scaffold(
                    containerColor = BgDark,
                    bottomBar = {
                        NavigationBar(containerColor = CardDark) {
                            NavigationBarItem(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                icon = { Icon(Icons.Default.Call, contentDescription = null) },
                                label = { Text("通話控制台") }
                            )
                            NavigationBarItem(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                                label = { Text("AI 與連線設定") }
                            )
                        }
                    }
                ) { padding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                    ) {
                        if (selectedTab == 0) {
                            DashboardScreen(
                                uiState = uiState,
                                otaState = otaState,
                                config = config,
                                onToggleCall = {
                                    if (!hasAudioAndBtPermissions()) {
                                        requestRequiredPermissions()
                                    } else {
                                        WatchAiSessionService.toggleCall(this@MainActivity)
                                    }
                                },
                                onStartBridge = {
                                    if (!hasAudioAndBtPermissions()) {
                                        requestRequiredPermissions()
                                    } else {
                                        WatchAiSessionService.startBridge(this@MainActivity)
                                    }
                                },
                                onSelectProvider = { provider ->
                                    config = config.copy(activeProvider = provider)
                                    settingsStore.save(config)
                                    SessionStateHolder.update { it.copy(activeProvider = provider) }
                                },
                                onRequestBatteryExemption = { requestIgnoreBatteryOptimization() },
                                onOpenAppInfo = { openAppDetailsSettings() },
                                onRequestDialRedirection = { requestCallRedirectionRole() },
                                onCheckOta = {
                                    scope.launch {
                                        OtaUpdateManager.checkForUpdates(this@MainActivity, autoDownload = true)
                                    }
                                },
                                onInstallDownloadedApk = { path ->
                                    OtaUpdateManager.launchApkInstaller(this@MainActivity, File(path))
                                },
                                onOpenWatchZpkUrl = { url ->
                                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                }
                            )
                        } else {
                            SettingsScreen(
                                config = config,
                                onSave = { updated ->
                                    config = updated
                                    settingsStore.save(updated)
                                    SessionStateHolder.update {
                                        it.copy(
                                            activeProvider = updated.activeProvider,
                                            activeModel = updated.geminiModel
                                        )
                                    }
                                    Toast.makeText(this@MainActivity, "設定已儲存", Toast.LENGTH_SHORT).show()
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    private fun hasAudioAndBtPermissions(): Boolean {
        val mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val bt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else true
        return mic && bt
    }

    private fun requestRequiredPermissions() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            WatchAiSessionService.startBridge(this)
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimization() {
        try {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            } else {
                Toast.makeText(this, "已允許背景電池無限制", Toast.LENGTH_SHORT).show()
            }
        } catch (_: Exception) {
            openAppDetailsSettings()
        }
    }

    private fun openAppDetailsSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$packageName")
        }
        startActivity(intent)
    }

    private fun requestCallRedirectionRole() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_CALL_REDIRECTION)) {
                roleLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_CALL_REDIRECTION))
            } else {
                Toast.makeText(
                    this,
                    "OriginOS 未開放系統撥號攔截角色，建議直接使用手錶專屬 App 或控制中心磁貼",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }
}

@Composable
private fun DashboardScreen(
    uiState: SessionUiState,
    otaState: OtaState,
    config: WatchAiConfig,
    onToggleCall: () -> Unit,
    onStartBridge: () -> Unit,
    onSelectProvider: (AiProviderType) -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onRequestDialRedirection: () -> Unit,
    onCheckOta: () -> Unit,
    onInstallDownloadedApk: (String) -> Unit,
    onOpenWatchZpkUrl: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "WatchAI 手錶語音橋接",
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
        Text(
            text = "Amazfit GTR 3 Pro × Vivo OriginOS 7",
            fontSize = 13.sp,
            color = Color(0xFF94A3B8)
        )

        Spacer(modifier = Modifier.height(16.dp))

        // Provider selector chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AiProviderType.entries.forEach { p ->
                val selected = config.activeProvider == p
                FilterChip(
                    selected = selected,
                    onClick = { onSelectProvider(p) },
                    label = { Text(p.displayName) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = AccentCyan.copy(alpha = 0.25f),
                        selectedLabelColor = AccentCyan
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Big glowing Call / Hangup button
        val isActive = uiState.isCallActive
        val ringColors = when (uiState.phase) {
            CallPhase.SPEAKING -> listOf(AccentPurple, AccentCyan)
            CallPhase.LISTENING -> listOf(AccentGreen, AccentCyan)
            CallPhase.CONNECTING -> listOf(Color(0xFFF59E0B), AccentCyan)
            CallPhase.ERROR -> listOf(AccentRed, Color(0xFFF97316))
            CallPhase.IDLE -> listOf(Color(0xFF1E293B), Color(0xFF334155))
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(168.dp)
                .clip(CircleShape)
                .background(Brush.radialGradient(ringColors))
                .border(3.dp, if (isActive) AccentRed else AccentCyan, CircleShape)
                .clickable { onToggleCall() }
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = if (isActive) Icons.Default.Close else Icons.Default.Call,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(44.dp)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (isActive) "掛斷通話" else "開始 AI 通話",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = uiState.phase.label,
            color = if (uiState.phase == CallPhase.ERROR) AccentRed else AccentCyan,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = uiState.statusDetail,
            color = Color(0xFFCBD5E1),
            fontSize = 12.sp
        )

        Spacer(modifier = Modifier.height(16.dp))

        // Status Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = CardDark),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("連線與裝置狀態", fontWeight = FontWeight.Bold, color = AccentCyan, fontSize = 14.sp)
                Text("手錶橋接伺服器：${if (uiState.bridgeRunning) "運行中 (127.0.0.1:${config.bridgePort})" else "未啟動"}", fontSize = 13.sp)
                Text("藍牙通話裝置：${uiState.btDeviceName}", fontSize = 13.sp)
                Text("API Key 狀態：${if (config.geminiApiKey.isNotBlank()) "已設定" else "尚未填入（請至設定頁）"}", fontSize = 13.sp)
                if (!uiState.bridgeRunning) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Button(onClick = onStartBridge, modifier = Modifier.fillMaxWidth()) {
                        Text("啟動手錶背景橋接服務")
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Live Subtitles Card
        if (uiState.lastUserText.isNotBlank() || uiState.lastAiText.isNotBlank()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CardDark),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("即時對話字幕", fontWeight = FontWeight.Bold, color = AccentCyan, fontSize = 14.sp)
                    if (uiState.lastUserText.isNotBlank()) {
                        Text("你：${uiState.lastUserText}", color = Color(0xFFE2E8F0), fontSize = 13.sp)
                    }
                    if (uiState.lastAiText.isNotBlank()) {
                        Text("AI：${uiState.lastAiText}", color = Color(0xFF7DD3FC), fontSize = 14.sp)
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        // OriginOS 7 Helper Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = CardDark),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Build, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Vivo OriginOS 7 防殺後台必設", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 14.sp)
                }
                Text(
                    "為避免鎖屏後手錶喚醒失敗，請將本 App 與 Zepp App 都開啟「自啟動」與「允許後台高耗電」。",
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onRequestBatteryExemption, modifier = Modifier.weight(1f)) {
                        Text("忽略電池最佳化", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = onOpenAppInfo, modifier = Modifier.weight(1f)) {
                        Text("開啟自啟動設定", fontSize = 12.sp)
                    }
                }
                OutlinedButton(onClick = onRequestDialRedirection, modifier = Modifier.fillMaxWidth()) {
                    Text("進階：啟用「${config.interceptDialNumber}」手錶撥號攔截", fontSize = 12.sp)
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // OTA Auto-Update Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = CardDark),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("全自動 OTA 更新（手機＋手錶）", fontWeight = FontWeight.Bold, color = AccentCyan, fontSize = 14.sp)
                Text(
                    text = otaState.statusMessage,
                    color = Color(0xFFE2E8F0),
                    fontSize = 12.sp
                )
                Text(
                    text = "手錶端採遠端驅動架構，AI 模型與字幕邏輯會隨手機端 OTA 自動同步，無需頻繁重裝手錶。",
                    color = Color(0xFF94A3B8),
                    fontSize = 11.sp
                )
                if (otaState.downloading) {
                    LinearProgressIndicator(
                        progress = { otaState.downloadProgress / 100f },
                        modifier = Modifier.fillMaxWidth(),
                        color = AccentCyan
                    )
                    Text("下載進度：${otaState.downloadProgress}%", color = AccentCyan, fontSize = 12.sp)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onCheckOta,
                        enabled = !otaState.checking && !otaState.downloading,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (otaState.checking) "檢查中..." else "立即檢查 OTA", fontSize = 12.sp)
                    }
                    val downloaded = otaState.downloadedApkPath
                    if (!downloaded.isNullOrBlank()) {
                        Button(
                            onClick = { onInstallDownloadedApk(downloaded) },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentGreen, contentColor = BgDark),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("立即安裝新版", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                val zpkUrl = otaState.latestRelease?.zpkDownloadUrl
                if (otaState.watchUpdateAvailable && !zpkUrl.isNullOrBlank()) {
                    Button(
                        onClick = { onOpenWatchZpkUrl(zpkUrl) },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentPurple, contentColor = Color.White),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("下載新版手錶 .zpk (v${otaState.latestRelease.watchVersion})", fontSize = 12.sp)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Logs
        if (uiState.logs.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF0F172A)),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("連線紀錄", fontWeight = FontWeight.Bold, color = Color(0xFF94A3B8), fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(4.dp))
                    uiState.logs.takeLast(8).forEach { line ->
                        Text("• $line", color = Color(0xFFCBD5E1), fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    config: WatchAiConfig,
    onSave: (WatchAiConfig) -> Unit
) {
    var draft by remember(config) { mutableStateOf(config) }
    var showKey by remember { mutableStateOf(false) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = AccentCyan,
        unfocusedBorderColor = Color(0xFF334155),
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("AI 與手錶音訊設定", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)

        // Gemini Live Config
        Card(
            colors = CardDefaults.cardColors(containerColor = CardDark),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Gemini Live API（第一版主力）", fontWeight = FontWeight.Bold, color = AccentCyan)

                OutlinedTextField(
                    value = draft.geminiApiKey,
                    onValueChange = { draft = draft.copy(geminiApiKey = it) },
                    label = { Text("Google AI Studio API Key") },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(
                                if (showKey) Icons.Default.Lock else Icons.Default.Star,
                                contentDescription = null
                            )
                        }
                    },
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = draft.geminiModel,
                    onValueChange = { draft = draft.copy(geminiModel = it) },
                    label = { Text("Gemini Live 模型名稱") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "models/gemini-live-1",
                        "models/gemini-4-live",
                        "models/gemini-2.5-flash-native-audio-latest"
                    ).forEach { m ->
                        FilterChip(
                            selected = draft.geminiModel == m,
                            onClick = { draft = draft.copy(geminiModel = m) },
                            label = { Text(m.removePrefix("models/"), fontSize = 11.sp) }
                        )
                    }
                }

                Text("語音聲線", color = Color(0xFF94A3B8), fontSize = 12.sp)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("Aoede", "Puck", "Charon", "Kore", "Fenrir").forEach { v ->
                        FilterChip(
                            selected = draft.geminiVoice == v,
                            onClick = { draft = draft.copy(geminiVoice = v) },
                            label = { Text(v, fontSize = 12.sp) }
                        )
                    }
                }

                OutlinedTextField(
                    value = draft.systemPrompt,
                    onValueChange = { draft = draft.copy(systemPrompt = it) },
                    label = { Text("AI 人設 / 系統提示詞") },
                    minLines = 3,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Audio & Watch Options
        Card(
            colors = CardDefaults.cardColors(containerColor = CardDark),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("手錶藍牙通話與音訊設定", fontWeight = FontWeight.Bold, color = AccentCyan)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("優先走手錶藍牙通話 (HFP/SCO)", color = Color.White, fontSize = 14.sp)
                        Text("開啟後自動使用 GTR 3 Pro 麥克風與喇叭", color = Color(0xFF94A3B8), fontSize = 11.sp)
                    }
                    Switch(
                        checked = draft.preferBluetoothWatch,
                        onCheckedChange = { draft = draft.copy(preferBluetoothWatch = it) }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("啟用 Telecom 虛擬通話模式", color = Color.White, fontSize = 14.sp)
                        Text(
                            "預設關閉以保留手錶專屬 App 畫面；若 GTR 3 Pro 無法收音請開啟此項",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = draft.useTelecomVirtualCall,
                        onCheckedChange = { draft = draft.copy(useTelecomVirtualCall = it) }
                    )
                }

                OutlinedTextField(
                    value = draft.interceptDialNumber,
                    onValueChange = { draft = draft.copy(interceptDialNumber = it) },
                    label = { Text("手錶撥號攔截號碼（免話費）") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Future Providers Config
        Card(
            colors = CardDefaults.cardColors(containerColor = CardDark),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("未來擴充模型預留（Grok / Claude / Muse）", fontWeight = FontWeight.Bold, color = AccentPurple)
                OutlinedTextField(
                    value = draft.grokApiKey,
                    onValueChange = { draft = draft.copy(grokApiKey = it) },
                    label = { Text("Grok API Key（選填）") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = draft.claudeApiKey,
                    onValueChange = { draft = draft.copy(claudeApiKey = it) },
                    label = { Text("Claude API Key（選填）") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = draft.museBaseUrl,
                    onValueChange = { draft = draft.copy(museBaseUrl = it) },
                    label = { Text("Muse / 自訂 OpenAI 相容端點") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Button(
            onClick = { onSave(draft) },
            colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = BgDark),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("儲存設定", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}
