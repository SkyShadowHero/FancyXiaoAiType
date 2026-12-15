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

struct Patch {
    uintptr_t site;
    const char* name;
};

Flags g_flags = {false, false, 0};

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

// 把目标位置的条件分支改成无条件 B，跳转到它原本的目标。
// force_true 仅用于调试变体（_isSupportPA 直接返回 true），沿用原相对偏移 +0x24。
bool apply_branch_patch(uintptr_t site, const char* name, bool force_true) {
    auto* target = reinterpret_cast<uint32_t*>(site);
    uint32_t current = 0;
    memcpy(&current, target, sizeof(current));

    if ((current & 0xfc000000u) == 0x14000000u) {
        LOGI("%s: already patched", name);
        return true;
    }

    uintptr_t dest = 0;
    if (force_true) {
        dest = site + 0x24;
    } else if (!decode_tbz_target(site, current, &dest)) {
        LOGE("%s: target 0x%08x is not tbz/tbnz, skip", name, current);
        return false;
    }

    uint32_t replace = 0;
    if (!encode_branch(site, dest, &replace)) {
        LOGE("%s: branch target out of range", name);
        return false;
    }

    const long page_size = sysconf(_SC_PAGESIZE);
    const uintptr_t page =
        static_cast<uintptr_t>(site) & ~static_cast<uintptr_t>(page_size - 1);
    if (mprotect(reinterpret_cast<void*>(page), static_cast<size_t>(page_size),
                 PROT_READ | PROT_WRITE | PROT_EXEC) != 0) {
        LOGE("%s: mprotect RWX failed", name);
        return false;
    }

    memcpy(target, &replace, sizeof(replace));
    __builtin___clear_cache(reinterpret_cast<char*>(target),
                            reinterpret_cast<char*>(target) + sizeof(replace));

    if (mprotect(reinterpret_cast<void*>(page), static_cast<size_t>(page_size),
                 PROT_READ | PROT_EXEC) != 0) {
        LOGE("%s: mprotect restore failed", name);
        return false;
    }

    uint32_t verify = 0;
    memcpy(&verify, target, sizeof(verify));
    if (verify != replace) {
        LOGE("%s: verify failed (0x%08x)", name, verify);
        return false;
    }
    LOGI("%s: patched at %p (0x%08x -> 0x%08x)", name, static_cast<void*>(target),
         current, replace);
    return true;
}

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

    ElfImage elf{0, nullptr, 0};
    if (!parse_elf(base, &elf)) {
        LOGE("libapp.so ELF header parse failed at %p", reinterpret_cast<void*>(base));
        return nullptr;
    }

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
            if (apply_branch_patch(site, spec->name, false)) ++patched;
        }
        LOGI("unlock done: %d/3", patched);
    }
    if (g_flags.optimize) {
        uintptr_t site = 0;
        if (!find_site(base, elf, kSupportPASite, &site)) {
            LOGW("%s: pattern not found", kSupportPASite.name);
        } else {
            const bool force_true = g_flags.optimizeVariant == 1;
            const bool ok = apply_branch_patch(site, kSupportPASite.name, force_true);
            LOGI("optimize done (variant=%d): %d/1", g_flags.optimizeVariant, ok ? 1 : 0);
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
