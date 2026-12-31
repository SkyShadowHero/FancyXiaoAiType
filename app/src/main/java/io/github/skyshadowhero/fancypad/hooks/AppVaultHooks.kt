package io.github.skyshadowhero.fancypad.hooks

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.drawable.ColorDrawable
import android.util.DisplayMetrics
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import io.github.libxposed.api.XposedInterface
import io.github.skyshadowhero.fancypad.L
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * FancyPad ·「智能助理」（`com.miui.personalassistant`，负一屏）小部件网格修复。
 *
 * ## 平板横屏网格为什么缩成手机大小
 *
 * 宿主的 `CellConfig.b(Context, DeviceAdapter)` 用
 *
 * ```
 * contentWidth = displayWidth * Resources.getFloat(pa_content_width_ratio)
 * cellWidth    = (contentWidth - 2 * pa_home_content_width_padding_horizontal) / 4
 * ```
 *
 * 计算 4 列网格。平板横屏命中的 `sw676dp-land` 把 `pa_content_width_ratio` 设成
 * **0.375**（本机 2136px → 内容宽 801px → cell 197px），于是 2x2 小部件只有 394px，
 * 看起来就是手机上的 1 格。这里在宿主算完之后按「平板端负一屏优化」开关重算：
 *
 * - 按桌面的「小部件缩放」设置（默认 100%，可调小或放大）重算网格宽度与格子尺寸；
 * - 负一屏内把平板被减半的卡片 span 恢复成原始规格（2x2 保持 2x2）；
 * - 添加到桌面时按桌面格子归一化：4x1→2x1、2x1→1x1，其余沿用宿主减半后的
 *   span；只有宽高比不变时才同步 configSpan（快捷功能 2x2→1x1），
 *   4x1→2x1、2x1→1x1 保留原 configSpan，避免宿主切成另一种小部件。
 *
 * 所有值都必须重启智能助理进程后才会完全生效（布局/卡片只在创建时读这些值）。
 *
 * ## 版本容错
 *
 * `CellConfig` 等混淆类在不同版本会改名/改包（89/91 与 95/97 为两套映射，
 * 输入法侧还会变成默认包类）；这里按方法签名、实体类型与候选类多重匹配，
 * 找不到就放弃本次 Hook，不向宿主抛异常。已适配 25.41.89.00 ~ 25.41.97.00。
 */
class AppVaultHooks(private val module: XposedInterface) {

    private companion object {
        const val CELL_CONFIG_CLASS = "i6.a"
        const val ASSISTANT_PACKAGE = "com.miui.personalassistant"
        /** 100% 缩放对应的屏幕短边占比（内部基准，不在界面展示）。 */
        const val BASE_GRID_WIDTH_RATIO = 0.45f
        const val PICKER_UTIL_PKG = "com.miui.personalassistant.picker.util."
        const val ITEM_INFO_CLASS = "com.miui.personalassistant.widget.entity.ItemInfo"
        const val SERVICE_WIDGET_FACTORY_CLASS =
            "com.miui.personalassistant.service.servicedelivery.a"
        const val DRAG_STACK_CLASS =
            "com.miui.personalassistant.homepage.cell.drag.v"
        const val BOTTOM_SHEET_BEHAVIOR_CLASS = "miuix.bottomsheet.BottomSheetBehavior"
        const val ANCHOR_BOTTOM_SHEET_BEHAVIOR_CLASS =
            "miuix.bottomsheet.AnchorBottomSheetBehavior"
        /** 选择器弹层手机版基准宽度（dp），宿主平板资源仍是这个值。 */
        const val PICKER_PHONE_STYLE_WIDTH_DP = 420f
        /** 平板选择器弹层目标宽度（dp）。 */
        const val PICKER_TABLET_SHEET_WIDTH_DP = 662f
        /** 编辑小部件底部 sheet 预览目标宽度占窗口宽度的比例。 */
        const val EDIT_PREVIEW_WIDTH_RATIO = 0.45f
        /** 编辑小部件底部 sheet 预览目标高度占窗口高度的比例上限。 */
        const val EDIT_PREVIEW_MAX_HEIGHT_RATIO = 0.30f
        const val EDIT_APPWIDGET_FRAGMENT_CLASS =
            "com.miui.personalassistant.widget.edit.EditAppWidgetFragment"
        const val MAML_EDIT_FRAGMENT_CLASS =
            "com.miui.personalassistant.maml.edit.MamlEditFragment"
        const val PICKER_HOME_ACTIVITY_CLASS =
            "com.miui.personalassistant.picker.business.home.pages.PickerHomeActivity"
        const val PICKER_FILTER_FRAGMENT_CLASS =
            "com.miui.personalassistant.picker.business.filter.PickerFilterFragment"
        const val DRAG_HELPER_CLASS = "o9.b"
        const val PHONE_DEVICE_ADAPTER_CLASS =
            "com.miui.personalassistant.device.PhoneDeviceAdapter"
        const val DEVICE_ADAPTER_CLASS =
            "com.miui.personalassistant.device.DeviceAdapter"
        const val ASSISTANT_OVERLAY_WINDOW_CLASS =
            "com.miui.personalassistant.core.overlay.AssistantOverlayWindow"
        const val ASSIST_CONTENT_VIEW_CLASS =
            "com.miui.personalassistant.core.view.AssistContentView"
        const val SLIDING_PANE_STATE_MANAGER_CLASS =
            "com.miui.launcher.overlay.server.pane.SlidingPaneStateManager"
        const val DEVICE_UTIL_CLASS = "com.miui.personalassistant.utils.s"
        const val PICKER_NAV_FRAGMENT_CLASS =
            "com.miui.personalassistant.picker.business.list.menu.PickerNavFragment"
        const val PICKER_NAV_ADAPTER_CLASS =
            "com.miui.personalassistant.picker.business.list.adapter.PickerNavAdapter"
        const val PICKER_NAV_VIEW_MODEL_CLASS =
            "com.miui.personalassistant.picker.business.list.viewmodel.PickerNavViewModel"
        const val PICKER_NAV_CONTENT_CLASS =
            "com.miui.personalassistant.picker.business.list.bean.PickerNavContent"
        const val PICKER_NAV_EXPAND_CONTENT_CLASS =
            "com.miui.personalassistant.picker.business.list.bean.PickerNavExpandContent"
        const val PICKER_HOME_FRAGMENT_CLASS =
            "com.miui.personalassistant.picker.business.home.pages.PickerHomeFragment"
        const val BASIC_PAGING_LIST_FRAGMENT_CLASS =
            "com.miui.personalassistant.picker.core.page.BasicPagingListFragment"
        const val PICKER_HOME_RECOMMEND_FRAGMENT_CLASS =
            "com.miui.personalassistant.picker.business.home.pages.PickerHomeRecommendFragment"
        const val PICKER_MAIN_VIEW_MODEL_CLASS =
            "com.miui.personalassistant.picker.business.home.viewmodel.PickerMainViewModel"
        const val PICKER_SERVICE_DIRECT_FRAGMENT_CLASS =
            "com.miui.personalassistant.picker.business.home.pages.PickerHomeServiceDirectFragment"
        /** 导航栏条目类型：-2=推荐，-4=快捷功能（service direct）。 */
        const val NAV_ITEM_TYPE_RECOMMEND = -2
        const val NAV_ITEM_TYPE_SHORTCUT = -4
        const val SERVICE_DELIVERY_CAPABILITY_CLASS =
            "com.miui.personalassistant.service.servicedelivery.repository.ServiceDeliveryCapability"
        const val CARD_LIST_PAGE_REQUEST_CLASS = "s9.b"
        const val NET_COMMON_PARAMS_CLASS =
            "com.miui.personalassistant.network.util.a"
        const val DISPLAY_CARD_MANAGER_CLASS = "z8.b"
        const val DEFAULT_DISPLAY_TRANSFORMER_CLASS =
            "com.miui.personalassistant.picker.core.display.transform.DefaultDisplayTransformer"
        const val QUICK_FUNCTION_CARD_TYPE = 16
        const val BASIC_REQUEST_CLASS =
            "com.miui.personalassistant.picker.repository.base.BasicRequest"
        /** 手机版小部件请求伪装用的手机型号（Xiaomi 13）。 */
        const val PHONE_EMULATED_MODEL = "2211133C"
        const val PHONE_EMULATED_DEVICE = "ishtar"
        const val PAGING_SPAN_SIZE_LOOKUP_CLASS =
            $$"com.miui.personalassistant.picker.core.page.BasicPagingListFragment$d"
        const val SEARCH_LAYOUT_CLASS =
            "com.miui.personalassistant.picker.views.SearchLayout"
        const val FILTER_LAYOUT_CLASS =
            "com.miui.personalassistant.picker.views.filter.FilterLayout"
        const val PICKER_SEARCH_CENTER_ADAPTER_CLASS =
            "com.miui.personalassistant.picker.business.search.adapter.PickerSearchCenterAdapter"
    }

    @Volatile
    private var installed = false

    /** 标记当前线程正在构造「快捷功能」页请求，供网络拦截器替换 terminal。 */
    private val shortcutPageRequest = ThreadLocal<Boolean>()

    /** 标记当前线程正在构造手机版小部件请求，供网络拦截器替换 terminal。 */
    private val phoneWidgetRequest = ThreadLocal<Boolean>()

    @Volatile
    private var cachedPadCheck: Method? = null

    @Volatile
    private var lastNavSearchTopMargin = -1

    @Volatile
    private var lastNavSearchFitted = ""

    private val centeredNavContainers = Collections.synchronizedMap(WeakHashMap<View, Boolean>())

    private class CellFields(
        val cellWidth: Field,
        val cellHeight: Field,
        val contentWidth: Field,
    )

    private class SpanFields(
        val spanX: Field,
        val spanY: Field,
        val configSpanX: Field,
        val configSpanY: Field,
    )

    @Volatile
    private var cellFields: CellFields? = null

    @Volatile
    private var cellInitMethod: Method? = null

    @Volatile
    private var spanFields: SpanFields? = null

    @Volatile
    private var floatingWidthField: Field? = null

    @Volatile
    private var heightRatioField: Field? = null

    @Volatile
    private var lastApplied = ""

    private val resizedParents = Collections.synchronizedMap(WeakHashMap<Any, Boolean>())

    private val previewOrigSizes = Collections.synchronizedMap(WeakHashMap<Any, Pair<Int, Int>>())

    /** 当前活跃的小部件选择器 Activity/Fragment 实例。 */
    private val activePickers = Collections.synchronizedMap(WeakHashMap<Any, Boolean>())

    /** 宿主 picker 的 openSource：1=负一屏，2=桌面，3=其他；-1=未知（按负一屏处理）。 */
    @Volatile
    private var pickerOpenSource: Int = -1

    /** 记录 ItemInfo 被我们放大前的宿主原始 span，供「添加到桌面」时还原。 */
    private val hostSpans = Collections.synchronizedMap(WeakHashMap<Any, Pair<Int, Int>>())

    /** 记录 ItemInfo 的原始 configSpan，桌面归一化后仍可还原到负一屏规格。 */
    private val originalConfigSpans = Collections.synchronizedMap(WeakHashMap<Any, Pair<Int, Int>>())

    private val padLastOrientation = WeakHashMap<Any, Int>()
    private val padLastScreenSize = WeakHashMap<Any, Int>()

    /** 热重载后重新安装用：放掉幂等守卫。 */
    fun resetInstalled() {
        installed = false
    }

