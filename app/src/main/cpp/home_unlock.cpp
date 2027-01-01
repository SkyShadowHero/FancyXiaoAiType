// com.miui.home「平板端负一屏优化 / 解锁平板负一屏」运行时补丁。
//
// 桌面是 Flutter 应用：Java 层没有负一屏逻辑，业务全在 libapp.so 的 Dart AOT
// 里，所以只能改内存里的机器码。本库由 LSPosed 的 HyperOS Runtime native 模块
// 机制加载（META-INF/xposed/native_init.list 登记 + 调用 native_init），改的是
// 系统桌面 8.01.03 里两组判定。补丁不再依赖固定偏移，而是在 libapp.so 的可执行段
// 里按指令特征扫描（已覆盖 8.01.03.330 / 338 / 343 / 1029 / 1036 等版本），
// 并直接从命中的 tbnz 解码出跳转目标，版本更新后偏移变化也能自动适配：
//
// ── 一、滑出负一屏（home_unlock=1，旧功能，保持兼容）────────────────────
//
//   0x1b41588  AssistantSwipeController.canInterceptTouch+0x760
//              `tbnz w1,#4,+0x54`（DeviceConfig[0xeb] 的 isPad 位）→ `B 0x1b415dc`
//              即 isPad 时也走「返回 true」那条路。
//   0x1406004  OverlayGetxController._findActiveController+0xb8 守卫 A 的拒绝分支
//              → `B 0x1406038`（0x1400000D），跳过拒绝。
//   0x14060a0  同一函数守卫 B 的拒绝分支 → `B 0x14060d4`（0x1400000D）。
//
// ── 二、解锁桌面设置里的「智能助理设置」（home_optimize=1）──────────────
//
// 现象：平板上的桌面设置（Flutter `SettingsPage`）完全没有「智能助理 / 负一屏 /
// 选择负一屏 / 智能助理设置」这几项，手机上有。根因是 Dart 里的
// `_SettingsPageState._isSupportPA()`（0x1e3f060）一上来就判平板：
//
//   1e3f0a8: ldur  w1, [x0, #0x17]        ; DeviceTypeManager.isPad（getter 0xa44d6c）
//   1e3f0ac: add   x1, x1, x28, lsl #32   ; 还原压缩指针
//   1e3f0b0: tbnz  w1, #4, 0x1e3f0bc      ; isPad==false（bit4=1）才继续；平板直接……
//   1e3f0b4: add   x0, x22, #0x30         ; ……返回 false（x22+0x20=true, x22+0x30=false）
//   1e3f0b8: b     0x1bd5c88              ; Dart ExitFrame
//   1e3f0bc: ...                           ; 非平板路径：再看 DeviceTypeManager[0x23]、
//                                          ; isRTL、ApplicationConfig.isAssistantInstalled()
//
// `_personalAssistantSettingsCanBeResolved()`（0x1e3ef24）同样先调 `_isSupportPA()`，
// 依据它还决定解析 `pa://settings` 还是 `pa://common_settings`。`loadData()`
// （0x1e3e210）把这两个结果写进 SettingsPage 的 Rx 状态，用来决定是否构建
// `preference_switch_personal_assistant` / `preference_swipe_page` /
// `preference_open_personal_assistant` 这几项。所以只要把 isPad 这道闸放行，
// 让平板走和手机一样的判定即可 —— 其余检查（PA 是否安装/可解析）保持原样，
// 没装智能助理的机器不会凭空多出坏入口。
//
// 补丁：把 `1e3f0b0` 的 `tbnz w1,#4,0x1e3f0bc`（0x37200061）改成无条件
// `b 0x1e3f0bc`（0x14000003）——只改 4 字节，1 条指令，不新增 hook。
//
// 每个特征都匹配同一函数内多组指令（含字段/跳转偏移通配），并要求在可执行段内
// 唯一命中；命中后再校验目标指令确为条件分支，才写入补丁。
//
// ── 补丁持久化（事件驱动，不轮询）────────────────────────────────────────
//
// 桌面引擎库 libhyper_os_flutter.so 的 `ReleaseApkAndSoColdMmapPages` 会在熄屏/
// 闲置后对 base.apk（libapp.so 直接映射在其中）的冷页调用 `madvise(MADV_DONTNEED)`。
// 我们写补丁时 mprotect(RWX) 产生的私有 COW 页被 DONTNEED 丢弃后会退回文件里的
// 原指令 —— 表现就是「熄屏/闲置一段时间后负一屏失效，重启桌面恢复」。
//
// 现在不做任何定时轮询：
//   1. 进程早期 native_init / 构造时立即尝试打补丁并给引擎库装 GOT hook；
//   2. Launcher 的 onCreate/onResume 通过 JNI 通知 native（引擎库此时肯定已加载），
//      再尝试装 hook / 打补丁；
//   3. 引擎库 GOT 里的 madvise / munmap / mmap / mprotect / dlopen /
//      android_dlopen_ext 被替换成我们的转发函数：
//        - libapp.so 还没映射时，dlopen/mmap/mprotect 返回后立刻再找一次并打补丁；
//        - madvise(MADV_DONTNEED) / munmap 的范围覆盖补丁页时，把补丁页从范围里
//          挖掉、只对剩余区间调用真实系统调用，补丁页的 COW 永远不会被丢弃。
// 全部由加载/回收事件触发，没有 usleep 轮询。
//
// ── 开关与失败策略 ───────────────────────────────────────────────────────
//
// 开关状态由模块 App 写出的文件给出（桌面进程读不到 LSPosed 的 RemotePreferences）：
//   /sdcard/Android/media/io.github.skyshadowhero.fancypad/home_unlock.conf
// 内容：
//   home_unlock=1    允许平板滑出负一屏（上面三处）
//   home_entry=1     解锁桌面「智能助理设置」等入口（上面一处）
//   home_optimize=1  平板端负一屏优化（智能助理 Hook 使用，桌面侧保留兼容读取）
//   home_phone_widgets=1   「解锁手机版小部件」：桌面手机版 4x1/2x1 小部件占格与比例适配
//   home_shortcut_widgets=1 「解锁快捷功能小组件」：1x1 快捷卡片图标缩放与圆角
//   home_dock_recent=0..10  系统桌面 Dock 右侧最近任务数量（0 关闭，默认 3）
// 各开关独立；缺省/读不到都按关处理。旧文件只写 `home_unlock=1` 时照旧只打三处。
//
// ── 三、桌面已存在小部件占格迁移（home_phone_widgets=1）────────────────
// 只处理 MAML 手机版小部件（itemType=19）：
//   widgetConfigSpan=4x1 -> span=2x1；widgetConfigSpan=2x1 -> span=1x1，
//   保持 widgetConfigSpan 不变以维持小部件比例/样式。普通 2x1 小部件、
//   小部件堆叠容器（itemType=1003）与 AppWidget（itemType=4）不缩格。
// 另对已存在、占位 1x1 但配置 2x2 的服务卡片同步 configSpan=1x1。
//
// ── 四、Dock 最近任务数量（home_dock_recent=0..10）────────────────────
// 参考 KeiHome（https://github.com/hosizoraru/KeiHome ，Apache-2.0）的
// HotSeatsConstants2.recommendMaxCount 方案：在 libapp.so 中按
// HotSeatsConstants2.recommendMaxCount 的指令特征定位函数入口，改成直接返回
// 配置的数量（0 隐藏最近应用）。0..10 超出范围忽略并回到默认 3。
//
// 定位 libapp.so 也改用特征匹配：只认映射开头为 AArch64 ELF 头、且可执行段里
// 能命中上述特征的映射。任何一步失败都只跳过对应补丁，绝不把无关函数改坏。
//
// 所有写入先 mprotect 成 RWX，写完刷指令缓存（__builtin___clear_cache）再还原
// R-X，并读回校验。
//
// ## 怎么找 libapp.so
//
// 桌面引擎不是用 dlopen 加载 libapp.so 的：它把 base.apk 里那段未压缩的 ELF
// 直接 mmap 成几块（/proc/self/maps 里只看到 base.apk 的偏移，名字里没有
// libapp.so），所以 dl_iterate_phdr 找不到它。这里：
//
//   1. 先按传统 dlopen 情况找一遍（通用）；
//   2. 找不到就扫 /proc/self/maps，找出「映射开头是 AArch64 ELF 头」且在
//      base.apk 里、可执行段包含补丁特征的 ELF（即 libapp.so）。
//
// 开关读取：LSPosed 的 RemotePreferences 存在 /data/adb/lspd（root 0644），
// 这个进程读不到；模块 App 往 /sdcard/Android/media/<自己包名>/ 写文件不需要
// 权限，com.miui.home 又拿到了 MANAGE_EXTERNAL_STORAGE，可以直接读。

#include <android/log.h>
#include <dirent.h>
#include <dlfcn.h>
#include <elf.h>
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <link.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/inotify.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <time.h>
#include <unistd.h>
#include <zlib.h>

#include <string>
#include <vector>

#define TAG "FancyPadHome"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

// Windows 风格底栏（仅工作台模式生效）：
// 1) _HotseatWidgetPadState._onItemBoundsChanged：把底栏背景 Rect 展开成全宽。
// 2) _DockBackgroundViewState 读取圆角处：工作台模式下圆角置 0。
// 3) 记录工作台模式下系统实际算出的底栏背景高度（itemBounds.height）。
// 4) 底栏窗口高度（updateInsets 用到的 hotSeatsHeight / dockWindowHeight /
//    _buildDockLayout）在工作台模式下改为该背景高度，去掉上下留白，使底栏
//    贴紧屏幕底部；不随动画位置变化，避免切换模式时抖动/消失。
extern "C" {
__attribute__((used, visibility("hidden"))) uint64_t g_fancy_dock_bounds_resume = 0;
__attribute__((used, visibility("hidden"))) uint64_t g_fancy_margin_resume = 0;
__attribute__((used, visibility("hidden"))) uint64_t g_fancy_radius_resume = 0;
__attribute__((used, visibility("hidden"))) uint64_t g_fancy_dock_height_resume = 0;
__attribute__((used, visibility("hidden"))) uint64_t g_fancy_dock_layout_resume = 0;
__attribute__((used, visibility("hidden"))) uint64_t g_fancy_dock_bgparams_resume = 0;
__attribute__((used, visibility("hidden"))) uint64_t g_fancy_is_laptop_fn = 0;
__attribute__((used, visibility("hidden"))) uint64_t g_fancy_dock_grid_cfg_fn = 0;
__attribute__((used, visibility("hidden"))) double g_fancy_dock_target_height = 0.0;
__attribute__((used, visibility("hidden"))) double g_fancy_six = 6.0;
__attribute__((naked, used, noinline)) void fancy_dock_bounds_hook() {
    __asm__ volatile(
        "stp x29, x30, [x15, #-0x30]!\n"
        "stp x1, x2, [x15, #0x10]\n"
        "str x19, [x15, #0x20]\n"
        "mov x19, x2\n"
        "adrp x16, g_fancy_is_laptop_fn\n"
        "ldr x16, [x16, #:lo12:g_fancy_is_laptop_fn]\n"
        "blr x16\n"
        "tbnz w0, #4, 1f\n"
        "ldur d0, [x19, #0xf]\n"
        "ldur d1, [x19, #0x1f]\n"
        "fsub d2, d1, d0\n"
        "adrp x16, g_fancy_dock_target_height\n"
        "add x16, x16, #:lo12:g_fancy_dock_target_height\n"
        "str d2, [x16]\n"
        "ldur d0, [x19, #0x7]\n"
        "ldur d1, [x19, #0x17]\n"
        "fadd d2, d0, d1\n"
        "stur xzr, [x19, #0x7]\n"
        "stur d2, [x19, #0x17]\n"
        "1:\n"
        "ldp x1, x2, [x15, #0x10]\n"
        "ldr x19, [x15, #0x20]\n"
        "ldp x29, x30, [x15], #0x30\n"
        "stp x29, x30, [x15, #-0x10]!\n"
        "mov x29, x15\n"
        "mov x16, x2\n"
        "mov x2, x1\n"
        "mov x1, x16\n"
        "adrp x16, g_fancy_dock_bounds_resume\n"
        "ldr x16, [x16, #:lo12:g_fancy_dock_bounds_resume]\n"
        "br x16\n");
}
__attribute__((naked, used, noinline)) void fancy_margin_hook() {
    __asm__ volatile(
        "stp x29, x30, [x15, #-0x20]!\n"
        "str x1, [x15, #0x10]\n"
        "adrp x16, g_fancy_is_laptop_fn\n"
        "ldr x16, [x16, #:lo12:g_fancy_is_laptop_fn]\n"
        "blr x16\n"
        "tbnz w0, #4, 1f\n"
        "ldp x29, x30, [x15], #0x20\n"
        "fmov d0, xzr\n"
        "ret\n"
        "1:\n"
        "ldp x29, x30, [x15], #0x20\n"
        "ldr x1, [x15, #-0x10]\n"
        "stp x29, x30, [x15, #-0x10]!\n"
        "mov x29, x15\n"
        "sub x15, x15, #0x30\n"
        "stur x1, [x29, #-0x8]\n"
        "ldr x0, [x26, #0x78]\n"
        "adrp x16, g_fancy_margin_resume\n"
        "ldr x16, [x16, #:lo12:g_fancy_margin_resume]\n"
        "br x16\n");
}
__attribute__((naked, used, noinline)) void fancy_radius_hook() {
    __asm__ volatile(
        "stp x29, x30, [x15, #-0xa0]!\n"
        "stp x0, x1, [x15, #0x10]\n"
        "stp x2, x3, [x15, #0x20]\n"
        "stp x4, x5, [x15, #0x30]\n"
        "stp x6, x7, [x15, #0x40]\n"
        "stp x8, x9, [x15, #0x50]\n"
        "stp x10, x11, [x15, #0x60]\n"
        "stp x12, x13, [x15, #0x70]\n"
        "str x14, [x15, #0x80]\n"
        "adrp x16, g_fancy_is_laptop_fn\n"
        "ldr x16, [x16, #:lo12:g_fancy_is_laptop_fn]\n"
        "blr x16\n"
        "str w0, [x15, #0x88]\n"
        "ldp x0, x1, [x15, #0x10]\n"
        "ldp x2, x3, [x15, #0x20]\n"
        "ldp x4, x5, [x15, #0x30]\n"
        "ldp x6, x7, [x15, #0x40]\n"
        "ldp x8, x9, [x15, #0x50]\n"
        "ldp x10, x11, [x15, #0x60]\n"
        "ldp x12, x13, [x15, #0x70]\n"
        "ldr x14, [x15, #0x80]\n"
        "ldr w0, [x15, #0x88]\n"
        "ldp x29, x30, [x15], #0xa0\n"
        "tbnz w0, #4, 1f\n"
        "fmov d0, xzr\n"
        "b 2f\n"
        "1:\n"
        "ldur d0, [x1, #0x13]\n"
        "2:\n"
        "stur d0, [x29, #-0x38]\n"
        "ldp x0, x3, [x26, #0x60]\n"
        "add x0, x0, #0x10\n"
        "cmp x3, x0\n"
        "adrp x16, g_fancy_radius_resume\n"
        "ldr x16, [x16, #:lo12:g_fancy_radius_resume]\n"
        "br x16\n");
}
// HotSeatsConstants2.hotSeatsHeight（只给 updateInsets 计算窗口高度用）。
// 工作台模式返回 targetHeight - 6，让 updateInsets 得到 targetHeight。
__attribute__((naked, used, noinline)) void fancy_hotseats_height_hook() {
    __asm__ volatile(
        "stp x29, x30, [x15, #-0x10]!\n"
        "adrp x16, g_fancy_is_laptop_fn\n"
        "ldr x16, [x16, #:lo12:g_fancy_is_laptop_fn]\n"
        "blr x16\n"
        "tbnz w0, #4, 1f\n"
        "adrp x16, g_fancy_dock_target_height\n"
        "add x16, x16, #:lo12:g_fancy_dock_target_height\n"
        "ldr d0, [x16]\n"
        "fmov d1, xzr\n"
        "fcmp d0, d1\n"
        "b.le 1f\n"
        "b.vs 1f\n"
        "adrp x16, g_fancy_six\n"
        "add x16, x16, #:lo12:g_fancy_six\n"
        "ldr d1, [x16]\n"
        "fsub d0, d0, d1\n"
        "ldp x29, x30, [x15], #0x10\n"
        "ret\n"
        "1:\n"
        "adrp x16, g_fancy_dock_grid_cfg_fn\n"
        "ldr x16, [x16, #:lo12:g_fancy_dock_grid_cfg_fn]\n"
        "blr x16\n"
        "ldur d0, [x0, #0x4b]\n"
        "ldp x29, x30, [x15], #0x10\n"
        "ret\n");
}
// GlobalHotseatWindowManager.dockWindowHeight（返回整数 dp）。
__attribute__((naked, used, noinline)) void fancy_dock_height_hook() {
    __asm__ volatile(
        "stp x29, x30, [x15, #-0x20]!\n"
        "str x19, [x15, #0x10]\n"
        "str x20, [x15, #0x18]\n"
        "adrp x16, g_fancy_is_laptop_fn\n"
        "ldr x16, [x16, #:lo12:g_fancy_is_laptop_fn]\n"
        "blr x16\n"
        "tbnz w0, #4, 1f\n"
        "adrp x16, g_fancy_dock_target_height\n"
        "add x16, x16, #:lo12:g_fancy_dock_target_height\n"
        "ldr d0, [x16]\n"
        "fmov d1, xzr\n"
        "fcmp d0, d1\n"
        "b.le 1f\n"
        "b.vs 1f\n"
        "fcvtzs x0, d0\n"
        "cmp x0, #0\n"
        "b.le 1f\n"
        "ldr x19, [x15, #0x10]\n"
        "ldr x20, [x15, #0x18]\n"
        "ldp x29, x30, [x15], #0x20\n"
        "ret\n"
        "1:\n"
        "ldr x19, [x15, #0x10]\n"
        "ldr x20, [x15, #0x18]\n"
        "ldp x29, x30, [x15], #0x20\n"
        "stp x29, x30, [x15, #-0x10]!\n"
        "mov x29, x15\n"
        "sub x15, x15, #0x8\n"
        "adrp x16, g_fancy_dock_grid_cfg_fn\n"
        "ldr x16, [x16, #:lo12:g_fancy_dock_grid_cfg_fn]\n"
        "blr x16\n"
        "ldur d0, [x0, #0x4b]\n"
        "adrp x16, g_fancy_dock_height_resume\n"
        "ldr x16, [x16, #:lo12:g_fancy_dock_height_resume]\n"
        "br x16\n");
}
// GlobalHotseatWindowManager._buildDockLayout：d1 为窗口高度，按实际背景底边覆盖。
__attribute__((naked, used, noinline)) void fancy_dock_layout_hook() {
    __asm__ volatile(
        "stp x29, x30, [x15, #-0x90]!\n"
        "stp x0, x1, [x15, #0x10]\n"
        "stp x2, x3, [x15, #0x20]\n"
        "stp x4, x5, [x15, #0x30]\n"
        "stp x6, x7, [x15, #0x40]\n"
        "str x8, [x15, #0x50]\n"
        "str w0, [x15, #0x58]\n"
        "stp d0, d1, [x15, #0x60]\n"
        "stp d2, d3, [x15, #0x70]\n"
        "stp d4, d5, [x15, #0x80]\n"
        "adrp x16, g_fancy_is_laptop_fn\n"
        "ldr x16, [x16, #:lo12:g_fancy_is_laptop_fn]\n"
        "blr x16\n"
        "str w0, [x15, #0x58]\n"
        "ldp d0, d1, [x15, #0x60]\n"
        "ldp d2, d3, [x15, #0x70]\n"
        "ldp d4, d5, [x15, #0x80]\n"
        "ldr w0, [x15, #0x58]\n"
        "tbnz w0, #4, 1f\n"
        "adrp x16, g_fancy_dock_target_height\n"
        "add x16, x16, #:lo12:g_fancy_dock_target_height\n"
        "ldr d2, [x16]\n"
        "fmov d3, xzr\n"
        "fcmp d2, d3\n"
        "b.le 1f\n"
        "b.vs 1f\n"
        "fcvtzs x16, d2\n"
        "scvtf d1, x16\n"
        "1:\n"
        "ldr x8, [x15, #0x50]\n"
        "ldp x0, x1, [x15, #0x10]\n"
        "ldp x2, x3, [x15, #0x20]\n"
        "ldp x4, x5, [x15, #0x30]\n"
        "ldp x6, x7, [x15, #0x40]\n"
        "ldp x29, x30, [x15], #0x90\n"
        "stp x29, x30, [x15, #-0x10]!\n"
        "mov x29, x15\n"
        "sub x15, x15, #0x30\n"
        "stur d0, [x29, #-0x28]\n"
        "stur d1, [x29, #-0x30]\n"
        "adrp x16, g_fancy_dock_layout_resume\n"
        "ldr x16, [x16, #:lo12:g_fancy_dock_layout_resume]\n"
        "br x16\n");
}
// _HotseatWidgetPadState._recomputeDockBgParams 写入 DockBackgroundLayoutParams
// 的 animateOnChange 标志处：工作台模式下强制 false，让背景宽高变更立即生效，
// 避免从应用返回桌面时底栏宽度从原始宽度重新动画到全宽。
__attribute__((naked, used, noinline)) void fancy_dock_bgparams_hook() {
    __asm__ volatile(
        "stp x29, x30, [x15, #-0x20]!\n"
        "str x2, [x15, #0x10]\n"
        "adrp x16, g_fancy_is_laptop_fn\n"
        "ldr x16, [x16, #:lo12:g_fancy_is_laptop_fn]\n"
        "blr x16\n"
        "tbnz w0, #4, 1f\n"
        "add x3, x22, #0x30\n"
        "b 2f\n"
        "1:\n"
        "ldur x3, [x29, #-0x28]\n"
        "2:\n"
        "ldr x2, [x15, #0x10]\n"
        "ldp x29, x30, [x15], #0x20\n"
        "ldur d0, [x29, #-0x68]\n"
        "stur d0, [x2, #0xb]\n"
        "ldur d1, [x29, #-0x60]\n"
        "stur d1, [x2, #0x13]\n"
        "adrp x16, g_fancy_dock_bgparams_resume\n"
        "ldr x16, [x16, #:lo12:g_fancy_dock_bgparams_resume]\n"
        "br x16\n");
}
}

