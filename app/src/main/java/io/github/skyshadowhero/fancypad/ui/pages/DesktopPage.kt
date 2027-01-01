package io.github.skyshadowhero.fancypad.ui.pages

import io.github.skyshadowhero.fancypad.HomeUnlockConfig
import io.github.skyshadowhero.fancypad.PrefKeys
import io.github.skyshadowhero.fancypad.RemoteConfig
import io.github.skyshadowhero.fancypad.ui.*
import io.github.skyshadowhero.fancypad.ui.components.*
import io.github.skyshadowhero.fancypad.ui.ds.*

import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 「负一屏解锁」页：解锁平板负一屏。
 *
 * 负一屏的拦截逻辑在桌面的 Dart AOT 里（`AssistantSwipeController.canInterceptTouch`
 * 对平板直接返回 false），所以这里没有能实时生效的 Java hook：
 * 开关只写两处 —— RemotePreferences（模块自己的记忆）+ 桌面进程能读到的文件，
 * 真正的补丁由 native 库在现场进程启动时打上，**重启桌面后才生效**。
 *
 * 另有「平板端负一屏优化」：按平板格适配负一屏手机端小部件规格（2x1/2x2 占 1 格、
 * 4x2 占 2x1）并启用负一屏缩放；桌面手机版 4x1/2x1 小部件的占格、比例和
 * 大圆角归「解锁手机版小部件」，1x1 快捷卡片的图标缩放与圆角归
 * 「解锁快捷功能小组件」。「小部件」分区的开关独立于「解锁平板负一屏」总开关。
 */
