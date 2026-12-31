package io.github.skyshadowhero.fancypad.ui.pages

import io.github.skyshadowhero.fancypad.hooks.ScreenshotDevices
import io.github.skyshadowhero.fancypad.ui.*
import io.github.skyshadowhero.fancypad.ui.components.*
import io.github.skyshadowhero.fancypad.ui.navigation.*

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.Canvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.skyshadowhero.fancypad.BuildConfig
import io.github.skyshadowhero.fancypad.RemoteConfig
import io.github.skyshadowhero.fancypad.data.REPOSITORY_URL
import io.github.skyshadowhero.fancypad.ui.ds.*
import io.github.skyshadowhero.fancypad.ui.icon.AppIcons
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.CardDefaults as MiuixCardDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

/** 首页功能磁贴最多显示几个（随机挑，完整列表在「功能」页）。 */
private const val HOME_TILE_LIMIT = 6

/**
 * 首页：KernelSU 风格的卡片，一眼看清「这个模块现在到底有没有在生效」。
 *
 * 状态判定分三层，缺一层都会「开了没反应」：
 * 1. **作用域**——目标包没勾进 LSPosed 作用域，代码根本不会被注入；
 * 2. **开关**——域内的总开关没打开（每个域都有各自的总闸）；
 * 3. **进程**——作用域有了、开关也开了，但目标进程还没重启（system_server / SystemUI
 *    是开机注入的），会显示「等待进程启动」；正在跑旧代码的进程会显示「需重启」。
 *
 * 点未加入作用域的卡片不会进设置页，只会跳到「功能」页看缺哪个包。
 */
@Composable
fun HomePage(
    uiState: AppUiState,
    scopePackages: Set<String>,
    runningTargets: List<io.github.libxposed.service.HookedTarget>,
    onCheckUpdate: () -> Unit,
    onOpenScope: (AppScope) -> Unit,
    onOpenFeatures: () -> Unit,
    padding: PaddingValues,
    scaffoldPadding: PaddingValues,
) {
    val running = runningTargets
    val api = RemoteConfig.apiVersion()
    val framework = RemoteConfig.frameworkName()
    val uriHandler = LocalUriHandler.current

    // 首页磁贴只放一部分功能域：随机挑 6 个，其余走「功能」页。
    // 用 remember 固定本次组合，滚动重组时顺序不会乱跳。
    val homeScopes = remember { AppScope.entries.shuffled().take(HOME_TILE_LIMIT) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(
            start = 12.dp,
            end = 12.dp,
            // Tilt rotates around the touch point; a little outer room keeps the first card
            // from being clipped by LazyColumn's viewport without adding space inside it.
            top = scaffoldPadding.calculateTopPadding() + 16.dp,
            bottom = scaffoldPadding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Top),
    ) {
        // ---------------- 模块总体状态 ----------------
        item {
            val healthy = framework != null && scopePackages.isNotEmpty()
            HomeStatusCard(
                healthy = healthy,
                // 三态：还没结论（null）或已连接但作用域尚未读到 → 继续显示「正在连接」，
                // 只有确定没绑上（false）才允许出现「模块未激活」。
                connecting = uiState.serviceReady == null ||
                    (uiState.serviceReady == true && !uiState.scopeKnown),
                framework = framework,
                api = api,
                frameworkConnected = framework != null,
                updateAvailable = uiState.updateAvailable,
                latestVersionTag = uiState.latestRelease?.tag,
            )
        }

        // ---------------- 更新提示（仅有新版时出现） ----------------
        val release = uiState.latestRelease
        if (uiState.updateAvailable && release != null) {
            item {
                MiuixCard(
                    modifier = Modifier.fillMaxWidth(),
                    colors = MiuixCardDefaults.defaultColors(color = Color(0xFFE8F1FF)),
                    insideMargin = PaddingValues(0.dp),
                    onClick = { runCatching { uriHandler.openUri(release.downloadUrl) } },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = AppIcons.Download,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                            tint = Color(0xFF1B6FE0),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "新版本 ${release.tag} 可用",
                                style = DsTheme.textStyles.body1,
                                color = Color(0xFF111111),
                            )
                            Text(
                                text = "点击前往发布页下载",
                                style = DsTheme.textStyles.footnote1,
                                color = Color(0xFF626262),
                            )
                        }
                    }
                }
            }
        }

        // ---------------- 概览数据 ----------------
        item {
            HomeKpiCard(
                enabledScopes = AppScope.entries.count { it.enabledIn(uiState) },
                totalScopes = AppScope.entries.size,
                scopeCount = scopePackages.size,
                injected = running.size,
                stale = running.count {
                    it.state == io.github.libxposed.service.HookedTarget.State.STALE
                },
            )
        }

        // ---------------- 功能入口（磁贴，随机 6 个） ----------------
        item { SmallTitle("功能") }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                homeScopes.chunked(3).forEach { rowScopes ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowScopes.forEach { scope ->
                            val available = scope.inScope(scopePackages)
                            HomeScopeTile(
                                scope = scope,
                                health = scope.health(uiState, scopePackages, running),
                                modifier = Modifier.weight(1f),
                                onClick = { if (available) onOpenScope(scope) else onOpenFeatures() },
                            )
                        }
                        repeat(3 - rowScopes.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }

        // 磁贴只是快捷入口；完整的开关列表仍然从这里进「功能」页。
        item {
            Card {
                ArrowPreference(
                    title = "功能设置",
                    summary = "完整的功能开关列表",
                    onClick = onOpenFeatures,
                )
            }
        }

        // ---------------- 快捷操作 ----------------
        item { SmallTitle("快捷操作") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HomeActionTile(
                    label = "检查更新",
                    icon = AppIcons.Refresh,
                    modifier = Modifier.weight(1f),
                    onClick = onCheckUpdate,
                )
                HomeActionTile(
                    label = "GitHub",
                    icon = AppIcons.Link,
                    modifier = Modifier.weight(1f),
                    onClick = { runCatching { uriHandler.openUri(REPOSITORY_URL) } },
                )
            }
        }
    }
}