namespace {

// 模块 App 侧 HomeUnlockConfig 写入的文件。多给几个等价路径，
// /storage/emulated/0 不可用时（早期启动、多用户）还能命中。
constexpr const char* kFlagPaths[] = {
    "/storage/emulated/0/Android/media/io.github.skyshadowhero.fancypad/home_unlock.conf",
    "/sdcard/Android/media/io.github.skyshadowhero.fancypad/home_unlock.conf",
    "/data/media/0/Android/media/io.github.skyshadowhero.fancypad/home_unlock.conf",
};

struct Flags {
    bool unlock;          // 滑出负一屏（旧三处）
    bool optimize;        // 解锁「智能助理设置」（新增一处）
    int optimizeVariant;  // 仅调试用：0=放行 isPad（默认），1=直接返回 true
    bool widgetOptimize;  // 兼容旧 home_optimize 键
    bool phoneWidgets;    // 解锁手机版小部件：4x1/2x1 占格与布局适配
    bool shortcutWidgets; // 解锁快捷功能小组件：1x1 快捷卡片图标缩放/圆角
    int dockRecent;       // Dock 最近任务数量 0..10（默认 3）
    bool dockRecentEnabled; // Dock 最近任务数量补丁开关
    bool dockWindowsStyle;  // Windows 风格底栏：全宽 + 底部间距 0
};

struct PatternWord {
    uint32_t value;
    uint32_t mask;  // 0 = 通配（字段偏移、调用/分支目标随版本变化）
};
constexpr uint32_t kExact = 0xffffffffu;

struct SiteSpec {
    const PatternWord* words;
    int count;
    int target_index;
    const char* name;
};

// 每条特征都覆盖「目标 tbnz/tbz + 前后若干条稳定指令」，目标指令位置见
// SiteSpec.target_index。目标指令本身是条件分支，补丁会解码出它原本的跳转目标，
// 再生成无条件 B —— 不再写死相对偏移。

// AssistantSwipeController.canInterceptTouch：tbnz w1,#4（isPad 位）跳到返回 true。
constexpr PatternWord kCanInterceptWords[] = {
    {0x8b1c8021u, kExact},  // add  x1, x1, x28, lsl #32
    {0x372002a1u, kExact},  // tbnz w1, #4, ...            <- 目标
    {0xf9403f40u, kExact},
    {0u, 0u},               // ldr 字段偏移随版本变化
    {0xf9402370u, kExact},
    {0x6b10001fu, kExact},
    {0x54000061u, kExact},
    {0xf9403362u, kExact},
    {0u, 0u},
    {0u, 0u},
    {0u, 0u},
    {0xaa1603e2u, kExact},
    {0xf81f83a0u, kExact},
    {0u, 0u},
    {0xf85f83a1u, kExact},
    {0xaa0003e3u, kExact},
    {0u, 0u},
    {0u, 0u},
    {0x9100c2c0u, kExact},
};
constexpr SiteSpec kCanInterceptSite = {
    kCanInterceptWords,
    static_cast<int>(sizeof(kCanInterceptWords) / sizeof(kCanInterceptWords[0])),
    1,
    "canInterceptTouch/isPad",
};

// OverlayGetxController._findActiveController 守卫 A：tbnz 跳过拒绝分支。
constexpr PatternWord kFindActiveGuardAWords[] = {
    {0xb8407001u, kExact},
    {0x8b1c8021u, kExact},
    {0u, 0u},               // 前置调用目标随版本变化
    {0x372001a0u, kExact},  // tbnz w0, #4, ...            <- 目标
    {0xf85f83a0u, kExact},
    {0xb8457001u, kExact},
    {0x8b1c8021u, kExact},
    {0x6b16003fu, kExact},
    {0x54000081u, kExact},
};
constexpr SiteSpec kFindActiveGuardASite = {
    kFindActiveGuardAWords,
    static_cast<int>(sizeof(kFindActiveGuardAWords) / sizeof(kFindActiveGuardAWords[0])),
    3,
    "_findActiveController/guardA",
};

// OverlayGetxController._findActiveController 守卫 B：tbnz 跳过拒绝分支。
constexpr PatternWord kFindActiveGuardBWords[] = {
    {0u, 0u},               // 字段加载偏移随版本变化
    {0x8b1c8021u, kExact},
    {0u, 0u},               // 前置调用目标随版本变化
    {0x362001a0u, kExact},  // tbnz w0, #4, ...            <- 目标
    {0xf85f83a4u, kExact},
    {0xb8457080u, kExact},
    {0x8b1c8000u, kExact},
    {0x6b16001fu, kExact},
    {0x54000081u, kExact},
    {0u, 0u},
    {0u, 0u},
    {0xb8057080u, kExact},
    {0x9100c2c0u, kExact},
};
constexpr SiteSpec kFindActiveGuardBSite = {
    kFindActiveGuardBWords,
    static_cast<int>(sizeof(kFindActiveGuardBWords) / sizeof(kFindActiveGuardBWords[0])),
    3,
    "_findActiveController/guardB",
};

// _SettingsPageState._isSupportPA：isPad 分支直接返回 false 的 tbnz。
// 改成无条件跳到 tbnz 原本要去的「非平板路径」。
constexpr PatternWord kSupportPAWords[] = {
    {0xb8417001u, kExact},
    {0x8b1c8021u, kExact},
    {0x37200061u, kExact},  // tbnz w1, #4, ...            <- 目标
    {0x9100c2c0u, kExact},  // add  x0, x22, #0x30（返回 false）
    {0u, 0u},               // 返回 false 的分支目标随版本变化
    {0xaa0003e1u, kExact},
    {0u, 0u},               // 调用 ExitFrame 的目标随版本变化
    {0xf85f03a0u, kExact},
    {0xb8423001u, kExact},
    {0x8b1c8021u, kExact},
    {0x37200061u, kExact},
    {0x910082c0u, kExact},  // add  x0, x22, #0x20（返回 true）
};
constexpr SiteSpec kSupportPASite = {
    kSupportPAWords,
    static_cast<int>(sizeof(kSupportPAWords) / sizeof(kSupportPAWords[0])),
    2,
    "_isSupportPA/isPad->continue",
};

// HotSeatsConstants2.recommendMaxCount 函数入口序列（8 个桌面版本均一致，
// 仅内部 bl 目标随版本变化）。命中后把入口两条指令改为 mov x0,#N; ret。
constexpr PatternWord kDockRecentMaxWords[] = {
    {0xa9bf79fdu, kExact},  // stp x29, x30, [x15, #-0x10]!
    {0xaa0f03fdu, kExact},  // mov x29, x15
    {0x94000000u, 0xfc000000u},  // bl _isLaptopMode
    {0x372000a0u, kExact},  // tbnz w0, #4, +0x14
    {0xd2800140u, kExact},  // mov x0, #10
    {0xaa1d03efu, kExact},
    {0xa8c179fdu, kExact},
    {0xd65f03c0u, kExact},  // ret
    {0x94000000u, 0xfc000000u},  // bl isPadModeDisplay
    {0x362000a0u, kExact},  // tbz w0, #4, +0x14
    {0xd2800000u, kExact},  // mov x0, #0
    {0xaa1d03efu, kExact},
    {0xa8c179fdu, kExact},
    {0xd65f03c0u, kExact},
    {0x94000000u, 0xfc000000u},  // bl isQsbOn
    {0x362000a0u, kExact},  // tbz w0, #4, +0x14
    {0xd2800060u, kExact},  // mov x0, #3
    {0xaa1d03efu, kExact},
};
constexpr SiteSpec kDockRecentMaxSite = {
    kDockRecentMaxWords,
    static_cast<int>(sizeof(kDockRecentMaxWords) / sizeof(kDockRecentMaxWords[0])),
    0,
    "dock_recent_max",
};

// Windows 风格底栏用的三处指令特征（当前桌面 8.01.03.1675，唯一匹配）。
// _HotseatWidgetPadState._onItemBoundsChanged 入口（前 5 条会被绝对跳转覆盖）。
constexpr PatternWord kDockBoundsChangedWords[] = {
    {0xa9bf79fdu, kExact},
    {0xaa0f03fdu, kExact},
    {0xaa0203f0u, kExact},
    {0xaa0103e2u, kExact},
    {0xaa1003e1u, kExact},
    {0xb840f040u, kExact},
    {0x8b1c8000u, kExact},
    {0x6b16001fu, kExact},
};
constexpr SiteSpec kDockBoundsChangedSite = {
    kDockBoundsChangedWords,
    static_cast<int>(sizeof(kDockBoundsChangedWords) / sizeof(kDockBoundsChangedWords[0])),
    0,
    "dock_win_bounds_changed",
};
// HotseatLayerGetxController._getTotalHotSeatsMarginBottom 入口。
constexpr PatternWord kDockTotalMarginWords[] = {
    {0xa9bf79fdu, kExact},
    {0xaa0f03fdu, kExact},
    {0xd100c1efu, kExact},
    {0xf81f83a1u, kExact},
    {0xf9403f40u, kExact},
    {0xf9580c00u, kExact},
    {0x6b16001fu, kExact},
    {0x540001a1u, kExact},
};
constexpr SiteSpec kDockTotalMarginSite = {
    kDockTotalMarginWords,
    static_cast<int>(sizeof(kDockTotalMarginWords) / sizeof(kDockTotalMarginWords[0])),
    0,
    "dock_win_total_margin",
};
// Dock 背景圆角（_DockBackgroundViewState 读取背景半径并交给 _buildStrategy）。
constexpr PatternWord kDockRadiusWords[] = {
    {0xfc413020u, kExact},
    {0xfc1c83a0u, kExact},
    {0xa9460f40u, kExact},
    {0x91004000u, kExact},
    {0xeb00007fu, kExact},
};
constexpr SiteSpec kDockRadiusSite = {
    kDockRadiusWords,
    static_cast<int>(sizeof(kDockRadiusWords) / sizeof(kDockRadiusWords[0])),
    0,
    "dock_win_radius",
};
// 工作台模式 Dock 额外高度：三处只在 isLaptopMode 分支里读取的常量，
// 改成 fmov xzr 后工作台窗口/背景不再预留底部间距；普通模式仍走 30.0 分支。
constexpr PatternWord kDockExtraHeightWords[] = {
    {0xa9bf79fdu, kExact},
    {0xaa0f03fdu, kExact},
    {0x94000000u, 0xfc000000u},
    {0x372000c0u, kExact},
    {0x9141b771u, kExact},
    {0xfd46fa20u, kExact},
    {0xaa1d03efu, kExact},
    {0xa8c179fdu, kExact},
};
constexpr SiteSpec kDockExtraHeightSite = {
    kDockExtraHeightWords,
    static_cast<int>(sizeof(kDockExtraHeightWords) / sizeof(kDockExtraHeightWords[0])),
    5,
    "dock_win_extra_height",
};
constexpr PatternWord kDockDockWindowHeightWords[] = {
    {0x1e602841u, kExact},
    {0xfc1f83a1u, kExact},
    {0x94000000u, 0xfc000000u},
    {0x37200080u, kExact},
    {0x9141b771u, kExact},
    {0xfd46fa21u, kExact},
    {0x14000002u, kExact},
    {0x1e67d001u, kExact},
    {0xfc5f83a0u, kExact},
    {0x1e612802u, kExact},
};
constexpr SiteSpec kDockDockWindowHeightSite = {
    kDockDockWindowHeightWords,
    static_cast<int>(sizeof(kDockDockWindowHeightWords) / sizeof(kDockDockWindowHeightWords[0])),
    5,
    "dock_win_dock_window_height",
};
constexpr PatternWord kDockRelayoutWords[] = {
    {0x1e612860u, kExact},
    {0xfc1c03a0u, kExact},
    {0x94000000u, 0xfc000000u},
    {0x37200080u, kExact},
    {0x9141b771u, kExact},
    {0xfd46fa21u, kExact},
    {0x14000002u, kExact},
    {0x1e67d001u, kExact},
    {0xf85c83a0u, kExact},
    {0xfc5c03a0u, kExact},
};
constexpr SiteSpec kDockRelayoutSite = {
    kDockRelayoutWords,
    static_cast<int>(sizeof(kDockRelayoutWords) / sizeof(kDockRelayoutWords[0])),
    5,
    "dock_win_relayout",
};

struct ElfImage {
    uintptr_t base;        // 加载偏置（vaddr 0 对应的运行时地址）
    const ElfW(Phdr)* ph;  // 内存里的程序头表
    int phnum;
};

struct ActiveSite {
    uintptr_t site;
    uint32_t replace;
    const char* name;
};

// ---------------- 全局状态 ----------------
//
// g_patch_mutex 串行化「找库 / 打补丁 / 装 GOT hook」这些重活；它内部会调用
// fopen / malloc 等可能触发分配器锁的函数，所以绝不能在持有它时再进 madvise
// hook 去等它（jemalloc 线程持锁调用 madvise → 死锁）。
// g_state_mutex 只保护下面那几个小数组的内存拷贝，绝不跨系统调用/分配器。
Flags g_flags = {false, false, 0, false, false, false, 3, false, false};
bool g_active = false;
pthread_mutex_t g_patch_mutex = PTHREAD_MUTEX_INITIALIZER;
pthread_mutex_t g_state_mutex = PTHREAD_MUTEX_INITIALIZER;

uintptr_t g_libapp_base = 0;
ActiveSite g_active_sites[32];
int g_active_count = 0;

// 给 hook 快速路径看的已发布快照（只在 g_state_mutex 下读写）
ActiveSite g_pub_sites[32];
int g_pub_count = 0;
int g_patched = 0;  // atomic：是否已经完成过一次 libapp 定位/打补丁

bool g_widget_migration_running = false;
bool g_widget_migration_done = false;

long page_size() {
    const long ps = sysconf(_SC_PAGESIZE);
    return ps > 0 ? ps : 4096;
}

// ---------------- 开关读取 ----------------

int read_flag_file(Flags* out) {
    char buf[512];
    for (const char* path : kFlagPaths) {
        int fd = open(path, O_RDONLY | O_CLOEXEC);
        if (fd < 0) continue;
        ssize_t n = read(fd, buf, sizeof(buf) - 1);
        close(fd);
        if (n <= 0) continue;
        buf[n] = '\0';
        bool found = false;
        char* save = nullptr;
        for (char* line = strtok_r(buf, "\r\n", &save); line != nullptr;
             line = strtok_r(nullptr, "\r\n", &save)) {
            while (*line == ' ' || *line == '\t') ++line;
            if (*line == '#' || *line == '\0') continue;
            if (strncmp(line, "home_unlock=", 12) == 0) {
                out->unlock = atoi(line + 12) != 0;
                found = true;
            } else if (strncmp(line, "home_entry=", 11) == 0) {
                out->optimize = atoi(line + 11) != 0;
                found = true;
            } else if (strncmp(line, "home_optimize=", 14) == 0) {
                out->widgetOptimize = atoi(line + 14) != 0;
                found = true;
            } else if (strncmp(line, "home_optimize_variant=", 22) == 0) {
                out->optimizeVariant = atoi(line + 22);
            } else if (strncmp(line, "home_phone_widgets=", 19) == 0) {
                out->phoneWidgets = atoi(line + 19) != 0;
                found = true;
            } else if (strncmp(line, "home_shortcut_widgets=", 22) == 0) {
                out->shortcutWidgets = atoi(line + 22) != 0;
                found = true;
            } else if (strncmp(line, "home_dock_recent=", 17) == 0) {
                const int value = atoi(line + 17);
                if (value >= 0 && value <= 10) out->dockRecent = value;
                found = true;
            } else if (strncmp(line, "home_dock_recent_enabled=", 25) == 0) {
                out->dockRecentEnabled = atoi(line + 25) != 0;
                found = true;
            } else if (strncmp(line, "home_dock_windows_style=", 24) == 0) {
                out->dockWindowsStyle = atoi(line + 24) != 0;
                found = true;
            }
        }
        if (found) return 1;
        // 兼容极老格式：文件里只有一个 "1"
        if (strstr(buf, "1") != nullptr && strstr(buf, "0") == nullptr) {
            out->unlock = true;
            return 1;
        }
    }
    return 0;
}

// 只在 com.miui.home（含其子进程）里干活：native 库会被 HyperOS Runtime 注入到
// 作用域内所有进程，别的进程里没必要起任何东西。
bool is_home_process() {
    char cmdline[128] = {0};
    int fd = open("/proc/self/cmdline", O_RDONLY | O_CLOEXEC);
    if (fd < 0) return false;
    ssize_t n = read(fd, cmdline, sizeof(cmdline) - 1);
    close(fd);
    if (n <= 0) return false;
    constexpr const char* kHome = "com.miui.home";
    if (strncmp(cmdline, kHome, strlen(kHome)) != 0) return false;
    char next = cmdline[strlen(kHome)];
    return next == '\0' || next == ':';
}

// ---------------- 桌面已存在小部件占格迁移 ----------------
//
// 桌面包是 Flutter AOT，已有小部件的占格保存在 favorites 表：
// spanX/spanY 决定占几格，widgetConfigSpanX/Y 是宿主原始配置规格。
// 在桌面进程启动、加载数据库之前直接迁移已有行：
//   4x1 -> 2x1、2x1 -> 1x1（保持 widgetConfigSpan 不变，维持小部件比例）；
//   2x2 配置 + 1x1 占位的快捷卡片同步 configSpan 为 1x1（比例不变）。
//
// libapp_launcher.so 已依赖 libmisqlite3.so，桌面进程里可直接 dlopen。
// 只修改桌面自己的数据库（uid 与桌面进程一致），不碰负一屏数据。

struct SqliteApi {
    int (*open_v2)(const char*, void**, int, const char*);
    int (*close)(void*);
    int (*exec)(void*, const char*, void*, void*, void**);
    int (*busy_timeout)(void*, int);
};

void widget_migrate_log(const char* msg) {
    int fd = open("/data/user_de/0/com.miui.home/files/fancypad-widget-diag.txt",
                  O_WRONLY | O_CREAT | O_APPEND, 0644);
    if (fd < 0) {
        fd = open("/data/data/com.miui.home/files/fancypad-widget-diag.txt",
                  O_WRONLY | O_CREAT | O_APPEND, 0644);
    }
    if (fd < 0) return;
    char buf[384];
    const int n = snprintf(buf, sizeof(buf), "%s\n", msg);
    if (n > 0) {
        const size_t to_write = static_cast<size_t>(n) < sizeof(buf) ? static_cast<size_t>(n) : sizeof(buf) - 1;
        (void)write(fd, buf, to_write);
    }
    close(fd);
}

constexpr int kSqliteOpenReadWrite = 0x00000002;
constexpr int kSqliteOpenFullMutex = 0x00010000;

constexpr const char* kWidgetSpanSql =
    "UPDATE favorites SET spanX = CASE "
    "WHEN widgetConfigSpanX = 4 AND widgetConfigSpanY = 1 THEN 2 "
    "WHEN widgetConfigSpanX = 2 AND widgetConfigSpanY = 1 THEN 1 "
    "ELSE spanX END, "
    "spanY = 1 "
    "WHERE itemType = 19 AND spanY = 1 AND "
    "((widgetConfigSpanX = 4 AND widgetConfigSpanY = 1 AND spanX != 2) OR "
    "(widgetConfigSpanX = 2 AND widgetConfigSpanY = 1 AND spanX != 1));";

// 已存在的快捷功能服务卡片：占位 1x1，但配置规格仍是 2x2，视觉按 2x2 绘制；
// 2x2 -> 1x1 宽高比不变，可以安全同步 configSpan。普通 2x1 小部件不受影响。
constexpr const char* kWidgetConfigSql =
    "UPDATE favorites SET widgetConfigSpanX = 1, widgetConfigSpanY = 1 "
    "WHERE itemType = 4 AND spanX = 1 AND spanY = 1 "
    "AND widgetConfigSpanX = 2 AND widgetConfigSpanY = 2;";

// ---------------- 桌面 MAML 小部件资源微调 ----------------
// 纯视觉问题无法只靠占格解决，按开关分成两类：
// 「解锁手机版小部件」（widget_2x1 / widget_4x1 手机版资源）：
//  1. 2x1 手机版 MAML 被缩到 1x1 占位后，manifest 把 2:1 设计压进 1x1 格子；
//     这里把可用高度改成 #view_width / 2 并垂直居中；4x1 手机版被缩到 2x1 时
//     同理改成 #view_width / 4 并垂直居中，保持手机原比例。
//     两者圆角按手机原 capsule_rect 设成大圆角（半径 = 卡片高度 / 2）。
// 「解锁快捷功能小组件」（widget_1x1 快捷卡片）：
//  2. 图标占满整格的快捷卡片缩到 0.48 格居中，并补应用图标圆角，
//     与桌面应用图标大小一致。
// 只修改桌面自己的 MAML 缓存 zip（启动时），重复执行幂等。

void append_u16(std::vector<uint8_t>& out, uint16_t v) {
    out.push_back(static_cast<uint8_t>(v & 0xff));
    out.push_back(static_cast<uint8_t>((v >> 8) & 0xff));
}

void append_u32(std::vector<uint8_t>& out, uint32_t v) {
    out.push_back(static_cast<uint8_t>(v & 0xff));
    out.push_back(static_cast<uint8_t>((v >> 8) & 0xff));
    out.push_back(static_cast<uint8_t>((v >> 16) & 0xff));
    out.push_back(static_cast<uint8_t>((v >> 24) & 0xff));
}

uint16_t read_u16(const uint8_t* p) {
    return static_cast<uint16_t>(p[0] | (p[1] << 8));
}

uint32_t read_u32(const uint8_t* p) {
    return static_cast<uint32_t>(p[0]) | (static_cast<uint32_t>(p[1]) << 8) |
           (static_cast<uint32_t>(p[2]) << 16) | (static_cast<uint32_t>(p[3]) << 24);
}

std::string replace_all_str(std::string s, const std::string& from, const std::string& to) {
    if (from.empty()) return s;
    size_t pos = 0;
    while ((pos = s.find(from, pos)) != std::string::npos) {
        s.replace(pos, from.size(), to);
        pos += to.size();
    }
    return s;
}

bool inflate_raw(const uint8_t* src, size_t src_len, std::vector<uint8_t>& out,
                 size_t expected_len) {
    out.assign(expected_len + 1, 0);
    z_stream zs{};
    if (inflateInit2(&zs, -MAX_WBITS) != Z_OK) return false;
    zs.next_in = const_cast<Bytef*>(reinterpret_cast<const Bytef*>(src));
    zs.avail_in = static_cast<uInt>(src_len);
    zs.next_out = reinterpret_cast<Bytef*>(out.data());
    zs.avail_out = static_cast<uInt>(out.size());
    const int rc = inflate(&zs, Z_FINISH);
    const size_t total = zs.total_out;
    inflateEnd(&zs);
    if (rc != Z_STREAM_END) return false;
    out.resize(total);
    return true;
}

bool is_maml_metadata_tag(const std::string& tag) {
    static const char* kMeta[] = {
        "Var", "VariableBinders", "ExternalCommands", "Function",
        "AnimConfig", "FolmeConfig", "FolmeState", "Permanence",
        "VariableArray", "Triggers", "Trigger", "Action", "StringVar",
    };
    for (const char* m : kMeta) {
        if (tag == m) return true;
    }
    return false;
}

bool is_maml_tag_delim(char c) {
    return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '/' || c == '>';
}

// 找标签结束的 '>'，跳过属性引号内的内容。
size_t find_tag_end(const std::string& s, size_t pos, size_t limit) {
    bool in_double = false;
    bool in_single = false;
    for (size_t i = pos; i < limit; ++i) {
        const char c = s[i];
        if (in_double) {
            if (c == '"') in_double = false;
            continue;
        }
        if (in_single) {
            if (c == '\'') in_single = false;
            continue;
        }
        if (c == '"') {
            in_double = true;
            continue;
        }
        if (c == '\'') {
            in_single = true;
            continue;
        }
        if (c == '>') return i;
    }
    return std::string::npos;
}

struct RootChild {
    size_t start;
    size_t end;
    std::string name;
};

// 解析 <Widget> 下的直接子节点区间。
bool parse_root_children(const std::string& s, size_t begin, size_t end,
                         std::vector<RootChild>* out) {
    size_t i = begin;
    while (i < end) {
        while (i < end && (s[i] == ' ' || s[i] == '\t' || s[i] == '\n' || s[i] == '\r')) {
            ++i;
        }
        if (i >= end) break;
        if (i + 4 <= end && s.compare(i, 4, "<!--") == 0) {
            const size_t c = s.find("-->", i + 4);
            if (c == std::string::npos || c + 3 > end) return false;
            i = c + 3;
            continue;
        }
        if (s[i] != '<') return false;
        if (i + 1 < end && s[i + 1] == '/') return false;
        size_t ns = i + 1;
        if (ns < end && s[ns] == '?') {
            const size_t c = s.find("?>", ns + 1);
            if (c == std::string::npos || c + 2 > end) return false;
            i = c + 2;
            continue;
        }
        size_t ne = ns;
        while (ne < end && !is_maml_tag_delim(s[ne])) ++ne;
        if (ne == ns) return false;
        const std::string name = s.substr(ns, ne - ns);
        const size_t te = find_tag_end(s, ne, end);
        if (te == std::string::npos) return false;
        const bool self_closing = te > ns && s[te - 1] == '/';
        if (self_closing) {
            out->push_back(RootChild{i, te + 1, name});
            i = te + 1;
            continue;
        }
        int depth = 1;
        size_t scan = te + 1;
        while (scan < end && depth > 0) {
            const size_t lt = s.find('<', scan);
            if (lt == std::string::npos || lt >= end) return false;
            if (lt + 4 <= end && s.compare(lt, 4, "<!--") == 0) {
                const size_t c = s.find("-->", lt + 4);
                if (c == std::string::npos || c + 3 > end) return false;
                scan = c + 3;
                continue;
            }
            if (lt + 9 <= end && s.compare(lt, 9, "<![CDATA[") == 0) {
                const size_t c = s.find("]]>", lt + 9);
                if (c == std::string::npos || c + 3 > end) return false;
                scan = c + 3;
                continue;
            }
            const bool closing = lt + 1 < end && s[lt + 1] == '/';
            const size_t n2 = lt + (closing ? 2 : 1);
            size_t e2 = n2;
            while (e2 < end && !is_maml_tag_delim(s[e2])) ++e2;
            if (e2 == n2) {
                scan = lt + 1;
                continue;
            }
            const std::string nm = s.substr(n2, e2 - n2);
            const size_t ke = find_tag_end(s, e2, end);
            if (ke == std::string::npos) return false;
            if (nm == name) {
                if (closing) {
                    --depth;
                } else if (s[ke - 1] != '/') {
                    ++depth;
                }
            }
            scan = ke + 1;
        }
        if (depth != 0) return false;
        out->push_back(RootChild{i, scan, name});
        i = scan;
    }
    return true;
}

bool find_root_content(const std::string& manifest, size_t* content_start,
                       size_t* content_end) {
    const size_t widget = manifest.find("<Widget");
    if (widget == std::string::npos) return false;
    const size_t gt = find_tag_end(manifest, widget + 7, manifest.size());
    if (gt == std::string::npos) return false;
    const size_t close = manifest.rfind("</Widget>");
    if (close == std::string::npos || close <= gt) return false;
    *content_start = gt + 1;
    *content_end = close;
    return true;
}

bool erase_wrapper_group(std::string& manifest) {
    const char* vars[] = {"fancy_1x1_height", "fancy_4x1_height"};
    std::string open;
    size_t pos = std::string::npos;
    for (const char* var : vars) {
        open = std::string("\n    <Group y=\"((#fancy_orig_h - #") + var +
               ") / 2)\" w=\"#view_width\" h=\"#" + var + "\">\n";
        pos = manifest.find(open);
        if (pos != std::string::npos) break;
    }
    if (pos == std::string::npos) return false;
    int depth = 1;
    size_t scan = pos + open.size();
    size_t close_start = std::string::npos;
    size_t close_end = std::string::npos;
    while (scan < manifest.size() && depth > 0) {
        const size_t lt = manifest.find('<', scan);
        if (lt == std::string::npos) break;
        if (manifest.compare(lt, 4, "<!--") == 0) {
            const size_t c = manifest.find("-->", lt + 4);
            if (c == std::string::npos) break;
            scan = c + 3;
            continue;
        }
        const bool closing = lt + 1 < manifest.size() && manifest[lt + 1] == '/';
        const size_t n2 = lt + (closing ? 2 : 1);
        size_t e2 = n2;
        while (e2 < manifest.size() && !is_maml_tag_delim(manifest[e2])) ++e2;
        if (e2 == n2) {
            scan = lt + 1;
            continue;
        }
        const std::string nm = manifest.substr(n2, e2 - n2);
        const size_t ke = find_tag_end(manifest, e2, manifest.size());
        if (ke == std::string::npos) break;
        if (nm == "Group") {
            if (closing) {
                --depth;
                if (depth == 0) {
                    close_start = lt;
                    close_end = ke + 1;
                    break;
                }
            } else if (manifest[ke - 1] != '/') {
                ++depth;
            }
        }
        scan = ke + 1;
    }
    if (close_start == std::string::npos) return false;
    manifest.erase(close_start, close_end - close_start);
    manifest.erase(pos, open.size());
    return true;
}

bool erase_line_containing(std::string& s, const char* needle) {
    const size_t p = s.find(needle);
    if (p == std::string::npos) return false;
    size_t line_start = s.rfind('\n', p);
    line_start = (line_start == std::string::npos) ? 0 : line_start + 1;
    size_t line_end = s.find('\n', p);
    if (line_end == std::string::npos) {
        line_end = s.size();
    } else {
        ++line_end;
    }
    s.erase(line_start, line_end - line_start);
    return true;
}

// 撤销任意旧版补丁（v1/v2/v3），回到原始 manifest 结构后统一按 v4 重新处理。
std::string get_tag_attr(const std::string& tag, const char* attr);
bool set_tag_attr(std::string& manifest, size_t tag_start, size_t gt, const char* attr,
                  const std::string& value);

bool undo_layer_shift(std::string& manifest) {
    bool changed = false;
    std::vector<std::pair<size_t, size_t>> tags;
    size_t pos = 0;
    while ((pos = manifest.find("<Layer", pos)) != std::string::npos) {
        const size_t gt = find_tag_end(manifest, pos + 6, manifest.size());
        if (gt == std::string::npos) break;
        tags.push_back({pos, gt});
        pos = gt + 1;
    }
    const char* vars[] = {"fancy_1x1_height", "fancy_4x1_height"};
    for (auto it = tags.rbegin(); it != tags.rend(); ++it) {
        const std::string tag = manifest.substr(it->first, it->second - it->first + 1);
        const std::string y = get_tag_attr(tag, "y");
        if (y.find("#fancy_orig_h") == std::string::npos) continue;
        std::string new_y = "0";
        for (const char* var : vars) {
            const std::string off = "((#fancy_orig_h - #" + std::string(var) + ") / 2)";
            const std::string suffix = " + " + off + ")";
            if (y.size() > suffix.size() && y.compare(0, 2, "((") == 0 &&
                y.compare(y.size() - suffix.size(), suffix.size(), suffix) == 0) {
                new_y = y.substr(2, y.size() - 2 - suffix.size());
                break;
            }
            if (y == off) {
                new_y = "0";
                break;
            }
        }
        if (new_y.empty()) new_y = "0";
        if (set_tag_attr(manifest, it->first, it->second, "y", new_y)) changed = true;
    }
    return changed;
}

bool undo_any_letterbox(std::string& manifest) {
    bool changed = false;
    if (erase_line_containing(manifest, "<Var name=\"fancy_orig_h\"")) changed = true;
    if (erase_line_containing(manifest, "<Var name=\"fancy_1x1_height\"")) changed = true;
    if (erase_line_containing(manifest, "<Var name=\"fancy_4x1_height\"")) changed = true;
    if (erase_line_containing(manifest, "<Var name=\"fancy_layout_v2\"")) changed = true;
    if (erase_line_containing(manifest, "<Var name=\"fancy_layout_v3\"")) changed = true;
    if (erase_line_containing(manifest, "<Var name=\"fancy_layout_v4_2\"")) changed = true;
    if (erase_line_containing(manifest, "<Var name=\"fancy_layout_v4_4\"")) changed = true;
    if (erase_line_containing(manifest, "<Var name=\"fancy_layout_v5_2\"")) changed = true;
    if (erase_line_containing(manifest, "<Var name=\"fancy_layout_v5_4\"")) changed = true;
    if (erase_line_containing(manifest, "<Var name=\"fancy_layout_v6_2\"")) changed = true;
    if (erase_line_containing(manifest, "<Var name=\"fancy_layout_v6_4\"")) changed = true;
    if (erase_line_containing(manifest, "<Var name=\"fancy_layout_v7_2\"")) changed = true;
    if (erase_line_containing(manifest, "<Var name=\"fancy_layout_v7_4\"")) changed = true;
    if (erase_line_containing(manifest, "<Var name=\"fancy_layout_v8_2\"")) changed = true;
    if (erase_line_containing(manifest, "<Var name=\"fancy_layout_v8_4\"")) changed = true;
    if (erase_line_containing(manifest, "<Var name=\"fancy_layout_v9_2\"")) changed = true;
    if (erase_line_containing(manifest, "<Var name=\"fancy_layout_v9_4\"")) changed = true;
    if (erase_wrapper_group(manifest)) changed = true;
    if (undo_layer_shift(manifest)) changed = true;
    if (manifest.find("#fancy_1x1_height") != std::string::npos) {
        manifest = replace_all_str(manifest, "#fancy_1x1_height", "#view_height");
        changed = true;
    }
    if (manifest.find("#fancy_4x1_height") != std::string::npos) {
        manifest = replace_all_str(manifest, "#fancy_4x1_height", "#view_height");
        changed = true;
    }
    return changed;
}

// 顶层 <Layer> 是独立图层，不跟随父 Group 的 y 偏移；直接改它自己的 y。
std::string shift_top_layer_y(const std::string& node, const std::string& height_var) {
    if (node.compare(0, 6, "<Layer") != 0) return node;
    size_t name_end = 6;
    while (name_end < node.size() && !is_maml_tag_delim(node[name_end])) ++name_end;
    const size_t gt = find_tag_end(node, name_end, node.size());
    if (gt == std::string::npos) return node;
    const std::string open = node.substr(0, gt + 1);
    const std::string offset =
        "((#fancy_orig_h - #" + height_var + ") / 2)";
    const size_t p = open.find(" y=\"", name_end);
    if (p != std::string::npos && p < gt) {
        const size_t val_start = p + 4;
        const size_t val_end = open.find('"', val_start);
        if (val_end != std::string::npos) {
            const std::string val = open.substr(val_start, val_end - val_start);
            const std::string new_open = open.substr(0, p) + " y=\"((" + val + ") + " +
                                         offset + ")\"" + open.substr(val_end + 1);
            return new_open + node.substr(gt + 1);
        }
    }
    const std::string new_open =
        open.substr(0, name_end) + " y=\"" + offset + "\"" + open.substr(name_end);
    return new_open + node.substr(gt + 1);
}

std::string get_tag_attr(const std::string& tag, const char* attr) {
    const std::string needle = std::string(" ") + attr + "=\"";
    const size_t p = tag.find(needle);
    if (p == std::string::npos) return "";
    const size_t vs = p + needle.size();
    const size_t ve = tag.find('"', vs);
    if (ve == std::string::npos) return "";
    return tag.substr(vs, ve - vs);
}

// 修改 tag 里已有属性或插入新属性；返回是否改动。
bool set_tag_attr(std::string& manifest, size_t tag_start, size_t gt, const char* attr,
                  const std::string& value) {
    const std::string tag = manifest.substr(tag_start, gt - tag_start + 1);
    const std::string needle = std::string(" ") + attr + "=\"";
    const size_t p = tag.find(needle);
    if (p != std::string::npos) {
        const size_t vs = p + needle.size();
        const size_t ve = tag.find('"', vs);
        if (ve != std::string::npos) {
            const std::string old_val = tag.substr(vs, ve - vs);
            if (old_val == value) return false;
            manifest.replace(tag_start + vs, ve - vs, value);
            return true;
        }
    }
    size_t ins = gt;
    if (gt > 0 && manifest[gt - 1] == '/') ins = gt - 1;
    manifest.insert(ins, std::string(" ") + attr + "=\"" + value + "\"");
    return true;
}

void collect_var_aliases(const std::string& manifest, const std::string& expr,
                         std::vector<std::string>* out) {
    size_t pos = 0;
    while ((pos = manifest.find("<Var", pos)) != std::string::npos) {
        if (pos + 4 < manifest.size() && !is_maml_tag_delim(manifest[pos + 4])) {
            pos += 4;
            continue;
        }
        const size_t gt = find_tag_end(manifest, pos + 4, manifest.size());
        if (gt == std::string::npos) break;
        const std::string tag = manifest.substr(pos, gt - pos + 1);
        const std::string name = get_tag_attr(tag, "name");
        if (!name.empty() && get_tag_attr(tag, "expression") == expr) {
            out->push_back("#" + name);
        }
        pos = gt + 1;
    }
}

// 手机版小部件缩到平板格后使用与系统小部件一致的圆角矩形半径。
bool apply_capsule_shape(std::string& manifest, const std::string& height_var) {
    (void)height_var;
    bool changed = false;
    const std::string radius_expr =
        "ifelse(#widget_radius,(#widget_radius / #__scale_factor),#view_width * 0.16)";
    std::vector<std::string> width_vals = {"#view_width"};
    collect_var_aliases(manifest, "#view_width", &width_vals);
    std::vector<std::string> height_vals = {"#" + height_var};
    collect_var_aliases(manifest, "#" + height_var, &height_vals);

    std::vector<std::pair<size_t, size_t>> vops;
    size_t pos = 0;
    while ((pos = manifest.find("<ViewOutlineProvider", pos)) != std::string::npos) {
        const size_t gt = find_tag_end(manifest, pos + 20, manifest.size());
        if (gt == std::string::npos) break;
        vops.push_back({pos, gt});
        pos = gt + 1;
    }
    for (auto it = vops.rbegin(); it != vops.rend(); ++it) {
        if (set_tag_attr(manifest, it->first, it->second, "radius", radius_expr)) changed = true;
    }

    std::vector<std::pair<size_t, size_t>> rects;
    pos = 0;
    while ((pos = manifest.find("<Rectangle", pos)) != std::string::npos) {
        const size_t gt = find_tag_end(manifest, pos + 10, manifest.size());
        if (gt == std::string::npos) break;
        const std::string tag = manifest.substr(pos, gt - pos + 1);
        const std::string w = get_tag_attr(tag, "w");
        const std::string h = get_tag_attr(tag, "h");
        bool match_w = false;
        bool match_h = false;
        for (const auto& v : width_vals) if (w == v) match_w = true;
        for (const auto& v : height_vals) if (h == v) match_h = true;
        if (match_w && match_h) rects.push_back({pos, gt});
        pos = gt + 1;
    }
    for (auto it = rects.rbegin(); it != rects.rend(); ++it) {
        if (set_tag_attr(manifest, it->first, it->second, "cornerRadiusExp", radius_expr)) {
            changed = true;
        }
    }
    return changed;
}

// divisor: 2 = 手机版 2x1 缩进 1x1 格，4 = 手机版 4x1 缩进 2x1 格。
bool apply_letterbox_v4(std::string& manifest, int divisor) {
    const std::string height_var = divisor == 4 ? "fancy_4x1_height" : "fancy_1x1_height";
    const std::string marker = divisor == 4 ? "fancy_layout_v9_4" : "fancy_layout_v9_2";
    const std::string height_expr = divisor == 4 ? "#view_width * 0.23" : "#view_width * 0.46";
    size_t cs = 0;
    size_t ce = 0;
    if (!find_root_content(manifest, &cs, &ce)) return false;
    std::vector<RootChild> children;
    if (!parse_root_children(manifest, cs, ce, &children) || children.empty()) return false;
    std::vector<RootChild> group_visuals;
    size_t first_group_visual = std::string::npos;
    bool has_layer = false;
    for (size_t i = 0; i < children.size(); ++i) {
        if (is_maml_metadata_tag(children[i].name)) continue;
        if (children[i].name == "Layer") {
            has_layer = true;
        } else {
            if (first_group_visual == std::string::npos) first_group_visual = i;
            group_visuals.push_back(children[i]);
        }
    }
    if (group_visuals.empty() && !has_layer) return false;

    const std::string repl = "#" + height_var;
    std::string out;
    out.reserve(manifest.size() + 700);
    out.append(manifest, 0, cs);
    out += "\n    <Var name=\"fancy_orig_h\" expression=\"#view_height\" type=\"number\"/>";
    out += "\n    <Var name=\"" + height_var + "\" expression=\"" + height_expr + "\" type=\"number\"/>";
    out += "\n    <Var name=\"" + marker + "\" expression=\"1\" type=\"number\" const=\"true\"/>\n";
    size_t last = cs;
    for (size_t i = 0; i < children.size(); ++i) {
        const RootChild& ch = children[i];
        out += replace_all_str(manifest.substr(last, ch.start - last), "#view_height", repl);
        if (is_maml_metadata_tag(ch.name)) {
            out += replace_all_str(manifest.substr(ch.start, ch.end - ch.start),
                                   "#view_height", repl);
        } else if (ch.name == "Layer") {
            std::string layer = manifest.substr(ch.start, ch.end - ch.start);
            layer = replace_all_str(layer, "#view_height", repl);
            out += shift_top_layer_y(layer, height_var);
        } else if (i == first_group_visual) {
            out += "\n    <Group y=\"((#fancy_orig_h - #" + height_var + ") / 2)\" "
                   "w=\"#view_width\" h=\"#" + height_var + "\">\n";
            for (const auto& v : group_visuals) {
                out += replace_all_str(manifest.substr(v.start, v.end - v.start),
                                       "#view_height", repl);
                out += "\n";
            }
            out += "    </Group>\n";
        }
        last = ch.end;
    }
    out += replace_all_str(manifest.substr(last, ce - last), "#view_height", repl);
    out.append(manifest, ce, manifest.size() - ce);
    manifest.swap(out);
    return true;
}

bool patch_letterbox_manifest(std::string& manifest, int divisor) {
    const std::string height_var = divisor == 4 ? "fancy_4x1_height" : "fancy_1x1_height";
    const char* marker = divisor == 4 ? "fancy_layout_v9_4" : "fancy_layout_v9_2";
    bool changed = false;
    const bool has_any = manifest.find("fancy_1x1_height") != std::string::npos ||
                         manifest.find("fancy_4x1_height") != std::string::npos;
    const bool has_v4 = manifest.find(marker) != std::string::npos;
    if (has_any && !has_v4) {
        if (!undo_any_letterbox(manifest)) return false;
        changed = true;
    }
    if (!has_v4) {
        if (!apply_letterbox_v4(manifest, divisor)) return false;
        changed = true;
    }
    if (apply_capsule_shape(manifest, height_var)) changed = true;
    return changed;
}

void replace_manifest_icon_scale(std::string& manifest) {
    const std::string old_attr =
        "x=\"((#view_width - #view_height) / 2)\" y=\"0\" "
        "w=\"#view_height\" h=\"#view_height\"";
    const std::string new_attr =
        "x=\"((#view_width - #view_height * 0.48) / 2)\" "
        "y=\"((#view_height - #view_height * 0.48) / 2)\" "
        "w=\"#view_height * 0.48\" h=\"#view_height * 0.48\"";
    const size_t pos = manifest.find(old_attr);
    if (pos != std::string::npos) {
        manifest.replace(pos, old_attr.size(), new_attr);
    }
}

// 给小部件内的图标 Image 加上与桌面应用图标一致的圆角。
bool add_icon_corner_radius(std::string& manifest) {
    size_t search = 0;
    for (;;) {
        const size_t tag_start = manifest.find("<Image", search);
        if (tag_start == std::string::npos) return false;
        const size_t tag_end = manifest.find('>', tag_start);
        if (tag_end == std::string::npos) return false;
        const std::string tag = manifest.substr(tag_start, tag_end - tag_start + 1);
        const std::string marker = "h=\"#view_height * 0.48\"";
        if (tag.find(marker) != std::string::npos) {
            if (tag.find("cornerRadiusExp") != std::string::npos) return false;
            const size_t h_pos = tag_start + tag.find(marker);
            manifest.insert(h_pos + marker.size(),
                            " cornerRadiusExp=\"#view_height * 0.114\"");
            return true;
        }
        search = tag_end;
    }
}

struct ZipEntry {
    std::string name;
    uint16_t flags = 0;
    uint16_t method = 0;
    uint16_t mod_time = 0;
    uint16_t mod_date = 0;
    uint32_t crc = 0;
    uint32_t comp_size = 0;
    uint32_t uncomp_size = 0;
    uint32_t external_attr = 0;
    uint16_t version_made = 20;
    uint16_t version_needed = 20;
    std::vector<uint8_t> data;
};

pthread_mutex_t g_maml_patch_mutex = PTHREAD_MUTEX_INITIALIZER;
struct MamlPatchGuard {
    MamlPatchGuard() { pthread_mutex_lock(&g_maml_patch_mutex); }
    ~MamlPatchGuard() { pthread_mutex_unlock(&g_maml_patch_mutex); }
};

bool patch_maml_zip(const char* path, int mode) {
    // mode: 0 = 2:1 letterbox, 1 = scale 1x1 icon
    MamlPatchGuard guard;
    FILE* fp = fopen(path, "rb");
    if (fp == nullptr) return false;
    fseek(fp, 0, SEEK_END);
    const long len = ftell(fp);
    fseek(fp, 0, SEEK_SET);
    if (len <= 0 || len > 4 * 1024 * 1024) {
        fclose(fp);
        return false;
    }
    std::vector<uint8_t> buf(static_cast<size_t>(len));
    if (fread(buf.data(), 1, buf.size(), fp) != buf.size()) {
        fclose(fp);
        return false;
    }
    fclose(fp);

    size_t eocd = std::string::npos;
    const size_t min_eocd = buf.size() > 65557 ? buf.size() - 65557 : 0;
    for (size_t i = buf.size() - 22 + 1; i-- > min_eocd;) {
        if (read_u32(buf.data() + i) == 0x06054b50u) {
            eocd = i;
            break;
        }
    }
    if (eocd == std::string::npos) return false;
    const uint16_t entries = read_u16(buf.data() + eocd + 10);
    const uint32_t cd_offset = read_u32(buf.data() + eocd + 16);
    if (entries == 0 || entries == 0xffff || cd_offset >= buf.size()) return false;

    std::vector<ZipEntry> items;
    items.reserve(entries);
    size_t p = cd_offset;
    bool manifest_found = false;
    bool changed = false;
    for (uint16_t i = 0; i < entries; ++i) {
        if (p + 46 > buf.size() || read_u32(buf.data() + p) != 0x02014b50u) return false;
        ZipEntry e;
        e.version_made = read_u16(buf.data() + p + 4);
        e.version_needed = read_u16(buf.data() + p + 6);
        e.flags = read_u16(buf.data() + p + 8);
        e.method = read_u16(buf.data() + p + 10);
        e.mod_time = read_u16(buf.data() + p + 12);
        e.mod_date = read_u16(buf.data() + p + 14);
        e.crc = read_u32(buf.data() + p + 16);
        e.comp_size = read_u32(buf.data() + p + 20);
        e.uncomp_size = read_u32(buf.data() + p + 24);
        const uint16_t name_len = read_u16(buf.data() + p + 28);
        const uint16_t extra_len = read_u16(buf.data() + p + 30);
        const uint16_t comment_len = read_u16(buf.data() + p + 32);
        e.external_attr = read_u32(buf.data() + p + 38);
        const uint32_t local_off = read_u32(buf.data() + p + 42);
        if (p + 46 + name_len + extra_len + comment_len > buf.size()) return false;
        e.name.assign(reinterpret_cast<const char*>(buf.data() + p + 46), name_len);
        if (local_off + 30 > buf.size() || read_u32(buf.data() + local_off) != 0x04034b50u) {
            return false;
        }
        const uint16_t l_name = read_u16(buf.data() + local_off + 26);
        const uint16_t l_extra = read_u16(buf.data() + local_off + 28);
        const size_t data_off = static_cast<size_t>(local_off) + 30 + l_name + l_extra;
        if (data_off + e.comp_size > buf.size()) return false;
        e.data.assign(buf.begin() + data_off, buf.begin() + data_off + e.comp_size);
        if (e.name == "manifest.xml") {
            manifest_found = true;
            std::vector<uint8_t> inflated;
            if (e.method == 0) {
                inflated.assign(e.data.begin(), e.data.end());
            } else if (e.method == 8) {
                if (!inflate_raw(e.data.data(), e.data.size(), inflated, e.uncomp_size)) {
                    return false;
                }
            } else {
                return false;
            }
            std::string manifest(reinterpret_cast<const char*>(inflated.data()), inflated.size());
            if (mode == 0) {
                const std::string before = manifest;
                patch_letterbox_manifest(manifest, 2);
                changed = manifest != before;
            } else if (mode == 2) {
                const std::string before = manifest;
                patch_letterbox_manifest(manifest, 4);
                changed = manifest != before;
            } else {
                const std::string before = manifest;
                if (manifest.find("#view_height * 0.48") == std::string::npos) {
                    replace_manifest_icon_scale(manifest);
                }
                add_icon_corner_radius(manifest);
                changed = manifest != before;
            }
            if (changed) {
                e.method = 0;
                e.flags &= static_cast<uint16_t>(~0x8u);
                e.data.assign(manifest.begin(), manifest.end());
                e.comp_size = static_cast<uint32_t>(e.data.size());
                e.uncomp_size = static_cast<uint32_t>(e.data.size());
                e.crc = static_cast<uint32_t>(
                    crc32(0L, reinterpret_cast<const Bytef*>(e.data.data()),
                          static_cast<uInt>(e.data.size())));
            }
        }
        items.push_back(std::move(e));
        p += 46 + name_len + extra_len + comment_len;
    }
    if (!manifest_found || !changed) return false;

    std::vector<uint8_t> out;
    struct Written {
        uint32_t offset;
        const ZipEntry* e;
    };
    std::vector<Written> written;
    written.reserve(items.size());
    for (const auto& e : items) {
        Written w{static_cast<uint32_t>(out.size()), &e};
        written.push_back(w);
        append_u32(out, 0x04034b50u);
        append_u16(out, e.version_needed);
        append_u16(out, e.flags & static_cast<uint16_t>(~0x8u));
        append_u16(out, e.method);
        append_u16(out, e.mod_time);
        append_u16(out, e.mod_date);
        append_u32(out, e.crc);
        append_u32(out, e.comp_size);
        append_u32(out, e.uncomp_size);
        append_u16(out, static_cast<uint16_t>(e.name.size()));
        append_u16(out, 0);
        out.insert(out.end(), e.name.begin(), e.name.end());
        out.insert(out.end(), e.data.begin(), e.data.end());
    }
    const size_t cd_start = out.size();
    for (const auto& w : written) {
        const auto& e = *w.e;
        append_u32(out, 0x02014b50u);
        append_u16(out, e.version_made);
        append_u16(out, e.version_needed);
        append_u16(out, e.flags & static_cast<uint16_t>(~0x8u));
        append_u16(out, e.method);
        append_u16(out, e.mod_time);
        append_u16(out, e.mod_date);
        append_u32(out, e.crc);
        append_u32(out, e.comp_size);
        append_u32(out, e.uncomp_size);
        append_u16(out, static_cast<uint16_t>(e.name.size()));
        append_u16(out, 0);
        append_u16(out, 0);
        append_u16(out, 0);
        append_u16(out, 0);
        append_u32(out, e.external_attr);
        append_u32(out, w.offset);
        out.insert(out.end(), e.name.begin(), e.name.end());
    }
    const size_t cd_size = out.size() - cd_start;
    append_u32(out, 0x06054b50u);
    append_u16(out, 0);
    append_u16(out, 0);
    append_u16(out, static_cast<uint16_t>(items.size()));
    append_u16(out, static_cast<uint16_t>(items.size()));
    append_u32(out, static_cast<uint32_t>(cd_size));
    append_u32(out, static_cast<uint32_t>(cd_start));
    append_u16(out, 0);

    std::string tmp = std::string(path) + ".fancytmp";
    FILE* wf = fopen(tmp.c_str(), "wb");
    if (wf == nullptr) return false;
    const bool ok = fwrite(out.data(), 1, out.size(), wf) == out.size();
    fclose(wf);
    if (!ok) {
        unlink(tmp.c_str());
        return false;
    }
    chmod(tmp.c_str(), 0600);
    if (rename(tmp.c_str(), path) != 0) {
        unlink(tmp.c_str());
        return false;
    }
    return true;
}

struct MamlPatchContext {
    int patched = 0;
};

int maml_row_callback(void* data, int argc, char** argv, char** /*cols*/) {
    if (argc < 7) return 0;
    auto* ctx = static_cast<MamlPatchContext*>(data);
    const int span_x = argv[2] ? atoi(argv[2]) : 0;
    const int span_y = argv[3] ? atoi(argv[3]) : 0;
    const int cfg_x = argv[4] ? atoi(argv[4]) : 0;
    const int cfg_y = argv[5] ? atoi(argv[5]) : 0;
    const char* uri = argv[6];
    if (uri == nullptr || uri[0] == '\0') return 0;
    const size_t uri_len = strlen(uri);
    const auto ends_with = [uri, uri_len](const char* suffix) {
        const size_t n = strlen(suffix);
        return uri_len >= n && strcmp(uri + uri_len - n, suffix) == 0;
    };
    // 只处理手机版 2x1 设计被缩进 1x1 格的 MAML（如女性健康、手机管家）；
    // 以及手机版 4x1 设计被缩进 2x1 格的 MAML（如世界时钟）。
    // 这些都归「解锁手机版小部件」开关。
    if (g_flags.phoneWidgets) {
        if (span_x == 1 && span_y == 1 && cfg_x == 2 && cfg_y == 1 &&
            ends_with("widget_2x1")) {
            if (patch_maml_zip(uri, 0)) ctx->patched++;
        } else if (span_x == 2 && span_y == 1 && cfg_x == 4 && cfg_y == 1 &&
                   ends_with("widget_4x1")) {
            if (patch_maml_zip(uri, 2)) ctx->patched++;
        }
    }
    // 所有 1x1 的快捷功能卡片都按 manifest 里的整格图标特征处理；
    // 归属「解锁快捷功能小组件」开关；不匹配的 1x1 小部件会直接跳过。
    if (g_flags.shortcutWidgets && ends_with("widget_1x1")) {
        if (patch_maml_zip(uri, 1)) ctx->patched++;
    }
    return 0;
}

bool patch_maml_widgets_in_db(const SqliteApi& api, const char* path) {
    void* db = nullptr;
    const int flags = kSqliteOpenReadWrite | kSqliteOpenFullMutex;
    if (api.open_v2(path, &db, flags, nullptr) != 0 || db == nullptr) {
        if (db != nullptr) api.close(db);
        return false;
    }
    if (api.busy_timeout != nullptr) api.busy_timeout(db, 1500);
    MamlPatchContext ctx;
    const char* sql =
        "SELECT title, label, spanX, spanY, widgetConfigSpanX, widgetConfigSpanY, uri "
        "FROM favorites WHERE itemType = 19 AND uri IS NOT NULL;";
    api.exec(db, sql, reinterpret_cast<void*>(maml_row_callback), &ctx, nullptr);
    api.close(db);
    if (ctx.patched > 0) {
        char msg[128];
        snprintf(msg, sizeof(msg), "maml_patched count=%d", ctx.patched);
        widget_migrate_log(msg);
    }
    return true;
}

// ---------------- 新添加小部件的 MAML 资源监听 ----------------
// 数据库迁移只在桌面进程启动时执行一次；用户在桌面运行时新加的小部件
// 会由桌面进程自己下载/解压到 files/maml/res/<user>/<product>/<ver>/<product>/。
// 这里用 inotify 监听该目录，新资源落盘后按同样规则打补丁（幂等）。

struct MamlWatchNode {
    int wd;
    std::string path;
    int depth;
};

std::vector<MamlWatchNode> g_maml_watches;
int g_maml_inotify_fd = -1;

void try_patch_watched_maml(const std::string& path, const char* name) {
    if (name == nullptr) return;
    if (strcmp(name, "widget_2x1") == 0) {
        if (g_flags.phoneWidgets) patch_maml_zip(path.c_str(), 0);
    } else if (strcmp(name, "widget_4x1") == 0) {
        if (g_flags.phoneWidgets) patch_maml_zip(path.c_str(), 2);
    } else if (strcmp(name, "widget_1x1") == 0) {
        if (g_flags.shortcutWidgets) patch_maml_zip(path.c_str(), 1);
    } else {
        return;
    }
}

void add_maml_watch_tree(const char* dir, int depth) {
    if (g_maml_inotify_fd < 0) return;
    const int wd = inotify_add_watch(
        g_maml_inotify_fd, dir,
        IN_CREATE | IN_MOVED_TO | IN_CLOSE_WRITE | IN_DELETE_SELF | IN_ONLYDIR);
    if (wd < 0) return;
    bool known = false;
    for (const auto& node : g_maml_watches) {
        if (node.wd == wd) {
            known = true;
            break;
        }
    }
    if (!known) g_maml_watches.push_back(MamlWatchNode{wd, dir, depth});

    DIR* d = opendir(dir);
    if (d == nullptr) return;
    struct dirent* ent = nullptr;
    while ((ent = readdir(d)) != nullptr) {
        const char* name = ent->d_name;
        if (strcmp(name, ".") == 0 || strcmp(name, "..") == 0) continue;
        const std::string child = std::string(dir) + "/" + name;
        bool is_dir = ent->d_type == DT_DIR;
        if (ent->d_type == DT_UNKNOWN) {
            struct stat st{};
            if (stat(child.c_str(), &st) == 0 && S_ISDIR(st.st_mode)) is_dir = true;
        }
        if (is_dir) {
            if (depth > 0) add_maml_watch_tree(child.c_str(), depth - 1);
        } else {
            // 补扫已经落盘的文件，避免监听刚加上时错过创建事件。
            try_patch_watched_maml(child, name);
        }
    }
    closedir(d);
}

void* maml_watch_thread_main(void*) {
    const char* base = "/data/user_de/0/com.miui.home/files/maml/res/0";
    bool ready = false;
    for (int attempt = 0; attempt < 30; ++attempt) {
        const int fd = inotify_init1(IN_CLOEXEC);
        if (fd >= 0) {
            g_maml_inotify_fd = fd;
            g_maml_watches.clear();
            add_maml_watch_tree(base, 3);
            if (!g_maml_watches.empty()) {
                ready = true;
                break;
            }
            close(fd);
            g_maml_inotify_fd = -1;
        }
        struct timespec ts = {2, 0};
        nanosleep(&ts, nullptr);
    }
    if (!ready) return nullptr;

    char buf[4096] __attribute__((aligned(__alignof__(struct inotify_event))));
    for (;;) {
        const ssize_t len = read(g_maml_inotify_fd, buf, sizeof(buf));
        if (len <= 0) {
            if (len < 0 && errno == EINTR) continue;
            break;
        }
        for (char* p = buf; p < buf + len;) {
            const struct inotify_event* ev =
                reinterpret_cast<const struct inotify_event*>(p);
            p += sizeof(struct inotify_event) + ev->len;
            int idx = -1;
            for (size_t i = 0; i < g_maml_watches.size(); ++i) {
                if (g_maml_watches[i].wd == ev->wd) {
                    idx = static_cast<int>(i);
                    break;
                }
            }
            if (idx < 0) continue;
            if (ev->mask & IN_IGNORED) {
                g_maml_watches.erase(g_maml_watches.begin() + idx);
                continue;
            }
            if (ev->len == 0 || ev->name[0] == '\0') continue;
            const int node_depth = g_maml_watches[idx].depth;
            const std::string path = g_maml_watches[idx].path + "/" + ev->name;
            if (ev->mask & IN_ISDIR) {
                if ((ev->mask & (IN_CREATE | IN_MOVED_TO)) && node_depth > 0) {
                    add_maml_watch_tree(path.c_str(), node_depth - 1);
                }
            } else if (ev->mask & (IN_CLOSE_WRITE | IN_MOVED_TO)) {
                try_patch_watched_maml(path, ev->name);
            }
        }
    }
    close(g_maml_inotify_fd);
    g_maml_inotify_fd = -1;
    return nullptr;
}

void start_maml_watcher() {
    static int started = 0;
    if (__atomic_exchange_n(&started, 1, __ATOMIC_SEQ_CST)) return;
    pthread_t tid;
    if (pthread_create(&tid, nullptr, maml_watch_thread_main, nullptr) == 0) {
        pthread_detach(tid);
    } else {
        __atomic_store_n(&started, 0, __ATOMIC_SEQ_CST);
    }
}

bool load_sqlite_api(SqliteApi* api) {
    void* lib = dlopen("libmisqlite3.so", RTLD_NOW);
    if (lib == nullptr) lib = dlopen("/system_ext/lib64/libmisqlite3.so", RTLD_NOW);
    if (lib == nullptr) lib = dlopen("libsqlite.so", RTLD_NOW);
    if (lib == nullptr) {
        LOGW("widget migrate: sqlite library unavailable (%s)", dlerror());
        widget_migrate_log("sqlite_library_unavailable");
        return false;
    }
    api->open_v2 = reinterpret_cast<int (*)(const char*, void**, int, const char*)>(
        dlsym(lib, "sqlite3_open_v2"));
    api->close = reinterpret_cast<int (*)(void*)>(dlsym(lib, "sqlite3_close"));
    api->exec = reinterpret_cast<int (*)(void*, const char*, void*, void*, void**)>(
        dlsym(lib, "sqlite3_exec"));
    api->busy_timeout = reinterpret_cast<int (*)(void*, int)>(dlsym(lib, "sqlite3_busy_timeout"));
    if (api->open_v2 == nullptr || api->close == nullptr || api->exec == nullptr) {
        LOGW("widget migrate: sqlite symbols unavailable");
        widget_migrate_log("sqlite_symbols_unavailable");
        return false;
    }
    return true;
}

bool migrate_widgets_in_db(const SqliteApi& api, const char* path) {
    void* db = nullptr;
    const int flags = kSqliteOpenReadWrite | kSqliteOpenFullMutex;
    if (api.open_v2(path, &db, flags, nullptr) != 0 || db == nullptr) {
        widget_migrate_log("db_open_failed");
        if (db != nullptr) api.close(db);
        return false;
    }
    if (api.busy_timeout != nullptr) api.busy_timeout(db, 1500);
    if (g_flags.phoneWidgets) {
        const int rc = api.exec(db, "BEGIN IMMEDIATE;", nullptr, nullptr, nullptr);
        if (rc != 0) {
            widget_migrate_log("db_begin_failed");
            api.close(db);
            return false;
        }
        const int rc1 = api.exec(db, kWidgetSpanSql, nullptr, nullptr, nullptr);
        const int rc2 = api.exec(db, kWidgetConfigSql, nullptr, nullptr, nullptr);
        if (rc1 == 0 && rc2 == 0) {
            api.exec(db, "COMMIT;", nullptr, nullptr, nullptr);
            LOGI("widget migrate: db=%s ok", path);
        } else {
            api.exec(db, "ROLLBACK;", nullptr, nullptr, nullptr);
            widget_migrate_log("db_update_failed");
            api.close(db);
            return false;
        }
    }
    api.close(db);
    return patch_maml_widgets_in_db(api, path);
}

bool maybe_migrate_widgets() {
    if (!g_flags.phoneWidgets && !g_flags.shortcutWidgets) return false;
    start_maml_watcher();
    if (__atomic_load_n(&g_widget_migration_done, __ATOMIC_ACQUIRE)) return true;
    bool expected = false;
    if (!__atomic_compare_exchange_n(&g_widget_migration_running, &expected, true,
                                     false, __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE)) {
        return false;
    }
    bool any_done = false;
    SqliteApi api{};
    if (load_sqlite_api(&api)) {
        const char* dirs[] = {
            "/data/user_de/0/com.miui.home/databases",
            "/data/user/0/com.miui.home/databases",
            "/data/data/com.miui.home/databases",
        };
        for (const char* dir : dirs) {
            DIR* d = opendir(dir);
            if (d == nullptr) continue;
            struct dirent* ent = nullptr;
            while ((ent = readdir(d)) != nullptr) {
                const char* name = ent->d_name;
                const size_t len = strlen(name);
                if (len < 3 || strcmp(name + len - 3, ".db") != 0) continue;
                if (strncmp(name, "launcher", 8) != 0 && strncmp(name, "small_launcher", 14) != 0) {
                    continue;
                }
                char path[512];
                snprintf(path, sizeof(path), "%s/%s", dir, name);
                if (migrate_widgets_in_db(api, path)) any_done = true;
            }
            closedir(d);
        }
    }
    __atomic_store_n(&g_widget_migration_running, false, __ATOMIC_RELEASE);
    if (any_done) {
        __atomic_store_n(&g_widget_migration_done, true, __ATOMIC_RELEASE);
        LOGI("widget migrate: done");
    }
    return any_done;
}

// ---------------- ELF 定位 ----------------

bool parse_elf(uintptr_t map_start, ElfImage* out) {
    ElfW(Ehdr) eh;
    memcpy(&eh, reinterpret_cast<const void*>(map_start), sizeof(eh));
    if (memcmp(eh.e_ident, ELFMAG, SELFMAG) != 0) return false;
    if (eh.e_ident[EI_CLASS] != ELFCLASS64) return false;
    if (eh.e_machine != EM_AARCH64) return false;
    if (eh.e_type != ET_DYN) return false;
    if (eh.e_phentsize != sizeof(ElfW(Phdr)) || eh.e_phnum == 0 || eh.e_phnum > 96) {
        return false;
    }

    const auto* ph = reinterpret_cast<const ElfW(Phdr)*>(map_start + eh.e_phoff);
    uintptr_t vaddr0 = 0;
    bool found_first_load = false;
    for (int i = 0; i < eh.e_phnum; ++i) {
        if (ph[i].p_type == PT_LOAD && ph[i].p_offset == 0) {
            vaddr0 = static_cast<uintptr_t>(ph[i].p_vaddr);
            found_first_load = true;
            break;
        }
    }
    if (!found_first_load) return false;

    out->base = map_start - vaddr0;
    out->ph = ph;
    out->phnum = eh.e_phnum;
    return true;
}

bool pattern_word_matches(uint32_t found, const PatternWord& expected) {
    return expected.mask == 0 || (found & expected.mask) == (expected.value & expected.mask);
}

// 在 ELF 的可执行段里扫描特征；要求唯一命中，返回目标指令地址。
bool find_site(uintptr_t base, const ElfImage& elf, const SiteSpec& spec, uintptr_t* out) {
    int hits = 0;
    uintptr_t found = 0;
    const int count = spec.count;
    for (int i = 0; i < elf.phnum && hits <= 1; ++i) {
        const ElfW(Phdr)& p = elf.ph[i];
        if (p.p_type != PT_LOAD || (p.p_flags & PF_X) == 0) continue;
        if (p.p_memsz < static_cast<uint64_t>(count) * sizeof(uint32_t)) continue;
        const auto* words = reinterpret_cast<const uint32_t*>(base + p.p_vaddr);
        const size_t word_count = static_cast<size_t>(p.p_memsz / sizeof(uint32_t));
        for (size_t wi = 0; wi + static_cast<size_t>(count) <= word_count; ++wi) {
            bool matched = true;
            for (int j = 0; j < count; ++j) {
                if (!pattern_word_matches(words[wi + j], spec.words[j])) {
                    matched = false;
                    break;
                }
            }
            if (!matched) continue;
            ++hits;
            found = base + p.p_vaddr +
                    (wi + static_cast<size_t>(spec.target_index)) * sizeof(uint32_t);
            if (hits > 1) break;
        }
    }
    if (hits == 1) {
        *out = found;
        return true;
    }
    if (hits > 1) LOGW("%s: pattern matched %d times, skip", spec.name, hits);
    return false;
}

// 只要当前开关需要的任一主特征命中，就认为这个 ELF 是 libapp.so。
bool candidate_has_required_pattern(uintptr_t base, const ElfImage& elf) {
    uintptr_t site = 0;
    if (g_flags.unlock && find_site(base, elf, kCanInterceptSite, &site)) return true;
    if (g_flags.optimize && find_site(base, elf, kSupportPASite, &site)) return true;
    if (g_flags.dockRecentEnabled && find_site(base, elf, kDockRecentMaxSite, &site)) return true;
    if (g_flags.dockWindowsStyle && find_site(base, elf, kDockBoundsChangedSite, &site)) return true;
    return false;
}

struct LibSearch {
    uintptr_t base;
    bool found;
};

int find_libapp_dlopen_cb(dl_phdr_info* info, size_t, void* data) {
    const char* name = info->dlpi_name;
    if (name == nullptr || name[0] == '\0') return 0;
    const char* slash = strrchr(name, '/');
    // dlopen 情况下 linker 里的名字是 ".../base.apk!/lib/arm64-v8a/libapp.so"
    if (slash == nullptr || strcmp(slash, "/libapp.so") != 0) return 0;
    auto* out = static_cast<LibSearch*>(data);
    out->base = static_cast<uintptr_t>(info->dlpi_addr);
    out->found = true;
    return 1;
}

// 桌面引擎是手动 mmap 的：扫 maps，找出映射开头就是 ELF 头、且可执行段能
// 命中补丁特征的那一段（即 libapp.so），返回它的加载偏置。
uintptr_t find_libapp_via_maps() {
    FILE* fp = fopen("/proc/self/maps", "r");
    if (fp == nullptr) return 0;
    char line[512];
    uintptr_t result = 0;
    while (fgets(line, sizeof(line), fp) != nullptr) {
        unsigned long long start = 0;
        unsigned long long end = 0;
        unsigned long long offset = 0;
        char perms[8] = {0};
        if (sscanf(line, "%llx-%llx %7s %llx", &start, &end, perms, &offset) != 4) continue;
        if (perms[0] != 'r') continue;
        // 只认 APK 里直接映射的 so（真机上 base.apk 的起止映射不止一个，
        // 只有 libapp.so 的第一段开头是 ELF 头）；独立 .so 文件也兼容。
        if (strstr(line, "base.apk") == nullptr && strstr(line, "/libapp.so") == nullptr) {
            continue;
        }

        ElfImage elf{0, nullptr, 0};
        if (!parse_elf(static_cast<uintptr_t>(start), &elf)) continue;
        if (!candidate_has_required_pattern(elf.base, elf)) continue;

        result = elf.base;
        LOGI("found libapp.so via maps: map=%p base=%p offset=0x%llx",
             reinterpret_cast<void*>(static_cast<uintptr_t>(start)),
             reinterpret_cast<void*>(elf.base), offset);
        break;
    }
    fclose(fp);
    return result;
}

uintptr_t find_libapp() {
    LibSearch search{0, false};
    dl_iterate_phdr(find_libapp_dlopen_cb, &search);
    if (search.found) {
        ElfImage elf{0, nullptr, 0};
        if (parse_elf(search.base, &elf) &&
            candidate_has_required_pattern(search.base, elf)) {
            return search.base;
        }
    }
    return find_libapp_via_maps();
}

// ---------------- 打补丁 ----------------

// TBZ/TBNZ 的 imm14 是 PC 相对的有符号偏移；B 的 imm26 同理。
bool decode_tbz_target(uintptr_t pc, uint32_t insn, uintptr_t* out) {
    const uint32_t op = insn & 0x7f000000u;
    if (op != 0x36000000u && op != 0x37000000u) return false;
    uint32_t imm14 = (insn >> 5) & 0x3fffu;
    if (imm14 & 0x2000u) imm14 |= 0xffffc000u;
    *out = pc + (static_cast<intptr_t>(static_cast<int32_t>(imm14)) << 2);
    return true;
}

bool encode_branch(uintptr_t from, uintptr_t to, uint32_t* out) {
    const intptr_t delta = static_cast<intptr_t>(to) - static_cast<intptr_t>(from);
    if ((delta & 3) != 0) return false;
    const int64_t imm = delta >> 2;
    if (imm < -(1LL << 25) || imm >= (1LL << 25)) return false;
    *out = 0x14000000u | (static_cast<uint32_t>(imm) & 0x03ffffffu);
    return true;
}

bool write_code_word(uintptr_t site, uint32_t value, const char* name) {
    auto* target = reinterpret_cast<uint32_t*>(site);
    const long ps = page_size();
    const uintptr_t page = site & ~static_cast<uintptr_t>(ps - 1);
    if (mprotect(reinterpret_cast<void*>(page), static_cast<size_t>(ps),
                 PROT_READ | PROT_WRITE | PROT_EXEC) != 0) {
        LOGE("%s: mprotect RWX failed", name);
        return false;
    }

    memcpy(target, &value, sizeof(value));
    __builtin___clear_cache(reinterpret_cast<char*>(target),
                            reinterpret_cast<char*>(target) + sizeof(value));

    if (mprotect(reinterpret_cast<void*>(page), static_cast<size_t>(ps),
                 PROT_READ | PROT_EXEC) != 0) {
        LOGE("%s: mprotect restore failed", name);
        return false;
    }

    uint32_t verify = 0;
    memcpy(&verify, target, sizeof(verify));
    if (verify != value) {
        LOGE("%s: verify failed (0x%08x)", name, verify);
        return false;
    }
    return true;
}

// 把目标位置的条件分支改成无条件 B，跳转到它原本的目标。
// force_true 仅用于调试变体（_isSupportPA 直接返回 true），沿用原相对偏移 +0x24。
bool apply_branch_patch(uintptr_t site, const char* name, bool force_true, ActiveSite* record) {
    auto* target = reinterpret_cast<uint32_t*>(site);
    uint32_t current = 0;
    memcpy(&current, target, sizeof(current));

    uint32_t replace = 0;
    if ((current & 0xfc000000u) == 0x14000000u) {
        // 已经是 B：可能是上一次已经打好的补丁，补全 record 以便 madvise 保护。
        replace = current;
        LOGI("%s: already patched", name);
    } else {
        uintptr_t dest = 0;
        if (force_true) {
            dest = site + 0x24;
        } else if (!decode_tbz_target(site, current, &dest)) {
            LOGE("%s: target 0x%08x is not tbz/tbnz, skip", name, current);
            return false;
        }

        if (!encode_branch(site, dest, &replace)) {
            LOGE("%s: branch target out of range", name);
            return false;
        }

        if (!write_code_word(site, replace, name)) return false;
        LOGI("%s: patched at %p (0x%08x -> 0x%08x)", name, static_cast<void*>(target),
             current, replace);
    }
    record->site = site;
    record->replace = replace;
    record->name = name;
    return true;
}

bool apply_value_patch(uintptr_t site, uint32_t value, const char* name, ActiveSite* record) {
    uint32_t current = 0;
    memcpy(&current, reinterpret_cast<const void*>(site), sizeof(current));
    if (current == value) {
        LOGI("%s: already patched", name);
    } else {
        if (!write_code_word(site, value, name)) return false;
        LOGI("%s: patched at %p (0x%08x -> 0x%08x)", name,
             reinterpret_cast<void*>(site), current, value);
    }
    record->site = site;
    record->replace = value;
    record->name = name;
    return true;
}

// 用 movz/movk x16 + br x16 覆盖目标函数前 5 条指令，跳到本库里的裸函数 stub。
bool apply_abs_jump(uintptr_t site, const void* fn, const char* name, ActiveSite* records, int* count) {
    const uintptr_t addr = reinterpret_cast<uintptr_t>(fn);
    const uint32_t words[5] = {
        0xd2800010u | (static_cast<uint32_t>(addr & 0xffffu) << 5),
        0xf2a00010u | (static_cast<uint32_t>((addr >> 16) & 0xffffu) << 5),
        0xf2c00010u | (static_cast<uint32_t>((addr >> 32) & 0xffffu) << 5),
        0xf2e00010u | (static_cast<uint32_t>((addr >> 48) & 0xffffu) << 5),
        0xd61f0200u,
    };
    for (int i = 0; i < 5; ++i) {
        if (!apply_value_patch(site + static_cast<uintptr_t>(i) * 4u, words[i], name,
                               &records[*count])) {
            return false;
        }
        ++*count;
    }
    return true;
}

bool ensure_site_patched(const ActiveSite& s) {
    uint32_t current = 0;
    memcpy(&current, reinterpret_cast<const void*>(s.site), sizeof(current));
    if (current == s.replace) return true;
    LOGI("%s: re-patch at %p (0x%08x -> 0x%08x)", s.name,
         reinterpret_cast<void*>(s.site), current, s.replace);
    return write_code_word(s.site, s.replace, s.name);
}

// 调用方持有 g_patch_mutex。
void publish_patch_state_locked() {
    pthread_mutex_lock(&g_state_mutex);
    g_pub_count = g_active_count;
    for (int i = 0; i < g_active_count; ++i) g_pub_sites[i] = g_active_sites[i];
    __atomic_store_n(&g_patched, g_libapp_base != 0 ? 1 : 0, __ATOMIC_RELEASE);
    pthread_mutex_unlock(&g_state_mutex);
}

// 调用方持有 g_patch_mutex。负责找 libapp.so 并打补丁；已定位过就只校验/重打。
bool ensure_patched_locked() {
    if (g_libapp_base != 0) {
        bool ok = true;
        for (int i = 0; i < g_active_count; ++i) {
            if (!ensure_site_patched(g_active_sites[i])) ok = false;
        }
        return ok;
    }

    uintptr_t base = find_libapp();
    if (base == 0) {
        static int miss_logs = 0;
        if (miss_logs < 3) {
            ++miss_logs;
            LOGI("libapp.so not mapped yet (will patch on load event)");
        }
        return false;
    }

    ElfImage elf{0, nullptr, 0};
    if (!parse_elf(base, &elf)) {
        LOGE("libapp.so ELF header parse failed at %p", reinterpret_cast<void*>(base));
        return false;
    }

    int count = 0;
    if (g_flags.unlock) {
        int patched = 0;
        const SiteSpec* specs[] = {
            &kCanInterceptSite,
            &kFindActiveGuardASite,
            &kFindActiveGuardBSite,
        };
        for (const SiteSpec* spec : specs) {
            uintptr_t site = 0;
            if (!find_site(base, elf, *spec, &site)) {
                LOGW("%s: pattern not found", spec->name);
                continue;
            }
            if (apply_branch_patch(site, spec->name, false, &g_active_sites[count])) {
                ++count;
                ++patched;
            }
        }
        LOGI("unlock done: %d/3", patched);
    }
    if (g_flags.optimize) {
        uintptr_t site = 0;
        if (!find_site(base, elf, kSupportPASite, &site)) {
            LOGW("%s: pattern not found", kSupportPASite.name);
        } else {
            const bool force_true = g_flags.optimizeVariant == 1;
            const bool ok = apply_branch_patch(site, kSupportPASite.name, force_true,
                                               &g_active_sites[count]);
            if (ok) ++count;
            LOGI("optimize done (variant=%d): %d/1", g_flags.optimizeVariant, ok ? 1 : 0);
        }
    }
    if (g_flags.dockRecentEnabled && g_flags.dockRecent >= 0 && g_flags.dockRecent <= 10) {
        uintptr_t site = 0;
        if (!find_site(base, elf, kDockRecentMaxSite, &site)) {
            LOGW("%s: pattern not found", kDockRecentMaxSite.name);
        } else {
            const uint32_t recent = static_cast<uint32_t>(g_flags.dockRecent);
            const uint32_t mov = 0xd2800000u | ((recent & 0xffffu) << 5);
            int ok_count = 0;
            if (apply_value_patch(site, mov, "dock_recent/mov", &g_active_sites[count])) {
                ++count;
                ++ok_count;
            }
            if (ok_count == 1 &&
                apply_value_patch(site + 4, 0xd65f03c0u, "dock_recent/ret",
                                  &g_active_sites[count])) {
                ++count;
                ++ok_count;
            }
            LOGI("dock recent done: count=%d ok=%d/2", g_flags.dockRecent, ok_count);
        }
    }
    if (g_flags.dockWindowsStyle) {
        uintptr_t bounds_site = 0;
        uintptr_t radius_site = 0;
        uintptr_t margin_site = 0;
        if (!find_site(base, elf, kDockBoundsChangedSite, &bounds_site) ||
            !find_site(base, elf, kDockRadiusSite, &radius_site) ||
            !find_site(base, elf, kDockTotalMarginSite, &margin_site)) {
            LOGW("dock win style: unsupported launcher layout, skipped");
        } else if (bounds_site + 0x591724u != base + 0x19d1458u) {
            LOGW("dock win style: unexpected launcher build, skipped");
        } else {
            g_fancy_is_laptop_fn = base + 0x19d1458u;
            g_fancy_dock_grid_cfg_fn = base + 0x81f3dcu;
            uint32_t lp0 = 0, lp1 = 0;
            memcpy(&lp0, reinterpret_cast<const void*>(g_fancy_is_laptop_fn), 4);
            memcpy(&lp1, reinterpret_cast<const void*>(g_fancy_is_laptop_fn + 4), 4);
            // 校验本功能依赖的固定函数入口（1675 版），避免在其他版本上写坏代码。
            const uintptr_t fixed_sites[] = {
                base + 0x117d4b0u,  // HotSeatsConstants2.hotSeatsHeight
                base + 0x10396b4u,  // GlobalHotseatWindowManager.dockWindowHeight
                base + 0x117d23cu,  // GlobalHotseatWindowManager._buildDockLayout
            };
            bool fixed_ok = true;
            for (uintptr_t site : fixed_sites) {
                uint32_t w0 = 0;
                memcpy(&w0, reinterpret_cast<const void*>(site), 4);
                if (w0 != 0xa9bf79fdu) {
                    fixed_ok = false;
                    break;
                }
            }
            uint32_t bgp_w0 = 0;
            memcpy(&bgp_w0, reinterpret_cast<const void*>(base + 0x143eedcu), 4);
            if (bgp_w0 != 0xfc5983a0u) fixed_ok = false;
            if (lp0 != 0xa9bf79fdu || lp1 != 0xaa0f03fdu || !fixed_ok) {
                LOGW("dock win style: isLaptopMode check failed, skipped");
            } else {
                g_fancy_dock_target_height = 0.0;
                g_fancy_dock_bounds_resume = bounds_site + 0x14;
                g_fancy_margin_resume = margin_site + 0x14;
                g_fancy_radius_resume = radius_site + 0x14;
                bool ok = apply_abs_jump(bounds_site, reinterpret_cast<const void*>(&fancy_dock_bounds_hook), "dock_win/bounds", g_active_sites, &count);
                ok = apply_abs_jump(margin_site, reinterpret_cast<const void*>(&fancy_margin_hook), "dock_win/margin", g_active_sites, &count) && ok;
                ok = apply_abs_jump(radius_site, reinterpret_cast<const void*>(&fancy_radius_hook), "dock_win/radius", g_active_sites, &count) && ok;
                ok = apply_abs_jump(base + 0x117d4b0u, reinterpret_cast<const void*>(&fancy_hotseats_height_hook), "dock_win/hotseats_height", g_active_sites, &count) && ok;
                g_fancy_dock_height_resume = base + 0x10396c8u;
                ok = apply_abs_jump(base + 0x10396b4u, reinterpret_cast<const void*>(&fancy_dock_height_hook), "dock_win/height", g_active_sites, &count) && ok;
                g_fancy_dock_layout_resume = base + 0x117d250u;
                ok = apply_abs_jump(base + 0x117d23cu, reinterpret_cast<const void*>(&fancy_dock_layout_hook), "dock_win/layout", g_active_sites, &count) && ok;
                g_fancy_dock_bgparams_resume = base + 0x143eef0u;
                ok = apply_abs_jump(base + 0x143eedcu, reinterpret_cast<const void*>(&fancy_dock_bgparams_hook), "dock_win/bgparams", g_active_sites, &count) && ok;
                // 工作台模式额外高度 3 处归零（只改 isLaptopMode 分支里的常量 load）。
                const SiteSpec* extra_specs[] = {
                    &kDockExtraHeightSite,
                    &kDockDockWindowHeightSite,
                    &kDockRelayoutSite,
                };
                for (const SiteSpec* spec : extra_specs) {
                    uintptr_t site = 0;
                    if (!find_site(base, elf, *spec, &site)) {
                        LOGW("%s: pattern not found", spec->name);
                        ok = false;
                        continue;
                    }
                    const uint32_t zero = (site == 0) ? 0 : 0x9e6703e0u;
                    // kDockExtraHeightSite 是 d0（fmov d0,xzr），另外两处是 d1（fmov d1,xzr）
                    const uint32_t word = spec == &kDockExtraHeightSite ? zero : 0x9e6703e1u;
                    if (apply_value_patch(site, word, "dock_win/extra0", &g_active_sites[count])) {
                        ++count;
                    } else {
                        ok = false;
                    }
                }
                LOGI("dock win style done: ok=%d", ok ? 1 : 0);
            }
        }
    }

    if (count > 0) {
        g_libapp_base = base;
        g_active_count = count;
        publish_patch_state_locked();
        LOGI("libapp patched: base=%p sites=%d", reinterpret_cast<void*>(base), count);
        return true;
    }
    LOGW("libapp found at %p but no site patched, will retry", reinterpret_cast<void*>(base));
    return false;
}

// ---------------- 引擎库 GOT hook（事件驱动补丁维护）----------------

using MadviseFn = int (*)(void*, size_t, int);
using MunmapFn = int (*)(void*, size_t);
using MmapFn = void* (*)(void*, size_t, int, int, int, off_t);
using MprotectFn = int (*)(void*, size_t, int);
using DlopenFn = void* (*)(const char*, int);
using AndroidDlopenExtFn = void* (*)(const char*, int, const void*);

MadviseFn g_real_madvise = nullptr;
MunmapFn g_real_munmap = nullptr;
MmapFn g_real_mmap = nullptr;
MprotectFn g_real_mprotect = nullptr;
DlopenFn g_real_dlopen = nullptr;
AndroidDlopenExtFn g_real_android_dlopen_ext = nullptr;
bool g_hooks_installed = false;
thread_local int t_hook_depth = 0;

void ensure_ready();
int hook_madvise(void* addr, size_t len, int advice);
int hook_munmap(void* addr, size_t len);
void* hook_mmap(void* addr, size_t len, int prot, int flags, int fd, off_t offset);
int hook_mprotect(void* addr, size_t len, int prot);
void* hook_dlopen(const char* filename, int flags);
void* hook_android_dlopen_ext(const char* filename, int flags, const void* extinfo);

struct LibInfo {
    uintptr_t base;
    const ElfW(Phdr)* phdr;
    int phnum;
};

int find_flutter_cb(dl_phdr_info* info, size_t, void* data) {
    const char* name = info->dlpi_name;
    if (name == nullptr) return 0;
    const char* slash = strrchr(name, '/');
    const char* base_name = slash != nullptr ? slash + 1 : name;
    if (strcmp(base_name, "libhyper_os_flutter.so") != 0) return 0;
    auto* out = static_cast<LibInfo*>(data);
    out->base = static_cast<uintptr_t>(info->dlpi_addr);
    out->phdr = info->dlpi_phdr;
    out->phnum = info->dlpi_phnum;
    return 1;
}

// dynamic 表里的 d_ptr 在不同 linker 上可能是链接期虚拟地址，也可能已被加上
// load bias；两种都兼容。
uintptr_t resolve_dyn_ptr(uintptr_t base, uintptr_t value) {
    if (value >= base && value - base < 0x20000000ULL) return value;
    return base + value;
}

bool patch_got_entry(uintptr_t slot, void* replacement, void** original_out,
                     const char* symbol, uintptr_t lib_base) {
    auto** got = reinterpret_cast<void**>(slot);
    void* orig = *got;
    if (orig == replacement) return true;

    void* call_target = orig;
    if (call_target == nullptr ||
        (call_target >= reinterpret_cast<void*>(lib_base) &&
         call_target < reinterpret_cast<void*>(lib_base + 0x20000000ULL))) {
        // 极少数情况下拿到的是未解析的 PLT stub，退回 dlsym 拿真实地址。
        call_target = dlsym(RTLD_DEFAULT, symbol);
    }
    if (call_target == nullptr) {
        LOGW("got hook %s: cannot resolve original", symbol);
        return false;
    }
    if (*original_out == nullptr) *original_out = call_target;

    const long ps = page_size();
    const uintptr_t page = slot & ~static_cast<uintptr_t>(ps - 1);
    if (mprotect(reinterpret_cast<void*>(page), static_cast<size_t>(ps),
                 PROT_READ | PROT_WRITE) != 0) {
        LOGW("got hook %s: mprotect RW failed", symbol);
        return false;
    }
    __atomic_store_n(got, replacement, __ATOMIC_RELEASE);
    __builtin___clear_cache(reinterpret_cast<char*>(got),
                            reinterpret_cast<char*>(got) + sizeof(void*));
    mprotect(reinterpret_cast<void*>(page), static_cast<size_t>(ps), PROT_READ);
    return true;
}

// 调用方持有 g_patch_mutex。
bool install_flutter_hooks_locked() {
    if (g_hooks_installed) return true;
    LibInfo info{0, nullptr, 0};
    dl_iterate_phdr(find_flutter_cb, &info);
    if (info.base == 0 || info.phdr == nullptr) return false;

    const ElfW(Dyn)* dyn = nullptr;
    for (int i = 0; i < info.phnum; ++i) {
        if (info.phdr[i].p_type == PT_DYNAMIC) {
            dyn = reinterpret_cast<const ElfW(Dyn)*>(info.base + info.phdr[i].p_vaddr);
            break;
        }
    }
    if (dyn == nullptr) return false;

    uintptr_t symtab = 0;
    uintptr_t strtab = 0;
    uintptr_t jmprel = 0;
    size_t pltrelsz = 0;
    int pltrel = 0;
    for (const ElfW(Dyn)* d = dyn; d->d_tag != DT_NULL; ++d) {
        switch (d->d_tag) {
            case DT_SYMTAB:
                symtab = resolve_dyn_ptr(info.base, d->d_un.d_ptr);
                break;
            case DT_STRTAB:
                strtab = resolve_dyn_ptr(info.base, d->d_un.d_ptr);
                break;
            case DT_JMPREL:
                jmprel = resolve_dyn_ptr(info.base, d->d_un.d_ptr);
                break;
            case DT_PLTRELSZ:
                pltrelsz = d->d_un.d_val;
                break;
            case DT_PLTREL:
                pltrel = static_cast<int>(d->d_un.d_val);
                break;
            default:
                break;
        }
    }
    if (symtab == 0 || strtab == 0 || jmprel == 0 || pltrelsz == 0 ||
        pltrel != DT_RELA) {
        LOGW("flutter hooks: dynamic table incomplete (symtab=%p strtab=%p jmprel=%p sz=%zu rel=%d)",
             reinterpret_cast<void*>(symtab), reinterpret_cast<void*>(strtab),
             reinterpret_cast<void*>(jmprel), pltrelsz, pltrel);
        return false;
    }

    struct HookTarget {
        const char* name;
        void* replacement;
        void** original;
    };
    HookTarget targets[] = {
        {"madvise", reinterpret_cast<void*>(&hook_madvise),
         reinterpret_cast<void**>(&g_real_madvise)},
        {"munmap", reinterpret_cast<void*>(&hook_munmap),
         reinterpret_cast<void**>(&g_real_munmap)},
        {"mmap", reinterpret_cast<void*>(&hook_mmap),
         reinterpret_cast<void**>(&g_real_mmap)},
        {"mprotect", reinterpret_cast<void*>(&hook_mprotect),
         reinterpret_cast<void**>(&g_real_mprotect)},
        {"dlopen", reinterpret_cast<void*>(&hook_dlopen),
         reinterpret_cast<void**>(&g_real_dlopen)},
        {"android_dlopen_ext", reinterpret_cast<void*>(&hook_android_dlopen_ext),
         reinterpret_cast<void**>(&g_real_android_dlopen_ext)},
    };

    const auto* rela = reinterpret_cast<const ElfW(Rela)*>(jmprel);
    const size_t count = pltrelsz / sizeof(ElfW(Rela));
    const auto* syms = reinterpret_cast<const ElfW(Sym)*>(symtab);
    const char* strs = reinterpret_cast<const char*>(strtab);
    int hooked = 0;
    for (size_t i = 0; i < count; ++i) {
        const uint32_t sym_idx = static_cast<uint32_t>(ELF64_R_SYM(rela[i].r_info));
        const char* name = strs + syms[sym_idx].st_name;
        for (auto& t : targets) {
            if (strcmp(name, t.name) != 0) continue;
            const uintptr_t slot =
                resolve_dyn_ptr(info.base, static_cast<uintptr_t>(rela[i].r_offset));
            if (patch_got_entry(slot, t.replacement, t.original, t.name, info.base)) {
                ++hooked;
                LOGI("flutter got hook: %s @%p", t.name,
                     reinterpret_cast<void*>(slot));
            }
            break;
        }
    }
    if (hooked == 0) {
        LOGW("flutter hooks: no GOT entries hooked");
        return false;
    }
    g_hooks_installed = true;
    LOGI("flutter hooks installed: %d at base=%p", hooked,
         reinterpret_cast<void*>(info.base));
    return true;
}

// 把当前已发布补丁页去重、排序后拷贝出来。只短暂持有 g_state_mutex。
int snapshot_patch_pages(uintptr_t* out, int max) {
    const long ps = page_size();
    const uintptr_t mask = ~static_cast<uintptr_t>(ps - 1);
    pthread_mutex_lock(&g_state_mutex);
    int n = 0;
    for (int i = 0; i < g_pub_count && n < max; ++i) {
        const uintptr_t p = g_pub_sites[i].site & mask;
        bool dup = false;
        for (int j = 0; j < n; ++j) {
            if (out[j] == p) {
                dup = true;
                break;
            }
        }
        if (!dup) out[n++] = p;
    }
    pthread_mutex_unlock(&g_state_mutex);
    for (int i = 1; i < n; ++i) {
        const uintptr_t v = out[i];
        int j = i - 1;
        while (j >= 0 && out[j] > v) {
            out[j + 1] = out[j];
            --j;
        }
        out[j + 1] = v;
    }
    return n;
}

bool should_protect_advice(int advice) {
    if (advice == MADV_DONTNEED) return true;
#ifdef MADV_FREE
    if (advice == MADV_FREE) return true;
#endif
    return false;
}

// 对 [start,end) 按补丁页切分：补丁页跳过，其余区间逐个调用真实系统调用。
template <typename Fn>
int call_skipping_patch_pages(uintptr_t start, uintptr_t end,
                              const uintptr_t* pages, int page_count, Fn fn) {
    const uintptr_t ps = static_cast<uintptr_t>(page_size());
    uintptr_t cur = start;
    int ret = 0;
    for (int i = 0; i < page_count; ++i) {
        const uintptr_t p = pages[i];
        if (p < start) continue;
        if (p >= end) break;
        if (p > cur) {
            ret = fn(reinterpret_cast<void*>(cur), static_cast<size_t>(p - cur));
            if (ret != 0) return ret;
        }
        cur = p + ps;
    }
    if (cur < end) {
        ret = fn(reinterpret_cast<void*>(cur), static_cast<size_t>(end - cur));
    }
    return ret;
}

int hook_madvise(void* addr, size_t len, int advice) {
    if (g_real_madvise == nullptr) return -1;
    if (should_protect_advice(advice) && len > 0) {
        const uintptr_t start = reinterpret_cast<uintptr_t>(addr);
        const long ps = page_size();
        if ((start & static_cast<uintptr_t>(ps - 1)) == 0) {
            uintptr_t pages[32];
            const int n = snapshot_patch_pages(pages, 32);
            if (n > 0) {
                const uintptr_t end = start + len;
                bool overlap = false;
                for (int i = 0; i < n; ++i) {
                    if (pages[i] >= start && pages[i] < end) {
                        overlap = true;
                        break;
                    }
                }
                if (overlap) {
                    const int ret = call_skipping_patch_pages(
                        start, end, pages, n,
                        [advice](void* a, size_t l) {
                            return g_real_madvise(a, l, advice);
                        });
                    static int protect_logs = 0;
                    if (protect_logs < 8) {
                        ++protect_logs;
                        LOGI("madvise skip patch page: addr=%p len=%zu advice=%d ret=%d",
                             addr, len, advice, ret);
                    }
                    return ret;
                }
            }
        }
    }
    return g_real_madvise(addr, len, advice);
}

int hook_munmap(void* addr, size_t len) {
    if (g_real_munmap == nullptr) return -1;
    if (len > 0) {
        const uintptr_t start = reinterpret_cast<uintptr_t>(addr);
        const long ps = page_size();
        if ((start & static_cast<uintptr_t>(ps - 1)) == 0) {
            uintptr_t pages[32];
            const int n = snapshot_patch_pages(pages, 32);
            if (n > 0) {
                const uintptr_t end = start + len;
                bool overlap = false;
                for (int i = 0; i < n; ++i) {
                    if (pages[i] >= start && pages[i] < end) {
                        overlap = true;
                        break;
                    }
                }
                if (overlap) {
                    const int ret = call_skipping_patch_pages(
                        start, end, pages, n,
                        [](void* a, size_t l) { return g_real_munmap(a, l); });
                    static int unmap_logs = 0;
                    if (unmap_logs < 8) {
                        ++unmap_logs;
                        LOGI("munmap skip patch page: addr=%p len=%zu ret=%d",
                             addr, len, ret);
                    }
                    return ret;
                }
            }
        }
    }
    return g_real_munmap(addr, len);
}

void maybe_patch_after_load() {
    if (t_hook_depth > 0) return;
    if (!__atomic_load_n(&g_active, __ATOMIC_ACQUIRE)) return;
    if (__atomic_load_n(&g_patched, __ATOMIC_ACQUIRE)) return;
    ++t_hook_depth;
    ensure_ready();
    --t_hook_depth;
}

void* hook_mmap(void* addr, size_t len, int prot, int flags, int fd, off_t offset) {
    if (g_real_mmap == nullptr) return MAP_FAILED;
    void* result = g_real_mmap(addr, len, prot, flags, fd, offset);
    if (result != MAP_FAILED && (prot & PROT_EXEC) != 0 &&
        (flags & MAP_ANONYMOUS) == 0) {
        maybe_patch_after_load();
    }
    return result;
}

int hook_mprotect(void* addr, size_t len, int prot) {
    if (g_real_mprotect == nullptr) return -1;
    const int result = g_real_mprotect(addr, len, prot);
    if (result == 0 && (prot & PROT_EXEC) != 0) {
        maybe_patch_after_load();
    }
    return result;
}

void* hook_dlopen(const char* filename, int flags) {
    if (g_real_dlopen == nullptr) return nullptr;
    if (t_hook_depth > 0) return g_real_dlopen(filename, flags);
    void* handle = g_real_dlopen(filename, flags);
    if (handle != nullptr) maybe_patch_after_load();
    return handle;
}

void* hook_android_dlopen_ext(const char* filename, int flags, const void* extinfo) {
    if (g_real_android_dlopen_ext == nullptr) return nullptr;
    if (t_hook_depth > 0) return g_real_android_dlopen_ext(filename, flags, extinfo);
    void* handle = g_real_android_dlopen_ext(filename, flags, extinfo);
    if (handle != nullptr) maybe_patch_after_load();
    return handle;
}

// 所有「需要重新确认补丁状态」的事件统一走这里：装 GOT hook + 找 libapp 打补丁
// （已定位则只校验/重打）。
void ensure_ready() {
    if (!__atomic_load_n(&g_active, __ATOMIC_ACQUIRE)) return;
    pthread_mutex_lock(&g_patch_mutex);
    const bool hooks = install_flutter_hooks_locked();
    const bool patched = ensure_patched_locked();
    if (g_libapp_base != 0) publish_patch_state_locked();
    pthread_mutex_unlock(&g_patch_mutex);
    (void)hooks;
    (void)patched;
}

enum FlagLoadResult {
    kFlagsUnavailable = 0,  // 文件读不到（开机早期 CE 存储还没挂载 / 用户未解锁）
    kFlagsActive = 1,       // 已读到且至少一个开关打开
    kFlagsOff = -1,         // 文件读到了，但两个开关都关
};

// 读取开关文件并激活；返回 FlagLoadResult。
//
// 关键：开机早期 com.miui.home 进程可能比 /storage/emulated/0（用户解锁后的
// CE 存储）更早就起来了，此时 read_flag_file 会失败。旧实现在第一次调用时
// 就把 started 钉死，导致这次失败之后所有后续通知都早退 —— 表现就是
// 「每次重启都要再重启一次系统桌面才生效」（手动重启桌面时存储已挂载）。
// 所以这里失败时**不**缓存失败态，由重试线程/后续事件反复调用直到读到开关。
// 文件读一次很便宜，不会刷日志。
int ensure_flags_loaded() {
    if (__atomic_load_n(&g_active, __ATOMIC_ACQUIRE)) return kFlagsActive;
    pthread_mutex_lock(&g_patch_mutex);
    int result = __atomic_load_n(&g_active, __ATOMIC_ACQUIRE) ? kFlagsActive
                                                             : kFlagsUnavailable;
    if (result != kFlagsActive) {
        Flags flags = {false, false, 0, false, false, false, 3, false, false};
        const int found = read_flag_file(&flags);
        if (found && (flags.unlock || flags.optimize)) {
            g_flags = flags;
            __atomic_store_n(&g_active, true, __ATOMIC_RELEASE);
            result = kFlagsActive;
            LOGI("switches on: unlock=%d optimize=%d variant=%d, patching on load events",
                 flags.unlock, flags.optimize, flags.optimizeVariant);
        } else if (found) {
            result = kFlagsOff;
            static int off_logs = 0;
            if (off_logs < 2) {
                ++off_logs;
                LOGI("switches off (unlock=%d optimize=%d), skip", flags.unlock, flags.optimize);
            }
        } else {
            result = kFlagsUnavailable;
            static int wait_logs = 0;
            if (wait_logs < 4) {
                ++wait_logs;
                LOGI("switches file unavailable, will retry");
            }
        }
    }
    pthread_mutex_unlock(&g_patch_mutex);
    return result;
}

// 补丁是否已经完成：开关已激活、libapp 已定位并打过补丁、引擎库 GOT hook 也装好。
// 调用方不要持有 g_patch_mutex。
bool patch_ready() {
    pthread_mutex_lock(&g_patch_mutex);
    const bool ok = __atomic_load_n(&g_active, __ATOMIC_ACQUIRE) &&
                    g_libapp_base != 0 && g_hooks_installed;
    pthread_mutex_unlock(&g_patch_mutex);
    return ok;
}

// 开机早期 native_init 可能在用户解锁前、或 Flutter 引擎库映射前就执行了。
// com.miui.home 的 APK 没有 classes.dex，LSPosed 的 Java 模块不会注入这个进程
// （HomeHooks / onHomeReady 实际不会被调用），所以不能依赖 Java 生命周期回调；
// 这里用一个后台线程在启动阶段补几次：先等开关文件可读（用户解锁/存储挂载），
// 激活后再等 libapp 映射并完成打补丁，完成后线程自行退出，不是常驻轮询。
//
// 等开关文件期间不设硬超时：用户可能开机后在锁屏停很久才解锁，而每秒一次
// open 失败的开销可以忽略（不持 wakelock，息屏休眠时线程自然停住）。
constexpr int kRetryPatchAttempts = 30;   // 开关可读后再等引擎/libapp 30 秒

void* retry_thread_main(void*) {
    int patch_attempts = 0;
    int waits = 0;
    for (;;) {
        // 前 30 秒每秒试一次，之后降频到 5 秒一次
        const long sleep_ms = waits < 30 ? 1000 : 5000;
        struct timespec ts = {sleep_ms / 1000, (sleep_ms % 1000) * 1000000L};
        nanosleep(&ts, nullptr);
        ++waits;

        const int st = ensure_flags_loaded();
        if (st == kFlagsOff) {
            LOGI("retry: switches off, stop");
            return nullptr;
        }
        if (st == kFlagsUnavailable) continue;

        maybe_migrate_widgets();
        ensure_ready();
        const bool widget_features = g_flags.phoneWidgets || g_flags.shortcutWidgets;
        if (patch_ready() &&
            (!widget_features ||
             __atomic_load_n(&g_widget_migration_done, __ATOMIC_ACQUIRE))) {
            LOGI("retry: ready (waits=%d)", waits);
            return nullptr;
        }
        if (++patch_attempts >= kRetryPatchAttempts) {
            LOGW("retry: give up after %d active attempts", patch_attempts);
            return nullptr;
        }
    }
}

void start_retry_thread() {
    static int retry_started = 0;
    if (__atomic_exchange_n(&retry_started, 1, __ATOMIC_SEQ_CST)) return;
    pthread_t tid;
    if (pthread_create(&tid, nullptr, retry_thread_main, nullptr) != 0) {
        __atomic_store_n(&retry_started, 0, __ATOMIC_SEQ_CST);
        LOGW("retry: pthread_create failed");
        return;
    }
    pthread_detach(tid);
    LOGI("retry: thread started");
}

void start_once() {
    // native_init 由 HyperOS Runtime native 模块加载器调用；模块里 __attribute__((constructor))
    // 在同样路径下不会执行（旧 hover 方案已证实），这里只作为兜底，可重复进入。
    if (!is_home_process()) {
        static int not_home_logged = 0;
        if (!__atomic_exchange_n(&not_home_logged, 1, __ATOMIC_SEQ_CST)) {
            LOGI("not com.miui.home process, skip");
        }
        return;
    }

    const int st = ensure_flags_loaded();
    if (st == kFlagsOff) return;
    if (st == kFlagsUnavailable) {
        start_retry_thread();
        return;
    }

    maybe_migrate_widgets();
    // 立即尝试一次：若此时引擎库 / libapp.so 已经映射，直接装 hook 并打补丁；
    // 否则交给后台重试线程等引擎/libapp 就绪。
    ensure_ready();
    const bool widget_done =
        !(g_flags.phoneWidgets || g_flags.shortcutWidgets) ||
        __atomic_load_n(&g_widget_migration_done, __ATOMIC_ACQUIRE);
    if (!patch_ready() || !widget_done) start_retry_thread();
}

}  // namespace

