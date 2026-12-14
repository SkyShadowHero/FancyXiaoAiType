package io.github.skyshadowhero.fancypad.ui.pages

import io.github.skyshadowhero.fancypad.ui.*
import io.github.skyshadowhero.fancypad.ui.components.*
import io.github.skyshadowhero.fancypad.ui.ds.*

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.skyshadowhero.fancypad.PrefKeys

/**
 * 「文件管理器」页：小米文件管理器（`com.android.fileexplorer`）的键鼠适配。
 *
 * ## 为什么需要这一域
 *
 * 反编译 + 真机取证（9.3.0.8 / HyperOS 4）：
 *
 * - APK 里 PC 那套（右键 / hover / Ctrl·Shift 多选）只存在于 `mirror` 变体；
 *   平板版走 `CheckableChildRecyclerViewAdapter`，**从不读鼠标按键与修饰键**；
 * - 列表项 `GridItemView` 没有焦点态背景 → 方向键/Tab 移动焦点时屏幕上看不出焦点在哪；
 * - `dispatchKeyEvent` 只认一个 Ctrl+C，Esc / Backspace / Delete / Ctrl+A 全无。
 *
 * ## 为什么全部默认关闭
 *
 * 这一域改变的是**宿主应用的操作习惯**（右键、Ctrl/Shift+左键、若干快捷键）。
 * 用户没打开之前，模块在该进程里只装 hook、不做任何事 —— 触摸与原有键鼠行为完全不变。
 *
 * ## 作用域
 *
 * 必须把 `com.android.fileexplorer` 加进 LSPosed 作用域，然后**强停文件管理器**
 * 让它重新被注入（与右键菜单同一套注入路径）。
 */
@Composable
fun FileManagerPage(
    uiState: AppUiState,
    padding: PaddingValues,
    scaffoldPadding: PaddingValues,
    onOpenMenuConfig: () -> Unit,
) {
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
        item { SmallTitle("文件管理器键鼠") }

        item {
            Card {
                SwitchPreference(
                    checked = uiState.fileMgrEnabled,
                    onCheckedChange = { checked ->
                        uiState.fileMgrEnabled = checked
                        uiState.save { e -> e.putBoolean(PrefKeys.FILEMGR_ENABLED, checked) }
                    },
                    title = "启用键鼠适配",
                    summary = "鼠标/触控板操作，触摸不变",
                )
            }
        }

        item {
            // 总开关关掉时所有子项隐藏：没有作用对象时留着只会让人误以为改了有用。
            AnimatedVisibility(
                visible = uiState.fileMgrEnabled,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Card {
                    SwitchPreference(
                        checked = uiState.fileMgrRightClick,
                        onCheckedChange = { checked ->
                            uiState.fileMgrRightClick = checked
                            uiState.save { e -> e.putBoolean(PrefKeys.FILEMGR_RIGHT_CLICK, checked) }
                        },
                        title = "右键菜单",
                        summary = "右键弹出操作菜单",
                    )
                    VerticalReveal(visible = uiState.fileMgrRightClick) {
                        SwitchPreference(
                            checked = uiState.fileMgrMenuIcons,
                            onCheckedChange = { checked ->
                                uiState.fileMgrMenuIcons = checked
                                uiState.save { e ->
                                    e.putBoolean(PrefKeys.FILEMGR_MENU_ICONS, checked)
                                }
                            },
                            title = "显示菜单图标",
                            summary = "在菜单项前显示图标",
                        )
                    }
                    SwitchPreference(
                        checked = uiState.fileMgrModifierSelect,
                        onCheckedChange = { checked ->
                            uiState.fileMgrModifierSelect = checked
                            uiState.save { e ->
                                e.putBoolean(PrefKeys.FILEMGR_MODIFIER_SELECT, checked)
                            }
                        },
                        title = "Shift/Ctrl + 点击选择",
                        summary = "按住修饰键点击多项",
                    )
                    SwitchPreference(
                        checked = uiState.fileMgrHover,
                        onCheckedChange = { checked ->
                            uiState.fileMgrHover = checked
                            uiState.save { e -> e.putBoolean(PrefKeys.FILEMGR_HOVER, checked) }
                        },
                        title = "鼠标悬浮效果",
                        summary = "遮罩与图标跟随",
                    )
                }
            }
        }

        item {
            AnimatedVisibility(
                visible = uiState.fileMgrEnabled,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Card {
                    val count = runCatching {
                        uiState.fileMgrMenuItems.split(",").count { it.isNotBlank() }
                    }.getOrDefault(0)
                    ArrowPreference(
                        title = "右键菜单内容",
                        summary = "已启用 $count 项（复制/移动/重命名/删除…）",
                        enabled = uiState.fileMgrRightClick,
                        onClick = onOpenMenuConfig,
                    )
                }
            }
        }
    }
}
