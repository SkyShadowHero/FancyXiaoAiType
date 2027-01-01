package io.github.skyshadowhero.fancypad.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import io.github.skyshadowhero.fancypad.BuildConfig
import io.github.skyshadowhero.fancypad.L
import io.github.skyshadowhero.fancypad.PrefKeys
import io.github.skyshadowhero.fancypad.RemoteConfig
import io.github.skyshadowhero.fancypad.data.ReleaseInfo
import io.github.skyshadowhero.fancypad.data.UpdateCheckResult
import io.github.skyshadowhero.fancypad.data.UpdateRepository
import io.github.libxposed.service.HookedTarget
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.nav.core.navBackStackOf
import io.github.skyshadowhero.fancypad.ui.navigation.AppShell
import io.github.skyshadowhero.fancypad.ui.navigation.RouteHome
import io.github.skyshadowhero.fancypad.ui.theme.AppTheme
import io.github.skyshadowhero.fancypad.ui.theme.ThemeMode

/**
 * 顶层 UI 状态：跨页面共享（配置值；导航状态由 miuix-nav 的路由栈持有）。
 */
class AppUiState {
    var themeMode by mutableIntStateOf(0)

    /** 「虚拟键盘」总开关（默认开启）。 */
    var virtualKbEnabled by mutableStateOf(PrefKeys.VIRTUAL_KB_ENABLED_DEFAULT)

    var gapEnabled by mutableStateOf(false)
    var gapLand by mutableStateOf(284f)
    var gapPort by mutableStateOf(113f)

    var cornerEnabled by mutableStateOf(false)
    var cornerDp by mutableStateOf(8f)
    var bubbleCornerDp by mutableStateOf(PrefKeys.BUBBLE_CORNER_DEFAULT)

    // ---- 键盘外边距 ----
    var marginEnabled by mutableStateOf(false)
    var marginHorizontalDp by mutableStateOf(PrefKeys.MARGIN_HORIZONTAL_DEFAULT)

    var spaceEnabled by mutableStateOf(false)
    var spaceKeyHLand by mutableStateOf(51.5f)
    var spaceKeyHPort by mutableStateOf(51.5f)
    var spaceKeyHorizLand by mutableStateOf(8f)
    var spaceKeyHorizPort by mutableStateOf(8f)
    var spaceRowLand by mutableStateOf(10f)
    var spaceRowPort by mutableStateOf(10f)

    // ---- 悬浮候选词窗口 ----
    var candidateEnabled by mutableStateOf(false)
    var candidateCornerDp by mutableStateOf(PrefKeys.CANDIDATE_CORNER_DEFAULT)
    var candidateSpacingDp by mutableStateOf(PrefKeys.CANDIDATE_SPACING_DEFAULT)

    // ---- 悬浮键盘：圆角（工具栏与候选窗口共用）----
    var floatBarEnabled by mutableStateOf(false)
    var floatBarCornerDp by mutableStateOf(PrefKeys.FLOATBAR_CORNER_DEFAULT)
    var floatBarCandidateCornerDp by mutableStateOf(PrefKeys.FLOATBAR_CORNER_DEFAULT)
    // ---- 悬浮键盘：工具栏 ----
    var toolbarShadowDp by mutableStateOf(PrefKeys.TOOLBAR_SHADOW_DEFAULT)
    var toolbarButtonSpacingDp by mutableStateOf(PrefKeys.TOOLBAR_BUTTON_SPACING_DEFAULT)
    var toolbarVPaddingDp by mutableStateOf(PrefKeys.TOOLBAR_VPADDING_DEFAULT)
    var toolbarPaddingStartDp by mutableStateOf(PrefKeys.TOOLBAR_PADDING_START_DEFAULT)
    var toolbarPaddingEndDp by mutableStateOf(PrefKeys.TOOLBAR_PADDING_END_DEFAULT)
    var toolbarHandleOffsetStartDp by mutableStateOf(PrefKeys.TOOLBAR_HANDLE_OFFSET_START_DEFAULT)

    // ---- 悬浮键盘：候选窗口 ----
    var candWinMaxWidthDp by mutableStateOf(PrefKeys.CAND_WIN_MAX_WIDTH_DEFAULT)
    var candWinHPaddingDp by mutableStateOf(PrefKeys.CAND_WIN_H_PADDING_DEFAULT)
    var candWinPinyinTopDp by mutableStateOf(PrefKeys.CAND_WIN_PINYIN_TOP_DEFAULT)
    var candWinPinyinBottomDp by mutableStateOf(PrefKeys.CAND_WIN_PINYIN_BOTTOM_DEFAULT)
    var candWinShadowDp by mutableStateOf(PrefKeys.CAND_WIN_SHADOW_DEFAULT)
    var candWinSpacingDp by mutableStateOf(PrefKeys.CAND_WIN_SPACING_DEFAULT)
    var candWinRowPaddingDp by mutableStateOf(PrefKeys.CAND_WIN_ROW_PADDING_DEFAULT)
    var candWinCandFontDp by mutableStateOf(PrefKeys.CAND_WIN_CAND_FONT_DEFAULT)

    // ---- 悬浮候选窗口：字号覆盖（独立开关）----
    var candFontEnabled by mutableStateOf(false)
    var candWinNumberFontDp by mutableStateOf(PrefKeys.CAND_WIN_NUMBER_FONT_DEFAULT)
    var candWinPinyinFontDp by mutableStateOf(PrefKeys.CAND_WIN_PINYIN_FONT_DEFAULT)

    // ---- 悬浮键盘：描边宽度 ----
    var toolbarBorderWidthDp by mutableStateOf(PrefKeys.BORDER_WIDTH_DEFAULT)
    var candWinBorderWidthDp by mutableStateOf(PrefKeys.BORDER_WIDTH_DEFAULT)

    // ---- 悬浮键盘：解锁最大尺寸 ----
    var floatKbUnlock by mutableStateOf(false)
    var floatKbMaxScale by mutableStateOf(PrefKeys.FLOAT_KB_MAX_SCALE_DEFAULT)

    // ---- 光标主题（原 os4光标主题模块，作用域 system）----
    /** 接管系统光标总开关；关掉则 Hook 侧完全走系统原实现。 */
    var cursorEnabled by mutableStateOf(false)

