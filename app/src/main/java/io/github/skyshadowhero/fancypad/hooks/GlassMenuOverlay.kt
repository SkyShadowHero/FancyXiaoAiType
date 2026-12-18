package io.github.skyshadowhero.fancypad.hooks

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.skyshadowhero.fancypad.L
import io.github.skyshadowhero.fancypad.hooks.Diag
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassDropdownPopup
import top.yukonga.miuix.kmp.glass.GlassPopupDefaults
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.glass.GlassPopupSizing
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.LocalDisplayCutoutFixEnabled
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.utils.MiuixIndication

/**
 * 右键菜单的宿主：**直接跑 Miuix 自己的下拉菜单组件**，不是照着画。
 *
 * ## 为什么改成 Compose
 *
 * 之前是「用 `WindowManager` 开一个 View 窗口，自己画圆角、阴影、描边、自己做动画」。
 * 那条路永远差一口气 —— 阴影是 `setShadowLayer` 的假阴影、描边是均匀细线、
 * 圆角形变是手搓的插值曲线。用户要的是「和 Miuix 一模一样」，而 Miuix 的柔光玻璃
 * 是 `RuntimeShader` + `EdgeStroke`(bloom) + spring 形变，照着画必然近似。
 *
 * 所以这里换成 `ComposeView` + `GlassDropdownPopup`：
 *
 * | 观感 | 来源 |
 * |---|---|
 * | 尺寸 200/288dp、内容上下 8dp | `GlassPopupDefaults` |
 * | 行高 44dp、内边距 20/10dp、body1 Medium | `GlassPopupItem` |
 * | 4dp → 24dp 圆角形变 | `GlassDropdownDefaults.StartCornerRadius/CornerRadius` |
 * | size / position 两段 arc spring（0.8） | `GlassMotion.arcBounds/arcPosition` |
 * | **整面板**淡化：淡入 50ms、淡出 200ms linear | `GlassMotion.arcFade` + `panelLayer` |
 * | **整面板**入场模糊 30dp → 0 | `GlassMotion.arcBlur` + `ARC_EXIT_BLUR_DP` |
 * | bloom 描边 + Regular 阴影 | `GlassPopupDefaults.stroke()/visuals()` |
 * | 描边/阴影跟随形变轮廓 | `GlassPopupSurface` |
 *
 * ## 不加模糊
 *
 * `backdrop = null` 时源码的行为是「不透明底色 + 保留 bloom 描边与阴影」，
 * 正是要的效果；背景模糊要 `Backdrop` 采样宿主窗口，跨进程拿不到，也不该为它整屏糊。
 *
 * ## 窗口
 *
 * 为什么是 dropdown 而不是 `GlassPopup`：两者形状/描边/阴影/行样式完全一样，差别在入场。
 * `GlassPopup` 的 `panelLayer` 是空的，淡入与模糊只作用在**文字行**上，白色底板是瞬间出现的；
 * dropdown 的 `panelLayer` 把 alpha 与 `BlurEffect` 套在**整个面板**上 —— 展开瞬间整块玻璃
 * 又淡又糊，50ms 内亮起来、200ms 内从 30dp 模糊散到清晰。这就是要的观感。
 *
 * 左上角锚点：`placeGlassPopup` 在 Rtl 下取 `anchor.left`（Ltr 是 `anchor.right`），
 * 所以外层用 Rtl 定几何、内层把菜单项还原成 Ltr（否则文字会右对齐、勾选/箭头换边）。
 *
 * 面板自己按窗口坐标排版（`anchorBounds` + `LocalWindowInfo.containerSize`），
 * 所以宿主窗口铺满全屏、位置 (0,0)，屏幕坐标 == 窗口坐标。
 * 空闲时加 `FLAG_NOT_TOUCHABLE` 让触摸穿到宿主，展开时再放开 —— 否则这层全屏窗口
 * 会把文件管理器的点击全吃掉。
 */
internal class GlassMenuOverlay(private val hostView: View) {

