package io.github.skyshadowhero.fancypad.ui.pages

import io.github.skyshadowhero.fancypad.ui.*
import io.github.skyshadowhero.fancypad.ui.components.*
import io.github.skyshadowhero.fancypad.ui.ds.*
import io.github.skyshadowhero.fancypad.ui.icon.AppIcons

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.skyshadowhero.fancypad.PrefKeys
import io.github.skyshadowhero.fancypad.hooks.CaptionButtons
import kotlin.math.roundToInt

/**
 * 「右键菜单内容」三级页：决定右键菜单里出现哪些操作、以及它们的顺序。
 *
 * 与「小窗控制器 · 按钮」页同一套结构：上面一块开关（决定启用哪些项），
 * 下面一块竖向顺序条（长按拖动调顺序）。菜单项对应宿主多选模式底部操作栏上的按钮
 * （发送 / 移动 / 删除 / 更多），点了就是点那个按钮 —— 执行逻辑、确认框、回收站分支全由宿主负责。
 *
 * 存储分两个字段：`FILEMGR_MENU_ITEMS` 存启用的 key（集合语义），
 * `FILEMGR_MENU_ORDER` 存完整顺序（含未启用项）。顺序条只显示启用的项，
 * 但拖动落库写的是完整顺序，未启用项的位次不会被打乱。
 */
@Composable
fun FileManagerMenuPage(
    uiState: AppUiState,
    padding: PaddingValues,
    scaffoldPadding: PaddingValues,
) {
    val allActions = listOf(
        MenuEntry("copy", "复制", "复制所选"),
        MenuEntry("send", "发送", "发送所选"),
        MenuEntry("move", "移动", "移动所选"),
        MenuEntry("delete", "删除", "删除所选"),
        MenuEntry("rename", "重命名", "重命名所选"),
        MenuEntry("detail", "详情", "查看文件详情"),
        MenuEntry("more", "更多", "展开宿主二级菜单"),
    )
    val allKeys = allActions.map { it.key }
    val labelOf = allActions.associate { it.key to it.label }

    // 启用的 key（集合语义；顺序由 FILEMGR_MENU_ORDER 决定）
    val enabled = CaptionButtons.parseKeys(uiState.fileMgrMenuItems).toSet()

    fun saveItems(keys: List<String>) {
        val value = keys.joinToString(",")
        uiState.fileMgrMenuItems = value
        uiState.save { e -> e.putString(PrefKeys.FILEMGR_MENU_ITEMS, value) }
    }

    // 完整顺序（含未启用项），补齐老版本偏好里缺的 key
    val fullOrder = CaptionButtons.normalizeOrder(uiState.fileMgrMenuOrder, allKeys)
    // 顺序条只显示启用的项
    val visibleOrder = fullOrder.filter { it in enabled }

    fun saveOrder(list: List<String>) {
        val value = list.joinToString(",")
        uiState.fileMgrMenuOrder = value
        uiState.save { e -> e.putString(PrefKeys.FILEMGR_MENU_ORDER, value) }
    }

    /**
     * 拖动只作用于**看得见的那几个**，但落库写的是完整顺序：
     * 把可见下标映射回完整顺序里的下标再挪，未启用项的相对次序不会被拖动搅乱。
     */
    fun moveVisible(fromVisible: Int, toVisible: Int) {
        if (fromVisible == toVisible) return
        if (fromVisible !in visibleOrder.indices || toVisible !in visibleOrder.indices) return
        val from = fullOrder.indexOf(visibleOrder[fromVisible])
        val to = fullOrder.indexOf(visibleOrder[toVisible])
        if (from < 0 || to < 0) return
        val next = fullOrder.toMutableList()
        next.add(to, next.removeAt(from))
        saveOrder(next)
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
        item { SmallTitle("右键菜单内容") }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SmallTitle("菜单开关")
                Card {
                    for (entry in allActions) {
                        SwitchPreference(
                            checked = entry.key in enabled,
                            onCheckedChange = { on ->
                                val next = enabled.toMutableSet().apply {
                                    if (on) add(entry.key) else remove(entry.key)
                                }
                                // 落库按完整顺序里该 key 的位次，保持稳定
                                saveItems(fullOrder.filter { it in next })
                            },
                            title = entry.label,
                            summary = entry.summary,
                        )
                    }
                }
                SmallTitle("菜单顺序 · 长按拖动")
                Card {
                    if (visibleOrder.isEmpty()) {
                        Text(
                            text = "没有启用的菜单项",
                            modifier = Modifier.padding(16.dp),
                            style = DsTheme.textStyles.footnote1,
                            color = DsTheme.colorScheme.onBackgroundVariant,
                        )
                    } else {
                        VerticalOrderStrip(
                            order = visibleOrder,
                            labelOf = { key -> labelOf[key] ?: key },
                            onMove = { from, to -> moveVisible(from, to) },
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(
                            text = "恢复默认顺序",
                            onClick = {
                                saveOrder(CaptionButtons.parseKeys(PrefKeys.FILEMGR_MENU_ORDER_DEFAULT))
                            },
                        )
                    }
                }
            }
        }
    }
}

