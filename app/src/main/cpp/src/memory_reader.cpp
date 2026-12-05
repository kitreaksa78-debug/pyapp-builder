#include "memory_reader.hpp"

#include <algorithm>
#include <cerrno>
#include <cmath>
#include <cstring>
#include <dirent.h>
#include <fcntl.h>
#include <fstream>
#include <sstream>
#include <unistd.h>

namespace pool {

namespace {

constexpr uint64_t kMinValidPtr = 0x10000ULL;
constexpr uint32_t kMaxBallCount = 22;

bool is_numeric_str(const char* s) {
    if (!s || *s == '\0') return false;
    for (const char* p = s; *p != '\0'; ++p) {
        if (*p < '0' || *p > '9') return false;
    }
    return true;
}

pid_t find_pid_by_package(const std::string& package_name) {
    DIR* dir = opendir("/proc");
    if (!dir) return -1;

    pid_t found = -1;
    struct dirent* entry = nullptr;
    while ((entry = readdir(dir)) != nullptr) {
        if (!is_numeric_str(entry->d_name)) continue;
        const pid_t pid = static_cast<pid_t>(std::atoi(entry->d_name));
        std::string cmd_path = std::string("/proc/") + entry->d_name + "/cmdline";
        std::ifstream ifs(cmd_path, std::ios::binary);
        if (!ifs) continue;

        std::string cmdline;
        std::getline(ifs, cmdline, '\0');
        if (cmdline == package_name) {
            found = pid;
            break;
        }
    }
    closedir(dir);
    return found;
}

bool find_module_in_maps(pid_t pid, const std::string& module_name, ModuleInfo& out_mod) {
    std::string maps_path = "/proc/" + std::to_string(pid) + "/maps";
    std::ifstream ifs(maps_path);
    if (!ifs) return false;

    uint64_t min_start = UINT64_MAX;
    uint64_t max_end = 0;
    bool matched = false;

    std::string line;
    while (std::getline(ifs, line)) {
        if (line.find(module_name) == std::string::npos) continue;
        // Format: start-end perms offset dev inode pathname
        const size_t dash = line.find('-');
        const size_t space = line.find(' ', dash == std::string::npos ? 0 : dash);
        if (dash == std::string::npos || space == std::string::npos) continue;

        uint64_t start = std::strtoull(line.substr(0, dash).c_str(), nullptr, 16);
        uint64_t end = std::strtoull(line.substr(dash + 1, space - dash - 1).c_str(), nullptr, 16);
        if (start < min_start) min_start = start;
        if (end > max_end) max_end = end;
        matched = true;
    }

    if (!matched || max_end <= min_start) return false;
    out_mod.base_addr = min_start;
    out_mod.end_addr = max_end;
    return true;
}

} // namespace

ProcessMemoryReader::~ProcessMemoryReader() {
    detach();
}

void ProcessMemoryReader::detach() {
    if (mem_fd_ >= 0) {
        close(mem_fd_);
        mem_fd_ = -1;
    }
    pid_ = -1;
    module_ = {};
}

ReadStatus ProcessMemoryReader::attach(const BuildOffsetConfig& config) {
    detach();

    const pid_t pid = find_pid_by_package(config.target_package);
    if (pid <= 0) {
        last_error_ = "Target process not found: " + config.target_package;
        return ReadStatus::ProcessNotFound;
    }

    ModuleInfo mod{};
    if (!find_module_in_maps(pid, config.target_module, mod)) {
        last_error_ = "Module not found in /proc/" + std::to_string(pid) + "/maps: " + config.target_module;
        return ReadStatus::ModuleNotFound;
    }

    if (config.expected_module_size.has_value() && *config.expected_module_size > 0) {
        if (mod.size() != *config.expected_module_size) {
            last_error_ = "Module size mismatch: expected " +
                          std::to_string(*config.expected_module_size) +
                          ", got " + std::to_string(mod.size());
            return ReadStatus::ModuleSizeMismatch;
        }
    }

    std::string mem_path = "/proc/" + std::to_string(pid) + "/mem";
    int fd = open(mem_path.c_str(), O_RDONLY);
    if (fd < 0) {
        const int err = errno;
        last_error_ = "Failed to open " + mem_path + ": " + std::strerror(err);
        return (err == EACCES || err == EPERM) ? ReadStatus::PermissionDenied : ReadStatus::ReadFailed;
    }

    pid_ = pid;
    mem_fd_ = fd;
    module_ = mod;
    last_error_.clear();
    return ReadStatus::Ok;
}

bool ProcessMemoryReader::read_raw(uint64_t addr, void* out_buf, size_t size) {
    if (mem_fd_ < 0 || addr < kMinValidPtr || size == 0) return false;
    uint8_t* dst = static_cast<uint8_t*>(out_buf);
    size_t total = 0;
    while (total < size) {
        const ssize_t n = pread(mem_fd_, dst + total, size - total, static_cast<off_t>(addr + total));
        if (n <= 0) {
            if (n < 0 && errno == EINTR) continue;
            if (n < 0 && (errno == ESRCH || errno == EBADF)) {
                detach();
            }
            return false;
        }
        total += static_cast<size_t>(n);
    }
    return true;
}

uint64_t ProcessMemoryReader::resolve_addr(const BuildOffsetConfig& config, uint64_t offset) const {
    if (config.offset_kind == OffsetKind::RuntimeVA) {
        return offset;
    }
    return module_.base_addr + offset;
}

ReadStatus ProcessMemoryReader::read_snapshot(const BuildOffsetConfig& config, GameSnapshot& out_snapshot) {
    if (!config.is_ready_for_memory_read()) {
        const auto missing = config.missing_required_fields();
        std::ostringstream oss;
        oss << "Unset offsets: ";
        for (size_t i = 0; i < missing.size(); ++i) {
            if (i > 0) oss << ", ";
            oss << missing[i];
        }
        last_error_ = oss.str();
        return ReadStatus::MissingOffsets;
    }

    if (!is_attached()) {
        const ReadStatus st = attach(config);
        if (st != ReadStatus::Ok) return st;
    }

    // 1. Read TableBounds (4 floats: min_x, max_x, min_y, max_y)
    TableBounds table{};
    const uint64_t table_addr = resolve_addr(config, *config.table_bounds_offset);
    if (!read_value(table_addr, table) ||
        !std::isfinite(table.min_x) || !std::isfinite(table.max_x) ||
        !std::isfinite(table.min_y) || !std::isfinite(table.max_y) ||
        table.min_x >= table.max_x || table.min_y >= table.max_y) {
        last_error_ = "Invalid table bounds read";
        return ReadStatus::InvalidGameData;
    }

    // 2. Read BallManager pointer -> ball array pointer & ball count
    uint64_t ball_mgr = 0;
    if (!read_value(resolve_addr(config, *config.ball_manager_ptr), ball_mgr) || ball_mgr < kMinValidPtr) {
        last_error_ = "Invalid ball_manager_ptr";
        return ReadStatus::ReadFailed;
    }

    uint64_t ball_array_ptr = 0;
    uint32_t ball_count = 0;
    if (!read_value(ball_mgr + *config.ball_array_offset, ball_array_ptr) || ball_array_ptr < kMinValidPtr) {
        last_error_ = "Invalid ball_array_ptr";
        return ReadStatus::ReadFailed;
    }
    if (!read_value(ball_mgr + *config.ball_count_offset, ball_count) || ball_count == 0 || ball_count > kMaxBallCount) {
        last_error_ = "Implausible ball count: " + std::to_string(ball_count);
        return ReadStatus::InvalidGameData;
    }

    // 3. Read each ball struct
    GameSnapshot snap;
    snap.table = table;
    snap.balls.reserve(ball_count);

    const uint64_t stride = *config.ball_stride;
    for (uint32_t i = 0; i < ball_count; ++i) {
        const uint64_t ball_addr = ball_array_ptr + static_cast<uint64_t>(i) * stride;
        BallState b{};
        uint8_t active_byte = 0;
        if (!read_value(ball_addr + *config.ball_pos_x, b.pos.x) ||
            !read_value(ball_addr + *config.ball_pos_y, b.pos.y) ||
            !read_value(ball_addr + *config.ball_radius, b.radius) ||
            !read_value(ball_addr + *config.ball_active, active_byte)) {
            last_error_ = "Failed reading ball[" + std::to_string(i) + "]";
            return ReadStatus::ReadFailed;
        }
        b.active = (active_byte != 0);
        if (config.ball_id.has_value()) {
            read_value(ball_addr + *config.ball_id, b.id);
        } else {
            b.id = static_cast<int32_t>(i);
        }

        if (b.active) {
            if (!std::isfinite(b.pos.x) || !std::isfinite(b.pos.y) ||
                !std::isfinite(b.radius) || b.radius <= 0.0f) {
                last_error_ = "Non-finite ball coordinates";
                return ReadStatus::InvalidGameData;
            }
            if (b.id == 0 && snap.cue_ball_index < 0) {
                snap.cue_ball_index = static_cast<int32_t>(snap.balls.size());
            }
        }
        snap.balls.push_back(b);
    }

    if (snap.cue_ball_index < 0 && !snap.balls.empty()) {
        snap.cue_ball_index = 0;
    }

    // 4. Read CueManager pointer -> angle & real power
    uint64_t cue_mgr = 0;
    if (!read_value(resolve_addr(config, *config.cue_manager_ptr), cue_mgr) || cue_mgr < kMinValidPtr) {
        last_error_ = "Invalid cue_manager_ptr";
        return ReadStatus::ReadFailed;
    }

    if (!read_value(cue_mgr + *config.cue_angle_offset, snap.cue_angle_rad) ||
        !read_value(cue_mgr + *config.cue_power_offset, snap.cue_power) ||
        !std::isfinite(snap.cue_angle_rad) || !std::isfinite(snap.cue_power)) {
        last_error_ = "Invalid cue angle or power";
        return ReadStatus::InvalidGameData;
    }

    out_snapshot = std::move(snap);
    last_error_.clear();
    return ReadStatus::Ok;
}

} // namespace pool
