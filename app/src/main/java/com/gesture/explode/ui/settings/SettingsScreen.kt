package com.gesture.explode.ui.settings

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import com.gesture.explode.R
import com.gesture.explode.domain.InkEngineMode
import com.gesture.explode.domain.MlKitModelState
import com.gesture.explode.ui.components.AppsGridIcon
import com.gesture.explode.ui.components.HapticWaveIcon
import com.gesture.explode.ui.components.IconPackSymbol
import com.gesture.explode.ui.components.SettingSectionHeader
import com.gesture.explode.ui.components.SettingSwitchRow
import com.gesture.explode.ui.components.ShortcutsSymbol
import com.gesture.explode.ui.theme.ThemeMode
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    isChinese: Boolean,
    hasContactPermission: Boolean,
    searchContactsEnabled: Boolean,
    onSearchContactsChange: (Boolean) -> Unit,
    onRequestContactPermission: () -> Unit,
    searchAppsEnabled: Boolean,
    onSearchAppsChange: (Boolean) -> Unit,
    hasShortcutHostPermission: Boolean,
    onOpenShortcutHostSettings: () -> Unit,
    searchSettingsEnabled: Boolean,
    onSearchSettingsChange: (Boolean) -> Unit,
    searchIconPacksEnabled: Boolean,
    onSearchIconPacksChange: (Boolean) -> Unit,
    smartRankingEnabled: Boolean,
    onSmartRankingChange: (Boolean) -> Unit,
    inkEngineMode: InkEngineMode,
    onInkEngineModeChange: (InkEngineMode) -> Unit,
    mlKitSupported: Boolean,
    mlKitState: MlKitModelState,
    mlKitError: String?,
    onDownloadMlKitModel: () -> Unit,
    onDeleteMlKitModel: () -> Unit,
    writingSpeedDelay: Long,
    onWritingSpeedChange: (Long) -> Unit,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    dynamicColorEnabled: Boolean,
    onDynamicColorChange: (Boolean) -> Unit,
    hapticsEnabled: Boolean,
    onHapticsChange: (Boolean) -> Unit,
    hapticStrength: Float,
    onHapticStrengthChange: (Float) -> Unit,
    onPreviewHapticStrength: (Float) -> Unit,
    onOpenGuide: () -> Unit,
    onBack: () -> Unit,
    onOpenGithub: () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme

    Scaffold(
        containerColor = colorScheme.surface,
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = if (isChinese) "设置" else "Settings",
                        style = MaterialTheme.typography.titleLarge,
                        color = colorScheme.onSurface
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = if (isChinese) "返回" else "Back",
                            tint = colorScheme.onSurface
                        )
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)
        ) {
            // Section 1: Search Scope & Ranking
            item {
                SettingSectionHeader(if (isChinese) "搜索范围与排序" else "Search Scope & Ranking")
                Card(
                    colors = CardDefaults.cardColors(containerColor = colorScheme.surfaceContainer),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Column {
                        val contactsSupporting = when {
                            searchContactsEnabled && !hasContactPermission ->
                                if (isChinese) "未授予通讯录权限，点击立即授权" else "Permission needed — tap to grant"
                            !searchContactsEnabled ->
                                if (isChinese) "默认关闭，按需开启本地通讯录检索" else "Off by default — enable to search local contacts"
                            else -> null
                        }

                        SettingSwitchRow(
                            label = if (isChinese) "联系人" else "Contacts",
                            supportingText = contactsSupporting,
                            checked = searchContactsEnabled && hasContactPermission,
                            onCheckedChange = { wantEnable ->
                                if (wantEnable && !hasContactPermission) {
                                    onSearchContactsChange(true)
                                    onRequestContactPermission()
                                } else {
                                    onSearchContactsChange(wantEnable)
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Person,
                                contentDescription = null,
                                tint = colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = colorScheme.outlineVariant.copy(alpha = 0.35f)
                        )
                        SettingSwitchRow(
                            label = if (isChinese) "应用软件" else "Applications",
                            checked = searchAppsEnabled,
                            onCheckedChange = onSearchAppsChange
                        ) {
                            AppsGridIcon(
                                tint = colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = colorScheme.outlineVariant.copy(alpha = 0.35f)
                        )
                        ListItem(
                            modifier = Modifier.clickable(onClick = onOpenShortcutHostSettings),
                            headlineContent = {
                                Text(
                                    text = if (isChinese) "应用快捷方式增强" else "Enhanced App Shortcuts",
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = colorScheme.onSurface
                                )
                            },
                            supportingContent = {
                                Text(
                                    text = if (hasShortcutHostPermission) {
                                        if (isChinese) {
                                            "已开启 · 获取微信付款等动态快捷方式跳转"
                                        } else {
                                            "Active · Access dynamic app shortcuts (e.g. WeChat Pay)"
                                        }
                                    } else {
                                        if (isChinese) {
                                            "获取微信付款等动态快捷方式跳转"
                                        } else {
                                            "Access dynamic app shortcuts (e.g. WeChat Pay)"
                                        }
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (hasShortcutHostPermission) colorScheme.primary else colorScheme.onSurfaceVariant
                                )
                            },
                            leadingContent = {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(colorScheme.surfaceContainerHigh),
                                    contentAlignment = Alignment.Center
                                ) {
                                    ShortcutsSymbol(
                                        tint = colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            },
                            trailingContent = {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = colorScheme.onSurfaceVariant
                                )
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = colorScheme.outlineVariant.copy(alpha = 0.35f)
                        )
                        SettingSwitchRow(
                            label = if (isChinese) "系统设置" else "System Settings",
                            checked = searchSettingsEnabled,
                            onCheckedChange = onSearchSettingsChange
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = null,
                                tint = colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = colorScheme.outlineVariant.copy(alpha = 0.35f)
                        )
                        SettingSwitchRow(
                            label = if (isChinese) "图标包" else "Icon Packs",
                            checked = searchIconPacksEnabled,
                            onCheckedChange = onSearchIconPacksChange
                        ) {
                            IconPackSymbol(
                                tint = colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = colorScheme.outlineVariant.copy(alpha = 0.35f)
                        )
                        SettingSwitchRow(
                            label = if (isChinese) "智能加权排序" else "Smart Frecency Ranking",
                            supportingText = if (isChinese) {
                                "根据使用频率与最近打开时间优先排序常用结果"
                            } else {
                                "Prioritize frequently and recently launched items"
                            },
                            checked = smartRankingEnabled,
                            onCheckedChange = onSmartRankingChange
                        ) {
                            Icon(
                                imageVector = Icons.Default.Star,
                                contentDescription = null,
                                tint = colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            // Section 2: Recognition Engine & Speed
            item {
                SettingSectionHeader(if (isChinese) "手写识别引擎与速度" else "Recognition Engine & Speed")
                Card(
                    colors = CardDefaults.cardColors(containerColor = colorScheme.surfaceContainer),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = if (isChinese) "识别引擎（0-9 / A-Z）" else "Recognition Engine (0-9 / A-Z)",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = colorScheme.onSurface
                        )
                        Spacer(Modifier.height(8.dp))

                        if (!mlKitSupported) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = if (isChinese) {
                                        "内置双流离线引擎（在线轨迹 Transformer + 图像 CNN · 零联网权限）"
                                    } else {
                                        "Built-in Dual-Stream Offline Engine (StrokeTransformer + CNN · Zero Network)"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                )
                            }
                        } else {
                            val mlReady = mlKitState == MlKitModelState.READY_OFFLINE
                            val engineOptions = listOf(
                                (if (isChinese) "内置双流引擎" else "Built-in Dual") to InkEngineMode.BUILTIN_DUAL,
                                (if (isChinese) "ML Kit 增强" else "ML Kit Pro") to InkEngineMode.MLKIT_ENHANCED
                            )
                            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                engineOptions.forEachIndexed { idx, (label, mode) ->
                                    val selected = if (mode == InkEngineMode.MLKIT_ENHANCED) {
                                        inkEngineMode == InkEngineMode.MLKIT_ENHANCED && mlReady
                                    } else {
                                        inkEngineMode == InkEngineMode.BUILTIN_DUAL || !mlReady
                                    }
                                    SegmentedButton(
                                        selected = selected,
                                        onClick = {
                                            if (mode == InkEngineMode.MLKIT_ENHANCED && !mlReady) {
                                                onDownloadMlKitModel()
                                            } else {
                                                onInkEngineModeChange(mode)
                                            }
                                        },
                                        shape = SegmentedButtonDefaults.itemShape(index = idx, count = engineOptions.size)
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.height(10.dp))

                            when (mlKitState) {
                                MlKitModelState.NOT_DOWNLOADED, MlKitModelState.ERROR -> {
                                    Text(
                                        text = if (isChinese) {
                                            if (mlKitState == MlKitModelState.ERROR) {
                                                "下载失败（${mlKitError ?: "请检查网络"}）。联网下载一次后即自动停止联网并永久离线运行。"
                                            } else {
                                                "默认使用内置双流离线引擎（0 网络请求）；可按需联网下载一次 Google 增强模型（约 20MB），下载完成后锁死联网、永久离线运行。"
                                            }
                                        } else {
                                            if (mlKitState == MlKitModelState.ERROR) {
                                                "Download failed (${mlKitError ?: "check network"}). Downloads once and runs 100% offline thereafter."
                                            } else {
                                                "Uses built-in dual-stream offline engine by default. Optionally download Google ML Kit (~20MB) once, then run offline forever."
                                            }
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (mlKitState == MlKitModelState.ERROR) colorScheme.error else colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    FilledTonalButton(
                                        onClick = onDownloadMlKitModel,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = if (isChinese) {
                                                if (mlKitState == MlKitModelState.ERROR) "重试联网下载（仅一次）" else "联网下载一次增强模型并启用"
                                            } else {
                                                if (mlKitState == MlKitModelState.ERROR) "Retry One-Time Download" else "Download Once & Enable"
                                            }
                                        )
                                    }
                                }
                                MlKitModelState.DOWNLOADING -> {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.2.dp,
                                            color = colorScheme.primary
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            text = if (isChinese) {
                                                "正在下载增强模型（完成后将自动锁死后续联网）..."
                                            } else {
                                                "Downloading model (network locks off once complete)..."
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colorScheme.primary
                                        )
                                    }
                                }
                                MlKitModelState.READY_OFFLINE -> {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (isChinese) {
                                                if (inkEngineMode == InkEngineMode.MLKIT_ENHANCED) {
                                                    "增强模型已就绪 · 已停止联网，纯离线运行中"
                                                } else {
                                                    "增强模型已缓存于本地（当前使用内置双流引擎）"
                                                }
                                            } else {
                                                if (inkEngineMode == InkEngineMode.MLKIT_ENHANCED) {
                                                    "Enhanced model ready · Network locked off, running offline"
                                                } else {
                                                    "Enhanced model cached locally (Built-in Dual active)"
                                                }
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colorScheme.primary,
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(onClick = onDeleteMlKitModel) {
                                            Text(
                                                text = if (isChinese) "删除模型" else "Delete",
                                                style = MaterialTheme.typography.labelMedium
                                            )
                                        }
                                    }
                                }
                                MlKitModelState.UNSUPPORTED -> Unit
                            }
                        }

                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 14.dp),
                            color = colorScheme.outlineVariant.copy(alpha = 0.35f)
                        )

                        Text(
                            text = if (isChinese) "多笔等待间隔" else "Multi-Stroke Wait Delay",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = colorScheme.onSurface
                        )
                        Spacer(Modifier.height(10.dp))

                        val speedOptions = listOf(
                            (if (isChinese) "快 300ms" else "Fast 300ms") to 300L,
                            (if (isChinese) "中 500ms" else "Mid 500ms") to 500L,
                            (if (isChinese) "慢 800ms" else "Slow 800ms") to 800L
                        )
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            speedOptions.forEachIndexed { index, (label, delayMs) ->
                                SegmentedButton(
                                    selected = writingSpeedDelay == delayMs,
                                    onClick = { onWritingSpeedChange(delayMs) },
                                    shape = SegmentedButtonDefaults.itemShape(index = index, count = speedOptions.size)
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = if (isChinese) {
                                "用于等待多笔画字符（如 4 / t / f / x）落下一笔的间隔时间。"
                            } else {
                                "Wait window for multi-stroke characters like 4, t, f, or x."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Section 3: Appearance & Haptics
            item {
                SettingSectionHeader(if (isChinese) "外观与触感" else "Appearance & Haptics")
                Card(
                    colors = CardDefaults.cardColors(containerColor = colorScheme.surfaceContainer),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Column {
                        Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 12.dp)) {
                            Text(
                                text = if (isChinese) "主题模式" else "Theme Mode",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = colorScheme.onSurface
                            )
                            Spacer(Modifier.height(10.dp))
                            val themeOptions = listOf(
                                (if (isChinese) "跟随系统" else "System") to ThemeMode.SYSTEM,
                                (if (isChinese) "浅色" else "Light") to ThemeMode.LIGHT,
                                (if (isChinese) "深色" else "Dark") to ThemeMode.DARK
                            )
                            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                themeOptions.forEachIndexed { index, (label, mode) ->
                                    SegmentedButton(
                                        selected = themeMode == mode,
                                        onClick = { onThemeModeChange(mode) },
                                        shape = SegmentedButtonDefaults.itemShape(index = index, count = themeOptions.size)
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = colorScheme.outlineVariant.copy(alpha = 0.35f)
                        )
                        SettingSwitchRow(
                            label = if (isChinese) "动态取色 (Material You)" else "Dynamic Color (Material You)",
                            supportingText = if (isChinese) {
                                "浅色模式跟随壁纸，深色模式固定高对比配色"
                            } else {
                                "Follows wallpaper in light mode; high-contrast amber palette in dark mode"
                            },
                            checked = dynamicColorEnabled,
                            onCheckedChange = onDynamicColorChange
                        ) {
                            Icon(
                                imageVector = Icons.Default.Star,
                                contentDescription = null,
                                tint = colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = colorScheme.outlineVariant.copy(alpha = 0.35f)
                        )
                        SettingSwitchRow(
                            label = if (isChinese) "触觉反馈" else "Haptic Feedback",
                            supportingText = if (isChinese) "手写识别、退格与启动时提供微震提示" else "Subtle vibration on recognition, delete, and launch",
                            checked = hapticsEnabled,
                            onCheckedChange = onHapticsChange
                        ) {
                            HapticWaveIcon(
                                tint = colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        AnimatedVisibility(visible = hapticsEnabled) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
                            ) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(bottom = 12.dp),
                                    color = colorScheme.outlineVariant.copy(alpha = 0.28f)
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (isChinese) "震动强度" else "Haptic Intensity",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.weight(1f))
                                    Text(
                                        text = "${(hapticStrength * 100f).roundToInt()}%",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = colorScheme.primary
                                    )
                                }
                                Slider(
                                    value = hapticStrength,
                                    onValueChange = { raw ->
                                        val snapped = ((raw * 10f).roundToInt() / 10f).coerceIn(0.2f, 1.0f)
                                        if (snapped != hapticStrength) {
                                            onHapticStrengthChange(snapped)
                                            onPreviewHapticStrength(snapped)
                                        }
                                    },
                                    valueRange = 0.2f..1.0f,
                                    steps = 7,
                                    onValueChangeFinished = {
                                        onPreviewHapticStrength(hapticStrength)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Section 4: Help & About
            item {
                SettingSectionHeader(if (isChinese) "帮助与关于" else "Help & About")
                Card(
                    colors = CardDefaults.cardColors(containerColor = colorScheme.surfaceContainer),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    ListItem(
                        modifier = Modifier.clickable(onClick = onOpenGuide),
                        headlineContent = {
                            Text(
                                text = if (isChinese) "手势交互速览" else "Gesture Guide",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = colorScheme.onSurface
                            )
                        },
                        supportingContent = {
                            Text(
                                text = if (isChinese) "查看全屏手写、长按快捷动作与滚动操作" else "Tips for writing, long-press shortcuts, and scrolling",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        },
                        leadingContent = {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(colorScheme.surfaceContainerHigh),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Info,
                                    contentDescription = null,
                                    tint = colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        },
                        trailingContent = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                tint = colorScheme.onSurfaceVariant
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
            }

            // Footer Version & GitHub
            item {
                val packageInfo = remember {
                    try {
                        context.packageManager.getPackageInfo(context.packageName, 0)
                    } catch (_: Exception) {
                        null
                    }
                }
                val vName = packageInfo?.versionName ?: "2.0"
                val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    packageInfo?.longVersionCode ?: 0L
                } else {
                    @Suppress("DEPRECATION")
                    packageInfo?.versionCode?.toLong() ?: 0L
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenGithub)
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.github),
                        contentDescription = "GitHub Repository",
                        tint = colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Gesture Explode v$vName (Build $vCode)",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                    )
                }
            }
        }
    }
}