    /**
     * 一个菜单项：文字 + 是否可用（灰掉）+ 可选图标 + 点击后做什么。
     *
     * 图标有两种来源：
     * - [icon]：Miuix 符号转成的 `ImageVector`（文件管理器用，按 key 固定映射）；
     * - [iconDrawable]：宿主菜单行自己带的 Drawable（应用右键菜单用，原样镜像，不做换图）。
     */
    internal class Entry(
        val label: String,
        val enabled: Boolean = true,
        val icon: ImageVector? = null,
        val iconDrawable: Drawable? = null,
        val onClick: () -> Unit,
    )

    /** 宿主进程里加载模块自己的类（Compose / Miuix 都在模块 APK 里）。 */
    private val appContext: Context = object : ContextWrapper(hostView.context) {
        override fun getClassLoader(): ClassLoader =
            GlassMenuOverlay::class.java.classLoader ?: super.getClassLoader()
    }

    // Compose 状态：改这些就会重组，动画与排版都由组件自己跑
    internal var showing by mutableStateOf(false)
        private set
    internal var anchorRect by mutableStateOf(Rect.Zero)
        private set
    internal var entries by mutableStateOf<List<Entry>>(emptyList())
        private set
    /** 玻璃菜单采样的背景（宿主 Activity 的视图树）。 */
    internal var backdrop by mutableStateOf<Backdrop?>(null)
        private set

    /**
     * 动画起手方向：菜单在屏幕右半边时用 Ltr（从右缘起手），
     * 左半边用 Rtl（从左缘起手）。Miuix 的 `arcFrame` 就是按布局方向决定水平起手边的。
     */
    internal var layoutDirection by mutableStateOf(LayoutDirection.Rtl)
        private set

    private var composeView: ComposeView? = null
    private var windowManager: WindowManager? = null
    private var params: WindowManager.LayoutParams? = null
    private var owner: MenuLifecycleOwner? = null
    private var destroyed = false
    private val main = Handler(Looper.getMainLooper())
    /** 当前窗口是否处于「可触摸」。用于 dismiss 的早退判断（见 [dismiss]）。 */
    private var touchable = false

    /** 淡出结束后收窗口的任务；open() 会撤掉它。 */
    private var teardown: Runnable? = null
    /**
     * 首次 [open] 的 apply 是 post 出去的；这期间如果已经 [dismiss]，就不能再把
     * showing 置回 true，否则会留下一个「看不见但吃掉触摸」的全屏窗口。
     */
    private var openPending = false

    /** 菜单被「点空白 / 返回」收起时通知调用方（AppMenu 用它把宿主的弹窗一起收掉）。 */
    private var dismissListener: (() -> Unit)? = null
    private var dismissNotified = false