    // ---- 平板动画修复（平行窗口 / 分栏无级 / 一镜到底，作用域 com.android.systemui + system）----
    /** 整域总开关，默认关；关掉后下面所有子功能都不生效。 */
    var parallelEnabled by mutableStateOf(false)

    // ---- 平行窗口动画（原 os4平行窗口动画fix模块，作用域 com.android.systemui）----
    var embeddingEnabled by mutableStateOf(false)
    var embeddingFolmeDisable by mutableStateOf(false)
    var embeddingMergeDisable by mutableStateOf(false)
    var embeddingJumpCutDisable by mutableStateOf(false)

    // ---- 平行视界分栏无级（作用域各目标 App，与右键菜单一致）----
    var embeddingRatioEnabled by mutableStateOf(false)
    var embeddingRatioApps by mutableStateOf("")
    var embeddingRatioMin by mutableStateOf(0.35f)
    var embeddingRatioMax by mutableStateOf(0.65f)

    // ---- 一镜到底（HyperViewScale，作用域 system + 各目标 App）----
    var hyperViewScaleEnabled by mutableStateOf(false)

    // ---- 小窗控制器（作用域 com.android.systemui）----
    /** 小窗控制器总开关；关掉后这一域所有设置全部失效、回到系统原样。 */
    var captionEnabled by mutableStateOf(false)
    /** 把控制菜单里「关闭」按钮的 × 图标换成 −（只换图标，点击行为不变）。 */
    var captionCloseAsMinus by mutableStateOf(false)

    /** 在控制菜单里追加一个红色「彻底关闭」按钮（forceStop，进程不留在后台）。 */
    var captionForceClose by mutableStateOf(false)

    /** 控制菜单里隐藏的按钮（逗号分隔的 key）；空串 = 全部显示。 */
    var captionButtonHidden by mutableStateOf("")

    /** 控制菜单的按钮顺序（逗号分隔的 key）。 */
    var captionButtonOrder by mutableStateOf(PrefKeys.CAPTION_BUTTON_DEFAULT_ORDER)

    /** 隐藏「当前状态对应的按钮」：全屏藏「全屏」、小窗藏「小窗」。 */
    var captionHideCurrentState by mutableStateOf(false)

    /** 始终显示「新窗口」按钮（框架只在支持多实例时才加）。 */
    var captionAlwaysNewWindow by mutableStateOf(false)

    /** 「始终显示新窗口」名单模式：true=白名单（默认），false=黑名单。 */
    var captionNewWindowWhitelist by mutableStateOf(PrefKeys.CAPTION_NEW_WINDOW_WHITELIST_DEFAULT)

    /** 「始终显示新窗口」的白/黑名单包名（换行分隔）。 */
    var captionNewWindowApps by mutableStateOf("")

    /** 隐藏三个控制点（不画，点击区域还在）。 */
    var captionHideDots by mutableStateOf(false)


    // ---- 右键菜单（作用域 = 目标应用自身；菜单由应用自己 PopupWindow 弹出）----
    var appMenuEnabled by mutableStateOf(false)
    var appMenuIcons by mutableStateOf(PrefKeys.APPMENU_ICONS_DEFAULT)
    var appMenuApps by mutableStateOf("")

    // ---- 系统桌面：解锁平板负一屏（作用域 com.miui.home）----
    // 桌面没有 Java 层：开关状态靠 HomeUnlockConfig 落成文件，native 库在桌面进程读。
    var homeUnlockEnabled by mutableStateOf(PrefKeys.HOME_UNLOCK_ENABLED_DEFAULT)
    // 桌面设置里的「智能助理设置」入口解锁
    var homeEntryEnabled by mutableStateOf(PrefKeys.HOME_ENTRY_ENABLED_DEFAULT)
    // 平板端负一屏优化总开关（同时驱动桌面设置解锁与智能助理小部件网格修复）
    var homeOptimizeEnabled by mutableStateOf(PrefKeys.HOME_OPTIMIZE_ENABLED_DEFAULT)
    // 负一屏小部件堆叠（智能助理进程里的拖拽堆叠判定）
    var homeStackEnabled by mutableStateOf(PrefKeys.HOME_STACK_ENABLED_DEFAULT)
    // 负一屏「快捷功能」入口（平板默认没有，放在「推荐」下面）
    var homeShortcutEntryEnabled by mutableStateOf(PrefKeys.HOME_SHORTCUT_ENTRY_ENABLED_DEFAULT)
    // 允许在平板负一屏添加手机版（含付费 MAML）小部件
    var homePhoneWidgetsEnabled by mutableStateOf(PrefKeys.HOME_PHONE_WIDGETS_ENABLED_DEFAULT)
    // 手机版智能助理在平板上的浮动弹层宽度适配
    var homeAssistantLayoutFit by mutableStateOf(PrefKeys.HOME_ASSISTANT_LAYOUT_FIT_DEFAULT)

    // ---- 负一屏小部件缩放（放在系统桌面域；100% = 优化默认大小）----
    var widgetZoomPercent by mutableStateOf(PrefKeys.HOME_WIDGET_ZOOM_DEFAULT)
    // 系统桌面 Dock 右侧最近任务数量（0..10）
    var homeDockRecentCount by mutableIntStateOf(PrefKeys.HOME_DOCK_RECENT_DEFAULT)
    var homeDockRecentEnabled by mutableStateOf(PrefKeys.HOME_DOCK_RECENT_ENABLED_DEFAULT)
    var homeDockWindowsStyleEnabled by mutableStateOf(PrefKeys.HOME_DOCK_WINDOWS_STYLE_ENABLED_DEFAULT)

    // ---- 文件管理器键鼠（作用域 com.android.fileexplorer，全部默认关闭）----
    var fileMgrEnabled by mutableStateOf(PrefKeys.FILEMGR_ENABLED_DEFAULT)
    var fileMgrMenuItems by mutableStateOf(PrefKeys.FILEMGR_MENU_ITEMS_DEFAULT)
    var fileMgrMenuOrder by mutableStateOf(PrefKeys.FILEMGR_MENU_ORDER_DEFAULT)
    var fileMgrRightClick by mutableStateOf(PrefKeys.FILEMGR_SUB_DEFAULT)
    var fileMgrModifierSelect by mutableStateOf(PrefKeys.FILEMGR_SUB_DEFAULT)
    var fileMgrHover by mutableStateOf(PrefKeys.FILEMGR_SUB_DEFAULT)
    var fileMgrMenuIcons by mutableStateOf(PrefKeys.FILEMGR_MENU_ICONS_DEFAULT)

