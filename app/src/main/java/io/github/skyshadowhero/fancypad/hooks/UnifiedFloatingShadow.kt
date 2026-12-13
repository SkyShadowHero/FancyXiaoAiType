package io.github.skyshadowhero.fancypad.hooks

import io.github.skyshadowhero.fancypad.*

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import java.lang.reflect.Proxy
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.ceil

/**
 * 悬浮工具栏与候选窗口共用的真实阴影渲染器。
 *
 * Android elevation 的 spot shadow 会随窗口在屏幕上的位置改变，无法做出位置无关的
 * `14dp blur / 0dp X / 4dp Y / #191A1A1A`。这里给目标 Popup 增加一个同 token、
 * 不可触摸的透明伴随窗口，只画 [Paint.setShadowLayer]，与随手写工具栏使用同一配方。
 * 原 Popup 的资源阴影在统一模式下为 0，因此不会叠两层。
 */
internal object UnifiedFloatingShadow {

    enum class Kind { TOOLBAR, CANDIDATE }

    private data class Observation(
        val kind: Kind,
        val windowVisibility: ViewTreeObserver.OnWindowVisibilityChangeListener,
        val globalLayout: ViewTreeObserver.OnGlobalLayoutListener,
    )

    private data class Geometry(
        val contentWidth: Int,
        val contentHeight: Int,
        val x: Int,
        val y: Int,
        val gravity: Int,
        val type: Int,
        val token: android.os.IBinder,
        val padding: Int,
        val radius: Float,
    )

    private data class Record(
        val windowManager: WindowManager,
        val shadow: ShadowOnlyView,
        val params: WindowManager.LayoutParams,
        val originalElevation: Float,
        val originalAmbientColor: Int,
        val originalSpotColor: Int,
        var geometry: Geometry,
    )

    private data class ToolbarState(
        val originalElevation: Float,
        val originalAmbientColor: Int,
        val originalSpotColor: Int,
        val originalPaddingLeft: Int,
        val originalPaddingTop: Int,
        val originalPaddingRight: Int,
        val originalPaddingBottom: Int,
        var bitmap: Bitmap? = null,
        var contentWidth: Int = 0,
        var contentHeight: Int = 0,
        var padding: Int = 0,
        var radius: Float = -1f,
        var clipLogged: Boolean = false,
        var expanded: Boolean = false,
        var insetsListener: Any? = null,
        var insetsObserver: ViewTreeObserver? = null,
        var shadowDrawable: Drawable? = null,
    )

    private val observations = WeakHashMap<View, Observation>()
    private val records = WeakHashMap<View, Record>()
    private val toolbarStates = WeakHashMap<View, ToolbarState>()

    /** 已加入窗口、但还没量出尺寸的候选宿主；值只用 [UNRESOLVED] 占位。 */
    private val pendingWindows = WeakHashMap<View, Any>()
    private val pending = java.util.Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    private val suppressed = java.util.Collections.newSetFromMap(WeakHashMap<View, Boolean>())

    /**
     * 新窗口的筛选入口：**不认输入法混淆名**。
     *
     * 输入法每次发版都会重排混淆类名，「按名字找类 + 按 tag 常量认对象」那套一更新就整块
     * 失效，而阴影属于纯装饰，失效了也不会报错 —— 只会静默消失。这里改成两层与版本无关
     * 的判据：
     *
     * 1. **窗口类型**：Compose Popup 固定用 `TYPE_APPLICATION_SUB_PANEL`，PopupWindow 用
     *    `TYPE_APPLICATION_PANEL`；键盘本体是 `TYPE_INPUT_METHOD`（20xx），天然被排除。
     * 2. **来源 + 尺寸**：`PopupWindow` 的窗口归候选条（由 `observeCandidate` 显式登记），
     *    其余 Compose Popup 第一次量出宽高时按工具栏形状认。宽高比分不开两者，见 [classify]。
     *
     * 判不出来的一律不碰：宁可少一层阴影，也不能给无关窗口画上去。尺寸与类名会进日志，
     * 真出偏差时看日志就能补规则，而不是重新解包一次输入法。
     */
    fun considerWindow(host: View, kind: Kind? = null) {
        if (observations.containsKey(host) || pendingWindows.containsKey(host)) return
        if (kind == null) {
            val type = hostWindowParams(host)?.type ?: return
            if (type !in PANEL_WINDOW_TYPES) return
        }
        pendingWindows[host] = kind ?: UNRESOLVED
        val listener = object : View.OnLayoutChangeListener {
            override fun onLayoutChange(
                v: View,
                left: Int,
                top: Int,
                right: Int,
                bottom: Int,
                oldLeft: Int,
                oldTop: Int,
                oldRight: Int,
                oldBottom: Int,
            ) {
                // Popup 刚加上窗口时宽高还是 0/负数，等第一次真正量出尺寸再判型。
                if (v.width <= 0 || v.height <= 0) return
                v.removeOnLayoutChangeListener(this)
                pendingWindows.remove(v)
                val resolved = if (kind == null) {
                    classify(v)
                } else if (matchesShape(v, kind)) {
                    kind
                } else {
                    null
                }
                if (resolved == null) {
                    L.i(
                        "event=shadow_target_skipped w=${v.width} h=${v.height} " +
                            "dp=${shapeOf(v)} type=${hostWindowParams(v)?.type} " +
                            "class=${v.javaClass.name}",
                    )
                    return
                }
                L.i(
                    "event=shadow_target_adopted kind=$resolved w=${v.width} h=${v.height} " +
                        "dp=${shapeOf(v)} class=${v.javaClass.name}",
                )
                adopt(v, resolved)
            }
        }
        host.addOnLayoutChangeListener(listener)
    }

