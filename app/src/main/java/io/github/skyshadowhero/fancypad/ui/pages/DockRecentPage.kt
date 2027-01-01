package io.github.skyshadowhero.fancypad.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.skyshadowhero.fancypad.PrefKeys
import io.github.skyshadowhero.fancypad.ui.AppUiState
import io.github.skyshadowhero.fancypad.ui.components.LocalPageBackdrop
import io.github.skyshadowhero.fancypad.ui.ds.Card
import io.github.skyshadowhero.fancypad.ui.ds.GlassDropdownPreference
import io.github.skyshadowhero.fancypad.ui.ds.SmallTitle
import io.github.skyshadowhero.fancypad.ui.ds.SwitchPreference
import io.github.skyshadowhero.fancypad.ui.ds.VerticalReveal

/**
 * 「系统桌面」设置页：调整 Dock 分隔线右侧显示的最近任务数量（0..10）。
 *
 * 交互样式参考 KeiHome（https://github.com/hosizoraru/KeiHome，Apache-2.0）：
 * 下拉选择数量，默认官方 3 个；桌面 native 定位 libapp.so 里的
 * HotSeatsConstants2.recommendMaxCount，让平板桌面 Dock 按这里设置的数量显示最近应用；
 * 关闭后隐藏分隔线。修改后需要重启系统桌面生效。
 */
@Composable
fun DockRecentPage(
    uiState: AppUiState,
    padding: PaddingValues,
    scaffoldPadding: PaddingValues,
) {
    val context = LocalContext.current
    val count = uiState.homeDockRecentCount.coerceIn(
        PrefKeys.HOME_DOCK_RECENT_MIN,
        PrefKeys.HOME_DOCK_RECENT_MAX,
    )
    val labels = (PrefKeys.HOME_DOCK_RECENT_MIN..PrefKeys.HOME_DOCK_RECENT_MAX).map { value ->
        when (value) {
            0 -> "关闭"
            1 -> "1 个"
            PrefKeys.HOME_DOCK_RECENT_DEFAULT -> "默认 · ${value} 个"
            else -> "$value 个"
        }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(
            start = 12.dp,
            end = 12.dp,
            top = scaffoldPadding.calculateTopPadding() + 8.dp,
            bottom = scaffoldPadding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { SmallTitle("系统桌面 Dock") }
        item {
            Card {
                SwitchPreference(
                    checked = uiState.homeDockRecentEnabled,
                    onCheckedChange = { checked ->
                        uiState.homeDockRecentEnabled = checked
                        uiState.save { editor ->
                            editor.putBoolean(PrefKeys.HOME_DOCK_RECENT_ENABLED, checked)
                        }
                        writeHomeFlags(context, uiState)
                    },
                    title = "解锁 Dock 最近任务数量",
                    summary = "允许调整系统桌面 Dock 分隔线右侧显示的最近任务数量（重启桌面后生效）",
                )
                VerticalReveal(visible = uiState.homeDockRecentEnabled) {
                    GlassDropdownPreference(
                        title = "最近使用应用",
                        summary = "分隔线右侧最多显示的最近应用数，关闭后隐藏分隔线。",
                        items = labels,
                        selectedIndex = count - PrefKeys.HOME_DOCK_RECENT_MIN,
                        backdrop = LocalPageBackdrop.current,
                        enabled = uiState.loaded && uiState.homeDockRecentEnabled,
                        onSelectedIndexChange = { index ->
                            val selected = (index + PrefKeys.HOME_DOCK_RECENT_MIN).coerceIn(
                                PrefKeys.HOME_DOCK_RECENT_MIN,
                                PrefKeys.HOME_DOCK_RECENT_MAX,
                            )
                            uiState.homeDockRecentCount = selected
                            uiState.save { editor ->
                                editor.putInt(PrefKeys.HOME_DOCK_RECENT_COUNT, selected)
                            }
                            writeHomeFlags(context, uiState)
                        },
                    )
                }
            }
        }
        item {
            Card {
                SwitchPreference(
                    checked = uiState.homeDockWindowsStyleEnabled,
                    onCheckedChange = { checked ->
                        uiState.homeDockWindowsStyleEnabled = checked
                        uiState.save { editor ->
                            editor.putBoolean(PrefKeys.HOME_DOCK_WINDOWS_STYLE_ENABLED, checked)
                        }
                        writeHomeFlags(context, uiState)
                    },
                    title = "Windows 风格底栏",
                    summary = "仅工作台模式：底栏全宽、直角并紧贴屏幕底部（重启桌面后生效）",
                )
            }
        }
    }
}