/** 四宫格数据卡：已开启 / 作用域 / 注入进程 / 需重启。 */
@Composable
private fun HomeKpiCard(
    enabledScopes: Int,
    totalScopes: Int,
    scopeCount: Int,
    injected: Int,
    stale: Int,
) {
    Card {
        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
            HomeKpiCell("$enabledScopes/$totalScopes", "已开启", Modifier.weight(1f))
            HomeKpiCell("$scopeCount", "作用域", Modifier.weight(1f))
            HomeKpiCell("$injected", "注入进程", Modifier.weight(1f))
            HomeKpiCell(
                value = "$stale",
                label = "需重启",
                modifier = Modifier.weight(1f),
                valueColor = if (stale > 0) Color(0xFFF2A33C) else null,
            )
        }
    }
}

@Composable
private fun HomeKpiCell(
    value: String,
    label: String,
    modifier: Modifier,
    valueColor: Color? = null,
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = DsTheme.textStyles.headline,
            color = valueColor ?: DsTheme.colorScheme.onBackground,
            maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = DsTheme.textStyles.footnote1,
            color = DsTheme.colorScheme.onBackgroundVariant,
            maxLines = 1,
        )
    }
}

/**
 * 首页磁贴的按压遮罩：按下时叠一层随按压淡入淡出的半透明遮罩。
 *
 * 首页只有顶部状态大卡片保留 Tilt；其余卡片都不再倾斜，只做这层遮罩。
 * 这里只观察指针、不消费事件，所以不会抢掉 Card 自己的点击。
 */
@Composable
private fun Modifier.tilePressMask(): Modifier {
    var pressed by remember { mutableStateOf(false) }
    val alpha by animateFloatAsState(
        targetValue = if (pressed) 0.08f else 0f,
        animationSpec = tween(durationMillis = 120),
        label = "homeTilePressMask",
    )
    val maskColor = if (DsTheme.colorScheme.isDark) Color.White else Color.Black
    return this
        .drawWithContent {
            drawContent()
            if (alpha > 0f) {
                drawRoundRect(
                    color = maskColor.copy(alpha = alpha),
                    cornerRadius = CornerRadius(16.dp.toPx()),
                )
            }
        }
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                pressed = true
                waitForUpOrCancellation(pass = PointerEventPass.Initial)
                pressed = false
            }
        }
}

