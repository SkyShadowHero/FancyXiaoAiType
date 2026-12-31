package io.github.skyshadowhero.fancypad.hooks

import io.github.skyshadowhero.fancypad.PrefKeys
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure, framework-independent layout and policy calculations for [AppVaultHooks].
 *
 * Keeping these rules outside Android/Xposed callbacks makes edge cases
 * (portrait clamping, picker span isolation, phone-width detection, etc.)
 * straightforward to reason about and unit-test on the JVM.
 */
internal object AppVaultLogic {

    const val DEFAULT_BASE_GRID_WIDTH_RATIO = 0.45f
    const val MAX_GRID_WIDTH_RATIO_OF_AVAILABLE = 0.95f
    const val MAX_SHEET_WIDTH_RATIO_OF_SCREEN = 0.92f
    const val DEFAULT_PHONE_SHEET_TOLERANCE_PX = 4
    const val CANONICAL_TABLET_SW_DP = 761
    const val PICKER_LAND_DESIGN_WIDTH_DP = 1150f
    const val PICKER_PORT_DESIGN_WIDTH_DP = 725f
    const val DEFAULT_PICKER_NAV_SEARCH_FALLBACK_TOP_MARGIN_DP = 20f
    const val SECTION_TITLE_VIEW_TYPE = 1002
    const val DIAMOND_GRID_VIEW_TYPE = 36
    const val QUICK_FUNCTION_VIEW_TYPE = 38
    val FULL_ROW_PAD_VIEW_TYPES = setOf(
        22, 23, 24, 27, 29, 33, 34, 35, 37, 38, 103, 1002,
    )

    data class PadDiamondGridSpec(
        val containerWidthPx: Int,
        val spacingPx: Int,
        val cellHeightPx: Int,
        val iconSizePx: Int,
        val iconMarginStartPx: Int,
        val textSizeSp: Float,
    )

    data class PickerNavSearchSpec(
        val heightPx: Int,
        val topMarginPx: Int,
        val horizontalMarginPx: Int,
        val iconSizePx: Int,
        val iconMarginStartPx: Int,
        val iconMarginEndPx: Int,
        val textSizeSp: Float,
    )

    data class PickerSearchBarSpec(
        val heightPx: Int,
        val topMarginPx: Int,
        val bottomMarginPx: Int,
        val horizontalMarginPx: Int,
        val iconSizePx: Int,
        val iconMarginStartPx: Int,
        val iconMarginEndPx: Int,
        val clearMarginHorizontalPx: Int,
        val cancelSizePx: Int,
        val cancelMarginStartPx: Int,
        val textSizeSp: Float,
    )

    data class PickerSearchListSpec(
        val itemMarginHorizontalPx: Int,
        val innerMarginHorizontalPx: Int,
        val rowHeightPx: Int,
        val iconSizePx: Int,
        val filterIconMarginStartPx: Int,
        val filterIconMarginEndPx: Int,
        val filterIconMarginVerticalPx: Int,
        val itemIconMarginStartPx: Int,
        val itemIconMarginEndPx: Int,
        val arrowMarginStartPx: Int,
        val arrowPaddingEndPx: Int,
        val itemTitleTextSizeSp: Float,
        val headerMinHeightPx: Int,
        val headerPaddingVerticalPx: Int,
        val headerTitleTextSizeSp: Float,
        val dividerMarginHorizontalPx: Int,
    )

    data class GridSpec(
        val contentWidth: Int,
        val cellSize: Int,
        val ratio: Float,
    )

    enum class SpanCommitAction {
        RESTORE_CONFIG_SPAN,
        RESTORE_HOST_SPAN,
        NONE,
    }

    enum class SheetKind {
        PICKER,
        EDIT_OR_SETTINGS,
        OVERLAY_OR_UNKNOWN,
        OTHER,
    }