    private val detachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) = destroy()
    }

    /** 这个覆盖层挂在哪棵窗口上（用来判断 Activity 重建后要不要换一个）。 */
    val host: View get() = hostView

    /** 宿主窗口还在不在。深浅模式切换会让 Activity 重建，旧实例随之失效。 */
    val alive: Boolean get() = !destroyed

    /** 首次 open 的 showing=true 还没落到 Compose 上（见 [open] 的 post）。 */
    val opening: Boolean get() = openPending && !destroyed

    /** 光标处（屏幕坐标）弹出菜单。 */
    fun open(x: Float, y: Float, list: List<Entry>): Boolean =
        open(Rect(x, y, x, y), list, null, hostView, null)

    /**
     * 按一个矩形锚点弹出菜单（AppMenu 用它把柔光玻璃盖在宿主弹窗原来的位置）。
     *
     * @param bounds 锚点矩形，窗口坐标（不是屏幕坐标时由调用方自己换算）。
     * @param onDismiss 用户点空白收起菜单时回调一次；点菜单项不回调（由调用方自己收宿主弹窗）。
     * @return 是否真的把覆盖层挂上去了。
     */
    fun open(
        bounds: Rect,
        list: List<Entry>,
        onDismiss: (() -> Unit)? = null,
        liveBackdropHost: View? = null,
        staticBackdrop: Backdrop? = null,
    ): Boolean {
        if (destroyed || list.isEmpty()) return false
        dismissListener = onDismiss
        dismissNotified = false
        // 静态快照优先：WebView 不能每帧重画宿主，否则整页会闪。
        // 没有快照时才用 live 视图树（文件管理器那条路）。
        backdrop = staticBackdrop ?: liveBackdropHost?.let { DecorBackdrop(it.rootView) }
        val attachedNow = composeView == null
        if (!ensureAttached()) return false
        setTouchable(true)
        openPending = true
        teardown?.let { main.removeCallbacks(it) }
        teardown = null
        L.i("event=glassmenu_open attached=$attachedNow bounds=$bounds rows=${list.size}")
        val apply = apply@{
            if (!openPending) return@apply
            openPending = false
            entries = list
            anchorRect = bounds
            // 面板落在屏幕右半边 → 从右缘起手；左半边 → 从左缘起手。
            layoutDirection = if (bounds.center.x > hostView.width / 2f) {
                LayoutDirection.Ltr
            } else {
                LayoutDirection.Rtl
            }
            showing = true
        }
        if (attachedNow) {
            // 等这一帧排版完（窗口尺寸/inset 就位）再改状态，否则首帧容器尺寸是 0
            composeView?.post { apply() }
        } else {
            apply()
        }
        return true
    }

    /** 收起：让组件自己跑完 200ms 淡出 + spring 回缩。 */
    fun dismiss() = dismiss(notify = true)

    /** @param notify 是否回调 [open] 传入的 onDismiss（点菜单项时传 false）。 */
    fun dismiss(notify: Boolean) {
        // ★ 不能只看 showing：首次 open() 的 apply 是 post 出去的，如果在这之前就收到
        //   dismiss，showing 还是 false；早退会让覆盖层永远停在「全屏可触摸」，
        //   之后点任何输入框都弹不出键盘（用户实测：右键菜单弹一次后键盘就按不动）。
        if (!showing && !touchable && !openPending) return
        openPending = false
        showing = false
        L.i("event=glassmenu_dismiss notify=$notify touchable=$touchable")
        if (notify && !dismissNotified) {
            dismissNotified = true
            runCatching { dismissListener?.invoke() }
        }
        // ★ 触摸要**立刻**让回去，不能等淡出结束：这层是全屏窗口，多留 260ms 就会
        //   把用户紧接着点输入框的那一下吃掉。
        setTouchable(false)
        // 淡出（200ms）跑完就把整层窗口收掉：不留着，免得任何残留窗口挡住输入法/应用。
        teardown?.let { main.removeCallbacks(it) }
        val task = Runnable {
            if (!showing) destroy()
        }
        teardown = task
        main.postDelayed(task, 260L)
    }

    /** 点了某一项：先收菜单，再执行动作（宿主操作栏的动画不会被菜单挡着）。 */
    internal fun activate(entry: Entry) {
        L.i("event=glassmenu_activate label=${entry.label}")
        dismiss(notify = false)
        runCatching { entry.onClick() }
    }

    /** 宿主窗口没了就跟着撤，避免 WindowLeaked。 */
    fun destroy() {
        if (destroyed) return
        destroyed = true
        openPending = false
        teardown?.let { main.removeCallbacks(it) }
        teardown = null
        // ★ 销毁时宿主弹窗可能还开着（且被我们设成 alpha=0）。不回调的话，那层透明
        //   但可聚焦的 PopupWindow 会一直留在窗口栈里，把应用后面的输入/触摸全挡住。
        if (!dismissNotified) {
            dismissNotified = true
            runCatching { dismissListener?.invoke() }
        }
        val view = composeView ?: return
        composeView = null
        showing = false
        touchable = false
        runCatching { windowManager?.removeViewImmediate(view) }
        windowManager = null
        params = null
        runCatching { hostView.removeOnAttachStateChangeListener(detachListener) }
        owner?.destroy()
        owner = null
        L.i("event=glassmenu_destroy")
    }

    private fun ensureAttached(): Boolean {
        if (composeView != null) return true
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return false
        val lifecycleOwner = MenuLifecycleOwner()
        val view = ComposeView(appContext)
        view.setViewTreeLifecycleOwner(lifecycleOwner)
        view.setViewTreeSavedStateRegistryOwner(lifecycleOwner)
        view.setViewTreeViewModelStoreOwner(lifecycleOwner)
        lifecycleOwner.resume()

        val layout = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            // 必须用 PANEL，不能用 SUB_PANEL：输入法（小米输入法）的输入窗口也是
            // SUB_PANEL 层级，我们的全屏窗口后加就会压在键盘上面 —— 表现就是
            // “右键菜单弹过一次后键盘点不动”。PANEL 在输入法之下；宿主右键弹窗也是
            // PANEL，但我们的窗口是后加的，仍然在它上面。
            WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        layout.token = hostView.applicationWindowToken ?: hostView.windowToken
        layout.gravity = Gravity.TOP or Gravity.START
        layout.x = 0
        layout.y = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // 铺满整块屏（含状态栏/挖孔），安全区由 GlassPopupSurface 自己按 inset 让开
            layout.fitInsetsTypes = 0
            layout.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }

        view.setContent { MenuContent(this) }
        val added = runCatching { wm.addView(view, layout) }
        if (added.isFailure) {
            L.e("filemgr_menu compose window failed", added.exceptionOrNull())
            lifecycleOwner.destroy()
            return false
        }
        composeView = view
        windowManager = wm
        params = layout
        owner = lifecycleOwner
        hostView.addOnAttachStateChangeListener(detachListener)
        L.i("filemgr_menu compose attached (miuix GlassPopup)")
        return true
    }

    private fun setTouchable(touchable: Boolean) {
        val view = composeView ?: return
        val layout = params ?: return
        if (this.touchable == touchable) return
        this.touchable = touchable
        L.i("event=glassmenu_touchable value=$touchable")
        layout.flags = if (touchable) {
            layout.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            layout.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        runCatching { windowManager?.updateViewLayout(view, layout) }
            .onFailure { L.w("event=glassmenu_touch_update_failed msg=${it.message}") }
    }

    /**
     * ComposeView 挂在一个**不是 Activity** 的窗口上时，必须自带三件套；
     * 少一个就是 `IllegalStateException: ComposeView requires a ViewTreeLifecycleOwner`。
     */
    private class MenuLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
        private val registry = LifecycleRegistry(this)
        private val savedState = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry
        override val viewModelStore: ViewModelStore = ViewModelStore()

        fun resume() {
            savedState.performRestore(null)
            registry.currentState = Lifecycle.State.RESUMED
        }

        fun destroy() {
            runCatching { registry.currentState = Lifecycle.State.DESTROYED }
            runCatching { viewModelStore.clear() }
        }
    }
}

