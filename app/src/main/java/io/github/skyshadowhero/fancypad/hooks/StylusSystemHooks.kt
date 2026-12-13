package io.github.skyshadowhero.fancypad.hooks

import io.github.skyshadowhero.fancypad.*

import android.content.ComponentName
import android.view.inputmethod.InputMethodInfo
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import org.json.JSONArray
import org.json.JSONObject
import java.lang.reflect.Field

/**
 * FancyPad · 随手写 —— **system_server 侧**的「声明」（触控笔手写 / stylus handwriting）。
 *
 * 「随手写」不是输入法里那个手写键盘，而是 AOSP Android 14+ 的触控笔手写：
 * 笔直接在输入框上写字、笔迹转文字上屏。HyperOS 4 / Android 17 的实测链路：
 *
 * ```
 * App: View.isStylusHandwritingAvailable()
 *        └─ InputMethodManager.isStylusHandwritingAvailableAsUser()      (binder)
 * system_server: InputMethodManagerService.isStylusHandwritingAvailableAsUser()
 *        ├─ isStylusHandwritingEnabled()                    ← 总闸 Secure: stylus_handwriting_enabled
 *        └─ InputMethodBindingController.getSupportsStylusHandwriting()   ← ★本文件的第一道 hook
 * ```
 *
 * 小爱输入法过不去的原因很具体：它的 `res/xml/method.xml` 里没有
 * `android:supportsStylusHandwriting="true"`，于是 `InputMethodInfo` 的该标志为 false，
 * `onImeConnected()` 又把它同步进 `InputMethodBindingController`，系统就认定「当前输入法不支持」。
 * 后果不止"笔没反应"，而是**两条**：
 *
 * 1. `HandwritingConfigManager.updateHandwritingState()` 会把总闸
 *    `stylus_handwriting_enabled` **主动写回 0** —— 用户打开随手写也存不住；
 * 2. MIUI 设置页/安全中心会认为「当前输入法不支持」，弹提示并把输入法切给支持的那个
 *    （谁真正执行切换见下）。
 *
 * 这里做两件事，把上面两条一起掐掉：
 *
 * - hook `InputMethodInfo.supportsStylusHandwriting()`：包名命中时返回 true。
 *   它是「写回 0」的判定源，也是 `onImeConnected` 同步值的来源；
 * - hook `InputMethodBindingController.getSupportsStylusHandwriting()`：当前绑定的输入法是小爱时
 *   返回 true。这是 `IMMS.startStylusHandwriting()` 里的硬闸，直接放开就不依赖
 *   `onImeConnected` 的时机（该布尔值只在 onImeConnected 同步一次 —— 只改前者往往不生效）。
 *
 * ## 「打开随手写被切到搜狗」的真正执行者
 *
 * 不在 system_server，而在**安全中心**：`com.miui.securitycore` 的
 * `MiuiHandwritingSettingsFragment.p(boolean)` 直接改写
 * `Settings.Secure.default_input_method` 为「已启用且声明支持随手写的第一个输入法」。
 * 它在改写**之前**会问 `getCurrentInputMethodInfo().supportsStylusHandwriting()` ——
 * 所以只要那个进程里这个答案也是 true，它自己就早退了。
 * 因此 [installForSecurityCenter] 会把同一个声明 hook 也装进安全中心进程（作用域里要有它）。
 *
 * ## 声明开关的启用顺序
 *
 * 这两个 hook 默认关闭；使用时必须先在模块里显式打开白名单声明，再去 MIUI 设置页打开
 * 随手写。顺序反过来时，小爱会被标为不支持，系统开关无法打开。
 *
 * 笔迹要不要真的处理、由哪个引擎识别，是 [StylusImeHooks] 的事，由「随手写（触控笔手写）」控制。
 */
class StylusSystemHooks(private val module: XposedModule) {

    @Volatile
    private var installed = false

    /** parcel 侧「让小爱声明支持随手写」是否已经成功改过一次（只用于日志去重）。 */
    @Volatile
    private var parcelForced = false

    /** 热重载后重新安装用：放掉幂等守卫（含安全中心进程那个）。 */
    fun resetInstalled() {
        installed = false
        securityCenterInstalled = false
    }


    /** 安全中心进程单独一个幂等位（那个进程只装声明）。 */
    @Volatile
    private var securityCenterInstalled = false

    /**
     * system_server（作用域 `system`）：声明两道闸。
     *
     * @return true = 至少一道装上了；false = 都没装上，可以重试。
     */
    fun install(cl: ClassLoader): Boolean {
        if (installed) return true
        val imi = hookInputMethodInfo(cl)
        val bc = hookBindingController(cl)
        val pageConfig = hookHandwritingAppConfig(cl)
        val parcel = hookInputMethodInfoParcel(cl)
        installed = imi || bc || pageConfig || parcel
        return installed
    }

