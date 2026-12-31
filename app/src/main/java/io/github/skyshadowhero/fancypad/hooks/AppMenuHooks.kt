package io.github.skyshadowhero.fancypad.hooks

import io.github.skyshadowhero.fancypad.*

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.database.DataSetObserver
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.TextView
import top.yukonga.miuix.kmp.blur.Backdrop
import androidx.compose.ui.geometry.Rect
import io.github.libxposed.api.XposedInterface
import java.io.File
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * FancyPad · 「右键菜单」域：把**应用进程内**弹出的菜单换成 Miuix 观感。
 * 作用域 = 目标应用自身（本机先只挂 `mark.via`）。
 *
 * ## 为什么不在 SystemUI 里做
 *
 * 真机实测（HyperOS 4.0 / Android 17，sendevent 合成鼠标右键 + screencap 截图取证）：
 *
 * ```
 * Window #20 Window{3de398b u0 PopupWindow:3c31ce6}:
 *     mOwnerUid=10314   package=mark.via                  ← 应用自己的进程
 *     mAttrs={(1465,1330)(374x440) ty=APPLICATION_PANEL surfaceInsets=Rect(16,16-16,16)}
 *     mParentWindow=Window{e20a4f2 u0 mark.via/mark.via.Shell}  mLayoutAttached=true
 * ```
 *
 * 右键菜单是这个应用自己 `PopupWindow.showAsDropDown()` 弹出来的 —— 而
 * 「长按/选中菜单」是 SystemUI 画的（模块已不再介入）。两者是**两条完全不同的路径**：
 * 后者改一处全局生效，前者**只能逐应用注入**（LSPosed 没有通配符作用域）。
 *
 * ## 为什么 hook 在 PopupWindow 这个公共漏斗上
 *
 * 系统 WebView 自带菜单实现（`org.chromium/android_webview/contextmenu/AwContextMenuHelper`，类名未混淆），
 * 框架自己的菜单（`ListPopupWindow` / `MenuPopupWindow`）又长得一样，而且**都会经过 `PopupWindow` 的显示入口**。
 * 所以这里只 hook `PopupWindow.showAsDropDown(View,int,int,int)` 与 `showAtLocation(View,int,int,int)`
 * （前者是所有 showAsDropDown 重载的收口），一个 hook 覆盖两种来源，不依赖任何未混淆私有类名。
 *
 * ## 怎么避免误伤普通弹窗
 *
 * 只处理「内容视图里含一个 **≥2 行**的 `ListView`」的弹窗 —— 菜单都长这样，
 * Tooltip / Toast / 按钮气泡不会。判定不过就直接返回，一个字节都不改。
 *
 * ## 换成什么（数值取自 miuix 源码，不是猜的）
 *
 * | 项 | Miuix 取值 | 出处 |
 * |---|---|---|
 * | 圆角 | 16dp | `miuix-ui/basic/ListPopup.kt` → `ListPopupContent.cornerRadius` |
 * | 底色 | `colorScheme.surfaceContainer` | 同上 → `ListPopupContent.backgroundColor` |
 * | 浅色取值 | `Color.White`（#FFFFFF） | `miuix-ui/theme/Colors.kt` 浅色方案字面值 |
 * | 深色取值 | `#242424` | `miuix-ui/theme/Colors.kt` 深色方案 |
 * | 文字色 | `onSurfaceContainer` | `theme/Colors.kt` |
 * | 字号 / 字重 | 16sp（`Body1`）+ Medium | `basic/Dropdown.kt` → `DropdownImpl` 标题 |
 * | 高亮 | 扁平矩形叠加层：悬停 6% / 按下 10% / 聚焦 8% 的 `onBackground` | `utils/MiuixIndication.kt` |
 * | 每行横向内边距 | 20dp | `basic/Dropdown.kt` → `DropdownDefaults.InsideHorizontalPadding` |
 * | 中间行纵向内边距 | 12dp | `basic/Dropdown.kt` → `DropdownDefaults.MiddleVerticalPadding` |
 * | 首/末行纵向内边距 | 20dp | `basic/Dropdown.kt` → `DropdownDefaults.FirstLastVerticalPadding` |
 * | 入场 | 缩放 0.92 → 1 | 原实现只有窗口自带的淡入 |
 *
 * ## 为什么改造推迟到「布局之后」
 *
 * 两件事都必须在布局完成后做：
 * 1. **菜单项是布局阶段才填进 ListView 的**，之前子视图根本不存在，改不到文字；
 * 2. **选层要靠尺寸**（谁真正在画底色、面积多大），`show()` 那一刻所有视图宽高还是 0。
 *
 * 上一版就是在这里踩坑：`show()` 时用 `background.opacity == OPAQUE` 挑层，
 * 结果真正在画那层灰的**是半透明的**，没被选中也没被清掉 —— 于是「圆角变了（靠 clipToOutline 裁出来），
 * 颜色没变（灰仍然由那一层画）」。现在改成：布局后按「会画的层里面积最大的那个」当选，
 * 其余会画的层全部清掉。
 *
 * ## 诊断通道
 *
 * 本机 logcat 已停（`logcat -d` 只有 4 月的旧记录），框架的 RemotePreferences 在 hook 进程侧写不进去，
 * 所以现场写到**目标应用自己的 cache 目录**：`<app cache>/fancypad-appmenu.log`。
 * 只记前几次，读法：
 * ```
 * su -c 'cat /data/data/mark.via/cache/fancypad-appmenu.log'
 * ```
 *
 * ## 稳定性
 *
 * 全程 `runCatching`：任何一步拿不到就放弃本次改造，绝不抛给宿主应用。
 * 开关 [PrefKeys.APPMENU_ENABLED] 默认关闭，关掉即完全不介入。
 */