/** 快捷操作磁贴：左侧图标 + 文字，和功能域的方形磁贴区分开。 */
@Composable
private fun HomeActionTile(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    MiuixCard(
        modifier = modifier.tilePressMask(),
        insideMargin = PaddingValues(0.dp),
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(text = label, style = DsTheme.textStyles.body1, maxLines = 1)
        }
    }
}

/** 功能域磁贴：图标 + 名称 + 右上角状态点。 */
@Composable
private fun HomeScopeTile(
    scope: AppScope,
    health: ScopeHealth,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val available = health != ScopeHealth.Missing
    MiuixCard(
        modifier = modifier.tilePressMask(),
        insideMargin = PaddingValues(0.dp),
        onClick = onClick,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box {
                ScopeIcon(scope, enabled = available)
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 6.dp, y = (-4).dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(health.dotColor()),
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = scope.label,
                style = DsTheme.textStyles.footnote1,
                color = if (available) {
                    DsTheme.colorScheme.onBackground
                } else {
                    DsTheme.colorScheme.onBackgroundVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 功能域在首页磁贴上的状态。 */
private enum class ScopeHealth { Active, Pending, Stale, Off, Missing }

private fun AppScope.health(
    uiState: AppUiState,
    scopePackages: Set<String>,
    targets: List<io.github.libxposed.service.HookedTarget>,
): ScopeHealth {
    if (!inScope(scopePackages)) return ScopeHealth.Missing
    if (this == AppScope.Screenshot && !ScreenshotDevices.isSupported(android.os.Build.DEVICE)) {
        return ScopeHealth.Missing
    }
    if (!enabledIn(uiState)) return ScopeHealth.Off
    if (staleCount(targets) > 0) return ScopeHealth.Stale
    val active = targets.count {
        it.state == io.github.libxposed.service.HookedTarget.State.UP_TO_DATE &&
            matchesProcess(it.processName)
    }
    return if (active > 0) ScopeHealth.Active else ScopeHealth.Pending
}

private fun ScopeHealth.dotColor(): Color = when (this) {
    // 生效中 / 已启用但进程还没起来：都算正常（绿）。用户开了开关却看到灰点会以为没开。
    ScopeHealth.Active, ScopeHealth.Pending -> Color(0xFF2ECC71)
    ScopeHealth.Stale -> Color(0xFFF2A33C)
    ScopeHealth.Missing -> Color(0xFFF04438)
    ScopeHealth.Off -> Color(0xFF9A9AA2)
}

/** 首页状态卡固定高度：绿/非绿/连接中/有新版本都不改变卡片高度。 */
private val HomeStatusCardHeight = 186.dp

@Composable
private fun HomeStatusCard(
    healthy: Boolean,
    connecting: Boolean = false,
    framework: String?,
    api: Int?,
    frameworkConnected: Boolean,
    updateAvailable: Boolean = false,
    latestVersionTag: String? = null,
) {
    // connecting 时保持中性色，避免每次进入都先闪一下红再变绿
    val statusSurface = when {
        connecting -> Color(0xFFEDEDF0)
        healthy -> Color(0xFFDDF8E5)
        else -> Color(0xFFFFE1DF)
    }
    val statusAccent = when {
        connecting -> Color(0xFF9A9AA2)
        healthy -> Color(0xFF2ECC71)
        else -> Color(0xFFF04438)
    }
    val primaryText = Color(0xFF111111)
    val secondaryText = Color(0xFF626262)
    val statusText = if (framework == null) {
        "未连接到 LSPosed 框架，所有功能都不会生效。"
    } else {
        // 作用域包数 / 注入进程数已经由下面的 chips 展示，这里不重复。
        "$framework（API $api）"
    }

    MiuixCard(
        modifier = Modifier.fillMaxWidth(),
        colors = MiuixCardDefaults.defaultColors(color = statusSurface, contentColor = primaryText),
        insideMargin = PaddingValues(0.dp),
        pressFeedbackType = PressFeedbackType.Tilt,
        onClick = {},
    ) {
        HomeStatusCardContent(
            connecting, healthy, statusAccent, primaryText, secondaryText,
            statusText, updateAvailable, latestVersionTag, frameworkConnected,
        )
    }
}

@Composable
private fun HomeStatusCardContent(
    connecting: Boolean,
    healthy: Boolean,
    accent: Color,
    primaryText: Color,
    secondaryText: Color,
    statusText: String,
    updateAvailable: Boolean,
    latestVersionTag: String?,
    frameworkConnected: Boolean,
) {
    if (connecting) {
        // 还在等 LSPosed 服务绑定：中性提示，不做「未激活」的判断
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(HomeStatusCardHeight)
                .padding(start = 18.dp, top = 18.dp, bottom = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("正在连接 LSPosed…", style = DsTheme.textStyles.headline, color = primaryText)
                Spacer(Modifier.height(8.dp))
                Text(
                    "正在读取模块作用域与注入状态",
                    style = DsTheme.textStyles.body1,
                    color = secondaryText,
                )
            }
        }
        return
    }

    if (!healthy) {
        // 两种未生效：框架没连上，或者连上了但还没给模块勾作用域。
        // 之前统一写「启用并重启系统界面」是不对的：本模块注入的是各目标应用，不需要重启系统界面。
        val title = if (frameworkConnected) "尚未配置作用域" else "未连接到 LSPosed"
        val hint = if (frameworkConnected) {
            "请在 LSPosed 中为本模块勾选目标应用，勾选后重启对应应用即可生效"
        } else {
            "请确认 LSPosed 已安装并启用，然后重新打开本应用"
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(HomeStatusCardHeight)
                .padding(start = 18.dp, top = 18.dp, bottom = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = DsTheme.textStyles.headline, color = primaryText)
                Spacer(Modifier.height(8.dp))
                Text(
                    hint,
                    style = DsTheme.textStyles.body1,
                    color = primaryText,
                )
            }
            Box(
                modifier = Modifier.width(96.dp).height(96.dp),
                contentAlignment = Alignment.Center,
            ) {
                StatusMark(
                    healthy = false,
                    color = accent,
                    modifier = Modifier.offset(x = 18.dp),
                )
            }
        }
        return
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(HomeStatusCardHeight)
            .padding(18.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(if (healthy) "工作中" else "未工作", style = DsTheme.textStyles.headline, color = primaryText)
            Spacer(Modifier.height(4.dp))
            Text("版本：${BuildConfig.VERSION_NAME}", style = DsTheme.textStyles.body1, color = primaryText)
            if (updateAvailable && latestVersionTag != null) {
                // 版本号下面直接提示有更新（颜色与状态色同系，稍暗一档保证可读）。
                Spacer(Modifier.height(2.dp))
                Text(
                    "有新版本 $latestVersionTag 可用",
                    style = DsTheme.textStyles.footnote1,
                    color = Color(0xFF178A4C),
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(if (healthy) "LSPosed" else "LSPosed 未连接", style = DsTheme.textStyles.body1, color = primaryText)
            Text(statusText, style = DsTheme.textStyles.footnote1, color = secondaryText)
        }
        Spacer(Modifier.width(10.dp))
        Box(
            modifier = Modifier.width(104.dp).height(150.dp),
            contentAlignment = Alignment.BottomEnd,
        ) {
            StatusMark(
                healthy = healthy,
                updateAvailable = updateAvailable,
                color = accent,
                modifier = Modifier.align(Alignment.BottomEnd).offset(x = 44.dp, y = 44.dp),
            )
        }
    }
}

/**
 * 状态圆环 + 中央标记。
 *
 * - 正常：勾
 * - 未激活：叉
 * - 有可用更新：感叹号（颜色沿用状态色，不额外变色）
 */
@Composable
private fun StatusMark(
    healthy: Boolean,
    color: Color,
    updateAvailable: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.size(104.dp)) {
        val strokeWidth = size.minDimension * 0.105f
        drawCircle(color = color, style = Stroke(width = strokeWidth))
        if (updateAvailable && healthy) {
            // 感叹号：竖条 + 下方圆点。
            drawLine(
                color = color,
                start = androidx.compose.ui.geometry.Offset(size.width * 0.5f, size.height * 0.27f),
                end = androidx.compose.ui.geometry.Offset(size.width * 0.5f, size.height * 0.58f),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
            drawCircle(
                color = color,
                radius = strokeWidth * 0.62f,
                center = androidx.compose.ui.geometry.Offset(size.width * 0.5f, size.height * 0.73f),
            )
            return@Canvas
        }
        val mark = Path().apply {
            if (healthy) {
                moveTo(size.width * 0.25f, size.height * 0.52f)
                lineTo(size.width * 0.43f, size.height * 0.69f)
                lineTo(size.width * 0.76f, size.height * 0.34f)
            } else {
                moveTo(size.width * 0.34f, size.height * 0.34f)
                lineTo(size.width * 0.66f, size.height * 0.66f)
                moveTo(size.width * 0.66f, size.height * 0.34f)
                lineTo(size.width * 0.34f, size.height * 0.66f)
            }
        }
        drawPath(
            path = mark,
            color = color,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
        )
    }
}

/** 功能域图标：颜色与同一行标题文字保持一致。 */
@Composable
internal fun ScopeIcon(scope: AppScope, enabled: Boolean = true) {
    val tint = if (enabled) {
        MiuixTheme.colorScheme.onBackground
    } else {
        MiuixTheme.colorScheme.disabledOnSecondaryVariant
    }
    if (scope.iconRes != 0) {
        Icon(
            painter = painterResource(scope.iconRes),
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = tint,
        )
    } else {
        Icon(
            imageVector = scope.icon,
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = tint,
        )
    }
}

/** 这个域里是否有任意一个总开关打开（用来区分「没启用」与「启用了但没生效」）。 */
internal fun AppScope.enabledIn(s: AppUiState): Boolean = when (this) {
    AppScope.Ime -> s.gapEnabled || s.cornerEnabled || s.marginEnabled || s.spaceEnabled ||
        s.candidateEnabled || s.floatBarEnabled || s.stylusEnabled

    AppScope.Cursor -> s.cursorEnabled
    // 平板动画修复有整域总开关：总开关 + 至少一个子功能打开才算「已启用」，
    // 这样首页小绿点不会因为某个子开关残留而误导。
    AppScope.Parallel -> s.parallelEnabled && (
        s.embeddingEnabled || s.embeddingRatioEnabled || s.hyperViewScaleEnabled
        )
    AppScope.Caption -> s.captionEnabled || s.captionCloseAsMinus || s.captionForceClose ||
        s.captionHideCurrentState || s.captionAlwaysNewWindow || s.captionHideDots

    AppScope.AppMenu -> s.appMenuEnabled

    AppScope.FileManager -> s.fileMgrEnabled

    AppScope.Desktop -> s.homeUnlockEnabled

    AppScope.SystemDesktop -> s.homeDockRecentEnabled

    AppScope.Screenshot -> s.screenshotShellEnabled &&
        ScreenshotDevices.isSupported(android.os.Build.DEVICE)

}

/** 还跑着旧代码的进程数。 */
internal fun AppScope.staleCount(
    targets: List<io.github.libxposed.service.HookedTarget>,
): Int = targets.count {
    it.state == io.github.libxposed.service.HookedTarget.State.STALE && matchesProcess(it.processName)
}

private fun AppScope.matchesProcess(name: String): Boolean {
    val host = name.substringBefore(':')
    return when (this) {
        AppScope.Ime -> host == "com.xiaomi.type"
        AppScope.Cursor -> host == "system" || host == "system_server" || host == "android"
        AppScope.Parallel, AppScope.Caption -> host == "com.android.systemui"
        AppScope.FileManager -> host == "com.android.fileexplorer"
        AppScope.Desktop -> host == "com.miui.home" || host == "com.miui.personalassistant"
        AppScope.SystemDesktop -> host == "com.miui.home"
        AppScope.Screenshot -> host == "com.miui.screenshot"
        // 右键菜单：注入的是用户自己加的目标应用，这里按「非系统、非输入法」粗判
        AppScope.AppMenu -> host != "com.xiaomi.type" && host != "system" &&
            host != "system_server" && host != "android" && host != "com.android.systemui"
    }
}
