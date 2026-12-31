package io.github.skyshadowhero.fancypad.ui.navigation

import androidx.compose.ui.graphics.vector.ImageVector
import io.github.skyshadowhero.fancypad.R
import io.github.skyshadowhero.fancypad.ui.icon.AppIcons
import top.yukonga.miuix.kmp.nav.core.NavKey

/**
 * 路由表。
 *
 * 顶层只有**一个**路由 [RouteHome]：它里面是三个标签页（首页 / 功能 / 信息），
 * 由底部导航 + `HorizontalPager` 承载（与 miuix example 的 `Route.Main` 同一个思路）。
 * 功能域页面、主题设置这些是**压栈**的二级页，返回键逐层退回。
 *
 * ```
 * RouteHome（底栏：首页 / 功能 / 信息，可左右滑）
 * ├── 首页 ── 卡片：模块状态 + 各功能域状态
 * ├── 功能 ──┬── 小爱输入法 ──┬── 虚拟键盘
 * │          │                ├── 悬浮键盘
 * │          │                └── 随手写
 * │          ├── 光标主题 ──┬── 主题预设
 * │          │              ├── 大小
 * │          │              └── 导入
 * │          │                  └── 颜色设置（三级）
 * │          ├── 平板动画修复（平行窗口 / 一镜到底）
 * │          ├── 小窗控制器 ──┬── 功能
 * │          │                └── 按钮
 * │          └── 右键菜单
 * └── 信息 ── 主题设置 / 版本 / 作用域 / 仓库
 * ```
 *
 * 二级页各自对应的 LSPosed 作用域见 [AppScope.pkg]；作用域没勾的域在「功能」页里
 * 是置灰不可点的（见 [AppScope.requiredScope]）。
 */
data object RouteHome : NavKey

data object RouteImeVirtual : NavKey
data object RouteImeFloating : NavKey

/** 随手写（触控笔手写）：AOSP Android 14+ 的 stylus handwriting，不是「手写键盘」。 */
data object RouteImeStylus : NavKey

/**
 * 设置界面里是否显示「随手写」入口。
 *
 * **只影响入口，不影响逻辑**：`StylusImeHooks` / `StylusSystemHooks` / `StylusPage`
 * 与全部 `STYLUS_*` 偏好都保留，Hook 侧照旧按 `PrefKeys.STYLUS_ENABLED` 生效。
 * 置为 `false` 时 [AppScope.Ime.pages] 不含 [RouteImeStylus]，输入法域里就不再有
 * 这个标签页（AppShell 里的 `entry<RouteImeStylus>` 一并保留，改回 `true` 即可恢复）。
 */
const val STYLUS_ENTRY_VISIBLE = true

data object RouteCursorPreset : NavKey
data object RouteCursorSize : NavKey
data object RouteCursorImport : NavKey
data object RouteCursorColors : NavKey

data object RouteParallel : NavKey

/** 负一屏解锁 · 解锁平板负一屏（单页域，作用域 com.miui.home）。 */
data object RouteDesktopUnlock : NavKey

/** 系统桌面 Dock · 最近任务数量。 */
data object RouteDockRecent : NavKey

/** 小窗控制器 · 功能：总开关 + 各功能开关。 */
data object RouteCaptionFeatures : NavKey

/** 小窗控制器 · 按钮：每个按钮的显隐与顺序。 */
data object RouteCaptionButtons : NavKey

/**
 * 小窗控制器 · 「新窗口」按钮的生效应用名单。
 *
 * 独立页面（不是弹窗）：列出设备上**全部**可启动应用，带搜索框，多选包名。
 * 与 LSPosed 作用域无关 —— 名单在这里选，作用域只决定模块能不能注入。
 */
data object RouteCaptionNewWindowApps : NavKey

data object RouteAppMenu : NavKey

/**
 * 文件管理器键鼠（二级页）。
 *
 * 作用域 = 小米文件管理器自身（`com.android.fileexplorer`）。开关默认**全关**：
 * 这一域会改变宿主列表的鼠标/键盘交互，必须由用户逐项打开。
 */
data object RouteFileManager : NavKey

/** 文件管理器 · 「右键菜单内容」三级页。 */
data object RouteFileManagerMenu : NavKey

