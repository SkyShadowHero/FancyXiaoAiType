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
 * 内容固定为 `home_unlock=1` / `home_unlock=0`，多一行说明方便人工排查。
 */
object HomeUnlockConfig {

    private const val FILE_NAME = "home_unlock.conf"

    /** 桌面侧 native 库要读的文件；写不进去时返回 null（内存目录不可用）。 */
    fun file(context: Context): File? {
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
    fun write(context: Context, enabled: Boolean): Boolean = runCatching {
        val target = file(context) ?: return false
        target.parentFile?.mkdirs()
        val value = if (enabled) 1 else 0
        target.writeText(
            buildString {
                append("home_unlock=").append(value).append('\n')
                append("# FancyPad: 1 = 允许平板桌面滑出负一屏；由模块开关生成，勿手改。\n")
            },
        )
        L.i("event=home_unlock_flag_written value=$value path=${target.absolutePath}")
        true
    }.getOrElse { t ->
        L.e("event=home_unlock_flag_write_failed", t)
        false
    }
}