    /**
     * Compute the 4-column negative-screen grid dimensions from the screen's short edge.
     *
     * Using [shortEdgePx] keeps widgets consistent across portrait/landscape rotations
     * instead of enlarging by ~50% when [availableWidthPx] switches to the long edge.
     * The resulting [GridSpec.contentWidth] is clamped to 95% of [availableWidthPx] so
     * high zoom settings never overflow the screen.
     */
    fun computeGridSpec(
        shortEdgePx: Int,
        availableWidthPx: Int,
        edgePaddingPx: Int,
        zoomPercent: Float,
        baseRatio: Float = DEFAULT_BASE_GRID_WIDTH_RATIO,
    ): GridSpec? {
        if (shortEdgePx <= 0 || availableWidthPx <= 0) return null
        val clampedZoom = zoomPercent.coerceIn(
            PrefKeys.HOME_WIDGET_ZOOM_MIN,
            PrefKeys.HOME_WIDGET_ZOOM_MAX,
        )
        val ratio = baseRatio * clampedZoom / 100f
        val maxContentWidth = (availableWidthPx * MAX_GRID_WIDTH_RATIO_OF_AVAILABLE)
            .roundToInt()
            .coerceAtLeast(1)
        val contentWidth = (shortEdgePx * ratio)
            .roundToInt()
            .coerceIn(1, maxContentWidth)
        val safeEdge = edgePaddingPx.coerceAtLeast(0)
        val cellSize = ((contentWidth - safeEdge * 2) / 4f)
            .roundToInt()
            .coerceAtLeast(1)
        return GridSpec(contentWidth = contentWidth, cellSize = cellSize, ratio = ratio)
    }

    /**
     * Decide whether `CardSpanUtil.a` should restore `spanX`/`spanY` immediately on bind.
     *
     * Never inflate spans while the widget picker UI is active or when opened from desktop
     * (`openSource == 2`), otherwise preview cards in the picker overflow their 2-column layout.
     */
    fun shouldInflateSpanOnBind(pickerActive: Boolean, pickerOpenSource: Int): Boolean =
        !pickerActive && pickerOpenSource != 2

    fun resolveCommitSpanAction(destination: Int): SpanCommitAction = when (destination) {
        1 -> SpanCommitAction.RESTORE_CONFIG_SPAN
        2 -> SpanCommitAction.RESTORE_HOST_SPAN
        else -> SpanCommitAction.NONE
    }

    fun resolveReplaceSpanAction(openSource: Int): SpanCommitAction =
        if (openSource == 1) {
            SpanCommitAction.RESTORE_CONFIG_SPAN
        } else {
            SpanCommitAction.RESTORE_HOST_SPAN
        }

    /** CellLayout is 4 columns wide; keep oversized specs (e.g. 8x4) at host value. */
    fun computeRestoredSpan(configSpanX: Int, configSpanY: Int): Pair<Int, Int>? =
        if (configSpanX in 1..4 && configSpanY in 1..4) {
            configSpanX to configSpanY
        } else {
            null
        }

    /**
     * 桌面端最终占格与视觉尺寸。
     *
     * 宿主给平板桌面的 span 已把 2x2→1x1、4x2→2x1 等减半，但 4x1 / 2x1 两个
     * 手机规格没有减半；这里补上，并让 configSpan 与最终 span 保持一致，避免
     * 「占 1 格但卡片仍按 2x2 绘制」（快捷功能卡片就是这种错位）。
     */
    fun computeDesktopSpan(
        configSpanX: Int,
        configSpanY: Int,
        hostSpanX: Int,
        hostSpanY: Int,
    ): Pair<Int, Int>? {
        val baseX = if (hostSpanX > 0) hostSpanX else configSpanX
        val baseY = if (hostSpanY > 0) hostSpanY else configSpanY
        if (baseX <= 0 || baseY <= 0) return null
        return when {
            configSpanX == 4 && configSpanY == 1 -> 2 to 1
            configSpanX == 2 && configSpanY == 1 -> 1 to 1
            else -> baseX to baseY
        }
    }

