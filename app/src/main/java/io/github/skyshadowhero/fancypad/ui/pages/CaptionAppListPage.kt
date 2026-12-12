package io.github.skyshadowhero.fancypad.ui.pages

import io.github.skyshadowhero.fancypad.ui.*
import io.github.skyshadowhero.fancypad.ui.components.*
import io.github.skyshadowhero.fancypad.ui.ds.*
import io.github.skyshadowhero.fancypad.ui.utils.*

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.skyshadowhero.fancypad.PackageListCodec
import io.github.skyshadowhero.fancypad.PrefKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.rememberPullToRefreshState

/**
 * 「小窗控制器 · 新窗口应用」页：列出设备上**全部**可启动应用，带搜索框，多选包名。
 *
 * 与 LSPosed 作用域无关：作用域只决定模块能不能注入，这里只决定「始终显示新窗口」
 * 这个开关对哪些应用生效。名单为空的语义由白/黑名单模式决定（见 CaptionAppFilter）。
 *
 * 交互：名单模式用下拉选项；搜索框直接放、不套卡片；已勾选的应用置顶；
 * 下拉刷新只作用于应用列表（刷新空间在搜索框下面、列表上面，绕过 AppCatalog 60s 缓存）。
 */
@Composable
fun CaptionAppListPage(
    uiState: AppUiState,
    padding: PaddingValues,
    scaffoldPadding: PaddingValues,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var catalog by remember { mutableStateOf<List<InstalledApp>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var isRefreshing by remember { mutableStateOf(false) }
    val pullToRefreshState = rememberPullToRefreshState()

    // 强制重扫（绕过 AppCatalog 的 60s 缓存）；onRefresh 里同步置 true 是 miuix 契约。
    fun reload() {
        isRefreshing = true
        scope.launch {
            catalog = withContext(Dispatchers.IO) { AppCatalog.reload(context) }
            isRefreshing = false
        }
    }

    // 进入页面后再刷新获取应用列表：先渲染页面骨架，再异步重扫，避免进场卡顿。
    LaunchedEffect(Unit) {
        reload()
    }

    val selected = remember(uiState.captionNewWindowApps) {
        runCatching { PackageListCodec.decode(uiState.captionNewWindowApps) }
            .getOrDefault(emptySet())
    }
    val isWhitelist = uiState.captionNewWindowWhitelist

    // 搜索过滤 + 已选置顶（同组内保持字母序）。
    val filtered = remember(catalog, query, selected) {
        val q = query.trim()
        val matched = catalog.filter { app ->
            q.isEmpty() ||
                app.label.contains(q, ignoreCase = true) ||
                app.packageName.contains(q, ignoreCase = true)
        }
        matched.sortedWith(
            compareByDescending<InstalledApp> { it.packageName in selected }
                .thenBy { it.label },
        )
    }

    fun toggle(pkg: String) {
        val next = selected.toMutableSet().apply { if (!add(pkg)) remove(pkg) }
        uiState.captionNewWindowApps = PackageListCodec.encode(next)
        uiState.save { e ->
            e.putString(PrefKeys.CAPTION_NEW_WINDOW_APPS, uiState.captionNewWindowApps)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .padding(
                start = 12.dp,
                end = 12.dp,
                top = scaffoldPadding.calculateTopPadding() + 20.dp,
                bottom = scaffoldPadding.calculateBottomPadding() + 24.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 名单模式：固定在顶部，不参与下拉刷新。
        Card {
            GlassDropdownPreference(
                title = "名单模式",
                items = listOf("白名单", "黑名单"),
                selectedIndex = if (isWhitelist) 0 else 1,
                backdrop = LocalPageBackdrop.current,
                onSelectedIndexChange = { index ->
                    val checked = index == 0
                    uiState.captionNewWindowWhitelist = checked
                    uiState.save { e ->
                        e.putBoolean(PrefKeys.CAPTION_NEW_WINDOW_WHITELIST, checked)
                    }
                },
            )
        }

        // 搜索框直接放，不套卡片，也不参与下拉刷新。
        TextField(
            value = query,
            onValueChange = { query = it },
            label = "搜索应用名称或包名",
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                keyboardType = KeyboardType.Text,
            ),
        )

        SmallTitle(
            text = buildString {
                append(if (isWhitelist) "白名单" else "黑名单")
                append(" · 已选 ${selected.size} / ${catalog.size} 个应用（下拉可刷新）")
            },
        )

        // 下拉刷新空间：搜索框下面、应用列表上面；只包列表，头部保持固定。
        PullToRefresh(
            isRefreshing = isRefreshing,
            onRefresh = { reload() },
            pullToRefreshState = pullToRefreshState,
            refreshTexts = listOf("下拉刷新应用", "松开刷新", "正在刷新…", "刷新完成"),
            modifier = Modifier.fillMaxSize(),
        ) {
            // 单张普通 Card 作大 surface；LazyColumn 用 items() 懒加载，只组合可见行，
            // 避免一次性把上百个 SwitchPreference 全塞进同一个 item 导致进场卡顿。
            Card(modifier = Modifier.fillMaxSize()) {
                if (filtered.isEmpty()) {
                    SmallTitle(text = "没有匹配的应用")
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(filtered, key = { it.packageName }) { app ->
                            SwitchPreference(
                                checked = app.packageName in selected,
                                onCheckedChange = { toggle(app.packageName) },
                                title = app.label,
                                summary = app.packageName,
                            )
                        }
                    }
                }
            }
        }
    }
}
