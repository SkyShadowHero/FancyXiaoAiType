package io.github.skyshadowhero.fancypad.hooks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import io.github.libxposed.api.XposedInterface
import io.github.skyshadowhero.fancypad.L
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile

/**
 * FancyPad · 截图带壳（作用域 `com.miui.screenshot`）。
 *
 * ## 为什么平板上没有「带壳」
 *
 * 截图编辑页的带壳功能（`com.miui.gallery.editor.photo.screen.shell.*`，类在截图 APK 里）
 * 会先按 `Build.DEVICE` 去一张**硬编码的机型表**（`ShellResourceFetcher.sResIdMap`）查素材 id：
 * 表里清一色是手机代号（houji=小米14、fuxi=小米13 …），平板 `uke`（小米平板 7）查不到 →
 * `hasShellRes()` 为 false → 「带壳」按钮根本不显示。
 *
 * 就算能查到 id，素材也要去云端按 id 下载（`ShellRequest`），平板没有对应资源也下不到。
 *
 * ## 这个域做什么
 *
 * 1. hook `ShellResourceFetcher.getResId()`：把机型表判定换成**模块自带的素材 id**；
 *    横屏 / 竖屏给不同 id（两份壳素材的几何不同）。
 * 2. hook `ScreenEditorViewModel.initShellConfig(boolean, boolean)`：原实现传的是
 *    `图片宽 < 图片高`（= 只给竖屏截图开带壳）；这里把第一个参数强制改成 true，
 *    同时记录截图方向供 getResId 选素材。
 * 3. hook `ShellResourceFetcher.hasShellResourceByCloudData(Context)`：过路时把
 *    模块 APK `assets/screenshot_shell/{land,port}/` 的壳素材（shell.png / shell.json /
 *    shell.svg）拷到截图 App 的 `files/shell_resource/<素材 id>/`（ShellStore 约定的目录）。
 *
 * 素材由 `tools/screenshot-shell/gen_shell.py` 按小米平板 7 的官方尺寸生成：
 * 屏幕 3200×2136（横）/ 2136×3200（竖），边框 7.2mm / 3.9mm → 98px / 53px。
 *
 * 开关：`PrefKeys.SCREENSHOT_SHELL_ENABLED`（默认关）。关掉时所有 hook 都走原逻辑。
 */
class ScreenshotHooks(private val module: XposedInterface) {

    private companion object {
        const val CLS_RES_FETCHER =
            "com.miui.gallery.editor.photo.screen.shell.res.ShellResourceFetcher"
        const val CLS_EDITOR_VM =
            "com.miui.gallery.editor.photo.scribbles.ScreenEditorViewModel"

        /** 自造素材 id（20 位 long，与真机机型表里的 id 不冲突）。 */
        const val ID_LAND = 20261220000000001L
        const val ID_PORT = 20261220000000002L

        /** 素材根目录名：与 ShellResourceFetcher 的 RES_DIR 一致。 */
        const val RES_DIR = "shell_resource"

        /** 模块 assets 里的素材路径。 */
        const val ASSET_ROOT = "screenshot_shell"

        /** 素材版本标记：改素材时 +1，旧文件会被覆盖。 */
        const val ASSET_VERSION = "v18"

        /** 壳素材的基础版（黑色）；后盖色在拷贝时按取色器选的颜色实时上色。 */
        const val BASE_COLOR = "BK"

        /** 素材目录里的回退设备（没适配的设备先用它）。 */
        const val FALLBACK_DEVICE = "uke"

        val SHELL_FILES = listOf("shell.png", "shell.json", "shell.svg")
    }

    @Volatile
    private var installed = false

    /** 最近一次 `initShellConfig` 记录的截图方向（true = 竖屏）。 */
    @Volatile
    private var portraitShot = false

    /** 已经铺过素材的标记（绝对路径 + 版本），避免每张图都去读 zip。 */
    @Volatile
    private var ensuredKey: String? = null

    fun resetInstalled() {
        installed = false
    }