    /**
     * 桌面端只有宽高比不变的规格才允许同步 configSpan（例如快捷功能 2x2→1x1、
     * 手机 2x2→桌面 1x1）。4x1→2x1、2x1→1x1 会改变比例，不能改 configSpan，
     * 否则宿主会按新比例切换成另一种小部件布局。
     */
    fun shouldSyncDesktopConfigSpan(
        configSpanX: Int,
        configSpanY: Int,
        desktopSpanX: Int,
        desktopSpanY: Int,
    ): Boolean {
        if (configSpanX <= 0 || configSpanY <= 0 || desktopSpanX <= 0 || desktopSpanY <= 0) {
            return false
        }
        return configSpanX.toLong() * desktopSpanY == configSpanY.toLong() * desktopSpanX
    }

    /**
     * Classify a host context's owning Activity (if any) for BottomSheet fitting.
     *
     * A `null`/blank activity name maps to [SheetKind.OVERLAY_OR_UNKNOWN] because
     * `AssistantOverlayWindow` uses a Service/ContextThemeWrapper rather than an Activity.
     */
    fun classifySheetKind(activityClassName: String?): SheetKind {
        if (activityClassName.isNullOrBlank()) return SheetKind.OVERLAY_OR_UNKNOWN
        return when {
            // 「更换小部件」弹层虽是 Picker 前缀，但属于编辑类弹层，需按设置页高度适配。
            activityClassName.contains("PickerReplaceWidget", ignoreCase = true) ->
                SheetKind.EDIT_OR_SETTINGS
            activityClassName.contains("Picker", ignoreCase = true) -> SheetKind.PICKER
            activityClassName.contains("Edit", ignoreCase = true) ||
                activityClassName.contains("Setting", ignoreCase = true) ||
                activityClassName.contains("Config", ignoreCase = true) ||
                activityClassName.contains("Assistant", ignoreCase = true) -> SheetKind.EDIT_OR_SETTINGS
            else -> SheetKind.OTHER
        }
    }

    fun shouldWidenSheet(kind: SheetKind): Boolean = kind != SheetKind.OTHER

    /**
     * 「更换小部件」与「编辑小部件」页：宽屏上宿主默认放成锚定 widget 的 Popup 弹窗
     * （宽度写死 392dp、位置跟随 anchor 浮动），统一改为负一屏同款底部 sheet。
     */
    fun isReplaceWidgetSheet(activityClassName: String?): Boolean {
        val name = activityClassName ?: return false
        return name.contains("PickerReplaceWidget", ignoreCase = true) ||
            name.contains("EditAppWidget", ignoreCase = true) ||
            name.contains("EditMaml", ignoreCase = true)
    }

    /** Never apply `pa_setting_fragment_height` to the widget picker sheet. */
    fun shouldFitSettingsSheetHeight(kind: SheetKind, pickerActive: Boolean): Boolean =
        kind == SheetKind.EDIT_OR_SETTINGS ||
            (kind == SheetKind.OVERLAY_OR_UNKNOWN && !pickerActive)

    fun isPhoneFloatingWidth(
        currentWidthPx: Int,
        expectedPhoneWidthPx: Int,
        tolerancePx: Int = DEFAULT_PHONE_SHEET_TOLERANCE_PX,
    ): Boolean = currentWidthPx > 0 &&
        expectedPhoneWidthPx > 0 &&
        abs(currentWidthPx - expectedPhoneWidthPx) <= tolerancePx

    fun computeSheetWidth(
        currentWidthPx: Int,
        targetWidthPx: Int,
        screenWidthPx: Int,
    ): Int? {
        if (targetWidthPx <= 0 || screenWidthPx <= 0) return null
        val clampedTarget = targetWidthPx.coerceAtMost(
            (screenWidthPx * MAX_SHEET_WIDTH_RATIO_OF_SCREEN).roundToInt(),
        )
        return clampedTarget.takeIf { it > currentWidthPx }
    }

    fun computeSettingsSheetHeightRatio(
        currentRatio: Float,
        contentHeightPx: Int,
        screenHeightPx: Int,
    ): Float? {
        if (contentHeightPx <= 0 || screenHeightPx <= 0) return null
        val targetRatio = contentHeightPx.toFloat() / screenHeightPx
        return targetRatio.takeIf { it in 0.1f..0.98f && currentRatio > it }
    }