private data class MenuEntry(val key: String, val label: String, val summary: String)

/** 竖向排序条：每格高度、格间距。 */
private val STRIP_ITEM_HEIGHT = 48.dp
private val STRIP_ITEM_GAP = 6.dp

/**
 * 竖向顺序条：长按某个条目上下拖就能换位（右键菜单是竖着弹的，这里竖排才所见即所得）。
 *
 * 实现照搬 [CaptionPage] 里横排 `ButtonOrderStrip` 的拖动逻辑，只是把轴换成 y、容器换成 Column：
 * 每格用 `key(itemKey)` 包住，下标按 key 现查（手势 lambda 不随重组重建）。
 */
@Composable
private fun VerticalOrderStrip(
    order: List<String>,
    labelOf: (String) -> String,
    onMove: (from: Int, to: Int) -> Unit,
) {
    val slotPx = with(LocalDensity.current) { (STRIP_ITEM_HEIGHT + STRIP_ITEM_GAP).toPx() }
    var draggingKey by remember { mutableStateOf<String?>(null) }
    var draggingIndex by remember { mutableIntStateOf(-1) }
    var draggingOffset by remember { mutableFloatStateOf(0f) }
    val latestOrder = rememberUpdatedState(order)
    val latestMove = rememberUpdatedState(onMove)
    val rowShape = RoundedCornerShape(12.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(STRIP_ITEM_GAP),
    ) {
        order.forEach { itemKey ->
            val dragging = itemKey == draggingKey
            key(itemKey) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(STRIP_ITEM_HEIGHT)
                        .zIndex(if (dragging) 1f else 0f)
                        .offset {
                            IntOffset(0, if (dragging) draggingOffset.roundToInt() else 0)
                        }
                        .background(
                            color = if (dragging) DsTheme.colorScheme.surfaceContainerHigh
                            else Color.Transparent,
                            shape = rowShape,
                        )
                        .pointerInput(itemKey) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    draggingKey = itemKey
                                    draggingIndex = latestOrder.value.indexOf(itemKey)
                                    draggingOffset = 0f
                                },
                                onDrag = { change, amount ->
                                    change.consume()
                                    draggingOffset += amount.y
                                    val steps = (draggingOffset / slotPx).roundToInt()
                                    if (steps != 0) {
                                        val last = latestOrder.value.lastIndex
                                        val target = (draggingIndex + steps).coerceIn(0, last)
                                        if (target != draggingIndex) {
                                            latestMove.value(draggingIndex, target)
                                            // 扣掉这一格的距离，被拖的条目才继续贴着手指
                                            draggingOffset -= (target - draggingIndex) * slotPx
                                            draggingIndex = target
                                        }
                                    }
                                    // 到两端后别让条目飞出条外
                                    draggingOffset = draggingOffset.coerceIn(-slotPx, slotPx)
                                },
                                onDragEnd = {
                                    draggingKey = null
                                    draggingIndex = -1
                                    draggingOffset = 0f
                                },
                                onDragCancel = {
                                    draggingKey = null
                                    draggingIndex = -1
                                    draggingOffset = 0f
                                },
                            )
                        }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = AppIcons.DrawerListHandle,
                        contentDescription = null,
                        tint = DsTheme.colorScheme.onBackgroundVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = labelOf(itemKey),
                        style = DsTheme.textStyles.body1,
                        color = DsTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
