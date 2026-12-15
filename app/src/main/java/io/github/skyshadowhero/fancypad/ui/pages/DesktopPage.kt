package io.github.skyshadowhero.fancypad.ui.pages

import io.github.skyshadowhero.fancypad.HomeUnlockConfig
import io.github.skyshadowhero.fancypad.PrefKeys
import io.github.skyshadowhero.fancypad.ui.*
import io.github.skyshadowhero.fancypad.ui.ds.*

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Text

/**
 * 「系统桌面」页：解锁平板负一屏。
 *
 * 负一屏的拦截逻辑在桌面的 Dart AOT 里（`AssistantSwipeController.canInterceptTouch`
 * 对平板直接返回 false），所以这里没有能实时生效的 Java hook：
 * 开关只写两处 —— RemotePreferences（模块自己的记忆）+ 桌面进程能读到的文件，
 * 真正的补丁由 native 库在现场进程启动时打上，**重启桌面后才生效**。
 */
@Composable
fun DesktopPage(
    uiState: AppUiState,
    padding: PaddingValues,
    scaffoldPadding: PaddingValues,
) {
    val context = LocalContext.current

    // 进页面时按已保存的设置补写一次：文件可能因为清理/换版本丢了，
    // 只要开关还是「开」，桌面重启后就该继续生效。
    LaunchedEffect(uiState.loaded, uiState.homeUnlockEnabled) {
        if (uiState.loaded) HomeUnlockConfig.write(context, uiState.homeUnlockEnabled)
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
                        HomeUnlockConfig.write(context, checked)
                    },
                    title = "解锁平板负一屏",
                    summary = "允许桌面从左向右滑出智能助理（改动在桌面进程内存里）",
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
                    Text("生效方式", style = DsTheme.textStyles.body1)
                    Text(
                        "开关只负责写配置；负一屏的拦截判断在桌面的 Flutter 代码里，" +
                            "补丁打在 libapp.so 的机器码上，所以要重启桌面才会生效。",
                        style = DsTheme.textStyles.body2,
                        color = DsTheme.colorScheme.onBackgroundVariant,
                    )
                    Text(
                        "重启桌面：用页面右上角的「强制关闭」，勾选「系统桌面」并确认，" +
                            "然后回到主屏就会重新拉起。",
                        style = DsTheme.textStyles.body2,
                        color = DsTheme.colorScheme.onBackgroundVariant,
                    )
                    Text(
                        "桌面更新后补丁偏移可能变化：若滑不出负一屏，先确认开关已打开并重启过桌面；" +
                            "仍无效说明当前桌面版本还没适配。",
                        style = DsTheme.textStyles.body2,
                        color = DsTheme.colorScheme.onBackgroundVariant,
                    )
                }
            }
        }
    }
}