    fun observeCandidate(host: View) = considerWindow(host, Kind.CANDIDATE)

    /** 候选条由 PopupWindow 显示，位置更新比 View 的 layout 更早也更准。 */
    fun observeCandidate(popup: android.widget.PopupWindow) {
        popup.contentView?.rootView?.let { observeCandidate(it) }
    }

    fun refreshCandidate(popup: android.widget.PopupWindow) {
        popup.contentView?.rootView?.let(::refreshImmediately)
    }

    fun dismissCandidate(popup: android.widget.PopupWindow) {
        popup.contentView?.rootView?.let(::hostDismissed)
    }

    /** `宽x高(dp)@宽高比`：判型全看这三个数，日志里一次带全，省得下次还要加探针。 */
    private fun shapeOf(host: View): String {
        val density = host.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
        val widthDp = host.width / density
        val heightDp = host.height / density
        val aspect = host.width.toFloat() / host.height.coerceAtLeast(1)
        return "%.0fx%.0f@%.2f".format(widthDp, heightDp, aspect)
    }

    private fun adopt(host: View, kind: Kind) {
        if (kind == Kind.CANDIDATE) {
            observe(host, Kind.CANDIDATE)
            return
        }
        toolbarStates.getOrPut(host) {
            ToolbarState(
                originalElevation = host.elevation,
                originalAmbientColor = host.outlineAmbientShadowColor,
                originalSpotColor = host.outlineSpotShadowColor,
                originalPaddingLeft = host.paddingLeft,
                originalPaddingTop = host.paddingTop,
                originalPaddingRight = host.paddingRight,
                originalPaddingBottom = host.paddingBottom,
            )
        }
        observe(host, Kind.TOOLBAR)
        prepareToolbarSurface(host)
    }

    /**
     * 只在「不是候选条」的窗口里判工具栏；其余返回 null 放过。
     *
     * ★ 不能再用宽高比区分工具栏和候选条：展开态工具栏是 52dp 高、宽度接近键盘宽
     *   （宽高比 ≈8~12），候选条也是又宽又扁（≈4~12），两者比例重叠。早先按
     *   `aspect <= 3.0` 卡工具栏，结果**展开态工具栏全部落到候选条分支**：
     *   阴影变成独立伴随窗口（拖动晚一帧）、圆角读的是候选窗口的值（改工具栏圆角无反应）。
     *   只有 mini 收起态（63×48，比例 1.3）碰巧判对。
     *
     * 现在按窗口来源分：
     * - `PopupWindow` 的窗口（`PopupDecorView`）：只认候选条形状。注意这里不能直接返回
     *   null —— `showAtLocation` 内部先 `addView`（此时尺寸为 0，登记为 UNRESOLVED），
     *   之后才轮到 [observeCandidate] 显式登记，而后者会被 `pendingWindows` 挡掉，
     *   真正判型的仍是这里；
     * - 其余（输入法自己的 Compose Popup，即 `w2.p` 那套悬浮工具栏）：形状像工具栏就认，
     *   不再卡宽高比 —— 展开态工具栏又宽又扁，与候选条比例重叠，见上面说明。
     */
    private fun classify(host: View): Kind? {
        if (host.javaClass.name.contains("PopupDecorView")) {
            return if (matchesShape(host, Kind.CANDIDATE)) Kind.CANDIDATE else null
        }
        if (looksLikeFloatingToolbar(host, host.width, host.height)) return Kind.TOOLBAR
        return null
    }

