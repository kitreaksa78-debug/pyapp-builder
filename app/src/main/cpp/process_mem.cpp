#include "process_mem.h"

#include <cerrno>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <dirent.h>
#include <fcntl.h>
#include <sys/uio.h>
#include <unistd.h>

namespace poollive {

ProcessMemory::~ProcessMemory() { detach(); }

void ProcessMemory::detach() {
    if (memFd_ >= 0) close(memFd_);
    memFd_ = -1;
    pid_ = 0;
    startTime_ = 0;
    module_ = ModuleRange{};
}

pid_t ProcessMemory::findPid(const std::string& cmdline) {
    DIR* dir = opendir("/proc");
    if (!dir) return 0;
    pid_t found = 0;
    while (dirent* e = readdir(dir)) {
        char* end = nullptr;
        const long pid = std::strtol(e->d_name, &end, 10);
        if (end == e->d_name || *end != '\0' || pid <= 0) continue;
        char path[64];
        std::snprintf(path, sizeof(path), "/proc/%ld/cmdline", pid);
        FILE* f = std::fopen(path, "r");
        if (!f) continue;
        char buf[512] = {0};
        const size_t n = std::fread(buf, 1, sizeof(buf) - 1, f);
        std::fclose(f);
        if (n > 0 && cmdline == buf) { found = static_cast<pid_t>(pid); break; }
    }
    closedir(dir);
    return found;
}

ModuleRange ProcessMemory::findModule(pid_t pid, const std::string& moduleSubstr) {
    ModuleRange m;
    char path[64];
    std::snprintf(path, sizeof(path), "/proc/%d/maps", static_cast<int>(pid));
    FILE* f = std::fopen(path, "r");
    if (!f) return m;

    char line[1024];
    uintptr_t end = 0;
    bool haveBase = false;
    while (std::fgets(line, sizeof(line), f)) {
        unsigned long long lo = 0, hi = 0, off = 0;
        int pathPos = 0;
        char perms[8] = {0};
        if (std::sscanf(line, "%llx-%llx %7s %llx %*s %*s %n", &lo, &hi, perms, &off, &pathPos) < 4) continue;
        if (pathPos <= 0) continue;
        std::string mapped(line + pathPos);
        while (!mapped.empty() && (mapped.back() == '\n' || mapped.back() == ' ')) mapped.pop_back();
        if (mapped.find(moduleSubstr) == std::string::npos) continue;
        if (!m.path.empty() && mapped != m.path) continue;  // stay on the first matching file
        if (m.path.empty()) m.path = mapped;
        if (off == 0 && !haveBase) { m.base = static_cast<uintptr_t>(lo); haveBase = true; }
        if (hi > end) end = static_cast<uintptr_t>(hi);
    }
    std::fclose(f);
    if (haveBase && end > m.base) {
        m.size = end - m.base;
        m.valid = true;
    }
    return m;
}

bool ProcessMemory::readStartTime(pid_t pid, unsigned long long* out) {
    char path[64];
    std::snprintf(path, sizeof(path), "/proc/%d/stat", static_cast<int>(pid));
    FILE* f = std::fopen(path, "r");
    if (!f) return false;
    char buf[1024] = {0};
    const size_t n = std::fread(buf, 1, sizeof(buf) - 1, f);
    std::fclose(f);
    if (n == 0) return false;
    const char* p = std::strrchr(buf, ')');  // the command name may contain spaces
    if (!p) return false;
    p += 2;  // now at field 3 (state); starttime is field 22, i.e. 19 fields later
    for (int i = 0; i < 19; ++i) {
        p = std::strchr(p, ' ');
        if (!p) return false;
        ++p;
    }
    char* end = nullptr;
    const unsigned long long v = std::strtoull(p, &end, 10);
    if (end == p) return false;
    *out = v;
    return true;
}

bool ProcessMemory::attachPackage(const std::string& package, const std::string& moduleSubstr, std::string& err) {
    const pid_t pid = findPid(package);
    if (pid <= 0) { err = "process '" + package + "' is not running"; return false; }
    return attachPid(pid, moduleSubstr, err);
}

bool ProcessMemory::attachPid(pid_t pid, const std::string& moduleSubstr, std::string& err) {
    detach();
    unsigned long long start = 0;
    if (!readStartTime(pid, &start)) { err = "cannot read /proc/<pid>/stat"; return false; }
    ModuleRange m = findModule(pid, moduleSubstr);
    if (!m.valid) { err = "module '" + moduleSubstr + "' not found in /proc/" + std::to_string(pid) + "/maps"; return false; }
    pid_ = pid;
    startTime_ = start;
    module_ = m;
    char path[64];
    std::snprintf(path, sizeof(path), "/proc/%d/mem", static_cast<int>(pid));
    memFd_ = open(path, O_RDONLY | O_CLOEXEC);  // optional fallback; -1 is fine
    return true;
}

bool ProcessMemory::alive() const {
    if (pid_ <= 0) return false;
    unsigned long long start = 0;
    return readStartTime(pid_, &start) && start == startTime_;
}

bool ProcessMemory::read(uintptr_t addr, void* out, size_t n) const {
    if (pid_ <= 0 || out == nullptr) return false;
    if (n == 0) return true;
    if (addr == 0 || addr > UINTPTR_MAX - n) return false;

    iovec local{out, n};
    iovec remote{reinterpret_cast<void*>(addr), n};
    const ssize_t got = process_vm_readv(pid_, &local, 1, &remote, 1, 0);
    if (got == static_cast<ssize_t>(n)) return true;
    if (got >= 0) return false;  // partial read counts as failure
    if (errno != EPERM && errno != ENOSYS && errno != EACCES) return false;
    if (memFd_ < 0) return false;
    return pread(memFd_, out, n, static_cast<off_t>(addr)) == static_cast<ssize_t>(n);
}

}  // namespace poollive
