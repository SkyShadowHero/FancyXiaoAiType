// com.miui.home「平板端负一屏优化 / 解锁平板负一屏」运行时补丁。
//
// 桌面是 Flutter 应用：Java 层没有负一屏逻辑，业务全在 libapp.so 的 Dart AOT
// 里，所以只能改内存里的机器码。本库由 LSPosed 的 HyperOS Runtime native 模块
// 机制加载（META-INF/xposed/native_init.list 登记 + 调用 native_init），改的是
// 系统桌面 8.01.03（RELEASE-8.01.03.1029-261123-12081903-R，
// libapp.so BuildID 4f1bdaed820e3dbb15d9051241b0f9f7，2026-12-08）里两组判定：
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
// 为防止桌面换版本后偏移恰好撞上别的指令，除目标字本身的原始字节外，还校验
// 同一函数相邻的 4 条指令（见 kOptimizeGuards）；任何一条对不上就整组放弃。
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
// 三处滑出补丁所在地址同时充当「版本指纹」：定位 libapp.so 时要求这三处都是
// 原始指令或已打补丁后的指令；新补丁另行做目标字 + 上下文校验。任何一步失败
// 都只跳过对应补丁，绝不把无关函数改坏。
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
//      base.apk 里的那一段，再用 ELF 程序头确认三处 vaddr 都落在可执行段内。
//
// 开关读取：LSPosed 的 RemotePreferences 存在 /data/adb/lspd（root 0644），
// 这个进程读不到；模块 App 往 /sdcard/Android/media/<自己包名>/ 写文件不需要
// 权限，com.miui.home 又拿到了 MANAGE_EXTERNAL_STORAGE，可以直接读。

#include <android/log.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <link.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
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

struct Patch {
    uint32_t vaddr;
    uint32_t expect;
    uint32_t replace;
    const char* name;
};

struct Guard {
    uint32_t vaddr;
    uint32_t expect;
};

// 小端 32 位指令字：a1 02 20 37 => 0x372002a1 等。
constexpr Patch kUnlockPatches[] = {
    {0x1b41588u, 0x372002a1u, 0x14000015u, "canInterceptTouch/isPad"},
    {0x1406004u, 0x372001a0u, 0x1400000du, "_findActiveController/guardA"},
    {0x14060a0u, 0x362001a0u, 0x1400000du, "_findActiveController/guardB"},
};
constexpr int kUnlockPatchCount =
    static_cast<int>(sizeof(kUnlockPatches) / sizeof(kUnlockPatches[0]));

// 解锁「智能助理设置」：_SettingsPageState._isSupportPA 的 isPad 拒绝分支。
//   0x1e3f0b0: tbnz w1,#4,0x1e3f0bc  (0x37200061)  ; isPad==false 才继续
//   0x1e3f0b4: add  x0,x22,#0x30     (0x9100c2c0)  ; 返回 false
//   0x1e3f0b8: b    0x1bd5c88
// 改成无条件跳到 0x1e3f0bc（继续走非平板的支持性检查）。
constexpr Patch kOptimizePatchesBypassPad[] = {
    {0x1e3f0b0u, 0x37200061u, 0x14000003u, "_isSupportPA/isPad->continue"},
};
// 调试变体：直接跳到「返回 true」（0x1e3f0d4: add x0,x22,#0x20; b ExitFrame）。
// 用来确认 _isSupportPA 之后的逻辑（Rx 状态 → 设置项）是否还卡别的条件。
constexpr Patch kOptimizePatchesForceTrue[] = {
    {0x1e3f0b0u, 0x37200061u, 0x14000009u, "_isSupportPA/force-true"},
};
constexpr int kOptimizePatchCount = 1;

// 优化补丁的上下文校验：同一函数里相邻指令必须与 8.01.03 一致，
// 避免换版本后 0x1e3f0b0 恰好落在别的函数里被误改。
constexpr Guard kOptimizeGuards[] = {
    {0x1e3f0b4u, 0x9100c2c0u},  // add  x0, x22, #0x30   (isPad 时返回 false)
    {0x1e3f0bc, 0xaa0003e1u},   // mov  x1, x0           (非平板路径起点)
    {0x1e3f0c8u, 0xb8423001u},  // ldur w1, [x0, #0x23]  (DeviceTypeManager 字段)
    {0x1e3f0d4u, 0x910082c0u},  // add  x0, x22, #0x20   (返回 true)
};
constexpr int kOptimizeGuardCount =
    static_cast<int>(sizeof(kOptimizeGuards) / sizeof(kOptimizeGuards[0]));

