package io.github.skyshadowhero.fancypad.hooks

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import io.github.libxposed.api.XposedInterface
import io.github.skyshadowhero.fancypad.L
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.WeakHashMap

/**
 * FancyPad · 「文件管理器键鼠」域：让小米文件管理器（`com.android.fileexplorer`）在鼠标 /
 * 触控板下用起来像 PC。
 *
 * ## 这个模块做了什么
 *
 * | 能力 | 实现 |
 * |---|---|
 * | 悬停 / 按下遮罩 | 画在列表画布上；颜色**取样自侧栏项的 foreground**，浅色深色都与侧栏一致 |
 * | 图标跟随光标 | 宫格里把该项图标的 `translationX/Y` 随指针轻微偏移（3dp），离开时动画复位 |
 * | 右键菜单 | 光标处弹一层**柔光玻璃**面板（背景模糊 + 半透明 + 细描边），动作由宿主执行 |
 * | Ctrl / Shift + 左键 | 接宿主自己的多选模式（逐项切换 / 区间选中） |
 *
 * ## 着色与动画的两个约定
 *
 * 1. **侧栏不碰**：`navigation_rv` 在悬停跟踪、绘制、按下里全部直接跳过 —— 宿主自己已经给它
 *    做了 hover / 选中高亮，再叠一层就是两块灰。
 * 2. **每块列表只有一个逐帧 ticker**：不用「每项一个 ValueAnimator」（指针快速划过时那串动画
 *    互相 cancel，会留下永远不灭的高亮）。ticker 每帧把每项进度朝目标逼近一点，
 *    换项时新旧两项交叉淡入淡出，归零即删条目。
 *
 * ## 右键菜单为什么按「按钮文字」找动作
 *
 * 平板版的多选**没有框架 ActionMode**（实测 `choiceActionMode` 恒为 null），操作全在底部那条
 * 自定义操作栏上：发送 / 移动 / 删除 / 更多。所以菜单项对应这些按钮：点子项时才进多选
 * （让按钮存在）→ 延时一拍 → `performClick()` 那个按钮，执行逻辑与确认框都由宿主负责。
 * 右键本身**不改变选中状态**。
 *
 * ## 一个必须记住的坑：模块代码看不到宿主的类
 *
 * LSPosed 把模块装进独立 ClassLoader，父加载器是 boot classpath —— **看不见
 * `androidx.recyclerview`**。所以这里不出现 `RecyclerView` 类型，列表操作全部走反射；
 * 一版用 `as? RecyclerView` 直接 `NoClassDefFoundError`，三个 hook 全抛异常、界面毫无反应。
 *
 * 全程 `runCatching`：任一反射拿不到就跳过本次，不抛给宿主。所有开关默认关闭。
 */
class FileManagerHooks(private val module: XposedInterface) {

    private companion object {
        const val PKG = "com.android.fileexplorer"

        const val ID_NAV_RV = "navigation_rv"
        const val ID_FILE_ICON = "file_icon"
        const val ID_GROUP_HEADER = "group_header"

        /** 遮罩圆角（dp）。 */
        const val MASK_CORNER_DP = 12f

        /** 遮罩淡入 / 淡出时长（ms）：固定值，不开放设置。 */
        const val HOVER_IN_MS = 180f
        const val HOVER_OUT_MS = 135f

        /** 按下层时长（比悬停短）。 */
        const val PRESS_IN_MS = 80f
        const val PRESS_OUT_MS = 120f

        /** 列表模式（整行）遮罩左右留白。 */
        const val LIST_INSET_DP = 10f

        /** 宫格模式遮罩上下各外扩这么多。 */
        const val GRID_OUTSET_V_DP = 9f

        /** 宫格模式遮罩左右各外扩这么多（一点点，别贴到相邻格）。 */
        const val GRID_OUTSET_H_DP = 4f

        /** 图标跟随的最大位移（很轻微）。 */
        const val ICON_SHIFT_DP = 3f

        /** 悬停时图标放大的比例（0.06 = 放大 6%，跟着悬停进度渐变）。 */
        const val ICON_HOVER_SCALE = 0.06f

        /** 学不到侧栏颜色时的兜底透明度。 */
        const val FALLBACK_ALPHA = 0x12

        /**
         * 右键菜单的动作表：`key` 对应设置页的开关，`label` 同时是宿主底部操作栏按钮的文字。
         */
        val MENU_ACTIONS = listOf(
            MenuAction("copy", "复制"),
            MenuAction("send", "发送"),
            MenuAction("move", "移动"),
            MenuAction("delete", "删除"),
            MenuAction("rename", "重命名"),
            MenuAction("detail", "详情"),
            MenuAction("more", "更多"),
        )
    }

    private data class MenuAction(val key: String, val label: String)

    /** 待弹出的右键菜单（按下时记下，UP 之后再弹）。 */
    private data class PendingMenu(
        val rv: ViewGroup,
        val item: View,
        val x: Float,
        val y: Float,
    )

    // ------------------------------------------------------------------ 状态

    @Volatile
    private var installed = false

    /** 每块列表里每一项的悬停进度与目标。 */
    private val hoverValues = WeakHashMap<ViewGroup, MutableMap<View, Float>>()
    private val hoverTargets = WeakHashMap<ViewGroup, MutableMap<View, Float>>()

    /** 图标位移目标（px）；实际位移 = 目标 × 当前进度。 */
    private val iconShifts = WeakHashMap<ViewGroup, MutableMap<View, FloatArray>>()

    /** 悬停开始时挑中的图标视图（每个 item 只认一次，结束后按同一个视图复位）。 */
    private val hoverIcons = WeakHashMap<ViewGroup, MutableMap<View, View>>()

    /** 指针在列表里的坐标。 */
    private val hoverPoint = WeakHashMap<ViewGroup, FloatArray>()

    /** 是不是路径栏那个 RecyclerView（结果缓存，避免每次悬停都走父链）。 */
    private val pathBarCache = WeakHashMap<ViewGroup, Boolean>()

    /** 按下层。 */
    private val pressValues = WeakHashMap<ViewGroup, Float>()
    private val pressTargets = WeakHashMap<ViewGroup, Float>()
    private val pressItems = WeakHashMap<ViewGroup, View>()

    /** 每块列表一个 ticker。 */
    private val tickers = WeakHashMap<ViewGroup, android.animation.ValueAnimator>()
    private var lastTickAt = 0L

    /** 从侧栏学来的遮罩色（颜色 + 取样时的明暗模式）。 */
    private val learnedMask = WeakHashMap<ViewGroup, Pair<Int, Boolean>>()

    private var pendingMenu: PendingMenu? = null

    /** 正在被我们吃掉的手势。 */
    private val swallowed = WeakHashMap<ViewGroup, Boolean>()

    /** Shift 区间选中的锚点。 */
    private val anchors = WeakHashMap<ViewGroup, Int>()

    /** 捕获到的宿主 ActionMode（`onCreateActionMode` 里拿到的 Menu/mode/callback）。 */
    private var capturedMode: android.view.ActionMode? = null
    private var capturedMenu: android.view.Menu? = null
    private var capturedCallback: android.view.ActionMode.Callback? = null

    /** 宿主最近弹出的弹层内容（「更多」里的二级菜单）。 */
    private var lastPopupContent: View? = null

    /** 右键菜单的 Compose 宿主（跑 Miuix 原版 `GlassDropdownPopup`）。 */
    private var menuOverlay: GlassMenuOverlay? = null

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rect = RectF()

    private val idCache = HashMap<String, Int>()
    private val stringCache = HashMap<String, Int>()
    private val rvApiCache = WeakHashMap<Class<*>, RvApi>()
    private val adapterApiCache = WeakHashMap<Class<*>, AdapterApi>()

    private var statDraw = 0
    private var statHover = 0
    private var statDown = 0
    private var statRight = 0
    private var statCtrlShift = 0

    /** 最近一次悬停的屏幕坐标（诊断用：用于确认鼠标到底停在哪）。 */
    private var lastHoverAt = ""
    private var lastHoverX = -1f
    private var lastHoverY = -1f

    // ------------------------------------------------------------------ 安装

    fun install(classLoader: ClassLoader): Boolean {
        if (installed) return true
        val rvClass = runCatching {
            classLoader.loadClass("androidx.recyclerview.widget.RecyclerView")
        }.getOrNull()
        if (rvClass == null) {
            Diag.write("filemgr", "install_failed reason=no_recyclerview")
            return false
        }
        var ok = 0
        ok += if (installTouchHook(rvClass)) 1 else 0
        ok += if (installHoverHook()) 1 else 0
        ok += if (installDrawHook(rvClass)) 1 else 0
        ok += if (installPopupCapture()) 1 else 0
        ok += if (installActionModeCapture(classLoader)) 1 else 0
        installed = ok > 0
        Diag.write("filemgr", "install hooks=$ok enabled=${HookPrefs.fileManagerEnabled()}")
        L.i("event=filemgr_install hooks=$ok")
        return installed
    }