    /**
     * 安全中心（作用域 `com.miui.securitycore`）：只要声明。
     *
     * 这里没有 `InputMethodBindingController`（那是 system_server 的类）。
     * 装它的目的见类注释：让 `p()` 的第一行判断对小爱返回 true，它就不改写 `default_input_method` 了。
     *
     * @return true = 装上了；false = `InputMethodInfo` 还没就绪，可以重试。
     */
    fun installForSecurityCenter(cl: ClassLoader): Boolean {
        if (securityCenterInstalled) return true
        securityCenterInstalled = hookInputMethodInfo(cl)
        return securityCenterInstalled
    }

    /**
     * `android.view.inputmethod.InputMethodInfo.supportsStylusHandwriting()`。
     *
     * MIUI 与 AOSP 共同的判定源，小爱为 false 的根因就在这里。改成 true 之后
     * `onImeConnected()` 会把 true 同步进 binding controller，`HandwritingConfigManager`
     * 也不会再把总闸写回 0。
     *
     * @return 是否装上（类/方法缺失时返回 false，调用方可重试）。
     */
    private fun hookInputMethodInfo(cl: ClassLoader): Boolean {
        return try {
            val cls = cl.loadClass("android.view.inputmethod.InputMethodInfo")
            val getter = cls.getDeclaredMethod("supportsStylusHandwriting")
            module.hook(getter)
                .setId("stylus_imi_supports")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    if (!HookPrefs.stylusWhitelist(module)) {
                        chain.proceed()
                    } else {
                        // getPackageName() 是 InputMethodInfo 的公开 API，直接强转即可
                        val pkg = (chain.thisObject as? InputMethodInfo)?.packageName
                        if (pkg == TARGET_PACKAGE) true else chain.proceed()
                    }
                }
            L.i("event=stylus_hook_imi_installed")
            true
        } catch (t: Throwable) {
            L.e("event=stylus_hook_imi_failed", t)
            false
        }
    }

    /**
     * `com.android.server.inputmethod.InputMethodBindingController.getSupportsStylusHandwriting()`。
     *
     * 包私有方法（`boolean getSupportsStylusHandwriting()`），必须 `setAccessible`。
     * 当前绑定输入法从小米的字段 `mCurrentBoundInputMethod` 读 —— 低频调用
     * （App 侧 `isStylusHandwritingAvailable()` 有 PropertyInvalidatedCache，不是每次移动都调），
     * 所以直接反射读字段即可，不做额外缓存。
     */
    private fun hookBindingController(cl: ClassLoader): Boolean {
        return try {
            val cls = cl.loadClass(CLS_BINDING_CONTROLLER)
            val getter = cls.getDeclaredMethod("getSupportsStylusHandwriting")
                .apply { isAccessible = true }
            val boundField: Field = cls.getDeclaredField("mCurrentBoundInputMethod")
                .apply { isAccessible = true }
            module.hook(getter)
                .setId("stylus_bc_supports")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    if (!HookPrefs.stylusWhitelist(module)) {
                        chain.proceed()
                    } else {
                        val bound = runCatching {
                            boundField.get(chain.thisObject) as? ComponentName
                        }.getOrNull()
                        if (bound?.packageName == TARGET_PACKAGE) true else chain.proceed()
                    }
                }
            L.i("event=stylus_hook_binding_controller_installed")
            true
        } catch (t: Throwable) {
            L.e("event=stylus_hook_binding_controller_failed", t)
            false
        }
    }

    /**
     * `HandwritingConfigManager.getHandwritingAppConfig(packageName)`：MIUI 的「手写页面配置」。
     *
     * 链路（真机取证）：这个方法的返回值由 `MiuiInputManagerService.getHandwritingAppConfig()`
     * 下发给 app 进程，`HandwritingInitiatorStubImpl.onViewAttachedToWindow()` 按
     * `packageName / activityName / idResourceName / className` 匹配后直接：
     *
     * ```
     * view.setAutoHandwritingEnabled(cfg)
     * view.setForceDisableHandwriting(!cfg)
     * ```

     * 配置里 `autoHandwritingEnabled=false` 的条目（小米钱包、计算器、keep 验证码页 …）
     * 会把手写入口整页关死；这就是「必须把目标应用加进作用域、再用应用侧 hook 改回来」
     * 的根因。
     *
     * 这里在**下发前**把 false 条目过滤掉：app 侧不再收到「强制关闭」，
     * 保持默认手写能力，也就不需要逐应用加作用域。`true` 的条目（MIUI 自己加白的，
     * 例如 QQ 浏览器搜索框）原样保留，避免一刀切把原本能写的地方也弄坏。
     */
    private fun hookHandwritingAppConfig(cl: ClassLoader): Boolean {
        return try {
            val cls = cl.loadClass(CLS_HANDWRITING_CONFIG_MANAGER)
            val getter = cls.getDeclaredMethod("getHandwritingAppConfig", String::class.java)
                .apply { isAccessible = true }
            module.hook(getter)
                .setId("stylus_page_config")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val raw = chain.proceed() as? String
                    if (!HookPrefs.stylusEnabled(module) || raw.isNullOrEmpty()) {
                        raw
                    } else {
                        filterForceDisabledEntries(raw)
                    }
                }
            L.i("event=stylus_hook_page_config_installed")
            true
        } catch (t: Throwable) {
            // 类/方法缺失不是致命问题：应用侧兜底仍然生效。
            L.w("event=stylus_hook_page_config_unavailable msg=${t.message}")
            false
        }
    }

    /**
     * `InputMethodInfo.writeToParcel()`：让**所有 app 进程**看到小爱声明支持随手写。
     *
     * 为什么必须动 parcel：`supportsStylusHandwriting()` 在 app 进程里读的是
     * `mSupportsStylusHandwriting` 这个字段（由 system_server 序列化下发），
     * 而不是回到 system_server 问一次。只 hook system_server 的 getter 时，
     * WebView（Chromium）在 **app 进程**里执行 `k6.o()` 仍然拿到 false：
     *
     * ```
     * k6.o(context):
     *   stylus_handwriting_enabled == 1
     *   && InputMethodInfo.supportsStylusHandwriting()   ← 这里在 app 进程读字段
     * ```
     *
     * 于是它退回 `ta0`（什么都不做），WebView 就永远写不了。搜狗之所以"不用 root 也能写"，
     * 就是因为它在 `method.xml` 里声明了 `supportsStylusHandwriting="true"`，
     * 系统下发的字段天生是 true，Chromium 会走自己的 `k6` 路径。
     *
     * 这里在 system_server 序列化前把该字段改成 true，等价于让小爱"声明"支持；
     * 只改我们自己输入法，且受 [HookPrefs.stylusWhitelist] 总闸控制。
     */
    private fun hookInputMethodInfoParcel(cl: ClassLoader): Boolean {
        return try {
            val cls = cl.loadClass("android.view.inputmethod.InputMethodInfo")
            val field = cls.getDeclaredField("mSupportsStylusHandwriting")
                .apply { isAccessible = true }
            val write = cls.getDeclaredMethod(
                "writeToParcel",
                android.os.Parcel::class.java,
                Int::class.javaPrimitiveType,
            )
            module.hook(write)
                .setId("stylus_imi_parcel")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    if (HookPrefs.stylusWhitelist(module)) {
                        val info = chain.thisObject as? InputMethodInfo
                        if (info?.packageName == TARGET_PACKAGE) {
                            runCatching { field.setBoolean(info, true) }
                                .onSuccess {
                                    if (!parcelForced) {
                                        parcelForced = true
                                        L.i("event=stylus_imi_parcel_forced pkg=$TARGET_PACKAGE")
                                    }
                                }
                                .onFailure { L.sampled("stylus_imi_parcel_set_failed", limit = 3) {
                                    "event=stylus_imi_parcel_set_failed msg=${it.message}"
                                } }
                        }
                    }
                    chain.proceed()
                }
            L.i("event=stylus_hook_imi_parcel_installed")
            true
        } catch (t: Throwable) {
            L.w("event=stylus_hook_imi_parcel_unavailable msg=${t.message}")
            false
        }
    }

    /**
     * 从一条 app 级手写配置里删掉 `autoHandwritingEnabled=false` 的条目。
     *
     * 输入/输出都是 `HandwritingConfigManager` 的原始格式：
     * `{"packageName": "...", "enabledViewConfigList": [{"activityName": ..., "config": [...]}], ...}`。
     * 解析失败原样返回 —— 宁可不改，也不能把手写配置弄坏。
     */
    internal fun filterForceDisabledEntries(raw: String): String {
        val app = runCatching { JSONObject(raw) }.getOrNull() ?: return raw
        val list = app.optJSONArray("enabledViewConfigList") ?: return raw
        var changed = false
        val kept = JSONArray()
        for (i in 0 until list.length()) {
            val entry = list.optJSONObject(i) ?: continue
            val configs = entry.optJSONArray("config") ?: continue
            val keptConfigs = JSONArray()
            for (j in 0 until configs.length()) {
                val cfg = configs.optJSONObject(j) ?: continue
                if (cfg.has("autoHandwritingEnabled") && !cfg.optBoolean("autoHandwritingEnabled", true)) {
                    changed = true
                } else {
                    keptConfigs.put(cfg)
                }
            }
            if (keptConfigs.length() == 0) {
                changed = true
            } else {
                runCatching { entry.put("config", keptConfigs) }
                kept.put(entry)
            }
        }
        if (!changed) return raw
        app.put("enabledViewConfigList", kept)
        return app.toString()
    }

    private companion object {
        const val CLS_BINDING_CONTROLLER =
            "com.android.server.inputmethod.InputMethodBindingController"

        const val CLS_HANDWRITING_CONFIG_MANAGER =
            "com.miui.server.input.stylus.handwriting.HandwritingConfigManager"

        /** 目标输入法包名。 */
        const val TARGET_PACKAGE = "com.xiaomi.type"
    }
}