class AppMenuHooks(private val module: XposedInterface) {

    private companion object {
        const val LOG_NAME = "fancypad-appmenu.log"

        /** 最多记录几次现场，避免反复刷文件 */
        const val MAX_DIAG = 24
    }

    @Volatile
    private var installed = false

    /** 热重载后重新安装用：放掉幂等守卫。 */
    fun resetInstalled() { installed = false }

    /**
     * 每个宿主窗口一个柔光玻璃覆盖层。
     *
     * 键用 `content.rootView`（Activity 的 DecorView）而不是弹窗内容：宿主菜单点完就
     * `dismiss()`，内容 View 会立刻 detach；覆盖层必须活到 200ms 淡出结束。
     */
    private val glassOverlays = WeakHashMap<View, GlassMenuOverlay>()

    /** 已经为这个弹窗实例弹过玻璃菜单：宿主收起时还会触发全局布局，不能让它再弹一次。 */
    private val presentedPopups = WeakHashMap<PopupWindow, Boolean>()

    /** 正在截背景快照、还没弹出来的弹窗：防止重复进入 presentMenu。 */
    private val presentingPopups = WeakHashMap<PopupWindow, Boolean>()

    /** 宿主弹窗 → 覆盖层。宿主弹窗被 dismiss 时事件驱动地收起覆盖层（不再轮询 isShowing）。 */
    private val popupOverlays = WeakHashMap<PopupWindow, GlassMenuOverlay>()

    /** 正在等菜单行就绪的弹窗（全局布局回调，不再定时重试）。 */
    private val pendingPresentations = WeakHashMap<PopupWindow, PendingPresentation>()

    /** 宿主弹窗被我们改过之前的窗口 flags，恢复输入时还原。 */
    private val originalFlags = WeakHashMap<View, Int>()

    /** 最近一次鼠标/悬停位置（屏幕坐标）；决定菜单动画从哪个角起手。 */
    @Volatile
    private var lastPointerX = Float.NaN

    @Volatile
    private var lastPointerY = Float.NaN

    private val diagCount = AtomicInteger()

    /**
     * 由 [XposedEntry] 在目标应用进程里调用。可重复调用。
     *
     * @return true = 已装好（含「本来就装过」）；false = 一个都没装上，可以重试。
     *
     * 一旦有 hook 装上了就不再重试：这几个 Hook 挂在框架全局方法上，重复注册会把
     * 同一个调用点叠加多层拦截，比「少装一个」危险得多。
     */
    fun install(classLoader: ClassLoader): Boolean {
        if (installed) return true
        var ok = 0
        try {
            val cls = PopupWindow::class.java

            // showAsDropDown(View, int, int, int) 是所有 showAsDropDown 重载的收口
            val showAsDropDown = cls.getDeclaredMethod(
                "showAsDropDown",
                View::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
            )
            module.hook(showAsDropDown)
                .setId("appmenu_show_dropdown")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    // 在 show() 之前把目标菜单的内容设为透明：原生弹窗从第一帧就不可见，
                    // 不会先闪一下安卓原生的菜单再切到玻璃。
                    val preHide = runCatching {
                        val popup = chain.getThisObject() as? PopupWindow
                        val content = popup?.contentView
                        if (content != null && isTargetMenuContent(content)) {
                            content.alpha = 0f
                            true
                        } else {
                            false
                        }
                    }.getOrDefault(false)
                    val result = chain.proceed()
                    runCatching {
                        val popup = chain.getThisObject() as? PopupWindow
                        val anchorView = runCatching { chain.getArg(0) as? View }.getOrNull()
                        onShown(popup, anchorView, preHide)
                    }
                    result
                }
            ok++

            val showAtLocation = cls.getDeclaredMethod(
                "showAtLocation",
                View::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
            )
            module.hook(showAtLocation)
                .setId("appmenu_show_at_location")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val preHide = runCatching {
                        val popup = chain.getThisObject() as? PopupWindow
                        val content = popup?.contentView
                        if (content != null && isTargetMenuContent(content)) {
                            content.alpha = 0f
                            true
                        } else {
                            false
                        }
                    }.getOrDefault(false)
                    val result = chain.proceed()
                    runCatching {
                        val popup = chain.getThisObject() as? PopupWindow
                        val anchorView = runCatching { chain.getArg(0) as? View }.getOrNull()
                        onShown(popup, anchorView, preHide)
                    }
                    result
                }
            ok++

