package io.github.skyshadowhero.fancypad.ui.pages

import io.github.skyshadowhero.fancypad.ui.*
import io.github.skyshadowhero.fancypad.ui.components.*
import io.github.skyshadowhero.fancypad.ui.ds.*

import androidx.compose.animation.AnimatedVisibility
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
                    summary = "悬停/按下遮罩（颜色与侧栏同步）、右键操作菜单、Ctrl/Shift 多选一起生效；" +
                        "触摸路径不变。需把文件管理器加进作用域并强停一次",
                )
            }
        }

        item {
            Card {
                val count = runCatching {
                    uiState.fileMgrMenuItems.split(",").count { it.isNotBlank() }
                }.getOrDefault(0)
                ArrowPreference(
                    title = "右键菜单内容",
                    summary = "已启用 $count 项（打开/复制/剪切/重命名/删除…）",
                    onClick = onOpenMenuConfig,
                )
            }
        }
    }
}
