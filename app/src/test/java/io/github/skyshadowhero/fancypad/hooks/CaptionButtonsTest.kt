package io.github.skyshadowhero.fancypad.hooks

import io.github.skyshadowhero.fancypad.PrefKeys
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 小窗按钮偏好解析的纯 JVM 测试。
 *
 * Hook 侧与设置页共用 [CaptionButtons]；这里锁住「空白/重复/未知 key」的行为，
 * 避免两边各自 split 出不同结果 —— 那种偏差只会在真机菜单里暴露。
 */
class CaptionButtonsTest {

    private val known = listOf(
        PrefKeys.CB_FULLSCREEN,
        PrefKeys.CB_CASTING,
        PrefKeys.CB_SPLIT_LEFT,
        PrefKeys.CB_CLOSE,
        PrefKeys.CB_FORCE_CLOSE,
    )

    @Test
    fun parseKeysTrimsBlanksAndKeepsOrder() {
        assertEquals(
            listOf(PrefKeys.CB_CLOSE, PrefKeys.CB_FORCE_CLOSE),
            CaptionButtons.parseKeys(" close , , force_close ,"),
        )
        assertEquals(emptyList<String>(), CaptionButtons.parseKeys(null))
    }

    @Test
    fun normalizeOrderDropsUnknownAndDuplicatesThenAppendsMissing() {
        val order = CaptionButtons.normalizeOrder(
            "close, unknown, force_close, close, ,split_left",
            known,
        )
        assertEquals(
            listOf(
                PrefKeys.CB_CLOSE,
                PrefKeys.CB_FORCE_CLOSE,
                PrefKeys.CB_SPLIT_LEFT,
                PrefKeys.CB_FULLSCREEN,
                PrefKeys.CB_CASTING,
            ),
            order,
        )
        assertEquals(order.size, order.distinct().size)
    }

    @Test
    fun normalizeOrderKeepsEveryKeyExactlyOnceForDefaultPref() {
        val order = CaptionButtons.normalizeOrder(
            PrefKeys.CAPTION_BUTTON_DEFAULT_ORDER,
            listOf(
                PrefKeys.CB_FULLSCREEN, PrefKeys.CB_CASTING, PrefKeys.CB_SPLIT_LEFT,
                PrefKeys.CB_SPLIT_RIGHT, PrefKeys.CB_FREEFORM, PrefKeys.CB_EXTEND_MODE,
                PrefKeys.CB_NEW_WINDOW, PrefKeys.CB_CLOSE, PrefKeys.CB_FORCE_CLOSE,
            ),
        )
        assertEquals(9, order.size)
        assertEquals(order.size, order.distinct().size)
        assertEquals(PrefKeys.CB_FORCE_CLOSE, order.last())
    }

    @Test
    fun unknownKeysSortLastWithoutDisturbingRelativeOrder() {
        val order = listOf(PrefKeys.CB_CLOSE, PrefKeys.CB_FORCE_CLOSE)
        val max = Int.MAX_VALUE
        assertEquals(0, CaptionButtons.indexOfKey(order, PrefKeys.CB_CLOSE))
        assertEquals(1, CaptionButtons.indexOfKey(order, PrefKeys.CB_FORCE_CLOSE))
        assertEquals(max, CaptionButtons.indexOfKey(order, "new_key_from_future_version"))
        assertEquals(max, CaptionButtons.indexOfKey(order, null))
    }
}
