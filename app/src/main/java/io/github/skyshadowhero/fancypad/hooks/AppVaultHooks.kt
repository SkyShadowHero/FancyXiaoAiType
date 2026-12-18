package io.github.skyshadowhero.fancypad.hooks

import android.content.Context
import android.content.res.Configuration
import android.util.DisplayMetrics
import android.view.Window
import android.view.WindowManager
import io.github.libxposed.api.XposedInterface
import io.github.skyshadowhero.fancypad.L
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.WeakHashMap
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
 * - 把平板被减半的卡片 span 恢复成原始规格（2x2 保持 2x2）。
 *
 * 所有值都必须重启智能助理进程后才会完全生效（布局/卡片只在创建时读这些值）。
 *
 * ## 版本容错
 *
 * `CellConfig` 被 R8 混淆成 `i6.a`，字段名也可能随版本变化；这里通过反射找静态字段，
 * 找不到就放弃本次 Hook，不向宿主抛异常。当前适配版本 25.41.91.00。
 */
class AppVaultHooks(private val module: XposedInterface) {

    private companion object {
        const val CELL_CONFIG_CLASS = "i6.a"
        const val ASSISTANT_PACKAGE = "com.miui.personalassistant"
        /** 100% 缩放对应的屏幕短边占比（内部基准，不在界面展示）。 */
        const val BASE_GRID_WIDTH_RATIO = 0.45f
        const val CARD_SPAN_CLASS = "com.miui.personalassistant.picker.util.f"
        const val ITEM_INFO_CLASS = "com.miui.personalassistant.widget.entity.ItemInfo"
        const val SERVICE_WIDGET_FACTORY_CLASS =
            "com.miui.personalassistant.service.servicedelivery.a"
        const val DRAG_STACK_CLASS =
            "com.miui.personalassistant.homepage.cell.drag.v"
        const val BOTTOM_SHEET_BEHAVIOR_CLASS = "miuix.bottomsheet.BottomSheetBehavior"
        const val EDIT_APPWIDGET_FRAGMENT_CLASS =
            "com.miui.personalassistant.widget.edit.EditAppWidgetFragment"
        const val MAML_EDIT_FRAGMENT_CLASS =
            "com.miui.personalassistant.maml.edit.MamlEditFragment"
        const val PICKER_HOME_ACTIVITY_CLASS =
            "com.miui.personalassistant.picker.business.home.pages.PickerHomeActivity"
        const val PICKER_FILTER_FRAGMENT_CLASS =
            "com.miui.personalassistant.picker.business.filter.PickerFilterFragment"
        const val BASIC_FRAGMENT_CLASS =
            "com.miui.personalassistant.picker.fragment.BasicFragment"
        const val DRAG_HELPER_CLASS = "o9.c"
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
        const val PAGING_SPAN_SIZE_LOOKUP_CLASS =
            "com.miui.personalassistant.picker.core.page.BasicPagingListFragment\$d"
    }

    @Volatile
    private var installed = false

    /** 标记当前线程正在构造「快捷功能」页请求，供网络拦截器替换 terminal。 */
    private val shortcutPageRequest = ThreadLocal<Boolean>()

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
    private var spanFields: SpanFields? = null

    @Volatile
    private var lastApplied = ""

    private val resizedParents = WeakHashMap<Any, Boolean>()

    /** 宿主 picker 的 openSource：1=负一屏，2=桌面，3=其他；-1=未知（按负一屏处理）。 */
    @Volatile
    private var pickerOpenSource: Int = -1

    /** 记录 ItemInfo 被我们放大前的宿主原始 span，供「添加到桌面」时还原。 */
    private val hostSpans = WeakHashMap<Any, Pair<Int, Int>>()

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