    /** 形状判据：工具栏看 [looksLikeFloatingToolbar]，候选条只看「扁 + 不太高」。 */
    private fun matchesShape(host: View, kind: Kind): Boolean {
        val dm = host.resources.displayMetrics
        val density = dm.density.takeIf { it > 0f } ?: return false
        val widthDp = host.width / density
        val heightDp = host.height / density
        val aspect = host.width.toFloat() / host.height.coerceAtLeast(1)
        return when (kind) {
            Kind.TOOLBAR -> looksLikeFloatingToolbar(host, host.width, host.height)
            Kind.CANDIDATE -> heightDp <= CANDIDATE_MAX_HEIGHT_DP &&
                widthDp >= CANDIDATE_MIN_WIDTH_DP &&
                aspect >= CANDIDATE_MIN_ASPECT
        }
    }

    /**
     * 提交给 WMS 之前把 Popup 的窗口框按阴影边距撑开，并把左上角外移同样的距离。
     *
     * 窗口框变大、左上角外移，内容在屏幕上的位置就不变，多出来的那圈正好给阴影用。
     * 返回的恢复动作必须在 `proceed()` 之后立刻执行：输入法复用它自己那份
     * LayoutParams 对象，位移留在对象上会让下一次没有重算坐标的更新累计漂移。
     */
    fun applyToolbarLayoutParams(host: View?, rawParams: Any?): (() -> Unit)? {
        val view = host ?: return null
        val state = toolbarStates[view] ?: return null
        val params = rawParams as? WindowManager.LayoutParams ?: return null
        if (!ConfigLoader.snapshot().floatBarUnifiedShadow) {
            restoreToolbarSurface(view, state)
            return null
        }
        prepareToolbarSurface(view)
        val group = view as? android.view.ViewGroup ?: return null
        val child = group.getChildAt(0) ?: return null
        if (child.measuredWidth <= 0 || child.measuredHeight <= 0) return null
        val padding = shadowPadding(view.resources.displayMetrics.density)
        state.padding = padding
        val oldWidth = params.width
        val oldHeight = params.height
        val oldX = params.x
        val oldY = params.y
        params.width = child.measuredWidth + view.paddingLeft + view.paddingRight
        params.height = child.measuredHeight + view.paddingTop + view.paddingBottom
        val absolute = Gravity.getAbsoluteGravity(params.gravity, view.layoutDirection)
        val dx = if (absolute and Gravity.HORIZONTAL_GRAVITY_MASK == Gravity.RIGHT) {
            padding
        } else {
            -padding
        }
        val dy = if (params.gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.BOTTOM) {
            padding
        } else {
            -padding
        }
        params.x = oldX + dx
        params.y = oldY + dy
        return {
            params.width = oldWidth
            params.height = oldHeight
            params.x = oldX
            params.y = oldY
        }
    }

    fun refresh(host: View) {
        if (observations.containsKey(host)) schedule(host)
    }

    /** Popup 的位置 Hook 已在主线程内：直接同帧更新，不能 post 到下一帧。 */
    fun refreshImmediately(host: View) {
        if (!observations.containsKey(host)) return
        pending.remove(host)
        syncNow(host)
    }

    fun setHostSuppressed(host: View, value: Boolean) {
        if (value) suppressed.add(host) else suppressed.remove(host)
        records[host]?.shadow?.visibility =
            if (value || host.visibility != View.VISIBLE) View.INVISIBLE else View.VISIBLE
        if (toolbarStates.containsKey(host)) host.invalidate()
        if (!value) schedule(host)
    }

    fun hostDismissed(host: View) {
        pending.remove(host)
        removeShadow(host, restoreNative = false)
    }

    fun hostHidden(host: View) {
        pending.remove(host)
        records[host]?.shadow?.visibility = View.INVISIBLE
    }

