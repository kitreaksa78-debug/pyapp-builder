#pragma once
#include "aim_math.h"
#include <cstddef>
#include <cstdint>

namespace rebase_live {

struct LiveOffsets {
    uintptr_t module_base = 0;
    uintptr_t balls_array_rva = 0;
    uintptr_t balls_count_rva = 0;
    uintptr_t aim_dir_rva = 0;
    size_t ball_stride_bytes = 0;
    size_t ball_id_offset = 0;
    size_t ball_x_offset = 0;
    size_t ball_y_offset = 0;
    size_t ball_present_offset = 0;
    size_t aim_x_offset = 0;
    size_t aim_y_offset = 0;
    bool verified = false;
};

struct GuidelineResult {
    bool ok = false;
    int segment_count = 0;
    int hit_ball_id = -1;
    aim::Vec2 contact_point{0.0, 0.0};
    aim::PathSegment segments[8]{};
};

GuidelineResult compute_live_guideline(
    const LiveOffsets& cfg,
    double playfield_half_x_m,
    double playfield_half_y_m,
    double ball_radius_m,
    int max_bounces,
    double max_dist_m
);

} // namespace rebase_live
