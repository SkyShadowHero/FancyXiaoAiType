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
//   home_optimize=1  智能助理小部件网格优化开关（由智能助理自己的 Hook 读取）
// 两项独立；缺省/读不到都按关处理。旧文件只写 `home_unlock=1` 时照旧只打三处。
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
#include <dlfcn.h>
#include <elf.h>
#include <fcntl.h>
#include <jni.h>
#include <link.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/types.h>
#include <time.h>
#include <unistd.h>

#define TAG "FancyPadHome"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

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
Flags g_flags = {false, false, 0};
bool g_active = false;
pthread_mutex_t g_patch_mutex = PTHREAD_MUTEX_INITIALIZER;
pthread_mutex_t g_state_mutex = PTHREAD_MUTEX_INITIALIZER;

uintptr_t g_libapp_base = 0;
ActiveSite g_active_sites[4];
int g_active_count = 0;

// 给 hook 快速路径看的已发布快照（只在 g_state_mutex 下读写）
ActiveSite g_pub_sites[4];
int g_pub_count = 0;
int g_patched = 0;  // atomic：是否已经完成过一次 libapp 定位/打补丁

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
                // 小部件网格开关，桌面侧这里不使用
                found = true;
            } else if (strncmp(line, "home_optimize_variant=", 22) == 0) {
                out->optimizeVariant = atoi(line + 22);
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
            uintptr_t pages[4];
            const int n = snapshot_patch_pages(pages, 4);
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
            uintptr_t pages[4];
            const int n = snapshot_patch_pages(pages, 4);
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
        Flags flags = {false, false, 0};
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

        ensure_ready();
        if (patch_ready()) {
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

    // 立即尝试一次：若此时引擎库 / libapp.so 已经映射，直接装 hook 并打补丁；
    // 否则交给后台重试线程等引擎/libapp 就绪。
    ensure_ready();
    if (!patch_ready()) start_retry_thread();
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
