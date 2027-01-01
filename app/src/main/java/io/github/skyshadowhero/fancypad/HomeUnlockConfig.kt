package io.github.skyshadowhero.fancypad

import android.content.Context
import android.os.Environment
import java.io.File

/**
 * 把「解锁平板负一屏」的开关状态交给桌面进程。
 *
 * 为什么不用 RemotePreferences：`com.miui.home` 是 Flutter AOT 应用，进程里
 * 没有 ART，LSPosed 的 Java 侧配置（`/data/adb/lspd/...`，root 0600）它既读不到
 * 也没有代码去读。唯一可靠的通道是文件：
 *
 * - 模块 App 往 `Android/media/<自己包名>/` 写 —— 这是应用专属的媒体目录，
 *   不需要任何存储权限；
 * - `com.miui.home` 持有 `MANAGE_EXTERNAL_STORAGE`，直接 open 就能读；
 * - native 库（`libfancypad_home_native.so`）在桌面进程启动时读它，决定要不要打补丁。
 *
 * 内容为若干 0/1 开关：`home_unlock` 控制滑出负一屏，`home_entry` 解锁桌面设置
 * 里的智能助理入口，`home_optimize` 是负一屏小部件网格优化开关；
 * `home_phone_widgets` 对应「解锁手机版小部件」，桌面 native 据此迁移手机版
 * 小部件占格/布局（4x1→2x1、2x1→1x1）；`home_shortcut_widgets` 对应
 * 「解锁快捷功能小组件」，桌面 native 据此缩放 1x1 快捷卡片图标并加圆角。
 * `home_dock_recent` 是系统桌面 Dock 最近任务数量（0..10，0 关闭），
 * `home_dock_recent_enabled` 是启用开关；都开启时桌面 native 据此改写
 * HotSeatsConstants2.recommendMaxCount。
 */
object HomeUnlockConfig {

    private const val FILE_NAME = "home_unlock.conf"

    /** 桌面侧 native 库要读的文件；写不进去时返回 null（内存目录不可用）。 */
    fun file(context: Context): File {
        val dir = runCatching {
            context.getExternalMediaDirs().firstOrNull { it != null }
        }.getOrNull() ?: File(
            Environment.getExternalStorageDirectory(),
            "Android/media/${BuildConfig.APPLICATION_ID}",
        )
        return File(dir, FILE_NAME)
    }

    /**
     * 同步开关状态；返回是否写成。
     *
     * 写失败不影响 RemotePreferences 里的设置本身，只是桌面进程读不到 ——
     * 界面上会提示「未写入」，方便用户判断要不要给桌面加存储权限。
     */
    fun write(context: Context, enabled: Boolean): Boolean =
        write(context, enabled, false, false, false, false, 3, false, false)

    /** 写入桌面进程读取的全部开关。 */
    fun write(
        context: Context,
        unlock: Boolean,
        optimize: Boolean,
        entry: Boolean,
        phoneWidgets: Boolean,
        shortcutWidgets: Boolean,
        dockRecent: Int,
        dockRecentEnabled: Boolean,
        dockWindowsStyle: Boolean,
    ): Boolean = runCatching {
        val target = file(context)
        target.parentFile?.mkdirs()
        val unlockValue = if (unlock) 1 else 0
        val optimizeValue = if (optimize) 1 else 0
        val entryValue = if (entry) 1 else 0
        val phoneWidgetsValue = if (phoneWidgets) 1 else 0
        val shortcutWidgetsValue = if (shortcutWidgets) 1 else 0
        val dockRecentValue = dockRecent.coerceIn(0, 10)
        val dockRecentEnabledValue = if (dockRecentEnabled) 1 else 0
        val dockWindowsStyleValue = if (dockWindowsStyle) 1 else 0
        target.writeText(
            buildString {
                append("home_unlock=").append(unlockValue).append('\n')
                append("home_optimize=").append(optimizeValue).append('\n')
                append("home_entry=").append(entryValue).append('\n')
                append("home_phone_widgets=").append(phoneWidgetsValue).append('\n')
                append("home_shortcut_widgets=").append(shortcutWidgetsValue).append('\n')
                append("home_dock_recent=").append(dockRecentValue).append('\n')
                append("home_dock_recent_enabled=").append(dockRecentEnabledValue).append('\n')
                append("home_dock_windows_style=").append(dockWindowsStyleValue).append('\n')
                append("# FancyPad: home_unlock=1 允许滑出负一屏；home_entry=1 解锁桌面里的负一屏入口；")
                append("home_optimize=1 优化负一屏小部件网格；home_phone_widgets=1 适配手机版小部件；")
                append("home_shortcut_widgets=1 适配快捷功能小部件。勿手改。\n")
                append("# home_dock_recent=0..10 系统桌面 Dock 最近任务数量；")
                append("home_dock_recent_enabled=1 启用 Dock 最近任务数量补丁。\n")
                append("# home_dock_windows_style=1 仅工作台模式启用全宽直角并紧贴底部的 Windows 风格底栏。\n")
            },
        )
        L.i(
            "event=home_unlock_flag_written unlock=$unlockValue optimize=$optimizeValue " +
                "entry=$entryValue phoneWidgets=$phoneWidgetsValue " +
                "shortcutWidgets=$shortcutWidgetsValue " +
                "dockRecent=$dockRecentValue " +
                "dockRecentEnabled=$dockRecentEnabledValue " +
                "dockWindowsStyle=$dockWindowsStyleValue " +
                "path=${target.absolutePath}",
        )
        true
    }.getOrElse { t ->
        L.e("event=home_unlock_flag_write_failed", t)
        false
    }
}
