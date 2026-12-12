package io.github.skyshadowhero.fancypad.hooks

import android.content.Context
import android.content.ContextWrapper
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.LocalLayoutDirection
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
import top.yukonga.miuix.kmp.glass.GlassDropdownPopup
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.LocalDisplayCutoutFixEnabled
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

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

    /** 一个菜单项：文字 + 是否可用（灰掉）+ 点击后做什么。 */
    internal class Entry(
        val label: String,
        val enabled: Boolean = true,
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

    private var composeView: ComposeView? = null
    private var windowManager: WindowManager? = null
    private var params: WindowManager.LayoutParams? = null
    private var owner: MenuLifecycleOwner? = null
    private val main = Handler(Looper.getMainLooper())
    private var releaseTouch: Runnable? = null
    private var destroyed = false

    private val detachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) = destroy()
    }

    /** 这个覆盖层挂在哪棵窗口上（用来判断 Activity 重建后要不要换一个）。 */
    val host: View get() = hostView

    /** 宿主窗口还在不在。深浅模式切换会让 Activity 重建，旧实例随之失效。 */
    val alive: Boolean get() = !destroyed

    /** 光标处（屏幕坐标）弹出菜单。 */
    fun open(x: Float, y: Float, list: List<Entry>) {
        if (destroyed || list.isEmpty()) return
        val attachedNow = composeView == null
        if (!ensureAttached()) return
        releaseTouch?.let { main.removeCallbacks(it) }
        releaseTouch = null
        setTouchable(true)
        val apply = {
            entries = list
            anchorRect = Rect(x, y, x, y)
            showing = true
        }
        if (attachedNow) {
            // 等这一帧排版完（窗口尺寸/inset 就位）再改状态，否则首帧容器尺寸是 0
            composeView?.post { apply() }
        } else {
            apply()
        }
    }

    /** 收起：让组件自己跑完 200ms 淡出 + spring 回缩，之后再把触摸让回去。 */
    fun dismiss() {
        if (!showing) return
        showing = false
        releaseTouch?.let { main.removeCallbacks(it) }
        val runnable = Runnable { setTouchable(false) }
        releaseTouch = runnable
        main.postDelayed(runnable, RELEASE_TOUCH_MS)
    }

    /** 点了某一项：先收菜单，再执行动作（宿主操作栏的动画不会被菜单挡着）。 */
    internal fun activate(entry: Entry) {
        dismiss()
        runCatching { entry.onClick() }
    }

    /** 宿主窗口没了就跟着撤，避免 WindowLeaked。 */
    fun destroy() {
        if (destroyed) return
        destroyed = true
        releaseTouch?.let { main.removeCallbacks(it) }
        releaseTouch = null
        val view = composeView ?: return
        composeView = null
        showing = false
        runCatching { windowManager?.removeViewImmediate(view) }
        windowManager = null
        params = null
        runCatching { hostView.removeOnAttachStateChangeListener(detachListener) }
        owner?.destroy()
        owner = null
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
        layout.flags = if (touchable) {
            layout.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            layout.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        runCatching { windowManager?.updateViewLayout(view, layout) }
    }

    private companion object {
        /** 淡出 200ms（`GlassMotion.arcFade(false)`）；过了这级台阶面板已经透明，可以让出触摸。 */
        const val RELEASE_TOUCH_MS = 260L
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
        var loggedSize by remember { mutableStateOf(IntSize.Zero) }
        CompositionLocalProvider(LocalDisplayCutoutFixEnabled provides false) {
            // 外层 Rtl：`placeGlassPopup` 取 `anchor.left`，面板左上角钉在光标上。
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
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
                        backdrop = null,
                    ) {
                        // 菜单项还原成 Ltr：文字左对齐、图标/勾选在文字右侧，与宿主菜单一致。
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            overlay.entries.forEach { entry ->
                                key(entry) {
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
