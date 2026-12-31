package io.github.skyshadowhero.fancypad.ui.icon

import androidx.compose.ui.graphics.vector.ImageVector
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.icon.symbol.Desktop
import top.yukonga.miuix.kmp.icon.symbol.Download
import top.yukonga.miuix.kmp.icon.symbol.DrawerListHandle
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.GridView
import top.yukonga.miuix.kmp.icon.symbol.IcSplitScreenHorizontal
import top.yukonga.miuix.kmp.icon.symbol.Import
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.KeyboardMouseSharing
import top.yukonga.miuix.kmp.icon.symbol.KeyboardStylus
import top.yukonga.miuix.kmp.icon.symbol.Layers
import top.yukonga.miuix.kmp.icon.symbol.Link
import top.yukonga.miuix.kmp.icon.symbol.ListView
import top.yukonga.miuix.kmp.icon.symbol.PhoneIcon
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.icon.symbol.ScreenCapture
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.icon.symbol.Stylus
import top.yukonga.miuix.kmp.icon.symbol.TopNavigation
import top.yukonga.miuix.kmp.icon.symbol.Tune
import top.yukonga.miuix.kmp.symbol.toImageVector

/**
 * 全模块统一的图标出口。
 *
 * Miuix 0.9.5-rc06 起旧的 extended 图标（`miuix-icons`）停在 rc02，新图标以
 * HyperOS 可变字重符号（`MiuixIcons.Symbol`）发布。这里把用到的符号一次性
 * 转成 [ImageVector] 并缓存 —— `toImageVector()` 会解析路径，不能放进重组里反复调。
 *
 * 命名按「用途」而不是「符号名」：同一个符号可能被多处复用（例如首页标签和
 * 系统桌面域都用 [Home]），以后换图标只改这一处。
 */
internal object AppIcons {

    /** 首页标签：HyperOS 的桌面符号。 */
    val Home: ImageVector = MiuixIcons.Symbol.Desktop.toImageVector()

    /** 负一屏解锁域：手机符号。 */
    val Phone: ImageVector = MiuixIcons.Symbol.PhoneIcon.toImageVector()

    /** 负一屏解锁域（语义别名）。 */
    val Desktop: ImageVector = MiuixIcons.Symbol.Desktop.toImageVector()

    /** 平行窗口动画（平板动画修复）：左右分屏符号。 */
    val SplitScreenHorizontal: ImageVector = MiuixIcons.Symbol.IcSplitScreenHorizontal.toImageVector()

    /** 小窗控制器。 */
    val TopNavigation: ImageVector = MiuixIcons.Symbol.TopNavigation.toImageVector()

    val Grid: ImageVector = MiuixIcons.Symbol.GridView.toImageVector()
    val Info: ImageVector = MiuixIcons.Symbol.Info.toImageVector()
    val Settings: ImageVector = MiuixIcons.Symbol.Settings.toImageVector()
    val Refresh: ImageVector = MiuixIcons.Symbol.Refresh.toImageVector()
    val Import: ImageVector = MiuixIcons.Symbol.Import.toImageVector()
    val Folder: ImageVector = MiuixIcons.Symbol.Folder.toImageVector()
    val Back: ImageVector = MiuixIcons.Symbol.Back.toImageVector()
    val Tune: ImageVector = MiuixIcons.Symbol.Tune.toImageVector()
    val Layers: ImageVector = MiuixIcons.Symbol.Layers.toImageVector()
    val List: ImageVector = MiuixIcons.Symbol.ListView.toImageVector()

    /** 快捷操作：下载 / 外链。 */
    val Download: ImageVector = MiuixIcons.Symbol.Download.toImageVector()
    val Link: ImageVector = MiuixIcons.Symbol.Link.toImageVector()

    /** 小爱输入法 · 虚拟键盘。 */
    val KeyboardStylus: ImageVector = MiuixIcons.Symbol.KeyboardStylus.toImageVector()

    /** 小爱输入法 · 悬浮键盘。 */
    val KeyboardMouseSharing: ImageVector = MiuixIcons.Symbol.KeyboardMouseSharing.toImageVector()

    /** 小爱输入法 · 随手写。 */
    val Stylus: ImageVector = MiuixIcons.Symbol.Stylus.toImageVector()

    /** 拖动手柄（排序条里长按拖动换位）。 */
    val DrawerListHandle: ImageVector = MiuixIcons.Symbol.DrawerListHandle.toImageVector()

    /** 带壳截图域。 */
    val ScreenCapture: ImageVector = MiuixIcons.Symbol.ScreenCapture.toImageVector()
}
