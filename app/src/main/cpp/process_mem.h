#pragma once
#include <cstddef>
#include <cstdint>
#include <string>
#include <sys/types.h>

namespace poollive {

struct ModuleRange {
    uintptr_t base = 0;   // start of the mapping with file offset 0
    size_t size = 0;      // up to the end of the last mapping of the same file
    std::string path;
    bool valid = false;
};

// Reads another process. Needs root (or the same uid with ptrace rights).
class ProcessMemory {
public:
    ProcessMemory() = default;
    ~ProcessMemory();
    ProcessMemory(const ProcessMemory&) = delete;
    ProcessMemory& operator=(const ProcessMemory&) = delete;

    // Finds the process whose command line equals `package` exactly and the
    // module whose mapped path contains `moduleSubstr`.
    bool attachPackage(const std::string& package, const std::string& moduleSubstr, std::string& err);
    bool attachPid(pid_t pid, const std::string& moduleSubstr, std::string& err);
    void detach();

    bool attached() const { return pid_ > 0; }
    // False once the process exited or the pid was reused by another process.
    bool alive() const;
    bool read(uintptr_t addr, void* out, size_t n) const;

    pid_t pid() const { return pid_; }
    const ModuleRange& module() const { return module_; }

    static pid_t findPid(const std::string& cmdline);
    static ModuleRange findModule(pid_t pid, const std::string& moduleSubstr);

private:
    static bool readStartTime(pid_t pid, unsigned long long* out);

    pid_t pid_ = 0;
    int memFd_ = -1;
    unsigned long long startTime_ = 0;
    ModuleRange module_;
};

}  // namespace poollive