/** 带壳截图（单页域，作用域 com.miui.screenshot）。 */
data object RouteScreenshotShell : NavKey

    /** 致谢（开源库与素材） */
    data object RouteCredits : NavKey

/**
 * 一个功能域 = 一个路由：域内兄弟页由 [DomainHost] 用 HorizontalPager 承载。
 *
 * 兄弟页不再是独立路由 —— 否则切 tab 会替换栈顶 key，整页重建：
 * TabRow 的动画状态丢失、新旧两个 entry 同时转场还会闪一下。
 */
data class RouteDomain(val scope: AppScope) : NavKey

/**
 * 一级页面的三个标签（底栏项）。
 *
 * 顺序就是底栏顺序，也是 `HorizontalPager` 的页序；返回键在非首页标签上先回到首页。
 */
enum class RootTab(val label: String, val icon: ImageVector) {
    Home("首页", AppIcons.Home),
    Features("功能", AppIcons.Grid),
    Info("信息", AppIcons.Info),
}

/**
 * 一级页面里的一项 = 一个功能域。
 *
 * [pkg] 是它对应的 LSPosed 作用域（仅用于「关于 / 信息」页展示）；
 * [requiredScope] 是**必须全部在作用域里**才能使用这个域的包名集合 ——
 * 缺任意一个，「功能」页里这一项就置灰、点不动（首页卡片同样标为未启用）。
 *
 * 右键菜单是特例：它没有固定目标包（用户自己往作用域里加应用），
 * 所以 [requiredScope] 为空 = 永远可用，但首页卡片会提示「需自行添加目标应用」。
 *
 * [iconRes] 是模块自带的矢量（从系统 / 输入法 / 设计稿提取，生成脚本在
 * `tools/caption` 与 `tools/scope-icons`），非 0 时优先；否则用 [icon] 那个 Miuix 图标。
 */
enum class AppScope(
    val label: String,
    val pkg: String,
    val pages: List<NavKey>,
    val requiredScope: List<String>,
    /** 一级列表用的矢量 drawable；0 = 用 [icon]。 */
    val iconRes: Int = 0,
    val icon: ImageVector = AppIcons.Info,
) {
    Ime(
        label = "小爱输入法",
        pkg = "com.xiaomi.type",
        pages = listOfNotNull(
            RouteImeVirtual,
            RouteImeFloating,
            RouteImeStylus.takeIf { STYLUS_ENTRY_VISIBLE },
        ),
        requiredScope = listOf("com.xiaomi.type"),
        iconRes = R.drawable.ic_scope_ime,
    ),
    Cursor(
        label = "光标主题",
        pkg = "system",
        pages = listOf(RouteCursorPreset, RouteCursorSize, RouteCursorImport),
        requiredScope = listOf("system"),
        iconRes = R.drawable.ic_scope_cursor,
    ),
    Parallel(
        label = "平板动画修复",
        pkg = "com.android.systemui",
        pages = listOf(RouteParallel),
        // 这一域现在横跨两处：平行窗口动画在 SystemUI，一镜到底在 system_server（system），
        // 目标 App 还要各自加进作用域 —— 这里只把"必须"的两个列出来。
        requiredScope = listOf("com.android.systemui", "system"),
        icon = AppIcons.SplitScreenHorizontal,
    ),
    Caption(
        label = "小窗控制器",
        pkg = "com.android.systemui",
        pages = listOf(RouteCaptionFeatures, RouteCaptionButtons),
        requiredScope = listOf("com.android.systemui"),
        icon = AppIcons.TopNavigation,
    ),
    AppMenu(
        label = "右键菜单",
        pkg = "mark.via",
        pages = listOf(RouteAppMenu),
        // 目标应用由用户自己加进作用域，没有固定包名 → 永远可选
        requiredScope = emptyList(),
        icon = AppIcons.List,
    ),
    FileManager(
        label = "文件管理器",
        pkg = "com.android.fileexplorer",
        pages = listOf(RouteFileManager),
        requiredScope = listOf("com.android.fileexplorer"),
        icon = AppIcons.Folder,
    ),

    /**
     * 负一屏解锁（`com.miui.home` + `com.miui.personalassistant`）。
     *
     * 桌面是 Flutter AOT：没有 Java 层，桌面侧实际改动由
     * `META-INF/xposed/native_init.list` 注入的 native 库完成。
     */
    Desktop(
        label = "负一屏与小部件",
        pkg = "com.miui.home",
        pages = listOf(RouteDesktopUnlock),
        requiredScope = listOf("com.miui.home", "com.miui.personalassistant"),
        icon = AppIcons.Phone,
    ),

    /** 系统桌面（`com.miui.home`）：Dock 最近任务数量等桌面原生能力。 */
    SystemDesktop(
        label = "系统桌面",
        pkg = "com.miui.home",
        pages = listOf(RouteDockRecent),
        requiredScope = listOf("com.miui.home"),
        icon = AppIcons.Desktop,
    ),

    /** 带壳截图（com.miui.screenshot）：给平板补壳素材，让带壳按钮出现。 */
    Screenshot(
        label = "带壳截图",
        pkg = "com.miui.screenshot",
        pages = listOf(RouteScreenshotShell),
        requiredScope = listOf("com.miui.screenshot"),
        icon = AppIcons.ScreenCapture,
    ),

    ;

    /** 缺哪些作用域包（空 = 齐了）。[present] 来自 LSPosed 的当前作用域。 */
    fun missingScope(present: Set<String>): List<String> = requiredScope.filterNot { it in present }

    /** 这个域现在能不能用（作用域齐了）。 */
    fun inScope(present: Set<String>): Boolean = missingScope(present).isEmpty()

    /** 作用域说明（首页/功能页副标题用）。 */
    fun scopeSummary(present: Set<String>): String {
        if (requiredScope.isEmpty()) return "需自行添加目标应用"
        val missing = missingScope(present)
        return if (missing.isEmpty()) {
            "作用域：" + requiredScope.joinToString("、")
        } else {
            "未加入作用域：" + missing.joinToString("、")
        }
    }
}

