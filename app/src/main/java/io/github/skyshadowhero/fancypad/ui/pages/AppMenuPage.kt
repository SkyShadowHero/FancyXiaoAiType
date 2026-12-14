package io.github.skyshadowhero.fancypad.ui.pages

import io.github.skyshadowhero.fancypad.ui.*
import io.github.skyshadowhero.fancypad.ui.components.*
import io.github.skyshadowhero.fancypad.ui.navigation.*
import io.github.skyshadowhero.fancypad.ui.utils.*

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.skyshadowhero.fancypad.PrefKeys
import io.github.skyshadowhero.fancypad.RemoteConfig
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.skyshadowhero.fancypad.PackageListCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.skyshadowhero.fancypad.ui.ds.*

/**
 * 「右键菜单」页：鼠标右键在文字上弹出的那个菜单。
 *
 * **它由应用自己画**，跟 SystemUI 画的长按/选中菜单不是一条路：真机实测（合成鼠标右键 + 截图取证）
 * 那个菜单就是一个挂在当前 Activity 上的 `PopupWindow`：
 *
 * ```
 * Window{u0 PopupWindow:...}: mOwnerUid=<应用 UID> ty=APPLICATION_PANEL
 *     mParentWindow=Window{u0 mark.via/mark.via.Shell}
 * ```
 *
 * 所以这一域**必须把目标应用逐个加进 LSPosed 作用域**（本机先只挂 `mark.via`），
 * 加完要**强停该应用**让它重新被注入。
 *
 * 原样式是框架/WebView 自带的小圆角 + MD 配色 + 只有窗口自带的淡入。打开开关后换成
 * Miuix **柔光玻璃菜单**（直接复用 `GlassDropdownPopup` + `GlassPopupItem`）：
 * 24dp 圆角（展开时 4dp → 24dp）、60dp 玻璃材质、0.8dp 泛光描边 + Regular 阴影；
 * 入场 50ms 淡入、离场 200ms 淡出，离场带 30dp 动画模糊。`backdrop = null` 表示
 * **不采样背景**（没有背景模糊），但描边、阴影与动画模糊都保留。
 *
 * 只处理「内容里含一个 ≥2 行 ListView」的弹窗 —— 也就是菜单；普通 Tooltip / 气泡不受影响。
 */
@Composable
fun AppMenuPage(
    uiState: AppUiState,
    padding: PaddingValues,
    scaffoldPadding: PaddingValues,
) {
    val context = LocalContext.current
    var showPicker by remember { mutableStateOf(false) }
    var apps by remember { mutableStateOf<List<InstalledApp>>(emptyList()) }
    LaunchedEffect(showPicker) {
        if (!showPicker || apps.isNotEmpty()) return@LaunchedEffect
        // 只列**作用域内**的应用：作用域决定模块能不能注入，不在作用域里的应用勾了也没用。
        // 作用域从 LSPosed 服务直接读（XposedService.getScope），不另存一份清单。
        val scopedPkgs = runCatching { RemoteConfig.service()?.scope }.getOrNull()
        apps = withContext(Dispatchers.IO) { AppCatalog.load(context) }
            .filter { app ->
                scopedPkgs.isNullOrEmpty() || scopedPkgs.contains(app.packageName)
            }
    }

    LazyColumn(
        modifier = Modifier.padding(padding),
        contentPadding = PaddingValues(
            start = 12.dp,
            end = 12.dp,
            top = scaffoldPadding.calculateTopPadding() + 8.dp,
            bottom = scaffoldPadding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { SmallTitle("右键菜单") }
        item {
            Card {
                SwitchPreference(
                    checked = uiState.appMenuEnabled,
                    onCheckedChange = { checked ->
                        uiState.appMenuEnabled = checked
                        uiState.save { e -> e.putBoolean(PrefKeys.APPMENU_ENABLED, checked) }
                    },
                    title = "柔光玻璃菜单",
                    summary = "把目标应用的弹出菜单换成柔光玻璃样式；需加入作用域并强停应用",
                )
                VerticalReveal(visible = uiState.appMenuEnabled) {
                    SwitchPreference(
                        checked = uiState.appMenuIcons,
                        onCheckedChange = { checked ->
                            uiState.appMenuIcons = checked
                            uiState.save { e -> e.putBoolean(PrefKeys.APPMENU_ICONS, checked) }
                        },
                        title = "显示菜单图标",
                        summary = "菜单项自带图标时一并显示",
                    )
                    ArrowPreference(
                        title = "生效的应用",
                        summary = runCatching {
                            val n = PackageListCodec.decode(uiState.appMenuApps).size
                            if (n == 0) "未选择（不生效）" else "已选择 $n 个"
                        }.getOrDefault("未选择（不生效）"),
                        onClick = { showPicker = true },
                    )
                }
            }
        }
    }

    val selectedApps = runCatching { PackageListCodec.decode(uiState.appMenuApps) }
        .getOrDefault(emptySet())
    ScopeAppPickerDialog(
        show = showPicker,
        apps = apps,
        selected = selectedApps,
        summary = "只列作用域内的应用；已选择 ${selectedApps.size} 个（不选 = 不生效）",
        onToggle = { pkg ->
            val next = runCatching { PackageListCodec.decode(uiState.appMenuApps) }.getOrDefault(emptySet())
                .toMutableSet()
                .apply { if (!add(pkg)) remove(pkg) }
            uiState.appMenuApps = PackageListCodec.encode(next)
            uiState.save { e -> e.putString(PrefKeys.APPMENU_APPS, uiState.appMenuApps) }
        },
        onDismissRequest = { showPicker = false },
    )
}
