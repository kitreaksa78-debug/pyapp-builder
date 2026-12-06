#include "internal_hook.h"
#include "aim_math.h"

#include <android/log.h>
#include <dlfcn.h>
#include <fstream>
#include <pthread.h>
#include <sstream>
#include <string>
#include <unistd.h>
#include <vector>

#define LOG_TAG "RebaseInternalAim"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace internal_aim {

ModuleBase find_loaded_module(const std::string& module_name) {
    ModuleBase result{};
    std::ifstream maps("/proc/self/maps");
    if (!maps.is_open()) {
        LOGW("Failed to open /proc/self/maps");
        return result;
    }

    std::string line;
    bool seen = false;
    uintptr_t min_addr = 0;
    uintptr_t max_addr = 0;

    while (std::getline(maps, line)) {
        if (line.find(module_name) == std::string::npos) {
            continue;
        }
        std::istringstream iss(line);
        std::string range_str, perms, offset_str, dev, inode;
        if (!(iss >> range_str >> perms >> offset_str >> dev >> inode)) {
            continue;
        }
        auto dash = range_str.find('-');
        if (dash == std::string::npos) {
            continue;
        }
        uintptr_t start = static_cast<uintptr_t>(std::strtoull(range_str.substr(0, dash).c_str(), nullptr, 16));
        uintptr_t end = static_cast<uintptr_t>(std::strtoull(range_str.substr(dash + 1).c_str(), nullptr, 16));
        if (end <= start) {
            continue;
        }
        if (!seen) {
            min_addr = start;
            max_addr = end;
            seen = true;
            std::string path;
            std::getline(iss, path);
            while (!path.empty() && (path.front() == ' ' || path.front() == '\t')) {
                path.erase(path.begin());
            }
            result.path = path;
        } else {
            if (start < min_addr) min_addr = start;
            if (end > max_addr) max_addr = end;
        }
    }

    if (seen && max_addr > min_addr) {
        result.base = min_addr;
        result.size = static_cast<size_t>(max_addr - min_addr);
        result.valid = true;
    }
    return result;
}

bool is_readable_range(uintptr_t addr, size_t len) {
    if (addr == 0 || len == 0) {
        return false;
    }
    if (addr > UINTPTR_MAX - len) {
        return false;
    }
    return true;
}

namespace {

struct WorkerArgs {
    RuntimeConfig cfg;
};

void* worker_entry(void* raw) {
    auto* args = static_cast<WorkerArgs*>(raw);
    RuntimeConfig cfg = args->cfg;
    delete args;

    ModuleBase mod = find_loaded_module(cfg.target_module);
    if (!mod.valid) {
        LOGW("Target module '%s' not yet mapped in /proc/self/maps", cfg.target_module.c_str());
        return nullptr;
    }
    LOGI("Found module %s at base=0x%zx size=%zu", mod.path.c_str(), static_cast<size_t>(mod.base), mod.size);

    // Gated until verified runtime offsets/hooks are measured on the target build.
    if (!cfg.has_verified_offsets || cfg.ball_table_rva == 0) {
        LOGW("Trajectory rendering gated: verified runtime offsets (ball_table_rva / render hook) not yet set.");
        return nullptr;
    }

    // Example pure math simulation call when verified ball positions are supplied.
    aim::Ball sample_balls[1] = { {{0.35, 0.0}, 1, true} };
    aim::PathSegment segs[4];
    int hit_id = -1;
    aim::Vec2 contact{0.0, 0.0};
    int seg_count = aim::simulatePath(
        aim::Vec2{-0.35, 0.0},
        aim::Vec2{1.0, 0.0},
        sample_balls,
        1,
        cfg.playfield_half_x_m,
        cfg.playfield_half_y_m,
        cfg.ball_radius_m,
        2,
        3.0,
        segs,
        4,
        &hit_id,
        &contact
    );
    LOGI("Sample trajectory segments=%d hit_id=%d", seg_count, hit_id);
    return nullptr;
}

} // namespace

void start_overlay_worker(const RuntimeConfig& cfg) {
    auto* args = new WorkerArgs{cfg};
    pthread_t tid{};
    if (pthread_create(&tid, nullptr, worker_entry, args) != 0) {
        LOGW("pthread_create failed");
        delete args;
        return;
    }
    pthread_detach(tid);
}

} // namespace internal_aim

extern "C" __attribute__((visibility("default"), used))
void rebase_init_internal_aim() {
    internal_aim::RuntimeConfig cfg{};
    internal_aim::start_overlay_worker(cfg);
}

__attribute__((constructor))
static void rebase_on_load() {
    LOGI("Rebase internal aim .so loaded");
    rebase_init_internal_aim();
}
