package io.github.skyshadowhero.fancypad.hooks

import android.os.Bundle
import io.github.libxposed.api.XposedInterface
import io.github.skyshadowhero.fancypad.L

/**
 * 系统桌面（com.miui.home）的轻量生命周期 hook。
 *
 * 只做一件事：Launcher 启动完成时通知 native 库去给 libapp.so 打负一屏补丁、
 * 并给 Flutter 引擎库装冷页回收保护 hook。native 库在模块 onPackageReady 时
 * 已经 System.loadLibrary 加载，但那时 Flutter 引擎库可能还没映射，所以用
 * Activity 生命周期事件作为「引擎已就绪」的信号，避免在 native 里轮询 maps。
 */
class HomeHooks(private val module: XposedInterface) {

    @Volatile
    private var installed = false

    fun resetInstalled() { installed = false }

    fun install(cl: ClassLoader): Boolean {
        if (installed) return true
        var ok = 0
        runCatching {
            val cls = cl.loadClass("com.miui.home.launcher.Launcher")
            val onCreate = cls.getDeclaredMethod("onCreate", Bundle::class.java)
            module.hook(onCreate)
                .setId("home_launcher_on_create")
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching { HomeNativeBridge.onHomeReady() }
                        .onFailure { L.e("event=home_native_notify_failed target=onCreate", it) }
                    result
                }
            ok++
            runCatching {
                val onResume = cls.getDeclaredMethod("onResume")
                module.hook(onResume)
                    .setId("home_launcher_on_resume")
                    .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                    .intercept { chain ->
                        val result = chain.proceed()
                        runCatching { HomeNativeBridge.onHomeReady() }
                            .onFailure { L.e("event=home_native_notify_failed target=onResume", it) }
                        result
                    }
                ok++
            }.onFailure { L.w("event=home_hook_missing target=Launcher#onResume") }
            L.i("event=home_hooks_installed hooks=$ok")
        }.onFailure { L.e("event=home_hooks_failed", it) }
        installed = ok > 0
        return installed
    }
}