@Composable
fun DesktopPage(
    uiState: AppUiState,
    padding: PaddingValues,
    scaffoldPadding: PaddingValues,
) {
    val context = LocalContext.current
    var requestingScope by remember { mutableStateOf(false) }
    var scopeSummary by remember { mutableStateOf("将系统桌面与智能助理加入 LSPosed 作用域") }
    // 「解锁手机版小部件」打开时的付费提示弹窗。
    var showPhoneWidgetsNotice by remember { mutableStateOf(false) }
    // 「解锁平板负一屏」打开时的手机版智能助理提示弹窗。
    var showUnlockNotice by remember { mutableStateOf(false) }

    // 进页面时按已保存的设置补写一次：文件可能因为清理/换版本丢了，
    // 只要开关还是「开」，桌面重启后就该继续生效。
    LaunchedEffect(
        uiState.loaded,
        uiState.homeUnlockEnabled,
        uiState.homeEntryEnabled,
        uiState.homeOptimizeEnabled,
        uiState.homePhoneWidgetsEnabled,
        uiState.homeShortcutEntryEnabled,
        uiState.homeDockRecentCount,
    ) {
        if (uiState.loaded) {
            writeHomeFlags(context, uiState)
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
        item { SmallTitle("负一屏") }
        item {
            Card {
                SwitchPreference(
                    checked = uiState.homeUnlockEnabled,
                    onCheckedChange = { checked ->
                        uiState.homeUnlockEnabled = checked
                        uiState.save { editor ->
                            editor.putBoolean(PrefKeys.HOME_UNLOCK_ENABLED, checked)
                        }
                        writeHomeFlags(context, uiState)
                        if (checked) showUnlockNotice = true
                    },
                    title = "解锁平板负一屏",
                    summary = "允许桌面从左向右滑出智能助理（改动在桌面进程内存里）",
                )
                VerticalReveal(visible = uiState.homeUnlockEnabled) {
                    SwitchPreference(
                        checked = uiState.homeEntryEnabled,
                    onCheckedChange = { checked ->
                        uiState.homeEntryEnabled = checked
                        uiState.save { editor ->
                            editor.putBoolean(PrefKeys.HOME_ENTRY_ENABLED, checked)
                        }
                        writeHomeFlags(context, uiState)
                    },
                    title = "解锁负一屏入口",
                    summary = "放开桌面设置里的「智能助理设置」入口，否则无法配置负一屏",
                )
                SwitchPreference(
                    checked = uiState.homeOptimizeEnabled,
                    onCheckedChange = { checked ->
                        uiState.homeOptimizeEnabled = checked
                        uiState.save { editor ->
                            editor.putBoolean(PrefKeys.HOME_OPTIMIZE_ENABLED, checked)
                        }
                        writeHomeFlags(context, uiState)
                    },
                    title = "平板端负一屏优化",
                    summary = "负一屏按平板格适配手机端小部件规格（2x1/2x2 占 1 格、4x2 占 2x1），并启用负一屏缩放",
                )
                    VerticalReveal(visible = uiState.homeOptimizeEnabled) {
                        DpSlider(
                            title = "负一屏缩放",
                            summary = "仅影响负一屏；默认 100%，可调小或放大（50%–200%）",
                            value = uiState.widgetZoomPercent,
                            range = PrefKeys.HOME_WIDGET_ZOOM_MIN..PrefKeys.HOME_WIDGET_ZOOM_MAX,
                            keyPoint = PrefKeys.HOME_WIDGET_ZOOM_DEFAULT,
                            unit = "%",
                            stepDp = 5f,
                            enabled = uiState.loaded,
                            onValueChange = { v -> uiState.widgetZoomPercent = v },
                            onCommit = {
                                uiState.save { e ->
                                    e.putFloat(
                                        PrefKeys.HOME_WIDGET_ZOOM_PERCENT,
                                        uiState.widgetZoomPercent,
                                    )
                                }
                            },
                            commitGuard = { uiState.loaded },
                        )
                    }
                    SwitchPreference(
                        checked = uiState.homeStackEnabled,
                        onCheckedChange = { checked ->
                            uiState.homeStackEnabled = checked
                            uiState.save { editor ->
                                editor.putBoolean(PrefKeys.HOME_STACK_ENABLED, checked)
                            }
                        },
                        title = "解锁小部件堆叠",
                        summary = "允许在负一屏把同类小部件拖到一起堆叠（重启智能助理后生效）",
                    )
                }
                ArrowPreference(
                    title = "申请负一屏作用域",
                    summary = scopeSummary,
                    enabled = !requestingScope,
                    onClick = {
                        requestingScope = true
                        val pkgs = listOf("com.miui.home", "com.miui.personalassistant")
                        RemoteConfig.requestScope(pkgs) { ok, message ->
                            Handler(Looper.getMainLooper()).post {
                                requestingScope = false
                                scopeSummary = if (ok) {
                                    "已加入：${pkgs.joinToString("、")}"
                                } else {
                                    "申请失败：$message"
                                }
                                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                )
            }
        }

        item { SmallTitle("小部件") }
        item {
            Card {
                SwitchPreference(
                    checked = uiState.homeShortcutEntryEnabled,
                    onCheckedChange = { checked ->
                        uiState.homeShortcutEntryEnabled = checked
                        uiState.save { editor ->
                            editor.putBoolean(PrefKeys.HOME_SHORTCUT_ENTRY_ENABLED, checked)
                        }
                        writeHomeFlags(context, uiState)
                    },
                    title = "解锁快捷功能小组件",
                    summary = "在小部件选择器的「推荐」下面加回「快捷功能」入口，并把桌面 1x1 快捷卡片图标缩到应用图标大小并加圆角（重启智能助理/桌面后生效）",
                )
                SwitchPreference(
                    checked = uiState.homePhoneWidgetsEnabled,
                    onCheckedChange = { checked ->
                        uiState.homePhoneWidgetsEnabled = checked
                        uiState.save { editor ->
                            editor.putBoolean(PrefKeys.HOME_PHONE_WIDGETS_ENABLED, checked)
                        }
                        writeHomeFlags(context, uiState)
                        // 打开时提醒：平板没有主题商店，未购买的付费小组件点了会闪退。
                        if (checked) showPhoneWidgetsNotice = true
                    },
                    title = "解锁手机版小部件",
                    summary = "推荐页与小部件列表改用手机端页面，并放开付费小部件；同时适配桌面手机版 4x1/2x1 小部件的占格、比例和胶囊大圆角（重启智能助理/桌面后生效）",
                )
                SwitchPreference(
                    checked = uiState.homeAssistantLayoutFit,
                    onCheckedChange = { checked ->
                        uiState.homeAssistantLayoutFit = checked
                        uiState.save { editor ->
                            editor.putBoolean(PrefKeys.HOME_ASSISTANT_LAYOUT_FIT, checked)
                        }
                    },
                    title = "适配手机版智能助理布局",
                    summary = "放宽「更换小部件」弹窗与负一屏底部弹层的宽度以适配平板（重启智能助理生效）",
                )
            }
        }

        item {
            Card {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("重要提醒", style = DsTheme.textStyles.body1)
                    Text(
                        "桌面 Hook 依赖系统桌面版本，更新后可能未适配（滑不出负一屏或找不到入口），需等模块更新。",
                        style = DsTheme.textStyles.body2,
                        color = DsTheme.colorScheme.onBackgroundVariant,
                    )
                    Text(
                        "请安装手机版智能助理以获得完整效果；修改后需重启对应应用（用右上角「强制关闭」）。",
                        style = DsTheme.textStyles.body2,
                        color = DsTheme.colorScheme.onBackgroundVariant,
                    )
                    Text(
                        "建议开启本页面全部开关，以获得完整效果。",
                        style = DsTheme.textStyles.body2,
                        color = DsTheme.colorScheme.onBackgroundVariant,
                    )
                    Text(
                        "若开关已开仍无效，先确认 LSPosed 作用域已勾选系统桌面和智能助理。",
                        style = DsTheme.textStyles.body2,
                        color = DsTheme.colorScheme.onBackgroundVariant,
                    )
                }
            }
        }
    }

    // 开启「解锁手机版小部件」时的付费提示：平板没有主题商店，
    // 未购买的付费小组件添加时没有购买跳转，会直接闪退。
    GlassDialog(
        show = showPhoneWidgetsNotice,
        backdrop = LocalPageBackdrop.current,
        title = "已解锁手机版小部件",
        summary = "注意：未购买的小组件无法在平板上添加（平板没有主题商店）。请在其他设备购买后再添加，或搭配主题破解模块使用。",
        onDismissRequest = { showPhoneWidgetsNotice = false },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GlassDialogButton(
                onClick = { showPhoneWidgetsNotice = false },
                modifier = Modifier.weight(1f),
                role = GlassDialogButtonRole.Primary,
            ) {
                Text(text = "知道了", style = MiuixTheme.textStyles.button)
            }
        }
    }

    // 开启「解锁平板负一屏」时提醒安装手机版智能助理，获得最佳效果。
    GlassDialog(
        show = showUnlockNotice,
        backdrop = LocalPageBackdrop.current,
        title = "已开启解锁平板负一屏",
        summary = "为了获得最佳效果，请安装手机版的智能助理。",
        onDismissRequest = { showUnlockNotice = false },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GlassDialogButton(
                onClick = { showUnlockNotice = false },
                modifier = Modifier.weight(1f),
                role = GlassDialogButtonRole.Primary,
            ) {
                Text(text = "知道了", style = MiuixTheme.textStyles.button)
            }
        }
    }
}

/** 把桌面相关开关同步写入桌面进程能读取的配置文件。 */
internal fun writeHomeFlags(context: android.content.Context, uiState: AppUiState) {
    HomeUnlockConfig.write(
        context,
        uiState.homeUnlockEnabled,
        uiState.homeUnlockEnabled && uiState.homeOptimizeEnabled,
        uiState.homeUnlockEnabled && uiState.homeEntryEnabled,
        uiState.homePhoneWidgetsEnabled,
        uiState.homeShortcutEntryEnabled,
        uiState.homeDockRecentCount,
        uiState.homeDockRecentEnabled,
        uiState.homeDockWindowsStyleEnabled,
    )
}