            // 宿主弹窗被应用/系统收掉时（选中、失焦、Activity 退出），同步收起覆盖层。
            // 以前靠主线程 Handler 每 250ms 轮询 isShowing；现在直接 hook dismiss()，
            // 既事件驱动，又能拿到真实的收起时机。
            val dismissMethod = cls.getDeclaredMethod("dismiss")
            module.hook(dismissMethod)
                .setId("appmenu_dismiss")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val popup = chain.getThisObject() as? PopupWindow
                    if (popup != null) onHostPopupDismissed(popup)
                    chain.proceed()
                }
            ok++

            // 鼠标位置：右键菜单弹出前最后一次悬停 / 移动的位置。
            // 动画起手角要按「菜单相对鼠标的方向」选（鼠标在菜单下方 → 从底边起手）。
            runCatching {
                val dispatchGeneric = View::class.java.getDeclaredMethod(
                    "dispatchGenericMotionEvent",
                    android.view.MotionEvent::class.java,
                )
                module.hook(dispatchGeneric)
                    .setId("appmenu_pointer")
                    .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                    .intercept { chain ->
                        runCatching {
                            val ev = chain.getArg(0) as? android.view.MotionEvent
                            if (ev != null &&
                                (ev.source and android.view.InputDevice.SOURCE_MOUSE) != 0
                            ) {
                                lastPointerX = ev.rawX
                                lastPointerY = ev.rawY
                            }
                        }
                        chain.proceed()
                    }
                ok++
            }

        } catch (t: Throwable) {
            L.w("event=app_menu_install_failed hooks=$ok ${t.javaClass.simpleName}: ${t.message}")
            installed = ok > 0
            return ok > 0
        }
        installed = true
        L.i("event=app_menu_installed hooks=$ok")
        return ok > 0
    }

    // ------------------------------------------------------------------ 判定

    /** 每次 `PopupWindow` 显示都会进来；判定不过就直接返回。 */
    private fun onShown(popup: PopupWindow?, anchor: View?, preHidden: Boolean = false) {
        if (popup == null) return
        val content = runCatching { popup.contentView }.getOrNull() ?: return
        // 每次改造前从框架重读偏好：不然「在 App 里关掉开关」对已注入的进程不生效
        //（变更通知不一定能到达已注入进程，旧快照会一直用下去）。
        runCatching { HookPrefs.rebind(module) }

        if (!HookPrefs.appMenuEnabled()) {
            if (preHidden) content.alpha = 1f
            diag(content, "skipped reason=disabled")
            return
        }
        val ctx = runCatching { content.context }.getOrNull() ?: return

        // 分类开关 + 应用白名单（白名单为空 = 不限制）。
        val list0 = findMenuList(content)
        if (list0 == null) {
            // 不是 ListView：自动填充、文字选择栏这类「按钮弹窗」也强制套玻璃。
            val textEntries = if (HookPrefs.appMenuAppAllowed(ctx.packageName)) {
                textMenuEntries(content)
            } else {
                emptyList()
            }
            if (textEntries.isNotEmpty() &&
                runCatching {
                    presentGenericMenu(popup, content, anchor, textEntries)
                }.getOrDefault(false)
            ) {
                diag(content, "glass text n=${textEntries.size}")
                return
            }
            L.i(
                "event=appmenu_probe reason=no_menu_list pkg=${ctx.packageName} " +
                    "cls=${content.javaClass.name} focusable=${popup.isFocusable}",
            )
            if (preHidden) content.alpha = 1f
            if (HookPrefs.appMenuEnabled()) diag(content, "probe reason=no_menu_list")
            return
        }
        // **只在确认是目标菜单时才动手**：用 ListView 自身的类名判定。
        // 注意不能按"行"判定 —— `show()` 刚返回时 ListView 还没布局，子项是空的。
        //   框架菜单 → MenuPopupWindow$MenuDropDownListView
        //   网页菜单 → KeyboardAccessibleListView
        // 其它弹窗（下拉框 / 自动补全 / 分享面板 / 应用自己的选择菜单 / SystemUI 的长按工具栏）
        // 一个字节都不碰 —— 这是之前误伤长按菜单宽度的根源。
        val listCls = list0.javaClass.name
        L.i(
            "event=appmenu_popup list=$listCls rows=${rowCount(list0)} " +
                "pkg=${ctx.packageName}",
        )
        if (!listCls.contains("MenuDropDownListView") &&
            !listCls.contains("KeyboardAccessibleListView")
        ) {
            if (preHidden) content.alpha = 1f
            diag(content, "skipped reason=not_target_menu cls=$listCls")
            return
        }
        if (!HookPrefs.appMenuAppAllowed(ctx.packageName)) {
            if (preHidden) content.alpha = 1f
            diag(content, "skipped reason=app_not_allowed pkg=${ctx.packageName}")
            return
        }

        // 入场动画**不碰**：缩放/pivot 那套会带副作用（实测会被原生窗口动画与后续
        // 布局互相干扰），这里保留宿主/系统自己的出现动画。

        // 改造统一推迟到布局之后（子视图存在、尺寸已知）。只挂 ViewTreeObserver
        // 的全局布局回调：每次布局后检查一次，行齐了立刻弹；没有行就保持监听，
        // 等下一次布局（Chromium 的菜单经常在第一次布局之后才把行填进来）。
        // 不用定时轮询，弹窗收起时在 onHostPopupDismissed 里把监听摘掉。
        val pending = PendingPresentation(popup, ctx, content, list0, anchor)
        synchronized(pendingPresentations) { pendingPresentations[popup] = pending }
        pending.start()
    }

    /** 宿主弹窗收起（dismiss hook）：摘掉等待布局的回调，并把覆盖层跟着收掉。 */
    private fun onHostPopupDismissed(popup: PopupWindow) {
        synchronized(pendingPresentations) {
            pendingPresentations.remove(popup)?.cancel()
        }
        val overlay = synchronized(popupOverlays) { popupOverlays.remove(popup) }
        if (overlay != null) {
            L.i("event=appmenu_host_dismiss_event showing=${popup.isShowing}")
            overlay.dismiss(notify = false)
        }
    }

    /**
     * 等宿主菜单行就绪：挂全局布局回调 + 一次 post，不做定时重试。
     * 每次布局完检查；行齐了立刻 [presentMenu] 并摘掉监听，弹窗收起时由
     * [onHostPopupDismissed] 调 [cancel] 清理，不会泄漏。
     */
    private inner class PendingPresentation(
        private val popup: PopupWindow,
        private val ctx: Context,
        private val content: View,
        private val list0: ListView,
        private val anchor: View?,
    ) {
        private var finished = false
        private var cancelled = false
        private var observedAdapter: android.widget.ListAdapter? = null
        private val vto = content.viewTreeObserver
        private val layoutListener = ViewTreeObserver.OnGlobalLayoutListener { attempt() }
        private val detachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) { cancel() }
        }
        private val dataObserver = object : DataSetObserver() {
            override fun onChanged() = attempt()
            override fun onInvalidated() = attempt()
        }

        fun start() {
            if (finished || cancelled) return
            vto.addOnGlobalLayoutListener(layoutListener)
            content.addOnAttachStateChangeListener(detachListener)
            attachAdapter(list0)
            // 已经在布局完成后才调用 show() 的情况：一次 post 即可，不是轮询。
            content.post { attempt() }
        }

        private fun attachAdapter(list: ListView) {
            val adapter = runCatching { list.adapter }.getOrNull() ?: return
            if (observedAdapter === adapter) return
            detachAdapter()
            runCatching { adapter.registerDataSetObserver(dataObserver) }
            observedAdapter = adapter
        }

        private fun detachAdapter() {
            val adapter = observedAdapter ?: return
            observedAdapter = null
            runCatching { adapter.unregisterDataSetObserver(dataObserver) }
        }

        private fun attempt() {
            if (finished || cancelled) return
            if (!popup.isShowing) {
                cancel()
                return
            }
            val listNow = findMenuList(content) ?: list0
            attachAdapter(listNow)
            val rows = runCatching { menuRows(listNow) }.getOrDefault(emptyList())
            val labels = rows.map { rowLabel(it) }
            if (rows.isEmpty() || labels.all { it.isBlank() }) {
                // 还没填行：保持宿主透明，继续等下一次布局（不轮询）。
                return
            }
            finished = true
            detach()
            synchronized(pendingPresentations) {
                if (pendingPresentations[popup] === this) pendingPresentations.remove(popup)
            }
            runCatching { presentMenu(popup, ctx, content, listNow, anchor) }
        }

        fun cancel() {
            if (cancelled) return
            cancelled = true
            detach()
            synchronized(pendingPresentations) {
                if (pendingPresentations[popup] === this) pendingPresentations.remove(popup)
            }
        }

        private fun detach() {
            runCatching { vto.removeOnGlobalLayoutListener(layoutListener) }
            runCatching { content.removeOnAttachStateChangeListener(detachListener) }
            detachAdapter()
        }
    }

    // ------------------------------------------------------------------ 改造

    /** 内容里是否含目标 ListView（框架/Chromium 菜单）。 */
    private fun isTargetMenuContent(content: View): Boolean {
        var found = false
        forEachView(content) { v ->
            if (v is ListView) {
                val cls = v.javaClass.name
                if (cls.contains("MenuDropDownListView") ||
                    cls.contains("KeyboardAccessibleListView")
                ) {
                    found = true
                }
            }
        }
        return found
    }

    /**
     * 非 ListView 的弹窗（自动填充、文字选择栏等）：把所有「可点文字行」当成菜单项套玻璃。
     */
    private fun textMenuEntries(content: View): List<GlassMenuOverlay.Entry> {
        val found = LinkedHashMap<View, TextView>()
        forEachView(content) { v ->
            if (v is TextView) {
                val text = v.text?.toString()?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    var target: View = v
                    var parent = v.parent
                    var guard = 0
                    while (parent is View && guard++ < 8) {
                        if (target.isClickable) break
                        target = parent
                        parent = parent.parent
                    }
                    if (target.isClickable) {
                        found.putIfAbsent(target, v)
                    }
                }
            }
        }
        if (found.size > 12) return emptyList()
        return found.map { (view, textView) ->
            GlassMenuOverlay.Entry(
                label = textView.text?.toString()?.trim().orEmpty(),
                enabled = view.isEnabled,
                iconDrawable = textIcon(textView),
                onClick = { runCatching { view.performClick() } },
            )
        }
    }

    private fun presentGenericMenu(
        popup: PopupWindow,
        content: View,
        anchor: View?,
        entries: List<GlassMenuOverlay.Entry>,
    ): Boolean {
        if (entries.isEmpty()) return false
        val root = runCatching { hostRoot(anchor, content) }.getOrNull() ?: return false
        // 覆盖层是铺满整屏的 window，坐标必须用屏幕坐标；用 root 相对坐标在
        // 分屏 / 平行窗口 / showAtLocation(parent=null) 的应用里会被减成 0,0，
        // 菜单就跑到左上角去了。
        val location = IntArray(2).also { content.getLocationOnScreen(it) }
        val left = location[0].toFloat()
        val top = location[1].toFloat()
        val bounds = Rect(left, top, left, top)
        val hostDecor = runCatching { content.rootView }.getOrNull()
        hostDecor?.alpha = 0f
        setHostInputEnabled(content, false)
        openGlassMenu(
            popup = popup,
            ctx = content.context,
            content = content,
            root = root,
            bounds = bounds,
            entries = entries,
            hostDecor = hostDecor,
            snapshot = null,
            rows = entries.size,
        )
        return true
    }

    /**
     * 把宿主弹窗换成 **Miuix 柔光玻璃菜单**（1:1 复用 [GlassMenuOverlay]）。
     *
     * 做法：
     * 1. 从宿主 ListView 里读菜单项（文字 / 是否可用 / 点击动作）；
     * 2. 在原弹窗位置盖一层 Compose 覆盖层（`GlassDropdownPopup` + `GlassPopupItem`，
     *    框架菜单带一次性背景快照、WebView 菜单 `backdrop = null`：不采样背景，
     *    但都保留 bloom 描边、Regular 阴影、4→24dp 圆角、50ms 淡入 / 200ms 淡出与 30dp 动画模糊）；
     * 3. 宿主弹窗**留着但设成透明** —— 点击/多选状态还需要它，等用户点完再 dismiss。
     *
     * 读不到行（没有行、取不到文字）时把已经设成透明的宿主内容恢复回原生菜单，
     * 保证不会出现"菜单没反应"或"菜单隐身但仍占着窗口"。
     */
    private fun presentMenu(
        popup: PopupWindow,
        ctx: Context,
        content: View,
        list: ListView,
        anchor: View?,
    ) {
        if (!popup.isShowing) return
        synchronized(presentedPopups) { if (presentedPopups[popup] == true) return }
        synchronized(presentingPopups) { if (presentingPopups[popup] == true) return }
        // 必须挂到 **Activity 的 DecorView** 上：弹窗内容的 rootView 是 PopupDecorView，
        // 宿主一 dismiss 就 detach，覆盖层会跟着被杀，200ms 淡出根本跑不完。
        val root = runCatching { hostRoot(anchor, content) }.getOrNull() ?: return

        val rows = menuRows(list)
        val labels = rows.map { rowLabel(it) }
        // 只有「一行都读不到」或「所有行都没文字」才退回旧的重绘。
        // 之前要求 ≥2 行，像文本框的「自动填充」这种单行菜单会一直落到兜底样式 —— 看起来就是玻璃没了。
        //
        // ★ 这里**不能**把 popup 记成 presented：行是延迟填的（单行菜单常在第一次
        //   global layout 时还是 0 行 / 空文字），120ms 兜底那次回调才是拿得到文字的时机。
        //   记了 presented 就等于放弃后续重试，单行/短菜单会永久保持原生样式。
        if (rows.isEmpty() || labels.all { it.isBlank() }) {
            // 退回原生菜单：show hook 已经先把内容设成透明了（防止第一帧闪原生），
            // 这里必须恢复，否则读不到行时菜单会“隐身”但继续占着窗口。
            runCatching { content.alpha = 1f }
            diag(content, "glass_fallback rows=${rows.size} labels=$labels")
            return
        }

        val location = IntArray(2).also { content.getLocationOnScreen(it) }
        // 同上：覆盖层是全屏 window，anchor 用屏幕坐标，不能再减 rootLocation。
        // 分屏 / 平行窗口里宿主 root 不在 (0,0)，减完就会跑到左上角。
        val left = location[0].toFloat()
        val top = location[1].toFloat()
        val display = content.resources.displayMetrics
        val screenWidth = display.widthPixels.toFloat()
        val screenHeight = display.heightPixels.toFloat()
        // 锚点用宿主弹窗的**左上角这一个点**，不要整块矩形：Miuix 的弧线动画在
        // 「锚点被面板完全包住」时会把起点放在锚点中心，看起来就像从面板中间/右上冒出来。
        // 只改 WebView：左右保持原来的锚点，上下放到屏幕正中。
        // 按行高估一个高度，把锚点放在「居中后的面板顶部」；面板会从中间往下展开。
        val webViewMenu = list.javaClass.name.contains("KeyboardAccessibleListView")
        val bounds = if (webViewMenu) {
            // 按「菜单相对鼠标的方向」选起手角：鼠标在菜单下方 → 取菜单底边（从下往上弹），
            // 在上方 → 取顶边；鼠标在菜单右侧 → 取右边缘，左侧 → 左边缘。
            val px = lastPointerX
            val py = lastPointerY
            val right = left + content.width
            val bottom = top + content.height
            val usable = !lastPointerX.isNaN() && !lastPointerY.isNaN() &&
                px > screenWidth * 0.15f && py > screenHeight * 0.15f
            if (usable) {
                val anchorX = when {
                    px < left -> left
                    px > right -> right
                    else -> px
                }
                val anchorY = when {
                    py < top -> top
                    py > bottom -> bottom
                    else -> py
                }
                Rect(anchorX, anchorY, anchorX, anchorY)
            } else {
                // 拿不到鼠标位置：退回上下居中
                val density = content.resources.displayMetrics.density
                val estimatedHeight = rows.size * 44f * density + 16f * density
                val midY = screenHeight / 2f
                val targetTop = (midY - estimatedHeight / 2f)
                    .coerceIn(0f, (screenHeight - estimatedHeight).coerceAtLeast(0f))
                Rect(left, targetTop, left, targetTop)
            }
        } else {
            val hostBottom = top + content.height
            val anchorY = if (hostBottom > screenHeight / 2f) hostBottom else top
            // 屏幕右半边的菜单会用 Ltr（从右缘起手）；Ltr 下 Miuix 把面板右缘对齐锚点，
            // 直接给 host.left 会整块往左偏一个菜单宽。这里改给 host.right，位置才回到原处。
            val hostRight = left + content.width
            val anchorX = if (hostRight > screenWidth / 2f) hostRight else left
            Rect(anchorX, anchorY, anchorX, anchorY)
        }

        // 宿主弹窗的 DecorView：要透明的是它，而不是里面的 ListView。
        val hostDecor = runCatching { content.rootView }.getOrNull()
        val icons = if (HookPrefs.appMenuIcons()) rows.map { rowIcon(it) } else List(rows.size) { null }
        val entries = rows.mapIndexed { index, row ->
            GlassMenuOverlay.Entry(
                label = labels[index],
                enabled = row.isEnabled,
                iconDrawable = icons[index],
                onClick = {
                    if (clickHostRow(list, row)) {
                        content.postDelayed({
                            runCatching { if (popup.isShowing) popup.dismiss() }
                        }, 80L)
                    } else {
                        // 点击没被宿主接住：把宿主菜单恢复出来，至少不让用户卡在空白里。
                        // 之前只在 presentMenu 里关掉过输入/焦点（setHostInputEnabled），
                        // 只恢复 alpha 会得到「菜单看得见但点不动」，必须一起打开。
                        hostDecor?.alpha = 1f
                        setHostInputEnabled(content, true)
                    }
                },
            )
        }

        // 先藏宿主：整个 PopupDecorView（含单独的 PopupBackgroundView 底色层）都透明，
        // 只留下我们这层柔光玻璃。
        hostDecor?.alpha = 0f
        // 宿主弹窗必须彻底失去输入/焦点：只设 alpha=0 的话它仍占着焦点，
        // 输入法的 servedView 会一直停在菜单的 ListView 上，键盘就弹不出来 / 点不动。
        setHostInputEnabled(content, false)
        synchronized(presentingPopups) { presentingPopups[popup] = true }
        // WebView 菜单不截背景：PixelCopy 会逼 WebView 重绘一帧，整页看起来就是闪一下。
        // 框架菜单用一次性快照做柔光玻璃的背景采样；WebView 菜单退回不透明玻璃（描边/阴影/动画都在）。
        val deliver: (Backdrop?) -> Unit = { snapshot ->
            synchronized(presentingPopups) { presentingPopups.remove(popup) }
            if (!popup.isShowing) {
                hostDecor?.alpha = 1f
            } else {
                openGlassMenu(
                    popup = popup,
                    ctx = ctx,
                    content = content,
                    root = root,
                    bounds = bounds,
                    entries = entries,
                    hostDecor = hostDecor,
                    snapshot = snapshot,
                    rows = rows.size,
                )
            }
        }
        if (webViewMenu) deliver(null) else captureWindowSnapshot(content, deliver)
    }

    /** 把宿主窗口截成一张静态图（PixelCopy），给玻璃材质当背景采样；失败就退回不透明玻璃。 */
    private fun captureWindowSnapshot(anchor: View, onReady: (Backdrop?) -> Unit) {
        val activity = findActivity(anchor)
        val decor = activity?.window?.decorView
        if (activity == null || decor == null || decor.width <= 0 || decor.height <= 0) {
            onReady(null)
            return
        }
        val width = decor.width
        val height = decor.height
        val bitmap = runCatching {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        }.getOrNull() ?: run {
            onReady(null)
            return
        }
        val main = Handler(Looper.getMainLooper())
        var delivered = false
        fun finish(result: Bitmap?) {
            if (delivered) {
                result?.recycle()
                return
            }
            delivered = true
            onReady(result?.let { windowSnapshotBackdrop(it) })
        }
        runCatching {
            PixelCopy.request(
                activity.window,
                bitmap,
                { result ->
                    if (result == PixelCopy.SUCCESS) finish(bitmap) else finish(null)
                },
                main,
            )
        }.onFailure { finish(null) }
        // 超时兜底：截不到就用不透明玻璃，绝不让菜单等在那里。
        main.postDelayed({ finish(null) }, 220L)
    }

    private fun findActivity(view: View): Activity? {
        var context: Context? = view.context
        while (context is ContextWrapper) {
            if (context is Activity) return context
            context = context.baseContext
        }
        return context as? Activity
    }

    /**
     * 覆盖层挂载点：有 anchor 时仍挂在 anchor 所在窗口的根（Activity 的 DecorView /
     * Dialog 的根），保持弹窗原有层级。
     *
     * `showAtLocation(parent=null)` 时 anchor 为空，`content.rootView` 是 PopupDecorView ——
     * 不能拿它当根：它的 location 就是菜单自己的 location，算出来锚点是 (0,0)，
     * 菜单会跑到左上角。这时从 content 的 context 找 Activity 的 DecorView。
     */
    private fun hostRoot(anchor: View?, content: View): View? {
        anchor?.let { runCatching { it.rootView }.getOrNull() }?.let { return it }
        return findActivity(content)?.window?.decorView ?: content.rootView
    }

    private fun openGlassMenu(
        popup: PopupWindow,
        ctx: Context,
        content: View,
        root: View,
        bounds: Rect,
        entries: List<GlassMenuOverlay.Entry>,
        hostDecor: View?,
        snapshot: Backdrop?,
        rows: Int,
    ) {
        // 每次菜单都用新的覆盖层窗口：WindowManager 没有 bringToFront，复用旧窗口时
        // 后出现的宿主弹窗会压在上面，第二、三次就没有 hover / 点击了。
        var previous: GlassMenuOverlay? = null
        val overlay = synchronized(glassOverlays) {
            previous = glassOverlays[root]
            GlassMenuOverlay(root).also { glassOverlays[root] = it }
        }
        // 让位给新覆盖层：旧覆盖层自己跑完淡出后销毁（事件驱动的 260ms 收尾），
        // 不用 600ms 的 postDelayed 猜时间。
        previous?.dismiss(notify = false)
        val opened = overlay.open(
            bounds = bounds,
            list = entries,
            onDismiss = {
                // 立刻收宿主弹窗：延迟收会被宿主的选中态当成「菜单被系统关掉」，
                // 过几百毫秒又把菜单弹回来（就是「消失→出现」的来源）。
                L.i("event=appmenu_host_dismiss showing=${popup.isShowing}")
                runCatching { if (popup.isShowing) popup.dismiss() }
            },
            liveBackdropHost = null,
            staticBackdrop = snapshot,
        )
        if (!opened) {
            hostDecor?.alpha = 1f
            setHostInputEnabled(content, true)
            return
        }
        synchronized(presentedPopups) { presentedPopups[popup] = true }
        synchronized(popupOverlays) { popupOverlays[popup] = overlay }
        // 兜底：弹窗窗口被直接摘除（没有走 dismiss()）时也能事件驱动地收起覆盖层。
        hostDecor?.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                val current = synchronized(popupOverlays) {
                    if (popupOverlays[popup] === overlay) popupOverlays.remove(popup) else null
                }
                if (current != null) {
                    L.i("event=appmenu_host_detached")
                    current.dismiss(notify = false)
                }
            }
        })
        diag(content, "glass rows=$rows bounds=$bounds snapshot=${snapshot != null}")
    }

    /** 把宿主弹窗的窗口输入/焦点打开或关掉（PopupWindow 的 setFocusable 在 show 后不生效）。 */
    private fun setHostInputEnabled(content: View, enabled: Boolean) {
        runCatching {
            if (!enabled) content.clearFocus()
            val decor = content.rootView
            val lp = decor.layoutParams as? android.view.WindowManager.LayoutParams ?: return
            val mask = android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            if (enabled) {
                val original = synchronized(originalFlags) { originalFlags.remove(decor) }
                lp.flags = if (original != null) {
                    original
                } else {
                    lp.flags and mask.inv()
                }
            } else {
                synchronized(originalFlags) {
                    if (!originalFlags.containsKey(decor)) originalFlags[decor] = lp.flags
                }
                // ★ 必须同时清掉 FLAG_WATCH_OUTSIDE_TOUCH：长按弹出的菜单在手指抬起时，
                //   系统会把窗口外的触摸作为 ACTION_OUTSIDE 发给带这个 flag 的窗口
                //   （即使它已经 FLAG_NOT_TOUCHABLE）。PopupDecorView.onTouchEvent 收到
                //   ACTION_OUTSIDE 就 dismiss() —— 表现就是长按菜单刚出来、一松手就消失。
                lp.flags = (lp.flags or mask) and
                    android.view.WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH.inv()
            }
            val wm = content.context.getSystemService(Context.WINDOW_SERVICE)
                as? android.view.WindowManager
            wm?.updateViewLayout(decor, lp)
        }
    }

    /** 执行宿主菜单项：优先走 ListView 的 item click（框架/Chromium 都靠它），再退回 View 点击。 */
    private fun clickHostRow(list: ListView, row: View): Boolean {
        val position = runCatching { list.getPositionForView(row) }.getOrDefault(-1)
        if (position >= 0) {
            val handled = runCatching {
                list.performItemClick(
                    row,
                    position,
                    list.adapter?.getItemId(position) ?: position.toLong(),
                )
            }.getOrDefault(false)
            if (handled) return true
        }
        return runCatching { row.performClick() }.getOrDefault(false)
    }

    /** 菜单项文字：取行里第一个有内容的 TextView。 */
    private fun rowLabel(row: View): String {
        var label = ""
        forEachView(row) { view ->
            if (label.isBlank() && view is TextView) {
                label = view.text?.toString()?.trim().orEmpty()
            }
        }
        return label
    }

    /**
     * 菜单项左侧的图标。
     *
     * 框架菜单（`ListMenuItemView`）的图标在 `android.R.id.icon`；
     * Chromium 的 `KeyboardAccessibleListView` 是自绘行，没有固定 id，取第一个带图的 ImageView。
     *
     * 返回**复制**出来的 Drawable：宿主行可能被复用/回收，直接持有原实例会在菜单还没收起时变样。
     */
    private fun rowIcon(row: View): Drawable? = runCatching {
        val direct = row.findViewById<View>(android.R.id.icon) as? ImageView
        val image = direct?.takeIf { it.drawable != null } ?: firstIconView(row)
        image?.drawable?.constantState?.newDrawable()?.mutate()
    }.getOrNull()

    private fun firstIconView(root: View): ImageView? {
        if (root is ImageView && root.drawable != null) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                firstIconView(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    /** 文字按钮菜单的图标：TextView 自带的 compound drawable（自动填充/选择栏常用）。 */
    private fun textIcon(text: TextView): Drawable? = runCatching {
        val icon = text.compoundDrawablesRelative.firstOrNull { it != null }
            ?: text.compoundDrawables.firstOrNull { it != null }
        icon?.constantState?.newDrawable()?.mutate()
    }.getOrNull()

    /** ListView 里真正的菜单项（跳过分隔线之类的装饰行）。 */
    private fun menuRows(list: ListView): List<View> {
        val items = ArrayList<View>()
        for (i in 0 until list.childCount) {
            val child = runCatching { list.getChildAt(i) }.getOrNull() ?: continue
            if (isMenuItem(child)) items.add(child)
        }
        return items
    }

    /** 这一行是不是菜单项（而不是分隔线之类的装饰行）。 */
    private fun isMenuItem(v: View): Boolean {
        if (v.background is RippleDrawable) return true
        var hasText = false
        forEachView(v) { inner -> if (inner is TextView) hasText = true }
        return hasText
    }

    // ------------------------------------------------------------------ 树遍历

    private fun findMenuList(root: View): ListView? {
        // Chromium 的菜单里有两个 ListView：`menu_header`（空）和 `menu_list`（真正的项）。
        // BFS 先撞到 header，之前的逻辑会把它当成菜单 → childCount=0 → 菜单一直保持原生。
        // 这里按「id 是 menu_list / 有子项 / adapter 行数」打分，选真正的那个。
        var best: ListView? = null
        var bestScore = Int.MIN_VALUE
        var byRows: ListView? = null
        forEachView(root) { v ->
            if (v is ListView) {
                if (byRows == null && rowCount(v) >= 1) byRows = v
                val cls = v.javaClass.name
                if (cls.contains("MenuDropDownListView") ||
                    cls.contains("KeyboardAccessibleListView")
                ) {
                    val idName = runCatching {
                        v.resources.getResourceName(v.id)
                    }.getOrNull().orEmpty()
                    var score = rowCount(v)
                    if (v.childCount > 0) score += 50
                    if (idName.contains("menu_list")) score += 100
                    if (idName.contains("menu_header")) score -= 100
                    if (score > bestScore) {
                        bestScore = score
                        best = v
                    }
                }
            }
        }
        return best ?: byRows
    }

    private fun rowCount(list: ListView): Int =
        runCatching { list.adapter?.count ?: 0 }.getOrDefault(0)

    /** 广度优先遍历整棵树（深度优先在很深的菜单里容易先撞到叶子）。 */
    private inline fun forEachView(root: View, action: (View) -> Unit) {
        val queue = ArrayDeque<View>()
        queue.addLast(root)
        var guard = 0
        while (queue.isNotEmpty() && guard++ < 400) {
            val v = queue.removeFirst()
            runCatching { action(v) }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    runCatching { queue.addLast(v.getChildAt(i)) }
                }
            }
        }
    }

    /** 弹窗视图树的根（PopupWindow 的 decor）。 */
    private fun rootOf(content: View): View {
        var v: View = content
        var parent = content.parent
        var guard = 0
        while (parent is View && guard++ < 32) {
            v = parent
            parent = parent.parent
        }
        return v
    }

    // ------------------------------------------------------------------ 诊断

    /**
     * 现场写到**目标应用自己的 cache 目录**。
     *
     * 为什么不用 logcat / RemotePreferences：本机 logcat 已停（只有几个月前的旧记录），
     * 而 hook 进程侧往框架 RemotePreferences 写实测不落盘。cache 目录是应用自己的，
     * 一定能写成功，读的时候用 root 即可。
     */
    private fun diag(content: View, note: String) {
        val n = diagCount.incrementAndGet()
        if (n > MAX_DIAG) return
        runCatching {
            L.i("event=appmenu_diag #$n $note pkg=${content.context.packageName}")
        }
        runCatching {
            val ctx = content.context
            val f = File(ctx.cacheDir, LOG_NAME)
            val sb = StringBuilder()
            sb.append("===== hit #").append(n).append(" note=").append(note).append('\n')
            sb.append("pkg=").append(ctx.packageName)
                .append(" enabled=").append(HookPrefs.appMenuEnabled()).append('\n')
            // 窗口 lp 的实际宽高 + ListView 的 dividerHeight：定位「多余的 22px / 左右留白」用
            runCatching {
                val decor = rootOf(content)
                val lp = decor.layoutParams
                val l = findMenuList(content)
                sb.append("window=").append(lp?.width).append('x').append(lp?.height)
                    .append(" decor=").append(decor.width).append('x').append(decor.height)
                    .append(" dividerH=").append(l?.dividerHeight)
                    // selector 的**实际类名**：如果 hover 时它被宿主换成了自己的 drawable，
                    // 那就说明「切换项没有过渡」不是我的动画没跑，而是我的 drawable 被换掉了。
                    .append(" selector=").append(
                        runCatching { l?.selector?.javaClass?.simpleName }.getOrNull() ?: "none",
                    )
                    .append(" rows=").append(l?.childCount)
                    .append('\n')
            }
            sb.append(dumpTree(content)).append('\n')
            f.appendText(sb.toString())
        }
    }

    /** 把整棵树摊平成文本：类名 / id / 底色 / 不透明度 / 内边距 / 尺寸。 */
    private fun dumpTree(content: View): String {
        val sb = StringBuilder("tree(root=").append(rootOf(content).javaClass.name).append("):\n")
        val root = rootOf(content)
        forEachView(root) { v ->
            val bg = v.background
            val res = runCatching { v.resources.getResourceName(v.id) }.getOrNull() ?: "-"
            sb.append("  ").append(short(v.javaClass.name))
                .append(" id=").append(res)
                .append(" bg=").append(bg?.let { short(it.javaClass.name) } ?: "none")
                .append("/op=").append(bg?.let { runCatching { it.opacity }.getOrDefault(-1) } ?: -1)
                .append(" fg=").append(
                    runCatching { v.foreground?.let { short(it.javaClass.name) } }.getOrNull()
                        ?: "none",
                )
                .append(" pad=").append(v.paddingLeft).append(',').append(v.paddingTop)
                .append(',').append(v.paddingRight).append(',').append(v.paddingBottom)
                // 外边距也要记：用户把 padH 设 0 后仍有左右空白，说明来源不在 padding 而在 margin
                .append(" mg=").append(
                    (v.layoutParams as? android.view.ViewGroup.MarginLayoutParams)
                        ?.let { "${it.leftMargin},${it.topMargin},${it.rightMargin},${it.bottomMargin}" }
                        ?: "-",
                )
                .append(" wh=").append(v.width).append('x').append(v.height)
                // 状态位：判断框架的高亮到底靠哪个状态（hover / selected / pressed）
                .append(" st=").append(if (v.isHovered) "H" else "-")
                .append(if (v.isSelected) "S" else "-")
                .append(if (v.isPressed) "P" else "-")
                .append(if (v.isFocused) "F" else "-")
                .append('\n')
        }
        return sb.toString()
    }

    private fun short(name: String): String = name.substringAfterLast('.')
}
