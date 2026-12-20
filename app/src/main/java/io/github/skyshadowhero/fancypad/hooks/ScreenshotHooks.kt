package io.github.skyshadowhero.fancypad.hooks

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import io.github.libxposed.api.XposedInterface
import io.github.skyshadowhero.fancypad.L
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipFile

/**
 * FancyPad · 带壳截图（作用域 `com.miui.screenshot`）。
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
        const val CLS_SHELL_VIEW =
            "com.miui.gallery.editor.photo.screen.shell.ScreenShellView"
        const val CLS_EDITOR_ACTIVITY =
            "com.miui.gallery.editor.photo.screen.home.ScreenEditorActivity"

        /** 自造素材 id（20 位 long，与真机机型表里的 id 不冲突）。 */
        const val ID_LAND = 20261220000000001L
        const val ID_PORT = 20261220000000002L
        const val ID_LAND_ROT = 20261220000000003L
        const val ID_PORT_ROT = 20261220000000004L

        /** 素材根目录名：与 ShellResourceFetcher 的 RES_DIR 一致。 */
        const val RES_DIR = "shell_resource"

        /** 模块 assets 里的素材路径。 */
        const val ASSET_ROOT = "screenshot_shell"

        /** 素材版本标记：改素材时 +1，旧文件会被覆盖。 */
        const val ASSET_VERSION = "v25"

        /** 壳素材的基础版（黑色）；后盖色在拷贝时按取色器选的颜色实时上色。 */
        const val BASE_COLOR = "BK"

        val SHELL_FILES = listOf("shell.png", "shell.json", "shell.svg")

        const val ROTATE_BTN_TAG = "fancypad_shell_rotate"
    }

    @Volatile
    private var installed = false

    /** 最近一次 `initShellConfig` 记录的截图方向（true = 竖屏）。 */
    @Volatile
    private var portraitShot = false

    /** 已经铺过素材的标记（绝对路径 + 版本），避免每张图都去读 zip。 */
    @Volatile
    private var ensuredKey: String? = null

    /** 「旋转壳」当前是否旋转 180°（每个截图编辑页打开时重置为 false）。 */
    @Volatile
    private var shellRotated = false

    /** 当前编辑页的壳视图实例（ScreenShellView），旋转时用它重新生成壳。 */
    private val shellViews = CopyOnWriteArrayList<WeakReference<Any>>()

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
                        if (portraitShot) {
                            if (shellRotated) ID_PORT_ROT else ID_PORT
                        } else {
                            if (shellRotated) ID_LAND_ROT else ID_LAND
                        }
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
                    // 每打开一个截图编辑页，壳默认回到正向；壳视图实例列表也清空重建
                    shellRotated = false
                    shellViews.clear()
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

        // 4) ScreenShellView 构造：记下当前壳视图，供「旋转壳」按钮刷新
        runCatching {
            val cls = cl.loadClass(CLS_SHELL_VIEW)
            val ctor = cls.declaredConstructors.firstOrNull { it.parameterCount == 1 }
                ?: error("no 1-arg ctor")
            ctor.isAccessible = true
            module.hook(ctor)
                .setId("screenshot_shell_view_track")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        shellViews.add(WeakReference(chain.getThisObject()))
                    }
                    result
                }
            ok++
        }.onFailure { L.w("event=screenshot_shell_hook_missing target=ScreenShellView") }

        // 5) ScreenEditorActivity.initView()：在「带壳」按钮右边加一个「旋转壳」按钮
        runCatching {
            val m = cl.loadClass(CLS_EDITOR_ACTIVITY).getDeclaredMethod("initView")
            m.isAccessible = true
            module.hook(m)
                .setId("screenshot_shell_inject_rotate")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (HookPrefs.screenshotShellEnabled()) {
                            injectRotateButton(chain.getThisObject() as? Activity)
                        }
                    }.onFailure { L.w("event=screenshot_shell_inject_failed msg=${it.message}") }
                    result
                }
            ok++
        }.onFailure { L.w("event=screenshot_shell_hook_missing target=initView") }

        installed = ok > 0
        L.i("event=screenshot_shell_hooks_installed hooks=$ok")
        return installed
    }

    // ------------------------------------------------------------------ 旋转壳

    /**
     * 在截图编辑页顶部「带壳」胶囊右边注入「↻ 旋转」按钮。
     *
     * 复用「带壳」胶囊的 9-patch 背景、高度、文字颜色，位置贴在胶囊右侧（8dp 间距）。
     * 平板可以 360° 转：截图只能告诉我们横/竖，分不出正反，按钮用来切 180° 壳。
     */
    private fun injectRotateButton(activity: Activity?) {
        if (activity == null) return
        val shell = findField(activity, "mShellLayoutView")?.let { runCatching { it.get(activity) }.getOrNull() } as? ViewGroup
            ?: return
        val parent = shell.parent as? ViewGroup ?: return
        if (parent.findViewWithTag<View>(ROTATE_BTN_TAG) != null) return

        val res = activity.resources
        val btn = TextView(activity)
        btn.tag = ROTATE_BTN_TAG
        btn.text = "↻ 旋转壳"
        btn.contentDescription = "旋转壳"
        btn.gravity = Gravity.CENTER
        btn.includeFontPadding = false
        btn.textSize = 12f
        val sample = findField(activity, "mShellTextViewOn")?.let { runCatching { it.get(activity) }.getOrNull() } as? TextView
        btn.setTextColor(sample?.currentTextColor ?: 0xFFFFFFFF.toInt())
        val bg = shell.background?.constantState?.newDrawable()?.mutate()
        if (bg != null) btn.background = bg

        val shellH = shell.layoutParams?.height?.takeIf { it > 0 }
        val dimId = res.getIdentifier("screen_editor_top_shell_height", "dimen", activity.packageName)
        val h = shellH ?: if (dimId != 0) res.getDimensionPixelSize(dimId) else dp(activity, 28)
        parent.addView(btn, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, h))

        val gap = dp(activity, 8)
        val sync = {
            if (shell.visibility != View.VISIBLE) {
                btn.visibility = View.GONE
            } else {
                btn.visibility = View.VISIBLE
                btn.translationX = shell.x + shell.width + gap
                btn.translationY = shell.y + (shell.height - btn.height) / 2f
            }
        }
        shell.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> sync() }
        btn.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> sync() }
        parent.viewTreeObserver.addOnGlobalLayoutListener { sync() }
        parent.post { sync() }

        btn.setOnClickListener { toggleShellRotation() }
        L.i("event=screenshot_shell_rotate_btn_injected")
    }

    /** 切换 180° 壳并让当前编辑页重新加载壳素材。 */
    private fun toggleShellRotation() {
        shellRotated = !shellRotated
        L.i("event=screenshot_shell_rotated value=$shellRotated")
        val snapshot = shellViews.toList()
        if (snapshot.isEmpty()) return
        for (ref in snapshot) {
            val v = ref.get() ?: continue
            runCatching {
                val gen = v.javaClass.getDeclaredMethod("generateBitmap")
                gen.isAccessible = true
                gen.invoke(v)
                // 让「保存」时必定重新渲染（旋转不改变 mIsWithShell，原逻辑会认为没改过）
                val last = findField(v, "mLastShellStatus")
                val with = findField(v, "mIsWithShell")
                if (last != null && with != null) {
                    last.isAccessible = true
                    with.isAccessible = true
                    last.setBoolean(v, !with.getBoolean(v))
                }
            }.onFailure { L.w("event=screenshot_shell_rotate_reload_failed msg=${it.message}") }
        }
    }

    private fun findField(target: Any, name: String): java.lang.reflect.Field? {
        var c: Class<*>? = target.javaClass
        while (c != null) {
            runCatching {
                val f = c!!.getDeclaredField(name)
                f.isAccessible = true
                return f
            }
            c = c.superclass
        }
        return null
    }

    private fun dp(ctx: Context, v: Int): Int =
        (v * ctx.resources.displayMetrics.density + 0.5f).toInt()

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
        val device = Build.DEVICE
        if (!ScreenshotDevices.isSupported(device)) {
            L.w("event=screenshot_shell_unsupported_device device=$device")
            return
        }
        val color = HookPrefs.screenshotShellColor()
        val key = ASSET_VERSION + ":" + device + ":" + color + ":" + base.absolutePath
        if (ensuredKey == key) return
        synchronized(this) {
            if (ensuredKey == key) return
            val apkPath = module.moduleApplicationInfo.sourceDir ?: return
            ZipFile(apkPath).use { zip ->
                val dev = device.takeIf {
                    zip.getEntry("assets/$ASSET_ROOT/$it/$BASE_COLOR/land/shell.png") != null
                }
                if (dev == null) {
                    L.w("event=screenshot_shell_no_assets device=$device")
                } else {
                    copyAsset(zip, base, dev, BASE_COLOR, "land", ID_LAND, color)
                    copyAsset(zip, base, dev, BASE_COLOR, "port", ID_PORT, color)
                    copyAsset(zip, base, dev, BASE_COLOR, "land180", ID_LAND_ROT, color)
                    copyAsset(zip, base, dev, BASE_COLOR, "port180", ID_PORT_ROT, color)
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
        // 从 shell.json 读前摄保护圆（生成器写入的额外字段，Gson 的 ShellInfoBean 会忽略它们）
        var camX = 0.0
        var camY = 0.0
        var camR = 0.0
        zip.getEntry("assets/$ASSET_ROOT/$device/$color/$name/shell.json")?.let { je ->
            runCatching {
                val text = zip.getInputStream(je).use { it.readBytes().toString(Charsets.UTF_8) }
                val o = org.json.JSONObject(text)
                camX = o.optDouble("camX", 0.0)
                camY = o.optDouble("camY", 0.0)
                camR = o.optDouble("camR", 0.0)
            }
        }
        for (f in SHELL_FILES) {
            val entry = zip.getEntry("assets/$ASSET_ROOT/$device/$color/$name/$f") ?: continue
            zip.getInputStream(entry).use { input ->
                if (f == "shell.png") {
                    val raw = input.readBytes()
                    val out = runCatching { recolorPng(raw, argb, camX, camY, camR) }.getOrNull()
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
    private fun recolorPng(
        bytes: ByteArray, argb: Int,
        camX: Double = 0.0, camY: Double = 0.0, camR: Double = 0.0,
    ): ByteArray? {
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val w = bmp.width
        val h = bmp.height
        val out = bmp.copy(Bitmap.Config.ARGB_8888, true) ?: return null
        val cr = (argb shr 16) and 0xFF
        val cg = (argb shr 8) and 0xFF
        val cb = argb and 0xFF
        val row = IntArray(w)
        // 前摄不参与上色：高光和反光保持白色/灰白，只让面板外缘线和按键跟着变色。
        // 前摄位置/保护半径由 shell.json 的 camX / camY / camR 给出（横竖屏各自不同）。
        val hasCam = camR > 0.0
        val camR2 = camR * camR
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
                if (hasCam) {
                    val dcx = x - camX
                    val dcy = y - camY
                    if (dcx * dcx + dcy * dcy <= camR2) continue   // 前摄整块不动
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