    /**
     * 工具栏直接在自己的 Popup Surface 内画阴影。窗口移动时内容和阴影是同一个
     * SurfaceControl，不再存在两个 Window 分帧提交造成的拖动滞后。
     */
    fun drawToolbarShadow(host: View, canvas: Canvas) {
        if (observations[host]?.kind != Kind.TOOLBAR) return
        val state = toolbarStates[host] ?: return
        val enabled = ConfigLoader.snapshot().floatBarUnifiedShadow
        if (
            !enabled || suppressed.contains(host) ||
            host.visibility != View.VISIBLE || host.alpha <= 0f ||
            host.width <= 0 || host.height <= 0
        ) {
            if (!enabled) restoreToolbarSurface(host, state)
            return
        }
        prepareToolbarSurface(host)

        val density = host.resources.displayMetrics.density
        val blur = SHADOW_BLUR_DP * density
        val dy = SHADOW_DY_DP * density
        val padding = ceil(blur + abs(dy)).toInt()
        val radius = ConfigLoader.snapshot().floatBarCornerDp.coerceAtLeast(0f) * density
        val contentWidth = host.width - host.paddingLeft - host.paddingRight
        val contentHeight = host.height - host.paddingTop - host.paddingBottom
        if (contentWidth <= 0 || contentHeight <= 0) return
        var bitmap = state.bitmap
        if (
            bitmap == null || bitmap.isRecycled ||
            state.contentWidth != contentWidth || state.contentHeight != contentHeight ||
            state.padding != padding || state.radius != radius
        ) {
            bitmap?.recycle()
            bitmap = createShadowBitmap(contentWidth, contentHeight, padding, radius, blur, dy)
            state.bitmap = bitmap
            state.contentWidth = contentWidth
            state.contentHeight = contentHeight
            state.padding = padding
            state.radius = radius
        }
        if (!state.clipLogged) {
            state.clipLogged = true
            L.i(
                "event=unified_shadow_in_host host=${host.width}x${host.height} " +
                    "content=${contentWidth}x$contentHeight clip=${canvas.clipBounds} pad=$padding",
            )
        }
        canvas.drawBitmap(
            bitmap,
            state.originalPaddingLeft.toFloat(),
            state.originalPaddingTop.toFloat(),
            null,
        )
    }

