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

ModuleBase find_loaded_module(const std::string& module_name);
void start_live_guideline_worker(const std::string& module_name);

} // namespace internal_aim