    fun computeHalfPreviewSize(origWidth: Int, origHeight: Int): Pair<Int, Int>? {
        if (origWidth <= 0 || origHeight <= 0) return null
        val w = (origWidth * 0.5f).roundToInt().coerceAtLeast(1)
        val h = (origHeight * 0.5f).roundToInt().coerceAtLeast(1)
        return w to h
    }

    fun resolveShortcutRowSpan(gridSpanCount: Int): Int = gridSpanCount.coerceAtLeast(1)

    /**
     * 开启「解锁手机版小部件」的平板端 picker 卡片列表改用手机端
     * DefaultDisplayTransformer：平板宿主的 GridDisplayTransformer 要求网格填满，
     * 推荐页等列表会被整批丢弃为空白；手机转换器则逐卡转换为单列卡片流。
     */
    fun shouldUsePhoneCardTransformer(
        isPad: Boolean,
        phoneWidgetsEnabled: Boolean,
        rawCardCount: Int,
    ): Boolean = isPad && phoneWidgetsEnabled && rawCardCount > 0

    /**
     * Map non-tablet "hole" smallestScreenWidthDp buckets (such as `sw845dp`, which
     * traps `sw854dp` tablets like 2136x3200@400dpi) back to the canonical tablet
     * resource bucket (`sw761dp`). Returns null when already in a valid tablet bucket
     * or on a phone (`< 600dp`).
     */
    fun normalizeTabletSmallestWidthDp(swDp: Int): Int? {
        if (swDp < 600) return null
        return when (swDp) {
            in 600..678,
            in 696..710,
            in 741..760,
            in 845..887,
            in 926..999,
            -> CANONICAL_TABLET_SW_DP
            else -> null
        }
    }

    /**
     * Clamp `pa_picker_density_scale` so the picker's tablet layout width
     * (`1150dp` land / `725dp` port) fits inside the physical screen.
     */
    fun clampPickerDensityScale(
        scaleFactor: Float,
        systemDensity: Float,
        shortEdgePx: Int,
        longEdgePx: Int,
    ): Float {
        if (scaleFactor <= 1.0f || systemDensity <= 0f || shortEdgePx <= 0 || longEdgePx <= 0) {
            return scaleFactor
        }
        val maxLand = longEdgePx / (systemDensity * PICKER_LAND_DESIGN_WIDTH_DP)
        val maxPort = shortEdgePx / (systemDensity * PICKER_PORT_DESIGN_WIDTH_DP)
        val maxSafe = minOf(maxLand, maxPort).coerceAtLeast(0.75f)
        return scaleFactor.coerceAtMost(maxSafe)
    }

    /**
     * Align the left navigation search bar vertically with the right-pane action bar
     * center on tablets where `sw679dp+` sets `pa_picker_search_bar_margin_top` to 4dp.
     */
    fun computePickerNavSearchTopMarginPx(
        currentTopMarginPx: Int,
        actionBarHeightPx: Int,
        actionBarPaddingTopPx: Int,
        searchBarHeightPx: Int,
        fallbackMinTopMarginPx: Int,
    ): Int? {
        val safePadTop = actionBarPaddingTopPx.coerceAtLeast(0)
        val target = if (actionBarHeightPx > 0 && searchBarHeightPx > 0) {
            val innerH = (actionBarHeightPx - safePadTop).coerceAtLeast(0)
            val center = safePadTop + innerH / 2
            (center - searchBarHeightPx / 2).coerceAtLeast(fallbackMinTopMarginPx)
        } else {
            fallbackMinTopMarginPx
        }
        return target.takeIf { it > currentTopMarginPx }
    }

    fun shouldSpanFullRowInPadGrid(
        isServiceDirectFragment: Boolean,
        layoutFitEnabled: Boolean,
        itemViewType: Int?,
    ): Boolean = isServiceDirectFragment || (
        layoutFitEnabled &&
            itemViewType != null &&
            itemViewType in FULL_ROW_PAD_VIEW_TYPES
        )