    // ---- 带壳截图（作用域 com.miui.screenshot，默认关闭）----
    var screenshotShellEnabled by mutableStateOf(PrefKeys.SCREENSHOT_SHELL_ENABLED_DEFAULT)
    var screenshotShellColor by mutableIntStateOf(PrefKeys.SCREENSHOT_SHELL_COLOR_DEFAULT)

    // ---- 随手写（触控笔手写，作用域 com.xiaomi.type）----
    // 「随手写」= AOSP Android 14+ 的触控笔手写：笔直接在输入框上写字、笔迹转文字上屏，
    // 跟输入法里那个「手写键盘」不是一件事。小爱缺这条线的原因很具体：它的
    // res/xml/method.xml 里没有 android:supportsStylusHandwriting="true"，
    // 系统因此从不把手写会话交给它。
    var stylusEnabled by mutableStateOf(false)

    // ---- 笔迹样式（主开关打开时，笔迹与操作工具栏始终启用）----
    var stylusInkColor by mutableIntStateOf(PrefKeys.STYLUS_INK_COLOR_DEFAULT)
    var stylusInkWidthPx by mutableStateOf(PrefKeys.STYLUS_INK_WIDTH_DEFAULT)
    var stylusGestureEnabled by mutableStateOf(false)

    // 系统侧配合（system_server 进程，作用域 system）。
    var stylusWhitelist by mutableStateOf(false)



    /**
     * 是否已从远端把配置读进来。
     * 未装载完成前所有写入都会被 [writePrefs] 丢弃 —— 这是「设置没有记忆」的根因：
     * 之前页面先渲染、配置后装载，界面把默认值写回，覆盖了已保存的设置。
     */
    var loaded by mutableStateOf(false)

    /**
     * LSPosed 服务绑定状态：null = 还在等（启动早期几百毫秒内），true/false = 已有结论。
     * 首页卡片靠它区分「正在连接」和「没激活」，避免每次进入都红一下再变绿。
     */
    var serviceReady by mutableStateOf<Boolean?>(null)

    /**
     * 当前 LSPosed 作用域。
     *
     * 由 [App] 在绑定成功后统一读取并周期刷新 —— 以前这份状态放在 `AppShell` 里
     * 3 秒轮询一次，服务在两次轮询之间绑上时，首页会先拿到「已连接 + 空作用域」，
     * 于是红一下再变绿。现在与 [serviceReady] 一起推进。
     */
    var scopePackages by mutableStateOf<Set<String>>(emptySet())

    /** 正在被注入的进程（API 102）；未连接时为空。 */
    var runningTargets by mutableStateOf<List<HookedTarget>>(emptyList())

    /**
     * 作用域是否已按当前连接状态读过一次。
     *
     * 首页据此区分「已连接、但作用域还没读到」与「作用域真的是空的」：
     * 前者必须继续显示「正在连接」，否则会闪一帧「模块未激活」。
     */
    var scopeKnown by mutableStateOf(false)

    // ---- 自动更新提醒 ----
    /** 后台检查到 GitHub 上有比当前版本新的 release。 */
    var updateAvailable by mutableStateOf(false)

    /** 发现的新版本（没有更新时为 null）。 */
    var latestRelease by mutableStateOf<ReleaseInfo?>(null)

    /**
     * 统一保存入口：装载完成前直接丢弃写入。
     * 这样即使界面先渲染（显示默认值），也不会把默认值写回、覆盖已保存的设置。
     * @return 是否真的写入
     */
    fun save(block: (android.content.SharedPreferences.Editor) -> Unit): Boolean =
        if (loaded) RemoteConfig.edit(block) else false
}

/**
 * 首次绑定的等待上限。绑定在 Application.onCreate 的后台线程里发起，正常几百毫秒内完成；
 * 超过这个时间才允许首页判「未连接」。等待期间保持中性提示，不误判成功能失效。
 */
private const val BIND_GRACE_MS = 2_000L

/** 绑定状态轮询间隔：只读 volatile 标志，不走 binder。 */
private const val SERVICE_POLL_MS = 200L

/** 已连接时刷新作用域 / 注入进程的间隔。 */
private const val RUNTIME_REFRESH_MS = 3_000L

/**
 * 应用根：主题 + 导航事件宿主 + 后台装载配置 + 页面外壳。
 *
 * 页面立即渲染（不插加载页），配置在后台读入；装载前禁止写入，因此不会覆盖已保存设置。
 * 未连上 LSPosed 时弹出警告窗口并禁用写入（否则改动的设置无处保存）。
 * 必须提供 `LocalNavigationEventDispatcherOwner`：Miuix 弹层内部注册 NavigationBackHandler，
 * 缺少宿主会抛异常。作为根组件需显式传 parent = null。
 */
