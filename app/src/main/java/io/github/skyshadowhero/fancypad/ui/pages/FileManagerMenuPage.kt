package io.github.skyshadowhero.fancypad.ui.pages

import io.github.skyshadowhero.fancypad.ui.*
import io.github.skyshadowhero.fancypad.ui.components.*
import io.github.skyshadowhero.fancypad.ui.ds.*

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.skyshadowhero.fancypad.PrefKeys

/**
 * 「右键菜单内容」三级页：决定右键菜单里出现哪些操作。
 *
 * 菜单项对应宿主多选模式底部操作栏上的按钮（发送 / 移动 / 删除 / 更多），
 * 点了就是点那个按钮 —— 执行逻辑、确认框、回收站分支全由宿主负责。
 * 模块自己只多一个「打开」（多选模式下点击项只会切换勾选，打不开文件）。
 */
@Composable
fun FileManagerMenuPage(
    uiState: AppUiState,
    padding: PaddingValues,
    scaffoldPadding: PaddingValues,
) {
    val actions = listOf(
        MenuEntry("open", "打开", "退出多选并打开这一项"),
        MenuEntry("copy", "复制", "宿主的复制（在「更多」里，自动展开后再点）"),
        MenuEntry("send", "发送", "宿主的发送"),
        MenuEntry("move", "移动", "宿主的移动"),
        MenuEntry("delete", "删除", "宿主的删除（回收站 / 确认框由宿主处理）"),
        MenuEntry("rename", "重命名", "宿主的重命名（在「更多」里）"),
        MenuEntry("detail", "详情", "宿主的详情（在「更多」里）"),
        MenuEntry("more", "更多", "展开宿主自己的二级菜单"),
    )
    val selected = uiState.fileMgrMenuItems
        .split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()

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
        item { SmallTitle("右键菜单内容") }
        item {
            Card {
                for (entry in actions) {
                    SwitchPreference(
                        checked = entry.key in selected,
                        onCheckedChange = { on ->
                            val next = selected.toMutableSet().apply {
                                if (on) add(entry.key) else remove(entry.key)
                            }
                            val encoded = actions.map { it.key }.filter { it in next }.joinToString(",")
                            uiState.fileMgrMenuItems = encoded
                            uiState.save { e ->
                                e.putString(PrefKeys.FILEMGR_MENU_ITEMS, encoded)
                            }
                        },
                        title = entry.label,
                        summary = entry.summary,
                    )
                }
            }
        }
    }
}

private data class MenuEntry(val key: String, val label: String, val summary: String)