    fun normalizePadCardPreviewSize(
        originStyle: Int,
        widthPx: Int,
        heightPx: Int,
        ref22Px: Int = 0,
        ref42WidthPx: Int = 0,
        isEdit: Boolean = false,
    ): Pair<Int, Int>? {
        if (widthPx <= 0 || heightPx <= 0) return null
        return when (originStyle) {
            3 -> if (heightPx > (widthPx * 0.28f).roundToInt()) {
                widthPx to (widthPx * 60f / 344f).roundToInt().coerceAtLeast(1)
            } else {
                null
            }
            4 -> if (isEdit && ref42WidthPx > 0 && (widthPx > ref42WidthPx || heightPx > ref42WidthPx)) {
                ref42WidthPx to ref42WidthPx
            } else {
                null
            }
            5 -> if (ref22Px > 0) {
                if (widthPx >= (ref22Px * 0.85f).roundToInt() || heightPx > (ref22Px * 1.35f).roundToInt()) {
                    (ref22Px * 68f / 160f).roundToInt().coerceAtLeast(1) to ref22Px
                } else {
                    null
                }
            } else if (heightPx > (widthPx * 1.85f).roundToInt()) {
                (widthPx * 68f / 160f).roundToInt().coerceAtLeast(1) to widthPx
            } else {
                null
            }
            6 -> if (ref22Px > 0) {
                if (widthPx > (ref22Px * 1.35f).roundToInt() || heightPx > (ref22Px * 0.55f).roundToInt()) {
                    ref22Px to (ref22Px * 60f / 160f).roundToInt().coerceAtLeast(1)
                } else {
                    null
                }
            } else if (widthPx > (heightPx * 1.5f).roundToInt()) {
                heightPx to (heightPx * 60f / 160f).roundToInt().coerceAtLeast(1)
            } else {
                null
            }
            7 -> if (heightPx > (widthPx * 1.85f).roundToInt()) {
                widthPx to (widthPx * 260f / 160f).roundToInt().coerceAtLeast(1)
            } else {
                null
            }
            9 -> if (ref22Px > 0) {
                val target = (ref22Px * 60f / 160f).roundToInt().coerceAtLeast(1)
                if (widthPx > (target * 1.15f).roundToInt() || heightPx > (target * 1.15f).roundToInt()) {
                    target to target
                } else {
                    null
                }
            } else {
                null
            }
            else -> null
        }
    }

    fun computePadNestedCardSize(
        originStyle: Int,
        w22Px: Int,
        w42Px: Int,
    ): Pair<Int, Int>? {
        if (w22Px <= 0 || w42Px <= 0) return null
        return when (originStyle) {
            1 -> w22Px to w22Px
            2 -> w42Px to w22Px
            3 -> w42Px to (w42Px * 60f / 344f).roundToInt().coerceAtLeast(1)
            4 -> w42Px to w42Px
            5 -> (w22Px * 68f / 160f).roundToInt().coerceAtLeast(1) to w22Px
            6 -> w22Px to (w22Px * 60f / 160f).roundToInt().coerceAtLeast(1)
            7 -> w22Px to (w22Px * 260f / 160f).roundToInt().coerceAtLeast(1)
            9 -> {
                val s = (w22Px * 60f / 160f).roundToInt().coerceAtLeast(1)
                s to s
            }
            else -> null
        }
    }

    /**
     * 手机版推荐页在平板上的卡片宽度：上限取手机原版卡片宽度
     * [phoneCardWidthDp]（344dp），内容区更窄时按内容区（两侧预留
     * [horizontalMarginDp]）收缩并保底 200dp。铺满平板右栏会让卡片和
     * 图标被等比放大得过大，保持手机原宽才能得到手机端同款观感。
     */
    fun computePhoneRecommendCardWidthPx(
        density: Float,
        contentPaneWidthPx: Int,
        horizontalMarginDp: Float = 12f,
        phoneCardWidthDp: Float = 344f,
    ): Int {
        if (density <= 0f || contentPaneWidthPx <= 0) return 0
        val margin = (horizontalMarginDp * density).roundToInt()
        val available = (contentPaneWidthPx - margin * 2)
            .coerceAtLeast((200f * density).roundToInt())
        val phoneCard = (phoneCardWidthDp * density).roundToInt().coerceAtLeast(1)
        return minOf(phoneCard, available)
    }