struct ElfImage {
    uintptr_t base;        // 加载偏置（vaddr 0 对应的运行时地址）
    const ElfW(Phdr)* ph;  // 内存里的程序头表
    int phnum;
};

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
// 作用域内所有进程，别的进程里没必要起等待线程。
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

bool elf_covers_exec(const ElfImage& elf, uint32_t vaddr) {
    for (int i = 0; i < elf.phnum; ++i) {
        const ElfW(Phdr)& p = elf.ph[i];
        if (p.p_type != PT_LOAD) continue;
        if ((p.p_flags & PF_X) == 0) continue;
        uint64_t begin = p.p_vaddr;
        uint64_t end = begin + p.p_memsz;
        if (vaddr >= begin && static_cast<uint64_t>(vaddr) + 4 <= end) return true;
    }
    return false;
}

// 三处滑出补丁的 vaddr 必须都在同一个 ELF 的可执行段里；
// libapp_launcher.so（约 16MB）因为不够大，会被这一步自然排除。
bool elf_contains_all_patches(const ElfImage& elf) {
    for (const Patch& patch : kUnlockPatches) {
        if (!elf_covers_exec(elf, patch.vaddr)) return false;
    }
    return true;
}

bool range_is_mapped_readable(uintptr_t address, size_t size) {
    FILE* fp = fopen("/proc/self/maps", "r");
    if (fp == nullptr) return false;
    char line[512];
    bool ok = false;
    while (fgets(line, sizeof(line), fp) != nullptr) {
        unsigned long long start = 0;
        unsigned long long end = 0;
        char perms[8] = {0};
        if (sscanf(line, "%llx-%llx %7s", &start, &end, perms) != 3) continue;
        if (perms[0] != 'r') continue;
        if (address >= start && address + size <= end) {
            ok = true;
            break;
        }
    }
    fclose(fp);
    return ok;
}

bool targets_are_mapped(uintptr_t base) {
    for (const Patch& patch : kUnlockPatches) {
        if (!range_is_mapped_readable(base + patch.vaddr, sizeof(uint32_t))) return false;
    }
    return true;
}

// 候选 ELF 的三处滑出补丁位置必须是「原始指令」或「已打过补丁的指令」。
// 这是最后一道保险：偏移/指令对不上（桌面换了版本）就不认这个 ELF。
bool candidate_matches(uintptr_t base) {
    for (const Patch& patch : kUnlockPatches) {
        uint32_t current = 0;
        memcpy(&current, reinterpret_cast<const void*>(base + patch.vaddr), sizeof(current));
        if (current != patch.expect && current != patch.replace) return false;
    }
    return true;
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

// 桌面引擎是手动 mmap 的：扫 maps，找出映射开头就是 ELF 头、并且包含全部
// 三处补丁地址的那一段（即 libapp.so），返回它的加载偏置。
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
        if (!elf_contains_all_patches(elf)) continue;
        if (!targets_are_mapped(elf.base)) continue;
        if (!candidate_matches(elf.base)) continue;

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
    if (search.found && targets_are_mapped(search.base) && candidate_matches(search.base)) {
        return search.base;
    }
    return find_libapp_via_maps();
}

// ---------------- 打补丁 ----------------

bool apply_patch(uintptr_t base, const Patch& patch) {
    auto* target = reinterpret_cast<uint32_t*>(base + patch.vaddr);
    uint32_t current = 0;
    memcpy(&current, target, sizeof(current));

    if (current == patch.replace) {
        LOGI("%s: already patched", patch.name);
        return true;
    }
    if (current != patch.expect) {
        LOGE("%s: unexpected 0x%08x at %p, skip", patch.name, current,
             static_cast<void*>(target));
        return false;
    }

    const long page_size = sysconf(_SC_PAGESIZE);
    const uintptr_t page =
        reinterpret_cast<uintptr_t>(target) & ~static_cast<uintptr_t>(page_size - 1);
    if (mprotect(reinterpret_cast<void*>(page), static_cast<size_t>(page_size),
                 PROT_READ | PROT_WRITE | PROT_EXEC) != 0) {
        LOGE("%s: mprotect RWX failed", patch.name);
        return false;
    }

    memcpy(target, &patch.replace, sizeof(patch.replace));
    __builtin___clear_cache(reinterpret_cast<char*>(target),
                            reinterpret_cast<char*>(target) + sizeof(patch.replace));

    if (mprotect(reinterpret_cast<void*>(page), static_cast<size_t>(page_size),
                 PROT_READ | PROT_EXEC) != 0) {
        LOGE("%s: mprotect restore failed", patch.name);
        return false;
    }

    uint32_t verify = 0;
    memcpy(&verify, target, sizeof(verify));
    if (verify != patch.replace) {
        LOGE("%s: verify failed (0x%08x)", patch.name, verify);
        return false;
    }
    LOGI("%s: patched at %p", patch.name, static_cast<void*>(target));
    return true;
}

