package io.github.skyshadowhero.fancypad.hooks

import io.github.skyshadowhero.fancypad.hooks.AppVaultLogic.SheetKind
import io.github.skyshadowhero.fancypad.hooks.AppVaultLogic.SpanCommitAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppVaultLogicTest {

    @Test
    fun computeGridSpec_defaultMinMaxAndPortraitClamping() {
        // Default 100% on landscape tablet (shortEdge=1600, available=2560, edgePadding=20)
        val defaultSpec = AppVaultLogic.computeGridSpec(1600, 2560, 20, 100f)
        assertNotNull(defaultSpec)
        assertEquals(0.45f, defaultSpec!!.ratio, 0.0001f)
        assertEquals(720, defaultSpec.contentWidth)
        assertEquals(170, defaultSpec.cellSize)

        // Min 50% (clamped below 50%)
        val minSpec = AppVaultLogic.computeGridSpec(1600, 2560, 20, 20f)
        assertNotNull(minSpec)
        assertEquals(0.225f, minSpec!!.ratio, 0.0001f)
        assertEquals(360, minSpec.contentWidth)
        assertEquals(80, minSpec.cellSize)

        // Max 200% (clamped above 200%)
        val maxSpec = AppVaultLogic.computeGridSpec(1600, 2560, 20, 250f)
        assertNotNull(maxSpec)
        assertEquals(0.90f, maxSpec!!.ratio, 0.0001f)
        assertEquals(1440, maxSpec.contentWidth)
        assertEquals(350, maxSpec.cellSize)

        // Portrait clamping to 95% of available width
        val clampedSpec = AppVaultLogic.computeGridSpec(1600, 1000, 20, 200f)
        assertNotNull(clampedSpec)
        assertEquals(950, clampedSpec!!.contentWidth)
        assertEquals(228, clampedSpec.cellSize)

        // Zero / negative guards
        assertNull(AppVaultLogic.computeGridSpec(0, 1000, 20, 100f))
        assertNull(AppVaultLogic.computeGridSpec(-100, 1000, 20, 100f))
        assertNull(AppVaultLogic.computeGridSpec(1000, 0, 20, 100f))
        assertNull(AppVaultLogic.computeGridSpec(1000, -50, 20, 100f))
    }

    @Test
    fun shouldInflateSpanOnBind_respectsPickerStateAndOpenSource() {
        assertFalse(AppVaultLogic.shouldInflateSpanOnBind(pickerActive = true, pickerOpenSource = 0))
        assertFalse(AppVaultLogic.shouldInflateSpanOnBind(pickerActive = true, pickerOpenSource = 1))
        assertFalse(AppVaultLogic.shouldInflateSpanOnBind(pickerActive = true, pickerOpenSource = 2))
        assertFalse(AppVaultLogic.shouldInflateSpanOnBind(pickerActive = false, pickerOpenSource = 2))
        assertTrue(AppVaultLogic.shouldInflateSpanOnBind(pickerActive = false, pickerOpenSource = 0))
        assertTrue(AppVaultLogic.shouldInflateSpanOnBind(pickerActive = false, pickerOpenSource = 1))
    }

    @Test
    fun resolveCommitSpanAction_mapsDestination() {
        assertEquals(SpanCommitAction.RESTORE_CONFIG_SPAN, AppVaultLogic.resolveCommitSpanAction(1))
        assertEquals(SpanCommitAction.RESTORE_HOST_SPAN, AppVaultLogic.resolveCommitSpanAction(2))
        assertEquals(SpanCommitAction.NONE, AppVaultLogic.resolveCommitSpanAction(0))
        assertEquals(SpanCommitAction.NONE, AppVaultLogic.resolveCommitSpanAction(99))
    }

    @Test
    fun resolveReplaceSpanAction_mapsOpenSource() {
        assertEquals(SpanCommitAction.RESTORE_CONFIG_SPAN, AppVaultLogic.resolveReplaceSpanAction(1))
        assertEquals(SpanCommitAction.RESTORE_HOST_SPAN, AppVaultLogic.resolveReplaceSpanAction(0))
        assertEquals(SpanCommitAction.RESTORE_HOST_SPAN, AppVaultLogic.resolveReplaceSpanAction(2))
    }

    @Test
    fun computeRestoredSpan_validatesRange() {
        assertEquals(1 to 1, AppVaultLogic.computeRestoredSpan(1, 1))
        assertEquals(4 to 4, AppVaultLogic.computeRestoredSpan(4, 4))
        assertEquals(2 to 3, AppVaultLogic.computeRestoredSpan(2, 3))
        assertNull(AppVaultLogic.computeRestoredSpan(8, 4))
        assertNull(AppVaultLogic.computeRestoredSpan(4, 5))
        assertNull(AppVaultLogic.computeRestoredSpan(0, 2))
        assertNull(AppVaultLogic.computeRestoredSpan(2, 0))
        assertNull(AppVaultLogic.computeRestoredSpan(-1, 2))
    }

    @Test
    fun computeDesktopSpan_halves4x1And2x1AndKeepsHostSpan() {
        // 4x1 / 2x1 在平板上没有被宿主减半，桌面端需要各缩一半。
        assertEquals(2 to 1, AppVaultLogic.computeDesktopSpan(4, 1, 4, 1))
        assertEquals(1 to 1, AppVaultLogic.computeDesktopSpan(2, 1, 2, 1))
        // 宿主已经减半的规格保持 host span。
        assertEquals(1 to 1, AppVaultLogic.computeDesktopSpan(2, 2, 1, 1))
        assertEquals(2 to 1, AppVaultLogic.computeDesktopSpan(4, 2, 2, 1))
        assertEquals(1 to 2, AppVaultLogic.computeDesktopSpan(1, 2, 1, 2))
        assertEquals(2 to 2, AppVaultLogic.computeDesktopSpan(4, 4, 2, 2))
        assertEquals(4 to 2, AppVaultLogic.computeDesktopSpan(8, 4, 4, 2))
        // 缺失 host span 时回退到 config span。
        assertEquals(1 to 1, AppVaultLogic.computeDesktopSpan(1, 1, 0, 0))
        assertNull(AppVaultLogic.computeDesktopSpan(0, 0, 0, 0))
    }

    @Test
    fun shouldSyncDesktopConfigSpan_onlyWhenAspectRatioUnchanged() {
        // 快捷功能 / 手机 2x2 缩成桌面 1x1：比例不变，可同步 configSpan。
        assertTrue(AppVaultLogic.shouldSyncDesktopConfigSpan(2, 2, 1, 1))
        assertTrue(AppVaultLogic.shouldSyncDesktopConfigSpan(4, 2, 2, 1))
        assertTrue(AppVaultLogic.shouldSyncDesktopConfigSpan(8, 4, 4, 2))
        // 4x1→2x1、2x1→1x1 比例改变，configSpan 必须保留原值。
        assertFalse(AppVaultLogic.shouldSyncDesktopConfigSpan(4, 1, 2, 1))
        assertFalse(AppVaultLogic.shouldSyncDesktopConfigSpan(2, 1, 1, 1))
        assertFalse(AppVaultLogic.shouldSyncDesktopConfigSpan(2, 3, 1, 2))
        assertFalse(AppVaultLogic.shouldSyncDesktopConfigSpan(4, 3, 2, 2))
        assertFalse(AppVaultLogic.shouldSyncDesktopConfigSpan(0, 2, 1, 1))
    }

    @Test
    fun classifySheetKind_classifiesActivities() {
        assertEquals(SheetKind.OVERLAY_OR_UNKNOWN, AppVaultLogic.classifySheetKind(null))
        assertEquals(SheetKind.OVERLAY_OR_UNKNOWN, AppVaultLogic.classifySheetKind(""))
        assertEquals(SheetKind.OVERLAY_OR_UNKNOWN, AppVaultLogic.classifySheetKind("   "))
        assertEquals(SheetKind.PICKER, AppVaultLogic.classifySheetKind("com.miui.personalassistant.PickerHomeActivity"))
        assertEquals(SheetKind.EDIT_OR_SETTINGS, AppVaultLogic.classifySheetKind("com.miui.personalassistant.PickerReplaceWidgetActivity"))
        assertEquals(SheetKind.EDIT_OR_SETTINGS, AppVaultLogic.classifySheetKind("com.miui.personalassistant.EditAppWidgetActivity"))
        assertEquals(SheetKind.EDIT_OR_SETTINGS, AppVaultLogic.classifySheetKind("com.miui.personalassistant.SettingActivity"))
        assertEquals(SheetKind.EDIT_OR_SETTINGS, AppVaultLogic.classifySheetKind("com.miui.personalassistant.ConfigActivity"))
        assertEquals(SheetKind.EDIT_OR_SETTINGS, AppVaultLogic.classifySheetKind("com.miui.personalassistant.AssistantActivity"))
        assertEquals(SheetKind.OTHER, AppVaultLogic.classifySheetKind("com.example.MainActivity"))
    }

    @Test
    fun shouldWidenSheet_falseOnlyForOther() {
        assertTrue(AppVaultLogic.shouldWidenSheet(SheetKind.PICKER))
        assertTrue(AppVaultLogic.shouldWidenSheet(SheetKind.EDIT_OR_SETTINGS))
        assertTrue(AppVaultLogic.shouldWidenSheet(SheetKind.OVERLAY_OR_UNKNOWN))
        assertFalse(AppVaultLogic.shouldWidenSheet(SheetKind.OTHER))
    }

    @Test
    fun shouldFitSettingsSheetHeight_respectsKindAndPickerActive() {
        assertFalse(AppVaultLogic.shouldFitSettingsSheetHeight(SheetKind.PICKER, pickerActive = false))
        assertFalse(AppVaultLogic.shouldFitSettingsSheetHeight(SheetKind.PICKER, pickerActive = true))
        assertTrue(AppVaultLogic.shouldFitSettingsSheetHeight(SheetKind.EDIT_OR_SETTINGS, pickerActive = false))
        assertTrue(AppVaultLogic.shouldFitSettingsSheetHeight(SheetKind.EDIT_OR_SETTINGS, pickerActive = true))
        assertTrue(AppVaultLogic.shouldFitSettingsSheetHeight(SheetKind.OVERLAY_OR_UNKNOWN, pickerActive = false))
        assertFalse(AppVaultLogic.shouldFitSettingsSheetHeight(SheetKind.OVERLAY_OR_UNKNOWN, pickerActive = true))
        assertFalse(AppVaultLogic.shouldFitSettingsSheetHeight(SheetKind.OTHER, pickerActive = false))
    }

    @Test
    fun isPhoneFloatingWidth_checksToleranceAndPositivity() {
        assertTrue(AppVaultLogic.isPhoneFloatingWidth(1000, 1000))
        assertTrue(AppVaultLogic.isPhoneFloatingWidth(1004, 1000))
        assertTrue(AppVaultLogic.isPhoneFloatingWidth(996, 1000))
        assertFalse(AppVaultLogic.isPhoneFloatingWidth(1005, 1000))
        assertFalse(AppVaultLogic.isPhoneFloatingWidth(0, 1000))
        assertFalse(AppVaultLogic.isPhoneFloatingWidth(1000, 0))
    }

    @Test
    fun computeSheetWidth_clampsToMaxAndReturnsNullWhenWider() {
        assertEquals(800, AppVaultLogic.computeSheetWidth(currentWidthPx = 400, targetWidthPx = 800, screenWidthPx = 1000))
        // Clamped to 92% of 1000 = 920
        assertEquals(920, AppVaultLogic.computeSheetWidth(currentWidthPx = 400, targetWidthPx = 1200, screenWidthPx = 1000))
        // Already wider than target
        assertNull(AppVaultLogic.computeSheetWidth(currentWidthPx = 920, targetWidthPx = 1200, screenWidthPx = 1000))
        assertNull(AppVaultLogic.computeSheetWidth(currentWidthPx = 850, targetWidthPx = 800, screenWidthPx = 1000))
        // Invalid inputs
        assertNull(AppVaultLogic.computeSheetWidth(currentWidthPx = 400, targetWidthPx = 0, screenWidthPx = 1000))
        assertNull(AppVaultLogic.computeSheetWidth(currentWidthPx = 400, targetWidthPx = 800, screenWidthPx = 0))
    }

    @Test
    fun computeSettingsSheetHeightRatio_returnsSmallerValidRatio() {
        val ratio = AppVaultLogic.computeSettingsSheetHeightRatio(currentRatio = 0.9f, contentHeightPx = 600, screenHeightPx = 1000)
        assertNotNull(ratio)
        assertEquals(0.6f, ratio!!, 0.0001f)

        // currentRatio <= target
        assertNull(AppVaultLogic.computeSettingsSheetHeightRatio(currentRatio = 0.5f, contentHeightPx = 600, screenHeightPx = 1000))
        assertNull(AppVaultLogic.computeSettingsSheetHeightRatio(currentRatio = 0.6f, contentHeightPx = 600, screenHeightPx = 1000))
        // Out of 0.1..0.98 range
        assertNull(AppVaultLogic.computeSettingsSheetHeightRatio(currentRatio = 0.9f, contentHeightPx = 50, screenHeightPx = 1000))
        assertNull(AppVaultLogic.computeSettingsSheetHeightRatio(currentRatio = 0.99f, contentHeightPx = 990, screenHeightPx = 1000))
        // Invalid inputs
        assertNull(AppVaultLogic.computeSettingsSheetHeightRatio(currentRatio = 0.9f, contentHeightPx = 0, screenHeightPx = 1000))
        assertNull(AppVaultLogic.computeSettingsSheetHeightRatio(currentRatio = 0.9f, contentHeightPx = 600, screenHeightPx = 0))
    }

    @Test
    fun computeHalfPreviewSize_roundsAndGuardsInvalid() {
        assertEquals(50 to 100, AppVaultLogic.computeHalfPreviewSize(100, 200))
        assertEquals(51 to 1, AppVaultLogic.computeHalfPreviewSize(101, 1))
        assertNull(AppVaultLogic.computeHalfPreviewSize(0, 100))
        assertNull(AppVaultLogic.computeHalfPreviewSize(100, 0))
        assertNull(AppVaultLogic.computeHalfPreviewSize(-10, 100))
    }

    @Test
    fun resolveShortcutRowSpan_clampsToAtLeastOne() {
        assertEquals(1, AppVaultLogic.resolveShortcutRowSpan(1))
        assertEquals(2, AppVaultLogic.resolveShortcutRowSpan(2))
        assertEquals(1, AppVaultLogic.resolveShortcutRowSpan(0))
        assertEquals(1, AppVaultLogic.resolveShortcutRowSpan(-3))
    }

    @Test
    fun normalizeTabletSmallestWidthDp_mapsHoleBucketsToCanonicalTablet() {
        // Violin tablet trapped in sw845dp
        assertEquals(761, AppVaultLogic.normalizeTabletSmallestWidthDp(854))

        // Hole bucket boundaries
        for (swDp in listOf(600, 678, 696, 710, 741, 760, 845, 887, 926, 999)) {
            assertEquals("Expected $swDp -> 761", 761, AppVaultLogic.normalizeTabletSmallestWidthDp(swDp))
        }

        // Valid tablet buckets -> null
        for (swDp in listOf(679, 711, 761, 888, 1000)) {
            assertNull("Expected $swDp -> null", AppVaultLogic.normalizeTabletSmallestWidthDp(swDp))
        }

        // Phones (< 600dp) -> null
        for (swDp in listOf(392, 411, 599)) {
            assertNull("Expected $swDp -> null", AppVaultLogic.normalizeTabletSmallestWidthDp(swDp))
        }
    }

    @Test
    fun clampPickerDensityScale_clampsToPhysicalScreenAndGuardsInvalid() {
        // Violin 2136x3200 @ 2.5f: maxLand = 3200 / (2.5 * 1150) ≈ 1.11304f
        val expectedMax = 3200f / (2.5f * 1150f)
        assertEquals(
            expectedMax,
            AppVaultLogic.clampPickerDensityScale(1.25f, 2.5f, 2136, 3200),
            0.0001f,
        )
        assertEquals(
            1.069f,
            AppVaultLogic.clampPickerDensityScale(1.069f, 2.5f, 2136, 3200),
            0.0001f,
        )
        assertEquals(
            1.0f,
            AppVaultLogic.clampPickerDensityScale(1.0f, 2.5f, 2136, 3200),
            0.0001f,
        )

        // Zero / negative density or edges -> returns original scaleFactor
        assertEquals(1.25f, AppVaultLogic.clampPickerDensityScale(1.25f, 0f, 2136, 3200), 0.0001f)
        assertEquals(1.25f, AppVaultLogic.clampPickerDensityScale(1.25f, -2.5f, 2136, 3200), 0.0001f)
        assertEquals(1.25f, AppVaultLogic.clampPickerDensityScale(1.25f, 2.5f, 0, 3200), 0.0001f)
        assertEquals(1.25f, AppVaultLogic.clampPickerDensityScale(1.25f, 2.5f, -2136, 3200), 0.0001f)
        assertEquals(1.25f, AppVaultLogic.clampPickerDensityScale(1.25f, 2.5f, 2136, 0), 0.0001f)
        assertEquals(1.25f, AppVaultLogic.clampPickerDensityScale(1.25f, 2.5f, 2136, -3200), 0.0001f)
    }

    @Test
    fun computePickerNavSearchTopMarginPx_alignsWithActionBarAndIsIdempotent() {
        // sw761dp @ 2.5f: actionBarH=177, padTop=31, searchH=110 -> center=104, top=49
        // When fallbackMinTopMarginPx=50, target coerces up to 50.
        assertEquals(
            50,
            AppVaultLogic.computePickerNavSearchTopMarginPx(
                currentTopMarginPx = 10,
                actionBarHeightPx = 177,
                actionBarPaddingTopPx = 31,
                searchBarHeightPx = 110,
                fallbackMinTopMarginPx = 50,
            ),
        )
        // With fallbackMinTopMarginPx=40, exact action-bar centering returns 49.
        assertEquals(
            49,
            AppVaultLogic.computePickerNavSearchTopMarginPx(
                currentTopMarginPx = 10,
                actionBarHeightPx = 177,
                actionBarPaddingTopPx = 31,
                searchBarHeightPx = 110,
                fallbackMinTopMarginPx = 40,
            ),
        )
        // Already sufficient margin -> null
        assertNull(
            AppVaultLogic.computePickerNavSearchTopMarginPx(
                currentTopMarginPx = 50,
                actionBarHeightPx = 177,
                actionBarPaddingTopPx = 31,
                searchBarHeightPx = 110,
                fallbackMinTopMarginPx = 40,
            ),
        )
        // Missing action bar dimens -> falls back to fallbackMinTopMarginPx
        assertEquals(
            50,
            AppVaultLogic.computePickerNavSearchTopMarginPx(
                currentTopMarginPx = 10,
                actionBarHeightPx = 0,
                actionBarPaddingTopPx = 0,
                searchBarHeightPx = 110,
                fallbackMinTopMarginPx = 50,
            ),
        )
    }

    @Test
    fun shouldSpanFullRowInPadGrid_checksServiceDirectAndPhoneFullRowTypes() {
        assertTrue(AppVaultLogic.shouldSpanFullRowInPadGrid(isServiceDirectFragment = true, layoutFitEnabled = false, itemViewType = null))
        assertTrue(AppVaultLogic.shouldSpanFullRowInPadGrid(isServiceDirectFragment = false, layoutFitEnabled = true, itemViewType = 1002))
        assertFalse(AppVaultLogic.shouldSpanFullRowInPadGrid(isServiceDirectFragment = false, layoutFitEnabled = true, itemViewType = 36))
        assertTrue(AppVaultLogic.shouldSpanFullRowInPadGrid(isServiceDirectFragment = false, layoutFitEnabled = true, itemViewType = 38))
        assertTrue(AppVaultLogic.shouldSpanFullRowInPadGrid(isServiceDirectFragment = false, layoutFitEnabled = true, itemViewType = 35))
        assertTrue(AppVaultLogic.shouldSpanFullRowInPadGrid(isServiceDirectFragment = false, layoutFitEnabled = true, itemViewType = 34))
        assertFalse(AppVaultLogic.shouldSpanFullRowInPadGrid(isServiceDirectFragment = false, layoutFitEnabled = false, itemViewType = 1002))
        assertFalse(AppVaultLogic.shouldSpanFullRowInPadGrid(isServiceDirectFragment = false, layoutFitEnabled = true, itemViewType = 1))
        assertFalse(AppVaultLogic.shouldSpanFullRowInPadGrid(isServiceDirectFragment = false, layoutFitEnabled = true, itemViewType = 102))
    }

    @Test
    fun normalizePadCardPreviewSize_fixesAllDistortedStyles() {
        // 4x1 (originStyle=3) stretched to 246x112dp (664x302px)
        val norm4x1 = AppVaultLogic.normalizePadCardPreviewSize(3, 664, 302)
        assertNotNull(norm4x1)
        assertEquals(664, norm4x1!!.first)
        assertEquals(116, norm4x1.second)
        assertNull(AppVaultLogic.normalizePadCardPreviewSize(3, 664, 116))

        // 4x4 (originStyle=4) edit oversize 282dp (761px) -> 246dp (664px)
        assertEquals(
            664 to 664,
            AppVaultLogic.normalizePadCardPreviewSize(4, 761, 761, ref42WidthPx = 664, isEdit = true),
        )
        assertNull(AppVaultLogic.normalizePadCardPreviewSize(4, 761, 761, ref42WidthPx = 664, isEdit = false))
        assertNull(AppVaultLogic.normalizePadCardPreviewSize(4, 664, 664, ref42WidthPx = 664, isEdit = true))

        // 1x2 (originStyle=5) blown up to 112x246dp (302x664px) -> 48x112dp (128x302px)
        assertEquals(
            128 to 302,
            AppVaultLogic.normalizePadCardPreviewSize(5, 302, 664, ref22Px = 302),
        )
        assertNull(AppVaultLogic.normalizePadCardPreviewSize(5, 128, 302, ref22Px = 302))

        // 2x1 (originStyle=6) blown up to 246x112dp (664x302px) -> 112x42dp (302x113px)
        assertEquals(
            302 to 113,
            AppVaultLogic.normalizePadCardPreviewSize(6, 664, 302, ref22Px = 302),
        )
        assertNull(AppVaultLogic.normalizePadCardPreviewSize(6, 302, 113, ref22Px = 302))

        // 2x3 / SuitCard (originStyle=7) stretched to 112x246dp (302x664px)
        val norm2x3 = AppVaultLogic.normalizePadCardPreviewSize(7, 302, 664)
        assertNotNull(norm2x3)
        assertEquals(302, norm2x3!!.first)
        assertEquals(491, norm2x3.second)
        assertNull(AppVaultLogic.normalizePadCardPreviewSize(7, 302, 491))

        // 1x1 (originStyle=9) 60dp (162px) -> 42dp (113px)
        assertEquals(
            113 to 113,
            AppVaultLogic.normalizePadCardPreviewSize(9, 162, 162, ref22Px = 302),
        )
        assertNull(AppVaultLogic.normalizePadCardPreviewSize(9, 113, 113, ref22Px = 302))

        // Unchanged 2x2 / 4x2 / invalid inputs
        assertNull(AppVaultLogic.normalizePadCardPreviewSize(1, 302, 302))
        assertNull(AppVaultLogic.normalizePadCardPreviewSize(2, 664, 302))
        assertNull(AppVaultLogic.normalizePadCardPreviewSize(3, 0, 302))
        assertNull(AppVaultLogic.normalizePadCardPreviewSize(7, 302, 0))
    }

    @Test
    fun computePadNestedCardSize_returnsCanonicalTabletSizes() {
        val w22 = 302
        val w42 = 664
        assertEquals(302 to 302, AppVaultLogic.computePadNestedCardSize(1, w22, w42))
        assertEquals(664 to 302, AppVaultLogic.computePadNestedCardSize(2, w22, w42))
        assertEquals(664 to 116, AppVaultLogic.computePadNestedCardSize(3, w22, w42))
        assertEquals(664 to 664, AppVaultLogic.computePadNestedCardSize(4, w22, w42))
        assertEquals(128 to 302, AppVaultLogic.computePadNestedCardSize(5, w22, w42))
        assertEquals(302 to 113, AppVaultLogic.computePadNestedCardSize(6, w22, w42))
        assertEquals(302 to 491, AppVaultLogic.computePadNestedCardSize(7, w22, w42))
        assertEquals(113 to 113, AppVaultLogic.computePadNestedCardSize(9, w22, w42))
        assertNull(AppVaultLogic.computePadNestedCardSize(99, w22, w42))
        assertNull(AppVaultLogic.computePadNestedCardSize(1, 0, w42))
        assertNull(AppVaultLogic.computePadNestedCardSize(1, w22, 0))
    }

    @Test
    fun padDiamondAndBannerHelpers_computeExpectedValues() {
        val spec = AppVaultLogic.computePadDiamondGridSpec(density = 2.5f, columnWidthPx = 664)
        assertNotNull(spec)
        assertEquals(664, spec!!.containerWidthPx)
        assertEquals(25, spec.spacingPx)
        assertEquals(130, spec.cellHeightPx)
        assertEquals(70, spec.iconSizePx)
        assertEquals(25, spec.iconMarginStartPx)
        assertEquals(13f, spec.textSizeSp, 0.001f)
        assertNull(AppVaultLogic.computePadDiamondGridSpec(density = 0f, columnWidthPx = 664))
        assertNull(AppVaultLogic.computePadDiamondGridSpec(density = 2.5f, columnWidthPx = 0))

        assertEquals(113, AppVaultLogic.computePadBannerGroupItemHeightPx(302))
        assertNull(AppVaultLogic.computePadBannerGroupItemHeightPx(0))

        assertEquals(335, AppVaultLogic.computePadBigBannerHeightPx(w42Px = 664, innerHeightPx = 335))
        assertEquals(352, AppVaultLogic.computePadBigBannerHeightPx(w42Px = 664, innerHeightPx = 500))
        assertEquals(352, AppVaultLogic.computePadBigBannerHeightPx(w42Px = 664, innerHeightPx = 0))
        assertNull(AppVaultLogic.computePadBigBannerHeightPx(w42Px = 0, innerHeightPx = 0))
    }

    @Test
    fun computeSmallBannerPadSize_clampsToSlotWidth() {
        val fitted = AppVaultLogic.computeSmallBannerPadSize(currentWidthPx = 454, currentHeightPx = 432, maxSlotWidthPx = 302)
        assertNotNull(fitted)
        assertEquals(302, fitted!!.first)
        assertEquals(287, fitted.second)
        assertNull(AppVaultLogic.computeSmallBannerPadSize(currentWidthPx = 300, currentHeightPx = 280, maxSlotWidthPx = 302))
        assertNull(AppVaultLogic.computeSmallBannerPadSize(currentWidthPx = 454, currentHeightPx = 0, maxSlotWidthPx = 302))
    }

    @Test
    fun computePickerNavCenterPaddingAndSearchSpec_computesCompactCenteredValues() {
        // Total left width 862, design width 729 -> symmetric padding 66px
        assertEquals(66, AppVaultLogic.computePickerNavCenterPaddingPx(862, 729))
        assertEquals(0, AppVaultLogic.computePickerNavCenterPaddingPx(700, 729))

        val spec = AppVaultLogic.computePickerNavSearchSpec(density = 2.5f, actionBarHeightPx = 177, actionBarPaddingTopPx = 31)
        assertNotNull(spec)
        assertEquals(90, spec!!.heightPx)
        assertEquals(45, spec.horizontalMarginPx)
        assertEquals(45, spec.iconSizePx)
        assertEquals(30, spec.iconMarginStartPx)
        assertEquals(15, spec.iconMarginEndPx)
        assertEquals(14f, spec.textSizeSp, 0.001f)
        assertEquals(59, spec.topMarginPx)

        assertNull(AppVaultLogic.computePickerNavSearchSpec(density = 0f, actionBarHeightPx = 177, actionBarPaddingTopPx = 31))
    }

    @Test
    fun computePickerSearchBarSpec_alignsVerticallyWithNavSearchAndActionBar() {
        val bar = AppVaultLogic.computePickerSearchBarSpec(
            density = 2.699f,
            actionBarHeightPx = 191,
            actionBarPaddingTopPx = 32,
        )
        assertNotNull(bar)
        assertEquals(97, bar!!.heightPx)
        assertEquals(63, bar.topMarginPx)
        assertEquals(31, bar.bottomMarginPx)
        assertEquals(191, bar.topMarginPx + bar.heightPx + bar.bottomMarginPx)
        assertEquals(49, bar.horizontalMarginPx)
        assertEquals(49, bar.iconSizePx)
        assertEquals(32, bar.iconMarginStartPx)
        assertEquals(16, bar.iconMarginEndPx)
        assertEquals(16, bar.clearMarginHorizontalPx)
        assertEquals(97, bar.cancelSizePx)
        assertEquals(22, bar.cancelMarginStartPx)
        assertEquals(14f, bar.textSizeSp, 0.001f)

        val fallback = AppVaultLogic.computePickerSearchBarSpec(
            density = 2.5f,
            actionBarHeightPx = 0,
            actionBarPaddingTopPx = 0,
        )
        assertNotNull(fallback)
        assertEquals(25, fallback!!.bottomMarginPx)

        assertNull(AppVaultLogic.computePickerSearchBarSpec(0f, 191, 32))
    }

    @Test
    fun computePickerSearchListSpec_computesSymmetricCompactValues() {
        val spec = AppVaultLogic.computePickerSearchListSpec(2.699f)
        assertNotNull(spec)
        assertEquals(34, spec!!.itemMarginHorizontalPx)
        assertEquals(49, spec.innerMarginHorizontalPx)
        assertEquals(157, spec.rowHeightPx)
        assertEquals(92, spec.iconSizePx)
        assertEquals(43, spec.filterIconMarginStartPx)
        assertEquals(32, spec.filterIconMarginEndPx)
        assertEquals(32, spec.filterIconMarginVerticalPx)
        assertEquals(32, spec.itemIconMarginStartPx)
        assertEquals(27, spec.itemIconMarginEndPx)
        assertEquals(11, spec.arrowMarginStartPx)
        assertEquals(32, spec.arrowPaddingEndPx)
        assertEquals(15f, spec.itemTitleTextSizeSp, 0.001f)
        assertEquals(119, spec.headerMinHeightPx)
        assertEquals(22, spec.headerPaddingVerticalPx)
        assertEquals(14f, spec.headerTitleTextSizeSp, 0.001f)
        assertEquals(49, spec.dividerMarginHorizontalPx)

        assertNull(AppVaultLogic.computePickerSearchListSpec(0f))
    }

    @Test
    fun computePadFilterLayoutWidthPx_widensAcrossColumnsAndClampsSafely() {
        // Landscape: 2 * 664 + 60 = 1388px, fits inside 1786px parent
        assertEquals(
            1388,
            AppVaultLogic.computePadFilterLayoutWidthPx(
                w42Px = 664,
                colGapPx = 60,
                parentWidthPx = 1786,
                density = 2.699f,
                isLandscape = true,
                isReplace = false,
            ),
        )
        // Landscape clamped by narrower parent (1200 - round(32 * 2.5) = 1120)
        assertEquals(
            1120,
            AppVaultLogic.computePadFilterLayoutWidthPx(
                w42Px = 664,
                colGapPx = 60,
                parentWidthPx = 1200,
                density = 2.5f,
                isLandscape = true,
                isReplace = false,
            ),
        )
        // Portrait widens from 246dp (664px) to 360dp (972px)
        assertEquals(
            972,
            AppVaultLogic.computePadFilterLayoutWidthPx(
                w42Px = 664,
                colGapPx = 60,
                parentWidthPx = 1500,
                density = 2.699f,
                isLandscape = false,
                isReplace = false,
            ),
        )
        // Replace mode & invalid inputs return null
        assertNull(AppVaultLogic.computePadFilterLayoutWidthPx(664, 60, 1786, 2.699f, true, true))
        assertNull(AppVaultLogic.computePadFilterLayoutWidthPx(0, 60, 1786, 2.699f, true, false))
        assertNull(AppVaultLogic.computePadFilterLayoutWidthPx(664, 60, 1786, 0f, true, false))
    }

    @Test
    fun shouldUsePhoneCardTransformer_onlyOnPadWithPhoneWidgetsAndCards() {
        assertTrue(AppVaultLogic.shouldUsePhoneCardTransformer(true, true, 10))
        assertFalse(AppVaultLogic.shouldUsePhoneCardTransformer(true, false, 10))
        assertFalse(AppVaultLogic.shouldUsePhoneCardTransformer(false, true, 10))
        assertFalse(AppVaultLogic.shouldUsePhoneCardTransformer(true, true, 0))
    }

    @Test
    fun computePhoneRecommendCardWidthPx_capsAtPhoneCardWidth() {
        // 662dp 内容区，440dpi(2.75)：卡片宽度取手机原宽 344dp，不铺满整栏
        assertEquals(
            946,
            AppVaultLogic.computePhoneRecommendCardWidthPx(2.75f, 1820),
        )
        // 内容区可用宽度小于 344dp 时跟随内容区收缩（1000 - 2*12dp = 934px）
        assertEquals(934, AppVaultLogic.computePhoneRecommendCardWidthPx(2.75f, 1000))
        // 极窄内容区仍保底 200dp
        assertEquals(550, AppVaultLogic.computePhoneRecommendCardWidthPx(2.75f, 300))
        assertEquals(0, AppVaultLogic.computePhoneRecommendCardWidthPx(0f, 1820))
        assertEquals(0, AppVaultLogic.computePhoneRecommendCardWidthPx(2.75f, 0))
    }

    @Test
    fun computePhoneDiamondGridSpec_scalesPhoneProportionsAndClampsText() {
        val spec = AppVaultLogic.computePhoneDiamondGridSpec(2.75f, 1754)!!
        assertEquals(1754, spec.containerWidthPx)
        assertEquals(122, spec.spacingPx)
        assertEquals(306, spec.cellHeightPx)
        assertEquals(204, spec.iconSizePx)
        assertEquals(51, spec.iconMarginStartPx)
        assertEquals(20.25f, spec.textSizeSp, 0.001f)
        // 不超过手机尺寸时按 1 倍兜底
        val small = AppVaultLogic.computePhoneDiamondGridSpec(2.75f, 500)!!
        assertEquals(15f, small.textSizeSp, 0.001f)
        assertEquals(66, small.spacingPx)
        assertNull(AppVaultLogic.computePhoneDiamondGridSpec(0f, 1754))
        assertNull(AppVaultLogic.computePhoneDiamondGridSpec(2.75f, 0))
    }
}
