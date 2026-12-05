#pragma once

#include "offset_config.hpp"
#include "trajectory_solver.hpp"

#include <cstdint>
#include <string>
#include <sys/types.h>

namespace pool {

enum class ReadStatus {
    Ok,
    MissingOffsets,
    ProcessNotFound,
    ModuleNotFound,
    ModuleSizeMismatch,
    PermissionDenied,
    ReadFailed,
    InvalidGameData
};

struct ModuleInfo {
    uint64_t base_addr = 0;
    uint64_t end_addr = 0;
    uint64_t size() const { return (end_addr > base_addr) ? (end_addr - base_addr) : 0; }
};

class ProcessMemoryReader {
public:
    ProcessMemoryReader() = default;
    ~ProcessMemoryReader();

    ProcessMemoryReader(const ProcessMemoryReader&) = delete;
    ProcessMemoryReader& operator=(const ProcessMemoryReader&) = delete;

    ReadStatus attach(const BuildOffsetConfig& config);
    void detach();

    [[nodiscard]] bool is_attached() const { return mem_fd_ >= 0 && pid_ > 0; }
    [[nodiscard]] pid_t pid() const { return pid_; }
    [[nodiscard]] const ModuleInfo& module_info() const { return module_; }
    [[nodiscard]] const std::string& last_error() const { return last_error_; }

    ReadStatus read_snapshot(const BuildOffsetConfig& config, GameSnapshot& out_snapshot);

private:
    bool read_raw(uint64_t addr, void* out_buf, size_t size);
    template <typename T>
    bool read_value(uint64_t addr, T& out_val) {
        return read_raw(addr, &out_val, sizeof(T));
    }

    uint64_t resolve_addr(const BuildOffsetConfig& config, uint64_t offset) const;

    pid_t pid_ = -1;
    int mem_fd_ = -1;
    ModuleInfo module_{};
    std::string last_error_;
};

} // namespace pool
