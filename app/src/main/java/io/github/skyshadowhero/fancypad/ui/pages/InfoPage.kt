package io.github.skyshadowhero.fancypad.ui.pages

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.skyshadowhero.fancypad.BuildConfig
import io.github.skyshadowhero.fancypad.PrefKeys
import io.github.skyshadowhero.fancypad.data.REPOSITORY_URL
import io.github.skyshadowhero.fancypad.data.ReleaseInfo
import io.github.skyshadowhero.fancypad.data.UpdateCheckResult
import io.github.skyshadowhero.fancypad.data.UpdateRepository
import io.github.skyshadowhero.fancypad.ui.AppUiState
import io.github.skyshadowhero.fancypad.ui.ds.ArrowPreference
import io.github.skyshadowhero.fancypad.ui.ds.Card
import io.github.skyshadowhero.fancypad.ui.ds.DsTheme
import io.github.skyshadowhero.fancypad.ui.ds.SmallTitle
import io.github.skyshadowhero.fancypad.ui.ds.SwitchPreference
import io.github.skyshadowhero.fancypad.ui.ds.Text
import io.github.skyshadowhero.fancypad.ui.theme.isInDarkTheme
import io.github.skyshadowhero.fancypad.ui.utils.LauncherIcon
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.CardDefaults as MiuixCardDefaults
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme

private sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class Available(val release: ReleaseInfo) : UpdateUiState
    data class Current(val release: ReleaseInfo) : UpdateUiState
    data class Failed(val message: String) : UpdateUiState
}

/**
 * 「信息」页：外观（主题设置直接内嵌）、应用行为与项目地址。
 *
 * 主题设置原先是一个二级页，现在整块搬到这里：
 *  - 浅色 / 深色做成两张可选卡片（对齐 miuix example 的 `ThemeModePreview`）；
 *  - 「跟随系统」与「莫奈取色」各一个开关，莫奈默认关闭；
 *  - 明暗与是否莫奈合并存在同一个 [PrefKeys.THEME_MODE] 序号里（与 [io.github.skyshadowhero.fancypad.ui.theme.ThemeMode] 对应）。
 */
@Composable
fun InfoPage(
    uiState: AppUiState,
    onCredits: () -> Unit,
    padding: PaddingValues,
    scaffoldPadding: PaddingValues,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val coroutineScope = rememberCoroutineScope()
    var updateState by remember { mutableStateOf<UpdateUiState>(UpdateUiState.Idle) }
    var launcherIconHidden by remember { mutableStateOf(LauncherIcon.isHidden(context)) }

    fun applyThemeMode(mode: Int) {
        uiState.themeMode = mode
        uiState.save { editor -> editor.putInt(PrefKeys.THEME_MODE, mode) }
    }

    fun checkForUpdates() {
        if (updateState == UpdateUiState.Checking) return
        updateState = UpdateUiState.Checking
        coroutineScope.launch {
            updateState = runCatching { UpdateRepository.check(BuildConfig.VERSION_NAME) }
                .fold(
                    onSuccess = { result ->
                        when (result) {
                            is UpdateCheckResult.Available -> UpdateUiState.Available(result.release)
                            is UpdateCheckResult.UpToDate -> UpdateUiState.Current(result.latest)
                        }
                    },
                    onFailure = { error ->
                        UpdateUiState.Failed(error.message?.take(80) ?: "网络请求失败")
                    },
                )
        }
    }

    val updateSummary = when (val state = updateState) {
        UpdateUiState.Idle -> "当前版本 ${BuildConfig.VERSION_NAME} · 点击检查"
        UpdateUiState.Checking -> "正在连接 GitHub…"
        is UpdateUiState.Available -> "发现 ${state.release.tag} · 点击前往下载"
        is UpdateUiState.Current -> "已是最新版本 · ${BuildConfig.VERSION_NAME}"
        is UpdateUiState.Failed -> "检查失败：${state.message} · 点击重试"
    }

    // 与 miuix example 相同的映射：3..5 = 莫奈，0/3 = 跟随系统。
    val isMonet = uiState.themeMode in 3..5
    val isSystem = uiState.themeMode == 0 || uiState.themeMode == 3
    // 宽屏时预览插画改成横向，窄屏时是正方形（与 miuix example 一致）。
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val isWide = screenWidthDp >= 600
    val isDark = when (uiState.themeMode) {
        2, 5 -> true
        1, 4 -> false
        else -> isInDarkTheme()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(
            start = 12.dp,
            end = 12.dp,
            top = scaffoldPadding.calculateTopPadding() + 8.dp,
            bottom = scaffoldPadding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Top),
    ) {
        item { SmallTitle("外观") }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemeModeCard(
                    title = "浅色",
                    dark = false,
                    wide = isWide,
                    selected = !isDark,
                    modifier = Modifier.weight(1f),
                    onClick = { applyThemeMode(if (isMonet) 4 else 1) },
                )
                ThemeModeCard(
                    title = "深色",
                    dark = true,
                    wide = isWide,
                    selected = isDark,
                    modifier = Modifier.weight(1f),
                    onClick = { applyThemeMode(if (isMonet) 5 else 2) },
                )
            }
        }
        item {
            Card {
                SwitchPreference(
                    checked = isSystem,
                    onCheckedChange = { follow ->
                        applyThemeMode(
                            if (follow) {
                                if (isMonet) 3 else 0
                            } else {
                                when {
                                    isMonet && isDark -> 5
                                    isMonet -> 4
                                    isDark -> 2
                                    else -> 1
                                }
                            },
                        )
                    },
                    title = "跟随系统",
                    summary = "由系统的深色模式开关决定",
                )
                SwitchPreference(
                    checked = isMonet,
                    onCheckedChange = { monet ->
                        applyThemeMode(
                            when {
                                monet && isSystem -> 3
                                monet && isDark -> 5
                                monet -> 4
                                isSystem -> 0
                                isDark -> 2
                                else -> 1
                            },
                        )
                    },
                    title = "莫奈取色",
                    summary = "从壁纸提取主题色；默认关闭",
                )
            }
        }

        item { SmallTitle("应用") }
        item {
            Card {
                SwitchPreference(
                    checked = launcherIconHidden,
                    onCheckedChange = { hidden ->
                        launcherIconHidden = LauncherIcon.setHidden(context, hidden)
                    },
                    title = "隐藏桌面图标",
                    summary = "隐藏后仍可从 LSPosed 管理器打开",
                )
            }
        }

        item { SmallTitle("项目") }
        item {
            Card {
                ArrowPreference(
                    title = "检查更新",
                    summary = updateSummary,
                    enabled = updateState != UpdateUiState.Checking,
                    onClick = {
                        val available = updateState as? UpdateUiState.Available
                        if (available != null) {
                            runCatching { uriHandler.openUri(available.release.downloadUrl) }
                        } else {
                            checkForUpdates()
                        }
                    },
                )
                ArrowPreference(
                    title = "GitHub 仓库",
                    summary = REPOSITORY_URL,
                    onClick = { runCatching { uriHandler.openUri(REPOSITORY_URL) } },
                )
            }
        }

        item { SmallTitle("关于") }
        item {
            Card {
                ArrowPreference(
                    title = "致谢",
                    summary = "用到的开源库、素材与参考实现",
                    onClick = onCredits,
                )
            }
        }
    }
}