// LSPosed / HyperOS Runtime 的 native_init.list 走「手动映射 + 调用 native_init」
// 这条路：库里的 .init_array 不会被执行，所以入口必须显式导出。
// 注意：在 hyperos_runtime 进程里实测，框架只会调用 native_init（不会跑构造函数），
// 因此启动逻辑全部挂在 native_init 上；constructor 保留为普通 dlopen 场景的兜底。
extern "C" __attribute__((visibility("default"))) void* native_init(void* /*entries*/) {
    start_once();
    return nullptr;
}

// Launcher onCreate/onResume 以及用户解锁广播通知：此时 libhyper_os_flutter.so
// 肯定已经映射、CE 存储也已可用，装 GOT hook 并补一次补丁（幂等）。
// 开机早期开关文件可能还读不到，所以每次通知都会重新尝试激活。
extern "C" __attribute__((visibility("default")))
void Java_io_github_skyshadowhero_fancypad_hooks_HomeNativeBridge_onHomeReady(
    JNIEnv* /*env*/, jclass /*clazz*/) {
    start_once();
    if (!__atomic_load_n(&g_active, __ATOMIC_ACQUIRE)) return;
    LOGI("home_ready notified");
    ensure_ready();
}

__attribute__((constructor)) static void on_library_loaded() {
    start_once();
}
