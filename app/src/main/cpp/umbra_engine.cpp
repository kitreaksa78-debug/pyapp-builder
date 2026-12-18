#include <jni.h>

#include <dirent.h>
#include <fcntl.h>
#include <unistd.h>

#include <cerrno>
#include <cinttypes>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <string>

#include "game_config.h"

namespace {

struct Saved {
    bool valid = false;
    int pid = -1;
    uint64_t addr = 0;
    float original = 0.0f;
};

std::mutex g_mutex;
Saved g_saved;

std::string Errno(const char* what) {
    return std::string(what) + " failed: " + std::strerror(errno);
}

int FindPid(const std::string& package) {
    DIR* dir = opendir("/proc");
    if (!dir) return -1;
    int found = -1;
    while (dirent* e = readdir(dir)) {
        char* end = nullptr;
        long pid = std::strtol(e->d_name, &end, 10);
        if (*end != '\0' || pid <= 0) continue;
        char path[64];
        std::snprintf(path, sizeof path, "/proc/%ld/cmdline", pid);
        FILE* f = std::fopen(path, "r");
        if (!f) continue;
        char buf[256] = {0};
        std::fread(buf, 1, sizeof buf - 1, f);
        std::fclose(f);
        if (package == buf) { found = static_cast<int>(pid); break; }
    }
    closedir(dir);
    return found;
}

// Lowest mapped address of a mapping whose path ends with "/<module>".
uint64_t ModuleBase(int pid, const std::string& module) {
    char path[64];
    std::snprintf(path, sizeof path, "/proc/%d/maps", pid);
    FILE* f = std::fopen(path, "r");
    if (!f) return cfg::kUnset;
    const std::string needle = "/" + module;
    char line[1024];
    uint64_t base = cfg::kUnset;
    while (std::fgets(line, sizeof line, f)) {
        std::string s(line);
        while (!s.empty() && (s.back() == '\n' || s.back() == ' ')) s.pop_back();
        if (s.size() < needle.size() ||
            s.compare(s.size() - needle.size(), needle.size(), needle) != 0) continue;
        uint64_t lo = 0;
        if (std::sscanf(line, "%" SCNx64, &lo) == 1 && lo < base) base = lo;
    }
    std::fclose(f);
    return base;
}

// True when [addr, addr+len) lies inside one readable and writable mapping.
bool IsRwMapped(int pid, uint64_t addr, size_t len) {
    char path[64];
    std::snprintf(path, sizeof path, "/proc/%d/maps", pid);
    FILE* f = std::fopen(path, "r");
    if (!f) return false;
    char line[1024];
    bool ok = false;
    while (std::fgets(line, sizeof line, f)) {
        uint64_t lo = 0, hi = 0;
        char perms[8] = {0};
        if (std::sscanf(line, "%" SCNx64 "-%" SCNx64 " %7s", &lo, &hi, perms) != 3) continue;
        if (addr >= lo && addr + len <= hi && perms[0] == 'r' && perms[1] == 'w') { ok = true; break; }
    }
    std::fclose(f);
    return ok;
}

class MemFd {
public:
    explicit MemFd(int pid) {
        char path[64];
        std::snprintf(path, sizeof path, "/proc/%d/mem", pid);
        fd_ = open(path, O_RDWR);
    }
    ~MemFd() { if (fd_ >= 0) close(fd_); }
    MemFd(const MemFd&) = delete;
    MemFd& operator=(const MemFd&) = delete;
    bool ok() const { return fd_ >= 0; }
    bool Read(uint64_t addr, void* out, size_t n) const {
        return pread(fd_, out, n, static_cast<off_t>(addr)) == static_cast<ssize_t>(n);
    }
    bool Write(uint64_t addr, const void* in, size_t n) const {
        return pwrite(fd_, in, n, static_cast<off_t>(addr)) == static_cast<ssize_t>(n);
    }
private:
    int fd_ = -1;
};

std::string DoApply(const std::string& package) {
    if (package.empty()) return "enter the game package name first";
    if (cfg::kModuleName[0] == '\0' || cfg::kLongLineModuleOffset == cfg::kUnset)
        return "NOT CONFIGURED: kModuleName / kLongLineModuleOffset in game_config.h are unknown (see HANDOFF.md)";

    int pid = FindPid(package);
    if (pid < 0) return "game process not running: " + package;

    uint64_t base = ModuleBase(pid, cfg::kModuleName);
    if (base == cfg::kUnset) return std::string("module not mapped in game: ") + cfg::kModuleName;

    uint64_t addr = base + cfg::kLongLineModuleOffset + cfg::kLongLineFieldOffset;
    if (!IsRwMapped(pid, addr, sizeof(float))) return "target address is not in a read/write mapping";

    MemFd mem(pid);
    if (!mem.ok()) return Errno("open /proc/<pid>/mem (needs root)");

    float old = 0.0f;
    if (!mem.Read(addr, &old, sizeof old)) return Errno("read");
    if (!std::isfinite(old)) return "current value is not a finite float; layout or offset is wrong, nothing written";

    float v = cfg::kLongLineValue;
    if (!mem.Write(addr, &v, sizeof v)) return Errno("write");

    float back = 0.0f;
    if (!mem.Read(addr, &back, sizeof back) || back != v) return "write did not persist (read-back mismatch)";

    g_saved = {true, pid, addr, old};
    char msg[160];
    std::snprintf(msg, sizeof msg, "wrote %.1f at 0x%" PRIx64 " (previous %.3f), pid %d", v, addr, old, pid);
    return msg;
}

std::string DoRestore() {
    if (!g_saved.valid) return "nothing to restore";
    MemFd mem(g_saved.pid);
    if (!mem.ok()) return Errno("open /proc/<pid>/mem");
    if (!mem.Write(g_saved.addr, &g_saved.original, sizeof(float))) return Errno("write");
    g_saved.valid = false;
    return "original value restored";
}

}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_umbra_poolgod_MainActivity_applyLongLine(JNIEnv* env, jobject, jstring jpkg) {
    const char* c = env->GetStringUTFChars(jpkg, nullptr);
    std::string pkg = c ? c : "";
    if (c) env->ReleaseStringUTFChars(jpkg, c);
    std::lock_guard<std::mutex> lock(g_mutex);
    return env->NewStringUTF(DoApply(pkg).c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_umbra_poolgod_MainActivity_restoreLongLine(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return env->NewStringUTF(DoRestore().c_str());
}