@Composable
fun App(padding: PaddingValues = PaddingValues(0.dp)) {
    val uiState = remember { AppUiState() }
    // ★ 必须用**宿主自己的**返回分发器（ComponentActivity 在 onCreate 里把它挂到 decorView 的
    //   ViewTree 上，`LocalNavigationEventDispatcherOwner` 会自动解析到它）。
    //   前提：androidx.activity ≥ 1.13.0 —— 只有它实现了 NavigationEventDispatcherOwner
    //   并用 DirectNavigationEventInput 把系统返回事件喂进 dispatcher。1.11.0 上 ambient 恒为
    //   null，会掉到下面的 fallback root，于是「按返回直接退出」（见 build.gradle.kts）。
    //
    //   早先这里是 `rememberNavigationEventDispatcherOwner(parent = null)`：按 libxposed 无关的
    //   navigationevent 文档，parent 显式为 null 会建一条**游离的 root dispatcher**，
    //   "you must use a NavigationEventInput to send it events. Otherwise, the dispatcher will be
    //   detached and will not receive events." —— 结果就是 NavDisplay 的返回处理永远收不到系统返回，
    //   事件落到 Activity 上直接把应用关掉（「无论在哪里返回都会退出」就是这么来的）。
    //
    //   只有宿主确实没提供时（非 ComponentActivity、或旧版 activity）才退回自建 root，
    //   此时返回手势不可用，但不至于崩。
    val ambientNavOwner = LocalNavigationEventDispatcherOwner.current
    val fallbackNavOwner = if (ambientNavOwner == null) {
        rememberNavigationEventDispatcherOwner(parent = null)
    } else {
        null
    }
    // 绑定状态与作用域必须在同一条时序里推进：
    // 早先 App 只把 serviceReady 置 true，作用域仍由 AppShell 每 3 秒轮询一次 ——
    // 服务在两次轮询之间绑上时，首页会先看到「已连接 + 作用域还是空」，
    // 于是先显示「模块未激活」再变绿。现在两者都由 applyServiceReady 一次写入。
    LaunchedEffect(Unit) {
        // 1) 首次绑定：绑定是异步的（Application.onCreate 里在后台线程发起），
        //    等待期间 serviceReady 保持 null，首页显示中性的「正在连接」。
        var waited = 0L
        while (!RemoteConfig.isReady && waited < BIND_GRACE_MS) {
            delay(50L)
            waited += 50L
        }
        applyServiceReady(uiState, RemoteConfig.isReady)

        // 2) 持续跟随：绑定可能稍后才完成，也可能中途断开（onServiceDied）。
        //    只读 volatile 标志，不走 binder；已连接时每 3 秒刷新作用域与注入进程。
        var lastRefresh = SystemClock.elapsedRealtime()
        while (true) {
            delay(SERVICE_POLL_MS)
            val ready = RemoteConfig.isReady
            if (ready != (uiState.serviceReady == true)) {
                applyServiceReady(uiState, ready)
                lastRefresh = SystemClock.elapsedRealtime()
                L.i("event=service_state_changed ready=$ready")
            } else if (ready && SystemClock.elapsedRealtime() - lastRefresh >= RUNTIME_REFRESH_MS) {
                refreshRuntimeState(uiState)
                lastRefresh = SystemClock.elapsedRealtime()
            }
        }
    }

    // 自动检查更新：启动时后台问一次 GitHub，发现新版本就把首页状态卡右侧的
    // 勾换成感叹号（颜色不变）。失败/无网络静默忽略，不影响任何功能。
    LaunchedEffect(Unit) {
        val release = runCatching {
            when (val result = UpdateRepository.check(BuildConfig.VERSION_NAME)) {
                is UpdateCheckResult.Available -> result.release
                is UpdateCheckResult.UpToDate -> null
            }
        }.getOrNull()
        if (release != null) {
            uiState.latestRelease = release
            uiState.updateAvailable = true
            L.i("event=update_available tag=${release.tag} current=${BuildConfig.VERSION_NAME}")
        }
    }

    CompositionLocalProvider(
        LocalNavigationEventDispatcherOwner provides (ambientNavOwner ?: fallbackNavOwner!!),
    ) {
        // 根路由是 RouteHome（首页/功能/信息三个标签在它内部），不再是功能列表。
        val backStack = remember { navBackStackOf(RouteHome) }
        AppTheme(colorMode = uiState.themeMode) {
            AppShell(
                uiState = uiState,
                backStack = backStack,
                padding = padding,
            )
        }
    }
}

/**
 * 把一次绑定结论推进到 UI 状态。
 *
 * 关键约定：`serviceReady == true` 之后，作用域必须在同一拍读出来并把
 * [AppUiState.scopeKnown] 置 true；否则首页会出现「已连接 + 作用域为空」的红色闪烁帧
 * （就是「每次进首页都先显示未连接」的根因）。
 *
 * 读操作走 IO：`getScope()` / `runningTargets` 是 binder 往返，不能占主线程。
 */
private suspend fun applyServiceReady(uiState: AppUiState, ready: Boolean) {
    // 先落总状态：断开时首页立刻转红；连接时因为 scopeKnown 还没置 true，
    // 首页显示的是中性的「正在连接」，等作用域读回来再一起变绿。
    uiState.serviceReady = ready
    if (!ready) {
        uiState.scopePackages = emptySet()
        uiState.runningTargets = emptyList()
        uiState.scopeKnown = false
        return
    }
    loadConfigInto(uiState)
    uiState.loaded = true
    refreshRuntimeState(uiState)
}

/** 只刷新作用域与注入进程；已连接时的周期刷新也走这里。 */
private suspend fun refreshRuntimeState(uiState: AppUiState) {
    val scope = withContext(Dispatchers.IO) { RemoteConfig.scope() }
    val running = withContext(Dispatchers.IO) { RemoteConfig.runningTargets() }
    uiState.scopePackages = scope
    uiState.runningTargets = running
    uiState.scopeKnown = true
}

