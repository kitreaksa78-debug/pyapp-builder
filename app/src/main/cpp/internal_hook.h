#pragma once
#include <cstdint>
#include <string>

namespace internal_aim {

struct ModuleBase {
    uintptr_t base = 0;
    size_t size = 0;
    std::string path;
    bool valid = false;
};

struct RuntimeConfig {
    std::string target_module = "libgame-BPM-GooglePlay-Gold-Release-Module-4098.so";
    uintptr_t egl_swap_buffers_rva = 0; // UNSET until resolved on runtime build
    uintptr_t ball_table_rva = 0;       // UNSET until resolved on runtime build
    double playfield_half_x_m = 1.27;
    double playfield_half_y_m = 0.635;
    double ball_radius_m = 0.028575;
    bool has_verified_offsets = false;
};

ModuleBase find_loaded_module(const std::string& module_name);
bool is_readable_range(uintptr_t addr, size_t len);
void start_overlay_worker(const RuntimeConfig& cfg);

} // namespace internal_aim
