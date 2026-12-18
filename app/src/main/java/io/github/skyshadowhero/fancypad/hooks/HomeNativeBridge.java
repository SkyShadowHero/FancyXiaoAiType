package io.github.skyshadowhero.fancypad.hooks;

/**
 * 桌面进程侧 native 库（libfancypad_home_native.so）的 Java 入口。
 *
 * 桌面是 Flutter AOT：负一屏逻辑都在 libapp.so 里，需要 native 补丁。但 native 库在
 * 进程早期（模块 onPackageReady）就被加载，此时 Flutter 引擎的 libhyper_os_flutter.so
 * 可能还没映射；等 Launcher 的 onCreate/onResume 时引擎肯定已经加载完，通知 native
 * 装 GOT hook 并打一次补丁。纯事件驱动，不轮询。
 */
public final class HomeNativeBridge {
    private HomeNativeBridge() {}

    public static native void onHomeReady();
}
