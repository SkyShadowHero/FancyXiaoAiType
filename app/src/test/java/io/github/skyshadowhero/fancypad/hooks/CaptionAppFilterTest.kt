package io.github.skyshadowhero.fancypad.hooks

import io.github.skyshadowhero.fancypad.PrefKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 「始终显示新窗口」白/黑名单判定：空名单语义是契约，必须锁住。 */
class CaptionAppFilterTest {

    @Test
    fun defaultModeIsWhitelist() {
        assertTrue(PrefKeys.CAPTION_NEW_WINDOW_WHITELIST_DEFAULT)
    }

    @Test
    fun parsePackagesAcceptsNewlinesAndCommasAndDeduplicates() {
        assertEquals(
            listOf("com.a", "com.b"),
            CaptionAppFilter.parsePackages("com.a,\n com.b ,,com.a\n"),
        )
        assertEquals(emptyList<String>(), CaptionAppFilter.parsePackages(null))
    }

    @Test
    fun emptyWhitelistAllowsNobody() {
        assertFalse(CaptionAppFilter.allowed(true, "", "com.a"))
        assertFalse(CaptionAppFilter.allowed(true, " , \n ", null))
    }

    @Test
    fun whitelistAllowsOnlyListedPackages() {
        assertTrue(CaptionAppFilter.allowed(true, "com.a\ncom.b", "com.b"))
        assertFalse(CaptionAppFilter.allowed(true, "com.a\ncom.b", "com.c"))
        assertFalse(CaptionAppFilter.allowed(true, "com.a", null))
    }

    @Test
    fun blacklistExcludesOnlyListedPackages() {
        assertTrue(CaptionAppFilter.allowed(false, "", "com.a"))
        assertTrue(CaptionAppFilter.allowed(false, "com.a", "com.b"))
        assertFalse(CaptionAppFilter.allowed(false, "com.a,com.b", "com.b"))
        // 拿不到包名时不能误伤：黑名单按「不排除」处理
        assertTrue(CaptionAppFilter.allowed(false, "com.a", null))
    }
}