/** 路由 → 顶栏标题 */
fun NavKey.title(): String = when (this) {
    RouteHome -> "首页"
    RouteImeVirtual -> "虚拟键盘"
    RouteImeFloating -> "悬浮键盘"
    RouteImeStylus -> "随手写"
    RouteCursorPreset -> "主题预设"
    RouteCursorSize -> "大小"
    RouteCursorImport -> "导入"
    RouteCursorColors -> "颜色设置"
    RouteParallel -> "平板动画修复"
    RouteDesktopUnlock -> "负一屏与小部件"
    RouteDockRecent -> "Dock 最近任务"
    RouteCaptionFeatures -> "功能"
    RouteCaptionButtons -> "按钮"
    RouteCaptionNewWindowApps -> "新窗口应用"
    RouteAppMenu -> "右键菜单"
    RouteFileManager -> "文件管理器"
    RouteFileManagerMenu -> "右键菜单内容"
    RouteScreenshotShell -> "带壳截图"
    RouteCredits -> "致谢"
    is RouteDomain -> scope.label
    else -> ""
}

/** 路由 → 导航项图标（只有多页作用域会用到） */
fun NavKey.icon(): ImageVector = when (this) {
    RouteImeVirtual -> AppIcons.KeyboardStylus
    RouteImeFloating -> AppIcons.KeyboardMouseSharing
    RouteImeStylus -> AppIcons.Stylus
    RouteCursorPreset -> AppIcons.Grid
    RouteCursorSize -> AppIcons.Tune
    RouteCursorImport -> AppIcons.Import
    RouteParallel -> AppIcons.Layers
    RouteCaptionFeatures -> AppIcons.Tune
    RouteCaptionButtons -> AppIcons.Grid
    RouteCaptionNewWindowApps -> AppIcons.List
    RouteAppMenu -> AppIcons.List
    RouteFileManager -> AppIcons.List
    RouteScreenshotShell -> AppIcons.Import
    RouteCredits -> AppIcons.Info
    RouteDockRecent -> AppIcons.Desktop
    else -> AppIcons.Info
}

/** 路由所属的作用域；一级页面与「信息」返回 null。 */
fun NavKey.scope(): AppScope? = AppScope.entries.firstOrNull { this in it.pages }