    /**
     * 鼠标按键 / 修饰键。
     *
     * 挂 `onInterceptTouchEvent`（下发前，能看到按键信息）+ `onTouchEvent`（吞后续事件）：
     * 列表项自带 OnClickListener，DOWN 会被子 View 吃掉，`onTouchEvent` 在正常点击里根本不会被调用。
     */
    private fun installTouchHook(rvClass: Class<*>): Boolean = runCatching {
        Diag.write("filemgr_icon", "hook_touch cls=${rvClass.name} loader=${rvClass.classLoader}")
        val intercept = rvClass.getMethod("onInterceptTouchEvent", MotionEvent::class.java)
        module.hook(intercept)
            .setId("filemgr_touch_intercept")
            .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
            .intercept { chain ->
                val handled = if (!HookPrefs.fileManagerEnabled()) false else {
                    val rv = chain.getThisObject() as? ViewGroup
                    val ev = chain.getArg(0) as? MotionEvent
                    if (rv == null || ev == null) false
                    else runCatching { handleTouch(rv, ev, true) }.getOrDefault(false)
                }
                if (handled) true else chain.proceed()
            }

        val touch = rvClass.getMethod("onTouchEvent", MotionEvent::class.java)
        module.hook(touch)
            .setId("filemgr_touch")
            .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
            .intercept { chain ->
                val handled = if (!HookPrefs.fileManagerEnabled()) false else {
                    val rv = chain.getThisObject() as? ViewGroup
                    val ev = chain.getArg(0) as? MotionEvent
                    if (rv == null || ev == null) false
                    else runCatching { handleTouch(rv, ev, false) }.getOrDefault(false)
                }
                if (handled) true else chain.proceed()
            }
        true
    }.getOrElse {
        L.e("event=filemgr_hook_touch_failed", it)
        false
    }

    /** 悬停跟踪（`this is RecyclerView` 过滤）。 */
    private fun installHoverHook(): Boolean = runCatching {
        val method = ViewGroup::class.java.getDeclaredMethod(
            "dispatchHoverEvent",
            MotionEvent::class.java,
        )
        module.hook(method)
            .setId("filemgr_hover")
            .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
            .intercept { chain ->
                val rv = chain.getThisObject() as? ViewGroup
                val ev = chain.getArg(0) as? MotionEvent
                if (rv != null && ev != null && isRecyclerView(rv) &&
                    HookPrefs.fileManagerEnabled() && HookPrefs.fileManagerHover()
                ) {
                    runCatching { trackHover(rv, ev) }
                }
                chain.proceed()
            }
        true
    }.getOrElse {
        L.e("event=filemgr_hook_hover_failed", it)
        false
    }

    /** 绘制悬停 / 按下遮罩。 */
    private fun installDrawHook(rvClass: Class<*>): Boolean = runCatching {
        val canvasType = Canvas::class.java
        val method = listOf("draw", "onDraw", "dispatchDraw")
            .firstNotNullOfOrNull { name ->
                runCatching { rvClass.getDeclaredMethod(name, canvasType) }.getOrNull()
            }
            ?: View::class.java.getDeclaredMethod("draw", canvasType)
        module.hook(method)
            .setId("filemgr_draw")
            .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
            .intercept { chain ->
                val result = chain.proceed()
                if (HookPrefs.fileManagerEnabled() && HookPrefs.fileManagerHover()) {
                    runCatching {
                        val v = chain.getThisObject() as? ViewGroup
                        val canvas = chain.getArg(0) as? Canvas
                        if (v != null && canvas != null) {
                            val checkpoint = canvas.save()
                            try {
                                drawOverlay(v, canvas)
                            } finally {
                                canvas.restoreToCount(checkpoint)
                            }
                        }
                    }
                }
                result
            }
        true
    }.getOrElse {
        L.e("event=filemgr_hook_draw_failed", it)
        false
    }

    /**
     * 捕获宿主最近弹出的 `PopupWindow` 内容视图。
     *
     * 宿主的「更多」里那几项（重命名 / 详情 / 压缩…）是在一个独立弹层窗口里画的，
     * 从 Activity 的 decorView 里找不到，所以要先把这个弹层的内容 View 记下来，
     * 之后按文字点它。
     */
    private fun installPopupCapture(): Boolean = runCatching {
        val cls = android.widget.PopupWindow::class.java
        val dropDown = cls.getDeclaredMethod(
            "showAsDropDown",
            View::class.java,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
        )
        val atLocation = cls.getDeclaredMethod(
            "showAtLocation",
            View::class.java,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
        )
        module.hook(atLocation)
            .setId("filemgr_popup_capture_location")
            .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
            .intercept { chain ->
                val result = chain.proceed()
                runCatching {
                    val popup = chain.getThisObject() as? android.widget.PopupWindow
                    val content = popup?.contentView
                    if (content != null) {
                        lastPopupContent = content
                        Diag.write(
                            "filemgr_menu",
                            "popup_captured cls=${popup.javaClass.name} contentRoot=${content.rootView?.javaClass?.name}",
                        )
                    }
                }
                result
            }

        module.hook(dropDown)
            .setId("filemgr_popup_capture")
            .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
            .intercept { chain ->
                val result = chain.proceed()
                runCatching {
                    val popup = chain.getThisObject() as? android.widget.PopupWindow
                    val content = popup?.contentView
                    if (content != null) {
                        lastPopupContent = content
                        Diag.write(
                            "filemgr_menu",
                            "popup_captured cls=${popup.javaClass.name} contentRoot=${content.rootView?.javaClass?.name}",
                        )
                    }
                }
                result
            }
        true
    }.getOrElse {
        L.e("event=filemgr_hook_popup_failed", it)
        false
    }

    /**
     * 捕获宿主多选 ActionMode 的 Menu / mode / callback。
     *
     * 反编译确认：`com.android.fileexplorer.listener.choice.FileOpMultiChoiceListener
     * .onCreateActionMode(ActionMode, Menu)` 里 `menuInflater.inflate(R.menu.operation_menu, menu)`，
     * 重命名/复制/详情都在这个 Menu 里、带稳定的 itemId。抓到后就能按 id 直接调
     * `onActionItemClicked`，完全绕开「点弹层」那条不稳的路。
     */
    private fun installActionModeCapture(cl: ClassLoader): Boolean = runCatching {
        val cls = cl.loadClass("com.android.fileexplorer.listener.choice.FileOpMultiChoiceListener")
        val method = cls.getMethod(
            "onCreateActionMode",
            android.view.ActionMode::class.java,
            android.view.Menu::class.java,
        )
        module.hook(method)
            .setId("filemgr_am_capture")
            .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
            .intercept { chain ->
                val result = chain.proceed()
                runCatching {
                    capturedMode = chain.getArg(0) as? android.view.ActionMode
                    capturedMenu = chain.getArg(1) as? android.view.Menu
                    capturedCallback = chain.getThisObject() as? android.view.ActionMode.Callback
                    Diag.write("filemgr_menu", "am_captured size=${capturedMenu?.size()}")
                }
                result
            }
        true
    }.getOrElse {
        Diag.write("filemgr_menu", "am_capture_failed ${it.javaClass.simpleName}")
        false
    }

    private fun flushStats() {
        Diag.write(
            "filemgr_stat",
            "draw=$statDraw hover=$statHover down=$statDown right=$statRight " +
                "ctrlshift=$statCtrlShift at=$lastHoverAt",
        )
    }

    // ------------------------------------------------------------------ 鼠标

    private fun handleTouch(rv: ViewGroup, ev: MotionEvent, intercepting: Boolean): Boolean {
        val action = ev.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            diagOnce("touch:${rv.javaClass.name}:${rv.id}:$intercepting") {
                "touch rv=${rv.javaClass.simpleName} id=${rv.id} intercept=$intercepting " +
                    "button=${ev.buttonState} meta=${ev.metaState} raw=${ev.rawX},${ev.rawY}"
            }
        }
        // 悬浮效果（遮罩 / 按下层 / 图标跟随）由子开关单独控制。
        if (HookPrefs.fileManagerHover()) trackPressed(rv, ev)

