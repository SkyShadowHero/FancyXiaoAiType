// com.miui.home「解锁平板负一屏」运行时补丁。
//
// 桌面是 Flutter 应用：Java 层没有 dex，逻辑全在 libapp.so 的 Dart AOT 与
// libapp_launcher.so 的 Rust 里，所以只能改内存里的机器码。这里改的是三处
// 「平板就别想用负一屏」的判定分支（系统桌面 8.01.03 / libapp.so 2026-12-08）：
//
//   0x1b41588  AssistantSwipeController.canInterceptTouch
//              `tbnz w1,#4,+0x54`（DeviceConfig[0xeb] 的 isPad 位）→ `B 0x1b415dc`
//              即 isPad 时也走「返回 true」那条路。
//   0x1406004  OverlayGetxController._findActiveController 守卫 A 的拒绝分支
//              → `B 0x1406038`（0x1400000D），跳过拒绝。
//   0x14060a0  同一函数守卫 B 的拒绝分支 → `B 0x14060d4`（0x1400000D）。
//
// 三处都先比对原始字节再写：桌面版本一变（偏移/指令不同）就整体放弃，
// 绝不把别的函数改坏。写入前 mprotect 成 RWX，写完刷指令缓存再还原 R-X。
//
// ## 怎么找 libapp.so
//
// 这台机器的桌面引擎**不是**用 dlopen 加载 libapp.so 的：它把 base.apk 里那段
// 未压缩的 ELF 直接 mmap 成几块（/proc/self/maps 里只看到 base.apk 的偏移，
// 名字里没有 libapp.so），所以 `dl_iterate_phdr` 找不到它。这里改成：
//
//   1. 先按传统 dlopen 情况找一遍（通用）；
//   2. 找不到就扫 /proc/self/maps，找出「映射开头是 AArch64 ELF 头」且在
//      base.apk 里的那一段，再用 ELF 程序头确认三处 vaddr 都落在可执行段内。
//
// 开关状态从模块 App 写出的文件读：LSPosed 的 RemotePreferences 存在
// /data/adb/lspd（root 0644），这个进程读不到；而模块 App 往
// /sdcard/Android/media/<自己包名>/ 写文件不需要任何权限，
// com.miui.home 又拿到了 MANAGE_EXTERNAL_STORAGE，可以直接读。

#include <android/log.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <link.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

#define TAG "FancyPadHome"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

// 模块 App 侧 HomeUnlockConfig 写入的内容：`home_unlock=1`。
// 多给几个等价路径，/storage/emulated/0 不可用时（早期启动、多用户）还能命中。
constexpr const char* kFlagPaths[] = {
    "/storage/emulated/0/Android/media/io.github.skyshadowhero.fancypad/home_unlock.conf",
    "/sdcard/Android/media/io.github.skyshadowhero.fancypad/home_unlock.conf",
    "/data/media/0/Android/media/io.github.skyshadowhero.fancypad/home_unlock.conf",
};

struct Patch {
    uint32_t vaddr;
    uint32_t expect;
    uint32_t replace;
    const char* name;
};

// 小端 32 位指令字：a1 02 20 37 => 0x372002a1 等。
constexpr Patch kPatches[] = {
    {0x1b41588u, 0x372002a1u, 0x14000015u, "canInterceptTouch/isPad"},
    {0x1406004u, 0x372001a0u, 0x1400000du, "_findActiveController/guardA"},
    {0x14060a0u, 0x362001a0u, 0x1400000du, "_findActiveController/guardB"},
};
constexpr int kPatchCount = static_cast<int>(sizeof(kPatches) / sizeof(kPatches[0]));

struct ElfImage {
    uintptr_t base;        // 加载偏置（vaddr 0 对应的运行时地址）
    const ElfW(Phdr)* ph;  // 内存里的程序头表
    int phnum;
};

// 1 = 开，0 = 关，-1 = 没读到/不认识。读不到时按关处理（宁可不解锁，也不乱改桌面）。
int read_unlock_flag() {
    char buf[256];
    for (const char* path : kFlagPaths) {
        int fd = open(path, O_RDONLY | O_CLOEXEC);
        if (fd < 0) continue;
        ssize_t n = read(fd, buf, sizeof(buf) - 1);
        close(fd);
        if (n <= 0) continue;
        buf[n] = '\0';
        if (strstr(buf, "home_unlock=1") != nullptr) return 1;
        if (strstr(buf, "home_unlock=0") != nullptr) return 0;
        // 只写了 "1" 也认
        if (strstr(buf, "1") != nullptr && strstr(buf, "0") == nullptr) return 1;
    }
    return -1;
}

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
    // 程序头表必须落在刚读到的第一个映射内（正常 ELF 都在第一页）。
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

// 三处 vaddr 必须都在同一个 ELF 的可执行段里；libapp_launcher.so（约 16MB）
// 因为不够大，会被这一步自然排除。
bool elf_contains_all_patches(const ElfImage& elf) {
    for (const Patch& patch : kPatches) {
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
    for (const Patch& patch : kPatches) {
        if (!range_is_mapped_readable(base + patch.vaddr, sizeof(uint32_t))) return false;
    }
    return true;
}

// 候选 ELF 的三处补丁位置必须是「原始指令」或「已打过补丁的指令」。
// 这是最后一道保险：偏移/指令对不上（桌面换了版本）就不认这个 ELF。
bool candidate_matches(uintptr_t base) {
    for (const Patch& patch : kPatches) {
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

    int patched = 0;
    for (const Patch& patch : kPatches) {
        if (apply_patch(base, patch)) ++patched;
    }
    LOGI("unlock done: %d/%d", patched, kPatchCount);
    return nullptr;
}

void start_once() {
    static bool started = false;
    if (started) return;
    started = true;

    const int flag = read_unlock_flag();
    if (flag != 1) {
        LOGI("unlock switch is off (flag=%d), skip", flag);
        return;
    }
    LOGI("unlock switch is on, waiting for libapp.so");

    pthread_t thread;
    if (pthread_create(&thread, nullptr, worker, nullptr) == 0) {
        pthread_detach(thread);
    } else {
        LOGE("pthread_create failed");
    }
}

}  // namespace

// LSPosed 的 native_init.list 走的是「手动映射 + 调用 native_init」这条路：
// 库里的 .init_array 不会被执行（旧 hover 方案的库同样只导出这个符号）。
// 所以入口必须显式导出，构造函数只作为兜底。
extern "C" __attribute__((visibility("default"))) void* native_init(void* /*entries*/) {
    start_once();
    return nullptr;
}

__attribute__((constructor)) static void on_library_loaded() {
    start_once();
}