    /**
     * 手机版推荐页钻石格在平板上的尺寸：以手机 344dp 卡片宽度为基准等比放大，
     * 字号放大系数单独限制，避免文字过大。
     */
    fun computePhoneDiamondGridSpec(
        density: Float,
        cardWidthPx: Int,
    ): PadDiamondGridSpec? {
        if (density <= 0f || cardWidthPx <= 0) return null
        val unit = (cardWidthPx / (344f * density)).coerceIn(1f, 2.6f)
        return PadDiamondGridSpec(
            containerWidthPx = cardWidthPx,
            spacingPx = (24f * density * unit).roundToInt().coerceAtLeast(1),
            cellHeightPx = (60f * density * unit).roundToInt().coerceAtLeast(1),
            iconSizePx = (40f * density * unit).roundToInt().coerceAtLeast(1),
            iconMarginStartPx = (10f * density * unit).roundToInt(),
            textSizeSp = (15f * minOf(unit, 1.35f)).coerceAtLeast(15f),
        )
    }

    fun computePadDiamondGridSpec(
        density: Float,
        columnWidthPx: Int,
    ): PadDiamondGridSpec? {
        if (density <= 0f || columnWidthPx <= 0) return null
        return PadDiamondGridSpec(
            containerWidthPx = columnWidthPx,
            spacingPx = (10f * density).roundToInt().coerceAtLeast(1),
            cellHeightPx = (52f * density).roundToInt().coerceAtLeast(1),
            iconSizePx = (28f * density).roundToInt().coerceAtLeast(1),
            iconMarginStartPx = (10f * density).roundToInt(),
            textSizeSp = 13f,
        )
    }

    fun computePadBannerGroupItemHeightPx(w22Px: Int): Int? =
        if (w22Px <= 0) null else (w22Px * 60f / 160f).roundToInt().coerceAtLeast(1)

    fun computePadBigBannerHeightPx(w42Px: Int, innerHeightPx: Int): Int? {
        val proportional = if (w42Px > 0) {
            (w42Px * 182.53f / 344f).roundToInt().coerceAtLeast(1)
        } else {
            0
        }
        return when {
            innerHeightPx > 0 && proportional > 0 -> minOf(innerHeightPx, proportional)
            innerHeightPx > 0 -> innerHeightPx
            proportional > 0 -> proportional
            else -> null
        }
    }

    fun computeSmallBannerPadSize(
        currentWidthPx: Int,
        currentHeightPx: Int,
        maxSlotWidthPx: Int,
    ): Pair<Int, Int>? {
        if (currentWidthPx <= maxSlotWidthPx || maxSlotWidthPx <= 0 || currentHeightPx <= 0) {
            return null
        }
        val newHeight = (currentHeightPx.toFloat() * maxSlotWidthPx / currentWidthPx)
            .roundToInt()
            .coerceAtLeast(1)
        return maxSlotWidthPx to newHeight
    }

    fun computePickerNavCenterPaddingPx(
        totalLeftWidthPx: Int,
        navDesignWidthPx: Int,
    ): Int = ((totalLeftWidthPx - navDesignWidthPx) / 2).coerceAtLeast(0)

    fun computePickerNavSearchSpec(
        density: Float,
        actionBarHeightPx: Int,
        actionBarPaddingTopPx: Int,
    ): PickerNavSearchSpec? {
        if (density <= 0f) return null
        val heightPx = (36f * density).roundToInt().coerceAtLeast(1)
        val horizontalMarginPx = (18f * density).roundToInt()
        val iconSizePx = (18f * density).roundToInt().coerceAtLeast(1)
        val iconMarginStartPx = (12f * density).roundToInt()
        val iconMarginEndPx = (6f * density).roundToInt()
        val textSizeSp = 14f
        val fallbackTop = (22f * density).roundToInt()
        val topMarginPx = computePickerNavSearchTopMarginPx(
            currentTopMarginPx = 0,
            actionBarHeightPx = actionBarHeightPx,
            actionBarPaddingTopPx = actionBarPaddingTopPx,
            searchBarHeightPx = heightPx,
            fallbackMinTopMarginPx = fallbackTop,
        ) ?: fallbackTop
        return PickerNavSearchSpec(
            heightPx = heightPx,
            topMarginPx = topMarginPx,
            horizontalMarginPx = horizontalMarginPx,
            iconSizePx = iconSizePx,
            iconMarginStartPx = iconMarginStartPx,
            iconMarginEndPx = iconMarginEndPx,
            textSizeSp = textSizeSp,
        )
    }

