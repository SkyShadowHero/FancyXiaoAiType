package io.github.skyshadowhero.fancypad.ui.pages

import io.github.skyshadowhero.fancypad.ui.*
import io.github.skyshadowhero.fancypad.ui.components.*
import io.github.skyshadowhero.fancypad.ui.navigation.*

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.skyshadowhero.fancypad.PrefKeys
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.glass.GlassTabRow
import top.yukonga.miuix.kmp.nav.core.NavKey


/**
 * 一个功能域 = **一个路由**，域内的兄弟页用 `HorizontalPager` 承载。
 *
 * 这是 miuix example 的做法（它的一级标签就是 `Route.Main` + pager）。之前每个兄弟页是
 * 独立路由、切换时替换栈顶，导致：
 * - 整页重建 → `TabRowWithContour` 的 remember 状态丢失 → 指示器永远 snap、没有动画；
 * - 新旧两个 entry 同时参与转场 → tab 行闪现一下。
 *
 * 现在切 tab 只是翻页：路由不变、组合不重建，动画与手势都连续。
 */
@Composable
fun DomainHost(
    scope: AppScope,
    pagerState: PagerState,
    uiState: AppUiState,
    padding: PaddingValues,
    scaffoldPadding: PaddingValues,
    gapMaxLand: Float,
    gapMaxPort: Float,
    onPush: (NavKey) -> Unit,
) {
    val pages = scope.pages
    // 单页功能域不需要 Pager。即使只有一页，HorizontalPager 仍会参与横向手势竞争，
    // 导致外层 NavDisplay 收不到从左向右的滑动返回。
    if (pages.size == 1) {
        Box(modifier = Modifier.fillMaxSize()) {
            DomainPage(
                page = pages.first(),
                uiState = uiState,
                padding = padding,
                scaffoldPadding = scaffoldPadding,
                gapMaxLand = gapMaxLand,
                gapMaxPort = gapMaxPort,
                onPush = onPush,
            )
        }
        return
    }

    HorizontalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize(),
    ) { index ->
        // 每页必须撑满 pager 高度，否则内容少的页会被交叉轴居中。
        Box(modifier = Modifier.fillMaxSize()) {
            DomainPage(
                page = pages[index],
                uiState = uiState,
                padding = padding,
                scaffoldPadding = scaffoldPadding,
                gapMaxLand = gapMaxLand,
                gapMaxPort = gapMaxPort,
                onPush = onPush,
            )
        }
    }
}

/**
 * 域内兄弟页切换条 —— 放在顶栏的 `header` 槽里。
 *
 * `PageScaffold` 会把它画在 progressive blur **之上**（模糊层在顶栏内部先画，header 后画），
 * 所以文字始终是清晰的，模糊只作用于它背后的滚动内容。
 * 单页域不渲染（一个胶囊没意义）。
 */
@Composable
fun DomainTabs(
    scope: AppScope,
    pagerState: PagerState,
) {
    val pages = scope.pages
    if (pages.size <= 1) return
    val tabScope = rememberCoroutineScope()
    GlassTabRow(
        tabs = pages.map { it.title() },
        selectedIndex = pagerState.targetPage,
        onSelect = { index ->
            if (index in pages.indices) tabScope.launch { pagerState.animateScrollToPage(index) }
        },
        backdrop = LocalPageBackdrop.current,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

/** 兄弟页内容分发（原来在 NavDisplay 的 entry 里，现在由 pager 承载）。 */
@Composable
private fun DomainPage(
    page: NavKey,
    uiState: AppUiState,
    padding: PaddingValues,
    scaffoldPadding: PaddingValues,
    gapMaxLand: Float,
    gapMaxPort: Float,
    onPush: (NavKey) -> Unit,
) {
    when (page) {
        RouteImeVirtual -> VirtualKeyboardPage(
            uiState = uiState,
            gapMaxLand = gapMaxLand,
            gapMaxPort = gapMaxPort,
            padding = padding,
            scaffoldPadding = scaffoldPadding,
        )

        RouteImeFloating -> FloatingKeyboardPage(
            uiState = uiState,
            padding = padding,
            scaffoldPadding = scaffoldPadding,
        )

        RouteImeStylus -> StylusPage(
            uiState = uiState,
            padding = padding,
            scaffoldPadding = scaffoldPadding,
        )

        RouteCursorPreset -> CursorPresetPage(
            cursorEnabled = uiState.cursorEnabled,
            onCursorEnabledChange = { checked ->
                uiState.cursorEnabled = checked
                uiState.save { e -> e.putBoolean(PrefKeys.CURSOR_ENABLED, checked) }
            },
            onOpenColors = { onPush(RouteCursorColors) },
            padding = padding,
            scaffoldPadding = scaffoldPadding,
        )

        RouteCursorSize -> CursorSizePage(
            cursorEnabled = uiState.cursorEnabled,
            padding = padding,
            scaffoldPadding = scaffoldPadding,
        )
        RouteCursorImport -> CursorImportPage(
            cursorEnabled = uiState.cursorEnabled,
            padding = padding,
            scaffoldPadding = scaffoldPadding,
        )
        RouteCursorColors -> CursorColorsPage(padding = padding, scaffoldPadding = scaffoldPadding)

        RouteParallel -> ParallelPage(
            uiState = uiState,
            padding = padding,
            scaffoldPadding = scaffoldPadding,
        )

        RouteDesktopUnlock -> DesktopPage(
            uiState = uiState,
            padding = padding,
            scaffoldPadding = scaffoldPadding,
        )

        RouteDockRecent -> DockRecentPage(
            uiState = uiState,
            padding = padding,
            scaffoldPadding = scaffoldPadding,
        )

        RouteCaptionFeatures -> CaptionFeaturesPage(
            uiState = uiState,
            padding = padding,
            scaffoldPadding = scaffoldPadding,
            onOpenNewWindowApps = { onPush(RouteCaptionNewWindowApps) },
        )

        RouteCaptionButtons -> CaptionButtonsPage(
            uiState = uiState,
            padding = padding,
            scaffoldPadding = scaffoldPadding,
        )

        RouteAppMenu -> AppMenuPage(
            uiState = uiState,
            padding = padding,
            scaffoldPadding = scaffoldPadding,
        )

        RouteFileManager -> FileManagerPage(
            uiState = uiState,
            padding = padding,
            scaffoldPadding = scaffoldPadding,
            onOpenMenuConfig = { onPush(RouteFileManagerMenu) },
        )

        RouteFileManagerMenu -> FileManagerMenuPage(
            uiState = uiState,
            padding = padding,
            scaffoldPadding = scaffoldPadding,
        )

        RouteScreenshotShell -> ScreenshotShellPage(
            uiState = uiState,
            padding = padding,
            scaffoldPadding = scaffoldPadding,
        )
    }
}