/**
 * 菜单本体。四行就是全部：主题 + 铺满的 Box + Miuix 下拉菜单 + 若干菜单项。
 *
 * 没有任何自绘：圆角、描边、阴影、行高、透明度与模糊的入场动画都是组件内部的事 ——
 * `alpha` 走 `GlassMotion.arcFade`（50ms 淡入 / 200ms 淡出），模糊走 `arcBlur`
 * （200ms 内 30dp → 0），几何走 `arcBounds` / `arcPosition` 两条 spring。
 */
@Composable
private fun MenuContent(overlay: GlassMenuOverlay) {
    MiuixTheme(controller = remember { ThemeController(ColorSchemeMode.System) }) {
        val windowInfo = LocalWindowInfo.current
        val density = LocalDensity.current
        LaunchedEffect(overlay.showing) {
            if (overlay.showing) {
                Diag.write(
                    "filemgr_menu",
                    "compose show anchor=${overlay.anchorRect} container=${windowInfo.containerSize} " +
                        "density=${density.density}",
                )
            }
        }
        // 默认 MaxHeight = 416dp 会把长菜单压出滚动条；这里放开到整屏高度，
        // 由 GlassPopupSurface 自己按安全区夹取，菜单项多时不再被截短。
        val sizing = remember(windowInfo.containerSize, density) {
            GlassPopupSizing(
                maxHeight = (windowInfo.containerSize.height / density.density).dp,
            )
        }
        var loggedSize by remember { mutableStateOf(IntSize.Zero) }
        CompositionLocalProvider(LocalDisplayCutoutFixEnabled provides false) {
            // 外层方向决定水平起手边：左半边 Rtl（左缘），右半边 Ltr（右缘）。
            CompositionLocalProvider(LocalLayoutDirection provides overlay.layoutDirection) {
                Box(
                    Modifier.fillMaxSize().onGloballyPositioned {
                        if (it.size != loggedSize) {
                            loggedSize = it.size
                            Diag.write("filemgr_menu", "compose root size=${it.size} pos=${it.positionInWindow()}")
                        }
                    },
                ) {
                    GlassDropdownPopup(
                        show = overlay.showing,
                        onDismissRequest = { overlay.dismiss() },
                        anchorBounds = overlay.anchorRect,
                        sizing = sizing,
                        backdrop = overlay.backdrop,
                    ) {
                        // 菜单项还原成 Ltr：文字左对齐、图标/勾选在文字右侧，与宿主菜单一致。
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            overlay.entries.forEach { entry ->
                                key(entry) {
                                    if (entry.icon != null || entry.iconDrawable != null) {
                                        GlassMenuIconItem(entry) { overlay.activate(entry) }
                                    } else {
                                        GlassPopupItem(
                                            text = entry.label,
                                            enabled = entry.enabled,
                                            onClick = { overlay.activate(entry) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 带图标的菜单项：排版与 [GlassPopupItem] 逐项对齐（同样的行高、内边距、按压底色、
 * 文字样式与尾部占位），只是把图标换成任意 `Painter` —— 这样宿主菜单行自带的
 * Drawable 也能原样显示，而不被迫换成 Miuix 符号。
 *
 * Miuix 的 `GlassPopupItem` 只接受 `ImageVector`，没法直接塞 `Drawable`，所以这里复刻一份；
 * 所有尺寸都取自 [GlassPopupDefaults]，不写死数值。
 */
@Composable
private fun GlassMenuIconItem(entry: GlassMenuOverlay.Entry, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressedColor = GlassPopupDefaults.itemPressedColor()
    val itemIndication = remember(pressedColor) {
        MiuixIndication(
            color = pressedColor.copy(alpha = 1f),
            pressAlpha = pressedColor.alpha,
        )
    }
    val contentColor = MiuixTheme.colorScheme.onSurfaceContainer
    val color = if (entry.enabled) contentColor else contentColor.copy(alpha = 0.4f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = GlassPopupDefaults.ItemMinHeight)
            .padding(horizontal = GlassPopupDefaults.ItemPressInset)
            .squircleClip(GlassPopupDefaults.ItemPressRadius)
            .selectable(
                selected = false,
                enabled = entry.enabled,
                interactionSource = interactionSource,
                indication = itemIndication,
            ) { onClick() }
            .padding(
                horizontal = GlassPopupDefaults.ItemPaddingHorizontal -
                    GlassPopupDefaults.ItemPressInset,
                vertical = GlassPopupDefaults.ItemPaddingVertical,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val iconModifier = Modifier
            .padding(end = GlassPopupDefaults.ItemIconGap)
            .size(GlassPopupDefaults.ItemIconSize)
        val drawable = entry.iconDrawable
        val vector = entry.icon
        when {
            drawable != null -> MiuixIcon(
                painter = remember(drawable) { DrawablePainter(drawable) },
                contentDescription = null,
                modifier = iconModifier.graphicsLayer {
                    alpha = if (entry.enabled) 1f else 0.4f
                },
                // 宿主图标可能自带颜色/是多色的，不做 tint，只按可用状态调透明度。
                tint = Color.Unspecified,
            )

            vector != null -> MiuixIcon(
                imageVector = vector,
                contentDescription = null,
                modifier = iconModifier,
                tint = color,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            MiuixText(
                text = entry.label,
                fontSize = MiuixTheme.textStyles.body1.fontSize,
                fontWeight = FontWeight.Medium,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // 与 GlassPopupItem 一致：勾选图标始终占位，未选中时透明。
        MiuixIcon(
            painter = rememberSymbolPainter(MiuixIcons.Symbol.Ok, weight = SymbolWeights.Max),
            contentDescription = null,
            modifier = Modifier
                .padding(start = GlassPopupDefaults.ItemIconGap)
                .size(GlassPopupDefaults.ItemTickSize),
            tint = Color.Transparent,
        )
    }
}

/** 把 `Drawable` 画进 Compose 的 [Painter]；不做 tint，颜色由 Drawable 自己决定。 */
private class DrawablePainter(private val drawable: Drawable) : Painter() {

    override val intrinsicSize: Size
        get() = if (drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0) {
            Size(drawable.intrinsicWidth.toFloat(), drawable.intrinsicHeight.toFloat())
        } else {
            Size.Unspecified
        }

    override fun DrawScope.onDraw() {
        val old = drawable.copyBounds()
        drawable.setBounds(0, 0, size.width.toInt(), size.height.toInt())
        drawable.draw(drawContext.canvas.nativeCanvas)
        drawable.bounds = old
    }
}

/**
 * 柔光玻璃的真实背景采样。
 *
 * Miuix 的玻璃材质默认在**同一个 Compose 树**里录背景（`layerBackdrop`）；我们在独立窗口里
 * 没法录宿主，于是直接把宿主 Activity 的 DecorView 画进 backdrop 层 —— 材质自己的 60dp 模糊、
 * 折射、内缘高光与泛光描边就都能按 1:1 的参数算，不用不透明底色糊弄。
 *
 * 每次重绘都 draw 一遍宿主视图树；菜单只活几百毫秒，开销可接受。
 */
private class DecorBackdrop(private val decor: View) : Backdrop {

    override val isCoordinatesDependent: Boolean get() = false

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
        downscaleFactor: Float,
    ) {
        runCatching {
            // 录制层是「面板 + padding」在窗口里的位置，并且按 1/downscaleFactor 缩小。
            // 先把画布平移到面板左上角、再整体缩小，宿主视图树才会和玻璃后面的真实位置对齐；
            // 少了这一步就会把屏幕左上角放大 N 倍画进面板里 —— 看起来就是马赛克。
            val inverse = 1f / downscaleFactor
            val panel = coordinates?.positionInWindow() ?: Offset.Zero
            drawIntoCanvas { canvas ->
                val native = canvas.nativeCanvas
                val checkpoint = native.save()
                try {
                    native.translate(-panel.x * inverse, -panel.y * inverse)
                    native.scale(inverse, inverse)
                    decor.draw(native)
                } finally {
                    native.restoreToCount(checkpoint)
                }
            }
        }
    }
}

/** 用宿主窗口的一次性截图构造玻璃背景（AppMenu 用；避免 WebView 每帧重画导致整页闪）。 */
internal fun windowSnapshotBackdrop(bitmap: Bitmap, width: Int, height: Int): Backdrop =
    StaticBackdrop(bitmap.asImageBitmap(), IntSize(width, height))

/** 宿主窗口的静态快照（PixelCopy 一次），作为玻璃面板的背景采样。 */
private class StaticBackdrop(
    private val image: ImageBitmap,
    private val windowSize: IntSize,
) : Backdrop {

    override val isCoordinatesDependent: Boolean get() = false

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
        downscaleFactor: Float,
    ) {
        runCatching {
            val inverse = 1f / downscaleFactor
            val panel = coordinates?.positionInWindow() ?: Offset.Zero
            drawIntoCanvas { canvas ->
                val native = canvas.nativeCanvas
                val checkpoint = native.save()
                try {
                    native.translate(-panel.x * inverse, -panel.y * inverse)
                    native.scale(inverse, inverse)
                    native.drawBitmap(
                        image.asAndroidBitmap(),
                        0f,
                        0f,
                        null,
                    )
                } finally {
                    native.restoreToCount(checkpoint)
                }
            }
        }
    }
}
