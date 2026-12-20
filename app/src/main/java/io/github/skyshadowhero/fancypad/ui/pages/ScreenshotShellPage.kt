package io.github.skyshadowhero.fancypad.ui.pages

import io.github.skyshadowhero.fancypad.ui.*
import io.github.skyshadowhero.fancypad.ui.components.*
import io.github.skyshadowhero.fancypad.ui.ds.*

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import android.os.Build
import io.github.skyshadowhero.fancypad.PrefKeys
import io.github.skyshadowhero.fancypad.hooks.ScreenshotDevices
import kotlinx.coroutines.delay

/**
 * 「带壳截图」页：给平板补上截图编辑页的「带壳」。
 *
 * 截图编辑页的带壳功能按 `Build.DEVICE` 查机型表选素材，平板（uke）查不到 → 按钮不显示。
 * 打开这个开关后，模块在「截图（com.miui.screenshot）」进程里：
 *  - 把机型判定换成模块自带的平板壳素材（横/竖各一套，按小米平板 7 的官方尺寸生成）；
 *  - 放开「只给竖屏截图开带壳」的限制；
 *  - 把素材拷进截图 App 的 files/shell_resource/<id>/。
 *
 * 后盖颜色用 Miuix 取色器自己选（默认白色），hook 拷贝素材时把外缘线/按键按该颜色上色。
 *
 * 作用域必须勾上 `com.miui.screenshot`，改完强停截图 App（或重启）让它重新注入。
 */
@Composable
fun ScreenshotShellPage(
    uiState: AppUiState,
    padding: PaddingValues,
    scaffoldPadding: PaddingValues,
) {
    val device = Build.DEVICE
    val supported = ScreenshotDevices.isSupported(device)
    val modelName = ScreenshotDevices.displayName(device)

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
        item { SmallTitle("带壳截图") }
        item {
            Card {
                SwitchPreference(
                    checked = supported && uiState.screenshotShellEnabled,
                    onCheckedChange = { checked ->
                        if (!supported) return@SwitchPreference
                        uiState.screenshotShellEnabled = checked
                        uiState.save { e ->
                            e.putBoolean(PrefKeys.SCREENSHOT_SHELL_ENABLED, checked)
                        }
                    },
                    enabled = supported,
                    title = "启用带壳截图",
                    summary = if (supported) {
                        "当前设备：${modelName ?: device}（$device）。给平板补一套壳素材，截图编辑里出现「带壳」按钮"
                    } else {
                        "当前设备（$device）未适配，仅支持小米平板 5 / 6 / 7 / 8 / 9 系列与红米 Pad 系列"
                    },
                )
            }
        }
        val revealOptions = supported && uiState.screenshotShellEnabled
        item {
            VerticalReveal(visible = revealOptions) {
                SmallTitle("后盖颜色")
            }
        }
        item {
            VerticalReveal(visible = revealOptions) {
            Card {
                Column(modifier = Modifier.padding(DsDimens.insideMargin)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(uiState.screenshotShellColor))
                                .border(
                                    1.dp,
                                    DsTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.35f),
                                    CircleShape,
                                )
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "当前颜色 ${hex(Color(uiState.screenshotShellColor))}",
                            style = DsTheme.textStyles.body1,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    ColorPicker(
                        color = Color(uiState.screenshotShellColor),
                        onColorChanged = { picked ->
                            uiState.screenshotShellColor = picked.copy(alpha = 1f).toArgb()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = {
                        uiState.screenshotShellColor = PrefKeys.SCREENSHOT_SHELL_COLOR_DEFAULT
                    }) {
                        Text("恢复默认（白色）")
                    }
                    // 拖动取色器会连续回调：防抖落盘，避免一次拖拽几十次 binder 写。
                    LaunchedEffect(uiState.screenshotShellColor) {
                        if (!uiState.loaded) return@LaunchedEffect
                        delay(COLOR_PERSIST_DEBOUNCE_MS)
                        uiState.save { e ->
                            e.putInt(PrefKeys.SCREENSHOT_SHELL_COLOR, uiState.screenshotShellColor)
                        }
                    }
                }
            }
            }
        }
        item {
            Card {
                Text(
                    text = "在截图预览 → 编辑页里点「带壳」即可给截图套上当前平板（${modelName ?: device}）的边框，" +
                        "旁边的「旋转壳」按钮可以切 180° 正反方向。" +
                        "需要把「截图」（com.miui.screenshot）加入 LSPosed 作用域，并强停截图应用让它重新注入。",
                    style = DsTheme.textStyles.footnote1,
                    color = DsTheme.colorScheme.onBackgroundVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

/** 取色器落盘防抖（毫秒）。 */
private const val COLOR_PERSIST_DEBOUNCE_MS = 400L

private fun hex(color: Color): String =
    "#%06X".format(0xFFFFFF and color.toArgb())