/**
 * 明暗模式预览卡：与 miuix example 的 `ThemeModePreview` 保持一致（同样的渐变插画、
 * 同样的选中描边与文字颜色）。项目没有引入 squircle 依赖，圆角用普通 RoundedCornerShape。
 */
@Composable
private fun ThemeModeCard(
    title: String,
    dark: Boolean,
    wide: Boolean,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    MiuixCard(
        modifier = modifier.semantics(mergeDescendants = true) {
            role = Role.RadioButton
            this.selected = selected
        },
        cornerRadius = 26.dp,
        insideMargin = PaddingValues(vertical = 6.dp),
        colors = MiuixCardDefaults.defaultColors(color = Color.Transparent),
        onClick = onClick,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    width = 3.dp,
                    color = if (selected) MiuixTheme.colorScheme.primary else Color.Transparent,
                    shape = RoundedCornerShape(26.dp),
                )
                .padding(6.dp),
        ) {
            ThemeModeIllustration(dark = dark, wide = wide)
        }
        MiuixText(
            text = title,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            color = if (selected) {
                MiuixTheme.colorScheme.primary
            } else {
                MiuixTheme.colorScheme.onSurfaceSecondary
            },
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

@Composable
private fun ThemeModeIllustration(
    dark: Boolean,
    wide: Boolean,
    modifier: Modifier = Modifier,
) {
    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(if (wide) 2f else 1f)
            .clip(RoundedCornerShape(20.dp))
            .drawWithCache {
                val bgBrush = Brush.verticalGradient(ThemeIllustrationGradientColors)
                val panelColor = if (dark) {
                    Color.Black.copy(alpha = 0.2f)
                } else {
                    Color.White.copy(alpha = 0.2f)
                }
                val lineColor = if (dark) {
                    Color.White.copy(alpha = 0.35f)
                } else {
                    Color(0xFF285ABC).copy(alpha = 0.6f)
                }
                onDrawBehind {
                    drawRect(brush = bgBrush)
                    val illustrationWidth = size.width * if (wide) 0.7f else 1f
                    val start = (size.width - illustrationWidth) / 2f
                    val unitX = illustrationWidth / 680f
                    val unitY = size.height / 680f
                    val cornerUnit = minOf(unitX, unitY)
                    val panelSize = Size(584f * unitX, 176f * unitY)
                    val panelCorner = CornerRadius(44f * cornerUnit)
                    val lineCorner = CornerRadius(12f * cornerUnit)
                    val lineX = start + 112f * unitX
                    val lineH = 24f * unitY
                    for (top in ThemeIllustrationRowTops) {
                        drawRoundRect(
                            color = panelColor,
                            topLeft = Offset(start + 48f * unitX, top * unitY),
                            size = panelSize,
                            cornerRadius = panelCorner,
                        )
                        ThemeIllustrationLineOffsets.forEachIndexed { index, offset ->
                            drawRoundRect(
                                color = lineColor,
                                topLeft = Offset(lineX, (top + offset) * unitY),
                                size = Size(ThemeIllustrationLineWidths[index] * unitX, lineH),
                                cornerRadius = lineCorner,
                            )
                        }
                    }
                }
            },
    )
}

private val ThemeIllustrationGradientColors = listOf(Color(0xFF406EFF), Color(0xFF55B9FA))
private val ThemeIllustrationRowTops = floatArrayOf(148f, 356f)
private val ThemeIllustrationLineOffsets = floatArrayOf(52f, 100f)
private val ThemeIllustrationLineWidths = floatArrayOf(460f, 312f)