        if (swallowed[rv] == true) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                swallowed.remove(rv)
                val pending = pendingMenu
                pendingMenu = null
                if (pending != null && action == MotionEvent.ACTION_UP) {
                    pending.rv.postDelayed(
                        { runCatching { showContextMenu(pending.rv, pending.item, pending.x, pending.y) } },
                        80L,
                    )
                }
            }
            return true
        }
        if (!intercepting || action != MotionEvent.ACTION_DOWN) return false
        if (isSidebar(rv) || isPathBar(rv)) return false

        statDown++
        if (statDown <= 3 || statDown % 20 == 0) flushStats()

        val right = (ev.buttonState and MotionEvent.BUTTON_SECONDARY) != 0 &&
            HookPrefs.fileManagerRightClick()
        val ctrl = (ev.metaState and android.view.KeyEvent.META_CTRL_ON) != 0
        val shift = (ev.metaState and android.view.KeyEvent.META_SHIFT_ON) != 0
        val modifierSelect = (ctrl || shift) && HookPrefs.fileManagerModifierSelect()
        if (!right && !modifierSelect) return false
        if (!HookPrefs.fileManagerEnabled()) return false

        val child = findChildUnder(rv, ev.x, ev.y)

        if (right) {
            // 右键优先级最高，并且**永远吞掉**这次事件：
            // 多选模式下如果漏给宿主，宿主会把右键当成普通点击 → 取消当前项的选择。
            statRight++
            diagOnce("right:${rv.javaClass.name}:${child?.javaClass?.name}") {
                "right rv=${rv.javaClass.simpleName} id=${rv.id} child=${child?.javaClass?.simpleName} " +
                    "pos=${if (child != null) positionOf(rv, child) else -1} " +
                    "parents=${parentChain(rv)} childParents=${child?.let { parentChain(it) }}"
            }
            if (child != null) pendingMenu = PendingMenu(rv, child, ev.rawX, ev.rawY)
            swallowed[rv] = true
            flushStats()
            return true
        }

        if (child == null || !isListItem(rv, child)) return false

        val adapter = selectionAdapter(rv)
        val inSelection = adapter != null && isInSelectionMode(adapter)
        val pos = positionOf(rv, child)

        diagOnce("select:${adapter?.javaClass?.name}:$inSelection") {
            "select adapter=${adapter?.javaClass?.simpleName} inSelection=$inSelection pos=$pos " +
                "rv=${rv.javaClass.simpleName} unflat=${unflattenOf(adapter, pos)} ctrl=$ctrl shift=$shift"
        }
        when {
            ctrl -> {
                statCtrlShift++
                if (inSelection) child.performClick() else enterSelection(child, adapter, pos, rv)
            }
            shift -> {
                statCtrlShift++
                if (inSelection && pos >= 0) rangeSelect(rv, adapter, anchors[rv] ?: pos, pos)
                else enterSelection(child, adapter, pos, rv)
            }
            else -> return false
        }
        anchors[rv] = pos
        swallowed[rv] = true
        flushStats()
        return true
    }

    /** 按下层：鼠标来源才跟踪（触摸走宿主 ripple）。 */
    private fun trackPressed(rv: ViewGroup, ev: MotionEvent) {
        if (isSidebar(rv) || isPathBar(rv)) return
        if (!HookPrefs.fileManagerEnabled() ||
            !runCatching { ev.isFromSource(android.view.InputDevice.SOURCE_MOUSE) }
                .getOrDefault(false)
        ) {
            if (pressItems.remove(rv) != null) {
                pressValues.remove(rv)
                pressTargets[rv] = 0f
                rv.invalidate()
            }
            return
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> findChildUnder(rv, ev.x, ev.y)?.let {
                pressItems[rv] = it
                pressTargets[rv] = 1f
                ensureTicker(rv)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pressTargets[rv] = 0f
                ensureTicker(rv)
            }
        }
    }

    private fun enterSelection(child: View, adapter: Any?, pos: Int, rv: ViewGroup) {
        val handled = runCatching { child.performLongClick() }.getOrDefault(false)
        diagOnce("enter:${adapter?.javaClass?.name}:$handled:$pos") {
            "enter adapter=${adapter?.javaClass?.simpleName} longClick=$handled pos=$pos " +
                "start=${adapter?.let { apiOf(it.javaClass).start != null }}"
        }
        if (handled) return
        if (adapter == null || pos < 0) return
        runCatching { apiOf(adapter.javaClass).start?.invoke(adapter, pos) }
        setChecked(adapter, rv, pos, true)
    }

    /** 宿主的 `FileInfo.isDirectory`（公开字段）。 */
    private fun Any.isDirectoryOf(): Boolean = runCatching {
        javaClass.getField("isDirectory").getBoolean(this)
    }.getOrDefault(false)

    private fun unflattenOf(adapter: Any?, pos: Int): String {
        if (adapter == null || pos < 0) return "n/a"
        val pair = unflatten(adapter, pos) ?: return "null"
        return "${pair.first}/${pair.second}"
    }

    private fun rangeSelect(rv: ViewGroup, adapter: Any?, from: Int, to: Int) {
        if (adapter == null || from < 0 || to < 0) return
        runCatching { apiOf(adapter.javaClass).clearAll?.invoke(adapter) }
        for (p in minOf(from, to)..maxOf(from, to)) setChecked(adapter, rv, p, true)
    }

    private fun setChecked(adapter: Any, rv: ViewGroup, position: Int, checked: Boolean) {
        val api = apiOf(adapter.javaClass)
        val pair = unflatten(adapter, position)
        if (api.setChildChecked != null && pair != null) {
            val ok = runCatching {
                api.setChildChecked.invoke(adapter, checked, pair.first, pair.second, true, false)
            }.isSuccess
            if (ok) return
        }
        runCatching { itemViewAt(rv, position)?.performClick() }
    }

    // ------------------------------------------------------------------ 绘制

    private fun drawOverlay(rv: ViewGroup, canvas: Canvas) {
        statDraw++
        if (statDraw <= 2) flushStats()
        if (isSidebar(rv) || isPathBar(rv)) return

        val ctx = rv.context
        val density = ctx.resources.displayMetrics.density
        val base = maskColor(rv)
        val baseAlpha = Color.alpha(base)

        if (HookPrefs.fileManagerEnabled()) {
            val pressed = pressItems[rv]
            val amount = pressValues[rv] ?: 0f
            if (pressed != null && pressed.parent === rv && isListItem(rv, pressed) && amount > 0f) {
                // 按下的颜色也取自侧栏（pressed 状态），不自己调深浅
                val pressBase = maskColor(rv, pressed = true)
                val a = (Color.alpha(pressBase) * amount).toInt().coerceIn(0, 255)
                drawFill(canvas, rv, pressed, density, withAlpha(pressBase, a))
            }
        }

        if (HookPrefs.fileManagerEnabled()) {
            val values = hoverValues[rv]
            if (values != null && values.isNotEmpty()) {
                for ((item, amount) in values.entries.toList()) {
                    if (amount <= 0.001f) continue
                    if (item.parent !== rv || !isListItem(rv, item)) continue
                    val a = (baseAlpha * amount).toInt().coerceIn(0, 255)
                    drawFill(canvas, rv, item, density, withAlpha(base, a))
                }
            }
        }
    }

    private fun drawFill(
        canvas: Canvas,
        rv: ViewGroup,
        item: View,
        density: Float,
        color: Int,
    ) {
        fillPaint.color = color
        val r = MASK_CORNER_DP * density
        // 列表：通栏行左右留白；宫格：左右各撑开一点点、上下各撑开一点
        val listMode = isListMode(rv, item)
        val insetH = if (listMode) LIST_INSET_DP * density else -GRID_OUTSET_H_DP * density
        val outsetV = if (listMode) 0f else GRID_OUTSET_V_DP * density
        rect.set(
            item.left + insetH, item.top - outsetV,
            item.right - insetH, item.bottom + outsetV,
        )
        canvas.drawRoundRect(rect, r, r, fillPaint)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    /**
     * 遮罩颜色：**向侧栏学**。
     *
     * 侧栏项的 `foreground` 是随 hovered / activated 变色的 selector，把它按状态画到 1×1
     * 位图取样，就得到与侧栏完全一致的遮罩色（浅色、深色都一致；换主题会重新取样）。
     */
    private fun maskColor(rv: ViewGroup, pressed: Boolean = false): Int {
        val night = (rv.context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        learnedMask[rv]?.let { if (it.second == night) return it.first }
        val fallback = if (night) Color.argb(FALLBACK_ALPHA, 255, 255, 255)
        else Color.argb(FALLBACK_ALPHA, 0, 0, 0)
        val learned = runCatching { sampleSidebarMaskColor(rv.context, pressed) }.getOrNull()
            ?: fallback
        learnedMask[rv] = learned to night
        return learned
    }

    private fun sampleSidebarMaskColor(ctx: Context, pressed: Boolean): Int? {
        val activity = ctx as? Activity ?: (ctx as? ContextWrapper)?.baseContext as? Activity
        val root = activity?.window?.decorView ?: return null
        val sidebar = root.findViewById<View>(id(ctx, ID_NAV_RV)) as? ViewGroup ?: return null
        // 悬停取侧栏的 hovered、按下取 pressed；各自优先，取不到再依次回退
        val states = if (pressed) {
            listOf(
                intArrayOf(android.R.attr.state_pressed),
                intArrayOf(android.R.attr.state_activated),
                intArrayOf(android.R.attr.state_hovered),
            )
        } else {
            listOf(
                intArrayOf(android.R.attr.state_hovered),
                intArrayOf(android.R.attr.state_activated),
                intArrayOf(android.R.attr.state_focused),
            )
        }
        for (i in 0 until sidebar.childCount) {
            val fg = sidebar.getChildAt(i).foreground ?: continue
            for (state in states) {
                val color = runCatching {
                    val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bmp)
                    val drawable = fg.constantState?.newDrawable()?.mutate() ?: fg
                    drawable.setBounds(0, 0, 4, 4)
                    drawable.state = state
                    drawable.draw(canvas)
                    val px = bmp.getPixel(2, 2)
                    bmp.recycle()
                    px
                }.getOrNull()
                if (color != null && Color.alpha(color) > 0) return color
            }
        }
        return null
    }

    // ------------------------------------------------------------------ 动画

    private fun hoverInMs(): Float = HOVER_IN_MS
    private fun hoverOutMs(): Float = HOVER_OUT_MS

    private fun ensureTicker(rv: ViewGroup) {
        val running = tickers[rv]
        if (running != null && running.isRunning) return
        val anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1000L
            repeatCount = android.animation.ValueAnimator.INFINITE
            addUpdateListener { tick(rv) }
        }
        tickers[rv] = anim
        lastTickAt = SystemClock.uptimeMillis()
        anim.start()
    }

    private fun stopTicker(rv: ViewGroup) {
        tickers.remove(rv)?.cancel()
    }

    /**
     * 每帧推进一格：`v += (target - v) × dt / duration`（指数逼近）。
     *
     * 换项时新旧两项同时朝各自目标走 → 交叉淡入淡出；归零即删条目 → 不会留下僵尸高亮。
     */
    private fun tick(rv: ViewGroup) {
        val now = SystemClock.uptimeMillis()
        val dt = (now - lastTickAt).coerceIn(8L, 48L).toFloat()
        lastTickAt = now

        val inMs = hoverInMs().coerceAtLeast(1f)
        val outMs = hoverOutMs().coerceAtLeast(1f)
        var alive = false

        val targets = hoverTargets[rv]
        val values = hoverValues.getOrPut(rv) { HashMap() }
        if (targets != null) {
            for (item in targets.keys.toList()) {
                val target = targets[item] ?: continue
                val cur = values[item] ?: 0f
                val dur = if (target > cur) inMs else outMs
                var v = cur + (target - cur) * (dt / dur).coerceIn(0f, 1f)
                if (kotlin.math.abs(v - target) < 0.01f) v = target
                if (v <= 0.001f) {
                    values.remove(item)
                    targets.remove(item)
                } else {
                    values[item] = v
                    alive = true
                }
            }
        }

        val pTarget = pressTargets[rv] ?: 0f
        val pCur = pressValues[rv] ?: 0f
        if (pCur != pTarget) {
            val dur = if (pTarget > pCur) PRESS_IN_MS else PRESS_OUT_MS
            var v = pCur + (pTarget - pCur) * (dt / dur).coerceIn(0f, 1f)
            if (kotlin.math.abs(v - pTarget) < 0.01f) v = pTarget
            if (v <= 0.001f) {
                pressValues.remove(rv)
                pressItems.remove(rv)
            } else {
                pressValues[rv] = v
                alive = true
            }
        }

        applyIconShifts(rv, values)
        rv.invalidate()
        if (!alive) {
            if (values.isEmpty()) hoverValues.remove(rv)
            stopTicker(rv)
        }
    }

    /** 图标位移 = 目标位移 × 当前进度；进度归零时顺手清掉条目。 */
    private fun applyIconShifts(rv: ViewGroup, values: Map<View, Float>) {
        val shifts = iconShifts[rv] ?: return
        val icons = hoverIcons[rv]
        for (item in shifts.keys.toList()) {
            val shift = shifts[item] ?: continue
            val v = values[item] ?: 0f
            // 只认悬停开始时挑中的那一个视图：可见性/尺寸变了之后 iconOf() 可能换人，
            // 换人就会出现「被放大的那张没人复位 → 回缩时先缩小再闪现回原样」。
            val icon = icons?.get(item) ?: iconOf(item)
            if (icon != null) {
                // 跟随光标轻微位移 + 随悬停进度稍微放大（1 → 1.06）
                icon.translationX = shift[0] * v
                icon.translationY = shift[1] * v
                val scale = 1f + ICON_HOVER_SCALE * v
                icon.scaleX = scale
                icon.scaleY = scale
            }
            if (v <= 0.001f) {
                if (icon != null) {
                    icon.translationX = 0f
                    icon.translationY = 0f
                    icon.scaleX = 1f
                    icon.scaleY = 1f
                }
                shifts.remove(item)
                icons?.remove(item)
            }
        }
    }

    // ------------------------------------------------------------------ 悬停

    private fun trackHover(rv: ViewGroup, ev: MotionEvent) {
        if (isSidebar(rv) || isPathBar(rv)) return
        when (ev.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                diagOnce("hover:${rv.javaClass.name}:${rv.id}") {
                    "hover rv=${rv.javaClass.simpleName} id=${rv.id} cls=${rv.javaClass.name}"
                }
                val child = findChildUnder(rv, ev.x, ev.y)?.takeIf { isListItem(rv, it) }
                lastHoverAt = "${ev.rawX.toInt()},${ev.rawY.toInt()}"
                // 光标移动够远就刷一次诊断（空地上也要能读到位置，方便定位问题）
                val moved = kotlin.math.abs(ev.rawX - lastHoverX) > 30f ||
                    kotlin.math.abs(ev.rawY - lastHoverY) > 30f
                lastHoverX = ev.rawX
                lastHoverY = ev.rawY
                if (moved) flushStats()
                recordHoverPoint(rv, ev.x, ev.y)
                if (child == null) {
                    exitHover(rv)
                    return
                }
                val targets = hoverTargets.getOrPut(rv) { HashMap() }
                for (item in targets.keys.toList()) if (item !== child) targets[item] = 0f
                targets[child] = 1f
                updateIconShiftTarget(rv, child)
                ensureTicker(rv)
                statHover++
                if (statHover <= 3 || statHover % 20 == 0) flushStats()
            }
            MotionEvent.ACTION_HOVER_EXIT -> exitHover(rv)
        }
    }

    private fun exitHover(rv: ViewGroup) {
        hoverTargets[rv]?.let { targets ->
            for (item in targets.keys.toList()) targets[item] = 0f
        }
        pressTargets[rv] = 0f
        ensureTicker(rv)
    }

    private fun recordHoverPoint(rv: ViewGroup, x: Float, y: Float) {
        val p = hoverPoint[rv]
        if (p == null) hoverPoint[rv] = floatArrayOf(x, y) else {
            p[0] = x
            p[1] = y
        }
    }

    private fun updateIconShiftTarget(rv: ViewGroup, item: View) {
        if (isListMode(rv, item)) return
        val hoveredIcon = iconOf(item)
        if (hoveredIcon == null) {
            diagOnce("no_icon:${item.javaClass.name}") { "no_icon cls=${item.javaClass.simpleName} children=${childNames(item)}" }
            return
        }
        hoverIcons.getOrPut(rv) { HashMap() }[item] = hoveredIcon
        val point = hoverPoint[rv] ?: return
        val cx = (item.left + item.right) / 2f
        val cy = (item.top + item.bottom) / 2f
        val halfW = ((item.right - item.left) / 2f).coerceAtLeast(1f)
        val halfH = ((item.bottom - item.top) / 2f).coerceAtLeast(1f)
        val dx = ((point[0] - cx) / halfW).coerceIn(-1f, 1f)
        val dy = ((point[1] - cy) / halfH).coerceIn(-1f, 1f)
        val maxShift = ICON_SHIFT_DP * rv.context.resources.displayMetrics.density
        iconShifts.getOrPut(rv) { HashMap() }[item] = floatArrayOf(dx * maxShift, dy * maxShift)
    }

    // ------------------------------------------------------------------ 右键菜单

    private fun dismissMenu() {
        menuOverlay?.dismiss()
        if (!HookPrefs.fileManagerEnabled()) {
            menuOverlay?.destroy()
            menuOverlay = null
        }
    }

    private fun stopSelection(rv: ViewGroup) {
        val adapter = selectionAdapter(rv) ?: return
        // 最近/文档那套有 ActionMode，宿主的 `onActionItemClicked` 末行就是 actionMode.finish()。
        runCatching { apiOf(adapter.javaClass).stop?.invoke(adapter) }
        if (apiOf(adapter.javaClass).isInSelectionMode != null) return
        // 「我的平板」那套没有 ActionMode 成员（FileFragment 自己持有 callback），
        // 照宿主 `FileMultiChoiceCallback` 的收尾来：exitActionMode() + 清掉 choice list。
        val callback = hostChoiceCallback(rv.context, adapter) ?: return
        runCatching { callback.javaClass.getMethod("exitActionMode").invoke(callback) }
        runCatching { adapter.javaClass.getMethod("clearAllChoice").invoke(adapter) }
    }

    private fun isChildChecked(item: View): Boolean = runCatching {
        (item.findViewById<View>(android.R.id.checkbox) as? android.widget.CheckBox)?.isChecked == true
    }.getOrDefault(false)

    // ------------------------------------------------------------------ 宿主动作直调

    /**
     * 直接调宿主自己的动作实现，**不进多选、不点操作栏、不点「更多」**。
     *
     * 反编译 `listener/choice/FileOpMultiChoiceListener.onActionItemClicked` 后可以看到，
     * 那些菜单项本身只做三件事：取选中项、调 `FileOperationManager` 的一个方法、`actionMode.finish()`。
     * 也就是说「菜单」只是个入口，真正的实现在 `FileOperationManager` / `PasteFileInstance` / `Util` 里，
     * 而 `FileOperationManager(IBaseActivityOpInterface)` 的构造函数只存了一个 Activity 的弱引用 ——
     * 所以自己 new 一个、把当前 Activity 传进去就能直接执行，不需要 ActionMode 存在。
     *
     * | 菜单项 | 宿主实现 |
     * |---|---|
     * | 发送 | `FileOperationManager.send(list, pageName)` |
     * | 删除 | `FileOperationManager.deleteFiles(list, false, false, false)` |
     * | 重命名 | `FileOperationManager.renameFile(fileInfo)` |
     * | 详情 | `FileOperationManager.showFileInfo(fileInfo, "")` |
     * | 复制 / 移动 | `PasteFileInstance.setPasteFileInfos(list, moving, pageName)` + `Util.copyOrMoveFile(...)` |
     *
     * @return true = 已经直接执行完了；false = 反射调不到，调用方退回「进多选点按钮」的老路。
     */
    private fun runHostActionDirect(rv: ViewGroup, item: View, key: String): Boolean {
        val ctx = rv.context
        return runCatching {
            val targets = hostActionTargets(rv, item) ?: return false
            val fileInfo = targets.first()
            val activity = hostActivity(ctx) ?: return false
            val cl = activity.javaClass.classLoader ?: return false
            if (key == "copy" || key == "move") {
                val moving = key == "move"
                val paste = Class.forName("com.android.fileexplorer.model.PasteFileInstance", false, cl)
                val instance = paste.getMethod("getInstance").invoke(null) ?: return false
                // 最近/文档：`setPasteFileInfos(list, moving, pageName)`；
                // 我的平板（FileMultiChoiceCallback）：`setPasteFileInfos(list, moving)`，没有 pageName。
                val withPage = runCatching {
                    paste.getMethod(
                        "setPasteFileInfos",
                        List::class.java,
                        Boolean::class.javaPrimitiveType,
                        String::class.java,
                    )
                }.getOrNull()
                if (withPage != null) {
                    withPage.invoke(instance, targets, moving, hostPageName(cl))
                } else {
                    paste.getMethod(
                        "setPasteFileInfos",
                        List::class.java,
                        Boolean::class.javaPrimitiveType,
                    ).invoke(instance, targets, moving)
                }
                val util = Class.forName("com.android.fileexplorer.model.Util", false, cl)
                val picker = util.getMethod(
                    "copyOrMoveFile",
                    Activity::class.java,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Boolean::class.javaPrimitiveType,
                    Boolean::class.javaPrimitiveType,
                    Boolean::class.javaPrimitiveType,
                    Boolean::class.javaPrimitiveType,
                )
                // 目标选择器上「能不能选 U 盘 / 小米云盘 / MTP」：宿主按当前设备下标给
                // （`idx != 12, idx != 6, idx != 6`）。能从我的平板的 callback 里读到下标就用它，
                // 否则沿用 FileOpMultiChoiceListener 的 true,true,true。
                val pick = selectionAdapter(rv)?.let { hostPickFlags(ctx, it) }
                val titleRes = stringId(ctx, if (moving) "move_to" else "copy_to")
                val opRes = stringId(ctx, if (moving) "operation_move" else "operation_copy")
                if (pick != null) {
                    picker.invoke(null, activity, titleRes, opRes, pick[0], pick[1], pick[2], true)
                } else {
                    picker.invoke(null, activity, titleRes, opRes, true, true, true, false)
                }
            } else {
                val manager = hostOperationManager(activity, cl) ?: return false
                val fiClass = Class.forName("com.android.fileexplorer.model.FileInfo", false, cl)
                when (key) {
                    "send" -> {
                        // 最近/文档：`send(list, pageName)`；我的平板（FileMultiChoiceCallback）：`send(list)`
                        val withPage = runCatching {
                            manager.javaClass.getMethod("send", List::class.java, String::class.java)
                        }.getOrNull()
                        if (withPage != null) {
                            withPage.invoke(manager, targets, hostPageName(cl))
                        } else {
                            manager.javaClass.getMethod("send", List::class.java).invoke(manager, targets)
                        }
                    }

                    "delete" -> manager.javaClass.getMethod(
                        "deleteFiles",
                        List::class.java,
                        Boolean::class.javaPrimitiveType,
                        Boolean::class.javaPrimitiveType,
                        Boolean::class.javaPrimitiveType,
                    ).invoke(manager, targets, false, false, false)

                    "rename" -> manager.javaClass
                        .getMethod("renameFile", fiClass)
                        .invoke(manager, fileInfo)

                    "detail" -> manager.javaClass
                        .getMethod("showFileInfo", fiClass, String::class.java)
                        .invoke(manager, fileInfo, "")

                    else -> return false
                }
            }
            // 宿主那套每项最后都会 actionMode.finish()，这里保持一致：动作发出后退出多选
            runCatching { stopSelection(rv) }
            Diag.write("filemgr_menu", "direct key=$key n=${targets.size} ok")
            true
        }.getOrElse {
            val cause = (it as? java.lang.reflect.InvocationTargetException)?.targetException ?: it
            Diag.write("filemgr_menu", "direct key=$key failed ${cause.javaClass.simpleName}: ${cause.message}")
            false
        }
    }

    /**
     * 这次动作作用在哪些文件上。
     *
     * 多选状态下就是**全部勾选项**（宿主的 `getCheckedItem()` 也是这么取的，
     * `FileOpMultiChoiceListener.onActionItemClicked` 第一行就是它）；
     * 没有多选时只有光标下这一项。右键本身不该改变选中状态，这里只读不改。
     */
    private fun hostActionTargets(rv: ViewGroup, item: View): List<Any>? {
        val adapter = selectionAdapter(rv)
        if (adapter != null && isInSelectionMode(adapter)) {
            val checked = hostCheckedItems(adapter)
            if (!checked.isNullOrEmpty()) return checked
        }
        val single = hostFileInfo(rv, item)
        return if (single != null) listOf(single) else null
    }

    /** adapter 的 `getCheckedItems()`，把 FileItem 也转成 FileInfo（与宿主 getCheckedItem() 一致）。 */
    private fun hostCheckedItems(adapter: Any): List<Any>? = runCatching {
        val cl = adapter.javaClass.classLoader ?: return null
        val fiClass = Class.forName("com.android.fileexplorer.model.FileInfo", false, cl)
        // 「我的平板」：`getCheckedItems()` 返回的是 FileListItemVO，元素没法直接用；
        // 宿主自己用的是 `getChoiceList()`（元素已经是 FileInfo，`restoreFileInfoList` 就取的这个）。
        val choiceList = methodOrNull(adapter.javaClass, "getChoiceList")?.invoke(adapter) as? List<*>
        if (choiceList != null) {
            val infos = choiceList.filterNotNull().filter { fiClass.isInstance(it) }
            if (infos.isNotEmpty()) return infos
        }
        val method = apiOf(adapter.javaClass).checkedItems
            ?: adapter.javaClass.getMethod("getCheckedItems")
        val raw = method.invoke(adapter) as? List<*> ?: return null
        val convert = runCatching {
            Class.forName("com.android.fileexplorer.model.Util", false, cl)
                .methods.firstOrNull { it.name == "getFileInfoV2" && it.parameterCount == 1 }
        }.getOrNull()
        raw.mapNotNull { entry ->
            when {
                entry == null -> null
                fiClass.isInstance(entry) -> entry
                // FileListItemVO.info 就是宿主用的 FileInfo（与 ItemVOHelper.restoreFileInfoList 一致）
                else -> runCatching {
                    findField(entry.javaClass, "info")?.also { it.isAccessible = true }?.get(entry)
                }.getOrNull()?.takeIf { fiClass.isInstance(it) }
                    ?: runCatching { convert?.invoke(null, entry) }.getOrNull()
            }
        }.ifEmpty { null }
    }.getOrNull()

    /** 光标下这一项对应的 `FileInfo`（不走选中态，直接从 adapter 的 expandableList 里取）。 */
    private fun hostFileInfo(rv: ViewGroup, item: View): Any? = runCatching {
        val adapter = adapterOf(rv)
        if (adapter == null) {
            diagOnce("nofi:adapter") { "nofi adapter=null rv=${rv.javaClass.simpleName}" }
            return null
        }
        val position = positionOf(rv, item)
        if (position < 0) {
            diagOnce("nofi:pos:${adapter.javaClass.name}") {
                "nofi pos<0 adapter=${adapter.javaClass.simpleName} rv=${rv.javaClass.simpleName}"
            }
            return null
        }
        val field = findField(adapter.javaClass, "expandableList")
        if (field == null) {
            // 「我的平板」是另一套适配器（FileSimpleAdapter 家族，没有 expandableList）
            return listItemFileInfo(adapter, position)
        }
        field.isAccessible = true
        val list = field.get(adapter)
        if (list == null) {
            diagOnce("nofi:list:${adapter.javaClass.name}") { "nofi list=null" }
            return null
        }
        val flat = list.javaClass
            .getMethod("getUnflattenedPosition", Int::class.javaPrimitiveType)
            .invoke(list, position)
        if (flat == null) {
            diagOnce("nofi:flat:${adapter.javaClass.name}") { "nofi flat=null pos=$position" }
            return null
        }
        val group = list.javaClass
            .getMethod("getExpandableGroup", flat.javaClass)
            .invoke(list, flat)
        if (group == null) {
            diagOnce("nofi:group:${adapter.javaClass.name}") { "nofi group=null pos=$position" }
            return null
        }
        val childPos = flat.javaClass.getField("childPos").getInt(flat)
        val items = group.javaClass.getMethod("getItems").invoke(group) as? List<*>
        if (items == null) {
            diagOnce("nofi:items:${adapter.javaClass.name}") { "nofi items=null" }
            return null
        }
        val raw = items.getOrNull(childPos)
        if (raw == null) {
            diagOnce("nofi:raw:${adapter.javaClass.name}:$childPos") {
                "nofi raw=null childPos=$childPos size=${items.size}"
            }
            return null
        }
        val cl = adapter.javaClass.classLoader
        if (cl == null) {
            diagOnce("nofi:cl") { "nofi classloader=null" }
            return null
        }
        val fiClass = Class.forName("com.android.fileexplorer.model.FileInfo", false, cl)
        if (fiClass.isInstance(raw)) {
            raw
        } else {
            // 云盘/最近列表里挂的是 FileItem，宿主的 getCheckedItem() 也是这么转的
            val util = Class.forName("com.android.fileexplorer.model.Util", false, cl)
            val convert = util.methods.firstOrNull { it.name == "getFileInfoV2" && it.parameterCount == 1 }
                ?: return null
            val converted = convert.invoke(null, raw)
            if (converted == null) {
                diagOnce("nofi:convert:${raw.javaClass.name}") {
                    "nofi convert=null raw=${raw.javaClass.simpleName} pos=$position"
                }
            }
            converted
        }
    }.getOrElse {
        diagOnce("nofi:ex:${it.javaClass.name}") { "nofi exception ${it.javaClass.simpleName}: ${it.message}" }
        null
    }

    /**
     * 「我的平板」这条链路的单项 FileInfo。
     *
     * 反编译 `view/fileitem/NewFileListRecycleAdapter.java` + `ItemVOHelper.restoreFileInfoList`：
     * `FileSimpleAdapter.mDatas.get(pos)` 是 `FileListItemVO`，它身上的 `info` 字段就是宿主做动作时用的
     * `FileInfo`（`restoreFileInfoList` 就是 `(FileInfo) vo.info`）。
     */
    private fun listItemFileInfo(adapter: Any, position: Int): Any? = runCatching {
        val datas = findField(adapter.javaClass, "mDatas")
            ?.also { it.isAccessible = true }?.get(adapter) as? List<*>
        if (datas == null) {
            diagOnce("nofi:datas:${adapter.javaClass.name}") {
                "nofi no_mDatas adapter=${adapter.javaClass.simpleName} pos=$position"
            }
            return null
        }
        val vo = datas.getOrNull(position)
        if (vo == null) {
            diagOnce("nofi:vo:${adapter.javaClass.name}:$position") {
                "nofi vo=null pos=$position size=${datas.size}"
            }
            return null
        }
        val info = runCatching {
            findField(vo.javaClass, "info")?.also { it.isAccessible = true }?.get(vo)
        }.getOrNull()
        val cl = adapter.javaClass.classLoader
        if (cl == null) {
            diagOnce("nofi:cl") { "nofi classloader=null" }
            return null
        }
        val fiClass = Class.forName("com.android.fileexplorer.model.FileInfo", false, cl)
        when {
            info == null -> {
                diagOnce("nofi:info:${vo.javaClass.name}") {
                    "nofi info=null vo=${vo.javaClass.simpleName} pos=$position"
                }
                null
            }
            fiClass.isInstance(info) -> info
            else -> {
                diagOnce("nofi:infoCls:${info.javaClass.name}") {
                    "nofi info_cls=${info.javaClass.simpleName} vo=${vo.javaClass.simpleName} pos=$position"
                }
                null
            }
        }
    }.getOrElse {
        diagOnce("nofi:voEx:${it.javaClass.name}") { "nofi vo exception ${it.javaClass.simpleName}: ${it.message}" }
        null
    }

    /** 当前 Activity（宿主把它当作 `IBaseActivityOpInterface` 用）。 */
    private fun hostActivity(ctx: Context): Any? {
        var cur: Context? = ctx
        var guard = 0
        while (cur != null && cur !is Activity && guard++ < 6) {
            cur = (cur as? ContextWrapper)?.baseContext
        }
        val activity = cur as? Activity ?: return null
        val itf = runCatching {
            Class.forName(
                "com.android.fileexplorer.listener.base.IBaseActivityOpInterface",
                false,
                activity.javaClass.classLoader,
            )
        }.getOrNull() ?: return null
        return if (itf.isInstance(activity)) activity else null
    }

    private fun hostOperationManager(activity: Any, cl: ClassLoader): Any? = runCatching {
        val itf = Class.forName("com.android.fileexplorer.listener.base.IBaseActivityOpInterface", false, cl)
        val cls = Class.forName("com.android.fileexplorer.filemanager.FileOperationManager", false, cl)
        cls.getConstructor(itf).newInstance(activity)
    }.getOrNull()

    private fun hostPageName(cl: ClassLoader): String = runCatching {
        Class.forName("com.android.fileexplorer.statistics.StatConstants", false, cl)
            .getField("PHONE_TAB")
            .get(null) as String
    }.getOrDefault("")

    /**
     * 「我的平板」页的选择回调。
     *
     * 反编译 `fragment/FileFragment.java` 可以看到：这个页面用的是 `NewFileListRecycleAdapter`
     * （`FileSimpleAdapter` 家族，没有 `expandableList`，也没有 `isInSelectionMode`），
     * 多选/动作全在 `FileFragment.mMultiChoiceCallback`（`FileMultiChoiceCallback`）里，
     * 选中项由 `ItemVOHelper.restoreFileInfoList(adapter.getCheckedItems())` 取出。
     *
     * 这里顺着 fragment 的 `mRecycleAdapter` 字段精确匹配当前 rv 用的适配器，
     * 避免多 tab 时拿错 fragment。
     */
    private fun hostChoiceCallback(ctx: Context, adapter: Any): Any? = runCatching {
        val activity = hostActivity(ctx) ?: return null
        val fm = runCatching {
            activity.javaClass.getMethod("getSupportFragmentManager").invoke(activity)
        }.getOrNull() ?: return null
        val fragments = runCatching {
            fm.javaClass.getMethod("getFragments").invoke(fm) as? List<*>
        }.getOrNull() ?: return null
        for (f in fragments) {
            if (f == null) continue
            val own = findField(f.javaClass, "mRecycleAdapter")
                ?.also { it.isAccessible = true }?.get(f)
            if (own != adapter) continue
            val cb = findField(f.javaClass, "mMultiChoiceCallback")
                ?.also { it.isAccessible = true }?.get(f)
            if (cb != null) return cb
        }
        null
    }.getOrNull()

    /**
     * 复制/移动时目标选择器上「能不能选 U 盘 / 小米云盘 / MTP」。
     *
     * 宿主是按当前设备下标给的：`FileMultiChoiceCallback.copyOrMoveFile(..., idx != 12, idx != 6, idx != 6, true)`，
     * 这里直接从回调对象上读同一个下标，保证和宿主一致。
     */
    private fun hostPickFlags(ctx: Context, adapter: Any): BooleanArray? = runCatching {
        val cb = hostChoiceCallback(ctx, adapter) ?: return null
        val idx = findField(cb.javaClass, "mCurrentDeviceIndex")
            ?.also { it.isAccessible = true }?.get(cb) as? Int ?: return null
        booleanArrayOf(idx != 12, idx != 6, idx != 6)
    }.getOrNull()

    /**
     * 光标处弹出柔光玻璃菜单。
     *
     * 右键本身不改选中状态；某个动作确实要走宿主的批量操作时（发送/移动/删除/更多），
     * 才在点了那一项之后进多选、延时一拍、点宿主操作栏上的同名按钮。
     */
    private fun showContextMenu(rv: ViewGroup, item: View, rawX: Float, rawY: Float) {
        val ctx = rv.context
        val enabled = HookPrefs.fileManagerMenuItems()
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        // 完整顺序（含未启用项）；显示时只取出现在 enabled 里的 key，按此顺序排列。
        val order = HookPrefs.fileManagerMenuOrder()
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }

        val adapterForMenu = selectionAdapter(rv)
        val inSelection = adapterForMenu != null && isInSelectionMode(adapterForMenu)

        // 与宿主 `onPrepareActionMode` 同一套规则：
        // 发送 = 选中项里有文件夹就灰；重命名/详情 = 只有一项时才可点。
        val menuTargets = hostActionTargets(rv, item).orEmpty()
        val menuCount = if (inSelection && menuTargets.isNotEmpty()) menuTargets.size else 1
        val hasDirectory = menuTargets.any { it.isDirectoryOf() }
        fun enabledFor(key: String): Boolean = when (key) {
            "send" -> !hasDirectory
            "rename", "detail" -> menuCount == 1
            else -> true
        }

        val actions = ArrayList<GlassMenuOverlay.Entry>()
        val actionByKey = MENU_ACTIONS.associateBy { it.key }
        // 按用户排序遍历（顺序字段），只取启用的 key；
        // 顺序字段里没覆盖到的启用 key（老版本偏好）按 MENU_ACTIONS 默认顺序补在后面。
        val orderedKeys = order.filter { it in enabled }
        val seen = orderedKeys.toHashSet()
        val rest = MENU_ACTIONS.map { it.key }.filter { it in enabled && it !in seen }
        for (key in orderedKeys + rest) {
            val action = actionByKey[key] ?: continue
            actions += GlassMenuOverlay.Entry(
                label = action.label,
                enabled = enabledFor(action.key),
                onClick = {
                dismissMenu()
                if (action.key == "path") {
                    runCatching { copyPathToClipboard(rv, item) }
                } else if (action.key != "more" && runHostActionDirect(rv, item, action.key)) {
                    // 直接调宿主内部实现：不进多选、不点操作栏/「更多」，界面上什么都不闪。
                    // 走通了就在这里结束；调不到才退回下面那两条老路。
                } else if (action.key == "copy" || action.key == "rename" ||
                    action.key == "detail"
                ) {
                    // 这三项在宿主的「更多」里：先选中并展开「更多」，再在它的弹层里按文字点
                    ensureSelectedForAction(rv, item)
                    rv.postDelayed({
                        val activity = ctx as? Activity
                            ?: (ctx as? ContextWrapper)?.baseContext as? Activity
                        val decor = activity?.window?.decorView
                        runCatching { findClickableByText(decor, "更多")?.performClick() }
                        // 弹层内容可能晚一两帧才绑定，重试几次再放弃
                        retryClickPopupItem(action.label, attempts = 5)
                    }, 280L)
                } else {
                    // 进多选只是为了「让宿主操作栏的按钮存在」，然后立刻点那个按钮。
                    ensureSelectedForAction(rv, item)
                    // 等宿主的选中/操作栏动画走完再点按钮，否则动画被中途截断，看起来就是「闪一下」
                    rv.postDelayed({
                        val activity = ctx as? Activity
                            ?: (ctx as? ContextWrapper)?.baseContext as? Activity
                        val button = findClickableByText(activity?.window?.decorView, action.label)
                        runCatching { button?.performClick() }
                    }, 280L)
                }
                },
            )
        }
        Diag.write(
            "filemgr_menu",
            "enter n=${actions.size} items=$enabled count=$menuCount dir=$hasDirectory " +
                "grey=${actions.filter { !it.enabled }.joinToString(",") { it.label }}",
        )
        if (actions.isEmpty()) return

        // 交给 Miuix 原版 GlassPopup：位置、尺寸、圆角形变、morph 动画全部由组件负责，
        // 模块只给它「锚点（光标左上角）+ 菜单项」。
        val entries = actions
        // 覆盖层绑在 DecorView 上：深浅模式切换会让 Activity 重建，旧窗口连同覆盖层一起销毁；
        // 这时必须换一个绑到新窗口的实例，否则右键会静默失效（00:56 那次就是这么坏的）。
        val root = rv.rootView
        val previous = menuOverlay
        val overlay = if (previous != null && previous.alive && previous.host === root) {
            previous
        } else {
            previous?.destroy()
            GlassMenuOverlay(root).also { menuOverlay = it }
        }
        overlay.open(rawX, rawY, entries)
        Diag.write("filemgr_menu", "open x=$rawX y=$rawY items=${entries.size}")
    }

    /**
     * 复制选中项的文件路径到剪贴板。
     *
     * 不依赖宿主菜单：从 adapter 的 `getCheckedItems()` 拿 `FileInfo`，反射读 `getFilePath()`；
     * 拿不到路径就退回复制这一项显示的文件名。
     */
    private fun copyPathToClipboard(rv: ViewGroup, item: View) {
        val ctx = item.context
        // 右键不再进多选，所以 checkedItems 通常是空的；这里按优先级取：
        // 选中项路径 → 点击项所属 adapter item 的路径 → 文件名
        val text = selectedPath(rv) ?: itemPath(rv, item) ?: fileNameOf(item)
        Diag.write("filemgr_menu", "copy_path text=${text?.take(64)}")
        if (text.isNullOrEmpty()) {
            toast(ctx, "没有取到路径")
            return
        }
        runCatching {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("path", text))
        }
        toast(ctx, "已复制：$text")
    }

    /** 按 adapter position 取这一项的 FileInfo 路径。 */
    private fun itemPath(rv: ViewGroup, item: View): String? = runCatching {
        val pos = positionOf(rv, item)
        if (pos < 0) return@runCatching null
        val adapter = adapterOf(rv) ?: return@runCatching null
        val getItem = adapter.javaClass.getMethod("getItem", Int::class.javaPrimitiveType)
        val obj = getItem.invoke(adapter, pos) ?: return@runCatching null
        runCatching { obj.javaClass.getMethod("getFilePath").invoke(obj) as? String }.getOrNull()
            ?: runCatching {
                obj.javaClass.getMethod("getFileAbsolutePath").invoke(obj) as? String
            }.getOrNull()
            ?: runCatching {
                // expandable adapter：item 是 group，真正的文件在 children 里
                val child = obj.javaClass.getMethod("getItem", Int::class.javaPrimitiveType)
                null
            }.getOrNull()
    }.getOrNull()

    private fun toast(ctx: Context, msg: String) {
        runCatching {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun selectedPath(rv: ViewGroup): String? = runCatching {
        val adapter = selectionAdapter(rv) ?: return@runCatching null
        val items = apiOf(adapter.javaClass).checkedItems?.invoke(adapter) as? List<*>?
            ?: return@runCatching null
        val first = items.firstOrNull() ?: return@runCatching null
        runCatching { first.javaClass.getMethod("getFilePath").invoke(first) as? String }
            .getOrNull()
            ?: runCatching {
                first.javaClass.getMethod("getFileAbsolutePath").invoke(first) as? String
            }.getOrNull()
    }.getOrNull()

    private fun fileNameOf(item: View): String? = runCatching {
        val nameId = item.context.resources.getIdentifier("file_name", "id", PKG)
        (item.findViewById<View>(nameId) as? TextView)?.text?.toString()
    }.getOrNull()

    /**
     * 在宿主「更多」弹层里按文字点目标项。
     *
     * 不能只 `performClick()`：Miuix 的菜单行本身没有 OnClickListener，
     * 点击是 ListView/RecyclerView 通过 `OnItemClickListener` 处理的 —— 直接给行发
     * performClick 什么都不会发生（这就是「点了重命名没反应」的原因）。
     * 这里改成向弹层内容视图派发一对 DOWN/UP，坐标取目标文字的中心，走宿主自己的触摸链路。
     */
    private fun retryClickPopupItem(label: String, attempts: Int) {
        if (attempts <= 0) {
            Diag.write("filemgr_menu", "popup_item_missing label=$label")
            return
        }
        val content = lastPopupContent
        val text = findTextViewByText(content, label)
        if (content != null && text != null) {
            val ok = runCatching { tapPopupItem(content, text) }.getOrDefault(false)
            Diag.write("filemgr_menu", "popup_item_tap label=$label ok=$ok")
            if (ok) return
        }
        // 文字点不到时，用捕获到的 ActionMode Menu 按标题直接触发（反编译确认这条路存在）
        if (invokeViaCapturedMenu(label)) return
        val host = content ?: return
        host.postDelayed({ retryClickPopupItem(label, attempts - 1) }, 220L)
    }

    /** 用捕获的 Menu 按标题找到项，直接调 callback.onActionItemClicked。 */
    private fun invokeViaCapturedMenu(label: String): Boolean = runCatching {
        val menu = capturedMenu ?: return false
        val mode = capturedMode ?: return false
        val callback = capturedCallback ?: return false
        for (i in 0 until menu.size()) {
            val item = menu.getItem(i) ?: continue
            if (item.title?.toString() == label) {
                Diag.write("filemgr_menu", "am_invoke label=$label id=${item.itemId}")
                callback.onActionItemClicked(mode, item)
                return true
            }
        }
        false
    }.getOrDefault(false)

    /** 找到文字完全等于 [text] 的 TextView。 */
    private fun findTextViewByText(root: View?, text: String): TextView? {
        if (root == null) return null
        if (root is TextView && root.text?.toString() == text) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findTextViewByText(root.getChildAt(i), text)?.let { return it }
            }
        }
        return null
    }

    /**
     * 向弹层窗口的**根 View** 派发 DOWN/UP，坐标取目标文字中心的屏幕坐标。
     *
     * 之前往内容容器上派发没反应：菜单行的点击是 `ListView/RecyclerView` 在窗口根上
     * 通过触摸链路处理的，事件必须从根进去才会走命中测试；DOWN 与 UP 之间还要隔一帧，
     * 否则会被当成一次无效手势。
     */
    private fun tapPopupItem(content: View, target: View): Boolean {
        val root = content.rootView ?: return false
        val rLoc = IntArray(2)
        val tLoc = IntArray(2)
        root.getLocationOnScreen(rLoc)
        target.getLocationOnScreen(tLoc)
        val screenX = tLoc[0] + target.width / 2f
        val screenY = tLoc[1] + target.height / 2f
        val x = screenX - rLoc[0]
        val y = screenY - rLoc[1]
        val now = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
        val dispatched = runCatching { root.dispatchTouchEvent(down) }.getOrDefault(false)
        root.postDelayed({
            val up = MotionEvent.obtain(
                SystemClock.uptimeMillis(), SystemClock.uptimeMillis(),
                MotionEvent.ACTION_UP, x, y, 0,
            )
            runCatching { root.dispatchTouchEvent(up) }
            up.recycle()
        }, 70L)
        down.recycle()
        return dispatched
    }

    /** 执行宿主动作前，确保这一项已被选中（没进多选就长按；进了但没勾上就点一下）。 */
    private fun ensureSelectedForAction(rv: ViewGroup, item: View) {
        val adapter = selectionAdapter(rv)
        val inSelection = adapter != null && isInSelectionMode(adapter)
        if (!inSelection) {
            runCatching { item.performLongClick() }
        } else if (!isChildChecked(item)) {
            runCatching { item.performClick() }
        }
    }

    // ------------------------------------------------------------------ 视图工具

    private fun isSidebar(rv: ViewGroup): Boolean =
        rv.id != 0 && rv.id == id(rv.context, ID_NAV_RV)

    /**
     * 路径栏（`PathGallery` 里那个横向 RecyclerView）也是 `RecyclerView`，
     * 我们挂的是 `RecyclerView` 类，所以悬停/按下遮罩、右键菜单都会顺带作用到路径段上 ——
     * 表现就是「鼠标停在路径栏上，路径文字后面出现一块遮罩」。
     * 路径栏不该被这套逻辑碰：按适配器 / id / 父链三重判断，结果按 rv 缓存。
     */
    private fun isPathBar(rv: ViewGroup): Boolean = pathBarCache.getOrPut(rv) {
        runCatching {
            val ctx = rv.context
            val adapter = adapterOf(rv)
            if (adapter != null && adapter.javaClass.name.endsWith("FilePathGalleyAdapter")) {
                return@runCatching true
            }
            if (rv.id != 0 && rv.id == id(ctx, "scroll_container")) return@runCatching true
            var parent: android.view.ViewParent? = rv.parent
            var guard = 0
            while (parent is View && guard++ < 8) {
                val p = parent as View
                val name = p.javaClass.name
                if (name.endsWith("PathGallery") || name.endsWith("FileNavigationBar")) {
                    return@runCatching true
                }
                if (p.id != 0 &&
                    (p.id == id(ctx, "path_gallery") || p.id == id(ctx, "navigation_bar"))
                ) {
                    return@runCatching true
                }
                parent = p.parent
            }
            false
        }.getOrDefault(false)
    }

    private fun isRecyclerView(v: View): Boolean = runCatching {
        apiOfRv(v.javaClass).findChildViewUnder != null
    }.getOrDefault(false)

    private fun findChildUnder(rv: ViewGroup, x: Float, y: Float): View? = runCatching {
        apiOfRv(rv.javaClass).findChildViewUnder?.invoke(rv, x, y) as? View
    }.getOrNull()

    private fun positionOf(rv: ViewGroup, child: View): Int = runCatching {
        apiOfRv(rv.javaClass).getChildAdapterPosition?.invoke(rv, child) as? Int ?: -1
    }.getOrDefault(-1)

    private fun adapterOf(rv: ViewGroup): Any? = runCatching {
        apiOfRv(rv.javaClass).getAdapter?.invoke(rv)
    }.getOrNull()

    private fun itemViewAt(rv: ViewGroup, position: Int): View? = runCatching {
        val holder = apiOfRv(rv.javaClass).findViewHolderAt?.invoke(rv, position) ?: return null
        holder.javaClass.getMethod("getItemView").invoke(holder) as? View
    }.getOrNull()

    private fun isListItem(rv: ViewGroup, v: View): Boolean = runCatching {
        v.isFocusable && v.id != id(rv.context, ID_GROUP_HEADER)
    }.getOrDefault(false)

    /** 列表模式还是宫格模式（列表项整行通栏、图标在左）。 */
    private fun isListMode(rv: ViewGroup, item: View): Boolean {
        val name = item.javaClass.simpleName
        if (name.contains("Grid", ignoreCase = true)) return false
        if (name.contains("List", ignoreCase = true) || name.contains("Row", ignoreCase = true)) {
            return true
        }
        return rv.width > 0 && item.width > rv.width * 0.6f
    }

    /** 一次性诊断：同一个 key 只写一次，避免刷爆诊断文件。 */
    private val diagOnceKeys = HashSet<String>()
    private fun diagOnce(key: String, build: () -> String) {
        if (!diagOnceKeys.add(key)) return
        Diag.write("filemgr_icon", build())
    }

    private fun parentChain(start: View): String {
        val names = ArrayList<String>()
        var cur: View? = start
        var guard = 0
        while (cur != null && guard++ < 6) {
            names.add("${cur.javaClass.simpleName}#${cur.id}")
            cur = cur.parent as? View
        }
        return names.joinToString("<")
    }

    private fun childNames(item: View): String = runCatching {
        if (item !is ViewGroup) return "leaf"
        (0 until minOf(item.childCount, 6)).joinToString(",") {
            val c = item.getChildAt(it)
            "${c.javaClass.simpleName}#${c.id}"
        }
    }.getOrDefault("?")

    /**
     * 找到这一格/这一行的图标视图。
     *
     * 「最近」的格子是 `FileGridItem`，图标带 `file_icon` 这个 id；
     * 「我的平板」的格子是 `FileGridItemWithFav`，**没有这个 id**（实测子 view 是
     * 一串 ImageView + TransferStatusProgress + RoundedImageView），按 id 找会返回 null，
     * 于是图标不跟随也不放大 —— 这就是「只有最近会动」的原因。
     * 所以 id 找不到时退回「面积最大的可见 ImageView」，图标总是那一格里最大的那张图。
     */
    private fun iconOf(item: View): View? {
        val byId = runCatching {
            item.findViewById<View>(id(item.context, ID_FILE_ICON))
        }.getOrNull()
        if (byId != null) return byId
        return largestImageView(item)
    }

    private fun largestImageView(root: View): View? {
        var best: View? = null
        var bestArea = 0
        fun walk(v: View) {
            if (v.visibility != View.VISIBLE) return
            if (v is android.widget.ImageView && v.width > 0 && v.height > 0) {
                val area = v.width * v.height
                if (area > bestArea) {
                    bestArea = area
                    best = v
                }
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        runCatching { walk(root) }
        return best
    }

    private fun id(ctx: Context, name: String): Int = idCache.getOrPut(name) {
        runCatching { ctx.resources.getIdentifier(name, "id", PKG) }.getOrDefault(0)
    }

    /** 宿主的字符串资源 id（复制/移动到、操作名这些标题都要传给宿主的界面）。 */
    private fun stringId(ctx: Context, name: String): Int = stringCache.getOrPut(name) {
        runCatching { ctx.resources.getIdentifier(name, "string", PKG) }.getOrDefault(0)
    }

    /** 按文字找可点击祖先（操作栏按钮只有文字，没有稳定 id）。 */
    private fun findClickableByText(root: View?, text: String): View? {
        if (root == null) return null
        if (root is TextView && root.text?.toString() == text) {
            var cur: View? = root
            while (cur != null) {
                if (cur.isClickable) return cur
                cur = cur.parent as? View
            }
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findClickableByText(root.getChildAt(i), text)?.let { return it }
            }
        }
        return null
    }

    // ------------------------------------------------------------------ 反射

    private data class RvApi(
        val findChildViewUnder: Method?,
        val getChildAdapterPosition: Method?,
        val getAdapter: Method?,
        val findViewHolderAt: Method?,
    )

    private fun apiOfRv(cls: Class<*>): RvApi = rvApiCache.getOrPut(cls) {
        RvApi(
            findChildViewUnder = methodOrNull(
                cls, "findChildViewUnder",
                Float::class.javaPrimitiveType!!, Float::class.javaPrimitiveType!!,
            ),
            getChildAdapterPosition = methodOrNull(cls, "getChildAdapterPosition", View::class.java),
            getAdapter = methodOrNull(cls, "getAdapter"),
            findViewHolderAt = methodOrNull(
                cls, "findViewHolderForAdapterPosition", Int::class.javaPrimitiveType!!,
            ),
        )
    }

    private fun selectionAdapter(rv: ViewGroup): Any? = runCatching {
        var a: Any? = adapterOf(rv)
        var guard = 0
        while (a != null && guard++ < 4) {
            // 最近/文档：ActionMode 那套用 isInSelectionMode；
            // 我的平板：FileSimpleAdapter 家族用的是 miuix 的 isSelectionModeActive。
            val api = apiOf(a.javaClass)
            if (api.isInSelectionMode != null || api.isSelectionModeActive != null) return a
            a = wrappedOf(a)
        }
        null
    }.getOrNull()

    private fun wrappedOf(a: Any): Any? = runCatching {
        var c: Class<*>? = a.javaClass
        while (c != null) {
            val f = c.declaredFields.firstOrNull {
                it.name == "wrapped" || it.name == "mWrapped" || it.name == "mAdapter"
            }
            if (f != null) {
                f.isAccessible = true
                return f.get(a)
            }
            c = c.superclass
        }
        null
    }.getOrNull()

    private fun isInSelectionMode(adapter: Any): Boolean = runCatching {
        val api = apiOf(adapter.javaClass)
        val viaMode = (api.isInSelectionMode?.invoke(adapter)
            ?: api.isSelectionModeActive?.invoke(adapter)) as? Boolean
        viaMode
            ?: ((methodOrNull(adapter.javaClass, "getChoiceList")
                ?.invoke(adapter) as? List<*>)?.isNotEmpty() == true)
    }.getOrDefault(false)

    private fun unflatten(adapter: Any, position: Int): Pair<Int, Int>? = runCatching {
        val field = findField(adapter.javaClass, "expandableList") ?: return null
        field.isAccessible = true
        val list = field.get(adapter) ?: return null
        val method = list.javaClass.getMethod(
            "getUnflattenedPosition",
            Int::class.javaPrimitiveType,
        )
        val pos = method.invoke(list, position) ?: return null
        val g = pos.javaClass.getField("groupPos").getInt(pos)
        val c = pos.javaClass.getField("childPos").getInt(pos)
        if (c < 0) null else g to c
    }.getOrNull()

    private fun findField(cls: Class<*>, name: String): Field? {
        var c: Class<*>? = cls
        while (c != null) {
            val f = runCatching { c!!.getDeclaredField(name) }.getOrNull()
            if (f != null) return f
            c = c.superclass
        }
        return null
    }

    private data class AdapterApi(
        val isInSelectionMode: Method?,
        val isSelectionModeActive: Method?,
        val start: Method?,
        val stop: Method?,
        val clearAll: Method?,
        val checkAll: Method?,
        val checkedItems: Method?,
        val setChildChecked: Method?,
    )

    private fun apiOf(cls: Class<*>): AdapterApi = adapterApiCache.getOrPut(cls) {
        AdapterApi(
            isInSelectionMode = methodOrNull(cls, "isInSelectionMode"),
            isSelectionModeActive = methodOrNull(cls, "isSelectionModeActive"),
            start = methodOrNull(cls, "startMultipleChoiceMode", Int::class.javaPrimitiveType!!),
            stop = methodOrNull(cls, "stopMultipleChoiceMode"),
            clearAll = methodOrNull(cls, "clearAll"),
            checkAll = methodOrNull(cls, "checkAll"),
            checkedItems = methodOrNull(cls, "getCheckedItems"),
            setChildChecked = methodOrNull(
                cls,
                "setChildChecked",
                Boolean::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
                Boolean::class.javaPrimitiveType!!,
                Boolean::class.javaPrimitiveType!!,
            ),
        )
    }

    private fun methodOrNull(cls: Class<*>, name: String, vararg params: Class<*>): Method? =
        runCatching { cls.getMethod(name, *params) }.getOrNull()
}