    private fun observe(host: View, kind: Kind) {
        if (observations.containsKey(host)) {
            schedule(host)
            return
        }
        val windowVisibility = ViewTreeObserver.OnWindowVisibilityChangeListener { visibility ->
            if (visibility == View.VISIBLE) {
                schedule(host)
            } else {
                records[host]?.shadow?.visibility = View.INVISIBLE
            }
        }
        val globalLayout = ViewTreeObserver.OnGlobalLayoutListener {
            if (
                host.visibility != View.VISIBLE ||
                host.windowVisibility != View.VISIBLE ||
                host.alpha <= 0f
            ) {
                records[host]?.shadow?.visibility = View.INVISIBLE
            } else {
                schedule(host)
            }
        }
        observations[host] = Observation(kind, windowVisibility, globalLayout)
        host.viewTreeObserver.addOnWindowVisibilityChangeListener(windowVisibility)
        host.viewTreeObserver.addOnGlobalLayoutListener(globalLayout)
        // 不使用永久 OnPreDrawListener：它会让静止工具栏也每帧跨窗口 relayout，
        // 是拖动明显卡顿的根因。尺寸变化只在真正 layout 时同步。
        host.addOnLayoutChangeListener { view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                toolbarStates[view]?.shadowDrawable?.setBounds(0, 0, right - left, bottom - top)
                schedule(view)
            }
        }
        host.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                val observation = observations[v] ?: return
                if (v.viewTreeObserver.isAlive) {
                    runCatching {
                        v.viewTreeObserver.addOnWindowVisibilityChangeListener(observation.windowVisibility)
                    }
                    runCatching {
                        v.viewTreeObserver.addOnGlobalLayoutListener(observation.globalLayout)
                    }
                }
                schedule(v)
            }

            override fun onViewDetachedFromWindow(v: View) {
                removeShadow(v, restoreNative = false)
                pending.remove(v)
            }
        })
        schedule(host)
    }

    private fun schedule(host: View) {
        if (!pending.add(host)) return
        host.post {
            pending.remove(host)
            syncNow(host)
        }
    }

    private fun syncNow(host: View) {
        val observation = observations[host] ?: return
        val enabled = ConfigLoader.snapshot().floatBarUnifiedShadow
        if (observation.kind == Kind.TOOLBAR) {
            if (enabled) {
                prepareToolbarSurface(host)
            } else {
                toolbarStates[host]?.let { restoreToolbarSurface(host, it) }
            }
            host.invalidate()
            return
        }
        if (!enabled) {
            removeShadow(host, restoreNative = true)
            return
        }
        if (!host.isAttachedToWindow || host.width <= 0 || host.height <= 0) return

        val hidden = suppressed.contains(host) ||
            host.visibility != View.VISIBLE ||
            host.windowVisibility != View.VISIBLE ||
            host.alpha <= 0f
        val existing = records[host]
        if (hidden) {
            existing?.shadow?.visibility = View.INVISIBLE
            return
        }

        val base = hostWindowParams(host) ?: return
        val token = base.token ?: return
        val contentWidth = if (observation.kind == Kind.TOOLBAR && base.width > 0) {
            base.width
        } else {
            host.width
        }
        val contentHeight = if (observation.kind == Kind.TOOLBAR && base.height > 0) {
            base.height
        } else {
            host.height
        }
        if (contentWidth <= 0 || contentHeight <= 0) return
        if (
            observation.kind == Kind.TOOLBAR &&
            !looksLikeFloatingToolbar(host, contentWidth, contentHeight)
        ) {
            removeShadow(host, restoreNative = true)
            return
        }
        val density = host.resources.displayMetrics.density
        val blur = SHADOW_BLUR_DP * density
        val dy = SHADOW_DY_DP * density
        val padding = ceil(blur + abs(dy)).toInt()
        val snapshot = ConfigLoader.snapshot()
        val radiusDp = when (observation.kind) {
            Kind.TOOLBAR -> snapshot.floatBarCornerDp
            Kind.CANDIDATE -> snapshot.floatBarCandidateCornerDp
        }.coerceAtLeast(0f)
        val radius = radiusDp * density
        val geometry = geometry(host, base, token, contentWidth, contentHeight, padding, radius)

        if (existing == null) {
            val wm = host.context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
            val shadow = ShadowOnlyView(host.context).apply {
                configure(contentWidth, contentHeight, padding, radius, blur, dy)
                background = ColorDrawable(Color.TRANSPARENT)
            }
            val params = shadowParams(base, geometry)
            val record = Record(
                windowManager = wm,
                shadow = shadow,
                params = params,
                originalElevation = host.elevation,
                originalAmbientColor = host.outlineAmbientShadowColor,
                originalSpotColor = host.outlineSpotShadowColor,
                geometry = geometry,
            )
            val added = runCatching {
                wm.addView(shadow, params)
                true
            }.onFailure {
                L.w("event=unified_shadow_add_failed kind=${observation.kind} msg=${it.message}")
            }.getOrDefault(false)
            if (!added) {
                // 自绘层失败时宁可退回原生阴影，也不能再次让菜单完全无阴影。
                host.elevation = PrefKeys.FLOATBAR_UNIFIED_SHADOW_DP * density
                host.outlineAmbientShadowColor = Color.BLACK
                host.outlineSpotShadowColor = Color.BLACK
                return
            }
            records[host] = record
            disableNativeHostShadow(host)
            L.i(
                "event=unified_shadow_attached kind=${observation.kind} " +
                    "host=${contentWidth}x$contentHeight x=${base.x} y=${base.y} pad=$padding"
            )
            return
        }

        val old = existing.geometry
        val sizeChanged = old.contentWidth != geometry.contentWidth ||
            old.contentHeight != geometry.contentHeight ||
            old.padding != geometry.padding ||
            old.radius != geometry.radius
        val layoutChanged = sizeChanged ||
            old.x != geometry.x || old.y != geometry.y ||
            old.gravity != geometry.gravity || old.type != geometry.type ||
            old.token !== geometry.token
        if (sizeChanged) {
            existing.shadow.configure(contentWidth, contentHeight, padding, radius, blur, dy)
        }
        if (existing.shadow.visibility != View.VISIBLE) existing.shadow.visibility = View.VISIBLE
        if (layoutChanged) {
            updateShadowParams(base, existing.params, geometry)
            runCatching { existing.windowManager.updateViewLayout(existing.shadow, existing.params) }
                .onFailure { L.w("event=unified_shadow_update_failed msg=${it.message}") }
            existing.geometry = geometry
        }
        disableNativeHostShadow(host)
    }

    private fun looksLikeFloatingToolbar(host: View, width: Int, height: Int): Boolean {
        val density = host.resources.displayMetrics.density
        val widthDp = width / density
        val heightDp = height / density
        val aspect = width.toFloat() / height
        val full = widthDp >= 120f && aspect >= 2f
        // 原生 mini 为 63×48dp，并会随展开态高度等比缩放；不能继续用“宽至少
        // 120dp / 宽高比至少 2”过滤，否则收起后自绘阴影会消失。
        val mini = widthDp >= 35f && aspect in 1.15f..1.5f
        return heightDp in 20f..180f && (full || mini)
    }

    /** w2.p 自己保存了一份实时 WindowManager.LayoutParams；优先取它，避免拖动时 View 上的是旧副本。 */
    private fun hostWindowParams(host: View): WindowManager.LayoutParams? {
        val own = runCatching {
            host.javaClass.methods.firstOrNull {
                it.parameterCount == 0 &&
                    it.name != "getLayoutParams" &&
                    it.returnType == WindowManager.LayoutParams::class.java
            }?.invoke(host) as? WindowManager.LayoutParams
        }.getOrNull()
        return own ?: host.layoutParams as? WindowManager.LayoutParams
    }

    private fun geometry(
        host: View,
        base: WindowManager.LayoutParams,
        token: android.os.IBinder,
        contentWidth: Int,
        contentHeight: Int,
        padding: Int,
        radius: Float,
    ): Geometry {
        val absoluteGravity = Gravity.getAbsoluteGravity(base.gravity, host.layoutDirection)
        val x = if (absoluteGravity and Gravity.HORIZONTAL_GRAVITY_MASK == Gravity.RIGHT) {
            base.x + padding
        } else {
            base.x - padding
        }
        val y = if (base.gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.BOTTOM) {
            base.y + padding
        } else {
            base.y - padding
        }
        return Geometry(
            contentWidth,
            contentHeight,
            x,
            y,
            base.gravity,
            base.type,
            token,
            padding,
            radius,
        )
    }

    @SuppressLint("SoonBlockedPrivateApi") // Xposed 宿主已解除隐藏 API 限制。
    private fun shadowParams(
        base: WindowManager.LayoutParams,
        geometry: Geometry,
    ): WindowManager.LayoutParams = WindowManager.LayoutParams().apply {
        copyFrom(base)
        token = geometry.token
        format = PixelFormat.TRANSLUCENT
        flags = flags or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        flags = flags and WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH.inv()
        flags = flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND.inv()
        windowAnimations = 0
        dimAmount = 0f
        alpha = 1f
        runCatching {
            val field = WindowManager.LayoutParams::class.java.getDeclaredField("surfaceInsets")
                .also { it.isAccessible = true }
            (field.get(this) as? Rect)?.setEmpty()
        }
        setTitle("FancyPadUnifiedShadow")
        updateShadowParams(base, this, geometry)
    }

    private fun updateShadowParams(
        base: WindowManager.LayoutParams,
        out: WindowManager.LayoutParams,
        geometry: Geometry,
    ) {
        out.width = geometry.contentWidth + geometry.padding * 2
        out.height = geometry.contentHeight + geometry.padding * 2
        out.gravity = geometry.gravity
        out.type = geometry.type
        out.token = geometry.token
        out.x = geometry.x
        out.y = geometry.y
        // j(...) 会重写宿主 flags；阴影层同步布局语义，但始终不可触摸、不可聚焦。
        out.flags = base.flags or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        out.flags = out.flags and WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH.inv()
        out.flags = out.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND.inv()
    }

    private fun disableNativeHostShadow(host: View) {
        if (host.elevation != 0f) host.elevation = 0f
        if (host.outlineAmbientShadowColor != Color.TRANSPARENT) {
            host.outlineAmbientShadowColor = Color.TRANSPARENT
        }
        if (host.outlineSpotShadowColor != Color.TRANSPARENT) {
            host.outlineSpotShadowColor = Color.TRANSPARENT
        }
    }

    private fun prepareToolbarSurface(host: View) {
        if (!ConfigLoader.snapshot().floatBarUnifiedShadow) return
        val state = toolbarStates[host] ?: return
        val padding = shadowPadding(host.resources.displayMetrics.density)
        state.padding = padding
        if (!state.expanded) {
            state.expanded = true
            host.setPadding(
                state.originalPaddingLeft + padding,
                state.originalPaddingTop + padding,
                state.originalPaddingRight + padding,
                state.originalPaddingBottom + padding,
            )
            installContentTouchRegion(host, state)
            host.requestLayout()
        }
        if (state.shadowDrawable == null) {
            val drawable = ToolbarShadowDrawable(host).apply {
                setBounds(0, 0, host.width, host.height)
            }
            state.shadowDrawable = drawable
            host.overlay.add(drawable)
        }
        // Surface 已由真实 padding 扩大，不再依赖 elevation 的隐式 surfaceInsets。
        // 原生阴影必须完全关闭，避免和自绘配方叠加。
        if (host.elevation != 0f) host.elevation = 0f
        if (host.outlineAmbientShadowColor != Color.TRANSPARENT) {
            host.outlineAmbientShadowColor = Color.TRANSPARENT
        }
        if (host.outlineSpotShadowColor != Color.TRANSPARENT) {
            host.outlineSpotShadowColor = Color.TRANSPARENT
        }
    }

    private fun restoreToolbarSurface(host: View, state: ToolbarState) {
        if (state.expanded) {
            state.expanded = false
            removeContentTouchRegion(state)
            host.setPadding(
                state.originalPaddingLeft,
                state.originalPaddingTop,
                state.originalPaddingRight,
                state.originalPaddingBottom,
            )
            host.requestLayout()
        }
        state.shadowDrawable?.let(host.overlay::remove)
        state.shadowDrawable = null
        if (host.elevation != state.originalElevation) host.elevation = state.originalElevation
        if (host.outlineAmbientShadowColor != state.originalAmbientColor) {
            host.outlineAmbientShadowColor = state.originalAmbientColor
        }
        if (host.outlineSpotShadowColor != state.originalSpotColor) {
            host.outlineSpotShadowColor = state.originalSpotColor
        }
        state.bitmap?.recycle()
        state.bitmap = null
        state.contentWidth = 0
        state.contentHeight = 0
        state.padding = 0
        state.radius = -1f
        state.clipLogged = false
    }

    /**
     * Popup 扩出的透明阴影边不能变成新的触摸遮罩。Android 的公开 SDK 没暴露
     * OnComputeInternalInsetsListener，因此用运行时接口注册 touchable region；反射失败只会
     * 退化为普通 Popup 区域，不影响阴影与工具栏本体。
     */
    private fun installContentTouchRegion(host: View, state: ToolbarState) {
        if (state.insetsListener != null) return
        runCatching {
            val observer = host.viewTreeObserver
            val add = ViewTreeObserver::class.java.declaredMethods.first {
                it.name == "addOnComputeInternalInsetsListener" && it.parameterCount == 1
            }.also { it.isAccessible = true }
            val listenerType = add.parameterTypes[0]
            val listener = Proxy.newProxyInstance(
                listenerType.classLoader,
                arrayOf(listenerType),
            ) { proxy, method, args ->
                when (method.name) {
                    "onComputeInternalInsets" -> {
                        val info = args?.firstOrNull()
                        if (info != null) {
                            runCatching {
                                info.javaClass.getDeclaredMethod(
                                    "setTouchableInsets",
                                    Int::class.javaPrimitiveType,
                                ).also { it.isAccessible = true }.invoke(info, TOUCHABLE_INSETS_REGION)
                                val region = info.javaClass.getDeclaredField("touchableRegion")
                                    .also { it.isAccessible = true }
                                    .get(info) as? Region
                                region?.set(
                                    host.paddingLeft,
                                    host.paddingTop,
                                    (host.width - host.paddingRight).coerceAtLeast(host.paddingLeft),
                                    (host.height - host.paddingBottom).coerceAtLeast(host.paddingTop),
                                )
                            }
                        }
                        null
                    }
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.firstOrNull()
                    "toString" -> "FancyPadToolbarInsetsListener"
                    else -> null
                }
            }
            add.invoke(observer, listener)
            state.insetsObserver = observer
            state.insetsListener = listener
        }.onFailure {
            L.w("event=toolbar_touch_region_install_failed msg=${it.message}")
        }
    }

    private fun removeContentTouchRegion(state: ToolbarState) {
        val observer = state.insetsObserver
        val listener = state.insetsListener
        if (observer != null && listener != null && observer.isAlive) {
            runCatching {
                ViewTreeObserver::class.java.declaredMethods.first {
                    it.name == "removeOnComputeInternalInsetsListener" && it.parameterCount == 1
                }.also { it.isAccessible = true }.invoke(observer, listener)
            }
        }
        state.insetsObserver = null
        state.insetsListener = null
    }

    private fun createShadowBitmap(
        contentWidth: Int,
        contentHeight: Int,
        padding: Int,
        radius: Float,
        blur: Float,
        dy: Float,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(
            contentWidth + padding * 2,
            contentHeight + padding * 2,
            Bitmap.Config.ARGB_8888,
        )
        val canvas = Canvas(bitmap)
        val rect = RectF(
            padding.toFloat(),
            padding.toFloat(),
            (padding + contentWidth).toFloat(),
            (padding + contentHeight).toFloat(),
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            setShadowLayer(blur, 0f, dy, SHADOW_COLOR)
        }
        canvas.drawRoundRect(rect, radius, radius, paint)
        val clear = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
        canvas.drawRoundRect(rect, radius, radius, clear)
        return bitmap
    }

    private fun removeShadow(host: View, restoreNative: Boolean) {
        val record = records.remove(host) ?: return
        runCatching { record.windowManager.removeViewImmediate(record.shadow) }
        if (restoreNative && host.isAttachedToWindow) {
            host.elevation = record.originalElevation
            host.outlineAmbientShadowColor = record.originalAmbientColor
            host.outlineSpotShadowColor = record.originalSpotColor
        }
    }

    private class ShadowOnlyView(context: Context) : View(context) {
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
        private val rect = RectF()
        private var radius = 0f

        init {
            setLayerType(LAYER_TYPE_SOFTWARE, null)
            isClickable = false
            isFocusable = false
        }

        fun configure(
            contentWidth: Int,
            contentHeight: Int,
            padding: Int,
            radius: Float,
            blur: Float,
            dy: Float,
        ) {
            rect.set(
                padding.toFloat(),
                padding.toFloat(),
                (padding + contentWidth).toFloat(),
                (padding + contentHeight).toFloat(),
            )
            this.radius = radius
            shadowPaint.setShadowLayer(blur, 0f, dy, SHADOW_COLOR)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val layer = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
            canvas.drawRoundRect(rect, radius, radius, shadowPaint)
            canvas.drawRoundRect(rect, radius, radius, clearPaint)
            canvas.restoreToCount(layer)
        }
    }

    /** Overlay 与宿主 View 共用同一 Surface；透明中心允许它在内容之后绘制而不遮挡按钮。 */
    private class ToolbarShadowDrawable(
        private val host: View,
    ) : Drawable() {
        override fun draw(canvas: Canvas) = drawToolbarShadow(host, canvas)
        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) = Unit
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private const val SHADOW_BLUR_DP = 14f
    private const val SHADOW_DY_DP = 4f
    private const val SHADOW_COLOR = 0x191A1A1A
    private const val TOUCHABLE_INSETS_REGION = 3

    /** 候选条判型上限：再高就不像"一行候选"了（emoji 面板这类整块面板会被排除）。 */
    private const val CANDIDATE_MAX_HEIGHT_DP = 110f

    /** 候选条判型下限：再窄就不像候选条了（小菜单、提示气泡会被排除）。 */
    private const val CANDIDATE_MIN_WIDTH_DP = 160f

    /** 候选条至少这么扁（宽 / 高）；工具栏不走这条（见 [classify]）。 */
    private const val CANDIDATE_MIN_ASPECT = 3.5f

    /**
     * 面板类窗口：`TYPE_APPLICATION_PANEL`(1000) 到 `TYPE_APPLICATION_ATTACHED_DIALOG`(1003)。
     *
     * Compose Popup 固定用 1002（SUB_PANEL），PopupWindow 默认 1000；键盘本体是 20xx 一带的
     * `TYPE_INPUT_METHOD`，不在这个区间里，所以这个判断不会碰到键盘窗口。
     */
    private val PANEL_WINDOW_TYPES = 1000..1003

    private val UNRESOLVED = Any()

    private fun shadowPadding(density: Float): Int =
        ceil((SHADOW_BLUR_DP + abs(SHADOW_DY_DP)) * density).toInt()
}