        // 1) 网格尺寸：宿主每次初始化 CellConfig 后重算 cellWidth / contentWidth。
        runCatching {
            val cellCls = cl.loadClass(CELL_CONFIG_CLASS)
            val fields = resolveCellFields(cellCls) ?: error("CellConfig fields not found")
            cellFields = fields
            val init = cellCls.declaredMethods.firstOrNull {
                it.name == "b" && Modifier.isStatic(it.modifiers) && it.parameterCount == 2
            } ?: error("CellConfig.b(Context, DeviceAdapter) not found")
            module.hook(init)
                .setId("appvault_cell_config")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (HookPrefs.homeOptimizeEnabled() && isNegativeScreenContext()) {
                            val ctx = chain.getArg(0) as? Context
                            if (ctx != null) {
                                applyGridFix(ctx, chain.getArg(1), fields)
                            }
                        }
                    }
                    result
                }
            ok++
            L.i("event=appvault_hook_installed target=CellConfig")
        }.onFailure { L.e("event=appvault_cell_config_hook_failed", it) }

        // 2) 关键修复：平板下宿主把卡片 span 减半（2x2 → 1x1、4x2 → 2x1）。
        //    这里在 CardSpanUtil.a 之后把 configSpan 恢复回 span，新添加的小部件就按
        //    声明的 2x2 / 4x2 等原始规格摆放。8x4 超过 4 列网格，保持宿主的 4x2。
        runCatching {
            val itemCls = cl.loadClass(ITEM_INFO_CLASS)
            val fields = SpanFields(
                itemCls.getField("spanX"),
                itemCls.getField("spanY"),
                itemCls.getField("configSpanX"),
                itemCls.getField("configSpanY"),
            )
            spanFields = fields
            val spanCls = cl.loadClass(CARD_SPAN_CLASS)
            val setSpan = spanCls.declaredMethods.firstOrNull {
                it.name == "a" && Modifier.isStatic(it.modifiers) && it.parameterCount == 2
            } ?: error("CardSpanUtil.a(ItemInfo, int) not found")
            module.hook(setSpan)
                .setId("appvault_card_span")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (HookPrefs.homeOptimizeEnabled() && isNegativeScreenContext()) {
                            val info = chain.getArg(0)
                            if (info != null) restoreSpans(info, fields)
                        }
                    }
                    result
                }
            ok++
            L.i("event=appvault_hook_installed target=CardSpanUtil")
        }.onFailure { L.e("event=appvault_card_span_hook_failed", it) }

        // 3) 服务卡片走 AppWidgetFactoryImpl.create，同样把 2x2 写成 1x1；恢复成 2x2。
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
                        if (HookPrefs.homeOptimizeEnabled() &&
                            isNegativeScreenContext() &&
                            result != null
                        ) {
                            val tag = result.javaClass.getMethod("getTag").invoke(result)
                            if (tag != null) restoreSpans(tag, fields)
                        }
                    }
                    result
                }
            ok++
            L.i("event=appvault_hook_installed target=AppWidgetFactoryImpl")
        }.onFailure { L.e("event=appvault_service_widget_span_hook_failed", it) }

        // 4) 平板默认禁用拖拽堆叠：DragStackController 的 c=false。开关打开时把它
        //    改回 true，让拖到同类小部件上时可以创建/加入堆叠。
        runCatching {
            val dragCls = cl.loadClass(DRAG_STACK_CLASS)
            val enabled = dragCls.getDeclaredField("c").apply { isAccessible = true }
            val ctor = dragCls.getDeclaredConstructor()
            module.hook(ctor)
                .setId("appvault_drag_stack")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (HookPrefs.homeStackEnabled()) {
                            val self = chain.getThisObject()
                            if (!enabled.getBoolean(self)) {
                                enabled.setBoolean(self, true)
                                L.i("event=appvault_stack_unlocked")
                            }
                        }
                    }.onFailure { L.e("event=appvault_stack_unlock_failed", it) }
                    result
                }
            ok++
            L.i("event=appvault_hook_installed target=DragStackController")
        }.onFailure { L.e("event=appvault_drag_stack_hook_failed", it) }

        // 5) 手机版智能助理把浮动底部弹层的宽度写死为 392dp；这样在平板上
        //    2 列小部件卡片会挤出可见区域。开关打开时改为平板布局的设计宽度。
        runCatching {
            val behaviorCls = cl.loadClass(BOTTOM_SHEET_BEHAVIOR_CLASS)
            val floatingWidth = behaviorCls.getDeclaredField("e0").apply { isAccessible = true }
            val heightRatio = behaviorCls.getDeclaredField("g0").apply { isAccessible = true }
            val ctor = behaviorCls.getDeclaredConstructor(
                Context::class.java,
                android.util.AttributeSet::class.java,
            )
            module.hook(ctor)
                .setId("appvault_sheet_width")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (HookPrefs.homeAssistantLayoutFit()) {
                            val ctx = chain.getArg(0) as? Context ?: return@runCatching
                            if (ctx.resources.configuration.smallestScreenWidthDp >= 600) {
                                val id = ctx.resources.getIdentifier(
                                    "pa_layout_picker_activity_content_width",
                                    "dimen",
                                    ASSISTANT_PACKAGE,
                                )
                                if (id != 0) {
                                    val target = ctx.resources.getDimensionPixelSize(id)
                                    val self = chain.getThisObject()
                                    if (target > floatingWidth.getInt(self)) {
                                        floatingWidth.setInt(self, target)
                                        L.i("event=appvault_sheet_width width=$target")
                                    }
                                    // 弹层内容高度固定；把行为高度对齐到内容高度，去掉底部空白。
                                    val contentHeightId = ctx.resources.getIdentifier(
                                        "pa_setting_fragment_height",
                                        "dimen",
                                        ASSISTANT_PACKAGE,
                                    )
                                    if (contentHeightId != 0) {
                                        val contentHeight =
                                            ctx.resources.getDimensionPixelSize(contentHeightId)
                                        val screenHeight =
                                            ctx.resources.displayMetrics.heightPixels
                                        if (contentHeight > 0 && screenHeight > 0) {
                                            val targetRatio =
                                                contentHeight.toFloat() / screenHeight
                                            if (targetRatio in 0.1f..0.98f &&
                                                heightRatio.getFloat(self) > targetRatio
                                            ) {
                                                heightRatio.setFloat(self, targetRatio)
                                                L.i("event=appvault_sheet_height ratio=$targetRatio")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }.onFailure { L.e("event=appvault_sheet_width_failed", it) }
                    result
                }
            ok++
            L.i("event=appvault_hook_installed target=BottomSheetBehavior")
        }.onFailure { L.e("event=appvault_sheet_width_hook_failed", it) }

        // 6) 编辑页顶部预览缩到 50%，并把预览占位高度一起减半，把空间让给滚动区。
        hookPreviewResize(
            cl,
            EDIT_APPWIDGET_FRAGMENT_CLASS,
            findMethod(cl, EDIT_APPWIDGET_FRAGMENT_CLASS, "w", Int::class.javaPrimitiveType!!),
            "appvault_preview_appwidget",
        )
        hookPreviewResize(
            cl,
            MAML_EDIT_FRAGMENT_CLASS,
            findMethod(cl, MAML_EDIT_FRAGMENT_CLASS, "D", String::class.java),
            "appvault_preview_maml",
        )

        // 7) 负一屏作用域隔离：记录 picker 来源；添加小部件时按目标决定是否恢复 span，
        //    添加到桌面则还原宿主原始 span，保证桌面布局不被放大。
        if (hookPickerScope(cl)) ok++

        // 8) 手机版智能助理跑在平板上时，PhoneDeviceAdapter 不处理横竖屏旋转
        //    （只会强制把所有配置改回竖屏）。这里在平板旋转后重算网格、通知内容视图
        //    重新布局，并重新应用滑出进度，避免空白和负一屏整体偏到右侧。
        if (hookPadOrientation(cl)) ok++

        // 9) 「快捷功能」（1x1 快捷卡片）入口：宿主只给折叠屏加导航入口、只给非平板
        //    创建内容页，平板的小部件选择器里因此完全没有这一项。开关打开时补回来，
        //    放在「推荐」下面。
        if (hookShortcutEntry(cl)) ok++

        if (ok > 0) installed = true
        L.i("event=appvault_install_done hooks=$ok")
        return ok > 0
    }

    /** 平板把 span 减半；把 configSpan（原声明规格）恢复回 span。 */
    private fun restoreSpans(info: Any, fields: SpanFields) {
        val cfgX = fields.configSpanX.getInt(info)
        val cfgY = fields.configSpanY.getInt(info)
        // CellLayout 固定 4 列；8x4 等超出网格的规格保持宿主在平板上的 4x2。
        if (cfgX in 1..4 && cfgY in 1..4) {
            if (!hostSpans.containsKey(info)) {
                hostSpans[info] = fields.spanX.getInt(info) to fields.spanY.getInt(info)
            }
            fields.spanX.setInt(info, cfgX)
            fields.spanY.setInt(info, cfgY)
        }
    }

    /** 桌面添加：把之前被负一屏优化改大的 span 还原成宿主原始值。 */
    private fun restoreHostSpans(info: Any, fields: SpanFields) {
        val original = hostSpans[info] ?: return
        fields.spanX.setInt(info, original.first)
        fields.spanY.setInt(info, original.second)
    }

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
        val w = byName["a"] ?: staticInts[0]
        val h = byName["b"] ?: staticInts[1]
        val content = byName["g"] ?: staticInts[3]
        if (w === h || w === content || h === content) {
            return null
        }
        return CellFields(w, h, content)
    }

    private fun findMethod(cl: ClassLoader, className: String, name: String, param: Class<*>): java.lang.reflect.Method? =
        runCatching { cl.loadClass(className).getDeclaredMethod(name, param) }.getOrNull()

    private fun hookPreviewResize(
        cl: ClassLoader,
        className: String,
        method: java.lang.reflect.Method?,
        id: String,
    ) {
        if (method == null) {
            L.w("event=appvault_preview_method_missing class=$className")
            return
        }
        runCatching {
            val cls = cl.loadClass(className)
            val containerField = cls.getDeclaredField("d").apply { isAccessible = true }
            val parentField = cls.getDeclaredField("j").apply { isAccessible = true }
            module.hook(method)
                .setId(id)
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (HookPrefs.homeAssistantLayoutFit()) {
                            halfPreview(chain.getThisObject(), containerField, parentField)
                        }
                    }.onFailure { L.e("event=${id}_failed", it) }
                    result
                }
            L.i("event=appvault_hook_installed target=$className#$id")
        }.onFailure { L.e("event=${id}_hook_failed", it) }
    }

    private fun halfPreview(fragment: Any, containerField: Field, parentField: Field) {
        val container = containerField.get(fragment) as? android.view.View ?: return
        val lp = container.layoutParams ?: return
        if (lp.width > 0 && lp.height > 0) {
            lp.width = (lp.width * 0.5f).roundToInt().coerceAtLeast(1)
            lp.height = (lp.height * 0.5f).roundToInt().coerceAtLeast(1)
            container.layoutParams = lp
        }
        val parent = parentField.get(fragment) as? android.view.View ?: return
        val res = parent.resources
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
                    ?: error("SlidingPaneStateManager field not found")
            val windowField = findFieldByTypeName(overlayCls, "android.view.Window")
            val deviceAdapterCls = cl.loadClass(DEVICE_ADAPTER_CLASS)
            val cellConfigCls = cl.loadClass(CELL_CONFIG_CLASS)
            val refreshGrid = cellConfigCls.getMethod(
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
            val stateApply = stateManagerField.type.getMethod("e")
            val onConfig = cls.declaredMethods.firstOrNull {
                it.name == "onConfigurationChanged" &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == Configuration::class.java
            } ?: error("PhoneDeviceAdapter.onConfigurationChanged not found")

            module.hook(onConfig)
                .setId("appvault_pad_orientation")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val adapter = chain.getThisObject()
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
        stateManagerField: Field,
        stateApply: Method,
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
        runCatching {
            stateManagerField.get(overlay)?.let { stateApply.invoke(it) }
        }.onFailure { L.e("event=appvault_pad_rotation_state_failed", it) }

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
                        val value = sourceField.getInt(chain.getThisObject())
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
                    pickerOpenSource = -1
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
                        val value = sourceField.getInt(chain.getThisObject())
                        if (value in 1..3) pickerOpenSource = value
                    }.onFailure { L.e("event=appvault_picker_filter_source_failed", it) }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=PickerFilterFragment#onCreate")
        }.onFailure { L.e("event=appvault_picker_filter_source_hook_failed", it) }

        // 更换小部件：openSource!=1 时目标是桌面，换之前把 span 还原成宿主原始值。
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
                        val source = findFieldInHierarchy(cls, "mOpenSource")
                            ?.getInt(chain.getThisObject()) ?: -1
                        val info = chain.getArg(0)
                        if (HookPrefs.homeOptimizeEnabled() && info != null && source != 1) {
                            restoreHostSpans(info, fields)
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
                        val dest = chain.getArg(1) as? Int
                        val info = chain.getArg(2)
                        if (HookPrefs.homeOptimizeEnabled() && info != null) {
                            when (dest) {
                                1 -> restoreSpans(info, fields)
                                2 -> restoreHostSpans(info, fields)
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
            val cls = cl.loadClass(DRAG_HELPER_CLASS)
            val drag = cls.declaredMethods.firstOrNull {
                it.name == "d" && it.parameterCount == 6 &&
                    it.parameterTypes[3].name == ITEM_INFO_CLASS
            } ?: error("DragHelper.d(6) not found")
            module.hook(drag)
                .setId("appvault_drag_widget_scope")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    runCatching {
                        val dest = chain.getArg(4) as? Int
                        val info = chain.getArg(3)
                        if (HookPrefs.homeOptimizeEnabled() && info != null) {
                            when (dest) {
                                1 -> restoreSpans(info, fields)
                                2 -> restoreHostSpans(info, fields)
                            }
                        }
                    }.onFailure { L.e("event=appvault_drag_widget_scope_failed", it) }
                    chain.proceed()
                }
            hooked++
            L.i("event=appvault_hook_installed target=DragHelper#d")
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
    private fun hookShortcutEntry(cl: ClassLoader): Boolean {
        val padCheck = runCatching {
            cl.loadClass(DEVICE_UTIL_CLASS).getMethod("B")
        }.getOrNull()
        if (padCheck == null) {
            L.w("event=appvault_shortcut_entry_pad_check_missing")
            return false
        }
        fun isPad(): Boolean =
            runCatching { padCheck.invoke(null) as? Boolean ?: false }.getOrDefault(false)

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
                        if (HookPrefs.homeShortcutEntryEnabled() && isPad()) {
                            injectShortcutNavItem(
                                chain.getThisObject(),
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
                        if (HookPrefs.homeShortcutEntryEnabled() && isPad()) {
                            appendShortcutPage(chain.getThisObject(), childField, directCtor)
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
                    runCatching {
                        if (HookPrefs.homeShortcutEntryEnabled() && isPad()) {
                            clearShortcutNavItemMargin(chain.getArgs()[0])
                        }
                    }.onFailure { L.e("event=appvault_shortcut_entry_gap_failed", it) }
                    chain.proceed()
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
            val cls = cl.loadClass(NET_COMMON_PARAMS_CLASS)
            val buildEnv = cls.declaredMethods.firstOrNull {
                it.name == "a" && Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 2 &&
                    it.parameterTypes[0] == Context::class.java &&
                    it.parameterTypes[1] == String::class.java
            } ?: error("$NET_COMMON_PARAMS_CLASS.a(Context, String) not found")
            module.hook(buildEnv)
                .setId("appvault_shortcut_env_signal")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    try {
                        runCatching {
                            if (HookPrefs.homeShortcutEntryEnabled() && isPad() &&
                                shortcutPageRequest.get() == true
                            ) {
                                val json = result as? org.json.JSONObject
                                val oldTerminal = json?.optString("terminal")
                                if (json != null && oldTerminal != "phone") {
                                    json.put("terminal", "phone")
                                }
                                L.i(
                                    "event=appvault_shortcut_env " +
                                        "oldTerminal=$oldTerminal newTerminal=phone",
                                )
                            }
                        }.onFailure { L.e("event=appvault_shortcut_env_failed", it) }
                    } finally {
                        shortcutPageRequest.remove()
                    }
                    result
                }
            hooked++
            L.i("event=appvault_hook_installed target=CommonParamsUtil")
        }.onFailure { L.e("event=appvault_shortcut_env_hook_failed", it) }

        // 6) 平板端快捷功能卡片转换：宿主在平板上走 GridDisplayTransformer，
        //    它要求卡片带 gridId，而服务端 pageType=16 的卡片是手机端分组格式
        //    （无 gridId），会被整批丢弃为 displayCount=0。这里把 cardType=16 的
        //    列表改交给 DefaultDisplayTransformer 分组（4 个一组），再走
        //    QuickFunctionCardConverter → cardType=38。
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
                    var handled: Any? = null
                    if (HookPrefs.homeShortcutEntryEnabled() && isPad()) {
                        runCatching {
                            val list = chain.getArg(0) as? List<*>
                            val quickOnly = !list.isNullOrEmpty() && list.all {
                                it != null && runCatching {
                                    it.javaClass.getMethod("getCardType")
                                        .invoke(it) == QUICK_FUNCTION_CARD_TYPE
                                }.getOrDefault(false)
                            }
                            if (quickOnly) {
                                val cache = chain.getArg(1) as? Boolean ?: false
                                val transformer = transformerCls.getDeclaredConstructor().newInstance()
                                transformerCls.getField("a").setBoolean(transformer, cache)
                                val transformed = transformerCls
                                    .getMethod("a", List::class.java)
                                    .invoke(transformer, list)
                                if (transformed != null) {
                                    L.i("event=appvault_shortcut_transform cards=${list.size}")
                                    handled = transformed
                                }
                            }
                        }.onFailure { L.e("event=appvault_shortcut_transform_failed", it) }
                    }
                    handled ?: chain.proceed()
                }
            hooked++
            L.i("event=appvault_hook_installed target=DisplayCardConverterManager")
        }.onFailure { L.e("event=appvault_shortcut_transform_hook_failed", it) }

        // 7) 平板横屏的 GridLayoutManager 是 2 列，但「快捷功能」页的卡片
        //    是手机端单列分组（cardType=16 → 38、1002 分组标题），必须占满整行，
        //    否则标题和 4 个快捷入口会被拆到左右两列里交错显示。
        runCatching {
            val cls = cl.loadClass(PAGING_SPAN_SIZE_LOOKUP_CLASS)
            val getSpan = cls.declaredMethods.firstOrNull {
                it.name == "c" && it.parameterCount == 1 &&
                    it.parameterTypes[0] == Int::class.javaPrimitiveType &&
                    it.returnType == Int::class.javaPrimitiveType
            } ?: error("$PAGING_SPAN_SIZE_LOOKUP_CLASS.c(int) not found")
            val fragmentField = cls.declaredFields.firstOrNull {
                it.type.name == PICKER_HOME_FRAGMENT_CLASS
            } ?: cls.declaredFields.firstOrNull {
                it.type.name == "com.miui.personalassistant.picker.core.page.BasicPagingListFragment"
            } ?: error("$PAGING_SPAN_SIZE_LOOKUP_CLASS fragment field not found")

            module.hook(getSpan)
                .setId("appvault_shortcut_span")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    if (HookPrefs.homeShortcutEntryEnabled() && isPad()) {
                        val owner = runCatching {
                            fragmentField.get(chain.getThisObject())
                        }.getOrNull()
                        if (owner != null && owner.javaClass.name == PICKER_SERVICE_DIRECT_FRAGMENT_CLASS) {
                            return@intercept 2
                        }
                    }
                    chain.proceed()
                }
            hooked++
            L.i("event=appvault_hook_installed target=PagingSpanSizeLookup")
        }.onFailure { L.e("event=appvault_shortcut_span_hook_failed", it) }

        return hooked > 0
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

        val displayWidth = runCatching {
            val m = adapter!!.javaClass.getMethod("getDisplayWidth", Context::class.java)
            m.invoke(adapter, ctx) as Int
        }.getOrElse {
            minOf(ctx.resources.displayMetrics.widthPixels, ctx.resources.displayMetrics.heightPixels)
        }
        if (displayWidth <= 0) return

        val ratio = BASE_GRID_WIDTH_RATIO * HookPrefs.homeWidgetZoomPercent() / 100f
        val contentWidth = (displayWidth * ratio)
            .roundToInt()
            .coerceAtLeast(1)
        val edgeId = ctx.resources.getIdentifier(
            "pa_home_content_width_padding_horizontal",
            "dimen",
            ASSISTANT_PACKAGE,
        )
        val edge = if (edgeId != 0) {
            runCatching { ctx.resources.getDimensionPixelSize(edgeId) }.getOrDefault(0)
        } else 0
        val cell = ((contentWidth - edge * 2) / 4f).roundToInt().coerceAtLeast(1)

        fields.cellWidth.setInt(null, cell)
        fields.cellHeight.setInt(null, cell)
        fields.contentWidth.setInt(null, contentWidth)

        val applied = "displayWidth=$displayWidth contentWidth=$contentWidth cell=$cell ratio=$ratio " +
            "fields=${fields.cellWidth.name}/${fields.cellHeight.name}/${fields.contentWidth.name} " +
            "actual=${fields.cellWidth.getInt(null)}/${fields.contentWidth.getInt(null)}"
        if (applied != lastApplied) {
            lastApplied = applied
            L.i("event=appvault_grid_applied $applied")
        }
    }
}