/** 一次性把远端配置读进 UI 状态。逐键 runCatching，单键异常不影响整体。 */
private fun loadConfigInto(uiState: AppUiState) {
    val p = RemoteConfig.prefs() ?: return
    uiState.virtualKbEnabled = p.runCatching {
        getBoolean(PrefKeys.VIRTUAL_KB_ENABLED, PrefKeys.VIRTUAL_KB_ENABLED_DEFAULT)
    }.getOrDefault(PrefKeys.VIRTUAL_KB_ENABLED_DEFAULT)
    uiState.gapEnabled = p.runCatching { getBoolean(PrefKeys.GAP_ENABLED, false) }.getOrDefault(false)
    uiState.gapLand = p.runCatching { getFloat(PrefKeys.GAP_LAND, 0f) }.getOrDefault(0f)
        .takeIf { it > 0f } ?: PrefKeys.GAP_DEFAULT_LAND
    uiState.gapPort = p.runCatching { getFloat(PrefKeys.GAP_PORT, 0f) }.getOrDefault(0f)
        .takeIf { it > 0f } ?: PrefKeys.GAP_DEFAULT_PORT
    uiState.cornerEnabled = p.runCatching { getBoolean(PrefKeys.CORNER_ENABLED, false) }.getOrDefault(false)
    uiState.cornerDp = p.runCatching { getFloat(PrefKeys.CORNER_DP, 0f) }.getOrDefault(0f)
        .takeIf { it > 0f } ?: PrefKeys.CORNER_DEFAULT
    uiState.bubbleCornerDp = p.runCatching {
        getFloat(PrefKeys.BUBBLE_CORNER_DP, PrefKeys.BUBBLE_CORNER_DEFAULT)
    }.getOrDefault(PrefKeys.BUBBLE_CORNER_DEFAULT)
    uiState.marginEnabled = p.runCatching { getBoolean(PrefKeys.MARGIN_ENABLED, false) }.getOrDefault(false)
    uiState.marginHorizontalDp = p.runCatching {
        getFloat(PrefKeys.MARGIN_HORIZONTAL_DP, PrefKeys.MARGIN_HORIZONTAL_DEFAULT)
    }.getOrDefault(PrefKeys.MARGIN_HORIZONTAL_DEFAULT)

    uiState.spaceEnabled = p.runCatching { getBoolean(PrefKeys.SPACE_ENABLED, false) }.getOrDefault(false)
    uiState.spaceKeyHLand = p.runCatching { getFloat(PrefKeys.SPACE_KEY_H_LAND, PrefKeys.SPACE_KEY_H_LAND_DEFAULT) }
        .getOrDefault(PrefKeys.SPACE_KEY_H_LAND_DEFAULT)
    uiState.spaceKeyHPort = p.runCatching { getFloat(PrefKeys.SPACE_KEY_H_PORT, PrefKeys.SPACE_KEY_H_PORT_DEFAULT) }
        .getOrDefault(PrefKeys.SPACE_KEY_H_PORT_DEFAULT)
    uiState.spaceKeyHorizLand = p.runCatching {
        getFloat(PrefKeys.SPACE_KEY_HORIZ_LAND, PrefKeys.SPACE_KEY_HORIZ_LAND_DEFAULT)
    }.getOrDefault(PrefKeys.SPACE_KEY_HORIZ_LAND_DEFAULT)
    uiState.spaceKeyHorizPort = p.runCatching {
        getFloat(PrefKeys.SPACE_KEY_HORIZ_PORT, PrefKeys.SPACE_KEY_HORIZ_PORT_DEFAULT)
    }.getOrDefault(PrefKeys.SPACE_KEY_HORIZ_PORT_DEFAULT)
    uiState.spaceRowLand = p.runCatching { getFloat(PrefKeys.SPACE_ROW_LAND, PrefKeys.SPACE_ROW_LAND_DEFAULT) }
        .getOrDefault(PrefKeys.SPACE_ROW_LAND_DEFAULT)
    uiState.spaceRowPort = p.runCatching { getFloat(PrefKeys.SPACE_ROW_PORT, PrefKeys.SPACE_ROW_PORT_DEFAULT) }
        .getOrDefault(PrefKeys.SPACE_ROW_PORT_DEFAULT)

    uiState.themeMode = p.runCatching { getInt(PrefKeys.THEME_MODE, 0) }.getOrDefault(0)
        .coerceIn(0, ThemeMode.entries.size - 1)

    // ---- 悬浮候选词窗口 ----
    uiState.candidateEnabled = p.runCatching { getBoolean(PrefKeys.CANDIDATE_ENABLED, false) }
        .getOrDefault(false)
    uiState.candidateCornerDp = p.runCatching {
        getFloat(PrefKeys.CANDIDATE_CORNER_DP, PrefKeys.CANDIDATE_CORNER_DEFAULT)
    }.getOrDefault(PrefKeys.CANDIDATE_CORNER_DEFAULT)
    uiState.candidateSpacingDp = p.runCatching {
        getFloat(PrefKeys.CANDIDATE_SPACING_DP, PrefKeys.CANDIDATE_SPACING_DEFAULT)
    }.getOrDefault(PrefKeys.CANDIDATE_SPACING_DEFAULT)

    // ---- 悬浮键盘：圆角（工具栏与候选窗口共用）----
    uiState.floatBarEnabled = p.runCatching { getBoolean(PrefKeys.FLOATBAR_ENABLED, false) }
        .getOrDefault(false)
    uiState.floatBarCornerDp = p.runCatching {
        getFloat(PrefKeys.FLOATBAR_CORNER_DP, PrefKeys.FLOATBAR_CORNER_DEFAULT)
    }.getOrDefault(PrefKeys.FLOATBAR_CORNER_DEFAULT)
    uiState.floatBarCandidateCornerDp = p.runCatching {
        getFloat(
            PrefKeys.FLOATBAR_CANDIDATE_CORNER_DP,
            PrefKeys.FLOATBAR_CORNER_DEFAULT,
        )
    }.getOrDefault(PrefKeys.FLOATBAR_CORNER_DEFAULT)
    // ---- 悬浮键盘：工具栏 ----
    uiState.toolbarShadowDp = p.runCatching {
        getFloat(PrefKeys.TOOLBAR_SHADOW_DP, PrefKeys.TOOLBAR_SHADOW_DEFAULT)
    }.getOrDefault(PrefKeys.TOOLBAR_SHADOW_DEFAULT)
    uiState.toolbarButtonSpacingDp = p.runCatching {
        getFloat(PrefKeys.TOOLBAR_BUTTON_SPACING_DP, PrefKeys.TOOLBAR_BUTTON_SPACING_DEFAULT)
    }.getOrDefault(PrefKeys.TOOLBAR_BUTTON_SPACING_DEFAULT)
    uiState.toolbarVPaddingDp = p.runCatching {
        getFloat(PrefKeys.TOOLBAR_VPADDING_DP, PrefKeys.TOOLBAR_VPADDING_DEFAULT)
    }.getOrDefault(PrefKeys.TOOLBAR_VPADDING_DEFAULT)
    uiState.toolbarPaddingStartDp = p.runCatching {
        getFloat(PrefKeys.TOOLBAR_PADDING_START_DP, PrefKeys.TOOLBAR_PADDING_START_DEFAULT)
    }.getOrDefault(PrefKeys.TOOLBAR_PADDING_START_DEFAULT)
    uiState.toolbarPaddingEndDp = p.runCatching {
        getFloat(PrefKeys.TOOLBAR_PADDING_END_DP, PrefKeys.TOOLBAR_PADDING_END_DEFAULT)
    }.getOrDefault(PrefKeys.TOOLBAR_PADDING_END_DEFAULT)
    uiState.toolbarHandleOffsetStartDp = p.runCatching {
        getFloat(
            PrefKeys.TOOLBAR_HANDLE_OFFSET_START_DP,
            PrefKeys.TOOLBAR_HANDLE_OFFSET_START_DEFAULT,
        )
    }.getOrDefault(PrefKeys.TOOLBAR_HANDLE_OFFSET_START_DEFAULT)

    // ---- 悬浮键盘：候选窗口 ----
    uiState.candWinMaxWidthDp = p.runCatching {
        getFloat(PrefKeys.CAND_WIN_MAX_WIDTH_DP, PrefKeys.CAND_WIN_MAX_WIDTH_DEFAULT)
    }.getOrDefault(PrefKeys.CAND_WIN_MAX_WIDTH_DEFAULT)
    uiState.candWinHPaddingDp = p.runCatching {
        getFloat(PrefKeys.CAND_WIN_H_PADDING_DP, PrefKeys.CAND_WIN_H_PADDING_DEFAULT)
    }.getOrDefault(PrefKeys.CAND_WIN_H_PADDING_DEFAULT)
    uiState.candWinPinyinTopDp = p.runCatching {
        getFloat(PrefKeys.CAND_WIN_PINYIN_TOP_DP, PrefKeys.CAND_WIN_PINYIN_TOP_DEFAULT)
    }.getOrDefault(PrefKeys.CAND_WIN_PINYIN_TOP_DEFAULT)
    uiState.candWinPinyinBottomDp = p.runCatching {
        getFloat(PrefKeys.CAND_WIN_PINYIN_BOTTOM_DP, PrefKeys.CAND_WIN_PINYIN_BOTTOM_DEFAULT)
    }.getOrDefault(PrefKeys.CAND_WIN_PINYIN_BOTTOM_DEFAULT)
    uiState.candWinShadowDp = p.runCatching {
        getFloat(PrefKeys.CAND_WIN_SHADOW_DP, PrefKeys.CAND_WIN_SHADOW_DEFAULT)
    }.getOrDefault(PrefKeys.CAND_WIN_SHADOW_DEFAULT)
    uiState.candWinSpacingDp = p.runCatching {
        getFloat(PrefKeys.CAND_WIN_SPACING_DP, PrefKeys.CAND_WIN_SPACING_DEFAULT)
    }.getOrDefault(PrefKeys.CAND_WIN_SPACING_DEFAULT)
    uiState.candWinRowPaddingDp = p.runCatching {
        getFloat(PrefKeys.CAND_WIN_ROW_PADDING_DP, PrefKeys.CAND_WIN_ROW_PADDING_DEFAULT)
    }.getOrDefault(PrefKeys.CAND_WIN_ROW_PADDING_DEFAULT)
    uiState.candWinCandFontDp = p.runCatching {
        getFloat(PrefKeys.CAND_WIN_CAND_FONT_DP, PrefKeys.CAND_WIN_CAND_FONT_DEFAULT)
    }.getOrDefault(PrefKeys.CAND_WIN_CAND_FONT_DEFAULT)

    // ---- 悬浮候选窗口：字号覆盖（独立开关）----
    uiState.candFontEnabled = p.runCatching { getBoolean(PrefKeys.CAND_FONT_ENABLED, false) }
        .getOrDefault(false)
    uiState.candWinNumberFontDp = p.runCatching {
        getFloat(PrefKeys.CAND_WIN_NUMBER_FONT_DP, PrefKeys.CAND_WIN_NUMBER_FONT_DEFAULT)
    }.getOrDefault(PrefKeys.CAND_WIN_NUMBER_FONT_DEFAULT)
    uiState.candWinPinyinFontDp = p.runCatching {
        getFloat(PrefKeys.CAND_WIN_PINYIN_FONT_DP, PrefKeys.CAND_WIN_PINYIN_FONT_DEFAULT)
    }.getOrDefault(PrefKeys.CAND_WIN_PINYIN_FONT_DEFAULT)

    // ---- 悬浮键盘：描边宽度 ----
    uiState.toolbarBorderWidthDp = p.runCatching {
        getFloat(PrefKeys.TOOLBAR_BORDER_WIDTH_DP, PrefKeys.BORDER_WIDTH_DEFAULT)
    }.getOrDefault(PrefKeys.BORDER_WIDTH_DEFAULT)
    uiState.candWinBorderWidthDp = p.runCatching {
        getFloat(PrefKeys.CAND_WIN_BORDER_WIDTH_DP, PrefKeys.BORDER_WIDTH_DEFAULT)
    }.getOrDefault(PrefKeys.BORDER_WIDTH_DEFAULT)

    // ---- 悬浮键盘：解锁最大尺寸 ----
    uiState.floatKbUnlock = p.runCatching { getBoolean(PrefKeys.FLOAT_KB_UNLOCK, false) }
        .getOrDefault(false)
    uiState.floatKbMaxScale = p.runCatching {
        getFloat(PrefKeys.FLOAT_KB_MAX_SCALE, PrefKeys.FLOAT_KB_MAX_SCALE_DEFAULT)
    }.getOrDefault(PrefKeys.FLOAT_KB_MAX_SCALE_DEFAULT)

    // ---- 光标主题（默认关闭：所有功能都要用户显式打开）----
    uiState.cursorEnabled = p.runCatching { getBoolean(PrefKeys.CURSOR_ENABLED, false) }
        .getOrDefault(false)

    // ---- 平板动画修复（总开关默认关闭）----
    uiState.parallelEnabled = p.runCatching { getBoolean(PrefKeys.PARALLEL_ENABLED, false) }
        .getOrDefault(false)

    // ---- 平行窗口动画（所有开关默认关闭）----
    uiState.embeddingEnabled = p.runCatching { getBoolean(PrefKeys.EMBEDDING_ENABLED, false) }
        .getOrDefault(false)
    uiState.embeddingFolmeDisable = p.runCatching {
        getBoolean(PrefKeys.EMBEDDING_FOLME_DISABLE, false)
    }.getOrDefault(false)
    uiState.embeddingMergeDisable = p.runCatching {
        getBoolean(PrefKeys.EMBEDDING_MERGE_DISABLE, false)
    }.getOrDefault(false)
    uiState.embeddingJumpCutDisable = p.runCatching {
        getBoolean(PrefKeys.EMBEDDING_JUMPCUT_DISABLE, false)
    }.getOrDefault(false)
    uiState.embeddingRatioEnabled = p.runCatching {
        getBoolean(PrefKeys.EMBEDDING_RATIO_ENABLED, false)
    }.getOrDefault(false)
    uiState.embeddingRatioApps = p.runCatching {
        getString(PrefKeys.EMBEDDING_RATIO_APPS, "")
    }.getOrNull().orEmpty()
    uiState.embeddingRatioMin = p.runCatching {
        getFloat(PrefKeys.EMBEDDING_RATIO_MIN, 0.35f)
    }.getOrDefault(0.35f)
    uiState.embeddingRatioMax = p.runCatching {
        getFloat(PrefKeys.EMBEDDING_RATIO_MAX, 0.65f)
    }.getOrDefault(0.65f)

    // ---- 一镜到底（默认关闭）----
    uiState.hyperViewScaleEnabled = p.runCatching {
        getBoolean(PrefKeys.HYPER_VIEW_SCALE_ENABLED, false)
    }.getOrDefault(false)

    // ---- 小窗控制器（所有功能开关默认关闭）----
    uiState.captionEnabled = p.runCatching {
        getBoolean(PrefKeys.CAPTION_ENABLED, false)
    }.getOrDefault(false)
    uiState.captionCloseAsMinus = p.runCatching {
        getBoolean(PrefKeys.CAPTION_CLOSE_AS_MINUS, false)
    }.getOrDefault(false)
    uiState.captionForceClose = p.runCatching {
        getBoolean(PrefKeys.CAPTION_FORCE_CLOSE, false)
    }.getOrDefault(false)
    uiState.captionButtonHidden = p.runCatching {
        getString(PrefKeys.CAPTION_BUTTON_HIDDEN, "")
    }.getOrNull().orEmpty()
    uiState.captionButtonOrder = p.runCatching {
        getString(PrefKeys.CAPTION_BUTTON_ORDER, PrefKeys.CAPTION_BUTTON_DEFAULT_ORDER)
    }.getOrNull().orEmpty().ifBlank { PrefKeys.CAPTION_BUTTON_DEFAULT_ORDER }
    uiState.captionHideCurrentState = p.runCatching {
        getBoolean(PrefKeys.CAPTION_HIDE_CURRENT_STATE, false)
    }.getOrDefault(false)
    uiState.captionAlwaysNewWindow = p.runCatching {
        getBoolean(PrefKeys.CAPTION_ALWAYS_NEW_WINDOW, false)
    }.getOrDefault(false)
    uiState.captionNewWindowWhitelist = p.runCatching {
        getBoolean(
            PrefKeys.CAPTION_NEW_WINDOW_WHITELIST,
            PrefKeys.CAPTION_NEW_WINDOW_WHITELIST_DEFAULT,
        )
    }.getOrDefault(PrefKeys.CAPTION_NEW_WINDOW_WHITELIST_DEFAULT)
    uiState.captionNewWindowApps = p.runCatching {
        getString(PrefKeys.CAPTION_NEW_WINDOW_APPS, "")
    }.getOrNull().orEmpty()
    uiState.captionHideDots = p.runCatching {
        getBoolean(PrefKeys.CAPTION_HIDE_DOTS, false)
    }.getOrDefault(false)

    // ---- 右键菜单（默认关闭）----
    uiState.appMenuEnabled = p.runCatching { getBoolean(PrefKeys.APPMENU_ENABLED, false) }
        .getOrDefault(false)
    uiState.appMenuIcons = p.runCatching {
        getBoolean(PrefKeys.APPMENU_ICONS, PrefKeys.APPMENU_ICONS_DEFAULT)
    }.getOrDefault(PrefKeys.APPMENU_ICONS_DEFAULT)

    // ---- 系统桌面：解锁平板负一屏（默认关）----
    uiState.homeUnlockEnabled = p.runCatching {
        getBoolean(PrefKeys.HOME_UNLOCK_ENABLED, PrefKeys.HOME_UNLOCK_ENABLED_DEFAULT)
    }.getOrDefault(PrefKeys.HOME_UNLOCK_ENABLED_DEFAULT)
    uiState.homeEntryEnabled = p.runCatching {
        getBoolean(PrefKeys.HOME_ENTRY_ENABLED, PrefKeys.HOME_ENTRY_ENABLED_DEFAULT)
    }.getOrDefault(PrefKeys.HOME_ENTRY_ENABLED_DEFAULT)
    uiState.homeOptimizeEnabled = p.runCatching {
        getBoolean(PrefKeys.HOME_OPTIMIZE_ENABLED, PrefKeys.HOME_OPTIMIZE_ENABLED_DEFAULT)
    }.getOrDefault(PrefKeys.HOME_OPTIMIZE_ENABLED_DEFAULT)
    uiState.homeStackEnabled = p.runCatching {
        getBoolean(PrefKeys.HOME_STACK_ENABLED, PrefKeys.HOME_STACK_ENABLED_DEFAULT)
    }.getOrDefault(PrefKeys.HOME_STACK_ENABLED_DEFAULT)
    uiState.homeShortcutEntryEnabled = p.runCatching {
        getBoolean(
            PrefKeys.HOME_SHORTCUT_ENTRY_ENABLED,
            PrefKeys.HOME_SHORTCUT_ENTRY_ENABLED_DEFAULT,
        )
    }.getOrDefault(PrefKeys.HOME_SHORTCUT_ENTRY_ENABLED_DEFAULT)
    uiState.homeAssistantLayoutFit = p.runCatching {
        getBoolean(
            PrefKeys.HOME_ASSISTANT_LAYOUT_FIT,
            PrefKeys.HOME_ASSISTANT_LAYOUT_FIT_DEFAULT,
        )
    }.getOrDefault(PrefKeys.HOME_ASSISTANT_LAYOUT_FIT_DEFAULT)
    uiState.homePhoneWidgetsEnabled = p.runCatching {
        getBoolean(
            PrefKeys.HOME_PHONE_WIDGETS_ENABLED,
            PrefKeys.HOME_PHONE_WIDGETS_ENABLED_DEFAULT,
        )
    }.getOrDefault(PrefKeys.HOME_PHONE_WIDGETS_ENABLED_DEFAULT)
    uiState.homeDockRecentCount = p.runCatching {
        getInt(PrefKeys.HOME_DOCK_RECENT_COUNT, PrefKeys.HOME_DOCK_RECENT_DEFAULT)
    }.getOrDefault(PrefKeys.HOME_DOCK_RECENT_DEFAULT)
        .coerceIn(PrefKeys.HOME_DOCK_RECENT_MIN, PrefKeys.HOME_DOCK_RECENT_MAX)
    uiState.homeDockRecentEnabled = p.runCatching {
        getBoolean(
            PrefKeys.HOME_DOCK_RECENT_ENABLED,
            PrefKeys.HOME_DOCK_RECENT_ENABLED_DEFAULT,
        )
    }.getOrDefault(PrefKeys.HOME_DOCK_RECENT_ENABLED_DEFAULT)
    uiState.homeDockWindowsStyleEnabled = p.runCatching {
        getBoolean(
            PrefKeys.HOME_DOCK_WINDOWS_STYLE_ENABLED,
            PrefKeys.HOME_DOCK_WINDOWS_STYLE_ENABLED_DEFAULT,
        )
    }.getOrDefault(PrefKeys.HOME_DOCK_WINDOWS_STYLE_ENABLED_DEFAULT)
    uiState.widgetZoomPercent = p.runCatching {
        getFloat(PrefKeys.HOME_WIDGET_ZOOM_PERCENT, PrefKeys.HOME_WIDGET_ZOOM_DEFAULT)
    }.getOrDefault(PrefKeys.HOME_WIDGET_ZOOM_DEFAULT)
        .coerceIn(PrefKeys.HOME_WIDGET_ZOOM_MIN, PrefKeys.HOME_WIDGET_ZOOM_MAX)

    // ---- 文件管理器键鼠（默认全关）----
    uiState.fileMgrEnabled = p.runCatching {
        getBoolean(PrefKeys.FILEMGR_ENABLED, PrefKeys.FILEMGR_ENABLED_DEFAULT)
    }.getOrDefault(PrefKeys.FILEMGR_ENABLED_DEFAULT)

    // ---- 带壳截图（默认关）----
    uiState.screenshotShellEnabled = p.runCatching {
        getBoolean(
            PrefKeys.SCREENSHOT_SHELL_ENABLED,
            PrefKeys.SCREENSHOT_SHELL_ENABLED_DEFAULT,
        )
    }.getOrDefault(PrefKeys.SCREENSHOT_SHELL_ENABLED_DEFAULT)
    uiState.screenshotShellColor = p.runCatching {
        getInt(PrefKeys.SCREENSHOT_SHELL_COLOR, PrefKeys.SCREENSHOT_SHELL_COLOR_DEFAULT)
    }.getOrDefault(PrefKeys.SCREENSHOT_SHELL_COLOR_DEFAULT)
    val knownMenuKeys = PrefKeys.FILEMGR_MENU_ALL_KEYS
    uiState.fileMgrMenuItems = p.runCatching {
        getString(PrefKeys.FILEMGR_MENU_ITEMS, PrefKeys.FILEMGR_MENU_ITEMS_DEFAULT)
    }.getOrNull().orEmpty().ifEmpty { PrefKeys.FILEMGR_MENU_ITEMS_DEFAULT }
        .split(",").filter { it.isNotBlank() && it in knownMenuKeys }.joinToString(",")
    uiState.fileMgrMenuOrder = p.runCatching {
        getString(PrefKeys.FILEMGR_MENU_ORDER, PrefKeys.FILEMGR_MENU_ORDER_DEFAULT)
    }.getOrNull().orEmpty().ifBlank { PrefKeys.FILEMGR_MENU_ORDER_DEFAULT }
        .split(",").filter { it.isNotBlank() && it in knownMenuKeys }.joinToString(",")
    uiState.fileMgrRightClick = p.runCatching {
        getBoolean(PrefKeys.FILEMGR_RIGHT_CLICK, PrefKeys.FILEMGR_SUB_DEFAULT)
    }.getOrDefault(PrefKeys.FILEMGR_SUB_DEFAULT)
    uiState.fileMgrModifierSelect = p.runCatching {
        getBoolean(PrefKeys.FILEMGR_MODIFIER_SELECT, PrefKeys.FILEMGR_SUB_DEFAULT)
    }.getOrDefault(PrefKeys.FILEMGR_SUB_DEFAULT)
    uiState.fileMgrHover = p.runCatching {
        getBoolean(PrefKeys.FILEMGR_HOVER, PrefKeys.FILEMGR_SUB_DEFAULT)
    }.getOrDefault(PrefKeys.FILEMGR_SUB_DEFAULT)
    uiState.fileMgrMenuIcons = p.runCatching {
        getBoolean(PrefKeys.FILEMGR_MENU_ICONS, PrefKeys.FILEMGR_MENU_ICONS_DEFAULT)
    }.getOrDefault(PrefKeys.FILEMGR_MENU_ICONS_DEFAULT)
    uiState.appMenuApps = p.runCatching { getString(PrefKeys.APPMENU_APPS, "") }
        .getOrNull().orEmpty()

    // ---- 随手写（默认关闭：实验功能，不改变输入法默认行为）----
    uiState.stylusEnabled = p.runCatching { getBoolean(PrefKeys.STYLUS_ENABLED, false) }
        .getOrDefault(false)
    uiState.stylusWhitelist = p.runCatching { getBoolean(PrefKeys.STYLUS_WHITELIST, false) }
        .getOrDefault(false)

    // ---- 笔迹样式 ----
    uiState.stylusInkColor = p.runCatching {
        getInt(PrefKeys.STYLUS_INK_COLOR, PrefKeys.STYLUS_INK_COLOR_DEFAULT)
    }.getOrDefault(PrefKeys.STYLUS_INK_COLOR_DEFAULT)
    uiState.stylusInkWidthPx = p.runCatching {
        getFloat(PrefKeys.STYLUS_INK_WIDTH_PX, PrefKeys.STYLUS_INK_WIDTH_DEFAULT)
    }.getOrDefault(PrefKeys.STYLUS_INK_WIDTH_DEFAULT)
    uiState.stylusGestureEnabled = p.runCatching {
        getBoolean(PrefKeys.STYLUS_GESTURE_ENABLED, false)
    }.getOrDefault(false)
}