    fun install(cl: ClassLoader): Boolean {
        if (installed) return true
        var ok = 0

        // 1) getResId(): 把「按机型查表」换成我们的素材 id
        runCatching {
            val m = cl.loadClass(CLS_RES_FETCHER).getDeclaredMethod("getResId")
            m.isAccessible = true
            module.hook(m)
                .setId("screenshot_shell_res_id")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    // ensuredKey != null 说明已经成功铺过素材（本设备有对应素材）
                    if (HookPrefs.screenshotShellEnabled() && ensuredKey != null) {
                        if (portraitShot) ID_PORT else ID_LAND
                    } else {
                        chain.proceed()
                    }
                }
            ok++
        }.onFailure { L.w("event=screenshot_shell_hook_missing target=getResId") }

        // 2) initShellConfig(boolean, boolean): 记录方向 + 强制允许（原来只给竖屏）
        runCatching {
            val m = cl.loadClass(CLS_EDITOR_VM).getDeclaredMethod(
                "initShellConfig",
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
            )
            m.isAccessible = true
            module.hook(m)
                .setId("screenshot_shell_init_config")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val portrait = chain.getArg(0) as? Boolean ?: false
                    portraitShot = portrait
                    if (!HookPrefs.screenshotShellEnabled()) {
                        chain.proceed()
                    } else {
                        // 原参数 = 「图片宽 < 图片高」= 只给竖屏开带壳；这里强制放行
                        chain.proceed(arrayOf<Any?>(true, chain.getArg(1)))
                    }
                }
            ok++
        }.onFailure { L.w("event=screenshot_shell_hook_missing target=initShellConfig") }

        // 3) hasShellResourceByCloudData(Context): 过路时把壳素材铺到 files/shell_resource/<id>
        runCatching {
            val m = cl.loadClass(CLS_RES_FETCHER)
                .getDeclaredMethod("hasShellResourceByCloudData", Context::class.java)
            m.isAccessible = true
            module.hook(m)
                .setId("screenshot_shell_ensure_res")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    if (HookPrefs.screenshotShellEnabled()) {
                        runCatching { ensureResources(chain.getArg(0) as Context) }
                            .onFailure { L.w("event=screenshot_shell_copy_failed msg=${it.message}") }
                    }
                    chain.proceed()
                }
            ok++
        }.onFailure { L.w("event=screenshot_shell_hook_missing target=hasShellResourceByCloudData") }

        installed = ok > 0
        L.i("event=screenshot_shell_hooks_installed hooks=$ok")
        return installed
    }

    // ------------------------------------------------------------------ 素材

    /**
     * 把模块 APK 里的壳素材拷到截图 App 的 files 目录。
     *
     * 目录结构与 ShellResourceFetcher 的约定一致：
     * `files/shell_resource/<id>/{shell.png, shell.json, shell.svg}`。
     * 已经拷过（带版本标记且文件非空）就跳过。
     */
    private fun ensureResources(ctx: Context) {
        val base = File(ctx.filesDir, RES_DIR)
        // 素材目录：assets/screenshot_shell/<Build.DEVICE>/<COLOR>/{land,port}/
        // 用黑色基础版（BK），后盖色在拷贝时按取色器的颜色实时上色。
        val device = Build.DEVICE.takeIf { !it.isNullOrEmpty() } ?: FALLBACK_DEVICE
        val color = HookPrefs.screenshotShellColor()
        val key = ASSET_VERSION + ":" + device + ":" + color + ":" + base.absolutePath
        if (ensuredKey == key) return
        synchronized(this) {
            if (ensuredKey == key) return
            val apkPath = module.moduleApplicationInfo.sourceDir ?: return
            ZipFile(apkPath).use { zip ->
                val dev = when {
                    zip.getEntry("assets/$ASSET_ROOT/$device/$BASE_COLOR/land/shell.png") != null -> device
                    zip.getEntry("assets/$ASSET_ROOT/$FALLBACK_DEVICE/$BASE_COLOR/land/shell.png") != null ->
                        FALLBACK_DEVICE
                    else -> null
                }
                if (dev == null) {
                    L.w("event=screenshot_shell_no_assets device=$device")
                } else {
                    copyAsset(zip, base, dev, BASE_COLOR, "land", ID_LAND, color)
                    copyAsset(zip, base, dev, BASE_COLOR, "port", ID_PORT, color)
                    ensuredKey = key
                    L.i("event=screenshot_shell_assets_ready device=$device color=0x${Integer.toHexString(color)} src=$dev")
                }
            }
        }
    }

    private fun copyAsset(
        zip: ZipFile, base: File, device: String, color: String,
        name: String, id: Long, argb: Int,
    ) {
        val dir = File(base, id.toString())
        val marker = File(dir, ".asset_version")
        val png = File(dir, "shell.png")
        val json = File(dir, "shell.json")
        // 版本 + 颜色 + 素材 CRC 都一致才跳过：改色、换素材、升版本都会触发重写
        val crcPng = zip.getEntry("assets/$ASSET_ROOT/$device/$color/$name/shell.png")?.crc ?: 0L
        val crcJson = zip.getEntry("assets/$ASSET_ROOT/$device/$color/$name/shell.json")?.crc ?: 0L
        val want = ASSET_VERSION + ":" + Integer.toHexString(argb) + ":" + crcPng + ":" + crcJson
        if (marker.isFile && marker.readText() == want && png.length() > 0 && json.length() > 0) {
            return
        }
        dir.mkdirs()
        for (f in SHELL_FILES) {
            val entry = zip.getEntry("assets/$ASSET_ROOT/$device/$color/$name/$f") ?: continue
            zip.getInputStream(entry).use { input ->
                if (f == "shell.png") {
                    val raw = input.readBytes()
                    val out = runCatching { recolorPng(raw, argb) }.getOrNull()
                    if (out != null) {
                        File(dir, f).outputStream().use { it.write(out) }
                    } else {
                        File(dir, f).outputStream().use { it.write(raw) }
                    }
                } else {
                    File(dir, f).outputStream().use { output -> input.copyTo(output) }
                }
            }
        }
        marker.writeText(want)
        L.i("event=screenshot_shell_assets_copied dir=${dir.absolutePath} color=0x${Integer.toHexString(argb)}")
    }

    /**
     * 把壳图里「非黑」的部分（外缘线、侧边按键的亮灰像素）按用户选的 ARGB 重新上色。
     *
     * 基础壳是黑版：面板/玻璃亮度 ~13-17（保持黑），外缘线 ~101、按键 46-88（上色），
     * 高光（>210）不动。亮度比例 = lum / 103（外缘线亮度为基准），所以白色外壳
     * 会得到白边 + 灰阶按键，彩色外壳同理。
     */
    private fun recolorPng(bytes: ByteArray, argb: Int): ByteArray? {
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val w = bmp.width
        val h = bmp.height
        val out = bmp.copy(Bitmap.Config.ARGB_8888, true) ?: return null
        val cr = (argb shr 16) and 0xFF
        val cg = (argb shr 8) and 0xFF
        val cb = argb and 0xFF
        val row = IntArray(w)
        // 前摄不参与上色：高光和反光保持白色/灰白，只让面板外缘线和按键跟着变色。
        // 横屏壳：机身左边 = KEY_PROTRUDE(10)，前摄在机身水平正中、上边框（94px）中线。
        val camCx = 10.0 + (w - 10) / 2.0
        val camCy = 10.0 + 47.0
        val camR = 28.0
        for (y in 0 until h) {
            out.getPixels(row, 0, w, 0, y, w, 1)
            var changed = false
            for (x in 0 until w) {
                val p = row[x]
                val a = (p ushr 24) and 0xFF
                if (a == 0) continue
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                if (w > h) {
                    val dcx = x - camCx
                    val dcy = y - camCy
                    if (dcx * dcx + dcy * dcy <= camR * camR) continue   // 前摄整块不动
                }
                val lum = (r + g + b) / 3
                if (lum < 30 || lum > 210) continue    // 面板/玻璃 与 高光 不动
                val f = lum / 103f
                val nr = (cr * f).toInt().coerceIn(0, 255)
                val ng = (cg * f).toInt().coerceIn(0, 255)
                val nb = (cb * f).toInt().coerceIn(0, 255)
                row[x] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
                changed = true
            }
            if (changed) out.setPixels(row, 0, w, 0, y, w, 1)
        }
        val bos = ByteArrayOutputStream()
        out.compress(Bitmap.CompressFormat.PNG, 100, bos)
        bmp.recycle()
        out.recycle()
        return bos.toByteArray()
    }
}