    fun computePickerSearchBarSpec(
        density: Float,
        actionBarHeightPx: Int,
        actionBarPaddingTopPx: Int,
    ): PickerSearchBarSpec? {
        val nav = computePickerNavSearchSpec(
            density = density,
            actionBarHeightPx = actionBarHeightPx,
            actionBarPaddingTopPx = actionBarPaddingTopPx,
        ) ?: return null
        val fallbackBottom = (10f * density).roundToInt()
        val bottomMarginPx = if (actionBarHeightPx > 0) {
            (actionBarHeightPx - nav.topMarginPx - nav.heightPx).coerceAtLeast(fallbackBottom)
        } else {
            fallbackBottom
        }
        return PickerSearchBarSpec(
            heightPx = nav.heightPx,
            topMarginPx = nav.topMarginPx,
            bottomMarginPx = bottomMarginPx,
            horizontalMarginPx = nav.horizontalMarginPx,
            iconSizePx = nav.iconSizePx,
            iconMarginStartPx = nav.iconMarginStartPx,
            iconMarginEndPx = nav.iconMarginEndPx,
            clearMarginHorizontalPx = (6f * density).roundToInt(),
            cancelSizePx = nav.heightPx,
            cancelMarginStartPx = (8f * density).roundToInt(),
            textSizeSp = nav.textSizeSp,
        )
    }

    fun computePickerSearchListSpec(density: Float): PickerSearchListSpec? {
        if (density <= 0f) return null
        return PickerSearchListSpec(
            itemMarginHorizontalPx = (12.5f * density).roundToInt(),
            innerMarginHorizontalPx = (18f * density).roundToInt(),
            rowHeightPx = (58f * density).roundToInt().coerceAtLeast(1),
            iconSizePx = (34f * density).roundToInt().coerceAtLeast(1),
            filterIconMarginStartPx = (16f * density).roundToInt(),
            filterIconMarginEndPx = (12f * density).roundToInt(),
            filterIconMarginVerticalPx = (12f * density).roundToInt(),
            itemIconMarginStartPx = (12f * density).roundToInt(),
            itemIconMarginEndPx = (10f * density).roundToInt(),
            arrowMarginStartPx = (4f * density).roundToInt(),
            arrowPaddingEndPx = (12f * density).roundToInt(),
            itemTitleTextSizeSp = 15f,
            headerMinHeightPx = (44f * density).roundToInt().coerceAtLeast(1),
            headerPaddingVerticalPx = (8f * density).roundToInt(),
            headerTitleTextSizeSp = 14f,
            dividerMarginHorizontalPx = (18f * density).roundToInt(),
        )
    }

    fun computePadFilterLayoutWidthPx(
        w42Px: Int,
        colGapPx: Int,
        parentWidthPx: Int,
        density: Float,
        isLandscape: Boolean,
        isReplace: Boolean,
    ): Int? {
        if (isReplace || w42Px <= 0 || density <= 0f) return null
        val desired = if (isLandscape) {
            w42Px * 2 + colGapPx.coerceAtLeast(0)
        } else {
            maxOf(w42Px, (360f * density).roundToInt())
        }
        return if (parentWidthPx > 0) {
            val maxAllowed = (parentWidthPx - (32f * density).roundToInt()).coerceAtLeast(w42Px)
            desired.coerceAtMost(maxAllowed)
        } else {
            desired
        }
    }
}
