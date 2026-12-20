package io.github.skyshadowhero.fancypad.hooks

import android.os.Build

/**
 * FancyPad · 带壳截图支持的小米平板设备表（Build.DEVICE → 机型名）。
 *
 * 收录小米平板 5 / 6 / 7 / 8 / 9 系列（含 Pro、Pro 5G、Pro 12.4、Max 14、
 * S Pro 12.4、Ultra、S Pro 12.5、9 Pro、9 Pro Max 等）与 Redmi 平板全系
 * （Pad / Pad SE / Pad SE 8.7 / Pad Pro / Pad 2 / Pad 2 9.7 / Pad 2 Pro / K Pad / K Pad 2）。
 * 不在表里的设备：设置页开关置灰不可点，hook 也不会铺素材。
 *
 * 同一台「壳几何」可能对应多个代号（如 uke / muyu / yupei / piano 的
 * 机身与屏幕完全一致），素材生成见 tools/screenshot-shell/gen_shell.py。
 */
object ScreenshotDevices {

    /** 设备代号（Build.DEVICE）→ 展示用机型名。 */
    val SUPPORTED: Map<String, String> = linkedMapOf(
        // ---- 小米平板 5 系列 ----
        "nabu" to "小米平板 5",
        "elish" to "小米平板 5 Pro",
        "enuma" to "小米平板 5 Pro 5G",
        "dagu" to "小米平板 5 Pro 12.4",
        // ---- 小米平板 6 系列 ----
        "pipa" to "小米平板 6",
        "liuqin" to "小米平板 6 Pro",
        "yudi" to "小米平板 6 Max 14",
        "sheng" to "小米平板 6S Pro 12.4",
        // ---- 小米平板 7 系列 ----
        "uke" to "小米平板 7",
        "muyu" to "小米平板 7 Pro",
        "jinghu" to "小米平板 7 Ultra",
        "violin" to "小米平板 7S Pro 12.5",
        // ---- 小米平板 8 / 9 系列（yupei 为 8 与 9 共用代号） ----
        "yupei" to "小米平板 8 / 9",
        "piano" to "小米平板 8 Pro",
        "shuntian" to "小米平板 9 Pro",
        "yingtian" to "小米平板 9 Pro Max",
        // ---- Redmi 平板 ----
        "yunluo" to "红米 Pad",
        "xun" to "红米 Pad SE",
        "flare" to "红米 Pad SE 8.7",
        "spark" to "红米 Pad SE 8.7 4G",
        "dizi" to "红米 Pad Pro",
        "ruan" to "红米 Pad Pro 5G",
        "taiko" to "红米 Pad 2",
        "koto" to "红米 Pad 2 4G",
        "guitar" to "红米 Pad 2 9.7 / 2 SE",
        "erhu" to "红米 Pad 2 9.7 4G / 2 SE 4G",
        "flute" to "红米 Pad 2 Pro",
        "organ" to "红米 Pad 2 Pro 5G",
        "turner" to "红米 K Pad",
        "yili" to "红米 K Pad 2",
    )

    fun isSupported(device: String? = Build.DEVICE): Boolean =
        device != null && SUPPORTED.containsKey(device)

    fun displayName(device: String? = Build.DEVICE): String? =
        device?.let { SUPPORTED[it] }
}
