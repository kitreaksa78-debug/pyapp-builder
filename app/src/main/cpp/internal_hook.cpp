#include "internal_hook.h"
#include "live_memory_guideline.h"

#include <android/log.h>
#include <fstream>
#include <pthread.h>
#include <sstream>
#include <string>
#include <unistd.h>

#define LOG_TAG "RebaseLiveGuideline"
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

namespace {

struct WorkerParam {
    std::string module_name;
};

void* guideline_worker(void* raw) {
    auto* param = static_cast<WorkerParam*>(raw);
    const std::string mod_name = param->module_name;
    delete param;

    ModuleBase mod = find_loaded_module(mod_name);
    if (!mod.valid) {
        LOGW("Target module '%s' not found in /proc/self/maps", mod_name.c_str());
        return nullptr;
    }

    rebase_live::LiveOffsets offsets{};
    offsets.module_base = mod.base;
    offsets.verified = false; // Remains false until offsets are verified on runtime build.

    auto res = rebase_live::compute_live_guideline(offsets, 1.27, 0.635, 0.028575, 3, 4.0);
    if (!res.ok) {
        LOGW("Live guideline gated until verified runtime offsets are configured.");
    }
    return nullptr;
}

} // namespace

void start_live_guideline_worker(const std::string& module_name) {
    auto* param = new WorkerParam{module_name};
    pthread_t tid{};
    if (pthread_create(&tid, nullptr, guideline_worker, param) != 0) {
        LOGW("pthread_create failed");
        delete param;
        return;
    }
    pthread_detach(tid);
}

} // namespace internal_aim

extern "C" __attribute__((visibility("default"), used))
void rebase_init_live_guideline() {
    internal_aim::start_live_guideline_worker("libgame-BPM-GooglePlay-Gold-Release-Module-4098.so");
}

__attribute__((constructor))
static void rebase_on_entry() {
    LOGI("Rebase live guideline library loaded");
    rebase_init_live_guideline();
}