// 优化补丁的版本校验：目标字（expect/replace）由 apply_patch 校验，
// 这里额外校验同一函数里的相邻指令，全部对上才允许打。
bool optimize_context_matches(uintptr_t base) {
    for (int i = 0; i < kOptimizeGuardCount; ++i) {
        const Guard& g = kOptimizeGuards[i];
        if (!range_is_mapped_readable(base + g.vaddr, sizeof(uint32_t))) return false;
        uint32_t current = 0;
        memcpy(&current, reinterpret_cast<const void*>(base + g.vaddr), sizeof(current));
        if (current != g.expect) {
            LOGW("optimize guard 0x%x mismatch: 0x%08x (want 0x%08x)", g.vaddr, current,
                 g.expect);
            return false;
        }
    }
    return true;
}

int apply_patches(uintptr_t base, const Patch* patches, int count) {
    int patched = 0;
    for (int i = 0; i < count; ++i) {
        if (apply_patch(base, patches[i])) ++patched;
    }
    return patched;
}

Flags g_flags = {false, false, 0};

void* worker(void*) {
    // libapp.so 一般由桌面引擎在进程启动后很快映射进来；桌面进程也可能被系统
    // 在后台提前拉起，这里最多等 30 秒（每 100ms 查一次 maps）。
    uintptr_t base = 0;
    for (int i = 0; i < 300; ++i) {
        base = find_libapp();
        if (base != 0) break;
        usleep(100 * 1000);
    }
    if (base == 0) {
        LOGW("libapp.so not mapped after timeout, give up");
        return nullptr;
    }

    if (g_flags.unlock) {
        int patched = apply_patches(base, kUnlockPatches, kUnlockPatchCount);
        LOGI("unlock done: %d/%d", patched, kUnlockPatchCount);
    }
    if (g_flags.optimize) {
        const Patch* set = kOptimizePatchesBypassPad;
        if (g_flags.optimizeVariant == 1) set = kOptimizePatchesForceTrue;
        if (optimize_context_matches(base)) {
            int patched = apply_patches(base, set, kOptimizePatchCount);
            LOGI("optimize done (variant=%d): %d/%d", g_flags.optimizeVariant, patched,
                 kOptimizePatchCount);
        } else {
            LOGE("optimize skipped: libapp.so is not the expected 8.01.03 build");
        }
    }
    return nullptr;
}

void start_once() {
    // native_init 由 HyperOS Runtime native 模块加载器调用；模块里 __attribute__((constructor))
    // 在同样路径下不会执行（旧 hover 方案已证实），这里只作为兜底，并防重入。
    static int started = 0;
    if (__atomic_exchange_n(&started, 1, __ATOMIC_SEQ_CST)) return;

    if (!is_home_process()) {
        LOGI("not com.miui.home process, skip");
        return;
    }

    Flags flags = {false, false, 0};
    int found = read_flag_file(&flags);
    if (!found || (!flags.unlock && !flags.optimize)) {
        LOGI("switches off (file=%d unlock=%d optimize=%d), skip", found, flags.unlock,
             flags.optimize);
        return;
    }
    g_flags = flags;
    LOGI("switches on: unlock=%d optimize=%d variant=%d, waiting for libapp.so",
         flags.unlock, flags.optimize, flags.optimizeVariant);

    pthread_t thread;
    if (pthread_create(&thread, nullptr, worker, nullptr) == 0) {
        pthread_detach(thread);
    } else {
        LOGE("pthread_create failed");
    }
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

__attribute__((constructor)) static void on_library_loaded() {
    start_once();
}