    /**
     * 在 com.miui.personalassistant 进程里安装 Hook。可重复调用。
     * @return true 表示至少一个 Hook 已安装
     */
    fun install(cl: ClassLoader): Boolean {
        if (installed) return true
        var ok = 0
        val installedHooks = mutableListOf<String>()
        val failedHooks = mutableListOf<String>()
        fun markInstalled(name: String) {
            ok++
            installedHooks.add(name)
        }
        fun markFailed(name: String) {
            failedHooks.add(name)
        }

        // 1) 网格尺寸：宿主每次初始化 CellConfig 后重算 cellWidth / contentWidth。
        runCatching {
            val cellCls = cl.loadClass(CELL_CONFIG_CLASS)
            val fields = resolveCellFields(cellCls) ?: error("CellConfig fields not found")
            cellFields = fields
            val deviceAdapterCls = cl.loadClass(DEVICE_ADAPTER_CLASS)
            val init = cellCls.declaredMethods.firstOrNull {
                it.name == "b" && Modifier.isStatic(it.modifiers) && it.parameterCount == 2 &&
                    it.parameterTypes[0] == Context::class.java &&
                    it.parameterTypes[1].isAssignableFrom(deviceAdapterCls)
            } ?: cellCls.declaredMethods.firstOrNull {
                Modifier.isStatic(it.modifiers) && it.parameterCount == 2 &&
                    it.parameterTypes[0] == Context::class.java &&
                    it.parameterTypes[1].isAssignableFrom(deviceAdapterCls)
            } ?: error("CellConfig.b(Context, DeviceAdapter) not found")
            cellInitMethod = init
            module.hook(init)
                .setId("appvault_cell_config")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        HookPrefs.refreshAppVault(module)
                        val ctx = chain.getArg(0) as? Context
                        if (HookPrefs.homeOptimizeEnabled() &&
                            ctx != null &&
                            !isPickerContext(ctx) &&
                            isNegativeScreenContext()
                        ) {
                            applyGridFix(ctx, chain.getArg(1), fields)
                        }
                    }.onFailure { L.e("event=appvault_cell_config_failed", it) }
                    result
                }
            markInstalled("CellConfig")
            L.i("event=appvault_hook_installed target=CellConfig")
        }.onFailure {
            markFailed("CellConfig")
            L.e("event=appvault_cell_config_hook_failed", it)
        }

        // 2) 关键修复：平板下宿主把卡片 span 减半（2x2 → 1x1、4x2 → 2x1）。
        //    这里在 CardSpanUtil.a 之后记录原始宿主 span；仅在选择器未激活且非桌面上下文时
        //    把 configSpan 恢复回 span，避免选择器预览卡片在 2 列布局下被提前放大错位。
        runCatching {
            val itemCls = cl.loadClass(ITEM_INFO_CLASS)
            val fields = SpanFields(
                itemCls.getField("spanX"),
                itemCls.getField("spanY"),
                itemCls.getField("configSpanX"),
                itemCls.getField("configSpanY"),
            )
            spanFields = fields
            val setSpan = resolveCardSpanMethod(cl, itemCls)
                ?: error("CardSpanUtil.a(ItemInfo, int) not found")
            module.hook(setSpan)
                .setId("appvault_card_span")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        HookPrefs.refreshAppVault(module)
                        val optimize = HookPrefs.homeOptimizeEnabled()
                        val phoneWidgets = HookPrefs.homePhoneWidgetsEnabled()
                        if (optimize || phoneWidgets) {
                            val info = chain.getArg(0)
                            if (info != null) {
                                recordHostSpan(info, fields)
                                if (optimize && AppVaultLogic.shouldInflateSpanOnBind(
                                        isPickerActive(),
                                        pickerOpenSource,
                                    )
                                ) {
                                    restoreSpans(info, fields)
                                }
                            }
                        }
                    }.onFailure { L.e("event=appvault_card_span_failed", it) }
                    result
                }
            markInstalled("CardSpanUtil")
            L.i("event=appvault_hook_installed target=CardSpanUtil")
        }.onFailure {
            markFailed("CardSpanUtil")
            L.e("event=appvault_card_span_hook_failed", it)
        }

        // 3) 服务卡片走 AppWidgetFactoryImpl.create，同样把 2x2 写成 1x1；
        //    仅对非选择器（负一屏 overlay）视图恢复成 2x2。
        runCatching {
            val fields = spanFields ?: error("ItemInfo span fields unavailable")
            val factoryCls = cl.loadClass(SERVICE_WIDGET_FACTORY_CLASS)
            val create = factoryCls.declaredMethods.firstOrNull {
                it.name == "create" && !Modifier.isStatic(it.modifiers) && it.parameterCount == 1
            } ?: error("AppWidgetFactoryImpl.create not found")
            module.hook(create)
                .setId("appvault_service_widget_span")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        HookPrefs.refreshAppVault(module)
                        val optimize = HookPrefs.homeOptimizeEnabled()
                        val phoneWidgets = HookPrefs.homePhoneWidgetsEnabled()
                        if ((optimize || phoneWidgets) && result != null) {
                            val view = result as? View
                            if (view == null || !isPickerContext(view.context)) {
                                val tag = result.javaClass.getMethod("getTag").invoke(result)
                                if (tag != null) {
                                    recordHostSpan(tag, fields)
                                    if (optimize && isNegativeScreenContext()) {
                                        restoreSpans(tag, fields)
                                    }
                                }
                            }
                        }
                    }.onFailure { L.e("event=appvault_service_widget_span_failed", it) }
                    result
                }
            markInstalled("AppWidgetFactoryImpl")
            L.i("event=appvault_hook_installed target=AppWidgetFactoryImpl")
        }.onFailure {
            markFailed("AppWidgetFactoryImpl")
            L.e("event=appvault_service_widget_span_hook_failed", it)
        }

        // 4) 平板默认禁用拖拽堆叠：DragStackController 的 c=false。开关打开时把它
        //    改回 true，让拖到同类小部件上时可以创建/加入堆叠。
        runCatching {
            val dragCls = resolveDragStackClass(cl)
                ?: error("DragStackController class not found")
            val enabled = dragCls.getDeclaredField("c").apply { isAccessible = true }
            val ctor = dragCls.getDeclaredConstructor()
            module.hook(ctor)
                .setId("appvault_drag_stack")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        HookPrefs.refreshAppVault(module)
                        if (HookPrefs.homeStackEnabled()) {
                            val self = chain.thisObject
                            if (!enabled.getBoolean(self)) {
                                enabled.setBoolean(self, true)
                                L.i("event=appvault_stack_unlocked")
                            }
                        }
                    }.onFailure { L.e("event=appvault_stack_unlock_failed", it) }
                    result
                }
            markInstalled("DragStackController")
            L.i("event=appvault_hook_installed target=DragStackController")
        }.onFailure {
            markFailed("DragStackController")
            L.e("event=appvault_drag_stack_hook_failed", it)
        }

        // 5) 手机版智能助理把浮动底部弹层的宽度写死为 392dp；这样在平板上
        //    2 列小部件卡片会挤出可见区域。开关打开时动态定位宽度字段并改为平板设计宽度；
        //    高度比例仅对设置/编辑弹层生效，绝不套用到小部件选择器。
        if (hookBottomSheetFit(cl)) {
            markInstalled("BottomSheetBehavior")
        } else {
            markFailed("BottomSheetBehavior")
        }

        // 6) 编辑页顶部预览缩到 50%（幂等），并把预览占位高度一起减半，把空间让给滚动区。
        val appWidgetPreviewOk = hookPreviewResize(
            cl,
            EDIT_APPWIDGET_FRAGMENT_CLASS,
            resolveEditAppWidgetPreviewMethod(cl),
            "appvault_preview_appwidget",
        )
        if (appWidgetPreviewOk) markInstalled("EditAppWidgetPreview") else markFailed("EditAppWidgetPreview")

        val mamlPreviewOk = hookPreviewResize(
            cl,
            MAML_EDIT_FRAGMENT_CLASS,
            resolveMamlPreviewMethod(cl),
            "appvault_preview_maml",
        )
        if (mamlPreviewOk) markInstalled("MamlEditPreview") else markFailed("MamlEditPreview")

        // 7) 负一屏作用域隔离：记录 picker 活跃状态与来源；添加/替换小部件时按目标决定
        //    是否恢复 span，添加到桌面则还原宿主原始 span，保证桌面布局不被放大。
        if (hookPickerScope(cl)) markInstalled("PickerScope") else markFailed("PickerScope")

        // 8) 手机版智能助理跑在平板上时，PhoneDeviceAdapter 不处理横竖屏旋转
        //    （只会强制把所有配置改回竖屏）。这里在平板旋转后重算网格、通知内容视图
        //    重新布局，并重新应用滑出进度，避免空白和负一屏整体偏到右侧。
        if (hookPadOrientation(cl)) markInstalled("PadOrientation") else markFailed("PadOrientation")

        // 9) 「快捷功能」（1x1 快捷卡片）入口：宿主只给折叠屏加导航入口、只给非平板
        //    创建内容页，平板的小部件选择器里因此完全没有这一项。开关打开时补回来，
        //    放在「推荐」下面。
        if (hookShortcutEntry(cl)) markInstalled("ShortcutEntry") else markFailed("ShortcutEntry")

        // 9.1) 解锁手机版小部件：仅改写网络请求环境（terminal=phone），不改布局或卡片数据。
        if (hookPhoneWidgets(cl)) markInstalled("PhoneWidgets") else markFailed("PhoneWidgets")

        // 9.2) 手机版推荐页：开关打开时推荐页改用手机单列布局，并跳过平板边距与旋转重排。
        if (hookPhoneRecommendPage(cl)) markInstalled("PhoneRecommendPage") else markFailed("PhoneRecommendPage")

        // 10) 修复平板 sw854dp 落入 sw845dp 非平板资源桶导致选择器宽度变成 392dp、
        //     density 被放大 1.25 倍的问题：重写 Activity smallestScreenWidthDp 到 sw761dp。
        if (hookPickerTabletBucket(cl)) markInstalled("PickerTabletBucket") else markFailed("PickerTabletBucket")

        // 11) 夹紧 DensityScaleUtil.b(float) 的放大系数，避免选择器内容超出屏幕。
        if (hookPickerDensityScale(cl)) markInstalled("PickerDensityScale") else markFailed("PickerDensityScale")

        // 12) 修正添加小部件界面左侧搜索栏在 sw679dp+ 桶下 topMargin=4dp 导致偏高的问题。
        if (hookPickerNavSearchMargin(cl)) markInstalled("PickerNavSearchMargin") else markFailed("PickerNavSearchMargin")

        // 13) 平板端左侧已显示应用列表，禁止右侧推荐页底部重复追加手机端应用列表。
        if (hookPickerSuppressBottomAppList(cl)) {
            markInstalled("PickerNoBottomAppList")
        } else {
            markFailed("PickerNoBottomAppList")
        }

        // 14) 修复平板端双列卡片边距、2x1 误合并、预览图拉伸与横幅溢出。
        if (hookPickerPadCardLayout(cl)) {
            markInstalled("PickerPadCardLayout")
        } else {
            markFailed("PickerPadCardLayout")
        }

        // 15) 对齐平板端搜索界面顶部搜索栏、左侧搜索结果/搜索中心排版，以及右侧筛选栏宽度。
        if (hookPickerSearchLayout(cl)) {
            markInstalled("PickerSearchLayout")
        } else {
            markFailed("PickerSearchLayout")
        }

        // 16) 编辑小部件底部 sheet 的预览尺寸：窗口密度被 MIUI autodensity 压低后，
        //     宿主按 dp 取的预览在宽 sheet 里只占约 14% 宽。开关打开时把编辑预览
        //     （仅 EditMaml/EditAppWidget 的 z11=true 取值路径）放大到窗口宽 45%、
        //     高度不超过窗口高 30%。
        if (hookEditPreviewCardSize(cl)) {
            markInstalled("EditPreviewCardSize")
        } else {
            markFailed("EditPreviewCardSize")
        }

        // 17) 付费小部件未购买时的兜底：详情页 checkIsBought 未购买会经
        //     ActivityResultLauncher 跳主题商店 miui.thememanager.BuyWidget，
        //     平板主题商店没有该 Activity，直接 ActivityNotFoundException 闪退。
        //     开关打开时捕获后改为弹窗说明。
        if (hookPaidWidgetBuyFallback(cl)) {
            markInstalled("PaidWidgetBuyFallback")
        } else {
            markFailed("PaidWidgetBuyFallback")
        }

        if (ok > 0) installed = true
        L.i(
            "event=appvault_install_done hooks=$ok " +
                "installed=[${installedHooks.joinToString(",")}] " +
                "failed=[${failedHooks.joinToString(",")}]",
        )
        return ok > 0
    }

    private fun recordHostSpan(info: Any, fields: SpanFields) {
        if (!hostSpans.containsKey(info)) {
            hostSpans[info] = fields.spanX.getInt(info) to fields.spanY.getInt(info)
        }
        if (!originalConfigSpans.containsKey(info)) {
            originalConfigSpans[info] =
                fields.configSpanX.getInt(info) to fields.configSpanY.getInt(info)
        }
    }

    /** 平板把 span 减半；把 configSpan（原声明规格）恢复回 span。 */
    private fun restoreSpans(info: Any, fields: SpanFields) {
        recordHostSpan(info, fields)
        val config = originalConfigSpans[info]
            ?: (fields.configSpanX.getInt(info) to fields.configSpanY.getInt(info))
        val restored = AppVaultLogic.computeRestoredSpan(
            config.first,
            config.second,
        ) ?: return
        fields.spanX.setInt(info, restored.first)
        fields.spanY.setInt(info, restored.second)
        fields.configSpanX.setInt(info, restored.first)
        fields.configSpanY.setInt(info, restored.second)
    }

    /**
     * 桌面添加：按桌面格子归一化 span 与 configSpan。
     *
     * 除 4x1→2x1、2x1→1x1 外，其余沿用宿主已经减半的 span；只有宽高比不变时
     * 才把 configSpan 同步成最终桌面 span（如 2x2→1x1 的快捷功能卡片），
     * 4x1→2x1、2x1→1x1 保持原 configSpan 以维持小部件比例/样式。
     */
    private fun restoreHostSpans(info: Any, fields: SpanFields) {
        recordHostSpan(info, fields)
        val host = hostSpans[info] ?: return
        val config = originalConfigSpans[info]
            ?: (fields.configSpanX.getInt(info) to fields.configSpanY.getInt(info))
        val desktop = AppVaultLogic.computeDesktopSpan(
            configSpanX = config.first,
            configSpanY = config.second,
            hostSpanX = host.first,
            hostSpanY = host.second,
        ) ?: return
        L.i(
            "event=appvault_desktop_span config=${config.first}x${config.second} " +
                "host=${host.first}x${host.second} target=${desktop.first}x${desktop.second} " +
                "type=${info.javaClass.simpleName} syncConfig=${shouldSyncDesktopConfigSpan(
                    info, config, desktop,
                )}",
        )
        fields.spanX.setInt(info, desktop.first)
        fields.spanY.setInt(info, desktop.second)
        if (shouldSyncDesktopConfigSpan(info, config, desktop)) {
            fields.configSpanX.setInt(info, desktop.first)
            fields.configSpanY.setInt(info, desktop.second)
        }
    }

    /**
     * 只有 AppWidgetItemInfo（快捷功能服务卡片等）才允许把 2x2 的 configSpan
     * 同步成 1x1。普通 MAML 小部件不改 configSpan：它的 intent 里还带着原始
     * mamlConfigSpan，强行同步会让宿主切到另一种样式/布局。
     */
    private fun shouldSyncDesktopConfigSpan(
        info: Any,
        config: Pair<Int, Int>,
        desktop: Pair<Int, Int>,
    ): Boolean = info.javaClass.name.endsWith("AppWidgetItemInfo") &&
        config.first == 2 && config.second == 2 &&
        desktop.first == 1 && desktop.second == 1

    private fun isPickerActive(): Boolean =
        synchronized(activePickers) { activePickers.isNotEmpty() }

    private fun unwrapActivityClassName(context: Context?): String? {
        var current = context
        var hops = 0
        while (current != null && hops < 16) {
            if (current is Activity) return current.javaClass.name
            current = if (current is ContextWrapper) current.baseContext else null
            hops++
        }
        return null
    }

    private fun isPickerContext(context: Context?): Boolean =
        AppVaultLogic.classifySheetKind(unwrapActivityClassName(context)) ==
            AppVaultLogic.SheetKind.PICKER

    /**
     * 当前是否在负一屏上下文：除明确从桌面打开（openSource=2）外都应用放大。
     * 其他入口（openSource=3）可能同时提供「添加到负一屏/桌面」，最终按实际
     * 添加目标（addWidget / 拖拽的 destination）再决定是否还原宿主原始 span。
     */
    private fun isNegativeScreenContext(): Boolean = pickerOpenSource != 2

    private fun resolveCellFields(cls: Class<*>): CellFields? {
        // 运行时字段名是 a/b/c/d/e/f/g（jadx 会把前几个重命名成 f22765a 之类的
        // 伪名，不能按那个名字反射）。过滤掉 float 后，4 个 static int 按声明顺序正好是：
        // a=cellWidth、b=cellHeight、f=cellPadding、g=contentWidth。
        val staticInts = cls.declaredFields.filter {
            Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType
        }
        if (staticInts.size < 4) return null
        val byName = staticInts.associateBy { it.name }
        val w = (byName["a"] ?: staticInts[0]).apply { isAccessible = true }
        val h = (byName["b"] ?: staticInts[1]).apply { isAccessible = true }
        val content = (byName["g"] ?: staticInts[3]).apply { isAccessible = true }
        if (w === h || w === content || h === content) {
            return null
        }
        return CellFields(w, h, content)
    }

    private fun hookBottomSheetFit(cl: ClassLoader): Boolean {
        return runCatching {
            // 新版智能助理新增 miuix.bottomsheet.AnchorBottomSheetBehavior（不是
            // BottomSheetBehavior 的子类），旧版只有 BottomSheetBehavior；两类都 Hook，
            // 测量方法也按签名特征查找，避免混淆名/参数变化导致失效。
            val behaviorClasses = listOf(
                BOTTOM_SHEET_BEHAVIOR_CLASS,
                ANCHOR_BOTTOM_SHEET_BEHAVIOR_CLASS,
            ).mapNotNull { name ->
                runCatching { cl.loadClass(name) }.getOrNull()
            }.distinct()
            if (behaviorClasses.isEmpty()) error("BottomSheetBehavior classes not found")
            var hookedAny = 0

            for (behaviorCls in behaviorClasses) {
                runCatching {
                    val ctor = behaviorCls.getDeclaredConstructor(
                        Context::class.java,
                        android.util.AttributeSet::class.java,
                    )
                    module.hook(ctor)
                        .setId("appvault_sheet_width_${behaviorCls.simpleName}")
                        .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                        .intercept { chain ->
                            val result = chain.proceed()
                            runCatching {
                                val ctx = chain.getArg(0) as? Context
                                if (ctx != null) {
                                    applyBottomSheetFit(chain.thisObject, ctx)
                                }
                            }.onFailure { L.e("event=appvault_sheet_width_failed", it) }
                            result
                        }
                    hookedAny++
                }.onFailure {
                    L.w("event=appvault_sheet_ctor_failed cls=${behaviorCls.name}")
                }

                runCatching {
                    val measure = behaviorCls.declaredMethods.firstOrNull { m ->
                        m.returnType == Boolean::class.javaPrimitiveType &&
                            m.parameterCount in 5..6 &&
                            m.parameterTypes[0].name ==
                            "androidx.coordinatorlayout.widget.CoordinatorLayout" &&
                            View::class.java.isAssignableFrom(m.parameterTypes[1])
                    } ?: error("${behaviorCls.name} measure method not found")
                    module.hook(measure)
                        .setId("appvault_sheet_measure_${behaviorCls.simpleName}")
                        .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                        .intercept { chain ->
                            val child = chain.getArg(1) as? View
                            val ctx = child?.context
                            if (ctx != null) {
                                runCatching {
                                    applyBottomSheetFit(chain.thisObject, ctx, child)
                                }.onFailure { L.e("event=appvault_sheet_measure_failed", it) }
                                runCatching { preAdjustEditSheetHeight(child) }
                                    .onFailure { L.e("event=appvault_sheet_pre_adjust_failed", it) }
                            }
                            val result = chain.proceed()
                            if (ctx != null && child != null) {
                                runCatching { enforceSheetWidth(child, ctx) }
                                    .onFailure { L.e("event=appvault_sheet_enforce_failed", it) }
                                runCatching { enforceSheetContentHeight(child, ctx) }
                                    .onFailure { L.e("event=appvault_sheet_content_height_failed", it) }
                                runCatching { harmonizeSheetHandleBackground(child, ctx) }
                                    .onFailure { L.e("event=appvault_sheet_handle_failed", it) }
                            }
                            result
                        }
                    hookedAny++
                    L.i(
                        "event=appvault_hook_installed " +
                            "target=${behaviorCls.name}#${measure.name}",
                    )
                }.onFailure {
                    L.w("event=appvault_sheet_measure_hook_failed cls=${behaviorCls.name}")
                }
            }

            if (hookedAny == 0) error("No BottomSheetBehavior entry points hooked")
            L.i("event=appvault_hook_installed target=BottomSheetBehavior")
            true
        }.getOrElse {
            L.e("event=appvault_sheet_width_hook_failed", it)
            false
        }
    }

    private fun applyBottomSheetFit(self: Any?, ctx: Context, sheetView: View? = null) {
        if (self == null) return
        HookPrefs.refreshAppVault(module)
        val fitEnabled = HookPrefs.homeAssistantLayoutFit()
        val activityName = unwrapActivityClassName(ctx)
        val sheetKind = AppVaultLogic.classifySheetKind(activityName)
        val res = ctx.resources
        if (!fitEnabled) return
        if (res.configuration.smallestScreenWidthDp < 600) return
        if (!AppVaultLogic.shouldWidenSheet(sheetKind)) return

        // 「更换小部件」页在宽屏上会被宿主当成锚定在 widget 旁的 Popup 弹窗
        // （宽屏 + 有 anchor 时 behavior 自动进 popup 模式：宽度写死 392dp、位置
        // 跟随 anchor 浮动、下方留一大片空白；本模块加宽后还会溢出屏幕）。
        // 适配开关打开时强制切回 Bottom 模式，与负一屏小部件选择器同款底部 sheet。
        if (AppVaultLogic.isReplaceWidgetSheet(activityName)) {
            forceBottomSheetMode(self)
        }

        val targetId = res.getIdentifier(
            "pa_layout_picker_activity_content_width",
            "dimen",
            ASSISTANT_PACKAGE,
        )
        if (targetId == 0) return
        val density = res.displayMetrics.density
        val phoneStyleWidth = (PICKER_PHONE_STYLE_WIDTH_DP * density).roundToInt()
        val rawTargetWidth = res.getDimensionPixelSize(targetId)
        val tabletPickerWidth = (PICKER_TABLET_SHEET_WIDTH_DP * density).roundToInt()
        val isPickerSheet = activityName?.contains("Picker", ignoreCase = true) == true
        // 宿主平板资源里的 picker 宽度仍是手机版 392~420dp 时，放宽到平板宽度。
        val targetWidth = if (!isPickerSheet || rawTargetWidth > phoneStyleWidth) {
            rawTargetWidth
        } else {
            tabletPickerWidth
        }
        val screenWidth = res.displayMetrics.widthPixels

        val phoneWidthId = res.getIdentifier(
            "miuix_bottom_sheet_floating_width",
            "dimen",
            ASSISTANT_PACKAGE,
        )
        val expectedPhoneWidth = if (phoneWidthId != 0) {
            runCatching { res.getDimensionPixelSize(phoneWidthId) }.getOrDefault(0)
        } else {
            (392f * density).roundToInt()
        }

        L.sampled("sheet_fit_probe") {
            "event=appvault_sheet_fit_probe kind=$sheetKind act=$activityName " +
                "rawTarget=$rawTargetWidth target=$targetWidth " +
                "expectedPhone=$expectedPhoneWidth view=${sheetView?.javaClass?.simpleName}"
        }

        for (widthField in resolveFloatingWidthFields(self, res, expectedPhoneWidth)) {
            val currentWidth = widthField.getInt(self)
            val newWidth = AppVaultLogic.computeSheetWidth(
                currentWidthPx = currentWidth,
                targetWidthPx = targetWidth,
                screenWidthPx = screenWidth,
            )
            if (newWidth != null) {
                widthField.setInt(self, newWidth)
                L.i("event=appvault_sheet_width kind=$sheetKind field=${widthField.name} width=$newWidth")
            }
        }

        // 仅在编辑/设置弹层对齐高度比例，绝不套用到小部件选择器。
        if (!AppVaultLogic.shouldFitSettingsSheetHeight(sheetKind, isPickerActive())) return
        val contentHeightId = res.getIdentifier(
            "pa_setting_fragment_height",
            "dimen",
            ASSISTANT_PACKAGE,
        )
        if (contentHeightId == 0) return
        val ratioField = resolveHeightRatioField(self, res) ?: return
        val currentRatio = ratioField.getFloat(self)
        if (currentRatio !in 0.5f..1.0f) return
        val contentHeight = res.getDimensionPixelSize(contentHeightId)
        val screenHeight = res.displayMetrics.heightPixels
        val targetRatio = AppVaultLogic.computeSettingsSheetHeightRatio(
            currentRatio = currentRatio,
            contentHeightPx = contentHeight,
            screenHeightPx = screenHeight,
        ) ?: return
        ratioField.setFloat(self, targetRatio)
        L.i("event=appvault_sheet_height kind=$sheetKind ratio=$targetRatio")
    }

    /**
     * 首次测量「之前」收紧编辑页预览容器与内容高度：宿主把预览容器写死 350dp、
     * 内容容器写死全高，展开动画会先按全高走、等测量后才被缩小，看起来是
     * 「先全高再闪现」。这里用上次缓存的预览卡实际高度（editPreviewCardCache）
     * 提前把预览容器收紧到卡高 + 上下各 24dp，并把省出的高度从内容容器里扣掉，
     * 使第一帧就是最终高度；首次打开无缓存时由测量后的兜底逻辑修正（仅一次）。
     */
    private fun preAdjustEditSheetHeight(sheetView: View) {
        if (!HookPrefs.homeAssistantLayoutFit()) return
        if (sheetView.resources.configuration.smallestScreenWidthDp < 600) return
        val activityName = unwrapActivityClassName(sheetView.context) ?: return
        if (!AppVaultLogic.isReplaceWidgetSheet(activityName)) return
        val res = sheetView.resources
        val contentId = res.getIdentifier("content_container", "id", ASSISTANT_PACKAGE)
        val parentId = res.getIdentifier("mamlContainerParent", "id", ASSISTANT_PACKAGE)
        if (contentId == 0 || parentId == 0) return
        val content = sheetView.findViewById<View>(contentId) ?: return
        val previewParent = content.findViewById<View>(parentId) ?: return
        val contentLp = content.layoutParams ?: return
        val previewLp = previewParent.layoutParams ?: return
        val cache = editPreviewCardCache ?: return
        val cardHeight = cache.third.takeIf {
            abs(it - res.displayMetrics.density) < 0.01f
        }?.let { cache.second } ?: return
        if (cardHeight <= 0) return
        val compact = cardHeight + (48f * res.displayMetrics.density).roundToInt()
        if (previewLp.height <= compact) return
        val freed = previewLp.height - compact
        previewLp.height = compact
        if (contentLp.height > 0) {
            contentLp.height = (contentLp.height - freed).coerceAtLeast(compact)
        }
        L.sampled("edit_preview_pre") {
            "event=appvault_edit_preview_pre act=$activityName freed=$freed " +
                "compact=$compact contentH=${contentLp.height}"
        }
    }

    /**
     * 「更换/编辑小部件」底部 sheet 的高度只取内容高度：宿主在 Bottom 模式下会把
     * 弹层拉到接近整屏（full-height expanded），这里按内容容器自身的固定高度重新
     * 测量 sheet，避免出现大片空白/超出屏幕。
     *
     * AnchorBottomSheetView 在内容外还有拖拽把手和底部 100dp 的 extra_space_height_view
     * （Bottom 模式下其中一部分落在屏幕外），所以 sheet 总高 = 内容高度 + 这两段
     * chrome，只按内容高度测量会把内容裁掉一截。
     */
    private fun enforceSheetContentHeight(view: View, ctx: Context) {
        if (!HookPrefs.homeAssistantLayoutFit()) return
        if (ctx.resources.configuration.smallestScreenWidthDp < 600) return
        val activityName = unwrapActivityClassName(ctx) ?: return
        if (!AppVaultLogic.isReplaceWidgetSheet(activityName)) return
        val res = ctx.resources
        val contentId = res.getIdentifier(
            "content_container",
            "id",
            ASSISTANT_PACKAGE,
        )
        if (contentId == 0) return
        val content = view.findViewById<View>(contentId) ?: return
        var desiredContentHeight = content.layoutParams?.height ?: 0
        if (desiredContentHeight <= 0) return
        desiredContentHeight = ensureEditScrollRoom(view, content, desiredContentHeight)
        val desiredHeight = desiredContentHeight + sheetChromeHeight(view, res)
        val width = view.measuredWidth
        if (width <= 0 || view.measuredHeight == desiredHeight) return
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(desiredHeight, View.MeasureSpec.EXACTLY),
        )
        L.sampled("sheet_content_height") {
            "event=appvault_sheet_content_height act=$activityName " +
                "contentH=$desiredContentHeight sheetH=$desiredHeight width=$width"
        }
    }

    /**
     * 消除底部 sheet 顶部拉条一行的白色异常背景：弹层自身背景是纯白
     * （miuix_bottom_sheet_default_bg_color_light），而内容区由 BasicFragment
     * 包裹层（pa_picker_basic_fragment_content 的 picker_fragment_body）自带
     * 灰色背景，于是拉条容器那一行露出弹层白底，与下方内容形成一条色差。
     * 这里从内容区取第一个不透明 ColorDrawable 的颜色，把拉条容器染成同色；
     * 顶部圆角由 AnchorBottomSheetView 的 clip path 保证，深色模式同样适用。
     */
    private fun harmonizeSheetHandleBackground(view: View, ctx: Context) {
        if (!HookPrefs.homeAssistantLayoutFit()) return
        if (ctx.resources.configuration.smallestScreenWidthDp < 600) return
        val activityName = unwrapActivityClassName(ctx) ?: return
        if (!AppVaultLogic.isReplaceWidgetSheet(activityName)) return
        val res = ctx.resources
        val handleId = res.getIdentifier(
            "drag_handle_container_view",
            "id",
            ASSISTANT_PACKAGE,
        )
        if (handleId == 0) return
        val handle = view.findViewById<View>(handleId) ?: return
        if (handle.background != null) return
        val contentId = res.getIdentifier(
            "content_container",
            "id",
            ASSISTANT_PACKAGE,
        )
        if (contentId == 0) return
        val content = view.findViewById<View>(contentId) ?: return
        val color = findOpaqueBackgroundColor(content) ?: return
        handle.setBackgroundColor(color)
        L.sampled("sheet_handle_bg") {
            "event=appvault_sheet_handle_bg act=$activityName " +
                "color=#${Integer.toHexString(color)}"
        }
    }

    /** 广度优先找内容区里第一个不透明纯色背景的颜色。 */
    private fun findOpaqueBackgroundColor(root: View): Int? {
        val queue = ArrayDeque<View>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val v = queue.removeFirst()
            val bg = v.background
            if (bg is ColorDrawable && bg.alpha == 255) {
                return bg.color
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    queue.add(v.getChildAt(i))
                }
            }
        }
        return null
    }

    /**
     * 编辑小部件页的预览区高度随窗口密度缩放（350dp），而宿主把内容容器高度
     * 固定写死：窗口密度较高（直启路径 2.75）时预览区占约 966px，其中预览卡
     * 只占三分之一，上下大片空白，滚动区又被压得极小。这里做两件事：
     * 1. 把预览容器收紧到「预览卡实际高度 + 上下各 24dp」，消除异常空白；
     * 2. 保证最小滚动区（收紧后预览区高度的 0.62 倍）：预览省出的空间优先给
     *    滚动区，仍有不足时整体放大内容容器并限制在屏幕内。
     * 仅对含预览区（mamlContainerParent）的编辑页生效，更换小部件列表页不受影响。
     */
    private fun ensureEditScrollRoom(view: View, content: View, contentHeight: Int): Int {
        val res = content.resources
        val parentId = res.getIdentifier("mamlContainerParent", "id", ASSISTANT_PACKAGE)
        val scrollId = res.getIdentifier("scrollViewParent", "id", ASSISTANT_PACKAGE)
        if (parentId == 0 || scrollId == 0) return contentHeight
        val previewParent = content.findViewById<View>(parentId) ?: return contentHeight
        val scroll = content.findViewById<View>(scrollId) ?: return contentHeight
        val density = res.displayMetrics.density
        // 收紧预览容器：只保留预览卡实际高度加上下各 24dp 呼吸空间。
        var freed = 0
        val previewLp = previewParent.layoutParams
        val cardId = res.getIdentifier("mamlContainer", "id", ASSISTANT_PACKAGE)
        val cardHeight = cardId.takeIf { it != 0 }
            ?.let { content.findViewById<View>(it)?.measuredHeight }
            ?.takeIf { it > 0 }
        if (previewLp != null && cardHeight != null) {
            val compact = cardHeight + (48f * density).roundToInt()
            if (previewLp.height > compact) {
                freed = previewLp.height - compact
                previewLp.height = compact
                view.forceLayout()
            }
        }
        val previewHeight = previewLp?.height?.takeIf { it > 0 }
            ?: previewParent.measuredHeight.coerceAtLeast(0)
        val scrollMin = (previewHeight * 0.62f).roundToInt()
        // 预览收紧省出的空间会自动落到滚动区（ConstraintLayout 弹性约束）。
        val scrollAfter = scroll.measuredHeight + freed
        var grown = contentHeight - freed
        if (scrollMin > 0 && scrollAfter < scrollMin) {
            grown = (contentHeight + scrollMin - scrollAfter)
                .coerceAtMost(res.displayMetrics.heightPixels - 140)
        }
        if (grown != contentHeight) {
            content.layoutParams.height = grown
        }
        if (freed > 0 || grown != contentHeight) {
            L.sampled("edit_scroll_room") {
                "event=appvault_edit_scroll_room content=$contentHeight->$grown " +
                    "previewFreed=$freed previewH=$previewHeight " +
                    "scroll=${scroll.measuredHeight} min=$scrollMin"
            }
        }
        return grown
    }

    /** 弹层里内容之外的固定高度：拖拽把手 + 底部 extra_space 占位。 */
    private fun sheetChromeHeight(view: View, res: Resources): Int {
        var total = 0
        for (name in arrayOf(
            "drag_handle_container_view",
            "extra_space_height_view",
        )) {
            val id = res.getIdentifier(name, "id", ASSISTANT_PACKAGE)
            if (id == 0) continue
            val chrome = view.findViewById<View>(id) ?: continue
            if (chrome.visibility == View.GONE) continue
            total += chrome.measuredHeight.coerceAtLeast(0)
        }
        return total
    }

    /** 测量完成后若弹层仍被宿主压成手机宽度，按目标宽度强制重新测量一次。 */
    private fun enforceSheetWidth(view: View, ctx: Context) {
        if (!HookPrefs.homeAssistantLayoutFit()) return
        if (ctx.resources.configuration.smallestScreenWidthDp < 600) return
        val activityName = unwrapActivityClassName(ctx)
        val sheetKind = AppVaultLogic.classifySheetKind(activityName)
        if (!AppVaultLogic.shouldWidenSheet(sheetKind)) return
        val current = view.measuredWidth
        val screenWidth = ctx.resources.displayMetrics.widthPixels
        if (current <= 0 || current >= screenWidth) return
        val targetWidth = resolveSheetTargetWidth(ctx)
        if (targetWidth <= current) return
        val clamped = targetWidth.coerceAtMost((screenWidth * 0.92f).roundToInt())
        val height = view.measuredHeight
        if (clamped <= current || height <= 0) return
        view.measure(
            View.MeasureSpec.makeMeasureSpec(clamped, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        L.sampled("sheet_enforce_probe") {
            "event=appvault_sheet_enforce kind=$sheetKind act=$activityName " +
                "from=$current to=${view.measuredWidth}"
        }
    }

    private fun resolveSheetTargetWidth(ctx: Context): Int {
        val res = ctx.resources
        val density = res.displayMetrics.density
        val phoneStyleWidth = (PICKER_PHONE_STYLE_WIDTH_DP * density).roundToInt()
        val tabletPickerWidth = (PICKER_TABLET_SHEET_WIDTH_DP * density).roundToInt()
        val targetId = res.getIdentifier(
            "pa_layout_picker_activity_content_width",
            "dimen",
            ASSISTANT_PACKAGE,
        )
        val rawTargetWidth = if (targetId != 0) {
            runCatching { res.getDimensionPixelSize(targetId) }.getOrDefault(0)
        } else {
            0
        }
        return if (rawTargetWidth > phoneStyleWidth) rawTargetWidth else tabletPickerWidth
    }

    @Volatile
    private var bottomSheetModeField: Field? = null

    @Volatile
    private var sheetFullHeightField: Field? = null

    /**
     * 把「更换小部件」弹层从宿主 Popup 模式切回 Bottom 模式。
     *
     * 宿主 AnchorBottomSheetBehavior 的 `Y`（模式配置：0=自动、1=底部、2=弹窗）在
     * 宽屏且设了 anchor 时自动进 popup 模式；`buildAndShowSheet` 还会把 Y 显式写回
     * 0，所以要在每次测量回调里（onMeasure 判定模式之前）重新压成 1。
     * 字段名是混淆后的单字母 `Y`，找不到时仅记日志、不影响其余适配。
     */
    private fun forceBottomSheetMode(self: Any) {
        runCatching {
            var field = bottomSheetModeField
            if (field == null || field.declaringClass != self.javaClass) {
                field = self.javaClass.getDeclaredField("Y").apply { isAccessible = true }
                bottomSheetModeField = field
            }
            if (field.getInt(self) != 1) {
                field.setInt(self, 1)
                L.i("event=appvault_sheet_mode_force_bottom cls=${self.javaClass.simpleName}")
            }
            // 宿主在 buildAndShowSheet 里把 h0（全高展开标记）置 true，Bottom 模式下
            // 会把弹层强行拉到接近整屏高（超过屏幕、顶部错位）。关掉它，让弹层高度
            // 保持宿主给的内容高度。
            var fullHeight = sheetFullHeightField
            if (fullHeight == null || fullHeight.declaringClass != self.javaClass) {
                fullHeight = self.javaClass.getDeclaredField("h0").apply { isAccessible = true }
                sheetFullHeightField = fullHeight
            }
            if (fullHeight.getBoolean(self)) {
                fullHeight.setBoolean(self, false)
                L.i("event=appvault_sheet_full_height_off")
            }
        }.onFailure {
            L.e("event=appvault_sheet_mode_force_bottom_failed", it)
        }
    }

    /**
     * 宽度字段随版本/混淆改名（旧版 f26604e0，新版 f27638d0；高度字段 f27642f0）。
     * 改为按「字段值 ≈ 宿主弹层宽度资源」特征匹配，不再依赖具体字段名。
     */
    private fun resolveFloatingWidthFields(
        self: Any,
        res: Resources,
        expectedPhoneWidth: Int,
    ): List<Field> {
        val density = res.displayMetrics.density
        fun dimenPx(name: String, fallbackDp: Float): Int {
            val id = res.getIdentifier(name, "dimen", ASSISTANT_PACKAGE)
            val px = if (id != 0) {
                runCatching { res.getDimensionPixelSize(id) }.getOrDefault(0)
            } else {
                0
            }
            return if (px > 0) px else (fallbackDp * density).roundToInt()
        }
        val floatingWidth = dimenPx("miuix_bottom_sheet_floating_width", 546f)
        val floatingHeight = dimenPx("miuix_bottom_sheet_floating_height", 636f)
        val maxWidth = dimenPx("miuix_bottom_sheet_default_max_width", 850f)
        val maxLandscapeWidth =
            dimenPx("miuix_bottom_sheet_default_max_landscape_width", 546f)
        val known = listOf(
            floatingWidth,
            maxWidth,
            maxLandscapeWidth,
            expectedPhoneWidth,
        ).filter { it > 0 && abs(it - floatingHeight) > 2 }.toSet()
        val result = mutableListOf<Field>()
        var c: Class<*>? = self.javaClass
        while (c != null && c.name != "java.lang.Object") {
            for (f in c.declaredFields) {
                if (!Modifier.isStatic(f.modifiers) &&
                    f.type == Int::class.javaPrimitiveType
                ) {
                    val matches = runCatching {
                        f.isAccessible = true
                        val v = f.getInt(self)
                        known.any { abs(v - it) <= 2 }
                    }.getOrDefault(false)
                    if (matches && f !in result) result.add(f)
                }
            }
            c = c.superclass
        }
        return result
    }

    /**
     * 高度比例字段名同样随版本变化（旧版 j0/g0，新版 f27642f0）。先按
     * 「紧跟在高度值 int 字段后的 0.2~1.0 float 字段」定位，再回退旧字段名。
     */
    private fun resolveHeightRatioField(self: Any, res: Resources): Field? {
        val cls = self.javaClass
        val heightId = res.getIdentifier(
            "miuix_bottom_sheet_floating_height",
            "dimen",
            ASSISTANT_PACKAGE,
        )
        val floatingHeightPx = if (heightId != 0) {
            runCatching { res.getDimensionPixelSize(heightId) }.getOrDefault(0)
        } else {
            0
        }
        if (floatingHeightPx > 0) {
            val fields = cls.declaredFields
            var heightIdx = -1
            fields.forEachIndexed { i, f ->
                if (heightIdx < 0 && !Modifier.isStatic(f.modifiers) &&
                    f.type == Int::class.javaPrimitiveType
                ) {
                    val matches = runCatching {
                        f.isAccessible = true
                        abs(f.getInt(self) - floatingHeightPx) <= 2
                    }.getOrDefault(false)
                    if (matches) heightIdx = i
                }
            }
            if (heightIdx >= 0) {
                for (i in heightIdx + 1 until fields.size) {
                    val f = fields[i]
                    if (!Modifier.isStatic(f.modifiers) &&
                        f.type == Float::class.javaPrimitiveType
                    ) {
                        f.isAccessible = true
                        val value = runCatching { f.getFloat(self) }.getOrDefault(-1f)
                        if (value in 0.2f..1.0f) return f
                    }
                }
            }
        }
        val legacy = findFieldInHierarchy(cls, "j0")
            ?: findFieldInHierarchy(cls, "g0")
            ?: return null
        if (legacy.type != Float::class.javaPrimitiveType) return null
        legacy.isAccessible = true
        return legacy
    }

    private fun resolveCardSpanMethod(cl: ClassLoader, itemCls: Class<*>): Method? {
        val pkg = "com.miui.personalassistant.picker.util."
        val candidates = (listOf("g", "f") + ('a'..'z').map { it.toString() }).distinct()
        for (suffix in candidates) {
            val cls = runCatching { cl.loadClass("$pkg$suffix") }.getOrNull() ?: continue
            val m = cls.declaredMethods.firstOrNull {
                it.name == "a" && Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 2 &&
                    it.parameterTypes[0] == itemCls &&
                    it.parameterTypes[1] == Int::class.javaPrimitiveType
            } ?: continue
            return m
        }
        return null
    }

    /**
     * 某些卡片类在不同智能助理版本里换了短混淆名（例如 DoubleColumnCard:
     * 89/91=r8.r，95/97=r8.s）。按字段/方法参数/泛型父类里的实体类型名定位，
     * 不依赖单版本的类名。
     */
    private fun resolveEntityClass(
        cl: ClassLoader,
        candidates: List<String>,
        entityMarker: String,
        require: (Class<*>) -> Boolean = { true },
    ): Class<*>? {
        for (name in candidates) {
            val cls = runCatching { cl.loadClass(name) }.getOrNull() ?: continue
            val hasMarker = runCatching {
                cls.declaredFields.any { it.type.name.endsWith(entityMarker) } ||
                    cls.declaredMethods.any { m ->
                        m.parameterTypes.any { it.name.endsWith(entityMarker) } ||
                            m.returnType.name.endsWith(entityMarker)
                    } ||
                    cls.genericSuperclass?.typeName?.contains(entityMarker) == true
            }.getOrDefault(false)
            if (hasMarker && runCatching { require(cls) }.getOrDefault(false)) return cls
        }
        return null
    }

    /** 先按「有 onViewHolderCreated(View) + 指定方法」在候选类里挑委托类。 */
    private fun resolveDelegateClass(
        cl: ClassLoader,
        candidates: List<String>,
        methodName: String,
        methodParamCount: Int,
    ): Class<*>? {
        for (name in candidates) {
            val cls = runCatching { cl.loadClass(name) }.getOrNull() ?: continue
            val ok = runCatching {
                cls.declaredMethods.any {
                    it.name == "onViewHolderCreated" && it.parameterCount == 1 &&
                        it.parameterTypes[0] == View::class.java
                } && cls.declaredMethods.any {
                    it.name == methodName && it.parameterCount == methodParamCount
                }
            }.getOrDefault(false)
            if (ok) return cls
        }
        return null
    }

    /**
     * CardSizeProvider.a(Context,int,boolean,boolean,int) -> kotlin.Pair。
     *
     * 类名随版本变化：89/91 在 picker.util.e，95/97 在 picker.util.f，因此按方法签名扫描。
     */
    private fun resolveCardSizeProviderMethod(cl: ClassLoader): Method? {
        val candidates = (listOf("e", "f") + ('a'..'z').map { it.toString() }).distinct()
        for (suffix in candidates) {
            val cls = runCatching { cl.loadClass("$PICKER_UTIL_PKG$suffix") }.getOrNull() ?: continue
            val m = cls.declaredMethods.firstOrNull {
                Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 5 &&
                    it.parameterTypes[0] == Context::class.java &&
                    it.parameterTypes[1] == Int::class.javaPrimitiveType &&
                    it.parameterTypes[2] == Boolean::class.javaPrimitiveType &&
                    it.parameterTypes[3] == Boolean::class.javaPrimitiveType &&
                    it.parameterTypes[4] == Int::class.javaPrimitiveType &&
                    it.returnType.name == "kotlin.Pair"
            } ?: continue
            return m
        }
        return null
    }

    private fun resolveDragStackClass(cl: ClassLoader): Class<*>? {
        val pkg = "com.miui.personalassistant.homepage.cell.drag."
        val candidates = (listOf("x", "v") + ('a'..'z').map { it.toString() }).distinct()
        for (suffix in candidates) {
            val cls = runCatching { cl.loadClass("$pkg$suffix") }.getOrNull() ?: continue
            val hasNoArgCtor = runCatching { cls.getDeclaredConstructor() }.isSuccess
            if (!hasNoArgCtor) continue
            val instFields = cls.declaredFields.filter { !Modifier.isStatic(it.modifiers) }
            if (instFields.size != 3) continue
            val fieldA = instFields.firstOrNull { it.name == "a" && it.type == Boolean::class.javaPrimitiveType }
            val fieldC = instFields.firstOrNull {
                it.name == "c" && it.type == Boolean::class.javaPrimitiveType && Modifier.isFinal(it.modifiers)
            }
            val objFields = instFields.count { !it.type.isPrimitive }
            if (fieldA != null && fieldC != null && objFields == 1) {
                return cls
            }
        }
        return null
    }

    private fun resolveMamlPreviewMethod(cl: ClassLoader): Method? {
        val cls = runCatching { cl.loadClass(MAML_EDIT_FRAGMENT_CLASS) }.getOrNull() ?: return null
        return cls.declaredMethods.firstOrNull {
            (it.name == "F" || it.name == "D") &&
                !Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 1 &&
                it.parameterTypes[0] == String::class.java &&
                it.returnType == Void.TYPE
        } ?: cls.declaredMethods.firstOrNull {
            !Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 1 &&
                it.parameterTypes[0] == String::class.java &&
                it.returnType == Void.TYPE
        }
    }

    /**
     * EditAppWidgetFragment 的预览刷新方法：91+ 是 w(int)，89 是 v(int)；
     * 按「实例方法 + 单个 int 参数 + void 返回 + 非 onScreenOrientationChange」定位。
     */
    private fun resolveEditAppWidgetPreviewMethod(cl: ClassLoader): Method? {
        val cls = runCatching { cl.loadClass(EDIT_APPWIDGET_FRAGMENT_CLASS) }.getOrNull()
            ?: return null
        return cls.declaredMethods.firstOrNull {
            it.name == "w" && !Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 1 &&
                it.parameterTypes[0] == Int::class.javaPrimitiveType &&
                it.returnType == Void.TYPE
        } ?: cls.declaredMethods.firstOrNull {
            !Modifier.isStatic(it.modifiers) &&
                !it.name.startsWith("onScreenOrientation") &&
                it.parameterCount == 1 &&
                it.parameterTypes[0] == Int::class.javaPrimitiveType &&
                it.returnType == Void.TYPE
        }
    }

    private fun findMethodWithParam(cls: Class<*>, name: String, param: Class<*>): Method? {
        var c: Class<*>? = cls
        while (c != null) {
            runCatching { return c!!.getDeclaredMethod(name, param).apply { isAccessible = true } }
            c = c.superclass
        }
        return null
    }

    private fun hookPickerTabletBucket(cl: ClassLoader): Boolean {
        var hooked = 0

        runCatching {
            val attach = findMethodWithParam(
                Activity::class.java,
                "attachBaseContext",
                Context::class.java,
            ) ?: error("Activity.attachBaseContext not found")
            module.hook(attach)
                .setId("appvault_picker_sw_bucket")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        val activity = chain.thisObject as? Activity ?: return@runCatching
                        val clsName = activity.javaClass.name
                        if (!clsName.startsWith("com.miui.personalassistant.")) return@runCatching
                        if (clsName == PICKER_HOME_ACTIVITY_CLASS) {
                            activePickers[activity] = true
                        }
                        val isTarget = clsName == PICKER_HOME_ACTIVITY_CLASS ||
                            clsName.contains("Picker", ignoreCase = true) ||
                            clsName.contains("Edit", ignoreCase = true)
                        if (!isTarget) return@runCatching
                        HookPrefs.rebind(module)
                        if (!HookPrefs.homeAssistantLayoutFit()) return@runCatching
                        val newBase = chain.getArg(0) as? Context ?: return@runCatching
                        val sw = newBase.resources.configuration.smallestScreenWidthDp
                        val targetSw = AppVaultLogic.normalizeTabletSmallestWidthDp(sw) ?: return@runCatching
                        if (targetSw != sw) {
                            val override = Configuration().apply { smallestScreenWidthDp = targetSw }
                            runCatching {
                                activity.applyOverrideConfiguration(override)
                            }.onFailure {
                                val f = findFieldInHierarchy(activity.javaClass, "mOverrideConfiguration")
                                val existing = f?.get(activity) as? Configuration
                                if (existing != null) {
                                    existing.smallestScreenWidthDp = targetSw
                                }
                            }
                            L.i("event=appvault_picker_sw_override activity=${activity.javaClass.simpleName} sw=$sw->$targetSw")
                        }
                    }.onFailure { L.e("event=appvault_picker_sw_override_failed", it) }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=Activity#attachBaseContext")
        }.onFailure { L.e("event=appvault_picker_sw_bucket_hook_failed", it) }

        runCatching {
            val cls = cl.loadClass(PICKER_HOME_ACTIVITY_CLASS)
            val onConfig = cls.declaredMethods.firstOrNull {
                it.name == "onConfigurationChanged" &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == Configuration::class.java
            } ?: error("PickerHomeActivity.onConfigurationChanged not found")
            module.hook(onConfig)
                .setId("appvault_picker_config_sw")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    runCatching {
                        HookPrefs.refreshAppVault(module)
                        if (HookPrefs.homeAssistantLayoutFit()) {
                            val newConfig = chain.getArg(0) as? Configuration
                            if (newConfig != null) {
                                val targetSw = AppVaultLogic.normalizeTabletSmallestWidthDp(
                                    newConfig.smallestScreenWidthDp,
                                )
                                if (targetSw != null && targetSw != newConfig.smallestScreenWidthDp) {
                                    newConfig.smallestScreenWidthDp = targetSw
                                }
                                (chain.thisObject as? Activity)?.resources?.configuration?.let { cur ->
                                    val curTarget = AppVaultLogic.normalizeTabletSmallestWidthDp(
                                        cur.smallestScreenWidthDp,
                                    )
                                    if (curTarget != null && curTarget != cur.smallestScreenWidthDp) {
                                        cur.smallestScreenWidthDp = curTarget
                                    }
                                }
                            }
                        }
                    }.onFailure { L.e("event=appvault_picker_config_sw_failed", it) }
                    chain.proceed()
                }
            hooked++
            L.i("event=appvault_hook_installed target=PickerHomeActivity#onConfigurationChanged")
        }.onFailure { L.e("event=appvault_picker_config_sw_hook_failed", it) }

        return hooked > 0
    }

    private fun hookPickerDensityScale(cl: ClassLoader): Boolean {
        return runCatching {
            val cls = cl.loadClass("com.miui.personalassistant.picker.util.DensityScaleUtil")
            val applyScale = cls.declaredMethods.firstOrNull {
                it.name == "b" && !Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == Float::class.javaPrimitiveType
            } ?: cls.declaredMethods.firstOrNull {
                !Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == Float::class.javaPrimitiveType &&
                    it.returnType == Void.TYPE
            } ?: error("DensityScaleUtil.b(float) not found")
            val activityField = findFieldInHierarchy(cls, "a")
                ?: findFieldByTypeName(cls, "com.miui.personalassistant.base.BasicMVVMActivity")
            val densityField = findFieldInHierarchy(cls, "b")
                ?.takeIf { it.type == Float::class.javaPrimitiveType }

            module.hook(applyScale)
                .setId("appvault_picker_density_scale")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    runCatching {
                        HookPrefs.refreshAppVault(module)
                        if (HookPrefs.homeAssistantLayoutFit()) {
                            val scale = chain.getArg(0) as? Float
                            if (scale != null && scale > 1.0f) {
                                val sysDensity = densityField?.getFloat(chain.thisObject)
                                    ?: Resources.getSystem().displayMetrics.density
                                val metrics = (activityField?.get(chain.thisObject) as? Activity)
                                    ?.resources?.displayMetrics
                                    ?: Resources.getSystem().displayMetrics
                                val shortEdge = minOf(metrics.widthPixels, metrics.heightPixels)
                                val longEdge = maxOf(metrics.widthPixels, metrics.heightPixels)
                                val clamped = AppVaultLogic.clampPickerDensityScale(
                                    scaleFactor = scale,
                                    systemDensity = sysDensity,
                                    shortEdgePx = shortEdge,
                                    longEdgePx = longEdge,
                                )
                                if (clamped != scale) {
                                    L.i(
                                        "event=appvault_picker_density_clamped " +
                                            "orig=$scale clamped=$clamped sysDensity=$sysDensity",
                                    )
                                    return@intercept chain.proceed(arrayOf<Any?>(clamped))
                                }
                            }
                        }
                    }.onFailure { L.e("event=appvault_picker_density_clamp_failed", it) }
                    chain.proceed()
                }
            L.i("event=appvault_hook_installed target=DensityScaleUtil#b")
            true
        }.getOrElse {
            L.e("event=appvault_picker_density_hook_failed", it)
            false
        }
    }

    private fun findMethod(cl: ClassLoader, className: String, name: String, param: Class<*>): Method? =
        runCatching { cl.loadClass(className).getDeclaredMethod(name, param) }.getOrNull()

    /**
     * 编辑小部件底部 sheet 的预览尺寸：窗口密度被 MIUI 窗口级 autodensity 压低
     * （本机 2.75 -> 1.375）后，宿主 `CardSizeProvider` 按 dp 取出的预览（如 4x2
     * 的 246x112dp）在 1700dp 宽的 sheet 里只占约 14% 宽。开关打开时把编辑页
     * （EditMaml/EditAppWidget）`z11=true` 的预览取值放大到窗口宽 45%，高度不
     * 超过窗口高 30%；`z11=false` 的路径（如滚动高度计算）与小部件选择器列表
     * 不受影响。
     */
    private fun hookEditPreviewCardSize(cl: ClassLoader): Boolean {
        return runCatching {
            // 注意：宿主的 kotlin.Pair 与模块自带 kotlin stdlib 的 Pair 不是同一个
            // Class 对象，必须按类名比较返回类型，并用反射构造/读取 Pair。
            // CardSizeProvider 的混淆类名会随版本变化（89/91=util.e，95/97=util.f），
            // 按方法签名在 picker.util 里找，不绑定某个版本名。
            val method = resolveCardSizeProviderMethod(cl)
                ?: error("CardSizeProvider.a(Context,int,boolean,boolean,int) not found")
            val pairCtor = method.returnType.constructors.firstOrNull {
                it.parameterCount == 2
            } ?: error("kotlin.Pair 2-arg constructor not found")

            fun pairField(pair: Any, name: String): Any? =
                runCatching {
                    pair.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(pair)
                }.getOrNull()

            module.hook(method)
                .setId("appvault_edit_preview_card_size")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        HookPrefs.refreshAppVault(module)
                        if (!HookPrefs.homeAssistantLayoutFit()) return@runCatching
                        if (chain.getArg(3) != java.lang.Boolean.TRUE) return@runCatching
                        val ctx = chain.getArg(0) as? Context ?: return@runCatching
                        if (ctx.resources.configuration.smallestScreenWidthDp < 600) return@runCatching
                        val activityName = unwrapActivityClassName(ctx)
                        if (activityName?.contains("EditMaml", ignoreCase = true) != true &&
                            activityName?.contains("EditAppWidget", ignoreCase = true) != true
                        ) {
                            return@runCatching
                        }
                        val pair = result ?: return@runCatching
                        val w = (pairField(pair, "first") as? Number)?.toInt() ?: return@runCatching
                        val h = (pairField(pair, "second") as? Number)?.toInt() ?: return@runCatching
                        if (w <= 0 || h <= 0) return@runCatching
                        val metrics = ctx.resources.displayMetrics
                        val winW = metrics.widthPixels
                        val winH = metrics.heightPixels
                        if (winW <= 0 || winH <= 0) return@runCatching
                        // 只补偿 MIUI 窗口级 autodensity 的压低：放大系数取系统密度
                        // 与窗口密度之比（本机压低路径为 2.75/1.375=2 倍）。窗口密度
                        // 正常（>=系统密度）时不放大，避免直启全屏窗口路径按窗口宽
                        // 取比例把预览放大过头。
                        var factor = Resources.getSystem().displayMetrics.density / metrics.density
                        val maxH = winH * EDIT_PREVIEW_MAX_HEIGHT_RATIO
                        if (h * factor > maxH) factor = maxH / h
                        val finalW = (w * factor).roundToInt().coerceAtLeast(1)
                        val finalH = (h * factor).roundToInt().coerceAtLeast(1)
                        // 缓存最终预览卡尺寸，供弹层首测前收紧预览容器高度，
                        // 避免展开动画先按宿主全高再闪现到正常高度。
                        editPreviewCardCache = Triple(finalW, finalH, metrics.density)
                        if (factor <= 1f) return@runCatching
                        val scaled = pairCtor.newInstance(finalW, finalH)
                        L.sampled("edit_preview_size") {
                            "event=appvault_edit_preview_size act=$activityName " +
                                "${w}x${h}->${finalW}x${finalH} density=${metrics.density}"
                        }
                        return@intercept scaled
                    }.onFailure { L.e("event=appvault_edit_preview_size_failed", it) }
                    result
                }
            L.i("event=appvault_hook_installed target=CardSizeProvider#a(EditPreview)")
            true
        }.getOrElse {
            L.e("event=appvault_edit_preview_size_hook_failed", it)
            false
        }
    }

    /**
     * 付费小部件未购买时的兜底：详情页 `checkIsBought` 确认未购买后，经
     * ActivityResultContract（`PickerDetailTransThemePayContract`）发起
     * `miui.thememanager.BuyWidget`（包名 com.android.thememanager）跳转，
     * 平板主题商店没有承接该 action 的 Activity，`ActivityNotFoundException`
     * 直接把宿主闪退。开关（解锁手机版小部件）打开时捕获该异常并改为弹窗
     * 提示「未购买的小组件无法添加」，其余异常照常抛出。
     */
    private fun hookPaidWidgetBuyFallback(cl: ClassLoader): Boolean {
        return runCatching {
            val cls = cl.loadClass(
                "com.miui.personalassistant.picker.business.detail.PickerDetailFragment",
            )
            val method = cls.declaredMethods.firstOrNull {
                it.name == "dataLoadingStatus" && it.parameterTypes.size == 1
            } ?: error("PickerDetailFragment#dataLoadingStatus not found")
            module.hook(method)
                .setId("appvault_paid_widget_buy_fallback")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    try {
                        chain.proceed()
                    } catch (t: Throwable) {
                        val notFound = generateSequence(t) { it.cause }
                            .filterIsInstance<ActivityNotFoundException>()
                            .firstOrNull()
                        val fragment = chain.thisObject
                        if (notFound == null || fragment == null) throw t
                        HookPrefs.refreshAppVault(module)
                        if (!HookPrefs.homePhoneWidgetsEnabled()) throw t
                        val activity = runCatching {
                            fragment.javaClass.getMethod("getActivity")
                                .invoke(fragment) as? Activity
                        }.getOrNull() ?: throw t
                        L.i("event=appvault_paid_widget_buy_missing act=${activity.componentName}")
                        activity.runOnUiThread {
                            runCatching {
                                AlertDialog.Builder(activity)
                                    .setTitle("付费小部件")
                                    .setMessage(
                                        "未购买的小组件无法添加，请在其他设备购买，" +
                                            "或搭配主题破解模块使用",
                                    )
                                    .setPositiveButton("知道了", null)
                                    .show()
                            }.onFailure {
                                L.e("event=appvault_paid_widget_dialog_failed", it)
                            }
                        }
                    }
                }
            L.i("event=appvault_hook_installed target=PickerDetailFragment#dataLoadingStatus")
            true
        }.getOrElse {
            L.e("event=appvault_paid_widget_buy_hook_failed", it)
            false
        }
    }

    private fun hookPreviewResize(
        cl: ClassLoader,
        className: String,
        method: Method?,
        id: String,
    ): Boolean {
        if (method == null) {
            L.w("event=appvault_preview_method_missing class=$className")
            return false
        }
        return runCatching {
            val cls = cl.loadClass(className)
            val containerField = cls.getDeclaredField("d").apply { isAccessible = true }
            val parentField = cls.getDeclaredField("j").apply { isAccessible = true }
            if (!View::class.java.isAssignableFrom(containerField.type) ||
                !View::class.java.isAssignableFrom(parentField.type)
            ) {
                error("Preview fields are not View types on $className")
            }
            module.hook(method)
                .setId(id)
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        HookPrefs.refreshAppVault(module)
                        if (HookPrefs.homeAssistantLayoutFit()) {
                            halfPreview(chain.thisObject, containerField, parentField)
                        }
                    }.onFailure { L.e("event=${id}_failed", it) }
                    result
                }
            L.i("event=appvault_hook_installed target=$className#$id")
            true
        }.getOrElse {
            L.e("event=${id}_hook_failed", it)
            false
        }
    }

    private fun halfPreview(fragment: Any, containerField: Field, parentField: Field) {
        val parent = parentField.get(fragment) as? View
        val res = parent?.resources ?: return
        // 减半是为手机端把过大的预览收窄；平板底部 sheet 的预览本就因窗口密度
        // 被压低而偏小，再减半会更小，故仅对手机布局生效。
        if (res.configuration.smallestScreenWidthDp >= 600) return
        val container = containerField.get(fragment) as? View ?: return
        val lp = container.layoutParams ?: return
        if (lp.width > 0 && lp.height > 0) {
            val orig = synchronized(previewOrigSizes) {
                previewOrigSizes.getOrPut(container) { lp.width to lp.height }
            }
            val half = AppVaultLogic.computeHalfPreviewSize(orig.first, orig.second)
            if (half != null && (lp.width != half.first || lp.height != half.second)) {
                lp.width = half.first
                lp.height = half.second
                container.layoutParams = lp
            }
        }
        val id = res.getIdentifier(
            "pa_edit_maml_container_height_os2",
            "dimen",
            ASSISTANT_PACKAGE,
        )
        val targetHeight = if (id != 0) {
            res.getDimensionPixelSize(id) / 2
        } else {
            if (resizedParents.containsKey(parent)) return
            parent.layoutParams.height / 2
        }
        val plp = parent.layoutParams
        if (plp != null && plp.height != targetHeight) {
            plp.height = targetHeight
            parent.layoutParams = plp
        }
        resizedParents[parent] = true
    }

    private fun findFieldInHierarchy(cls: Class<*>, name: String): Field? {
        var c: Class<*>? = cls
        while (c != null) {
            runCatching { return c!!.getDeclaredField(name).apply { isAccessible = true } }
            c = c.superclass
        }
        return null
    }

    private fun findFieldByTypeName(cls: Class<*>, typeName: String): Field? {
        var c: Class<*>? = cls
        while (c != null) {
            val field = runCatching {
                c!!.declaredFields.firstOrNull { it.type.name == typeName }
            }.getOrNull()
            if (field != null) return field.apply { isAccessible = true }
            c = c.superclass
        }
        return null
    }

    /**
     * 手机版智能助理的 PhoneDeviceAdapter 是为手机写的：收到配置变化时只会调用
     * checkOrientation()，把兼容配置强行改回竖屏，既不重算网格也不通知内容视图。
     * 平板横竖屏切换时就会出现空白或整页停在旧宽度位置。
     *
     * 「平板端负一屏优化」打开且是非折叠平板（sw>=600）时接管这次配置变化：
     * 1. 把真实方向/尺寸写回主题 Context；
     * 2. 重算 CellConfig 网格；
     * 3. 通知 AssistContentView 方向/尺寸变化；
     * 4. 重新应用滑出状态，修正 translation，避免负一屏偏到右侧。
     */
    private fun hookPadOrientation(cl: ClassLoader): Boolean {
        return runCatching {
            val cls = cl.loadClass(PHONE_DEVICE_ADAPTER_CLASS)
            val overlayField = findFieldByTypeName(cls, ASSISTANT_OVERLAY_WINDOW_CLASS)
                ?: error("DeviceAdapter.mOverlay not found")
            val contentField = findFieldByTypeName(cls, ASSIST_CONTENT_VIEW_CLASS)
                ?: error("DeviceAdapter.mContentView not found")
            val overlayCls = cl.loadClass(ASSISTANT_OVERLAY_WINDOW_CLASS)
            val themedContextField = findFieldInHierarchy(overlayCls, "G")
                ?: findFieldByTypeName(overlayCls, "android.content.Context")
                ?: error("AssistantOverlayWindow.G not found")
            val stateManagerField =
                findFieldByTypeName(overlayCls, SLIDING_PANE_STATE_MANAGER_CLASS)
            val windowField = findFieldByTypeName(overlayCls, "android.view.Window")
            val deviceAdapterCls = cl.loadClass(DEVICE_ADAPTER_CLASS)
            val refreshGrid = cellInitMethod ?: cl.loadClass(CELL_CONFIG_CLASS).getMethod(
                "b",
                Context::class.java,
                deviceAdapterCls,
            )
            val contentCls = contentField.type
            val onOrientation = contentCls.getMethod(
                "onScreenOrientationChanged",
                Int::class.javaPrimitiveType!!,
            )
            val onSize = contentCls.getMethod(
                "onScreenSizeChanged",
                Int::class.javaPrimitiveType!!,
            )
            val stateApply = stateManagerField?.let {
                runCatching { it.type.getMethod("e") }.getOrNull()
            }
            if (stateManagerField == null || stateApply == null) {
                L.w("event=appvault_pad_rotation_state_method_missing")
            }
            val onConfig = cls.declaredMethods.firstOrNull {
                it.name == "onConfigurationChanged" &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == Configuration::class.java
            } ?: error("PhoneDeviceAdapter.onConfigurationChanged not found")

            module.hook(onConfig)
                .setId("appvault_pad_orientation")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    HookPrefs.refreshAppVault(module)
                    val adapter = chain.thisObject
                    val config = chain.getArg(0) as? Configuration
                    if (HookPrefs.homeOptimizeEnabled() &&
                        config != null &&
                        config.smallestScreenWidthDp >= 600
                    ) {
                        runCatching {
                            val overlay = overlayField.get(adapter)
                            val themed = themedContextField.get(overlay) as? Context
                            val content = contentField.get(adapter) as? android.view.View
                            if (overlay != null && themed != null && content != null) {
                                applyPadRotation(
                                    adapter = adapter,
                                    overlay = overlay,
                                    config = config,
                                    content = content,
                                    themedContext = themed,
                                    refreshGrid = refreshGrid,
                                    onOrientation = onOrientation,
                                    onSize = onSize,
                                    stateManagerField = stateManagerField,
                                    stateApply = stateApply,
                                    windowField = windowField,
                                )
                            }
                        }.onFailure { L.e("event=appvault_pad_rotation_failed", it) }
                        null
                    } else {
                        chain.proceed()
                    }
                }
            L.i("event=appvault_hook_installed target=PhoneDeviceAdapter#onConfigurationChanged")
            true
        }.getOrElse {
            L.e("event=appvault_pad_orientation_hook_failed", it)
            false
        }
    }

    private fun applyPadRotation(
        adapter: Any,
        overlay: Any,
        config: Configuration,
        content: android.view.View,
        themedContext: Context,
        refreshGrid: Method,
        onOrientation: Method,
        onSize: Method,
        stateManagerField: Field?,
        stateApply: Method?,
        windowField: Field?,
    ) {
        val oldOrientation = padLastOrientation[overlay]
        val oldSize = padLastScreenSize[overlay]
        val newSize = config.screenLayout and 15
        val oldTranslation = content.translationX
        val wasOpen = oldTranslation > 1f
        val orientationChanged =
            oldOrientation == null || oldOrientation != config.orientation
        val sizeChanged = oldSize != null && oldSize != newSize

        updateContextConfig(themedContext, config)
        (overlay as? Context)?.let { updateContextConfig(it, config) }

        runCatching { refreshGrid.invoke(null, themedContext, adapter) }
            .onFailure { L.e("event=appvault_pad_rotation_grid_failed", it) }
        if (orientationChanged) {
            runCatching { onOrientation.invoke(content, config.orientation) }
                .onFailure { L.e("event=appvault_pad_rotation_content_failed", it) }
        }
        if (sizeChanged) {
            runCatching { onSize.invoke(content, newSize) }
                .onFailure { L.e("event=appvault_pad_rotation_size_failed", it) }
        }
        padLastOrientation[overlay] = config.orientation
        padLastScreenSize[overlay] = newSize

        // 重新应用当前滑出状态：横屏切竖屏时 translation 仍停在旧宽度，
        // 不重算就会整页偏到右侧。
        if (stateManagerField != null && stateApply != null) {
            runCatching {
                stateManagerField.get(overlay)?.let { stateApply.invoke(it) }
            }.onFailure { L.e("event=appvault_pad_rotation_state_failed", it) }
        }

        runCatching {
            content.requestLayout()
            content.invalidate()
            (content.parent as? android.view.View)?.requestLayout()
            windowField?.get(overlay)?.let { (it as Window).decorView?.requestLayout() }
        }
        // 旋转后布局会把内容重新放到 -newWidth；如果滑出状态是展开的，
        // 必须把 translation 重新对齐到新宽度，否则会停在右侧/空白。
        // 在下一帧布局完成后再兜底一次，避免状态机动画未结束时 e() 被跳过。
        content.post {
            runCatching {
                if (wasOpen) {
                    content.translationX = -content.left.toFloat()
                }
                L.i(
                    "event=appvault_pad_rotation_relayout wasOpen=$wasOpen " +
                        "oldTx=$oldTranslation width=${content.width} left=${content.left} " +
                        "translationX=${content.translationX}",
                )
            }.onFailure { L.e("event=appvault_pad_rotation_relayout_failed", it) }
        }
        L.i(
            "event=appvault_pad_rotation orientation=${config.orientation} " +
                "size=$newSize orientationChanged=$orientationChanged sizeChanged=$sizeChanged " +
                "wasOpen=$wasOpen",
        )
    }

    private fun updateContextConfig(context: Context, config: Configuration) {
        runCatching {
            val resources = context.resources
            val metrics = resources.displayMetrics
            val real = DisplayMetrics()
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            wm?.defaultDisplay?.getRealMetrics(real)
            if (real.widthPixels > 0 && real.heightPixels > 0) {
                metrics.widthPixels = real.widthPixels
                metrics.heightPixels = real.heightPixels
            }
            resources.updateConfiguration(Configuration(config), metrics)
        }.onFailure { L.e("event=appvault_pad_rotation_context_failed", it) }
    }

    /**
     * 负一屏来源跟踪 + 添加目标隔离。
     *
     * 宿主的 openSource：1=负一屏、2=桌面、3=其他。只有负一屏上下文才应用小部件
     * 占位放大；添加到桌面（addWidget/drag 目标 2）时把 span 还原成宿主原始值。
     */
    private fun hookPickerScope(cl: ClassLoader): Boolean {
        var hooked = 0

        runCatching {
            val cls = cl.loadClass(PICKER_HOME_ACTIVITY_CLASS)
            val sourceField = cls.getDeclaredField("mOpenSource").apply { isAccessible = true }
            val readIntent = cls.getDeclaredMethod(
                "readDataFromIntent",
                android.content.Intent::class.java,
            )
            module.hook(readIntent)
                .setId("appvault_picker_source")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        HookPrefs.rebind(module)
                        activePickers[chain.thisObject] = true
                        val value = sourceField.getInt(chain.thisObject)
                        if (value in 1..3) pickerOpenSource = value
                    }.onFailure { L.e("event=appvault_picker_source_failed", it) }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=PickerHomeActivity#readDataFromIntent")

            val onDestroy = cls.getDeclaredMethod("onDestroy")
            module.hook(onDestroy)
                .setId("appvault_picker_source_destroy")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    activePickers.remove(chain.thisObject)
                    if (!isPickerActive()) pickerOpenSource = -1
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=PickerHomeActivity#onDestroy")
        }.onFailure { L.e("event=appvault_picker_source_hook_failed", it) }

        runCatching {
            val cls = cl.loadClass(PICKER_FILTER_FRAGMENT_CLASS)
            val sourceField = findFieldInHierarchy(cls, "mOpenSource")
                ?: error("BasicFragment.mOpenSource not found")
            val onCreate = cls.getDeclaredMethod("onCreate", android.os.Bundle::class.java)
            module.hook(onCreate)
                .setId("appvault_picker_filter_source")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        activePickers[chain.thisObject] = true
                        val value = sourceField.getInt(chain.thisObject)
                        if (value in 1..3) pickerOpenSource = value
                    }.onFailure { L.e("event=appvault_picker_filter_source_failed", it) }
                    result
                }
            findMethodInHierarchy(cls, "onDestroy")?.let { onDestroy ->
                module.hook(onDestroy)
                    .setId("appvault_picker_filter_destroy")
                    .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                    .intercept { chain ->
                        val result = chain.proceed()
                        activePickers.remove(chain.thisObject)
                        if (!isPickerActive()) pickerOpenSource = -1
                        result
                    }
            }
            hooked++
            L.i("event=appvault_hook_installed target=PickerFilterFragment#onCreate")
        }.onFailure { L.e("event=appvault_picker_filter_source_hook_failed", it) }

        // 更换小部件：按目标来源还原或放大 span（负一屏恢复 2x2，桌面还原宿主原始值）。
        runCatching {
            val fields = spanFields ?: error("ItemInfo span fields unavailable")
            val cls = cl.loadClass(PICKER_FILTER_FRAGMENT_CLASS)
            val replace = cls.declaredMethods.firstOrNull {
                it.name == "onCardReplaceBtnClick" && it.parameterCount == 1
            } ?: error("PickerFilterFragment.onCardReplaceBtnClick not found")
            module.hook(replace)
                .setId("appvault_replace_widget_scope")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    runCatching {
                        HookPrefs.refreshAppVault(module)
                        val source = findFieldInHierarchy(cls, "mOpenSource")
                            ?.getInt(chain.thisObject) ?: -1
                        val info = chain.getArg(0)
                        val optimize = HookPrefs.homeOptimizeEnabled()
                        val phoneWidgets = HookPrefs.homePhoneWidgetsEnabled()
                        if ((optimize || phoneWidgets) && info != null) {
                            when (AppVaultLogic.resolveReplaceSpanAction(source)) {
                                AppVaultLogic.SpanCommitAction.RESTORE_CONFIG_SPAN ->
                                    if (optimize) restoreSpans(info, fields)
                                AppVaultLogic.SpanCommitAction.RESTORE_HOST_SPAN ->
                                    if (phoneWidgets) restoreHostSpans(info, fields)
                                AppVaultLogic.SpanCommitAction.NONE -> Unit
                            }
                        }
                    }.onFailure { L.e("event=appvault_replace_widget_scope_failed", it) }
                    chain.proceed()
                }
            hooked++
            L.i("event=appvault_hook_installed target=PickerFilterFragment#onCardReplaceBtnClick")
        }.onFailure { L.e("event=appvault_replace_widget_scope_hook_failed", it) }

        runCatching {
            val fields = spanFields ?: error("ItemInfo span fields unavailable")
            val cls = cl.loadClass(PICKER_HOME_ACTIVITY_CLASS)
            val add = cls.declaredMethods.firstOrNull {
                it.name == "addWidget" && it.parameterCount == 5 &&
                    it.parameterTypes[1] == Int::class.javaPrimitiveType
            } ?: error("PickerHomeActivity.addWidget(5) not found")
            module.hook(add)
                .setId("appvault_add_widget_scope")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    runCatching {
                        HookPrefs.refreshAppVault(module)
                        val dest = chain.getArg(1) as? Int ?: -1
                        val info = chain.getArg(2)
                        val optimize = HookPrefs.homeOptimizeEnabled()
                        val phoneWidgets = HookPrefs.homePhoneWidgetsEnabled()
                        if ((optimize || phoneWidgets) && info != null) {
                            when (AppVaultLogic.resolveCommitSpanAction(dest)) {
                                AppVaultLogic.SpanCommitAction.RESTORE_CONFIG_SPAN ->
                                    if (optimize) restoreSpans(info, fields)
                                AppVaultLogic.SpanCommitAction.RESTORE_HOST_SPAN ->
                                    if (phoneWidgets) restoreHostSpans(info, fields)
                                AppVaultLogic.SpanCommitAction.NONE -> Unit
                            }
                        }
                    }.onFailure { L.e("event=appvault_add_widget_scope_failed", it) }
                    chain.proceed()
                }
            hooked++
            L.i("event=appvault_hook_installed target=PickerHomeActivity#addWidget")
        }.onFailure { L.e("event=appvault_add_widget_scope_hook_failed", it) }

        runCatching {
            val fields = spanFields ?: error("ItemInfo span fields unavailable")
            val drag = resolveDragHelperMethod(cl)
                ?: error("DragHelper.d(6) not found")
            module.hook(drag)
                .setId("appvault_drag_widget_scope")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    runCatching {
                        HookPrefs.refreshAppVault(module)
                        val dest = chain.getArg(4) as? Int ?: -1
                        val info = chain.getArg(3)
                        val optimize = HookPrefs.homeOptimizeEnabled()
                        val phoneWidgets = HookPrefs.homePhoneWidgetsEnabled()
                        if ((optimize || phoneWidgets) && info != null) {
                            when (AppVaultLogic.resolveCommitSpanAction(dest)) {
                                AppVaultLogic.SpanCommitAction.RESTORE_CONFIG_SPAN ->
                                    if (optimize) restoreSpans(info, fields)
                                AppVaultLogic.SpanCommitAction.RESTORE_HOST_SPAN ->
                                    if (phoneWidgets) restoreHostSpans(info, fields)
                                AppVaultLogic.SpanCommitAction.NONE -> Unit
                            }
                        }
                    }.onFailure { L.e("event=appvault_drag_widget_scope_failed", it) }
                    chain.proceed()
                }
            hooked++
            L.i("event=appvault_hook_installed target=DragHelper#d class=${drag.declaringClass.name}")
        }.onFailure { L.e("event=appvault_drag_widget_scope_hook_failed", it) }

        return hooked > 0
    }

    /**
     * 解锁小部件选择器里的「快捷功能」（1x1 快捷卡片）。
     *
     * 宿主的两处限制：
     *
     * 1. `PickerNavRepository.processData()` 只在 `s.v()`（折叠屏）时往导航栏里
     *    加一个 `contentType = -4`（`PICKER_NAV_ITEM_TYPE_SERVICE_DIRECT`）的条目；
     * 2. `PickerHomeFragment.initChildFragments()` 只在 `!s.B()`（非平板）时创建
     *    `PickerHomeServiceDirectFragment`，平板点进去没有内容页。
     *
     * 开关打开且在平板上时：在导航列表的「推荐」（`contentType = -2`）后面补一个
     * 「快捷功能」条目，并给 `childFragments` 补上对应页面。入口和页面都从宿主的
     * 资源/类反射构造，宿主升级后方法或字段找不到就静默放弃。
     */
    /**
     * 解锁手机版小部件：宿主按网络请求环境里的 terminal 区分手机/平板数据。
     * 这里只做网络信息改写——在手机版小部件请求线程里打标记，交给公共参数
     * 拦截器把 terminal 改成 phone；不改布局、卡片或小部件占格。
     */
    private fun hookPhoneWidgets(cl: ClassLoader): Boolean {
        return runCatching {
            var hooked = 0
            runCatching {
                val cls = cl.loadClass(BASIC_REQUEST_CLASS)
                val enqueue = cls.declaredMethods.firstOrNull {
                    it.name == "lambda\$enqueue\$0" && it.parameterCount == 0
                } ?: error("$BASIC_REQUEST_CLASS.lambda\$enqueue\$0 not found")
                module.hook(enqueue)
                    .setId("appvault_phone_widget_request_scope")
                    .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                    .intercept { chain ->
                        HookPrefs.refreshAppVault(module)
                        if (HookPrefs.homePhoneWidgetsEnabled() && isPadDevice(cl)) {
                            phoneWidgetRequest.set(true)
                        }
                        try {
                            chain.proceed()
                        } finally {
                            phoneWidgetRequest.remove()
                        }
                    }
                hooked++
                L.i("event=appvault_hook_installed target=BasicRequest")
            }.onFailure { L.e("event=appvault_phone_widget_request_hook_failed", it) }
            if (hooked == 0) error("No PhoneWidgets entry points hooked")
            true
        }.getOrElse {
            L.e("event=appvault_phone_widgets_hook_failed", it)
            false
        }
    }

    /**
     * 把「推荐」页改成手机端页面：开关打开时，`PickerHomeRecommendFragment` 不再用
     * 平板的双列网格布局，而是用手机单列 `LinearLayoutManager`，并跳过平板专用的
     * 左右边距/装饰以及横竖屏时换成平板网格的重排逻辑。
     *
     * 宿主方法都按名字或签名特征反射定位，版本变化时缺少某个入口只降级为不 Hook。
     */
    private fun hookPhoneRecommendPage(cl: ClassLoader): Boolean {
        return runCatching {
            val baseCls = cl.loadClass(BASIC_PAGING_LIST_FRAGMENT_CLASS)
            val recommendCls = cl.loadClass(PICKER_HOME_RECOMMEND_FRAGMENT_CLASS)
            val declared = baseCls.declaredMethods

            fun matchesRecommend(chain: XposedInterface.Chain): Boolean = runCatching {
                HookPrefs.refreshAppVault(module)
                HookPrefs.homePhoneWidgetsEnabled() &&
                    isPadDevice(cl) &&
                    recommendCls.isInstance(chain.thisObject)
            }.getOrDefault(false)

            var hooked = 0

            // 1) acquireLayoutManager(int)：平板分支返回 GridLayoutManager，
            //    命中推荐页时改为返回手机单列 LayoutManager。
            val acquire = declared.firstOrNull {
                it.name == "acquireLayoutManager" &&
                    !Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == Int::class.javaPrimitiveType
            } ?: declared.firstOrNull {
                !Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == Int::class.javaPrimitiveType &&
                    it.returnType.name.startsWith("androidx.recyclerview.widget.RecyclerView$")
            }
            val phoneGetter = declared.firstOrNull {
                it.name == "getMPhoneLayoutManager" &&
                    !Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 0
            } ?: declared.firstOrNull {
                !Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 0 &&
                    it.returnType.name == "androidx.recyclerview.widget.LinearLayoutManager"
            }
            if (acquire != null && phoneGetter != null) {
                phoneGetter.isAccessible = true
                L.i(
                    "event=appvault_recommend_layout_hook_target " +
                        "acquire=${acquire.name} getter=${phoneGetter.name}",
                )
                module.hook(acquire)
                    .setId("appvault_recommend_phone_layout")
                    .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                    .intercept { chain ->
                        if (matchesRecommend(chain)) {
                            val lm = runCatching {
                                phoneGetter.invoke(chain.thisObject)
                            }.getOrNull()
                            if (lm != null) {
                                L.sampled("recommend_phone_layout") {
                                    "event=appvault_recommend_layout_phone"
                                }
                                return@intercept lm
                            }
                        }
                        chain.proceed()
                    }
                hooked++
            }

            // 2) tryUpdateItemMarginsInPad()：平板会加左右 padding + item decoration，
            //    手机单列不需要。
            val margins = declared.firstOrNull {
                !Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 0 &&
                    it.returnType == Void.TYPE &&
                    it.name == "tryUpdateItemMarginsInPad"
            }
            if (margins != null) {
                module.hook(margins)
                    .setId("appvault_recommend_skip_pad_margins")
                    .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                    .intercept { chain ->
                        if (matchesRecommend(chain)) null else chain.proceed()
                    }
                hooked++
            }

            // 3) postUpdateLayoutManagerAndAdapterInPad(int)：横竖屏切换时平板会重新
            //    换成 GridLayoutManager，推荐页要保持手机单列，直接跳过。
            val rotate = declared.firstOrNull {
                !Modifier.isStatic(it.modifiers) &&
                    it.name == "postUpdateLayoutManagerAndAdapterInPad" &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == Int::class.javaPrimitiveType
            } ?: declared.firstOrNull {
                !Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == Int::class.javaPrimitiveType &&
                    it.returnType == Void.TYPE &&
                    it.name.startsWith("postUpdateLayoutManager")
            }
            if (rotate != null) {
                module.hook(rotate)
                    .setId("appvault_recommend_skip_pad_rotate")
                    .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                    .intercept { chain ->
                        if (matchesRecommend(chain)) null else chain.proceed()
                    }
                hooked++
            }

            if (hooked == 0) error("No recommend page layout hooks installed")
            L.i("event=appvault_hook_installed target=PhoneRecommendPage hooks=$hooked")
            true
        }.getOrElse {
            L.e("event=appvault_phone_recommend_hook_failed", it)
            false
        }
    }

    /** 取卡片上的 gridId（手机端卡片通常为 -1）。没有该字段时跳过。 */
    private fun cardGridIds(list: List<*>): List<Int> = list.mapNotNull { card ->
        if (card == null) return@mapNotNull null
        runCatching {
            card.javaClass.getMethod("getGridId").invoke(card) as? Int
        }.getOrNull()
    }

    private fun cardTypes(list: List<*>): List<Int> = list.mapNotNull { card ->
        if (card == null) return@mapNotNull null
        runCatching {
            card.javaClass.getMethod("getCardType").invoke(card) as? Int
        }.getOrNull()
    }

    private fun resultList(result: Any?): List<*>? {
        if (result == null) return null
        val field = runCatching {
            result.javaClass.declaredFields.firstOrNull {
                !Modifier.isStatic(it.modifiers) && List::class.java.isAssignableFrom(it.type)
            } ?: result.javaClass.getField("a")
        }.getOrNull() ?: return null
        field.isAccessible = true
        return runCatching { field.get(result) as? List<*> }.getOrNull()
    }

    private fun resultCardTypes(result: Any?): List<Int> {
        val items = resultList(result) ?: return emptyList()
        return items.mapNotNull { item ->
            if (item == null) return@mapNotNull null
            runCatching {
                item.javaClass.getMethod("getCardType").invoke(item) as? Int
            }.getOrNull()
        }
    }

    /** 转换结果（z8.c）里保存显示卡片的 List 字段长度。 */
    private fun displayCount(result: Any?): Int = resultList(result)?.size ?: 0

    private fun cardDump(card: Any?): String {
        if (card == null) return "null"
        val type = runCatching {
            card.javaClass.getMethod("getCardType").invoke(card)
        }.getOrNull()
        val prop = runCatching {
            card.javaClass.getMethod("getProperty").invoke(card)?.toString()
        }.getOrNull() ?: ""
        return "t=$type ${prop.take(360).replace('\n', ' ')}"
    }

    private fun resultDump(result: Any?): String {
        val first = resultList(result)?.firstOrNull()
        return cardDump(first)
    }

    /** 绑定器所属的 Fragment 类名（依赖 CardExtension.getFragment）。 */
    private fun binderFragmentName(binder: Any?): String? = runCatching {
        val ext = binder?.javaClass?.getMethod("getExtension")?.invoke(binder) ?: return null
        val fragment = ext.javaClass.getMethod("getFragment").invoke(ext) ?: return null
        fragment.javaClass.name
    }.getOrNull()

    private fun isPhoneRecommendBinder(binder: Any?): Boolean =
        binderFragmentName(binder) == PICKER_HOME_RECOMMEND_FRAGMENT_CLASS

    /** 最近一次编辑页预览卡尺寸 (宽px, 高px, 窗口密度)，用于弹层首测前收紧预览容器。 */
    @Volatile
    private var editPreviewCardCache: Triple<Int, Int, Float>? = null

    @Volatile
    private var mamlSupportPayField: Field? = null

    /**
     * 平板端宿主把付费小部件能力 `MamlConfigUtil` 的静态 Boolean 置为 false
     * （仅手机 DeviceType 才读主题商店/桌面 `supportPaidWidget` 元数据），网络
     * 拦截器随即给所有请求注入 supportPay=false，服务端对趣味装扮等付费主题组件
     * 返回 32007（impl have no adapter version content，页面显示「正在努力适配中」）。
     * 开启手机版小部件时放开该能力。字段名为混淆名（当前 `b`），按类型定位以适配版本。
     */
    private fun forceSupportPaidWidget(cl: ClassLoader): Boolean = runCatching {
        var field = mamlSupportPayField
        if (field == null) {
            val cls = cl.loadClass("com.miui.personalassistant.maml.util.MamlConfigUtil")
            field = cls.declaredFields.firstOrNull {
                Modifier.isStatic(it.modifiers) && it.type == Boolean::class.javaObjectType
            } ?: error("MamlConfigUtil supportPay field not found")
            field.isAccessible = true
            mamlSupportPayField = field
        }
        field.set(null, java.lang.Boolean.TRUE)
        true
    }.onFailure { L.e("event=appvault_phone_support_pay_failed", it) }.getOrDefault(false)

    /** 手机版推荐页卡片在平板上的目标宽度（px），上限手机原宽 344dp。 */
    private fun phoneRecommendCardWidthPx(res: Resources): Int {
        val paneId = res.getIdentifier(
            "pa_layout_picker_activity_content_width",
            "dimen",
            ASSISTANT_PACKAGE,
        )
        val paneWidth = if (paneId != 0) {
            runCatching { res.getDimensionPixelOffset(paneId) }.getOrDefault(0)
        } else {
            0
        }
        val width = if (paneWidth > 0) paneWidth else res.displayMetrics.widthPixels
        return AppVaultLogic.computePhoneRecommendCardWidthPx(res.displayMetrics.density, width)
    }

    /**
     * 把转换结果里钻石格的「上新小部件」入口替换成手机端同款「趣味装扮」
     * （pageType=12 / pageUuid=fun_page）。服务端按平板终端下发时第四个入口
     * 是「上新小部件」，手机端才是「趣味装扮」。
     */
    private fun patchPhoneDiamondDressEntry(result: Any?): Boolean {
        val cards = resultList(result) ?: return false
        for (card in cards) {
            if (card == null) continue
            val type = runCatching {
                card.javaClass.getMethod("getCardType").invoke(card) as? Int
            }.getOrNull() ?: continue
            if (type != 36) continue
            val entity = runCatching {
                card.javaClass.getMethod("getCardContentEntity").invoke(card)
            }.getOrNull() ?: continue
            val list = runCatching {
                entity.javaClass.getMethod("getCardContentList").invoke(entity) as? MutableList<*>
            }.getOrNull() ?: continue
            var hasDress = false
            var target: Any? = null
            for (item in list) {
                val expand = runCatching {
                    item?.javaClass?.getMethod("getExpandContent")?.invoke(item)
                }.getOrNull() ?: continue
                val title = runCatching {
                    expand.javaClass.getMethod("getTitle").invoke(expand) as? String
                }.getOrNull()
                if (title == "趣味装扮") hasDress = true
                if (title == "上新小部件") target = expand
            }
            if (hasDress || target == null) continue
            return runCatching {
                target.javaClass.getMethod("setTitle", String::class.java)
                    .invoke(target, "趣味装扮")
                target.javaClass.getMethod("setPageUuid", String::class.java)
                    .invoke(target, "fun_page")
                target.javaClass.getMethod("setPageType", Integer::class.java)
                    .invoke(target, Integer.valueOf(12))
                target.javaClass.getMethod("setDeeplink", String::class.java)
                    .invoke(target, "widget://picker/cardList?pageType=12&pageUuid=fun_page")
                L.i("event=appvault_diamond_dress_patched")
                true
            }.onFailure {
                L.e("event=appvault_diamond_dress_patch_failed", it)
                false
            }.getOrDefault(false)
        }
        return false
    }

    /** 按 [AppVaultLogic.PadDiamondGridSpec] 调整钻石格容器、间距、图标与字号。 */
    private fun applyDiamondGridSpec(
        root: android.view.ViewGroup,
        spec: AppVaultLogic.PadDiamondGridSpec,
    ) {
        val res = root.resources
        val inner = root.getChildAt(0) as? android.view.ViewGroup ?: return
        inner.layoutParams?.let { lp ->
            if (lp.width != spec.containerWidthPx) {
                lp.width = spec.containerWidthPx
                inner.layoutParams = lp
            }
        }
        for (i in 0 until inner.childCount) {
            val child = inner.getChildAt(i)
            if (child is android.widget.Space) {
                child.layoutParams?.let { slp ->
                    if (slp.width != spec.spacingPx) {
                        slp.width = spec.spacingPx
                        child.layoutParams = slp
                    }
                }
            }
        }
        val iconId = res.getIdentifier("diamond_grid_cell_icon", "id", ASSISTANT_PACKAGE)
        for (cellName in arrayOf("diamond_grid_cell_1", "diamond_grid_cell_2")) {
            val cellId = res.getIdentifier(cellName, "id", ASSISTANT_PACKAGE)
            if (cellId == 0) continue
            val cell = root.findViewById<android.view.ViewGroup>(cellId) ?: continue
            val cellInner = cell.getChildAt(0) as? android.view.ViewGroup ?: continue
            cellInner.layoutParams?.let { clp ->
                if (clp.height != spec.cellHeightPx) {
                    clp.height = spec.cellHeightPx
                    cellInner.layoutParams = clp
                }
            }
            if (iconId != 0) {
                val icon = cellInner.findViewById<View>(iconId)
                val ilp = icon?.layoutParams as? android.view.ViewGroup.MarginLayoutParams
                if (icon != null && ilp != null &&
                    (ilp.width != spec.iconSizePx || ilp.height != spec.iconSizePx ||
                        ilp.leftMargin != spec.iconMarginStartPx)
                ) {
                    ilp.width = spec.iconSizePx
                    ilp.height = spec.iconSizePx
                    ilp.leftMargin = spec.iconMarginStartPx
                    ilp.marginStart = spec.iconMarginStartPx
                    icon.layoutParams = ilp
                }
            }
            updateDiamondCellTextViews(cellInner, spec.textSizeSp)
        }
    }

    /** 手机版推荐页大卡：把预览图与标题等比放大到目标宽度。 */
    private fun applyPhoneRecommendBigWidgetSize(
        itemView: View,
        res: Resources,
        targetW: Int,
        title: android.widget.TextView?,
        replace: android.widget.TextView?,
    ) {
        if (targetW <= 0) return
        val previewId = res.getIdentifier("preview_4x2", "id", ASSISTANT_PACKAGE)
        val imageId = res.getIdentifier("iv_preview", "id", ASSISTANT_PACKAGE)
        val preview = if (previewId != 0) itemView.findViewById<View>(previewId) else null
        if (preview != null) {
            val lp = preview.layoutParams
            if (lp != null && lp.width > 0 && lp.width != targetW) {
                val scale = targetW.toFloat() / lp.width
                lp.width = targetW
                lp.height = (lp.height * scale).roundToInt().coerceAtLeast(1)
                preview.layoutParams = lp
                val image = if (imageId != 0) preview.findViewById<View>(imageId) else null
                val ilp = image?.layoutParams
                if (image != null && ilp != null) {
                    ilp.width = targetW
                    ilp.height = lp.height
                    image.layoutParams = ilp
                }
            }
        }
        val baseWId = res.getIdentifier("pa_widget_size_type_42_width", "dimen", ASSISTANT_PACKAGE)
        val baseW = if (baseWId != 0) {
            runCatching { res.getDimensionPixelSize(baseWId) }.getOrDefault(0)
        } else {
            0
        }
        val scale = if (baseW > 0) (targetW.toFloat() / baseW).coerceIn(1f, 1.45f) else 1f
        fun dimenPx(name: String): Int {
            val id = res.getIdentifier(name, "dimen", ASSISTANT_PACKAGE)
            return if (id != 0) runCatching { res.getDimensionPixelSize(id) }.getOrDefault(0) else 0
        }
        fun applyText(view: android.widget.TextView?, baseDimen: String) {
            if (view == null) return
            view.layoutParams?.let { lp ->
                if (lp.width != targetW) {
                    lp.width = targetW
                    view.layoutParams = lp
                }
            }
            if (view.maxWidth >= 0 && view.maxWidth < targetW) view.maxWidth = targetW
            val baseSize = dimenPx(baseDimen)
            if (baseSize > 0) {
                view.setTextSize(
                    android.util.TypedValue.COMPLEX_UNIT_PX,
                    baseSize * scale,
                )
            }
        }
        applyText(title, "pa_picker_card_app_name_size")
        applyText(replace, "pa_picker_card_add_text_size")
        val addId = res.getIdentifier("add_widget_container", "id", ASSISTANT_PACKAGE)
        val addContainer = if (addId != 0) itemView.findViewById<View>(addId) else null
        addContainer?.layoutParams?.let { lp ->
            if (lp.width != targetW) {
                lp.width = targetW
                addContainer.layoutParams = lp
            }
        }
    }

    private fun hookShortcutEntry(cl: ClassLoader): Boolean {
        val padCheck = runCatching {
            cl.loadClass(DEVICE_UTIL_CLASS).getMethod("B")
        }.getOrNull()
        if (padCheck == null) {
            L.w("event=appvault_shortcut_entry_pad_check_missing fallback=smallestScreenWidthDp")
        }
        fun isPad(): Boolean =
            if (padCheck != null) {
                runCatching { padCheck.invoke(null) as? Boolean ?: false }.getOrDefault(false)
            } else {
                Resources.getSystem().configuration.smallestScreenWidthDp >= 600
            }

        var hooked = 0

        // 1) 导航栏「推荐」下面的「快捷功能」条目
        runCatching {
            val cls = cl.loadClass(PICKER_NAV_FRAGMENT_CLASS)
            val onDataLoad = cls.declaredMethods.firstOrNull {
                it.name == "onDataLoadStatusChanged" && it.parameterCount == 1
            } ?: error("PickerNavFragment.onDataLoadStatusChanged not found")
            val vmField = findFieldInHierarchy(cls, "mViewModel")
                ?: error("BasicMVVMFragment.mViewModel not found")
            val vmCls = cl.loadClass(PICKER_NAV_VIEW_MODEL_CLASS)
            val getList = vmCls.getMethod("getMItemList")
            val contentCls = cl.loadClass(PICKER_NAV_CONTENT_CLASS)
            val expandCls = cl.loadClass(PICKER_NAV_EXPAND_CONTENT_CLASS)
            val contentCtor = contentCls.getConstructor(
                String::class.java,
                Int::class.javaPrimitiveType!!,
                String::class.java,
                expandCls,
                Int::class.javaPrimitiveType!!,
            )
            val expandCtor = expandCls.getConstructor(
                String::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
                java.lang.Long::class.java,
                android.graphics.drawable.Drawable::class.java,
            )
            val getContentType = contentCls.getMethod("getContentType")

            module.hook(onDataLoad)
                .setId("appvault_shortcut_entry")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    runCatching {
                        HookPrefs.refreshAppVault(module)
                        if (HookPrefs.homeShortcutEntryEnabled() && isPad()) {
                            injectShortcutNavItem(
                                chain.thisObject,
                                vmField,
                                getList,
                                getContentType,
                                contentCtor,
                                expandCtor,
                            )
                        }
                    }.onFailure { L.e("event=appvault_shortcut_entry_failed", it) }
                    chain.proceed()
                }
            hooked++
            L.i("event=appvault_hook_installed target=PickerNavFragment")
        }.onFailure { L.e("event=appvault_shortcut_entry_hook_failed", it) }

        // 2) 平板补建「快捷功能」内容页
        runCatching {
            val cls = cl.loadClass(PICKER_HOME_FRAGMENT_CLASS)
            val initChildFragments = cls.declaredMethods.firstOrNull {
                it.name == "initChildFragments" && it.parameterCount == 0
            } ?: error("PickerHomeFragment.initChildFragments not found")
            val childField = findFieldInHierarchy(cls, "childFragments")
                ?: error("PickerHomeFragment.childFragments not found")
            val directCls = cl.loadClass(PICKER_SERVICE_DIRECT_FRAGMENT_CLASS)
            val directCtor = directCls.getDeclaredConstructor()

            module.hook(initChildFragments)
                .setId("appvault_shortcut_page")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        HookPrefs.refreshAppVault(module)
                        if (HookPrefs.homeShortcutEntryEnabled() && isPad()) {
                            appendShortcutPage(chain.thisObject, childField, directCtor)
                        }
                    }.onFailure { L.e("event=appvault_shortcut_page_failed", it) }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=PickerHomeFragment")
        }.onFailure { L.e("event=appvault_shortcut_page_hook_failed", it) }

        // 3) 「快捷功能」条目复用宿主「推荐」条目的布局，自带
        //    `pa_layout_picker_nav_recommend_margin_top`（14dp）上边距；它排在
        //    「推荐」下面时这段边距会把两者撑开。绑定 -4 条目时清成 0。
        runCatching {
            val cls = cl.loadClass(PICKER_NAV_ADAPTER_CLASS)
            val onBind = cls.declaredMethods.firstOrNull {
                it.name == "onBindViewHolder" && it.parameterCount == 2
            } ?: error("PickerNavAdapter.onBindViewHolder not found")

            module.hook(onBind)
                .setId("appvault_shortcut_entry_gap")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (HookPrefs.homeShortcutEntryEnabled() && isPad()) {
                            clearShortcutNavItemMargin(chain.getArg(0))
                        }
                    }.onFailure { L.e("event=appvault_shortcut_entry_gap_failed", it) }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=PickerNavAdapter")
        }.onFailure { L.e("event=appvault_shortcut_entry_gap_hook_failed", it) }

        // 4) 平板放开「服务直达」能力：宿主认为平板不支持服务直达，参数里的
        //    `supportIntentService` 恒为 false，服务端不会下发快捷卡片。
        runCatching {
            val cls = cl.loadClass(SERVICE_DELIVERY_CAPABILITY_CLASS)
            val isSupport = cls.declaredMethods.firstOrNull {
                it.name == "isSupportServiceDelivery" && it.parameterCount == 0
            } ?: error("ServiceDeliveryCapability.isSupportServiceDelivery not found")

            module.hook(isSupport)
                .setId("appvault_shortcut_service_delivery")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    HookPrefs.refreshAppVault(module)
                    if (HookPrefs.homeShortcutEntryEnabled() && isPad()) true else chain.proceed()
                }
            hooked++
            L.i("event=appvault_hook_installed target=ServiceDeliveryCapability")
        }.onFailure { L.e("event=appvault_shortcut_service_delivery_hook_failed", it) }

        // 5) 「快捷功能」页请求标记 + terminal 改写。
        //    服务端对 pageType=16 的请求在 terminal=pad 时返回 api=1001 system error；
        //    同一请求以 phone/fold 身份即可正常返回快捷功能卡片。仅对该页请求生效。
        runCatching {
            val cls = cl.loadClass(CARD_LIST_PAGE_REQUEST_CLASS)
            val onCreateParams = cls.declaredMethods.firstOrNull {
                it.name == "onCreateParams" && it.parameterCount == 0
            } ?: error("$CARD_LIST_PAGE_REQUEST_CLASS.onCreateParams not found")
            val execute = cls.declaredMethods.firstOrNull {
                it.name != "onCreateParams" && it.parameterCount == 0 &&
                    it.returnType.name.endsWith("ResponseWrapper")
            } ?: error("$CARD_LIST_PAGE_REQUEST_CLASS.execute not found")
            module.hook(execute)
                .setId("appvault_shortcut_request_scope")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    try {
                        chain.proceed()
                    } finally {
                        shortcutPageRequest.remove()
                    }
                }
            module.hook(onCreateParams)
                .setId("appvault_shortcut_page_request")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        HookPrefs.refreshAppVault(module)
                        if (HookPrefs.homeShortcutEntryEnabled() && isPad()) {
                            val info = result.javaClass.getField("info").get(result)
                            if (info != null) {
                                val pageType = info.javaClass.getField("pageType").getInt(info)
                                val pageUuid = info.javaClass.getField("pageUuid").get(info) as? String
                                if (pageType == 16 || pageUuid?.startsWith("instant_tab_page") == true) {
                                    shortcutPageRequest.set(true)
                                    val support = result.javaClass
                                        .getField("supportIntentService").get(result)
                                    L.i(
                                        "event=appvault_shortcut_request pageType=$pageType " +
                                            "pageUuid=$pageUuid supportIntentService=$support",
                                    )
                                }
                            }
                        }
                    }.onFailure { L.e("event=appvault_shortcut_request_failed", it) }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=PickerCardListPageRequest")
        }.onFailure { L.e("event=appvault_shortcut_page_request_hook_failed", it) }

        runCatching {
            val cls = resolveCommonParamsClass(cl)
                ?: error("$NET_COMMON_PARAMS_CLASS not found")
            val buildEnv = cls.declaredMethods.firstOrNull {
                it.name == "a" && Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 2 &&
                    it.parameterTypes[0] == Context::class.java &&
                    it.parameterTypes[1] == String::class.java
            } ?: error("${cls.name}.a(Context, String) not found")
            module.hook(buildEnv)
                .setId("appvault_shortcut_env_signal")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    try {
                        runCatching {
                            HookPrefs.refreshAppVault(module)
                            val shortcutEnv = HookPrefs.homeShortcutEntryEnabled() &&
                                isPad() &&
                                shortcutPageRequest.get() == true
                            val phoneWidgetEnv = HookPrefs.homePhoneWidgetsEnabled() &&
                                isPadDevice(cl)
                            if (shortcutEnv || phoneWidgetEnv) {
                                val json = result as? org.json.JSONObject
                                val oldTerminal = json?.optString("terminal")
                                if (json != null && oldTerminal != "phone") {
                                    json.put("terminal", "phone")
                                    L.i(
                                        "event=appvault_phone_env reason=" +
                                            (if (shortcutEnv) "shortcut" else "phone_widgets") +
                                            " scope=${phoneWidgetRequest.get() == true} " +
                                            "oldTerminal=$oldTerminal newTerminal=phone",
                                    )
                                }
                                if (json != null && phoneWidgetEnv) {
                                    // 手机版小部件模式下放开付费小部件能力，避免服务端
                                    // 对趣味装扮等付费主题组件返回 32007「正在努力适配中」。
                                    forceSupportPaidWidget(cl)
                                    // 服务端还会按设备型号判断是否大屏，只改 terminal
                                    // 仍会下发平板卡片（钻石格 36 / 大卡 8 / 图片卡 27），
                                    // 手机版推荐页无法转换。这里把型号伪装成手机。
                                    val oldModel = json.optString("phoneModel")
                                    val oldDevice = json.optString("phoneDevice")
                                    if (oldDevice != PHONE_EMULATED_DEVICE ||
                                        oldModel != PHONE_EMULATED_MODEL
                                    ) {
                                        json.put("phoneModel", PHONE_EMULATED_MODEL)
                                        json.put("phoneDevice", PHONE_EMULATED_DEVICE)
                                        L.i(
                                            "event=appvault_phone_env_model " +
                                                "oldModel=$oldModel newModel=$PHONE_EMULATED_MODEL " +
                                                "oldDevice=$oldDevice newDevice=$PHONE_EMULATED_DEVICE",
                                        )
                                    }
                                }
                            }
                        }.onFailure { L.e("event=appvault_shortcut_env_failed", it) }
                    } finally {
                        shortcutPageRequest.remove()
                        phoneWidgetRequest.remove()
                    }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=CommonParamsUtil")
        }.onFailure { L.e("event=appvault_shortcut_env_hook_failed", it) }

        // 6) 平板端快捷功能卡片转换：宿主在平板上走 GridDisplayTransformer，
        //    它要求卡片带 gridId 且凑满网格，而服务端按平板 layout 下发的卡片
        //    （type=14 钻石格 / type=1 普通小组件，带 gridId 1..N）同样会因网格
        //    未填满被整批丢弃为 displayCount=0。
        //    开启「解锁手机版小部件」时，推荐页要呈现手机端单列卡片流：直接改用
        //    手机端同款 DefaultDisplayTransformer（在宿主转换前对原始卡片执行，
        //    避免 GridDisplayTransformer 原地改写 cardType 污染输入），由它按
        //    SplitRule 拆分并转成平板 picker 支持的显示卡片类型（8/27/36 等）。
        runCatching {
            val cls = cl.loadClass(DISPLAY_CARD_MANAGER_CLASS)
            val transform = cls.declaredMethods.firstOrNull {
                it.name == "b" && Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 2 &&
                    List::class.java.isAssignableFrom(it.parameterTypes[0]) &&
                    it.parameterTypes[1] == Boolean::class.javaPrimitiveType
            } ?: error("$DISPLAY_CARD_MANAGER_CLASS.b(List, boolean) not found")
            val transformerCls = cl.loadClass(DEFAULT_DISPLAY_TRANSFORMER_CLASS)

            module.hook(transform)
                .setId("appvault_shortcut_transform")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val list = chain.getArg(0) as? List<*>
                    val cache = chain.getArg(1) as? Boolean ?: false
                    fun runDefaultTransformer(): Any? {
                        if (list.isNullOrEmpty()) return null
                        val transformer = transformerCls.getDeclaredConstructor().newInstance()
                        transformerCls.getField("a").setBoolean(transformer, cache)
                        return transformerCls.getMethod("a", List::class.java)
                            .invoke(transformer, list)
                    }
                    HookPrefs.refreshAppVault(module)
                    val pad = isPad()
                    val shortcutEnabled = HookPrefs.homeShortcutEntryEnabled()
                    val phoneWidgetsEnabled = HookPrefs.homePhoneWidgetsEnabled()
                    if (shortcutEnabled && pad && !list.isNullOrEmpty()) {
                        val quickOnly = list.all {
                            it != null && runCatching {
                                it.javaClass.getMethod("getCardType")
                                    .invoke(it) == QUICK_FUNCTION_CARD_TYPE
                            }.getOrDefault(false)
                        }
                        if (quickOnly) {
                            val transformed = runCatching { runDefaultTransformer() }
                                .onFailure { L.e("event=appvault_default_transform_failed", it) }
                                .getOrNull()
                            if (transformed != null) {
                                L.i("event=appvault_default_transform cards=${list.size} quick=true")
                                return@intercept transformed
                            }
                        }
                    }
                    if (AppVaultLogic.shouldUsePhoneCardTransformer(
                            isPad = pad,
                            phoneWidgetsEnabled = phoneWidgetsEnabled,
                            rawCardCount = list?.size ?: 0,
                        )
                    ) {
                        // 必须在宿主转换前记录原始类型：转换器会原地改写 Card.cardType。
                        val rawList = list.orEmpty()
                        val rawTypes = cardTypes(rawList)
                        val grids = cardGridIds(rawList)
                        val phoneResult = runCatching { runDefaultTransformer() }
                            .onFailure {
                                L.e("event=appvault_phone_widget_transform_failed", it)
                            }
                            .getOrNull()
                        val phoneCount = displayCount(phoneResult)
                        if (phoneResult != null && phoneCount > 0) {
                            patchPhoneDiamondDressEntry(phoneResult)
                            L.i(
                                "event=appvault_phone_widget_transform raw=${rawList.size} " +
                                    "fallback=$phoneCount rawTypes=$rawTypes " +
                                    "grids=${grids.take(8)} " +
                                    "displayTypes=${resultCardTypes(phoneResult)}",
                            )
                            L.sampled("phone_widget_card_dump") {
                                "event=appvault_phone_widget_cards " +
                                    "raw0=${cardDump(rawList.getOrNull(0))} " +
                                    "display0=${resultDump(phoneResult)}"
                            }
                            return@intercept phoneResult
                        }
                    }
                    chain.proceed()
                }
            hooked++
            L.i("event=appvault_hook_installed target=DisplayCardConverterManager")
        }.onFailure { L.e("event=appvault_shortcut_transform_hook_failed", it) }

        // 7) 平板横屏的 GridLayoutManager 是 2 列，但「快捷功能」页的卡片
        //    是手机端单列分组（cardType=16 → 38、1002 分组标题），必须占满整行，
        //    否则标题和 4 个快捷入口会被拆到左右两列里交错显示。
        runCatching {
            val cls = resolvePagingSpanLookupClass(cl)
                ?: error("PagingSpanSizeLookup class not found")
            val getSpan = cls.declaredMethods.firstOrNull {
                (it.name == "getSpanSize" || it.name == "c") &&
                    !Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == Int::class.javaPrimitiveType &&
                    it.returnType == Int::class.javaPrimitiveType
            } ?: cls.declaredMethods.firstOrNull {
                !Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == Int::class.javaPrimitiveType &&
                    it.returnType == Int::class.javaPrimitiveType
            } ?: error("${cls.name} getSpanSize(int) not found")
            val fragmentField = (cls.declaredFields.firstOrNull {
                it.type.name == PICKER_HOME_FRAGMENT_CLASS
            } ?: cls.declaredFields.firstOrNull {
                it.type.name == "com.miui.personalassistant.picker.core.page.BasicPagingListFragment"
            })?.apply { isAccessible = true }
                ?: error("${cls.name} fragment field not found")

            module.hook(getSpan)
                .setId("appvault_shortcut_span")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val layoutFitEnabled = HookPrefs.homeAssistantLayoutFit()
                    if ((layoutFitEnabled || HookPrefs.homeShortcutEntryEnabled()) && isPad()) {
                        val owner = runCatching {
                            fragmentField.get(chain.thisObject)
                        }.getOrNull()
                        val isServiceDirect = owner?.javaClass?.name == PICKER_SERVICE_DIRECT_FRAGMENT_CLASS
                        val itemViewType = if (!isServiceDirect && layoutFitEnabled && owner != null) {
                            val pos = chain.getArg(0) as? Int ?: -1
                            if (pos >= 0) {
                                runCatching {
                                    val adapter = findFieldInHierarchy(owner.javaClass, "mWrapperAdapter")
                                        ?.get(owner)
                                    adapter?.javaClass?.getMethod("getItemViewType", Int::class.javaPrimitiveType)
                                        ?.invoke(adapter, pos) as? Int
                                }.getOrNull()
                            } else null
                        } else null
                        if (owner != null && AppVaultLogic.shouldSpanFullRowInPadGrid(
                                isServiceDirectFragment = isServiceDirect,
                                layoutFitEnabled = layoutFitEnabled,
                                itemViewType = itemViewType,
                            )
                        ) {
                            return@intercept AppVaultLogic.resolveShortcutRowSpan(
                                resolveGridSpanCount(owner),
                            )
                        }
                    }
                    chain.proceed()
                }
            hooked++
            L.i("event=appvault_hook_installed target=PagingSpanSizeLookup")
        }.onFailure { L.e("event=appvault_shortcut_span_hook_failed", it) }

        return hooked > 0
    }

    private fun isPadDevice(cl: ClassLoader): Boolean {
        val padCheck = cachedPadCheck ?: runCatching {
            cl.loadClass(DEVICE_UTIL_CLASS).getMethod("B").also { cachedPadCheck = it }
        }.getOrNull()
        return if (padCheck != null) {
            runCatching { padCheck.invoke(null) as? Boolean ?: false }.getOrDefault(false)
        } else {
            Resources.getSystem().configuration.smallestScreenWidthDp >= 600
        }
    }

    private fun resolveCommonParamsClass(cl: ClassLoader): Class<*>? {
        runCatching { return cl.loadClass(NET_COMMON_PARAMS_CLASS) }
        val pkg = "com.miui.personalassistant.network.util."
        for (ch in 'a'..'z') {
            val cls = runCatching { cl.loadClass("$pkg$ch") }.getOrNull() ?: continue
            val matches = cls.declaredMethods.any {
                Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 2 &&
                    it.parameterTypes[0] == Context::class.java &&
                    it.parameterTypes[1] == String::class.java &&
                    it.returnType == org.json.JSONObject::class.java
            }
            if (matches) return cls
        }
        return null
    }

    private fun hookPickerNavSearchMargin(cl: ClassLoader): Boolean {
        return runCatching {
            val cls = cl.loadClass(PICKER_NAV_FRAGMENT_CLASS)
            var hooked = 0

            val onViewCreated = cls.declaredMethods.firstOrNull {
                it.name == "onViewCreated" &&
                    it.parameterCount == 2 &&
                    it.parameterTypes[0] == View::class.java
            }
            if (onViewCreated != null) {
                module.hook(onViewCreated)
                    .setId("appvault_picker_nav_search_create")
                    .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                    .intercept { chain ->
                        val result = chain.proceed()
                        runCatching {
                            adjustPickerNavSearchMargin(
                                chain.thisObject,
                                chain.getArg(0) as? View,
                            )
                        }.onFailure { L.e("event=appvault_picker_nav_search_create_failed", it) }
                        result
                    }
                hooked++
            }

            val updateMargin = cls.declaredMethods.firstOrNull {
                it.name == "updateSearchMargin" && it.parameterCount == 0
            }?.apply { isAccessible = true }
            if (updateMargin != null) {
                module.hook(updateMargin)
                    .setId("appvault_picker_nav_search_margin")
                    .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                    .intercept { chain ->
                        val result = chain.proceed()
                        runCatching {
                            adjustPickerNavSearchMargin(chain.thisObject, null)
                        }.onFailure { L.e("event=appvault_picker_nav_search_margin_failed", it) }
                        result
                    }
                hooked++
            }

            if (hooked == 0) error("No PickerNavFragment search margin hooks found")
            L.i("event=appvault_hook_installed target=PickerNavSearchMargin hooks=$hooked")
            true
        }.getOrElse {
            L.e("event=appvault_picker_nav_search_margin_hook_failed", it)
            false
        }
    }

    private fun adjustPickerNavSearchMargin(fragment: Any?, rootView: View?) {
        if (fragment == null) return
        HookPrefs.refreshAppVault(module)
        if (!HookPrefs.homeAssistantLayoutFit()) return
        val searchView = (findFieldInHierarchy(fragment.javaClass, "mSearch")?.get(fragment) as? View)
            ?: rootView?.let { root ->
                val id = root.resources.getIdentifier(
                    "pa_picker_nav_search",
                    "id",
                    ASSISTANT_PACKAGE,
                )
                if (id != 0) root.findViewById<View>(id) else null
            }
            ?: return
        val res = searchView.resources
        if (res.configuration.smallestScreenWidthDp < 600) return
        val lp = searchView.layoutParams as? android.view.ViewGroup.MarginLayoutParams ?: return

        fun dimenPx(name: String): Int {
            val id = res.getIdentifier(name, "dimen", ASSISTANT_PACKAGE)
            return if (id != 0) runCatching { res.getDimensionPixelSize(id) }.getOrDefault(0) else 0
        }

        // 1) 让左侧导航栏铺满分割线左侧区域并左右对称居中（消除 picker_split_region 导致的右偏空白）。
        var navPadH = -1
        val navDesignWidthPx = dimenPx("pa_layout_picker_activity_nav_width")
        val navId = res.getIdentifier("picker_navigation", "id", ASSISTANT_PACKAGE)
        val splitId = res.getIdentifier("picker_split_region", "id", ASSISTANT_PACKAGE)
        val contentContainerId = res.getIdentifier("content_container", "id", ASSISTANT_PACKAGE)
        var cur: View? = rootView ?: searchView
        var hops = 0
        var navView: View? = null
        var splitView: View? = null
        while (cur != null && hops < 12) {
            if (navView == null && navId != 0 && cur.id == navId) navView = cur
            if (contentContainerId != 0 && cur.id == contentContainerId) {
                if (navView == null && navId != 0) navView = cur.findViewById(navId)
                if (splitView == null && splitId != 0) splitView = cur.findViewById(splitId)
                break
            }
            cur = cur.parent as? View
            hops++
        }
        if (navView != null && splitView != null && navDesignWidthPx > 0) {
            if (splitView.visibility == View.VISIBLE) {
                splitView.visibility = View.GONE
                val slp = splitView.layoutParams
                if (slp is android.widget.LinearLayout.LayoutParams) {
                    slp.width = 0
                    slp.weight = 0f
                    splitView.layoutParams = slp
                }
                val nlp = navView.layoutParams
                if (nlp is android.widget.LinearLayout.LayoutParams) {
                    nlp.width = 0
                    nlp.weight = 1f
                    navView.layoutParams = nlp
                }
            }
            fun applyNavCenterPadding(target: View) {
                val padH = AppVaultLogic.computePickerNavCenterPaddingPx(target.width, navDesignWidthPx)
                navPadH = padH
                if (target.paddingStart != padH || target.paddingEnd != padH) {
                    target.setPaddingRelative(padH, target.paddingTop, padH, target.paddingBottom)
                }
            }
            if (navView.width > 0) {
                applyNavCenterPadding(navView)
            }
            if (!centeredNavContainers.containsKey(navView)) {
                centeredNavContainers[navView] = true
                navView.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                    if (v.width > 0) {
                        val padH = AppVaultLogic.computePickerNavCenterPaddingPx(v.width, navDesignWidthPx)
                        if (v.paddingStart != padH || v.paddingEnd != padH) {
                            v.setPaddingRelative(padH, v.paddingTop, padH, v.paddingBottom)
                        }
                    }
                }
            }
        }

        // 2) 紧致化左侧搜索栏尺寸，并与右侧标题栏垂直居中对齐。
        val actionBarH = dimenPx("pa_picker_action_bar_height")
        val actionBarPadTop = dimenPx("pa_picker_action_bar_padding_top")
        val spec = AppVaultLogic.computePickerNavSearchSpec(
            density = res.displayMetrics.density,
            actionBarHeightPx = actionBarH,
            actionBarPaddingTopPx = actionBarPadTop,
        ) ?: return

        var lpChanged = false
        if (lp.height != spec.heightPx) {
            lp.height = spec.heightPx
            lpChanged = true
        }
        if (lp.topMargin != spec.topMarginPx) {
            lp.topMargin = spec.topMarginPx
            lpChanged = true
        }
        if (lp.marginStart != spec.horizontalMarginPx || lp.marginEnd != spec.horizontalMarginPx ||
            lp.leftMargin != spec.horizontalMarginPx || lp.rightMargin != spec.horizontalMarginPx
        ) {
            lp.leftMargin = spec.horizontalMarginPx
            lp.rightMargin = spec.horizontalMarginPx
            lp.marginStart = spec.horizontalMarginPx
            lp.marginEnd = spec.horizontalMarginPx
            lpChanged = true
        }
        if (lpChanged) {
            searchView.layoutParams = lp
        }

        val iconId = res.getIdentifier("pa_picker_nav_search_icon", "id", ASSISTANT_PACKAGE)
        if (iconId != 0) {
            val icon = searchView.findViewById<android.widget.ImageView>(iconId)
            val ilp = icon?.layoutParams as? android.view.ViewGroup.MarginLayoutParams
            if (icon != null && ilp != null) {
                var ilpChanged = false
                if (ilp.width != spec.iconSizePx || ilp.height != spec.iconSizePx) {
                    ilp.width = spec.iconSizePx
                    ilp.height = spec.iconSizePx
                    ilpChanged = true
                }
                if (ilp.marginStart != spec.iconMarginStartPx || ilp.marginEnd != spec.iconMarginEndPx ||
                    ilp.leftMargin != spec.iconMarginStartPx || ilp.rightMargin != spec.iconMarginEndPx
                ) {
                    ilp.leftMargin = spec.iconMarginStartPx
                    ilp.rightMargin = spec.iconMarginEndPx
                    ilp.marginStart = spec.iconMarginStartPx
                    ilp.marginEnd = spec.iconMarginEndPx
                    ilpChanged = true
                }
                if (ilpChanged) icon.layoutParams = ilp
            }
        }

        val textId = res.getIdentifier("pa_picker_nav_search_text", "id", ASSISTANT_PACKAGE)
        if (textId != 0) {
            val tv = searchView.findViewById<android.widget.TextView>(textId)
            if (tv != null) {
                tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, spec.textSizeSp)
            }
        }

        val fitted = "height=${spec.heightPx} topMargin=${spec.topMarginPx} " +
            "marginH=${spec.horizontalMarginPx} navPadH=$navPadH"
        if (lastNavSearchFitted != fitted) {
            lastNavSearchFitted = fitted
            lastNavSearchTopMargin = spec.topMarginPx
            L.i("event=appvault_picker_nav_search_fitted $fitted")
        }
    }

    private fun hookPickerSuppressBottomAppList(cl: ClassLoader): Boolean {
        return runCatching {
            val vmCls = cl.loadClass(PICKER_MAIN_VIEW_MODEL_CLASS)
            val shouldLoad = vmCls.declaredMethods.firstOrNull {
                it.name == "shouldLoadAppList" && it.parameterCount == 0
            }?.apply { isAccessible = true }
                ?: error("$PICKER_MAIN_VIEW_MODEL_CLASS.shouldLoadAppList() not found")
            module.hook(shouldLoad)
                .setId("appvault_picker_no_bottom_applist")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    HookPrefs.refreshAppVault(module)
                    if (HookPrefs.homeAssistantLayoutFit() && isPadDevice(cl)) {
                        false
                    } else {
                        chain.proceed()
                    }
                }
            L.i("event=appvault_hook_installed target=PickerMainViewModel#shouldLoadAppList")
            true
        }.getOrElse {
            L.e("event=appvault_picker_no_bottom_applist_hook_failed", it)
            false
        }
    }

    private fun extractCardOriginStyle(card: Any): Int {
        val direct = runCatching {
            card.javaClass.getMethod("getOriginStyle").invoke(card) as? Int ?: -1
        }.getOrDefault(-1)
        if (direct > 0) return direct
        return runCatching {
            val prop = card.javaClass.getMethod("getProperty").invoke(card) ?: return@runCatching -1
            val asObj = prop.javaClass.getMethod("isJsonObject").invoke(prop) as? Boolean ?: false
            if (!asObj) return@runCatching -1
            val arr = prop.javaClass.getMethod("getAsJsonArray", String::class.java)
                .invoke(prop, "cardContentList") ?: return@runCatching -1
            val size = arr.javaClass.getMethod("size").invoke(arr) as? Int ?: 0
            if (size <= 0) return@runCatching -1
            val first = arr.javaClass.getMethod("get", Int::class.javaPrimitiveType)
                .invoke(arr, 0) ?: return@runCatching -1
            val firstObj = first.javaClass.getMethod("getAsJsonObject").invoke(first) ?: return@runCatching -1
            val expand = firstObj.javaClass.getMethod("getAsJsonObject", String::class.java)
                .invoke(firstObj, "expandContent") ?: return@runCatching -1
            val elem = expand.javaClass.getMethod("get", String::class.java)
                .invoke(expand, "originStyle") ?: return@runCatching -1
            elem.javaClass.getMethod("getAsInt").invoke(elem) as? Int ?: -1
        }.getOrDefault(-1)
    }

    private fun hookPickerPadCardLayout(cl: ClassLoader): Boolean {
        var hooked = 0

        // 3a) Zero DoubleColumnCard (r8.s.o) horizontal margins on tablets (39dp inner margin crushes 664px child to 453px).
        runCatching {
            val doubleCls = resolveEntityClass(
                cl,
                listOf("r8.s", "r8.r"),
                "DoubleColumnEntity",
            ) { c ->
                c.declaredMethods.any {
                    it.name == "o" && it.parameterCount == 3 &&
                        it.returnType == Boolean::class.javaPrimitiveType
                }
            } ?: error("DoubleColumnCard class not found")
            val bindMethod = doubleCls.declaredMethods.firstOrNull {
                it.name == "o" && !Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 3 &&
                    it.returnType == Boolean::class.javaPrimitiveType
            } ?: error("${doubleCls.name}.o(3) not found")
            module.hook(bindMethod)
                .setId("appvault_pad_double_col_margin")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (HookPrefs.homeAssistantLayoutFit() && isPadDevice(cl)) {
                            val itemView = findFieldInHierarchy(chain.thisObject.javaClass, "itemView")
                                ?.get(chain.thisObject) as? View
                            val lp = itemView?.layoutParams as? android.view.ViewGroup.MarginLayoutParams
                            if (itemView != null && lp != null &&
                                (lp.leftMargin != 0 || lp.rightMargin != 0 ||
                                    lp.marginStart != 0 || lp.marginEnd != 0)
                            ) {
                                lp.leftMargin = 0
                                lp.rightMargin = 0
                                lp.marginStart = 0
                                lp.marginEnd = 0
                                itemView.layoutParams = lp
                            }
                            if (itemView != null && HookPrefs.homePhoneWidgetsEnabled()) {
                                val res = itemView.resources
                                val phoneRecommend = isPhoneRecommendBinder(chain.thisObject)
                                val inner = (itemView as? android.view.ViewGroup)?.getChildAt(0)
                                val container = inner?.layoutParams
                                if (container != null) {
                                    val target = if (phoneRecommend) {
                                        phoneRecommendCardWidthPx(res)
                                    } else {
                                        val id = res.getIdentifier(
                                            "pa_widget_size_type_42_width",
                                            "dimen",
                                            ASSISTANT_PACKAGE,
                                        )
                                        if (id != 0) res.getDimensionPixelSize(id) else 0
                                    }
                                    if (target > 0 && container.width != target) {
                                        container.width = target
                                        inner.layoutParams = container
                                    }
                                }
                            }
                        }
                    }.onFailure { L.e("event=appvault_pad_double_col_margin_failed", it) }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=DoubleColumnCard#o")
        }.onFailure { L.e("event=appvault_pad_double_col_margin_hook_failed", it) }

        // 3c) Normalize stretched tablet preview sizes (CardSizeProvider, SuitCard, SmallBannerCard)
        //     for BOTH isGrid = true (BigWidgetDelegate / SmallWidgetDelegate) and isGrid = false (detail popup).
        runCatching {
            val getSize = resolveCardSizeProviderMethod(cl)
                ?: error("CardSizeProvider.a(5) not found")
            module.hook(getSize)
                .setId("appvault_pad_card_size_ratio")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed() ?: return@intercept null
                    if (HookPrefs.homeAssistantLayoutFit() && isPadDevice(cl)) {
                        val ctx = chain.getArg(0) as? Context
                        val originStyle = chain.getArg(1) as? Int ?: -1
                        val isEditArg = chain.getArg(3) as? Boolean ?: false
                        val mask = chain.getArg(4) as? Int ?: 0
                        val effectiveIsEdit = if ((mask and 16) != 0) false else isEditArg
                        val fixed = runCatching {
                            val w = result.javaClass.getMethod("getFirst").invoke(result) as? Int ?: return@runCatching null
                            val h = result.javaClass.getMethod("getSecond").invoke(result) as? Int ?: return@runCatching null
                            val res = ctx?.resources
                            val id22 = res?.getIdentifier("pa_widget_size_type_22_width", "dimen", ASSISTANT_PACKAGE) ?: 0
                            val id42 = res?.getIdentifier("pa_widget_size_type_42_width", "dimen", ASSISTANT_PACKAGE) ?: 0
                            val ref22 = if (id22 != 0 && res != null) res.getDimensionPixelOffset(id22) else 0
                            val ref42 = if (id42 != 0 && res != null) res.getDimensionPixelOffset(id42) else 0
                            val norm = AppVaultLogic.normalizePadCardPreviewSize(
                                originStyle = originStyle,
                                widthPx = w,
                                heightPx = h,
                                ref22Px = ref22,
                                ref42WidthPx = ref42,
                                isEdit = effectiveIsEdit,
                            ) ?: return@runCatching null
                            if (norm.first != w || norm.second != h) {
                                result.javaClass.getConstructor(Any::class.java, Any::class.java)
                                    .newInstance(norm.first, norm.second)
                            } else null
                        }.onFailure { L.e("event=appvault_pad_card_size_ratio_failed", it) }.getOrNull()
                        if (fixed != null) return@intercept fixed
                    }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=CardSizeProvider#a")
        }.onFailure { L.e("event=appvault_pad_card_size_hook_failed", it) }

        // 3d) DiamondGridCard (r8.p): fit 2 buttons into 1 column so all 4 buttons sit in 1 single aligned row.
        runCatching {
            val diamondCls = resolveEntityClass(
                cl,
                listOf("r8.p", "r8.o"),
                "DiamondGridEntity",
            ) ?: error("DiamondGridCard class not found")
            val onCreated = diamondCls.declaredMethods.firstOrNull {
                it.name == "onViewHolderCreated" &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == View::class.java
            } ?: error("DiamondGridCard.onViewHolderCreated(View) not found")
            module.hook(onCreated)
                .setId("appvault_pad_diamond_grid_fit")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (HookPrefs.homeAssistantLayoutFit() && isPadDevice(cl)) {
                            val root = chain.getArg(0) as? android.view.ViewGroup ?: return@runCatching
                            val res = root.resources
                            val colId = res.getIdentifier("pa_widget_size_type_42_width", "dimen", ASSISTANT_PACKAGE)
                            if (colId == 0) return@runCatching
                            val colW = res.getDimensionPixelSize(colId)
                            val spec = AppVaultLogic.computePadDiamondGridSpec(res.displayMetrics.density, colW)
                                ?: return@runCatching
                            applyDiamondGridSpec(root, spec)
                        }
                    }.onFailure { L.e("event=appvault_pad_diamond_grid_fit_failed", it) }
                    result
                }
            hooked++

            // 手机版推荐页：钻石格按内容区宽度等比放大（bind 时按所属 Fragment 判定，
            // 避免影响其他页面的平板网格卡片；Holder 被复用到其他页面时恢复紧凑尺寸）。
            val bind = diamondCls.declaredMethods.firstOrNull {
                it.name == "o" && !Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 3 &&
                    it.returnType == Boolean::class.javaPrimitiveType &&
                    it.parameterTypes[1].name.endsWith("DiamondGridEntity")
            } ?: diamondCls.declaredMethods.firstOrNull {
                it.name == "o" && !Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 3 &&
                    it.returnType == Boolean::class.javaPrimitiveType
            }
            if (bind != null) {
                module.hook(bind)
                    .setId("appvault_phone_recommend_diamond_scale")
                    .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                    .intercept { chain ->
                        val result = chain.proceed()
                        runCatching {
                            if (isPadDevice(cl)) {
                                val root = findFieldInHierarchy(chain.thisObject.javaClass, "itemView")
                                    ?.get(chain.thisObject) as? android.view.ViewGroup
                                    ?: return@runCatching
                                val res = root.resources
                                val phone = HookPrefs.homePhoneWidgetsEnabled() &&
                                    isPhoneRecommendBinder(chain.thisObject)
                                if (phone) {
                                    val targetW = phoneRecommendCardWidthPx(res)
                                    val spec = AppVaultLogic.computePhoneDiamondGridSpec(
                                        res.displayMetrics.density,
                                        targetW,
                                    ) ?: return@runCatching
                                    applyDiamondGridSpec(root, spec)
                                } else if (HookPrefs.homeAssistantLayoutFit()) {
                                    val colId = res.getIdentifier(
                                        "pa_widget_size_type_42_width",
                                        "dimen",
                                        ASSISTANT_PACKAGE,
                                    )
                                    if (colId != 0) {
                                        val spec = AppVaultLogic.computePadDiamondGridSpec(
                                            res.displayMetrics.density,
                                            res.getDimensionPixelSize(colId),
                                        ) ?: return@runCatching
                                        applyDiamondGridSpec(root, spec)
                                    }
                                }
                            }
                        }.onFailure { L.e("event=appvault_phone_recommend_diamond_scale_failed", it) }
                        result
                    }
                hooked++
            }
            L.i("event=appvault_hook_installed target=DiamondGridCard#onViewHolderCreated")
        }.onFailure { L.e("event=appvault_pad_diamond_grid_fit_hook_failed", it) }

        // 3e) NestedSmallWidgetDelegate sizing (mf.a.a) — fixes oversized "功能分类" cards.
        runCatching {
            val helperCls = cl.loadClass("mf.a")
            val nestedSize = helperCls.declaredMethods.firstOrNull {
                it.name == "a" && Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 2 &&
                    it.parameterTypes[0].name.startsWith("s8.") &&
                    it.parameterTypes[1] == Int::class.javaPrimitiveType &&
                    it.returnType.name == "kotlin.Pair"
            } ?: error("mf.a.a(s8.*, int) not found")
            module.hook(nestedSize)
                .setId("appvault_pad_nested_small_size")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed() ?: return@intercept null
                    if (HookPrefs.homeAssistantLayoutFit() && isPadDevice(cl)) {
                        val fixed = runCatching {
                            val delegate = chain.getArg(0) ?: return@runCatching null
                            val ctx = invokeGetContext(delegate) ?: return@runCatching null
                            val res = ctx.resources
                            val id22 = res.getIdentifier("pa_widget_size_type_22_width", "dimen", ASSISTANT_PACKAGE)
                            val id42 = res.getIdentifier("pa_widget_size_type_42_width", "dimen", ASSISTANT_PACKAGE)
                            if (id22 == 0 || id42 == 0) return@runCatching null
                            val w22 = res.getDimensionPixelOffset(id22)
                            val w42 = res.getDimensionPixelOffset(id42)
                            val originStyle = chain.getArg(1) as? Int ?: -1
                            val norm = AppVaultLogic.computePadNestedCardSize(originStyle, w22, w42)
                                ?: return@runCatching null
                            result.javaClass.getConstructor(Any::class.java, Any::class.java)
                                .newInstance(norm.first, norm.second)
                        }.onFailure { L.e("event=appvault_pad_nested_small_size_failed", it) }.getOrNull()
                        if (fixed != null) return@intercept fixed
                    }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=mf.a#a")
        }.onFailure { L.e("event=appvault_pad_nested_small_size_hook_failed", it) }

        // 3f) SmallWidgetCard (r8.t0): remap nested dimens & clamp add_widget_container width.
        runCatching {
            val smallCardCls = cl.loadClass("r8.t0")
            val getDimen = smallCardCls.declaredMethods.firstOrNull {
                it.name == "t" && !Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == Int::class.javaPrimitiveType &&
                    it.returnType == Int::class.javaPrimitiveType
            } ?: error("SmallWidgetCard.t(int) not found")
            module.hook(getDimen)
                .setId("appvault_pad_small_card_nested_dimen")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    if (HookPrefs.homeAssistantLayoutFit() && isPadDevice(cl)) {
                        val mapped = runCatching {
                            val dimenId = chain.getArg(0) as? Int ?: return@runCatching null
                            val ctx = invokeGetContext(chain.thisObject) ?: return@runCatching null
                            val res = ctx.resources
                            val entryName = runCatching { res.getResourceEntryName(dimenId) }.getOrNull()
                                ?: return@runCatching null
                            val id22 = res.getIdentifier("pa_widget_size_type_22_width", "dimen", ASSISTANT_PACKAGE)
                            val id42 = res.getIdentifier("pa_widget_size_type_42_width", "dimen", ASSISTANT_PACKAGE)
                            if (id22 == 0 || id42 == 0) return@runCatching null
                            val w22 = res.getDimensionPixelOffset(id22)
                            val w42 = res.getDimensionPixelOffset(id42)
                            when (entryName) {
                                "pa_widget_size_type_22_nested_width",
                                "pa_widget_size_type_22_nested_height",
                                "pa_widget_size_type_21_nested_width",
                                "pa_widget_size_type_12_nested_height",
                                "pa_widget_size_type_23_nested_width",
                                -> w22
                                "pa_widget_size_type_42_nested_width" -> w42
                                "pa_widget_size_type_42_nested_height" -> w22
                                "pa_widget_size_type_21_nested_height" ->
                                    AppVaultLogic.computePadNestedCardSize(6, w22, w42)?.second
                                "pa_widget_size_type_12_nested_width" ->
                                    AppVaultLogic.computePadNestedCardSize(5, w22, w42)?.first
                                "pa_widget_size_type_23_nested_height" ->
                                    AppVaultLogic.computePadNestedCardSize(7, w22, w42)?.second
                                else -> null
                            }
                        }.onFailure { L.e("event=appvault_pad_small_card_nested_dimen_failed", it) }.getOrNull()
                        if (mapped != null && mapped > 0) return@intercept mapped
                    }
                    chain.proceed()
                }
            hooked++
            L.i("event=appvault_hook_installed target=SmallWidgetCard#t")
        }.onFailure { L.e("event=appvault_pad_small_card_t_hook_failed", it) }

        runCatching {
            val smallCardCls = cl.loadClass("r8.t0")
            val onCreated = smallCardCls.declaredMethods.firstOrNull {
                it.name == "onViewHolderCreated" &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == View::class.java
            } ?: error("SmallWidgetCard.onViewHolderCreated(View) not found")
            module.hook(onCreated)
                .setId("appvault_pad_small_card_add_clamp")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (HookPrefs.homeAssistantLayoutFit() && isPadDevice(cl)) {
                            val root = chain.getArg(0) as? View ?: return@runCatching
                            val res = root.resources
                            val cid = res.getIdentifier("add_widget_container", "id", ASSISTANT_PACKAGE)
                            val id22 = res.getIdentifier("pa_widget_size_type_22_width", "dimen", ASSISTANT_PACKAGE)
                            if (cid == 0 || id22 == 0) return@runCatching
                            val container = root.findViewById<View>(cid) ?: return@runCatching
                            val lp = container.layoutParams ?: return@runCatching
                            val targetW = res.getDimensionPixelOffset(id22) + container.paddingLeft + container.paddingRight
                            if (lp.width > targetW) {
                                lp.width = targetW
                                container.layoutParams = lp
                            }
                        }
                    }.onFailure { L.e("event=appvault_pad_small_card_add_clamp_failed", it) }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=SmallWidgetCard#onViewHolderCreated")
        }.onFailure { L.e("event=appvault_pad_small_card_hook_failed", it) }

        // 3g) NestedBigWidgetDelegate (s8.g): replace cached 42_nested_* fields with 42_* tablet sizes.
        runCatching {
            val nestedBigCls = resolveDelegateClass(
                cl,
                listOf("s8.g", "s8.h"),
                "v",
                0,
            ) ?: error("NestedBigWidgetDelegate class not found")
            val onCreated = nestedBigCls.declaredMethods.firstOrNull {
                it.name == "onViewHolderCreated" &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == View::class.java
            } ?: error("NestedBigWidgetDelegate.onViewHolderCreated(View) not found")
            // 97: (x=width, y=height)；89/91/95: (w=width, x=height)。
            val xyFields = findFieldInHierarchy(nestedBigCls, "x")
                ?.takeIf { it.type == Int::class.javaPrimitiveType }
                ?.let { fw ->
                    findFieldInHierarchy(nestedBigCls, "y")
                        ?.takeIf { it.type == Int::class.javaPrimitiveType }
                        ?.let { fh -> fw to fh }
                }
            val wxFields = findFieldInHierarchy(nestedBigCls, "w")
                ?.takeIf { it.type == Int::class.javaPrimitiveType }
                ?.let { fw ->
                    findFieldInHierarchy(nestedBigCls, "x")
                        ?.takeIf { it.type == Int::class.javaPrimitiveType }
                        ?.let { fh -> fw to fh }
                }
            val (fieldX, fieldY) = xyFields ?: wxFields
                ?: error("NestedBigWidgetDelegate width/height fields not found")
            module.hook(onCreated)
                .setId("appvault_pad_nested_big_size")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (HookPrefs.homeAssistantLayoutFit() && isPadDevice(cl)) {
                            val root = chain.getArg(0) as? View ?: return@runCatching
                            val res = root.resources
                            val wid = res.getIdentifier("pa_widget_size_type_42_width", "dimen", ASSISTANT_PACKAGE)
                            val hid = res.getIdentifier("pa_widget_size_type_42_height", "dimen", ASSISTANT_PACKAGE)
                            if (wid != 0) fieldX.setInt(chain.thisObject, res.getDimensionPixelSize(wid))
                            if (hid != 0) fieldY.setInt(chain.thisObject, res.getDimensionPixelSize(hid))
                        }
                    }.onFailure { L.e("event=appvault_pad_nested_big_size_failed", it) }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=NestedBigWidgetDelegate#onViewHolderCreated")
        }.onFailure { L.e("event=appvault_pad_nested_big_size_hook_failed", it) }

        // 3h) BigWidgetDelegate (s8.d): clamp title/subtitle maxWidth to pa_widget_size_type_42_width.
        runCatching {
            val bigDelegateCls = resolveDelegateClass(
                cl,
                listOf("s8.d", "s8.e"),
                "v",
                0,
            ) ?: error("BigWidgetDelegate class not found")
            val bind = bigDelegateCls.declaredMethods.firstOrNull {
                it.name == "v" && !Modifier.isStatic(it.modifiers) && it.parameterCount == 0
            } ?: error("BigWidgetDelegate.v() not found")
            val fieldO = findFieldInHierarchy(bigDelegateCls, "o")
            val fieldS = findFieldInHierarchy(bigDelegateCls, "s")
            module.hook(bind)
                .setId("appvault_pad_big_delegate_max_width")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (isPadDevice(cl)) {
                            val title = fieldO?.get(chain.thisObject) as? android.widget.TextView
                            val replace = fieldS?.get(chain.thisObject) as? android.widget.TextView
                            val itemView = findFieldInHierarchy(chain.thisObject.javaClass, "itemView")
                                ?.get(chain.thisObject) as? View
                            if (HookPrefs.homePhoneWidgetsEnabled() &&
                                isPhoneRecommendBinder(chain.thisObject) && itemView != null
                            ) {
                                // 手机版推荐页：按内容区宽度等比放大预览图/标题。
                                val res = itemView.resources
                                applyPhoneRecommendBigWidgetSize(
                                    itemView = itemView,
                                    res = res,
                                    targetW = phoneRecommendCardWidthPx(res),
                                    title = title,
                                    replace = replace,
                                )
                            } else if (HookPrefs.homeAssistantLayoutFit()) {
                                for (tv in arrayOf(title, replace)) {
                                    if (tv == null) continue
                                    val res = tv.resources
                                    val wid = res.getIdentifier(
                                        "pa_widget_size_type_42_width",
                                        "dimen",
                                        ASSISTANT_PACKAGE,
                                    )
                                    if (wid == 0) continue
                                    val maxW = res.getDimensionPixelSize(wid)
                                    if (tv.maxWidth < 0 || tv.maxWidth > maxW) tv.maxWidth = maxW
                                }
                            }
                        }
                    }.onFailure { L.e("event=appvault_pad_big_delegate_max_width_failed", it) }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=BigWidgetDelegate#v")
        }.onFailure { L.e("event=appvault_pad_big_delegate_max_width_hook_failed", it) }

        // 3i) BannerGroupCard (r8.j): shrink banner_top and banner_bottom to ~42dp so they don't overlap.
        runCatching {
            val bannerGroupCls = resolveEntityClass(
                cl,
                listOf("r8.j", "r8.i"),
                "BannerGroupEntity",
            ) ?: error("BannerGroupCard class not found")
            val onCreated = bannerGroupCls.declaredMethods.firstOrNull {
                it.name == "onViewHolderCreated" &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == View::class.java
            } ?: error("BannerGroupCard.onViewHolderCreated(View) not found")
            module.hook(onCreated)
                .setId("appvault_pad_banner_group_height")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (HookPrefs.homeAssistantLayoutFit() && isPadDevice(cl)) {
                            val root = chain.getArg(0) as? View ?: return@runCatching
                            val res = root.resources
                            val id22 = res.getIdentifier("pa_widget_size_type_22_width", "dimen", ASSISTANT_PACKAGE)
                            if (id22 == 0) return@runCatching
                            val targetH = AppVaultLogic.computePadBannerGroupItemHeightPx(res.getDimensionPixelOffset(id22))
                                ?: return@runCatching
                            for (name in arrayOf("banner_top", "banner_bottom")) {
                                val bid = res.getIdentifier(name, "id", ASSISTANT_PACKAGE)
                                if (bid == 0) continue
                                val child = root.findViewById<View>(bid) ?: continue
                                val lp = child.layoutParams ?: continue
                                if (lp.height > targetH) {
                                    lp.height = targetH
                                    child.layoutParams = lp
                                }
                            }
                        }
                    }.onFailure { L.e("event=appvault_pad_banner_group_height_failed", it) }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=BannerGroupCard#onViewHolderCreated")
        }.onFailure { L.e("event=appvault_pad_banner_group_height_hook_failed", it) }

        // 3j) BigBannerCard (r8.m): clamp oversized preview height to tablet inner banner height.
        runCatching {
            val bigBannerCls = resolveEntityClass(
                cl,
                listOf("r8.m", "r8.l"),
                "BigBannerEntity",
            ) ?: error("BigBannerCard class not found")
            val onCreated = bigBannerCls.declaredMethods.firstOrNull {
                it.name == "onViewHolderCreated" &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == View::class.java
            } ?: error("BigBannerCard.onViewHolderCreated(View) not found")
            module.hook(onCreated)
                .setId("appvault_pad_big_banner_height")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (HookPrefs.homeAssistantLayoutFit() && isPadDevice(cl)) {
                            val root = chain.getArg(0) as? View ?: return@runCatching
                            val res = root.resources
                            val pid = res.getIdentifier("iv_preview", "id", ASSISTANT_PACKAGE)
                            if (pid == 0) return@runCatching
                            val preview = root.findViewById<View>(pid) ?: return@runCatching
                            val lp = preview.layoutParams ?: return@runCatching
                            val id42 = res.getIdentifier("pa_widget_size_type_42_width", "dimen", ASSISTANT_PACKAGE)
                            val innerId = res.getIdentifier("pa_picker_card_big_banner_height_inner", "dimen", ASSISTANT_PACKAGE)
                            val w42 = if (id42 != 0) res.getDimensionPixelOffset(id42) else 0
                            val innerH = if (innerId != 0) res.getDimensionPixelOffset(innerId) else 0
                            val targetH = AppVaultLogic.computePadBigBannerHeightPx(w42, innerH) ?: return@runCatching
                            if (lp.height > targetH) {
                                lp.height = targetH
                                preview.layoutParams = lp
                            }
                        }
                    }.onFailure { L.e("event=appvault_pad_big_banner_height_failed", it) }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=BigBannerCard#onViewHolderCreated")
        }.onFailure { L.e("event=appvault_pad_big_banner_height_hook_failed", it) }

        runCatching {
            val suitCls = cl.loadClass("r8.u0")
            val onCreated = suitCls.declaredMethods.firstOrNull {
                it.name == "onViewHolderCreated" &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == View::class.java
            } ?: error("SuitCard.onViewHolderCreated(View) not found")
            module.hook(onCreated)
                .setId("appvault_pad_suit_card_ratio")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (HookPrefs.homeAssistantLayoutFit() && isPadDevice(cl)) {
                            val root = chain.getArg(0) as? View ?: return@runCatching
                            val res = root.resources
                            val cid = res.getIdentifier("shadow_preview_container", "id", ASSISTANT_PACKAGE)
                            if (cid == 0) return@runCatching
                            val container = root.findViewById<View>(cid) ?: return@runCatching
                            val lp = container.layoutParams ?: return@runCatching
                            val wid = res.getIdentifier("pa_widget_size_type_23_width", "dimen", ASSISTANT_PACKAGE)
                            val w = if (wid != 0) res.getDimensionPixelSize(wid) else root.layoutParams?.width ?: 0
                            val h = lp.height
                            val norm = AppVaultLogic.normalizePadCardPreviewSize(7, w, h) ?: return@runCatching
                            if (norm.second != h) {
                                lp.height = norm.second
                                container.layoutParams = lp
                            }
                        }
                    }.onFailure { L.e("event=appvault_pad_suit_card_ratio_failed", it) }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=SuitCard#onViewHolderCreated")
        }.onFailure { L.e("event=appvault_pad_suit_card_ratio_hook_failed", it) }

        runCatching {
            val bannerCls = cl.loadClass("r8.r0")
            val onCreated = bannerCls.declaredMethods.firstOrNull {
                it.name == "onViewHolderCreated" &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == View::class.java
            } ?: error("SmallBannerCard.onViewHolderCreated(View) not found")
            module.hook(onCreated)
                .setId("appvault_pad_small_banner_size")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (HookPrefs.homeAssistantLayoutFit() && isPadDevice(cl)) {
                            val root = chain.getArg(0) as? View ?: return@runCatching
                            val res = root.resources
                            val pid = res.getIdentifier("small_banner_preview", "id", ASSISTANT_PACKAGE)
                            if (pid == 0) return@runCatching
                            val preview = root.findViewById<View>(pid) ?: return@runCatching
                            val lp = preview.layoutParams ?: return@runCatching
                            val slotId = res.getIdentifier("pa_widget_size_type_22_width", "dimen", ASSISTANT_PACKAGE)
                            if (slotId == 0) return@runCatching
                            val maxSlotW = res.getDimensionPixelSize(slotId)
                            val fitted = AppVaultLogic.computeSmallBannerPadSize(lp.width, lp.height, maxSlotW)
                                ?: return@runCatching
                            lp.width = fitted.first
                            lp.height = fitted.second
                            preview.layoutParams = lp
                        }
                    }.onFailure { L.e("event=appvault_pad_small_banner_size_failed", it) }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=SmallBannerCard#onViewHolderCreated")
        }.onFailure { L.e("event=appvault_pad_small_banner_size_hook_failed", it) }

        return hooked > 0
    }

    private fun hookPickerSearchLayout(cl: ClassLoader): Boolean {
        var hooked = 0

        fun dimenPx(res: Resources, name: String): Int {
            val id = res.getIdentifier(name, "dimen", ASSISTANT_PACKAGE)
            return if (id != 0) runCatching { res.getDimensionPixelSize(id) }.getOrDefault(0) else 0
        }

        fun applySymmetricMargins(view: View?, marginPx: Int) {
            val lp = view?.layoutParams as? android.view.ViewGroup.MarginLayoutParams ?: return
            if (lp.leftMargin != marginPx || lp.rightMargin != marginPx ||
                lp.marginStart != marginPx || lp.marginEnd != marginPx
            ) {
                lp.leftMargin = marginPx
                lp.rightMargin = marginPx
                lp.marginStart = marginPx
                lp.marginEnd = marginPx
                view.layoutParams = lp
            }
        }

        fun applySearchLayoutFit(searchLayout: View) {
            HookPrefs.refreshAppVault(module)
            if (!HookPrefs.homeAssistantLayoutFit() || !isPadDevice(cl)) return
            val res = searchLayout.resources
            if (res.configuration.smallestScreenWidthDp < 600) return
            val spec = AppVaultLogic.computePickerSearchBarSpec(
                density = res.displayMetrics.density,
                actionBarHeightPx = dimenPx(res, "pa_picker_action_bar_height"),
                actionBarPaddingTopPx = dimenPx(res, "pa_picker_action_bar_padding_top"),
            ) ?: return

            val barRootId = res.getIdentifier("search_bar_root", "id", ASSISTANT_PACKAGE)
            val barRoot = if (barRootId != 0) searchLayout.findViewById<View>(barRootId) else null
            val rlp = barRoot?.layoutParams as? android.view.ViewGroup.MarginLayoutParams
            if (barRoot != null && rlp != null) {
                var changed = false
                if (rlp.topMargin != spec.topMarginPx) {
                    rlp.topMargin = spec.topMarginPx
                    changed = true
                }
                if (rlp.bottomMargin != spec.bottomMarginPx) {
                    rlp.bottomMargin = spec.bottomMarginPx
                    changed = true
                }
                if (rlp.leftMargin != spec.horizontalMarginPx || rlp.rightMargin != spec.horizontalMarginPx ||
                    rlp.marginStart != spec.horizontalMarginPx || rlp.marginEnd != spec.horizontalMarginPx
                ) {
                    rlp.leftMargin = spec.horizontalMarginPx
                    rlp.rightMargin = spec.horizontalMarginPx
                    rlp.marginStart = spec.horizontalMarginPx
                    rlp.marginEnd = spec.horizontalMarginPx
                    changed = true
                }
                if (changed) barRoot.layoutParams = rlp
            }

            val barId = res.getIdentifier("search_layout_bar", "id", ASSISTANT_PACKAGE)
            val bar = if (barId != 0) searchLayout.findViewById<View>(barId) else null
            val blp = bar?.layoutParams
            if (bar != null && blp != null && blp.height != spec.heightPx) {
                blp.height = spec.heightPx
                bar.layoutParams = blp
            }

            val ivSearchId = res.getIdentifier("iv_search", "id", ASSISTANT_PACKAGE)
            val ivSearch = if (ivSearchId != 0) searchLayout.findViewById<View>(ivSearchId) else null
            val slp = ivSearch?.layoutParams as? android.view.ViewGroup.MarginLayoutParams
            if (ivSearch != null && slp != null) {
                var changed = false
                if (slp.width != spec.iconSizePx || slp.height != spec.iconSizePx) {
                    slp.width = spec.iconSizePx
                    slp.height = spec.iconSizePx
                    changed = true
                }
                if (slp.leftMargin != spec.iconMarginStartPx || slp.marginStart != spec.iconMarginStartPx ||
                    slp.rightMargin != spec.iconMarginEndPx || slp.marginEnd != spec.iconMarginEndPx
                ) {
                    slp.leftMargin = spec.iconMarginStartPx
                    slp.marginStart = spec.iconMarginStartPx
                    slp.rightMargin = spec.iconMarginEndPx
                    slp.marginEnd = spec.iconMarginEndPx
                    changed = true
                }
                if (changed) ivSearch.layoutParams = slp
            }

            for (name in arrayOf("edit_search", "tv_search_hint")) {
                val tid = res.getIdentifier(name, "id", ASSISTANT_PACKAGE)
                if (tid == 0) continue
                val tv = searchLayout.findViewById<android.widget.TextView>(tid) ?: continue
                tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, spec.textSizeSp)
            }

            val ivClearId = res.getIdentifier("iv_clear", "id", ASSISTANT_PACKAGE)
            val ivClear = if (ivClearId != 0) searchLayout.findViewById<View>(ivClearId) else null
            val clp = ivClear?.layoutParams as? android.view.ViewGroup.MarginLayoutParams
            if (ivClear != null && clp != null) {
                var changed = false
                if (clp.width != spec.iconSizePx || clp.height != spec.iconSizePx) {
                    clp.width = spec.iconSizePx
                    clp.height = spec.iconSizePx
                    changed = true
                }
                if (clp.leftMargin != spec.clearMarginHorizontalPx || clp.rightMargin != spec.clearMarginHorizontalPx ||
                    clp.marginStart != spec.clearMarginHorizontalPx || clp.marginEnd != spec.clearMarginHorizontalPx
                ) {
                    clp.leftMargin = spec.clearMarginHorizontalPx
                    clp.rightMargin = spec.clearMarginHorizontalPx
                    clp.marginStart = spec.clearMarginHorizontalPx
                    clp.marginEnd = spec.clearMarginHorizontalPx
                    changed = true
                }
                if (changed) ivClear.layoutParams = clp
            }

            val tvCancelId = res.getIdentifier("tv_cancel", "id", ASSISTANT_PACKAGE)
            val tvCancel = if (tvCancelId != 0) searchLayout.findViewById<View>(tvCancelId) else null
            val xlp = tvCancel?.layoutParams as? android.view.ViewGroup.MarginLayoutParams
            if (tvCancel != null && xlp != null) {
                var changed = false
                if (xlp.width != spec.cancelSizePx || xlp.height != spec.cancelSizePx) {
                    xlp.width = spec.cancelSizePx
                    xlp.height = spec.cancelSizePx
                    changed = true
                }
                if (xlp.leftMargin != spec.cancelMarginStartPx || xlp.marginStart != spec.cancelMarginStartPx) {
                    xlp.leftMargin = spec.cancelMarginStartPx
                    xlp.marginStart = spec.cancelMarginStartPx
                    changed = true
                }
                if (changed) tvCancel.layoutParams = xlp
            }
        }

        // A) SearchLayout: 3-arg constructor (inflates pa_layout_search_bar) + c() (resizes on fold/config change).
        runCatching {
            val searchCls = cl.loadClass(SEARCH_LAYOUT_CLASS)
            val ctor = searchCls.declaredConstructors.firstOrNull {
                it.parameterCount == 3 &&
                    it.parameterTypes[0] == Context::class.java &&
                    it.parameterTypes[2] == Int::class.javaPrimitiveType
            }
            if (ctor != null) {
                module.hook(ctor)
                    .setId("appvault_picker_search_layout_init")
                    .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                    .intercept { chain ->
                        val result = chain.proceed()
                        runCatching {
                            (chain.thisObject as? View)?.let(::applySearchLayoutFit)
                        }.onFailure { L.e("event=appvault_picker_search_layout_init_failed", it) }
                        result
                    }
                hooked++
            }
            val methodC = searchCls.declaredMethods.firstOrNull {
                it.name == "c" && !Modifier.isStatic(it.modifiers) && it.parameterCount == 0
            }
            if (methodC != null) {
                module.hook(methodC)
                    .setId("appvault_picker_search_layout_resize")
                    .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                    .intercept { chain ->
                        val result = chain.proceed()
                        runCatching {
                            (chain.thisObject as? View)?.let(::applySearchLayoutFit)
                        }.onFailure { L.e("event=appvault_picker_search_layout_resize_failed", it) }
                        result
                    }
                hooked++
            }
            L.i("event=appvault_hook_installed target=SearchLayout")
        }.onFailure { L.e("event=appvault_picker_search_layout_hook_failed", it) }

        // B) SearchFilterCard (r8.m0): align "所有小部件" button and divider with nav items.
        runCatching {
            val cls = cl.loadClass("r8.m0")
            val onCreated = cls.declaredMethods.firstOrNull {
                it.name == "onViewHolderCreated" &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == View::class.java
            } ?: error("SearchFilterCard.onViewHolderCreated(View) not found")
            module.hook(onCreated)
                .setId("appvault_picker_search_filter_card")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (!HookPrefs.homeAssistantLayoutFit() || !isPadDevice(cl)) return@runCatching
                        val root = chain.getArg(0) as? View ?: return@runCatching
                        val res = root.resources
                        if (res.configuration.smallestScreenWidthDp < 600) return@runCatching
                        val spec = AppVaultLogic.computePickerSearchListSpec(res.displayMetrics.density)
                            ?: return@runCatching
                        val btnId = res.getIdentifier("layout_button", "id", ASSISTANT_PACKAGE)
                        if (btnId != 0) applySymmetricMargins(root.findViewById(btnId), spec.itemMarginHorizontalPx)
                        val iconId = res.getIdentifier("iv_icon", "id", ASSISTANT_PACKAGE)
                        val icon = if (iconId != 0) root.findViewById<View>(iconId) else null
                        val ilp = icon?.layoutParams as? android.view.ViewGroup.MarginLayoutParams
                        if (icon != null && ilp != null) {
                            ilp.width = spec.iconSizePx
                            ilp.height = spec.iconSizePx
                            ilp.topMargin = spec.filterIconMarginVerticalPx
                            ilp.bottomMargin = spec.filterIconMarginVerticalPx
                            ilp.leftMargin = spec.filterIconMarginStartPx
                            ilp.marginStart = spec.filterIconMarginStartPx
                            ilp.rightMargin = spec.filterIconMarginEndPx
                            ilp.marginEnd = spec.filterIconMarginEndPx
                            icon.layoutParams = ilp
                        }
                        val titleId = res.getIdentifier("tv_title", "id", ASSISTANT_PACKAGE)
                        if (titleId != 0) {
                            root.findViewById<android.widget.TextView>(titleId)
                                ?.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, spec.itemTitleTextSizeSp)
                        }
                        val divId = res.getIdentifier("divider", "id", ASSISTANT_PACKAGE)
                        if (divId != 0) applySymmetricMargins(root.findViewById(divId), spec.dividerMarginHorizontalPx)
                    }.onFailure { L.e("event=appvault_picker_search_filter_card_failed", it) }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=SearchFilterCard#onViewHolderCreated")
        }.onFailure { L.e("event=appvault_picker_search_filter_card_hook_failed", it) }

        // C) SearchHeaderCard (r8.n0): align "套装 / 更多" section header symmetrically.
        runCatching {
            val cls = cl.loadClass("r8.n0")
            val onCreated = cls.declaredMethods.firstOrNull {
                it.name == "onViewHolderCreated" &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == View::class.java
            } ?: error("SearchHeaderCard.onViewHolderCreated(View) not found")
            module.hook(onCreated)
                .setId("appvault_picker_search_header_card")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (!HookPrefs.homeAssistantLayoutFit() || !isPadDevice(cl)) return@runCatching
                        val root = chain.getArg(0) as? View ?: return@runCatching
                        val res = root.resources
                        if (res.configuration.smallestScreenWidthDp < 600) return@runCatching
                        val spec = AppVaultLogic.computePickerSearchListSpec(res.displayMetrics.density)
                            ?: return@runCatching
                        root.minimumHeight = spec.headerMinHeightPx
                        val containerId = res.getIdentifier("container", "id", ASSISTANT_PACKAGE)
                        val container = if (containerId != 0) root.findViewById<View>(containerId) else null
                        if (container != null) {
                            applySymmetricMargins(container, spec.innerMarginHorizontalPx)
                            container.setPaddingRelative(
                                container.paddingStart,
                                spec.headerPaddingVerticalPx,
                                container.paddingEnd,
                                spec.headerPaddingVerticalPx,
                            )
                        }
                        val titleId = res.getIdentifier("tv_title", "id", ASSISTANT_PACKAGE)
                        val tv = if (titleId != 0) root.findViewById<android.widget.TextView>(titleId) else null
                        if (tv != null) {
                            val tlp = tv.layoutParams as? android.view.ViewGroup.MarginLayoutParams
                            if (tlp != null && (tlp.leftMargin != 0 || tlp.marginStart != 0)) {
                                tlp.leftMargin = 0
                                tlp.marginStart = 0
                                tv.layoutParams = tlp
                            }
                            tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, spec.headerTitleTextSizeSp)
                        }
                    }.onFailure { L.e("event=appvault_picker_search_header_card_failed", it) }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=SearchHeaderCard#onViewHolderCreated")
        }.onFailure { L.e("event=appvault_picker_search_header_card_hook_failed", it) }

        // D) LargeScreenAppOrSuitSearchDelegate (s8.f): shared by Apps (r8.g0) and Suits (r8.h0).
        runCatching {
            val cls = listOf("s8.f", "s8.g")
                .mapNotNull { runCatching { cl.loadClass(it) }.getOrNull() }
                .firstOrNull { c ->
                    c.declaredMethods.any {
                        it.name == "c" && it.parameterCount == 1 &&
                            it.parameterTypes[0] == View::class.java
                    }
                } ?: error("LargeScreenAppOrSuitSearchDelegate class not found")
            val methodC = cls.declaredMethods.firstOrNull {
                it.name == "c" &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == View::class.java
            } ?: error("LargeScreenAppOrSuitSearchDelegate.c(View) not found")
            module.hook(methodC)
                .setId("appvault_picker_search_app_suit_row")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (!HookPrefs.homeAssistantLayoutFit() || !isPadDevice(cl)) return@runCatching
                        val root = chain.getArg(0) as? View ?: return@runCatching
                        val res = root.resources
                        if (res.configuration.smallestScreenWidthDp < 600) return@runCatching
                        val spec = AppVaultLogic.computePickerSearchListSpec(res.displayMetrics.density)
                            ?: return@runCatching
                        val itemId = res.getIdentifier("layout_item_content", "id", ASSISTANT_PACKAGE)
                        val item = if (itemId != 0) root.findViewById<View>(itemId) else null
                        val ilp = item?.layoutParams as? android.view.ViewGroup.MarginLayoutParams
                        if (item != null && ilp != null) {
                            var changed = false
                            if (ilp.height != spec.rowHeightPx) {
                                ilp.height = spec.rowHeightPx
                                changed = true
                            }
                            if (ilp.leftMargin != spec.itemMarginHorizontalPx || ilp.rightMargin != spec.itemMarginHorizontalPx ||
                                ilp.marginStart != spec.itemMarginHorizontalPx || ilp.marginEnd != spec.itemMarginHorizontalPx
                            ) {
                                ilp.leftMargin = spec.itemMarginHorizontalPx
                                ilp.rightMargin = spec.itemMarginHorizontalPx
                                ilp.marginStart = spec.itemMarginHorizontalPx
                                ilp.marginEnd = spec.itemMarginHorizontalPx
                                changed = true
                            }
                            if (changed) item.layoutParams = ilp
                        }
                        val iconId = res.getIdentifier("iv_icon", "id", ASSISTANT_PACKAGE)
                        val icon = if (iconId != 0) root.findViewById<View>(iconId) else null
                        val iclp = icon?.layoutParams as? android.view.ViewGroup.MarginLayoutParams
                        if (icon != null && iclp != null) {
                            iclp.width = spec.iconSizePx
                            iclp.height = spec.iconSizePx
                            iclp.leftMargin = spec.itemIconMarginStartPx
                            iclp.marginStart = spec.itemIconMarginStartPx
                            iclp.rightMargin = spec.itemIconMarginEndPx
                            iclp.marginEnd = spec.itemIconMarginEndPx
                            icon.layoutParams = iclp
                        }
                        val nameId = res.getIdentifier("tv_name", "id", ASSISTANT_PACKAGE)
                        if (nameId != 0) {
                            root.findViewById<android.widget.TextView>(nameId)
                                ?.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, spec.itemTitleTextSizeSp)
                        }
                        val arrowId = res.getIdentifier("iv_arrow_right", "id", ASSISTANT_PACKAGE)
                        val arrow = if (arrowId != 0) root.findViewById<View>(arrowId) else null
                        if (arrow != null) {
                            val alp = arrow.layoutParams as? android.view.ViewGroup.MarginLayoutParams
                            if (alp != null && (alp.leftMargin != spec.arrowMarginStartPx || alp.marginStart != spec.arrowMarginStartPx)) {
                                alp.leftMargin = spec.arrowMarginStartPx
                                alp.marginStart = spec.arrowMarginStartPx
                                arrow.layoutParams = alp
                            }
                            arrow.setPaddingRelative(
                                arrow.paddingStart,
                                arrow.paddingTop,
                                spec.arrowPaddingEndPx,
                                arrow.paddingBottom,
                            )
                        }
                    }.onFailure { L.e("event=appvault_picker_search_app_suit_row_failed", it) }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=LargeScreenAppOrSuitSearchDelegate#c")
        }.onFailure { L.e("event=appvault_picker_search_app_suit_row_hook_failed", it) }

        // E) MoreCard (r8.j0): align "查看全部..." horizontal margin symmetrically.
        runCatching {
            val cls = cl.loadClass("r8.j0")
            val onCreated = cls.declaredMethods.firstOrNull {
                it.name == "onViewHolderCreated" &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == View::class.java
            } ?: error("MoreCard.onViewHolderCreated(View) not found")
            module.hook(onCreated)
                .setId("appvault_picker_search_more_card")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (!HookPrefs.homeAssistantLayoutFit() || !isPadDevice(cl)) return@runCatching
                        val root = chain.getArg(0) as? View ?: return@runCatching
                        val res = root.resources
                        if (res.configuration.smallestScreenWidthDp < 600) return@runCatching
                        val spec = AppVaultLogic.computePickerSearchListSpec(res.displayMetrics.density)
                            ?: return@runCatching
                        applySymmetricMargins(root, spec.innerMarginHorizontalPx)
                    }.onFailure { L.e("event=appvault_picker_search_more_card_failed", it) }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=MoreCard#onViewHolderCreated")
        }.onFailure { L.e("event=appvault_picker_search_more_card_hook_failed", it) }

        // F) SearchDividerCard (r8.r): align divider inner container symmetrically.
        runCatching {
            val cls = resolveEntityClass(
                cl,
                listOf("r8.r", "r8.q"),
                "DividerEntity",
            ) { c ->
                c.declaredConstructors.any {
                    it.parameterCount == 2 &&
                        it.parameterTypes[0] == View::class.java &&
                        it.parameterTypes[1] == Boolean::class.javaPrimitiveType
                }
            } ?: error("SearchDividerCard class not found")
            val ctor = cls.declaredConstructors.firstOrNull {
                it.parameterCount == 2 &&
                    it.parameterTypes[0] == View::class.java &&
                    it.parameterTypes[1] == Boolean::class.javaPrimitiveType
            } ?: error("SearchDividerCard.<init>(View, boolean) not found")
            module.hook(ctor)
                .setId("appvault_picker_search_divider_card")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (!HookPrefs.homeAssistantLayoutFit() || !isPadDevice(cl)) return@runCatching
                        val root = chain.getArg(0) as? View ?: return@runCatching
                        val res = root.resources
                        if (res.configuration.smallestScreenWidthDp < 600) return@runCatching
                        val spec = AppVaultLogic.computePickerSearchListSpec(res.displayMetrics.density)
                            ?: return@runCatching
                        val divId = res.getIdentifier("divider", "id", ASSISTANT_PACKAGE)
                        val divParent = if (divId != 0) root.findViewById<View>(divId)?.parent as? View else null
                        if (divParent != null) {
                            applySymmetricMargins(divParent, spec.dividerMarginHorizontalPx)
                        }
                    }.onFailure { L.e("event=appvault_picker_search_divider_card_failed", it) }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=SearchDividerCard#<init>")
        }.onFailure { L.e("event=appvault_picker_search_divider_card_hook_failed", it) }

        // G) PickerSearchCenterAdapter: align Search Center headers, hot-word flexboxes, and divider.
        runCatching {
            val cls = cl.loadClass(PICKER_SEARCH_CENTER_ADAPTER_CLASS)
            val createVH = cls.declaredMethods.firstOrNull {
                it.name == "createBaseViewHolder" &&
                    !it.isSynthetic &&
                    !it.isBridge &&
                    it.parameterCount == 2 &&
                    it.parameterTypes[1] == Int::class.javaPrimitiveType
            } ?: cls.declaredMethods.firstOrNull {
                it.name == "createBaseViewHolder" &&
                    it.parameterCount == 2 &&
                    it.parameterTypes[1] == Int::class.javaPrimitiveType
            } ?: error("PickerSearchCenterAdapter.createBaseViewHolder not found")
            module.hook(createVH)
                .setId("appvault_picker_search_center_vh")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val holder = chain.proceed()
                    runCatching {
                        if (!HookPrefs.homeAssistantLayoutFit() || !isPadDevice(cl)) return@runCatching
                        if (holder == null) return@runCatching
                        val itemView = findFieldInHierarchy(holder.javaClass, "itemView")?.get(holder) as? View
                            ?: return@runCatching
                        val res = itemView.resources
                        if (res.configuration.smallestScreenWidthDp < 600) return@runCatching
                        val spec = AppVaultLogic.computePickerSearchListSpec(res.displayMetrics.density)
                            ?: return@runCatching
                        val historyTitleId = res.getIdentifier("pa_picker_history_title", "id", ASSISTANT_PACKAGE)
                        val historyDeleteId = res.getIdentifier("pa_picker_history_delete", "id", ASSISTANT_PACKAGE)
                        val flexId = res.getIdentifier("search_center_hot_word_flexbox_view", "id", ASSISTANT_PACKAGE)
                        val listId = res.getIdentifier("search_center_hot_word_list_view", "id", ASSISTANT_PACKAGE)
                        val dividerId = res.getIdentifier("search_center_divider", "id", ASSISTANT_PACKAGE)
                        when {
                            historyTitleId != 0 && itemView.findViewById<View>(historyTitleId) != null -> {
                                if (historyDeleteId != 0 && itemView.findViewById<View>(historyDeleteId) != null) {
                                    itemView.setPaddingRelative(
                                        spec.innerMarginHorizontalPx,
                                        itemView.paddingTop,
                                        spec.innerMarginHorizontalPx,
                                        itemView.paddingBottom,
                                    )
                                } else {
                                    applySymmetricMargins(itemView, spec.innerMarginHorizontalPx)
                                }
                            }
                            (flexId != 0 && itemView.id == flexId) || (listId != 0 && itemView.id == listId) -> {
                                itemView.setPaddingRelative(
                                    spec.innerMarginHorizontalPx,
                                    itemView.paddingTop,
                                    spec.innerMarginHorizontalPx,
                                    itemView.paddingBottom,
                                )
                            }
                            dividerId != 0 && itemView.id == dividerId -> {
                                applySymmetricMargins(itemView, spec.dividerMarginHorizontalPx)
                            }
                        }
                    }.onFailure { L.e("event=appvault_picker_search_center_vh_failed", it) }
                    holder
                }
            hooked++
            L.i("event=appvault_hook_installed target=PickerSearchCenterAdapter#createBaseViewHolder")
        }.onFailure { L.e("event=appvault_picker_search_center_vh_hook_failed", it) }

        // H) FilterLayout.b(): widen right-pane filter bar across both columns on tablet.
        runCatching {
            val cls = cl.loadClass(FILTER_LAYOUT_CLASS)
            val methodB = cls.declaredMethods.firstOrNull {
                it.name == "b" && !Modifier.isStatic(it.modifiers) && it.parameterCount == 0
            } ?: error("FilterLayout.b() not found")
            val replaceField = findFieldInHierarchy(cls, "h")
            module.hook(methodB)
                .setId("appvault_picker_filter_layout_width")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (!HookPrefs.homeAssistantLayoutFit() || !isPadDevice(cl)) return@runCatching
                        val view = chain.thisObject as? View ?: return@runCatching
                        val res = view.resources
                        if (res.configuration.smallestScreenWidthDp < 600) return@runCatching
                        val lp = view.layoutParams as? android.widget.LinearLayout.LayoutParams ?: return@runCatching
                        val density = res.displayMetrics.density
                        val w42Px = dimenPx(res, "pa_widget_size_type_42_width")
                        val colGapPx = dimenPx(res, "pa_picker_home_list_item_group_padding")
                            .takeIf { it > 0 } ?: (22f * density).roundToInt()
                        val parentW = (view.parent as? View)?.width ?: 0
                        val isLandscape = res.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                        val isReplace = runCatching { replaceField?.getBoolean(view) ?: false }.getOrDefault(false)
                        val targetW = AppVaultLogic.computePadFilterLayoutWidthPx(
                            w42Px = w42Px,
                            colGapPx = colGapPx,
                            parentWidthPx = parentW,
                            density = density,
                            isLandscape = isLandscape,
                            isReplace = isReplace,
                        ) ?: return@runCatching
                        if (lp.width != targetW || lp.gravity != android.view.Gravity.CENTER_HORIZONTAL) {
                            lp.width = targetW
                            lp.gravity = android.view.Gravity.CENTER_HORIZONTAL
                            view.layoutParams = lp
                        }
                    }.onFailure { L.e("event=appvault_picker_filter_layout_width_failed", it) }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=FilterLayout#b")
        }.onFailure { L.e("event=appvault_picker_filter_layout_width_hook_failed", it) }

        return hooked > 0
    }

    private fun invokeGetContext(target: Any): Context? =
        findMethodInHierarchy(target.javaClass, "getContext")?.invoke(target) as? Context

    private fun updateDiamondCellTextViews(vg: android.view.ViewGroup, textSizeSp: Float) {
        for (i in 0 until vg.childCount) {
            val child = vg.getChildAt(i)
            when (child) {
                is android.widget.TextView -> {
                    child.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, textSizeSp)
                    child.maxLines = 1
                    child.ellipsize = android.text.TextUtils.TruncateAt.END
                }
                is android.view.ViewGroup -> updateDiamondCellTextViews(child, textSizeSp)
            }
        }
    }

    private fun resolveDragHelperMethod(cl: ClassLoader): Method? {
        val candidates = (listOf("o9.b", "o9.c") + ('a'..'z').map { "o9.$it" }).distinct()
        for (name in candidates) {
            val cls = runCatching { cl.loadClass(name) }.getOrNull() ?: continue
            val m = cls.declaredMethods.firstOrNull {
                it.name == "d" && it.parameterCount == 6 &&
                    it.parameterTypes[3].name == ITEM_INFO_CLASS &&
                    it.parameterTypes[4] == Int::class.javaPrimitiveType
            }
            if (m != null) return m
        }
        return null
    }

    private fun findMethodInHierarchy(cls: Class<*>, name: String): Method? {
        var c: Class<*>? = cls
        while (c != null) {
            runCatching { return c!!.getDeclaredMethod(name).apply { isAccessible = true } }
            c = c.superclass
        }
        return null
    }

    private fun resolvePagingSpanLookupClass(cl: ClassLoader): Class<*>? {
        runCatching { return cl.loadClass(PAGING_SPAN_SIZE_LOOKUP_CLASS) }
        val baseName = "com.miui.personalassistant.picker.core.page.BasicPagingListFragment"
        runCatching {
            val baseCls = cl.loadClass(baseName)
            val found = baseCls.declaredClasses.firstOrNull {
                it.superclass?.name?.endsWith("SpanSizeLookup") == true
            }
            if (found != null) return found
        }
        for (ch in 'a'..'z') {
            val candidate = runCatching { cl.loadClass("$baseName$$ch") }.getOrNull() ?: continue
            if (candidate.superclass?.name?.endsWith("SpanSizeLookup") == true) return candidate
        }
        return null
    }

    private fun resolveGridSpanCount(fragment: Any): Int {
        runCatching {
            var c: Class<*>? = fragment.javaClass
            while (c != null && c.name != "java.lang.Object") {
                for (f in c.declaredFields) {
                    if (f.type.name.endsWith("RecyclerView")) {
                        f.isAccessible = true
                        val rv = f.get(fragment) ?: continue
                        val lm = rv.javaClass.getMethod("getLayoutManager").invoke(rv) ?: continue
                        val count = lm.javaClass.getMethod("getSpanCount").invoke(lm) as? Int
                        if (count != null && count > 0) return count
                    }
                }
                c = c.superclass
            }
        }
        val orientation = runCatching {
            val ctx = fragment.javaClass.getMethod("getContext").invoke(fragment) as? Context
            ctx?.resources?.configuration?.orientation
        }.getOrNull()
        return if (orientation == Configuration.ORIENTATION_LANDSCAPE) 2 else 1
    }

    /** 去掉「快捷功能」条目的 14dp 上边距，让它和「推荐」贴在一起。 */
    private fun clearShortcutNavItemMargin(holder: Any?) {
        if (holder == null) return
        val type = runCatching {
            holder.javaClass.getMethod("getItemViewType").invoke(holder) as? Int
        }.getOrNull() ?: return
        if (type != NAV_ITEM_TYPE_SHORTCUT) return
        val itemView = runCatching {
            holder.javaClass.getField("itemView").get(holder) as? android.view.View
        }.getOrNull() ?: return
        val lp = itemView.layoutParams as? android.view.ViewGroup.MarginLayoutParams ?: return
        if (lp.topMargin == 0) return
        lp.topMargin = 0
        itemView.layoutParams = lp
    }

    /** 「快捷功能」条目的标题（宿主资源 `pa_shortcut_widget_label`，取不到就退回中文）。 */
    @Volatile
    private var shortcutEntryTitle: String? = null

    private fun resolveShortcutTitle(fragment: Any): String {
        shortcutEntryTitle?.let { return it }
        val ctx = runCatching {
            fragment.javaClass.getMethod("getContext").invoke(fragment) as? Context
        }.getOrNull()
        val res = ctx?.resources
        val id = res?.getIdentifier("pa_shortcut_widget_label", "string", ASSISTANT_PACKAGE) ?: 0
        val title = if (id != 0) {
            runCatching { res!!.getString(id) }.getOrDefault("快捷功能")
        } else {
            "快捷功能"
        }
        shortcutEntryTitle = title
        return title
    }

    private fun injectShortcutNavItem(
        fragment: Any,
        vmField: Field,
        getList: Method,
        getContentType: Method,
        contentCtor: java.lang.reflect.Constructor<*>,
        expandCtor: java.lang.reflect.Constructor<*>,
    ) {
        val vm = vmField.get(fragment) ?: return
        @Suppress("UNCHECKED_CAST")
        val list = getList.invoke(vm) as? MutableList<Any> ?: return
        synchronized(list) {
            val types = list.map { getContentType.invoke(it) as? Int }
            if (NAV_ITEM_TYPE_SHORTCUT in types) return
            val recommendIndex = types.indexOf(NAV_ITEM_TYPE_RECOMMEND)
            if (recommendIndex < 0) return
            val expand = expandCtor.newInstance(
                resolveShortcutTitle(fragment),
                "",
                "",
                "",
                "",
                -1L,
                null,
            )
            val content = contentCtor.newInstance(
                "",
                NAV_ITEM_TYPE_SHORTCUT,
                "",
                expand,
                0,
            )
            list.add(recommendIndex + 1, content)
            L.i("event=appvault_shortcut_entry_added index=${recommendIndex + 1}")
        }
    }

    private fun appendShortcutPage(
        fragment: Any,
        childField: Field,
        directCtor: java.lang.reflect.Constructor<*>,
    ) {
        @Suppress("UNCHECKED_CAST")
        val children = childField.get(fragment) as? MutableList<Any> ?: return
        if (children.any { it.javaClass.name == PICKER_SERVICE_DIRECT_FRAGMENT_CLASS }) return
        val page = directCtor.newInstance()
        val args = runCatching {
            fragment.javaClass.getMethod("getArguments").invoke(fragment) as? android.os.Bundle
        }.getOrNull()
        if (args != null) {
            runCatching {
                page.javaClass.getMethod("setArguments", android.os.Bundle::class.java)
                    .invoke(page, args)
            }
        }
        val navigator = runCatching {
            fragment.javaClass.getMethod("getFragmentNavigator").invoke(fragment)
        }.getOrNull()
        if (navigator != null) {
            page.javaClass.methods.firstOrNull {
                it.name == "setFragmentNavigator" && it.parameterCount == 1
            }?.let { runCatching { it.invoke(page, navigator) } }
        }
        children.add(page)
        L.i("event=appvault_shortcut_page_added count=${children.size}")
    }

    private fun applyGridFix(ctx: Context, adapter: Any?, fields: CellFields) {
        val cfg = ctx.resources.configuration
        // 只改平板，手机交给宿主原本的竖屏/横屏比例。
        if (cfg.smallestScreenWidthDp < 600) return

        val metrics = ctx.resources.displayMetrics
        val shortEdgePx = minOf(metrics.widthPixels, metrics.heightPixels)
        val availableWidthPx = metrics.widthPixels
        val edgeId = ctx.resources.getIdentifier(
            "pa_home_content_width_padding_horizontal",
            "dimen",
            ASSISTANT_PACKAGE,
        )
        val edge = if (edgeId != 0) {
            runCatching { ctx.resources.getDimensionPixelSize(edgeId) }.getOrDefault(0)
        } else 0
        val spec = AppVaultLogic.computeGridSpec(
            shortEdgePx = shortEdgePx,
            availableWidthPx = availableWidthPx,
            edgePaddingPx = edge,
            zoomPercent = HookPrefs.homeWidgetZoomPercent(),
            baseRatio = BASE_GRID_WIDTH_RATIO,
        ) ?: return

        fields.cellWidth.setInt(null, spec.cellSize)
        fields.cellHeight.setInt(null, spec.cellSize)
        fields.contentWidth.setInt(null, spec.contentWidth)

        val applied = "shortEdge=$shortEdgePx avail=$availableWidthPx " +
            "contentWidth=${spec.contentWidth} cell=${spec.cellSize} ratio=${spec.ratio} " +
            "fields=${fields.cellWidth.name}/${fields.cellHeight.name}/${fields.contentWidth.name} " +
            "actual=${fields.cellWidth.getInt(null)}/${fields.contentWidth.getInt(null)}"
        if (applied != lastApplied) {
            lastApplied = applied
            L.i("event=appvault_grid_applied $applied")
        }
    }
}
