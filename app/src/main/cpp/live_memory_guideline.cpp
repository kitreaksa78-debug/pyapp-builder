#include "live_memory_guideline.h"
#include <cmath>
#include <cstring>

namespace rebase_live {

namespace {

constexpr size_t kMaxBalls = 32;

bool is_finite_double(double v) {
    return std::isfinite(v) && std::fabs(v) < 1e6;
}

template <typename T>
bool safe_read_ptr(uintptr_t addr, T* out) {
    if (addr == 0 || out == nullptr) {
        return false;
    }
    if (addr > UINTPTR_MAX - sizeof(T)) {
        return false;
    }
    std::memcpy(out, reinterpret_cast<const void*>(addr), sizeof(T));
    return true;
}

} // namespace

GuidelineResult compute_live_guideline(
    const LiveOffsets& cfg,
    double playfield_half_x_m,
    double playfield_half_y_m,
    double ball_radius_m,
    int max_bounces,
    double max_dist_m
) {
    GuidelineResult res{};

    if (!cfg.verified || cfg.module_base == 0 ||
        cfg.balls_array_rva == 0 || cfg.balls_count_rva == 0 ||
        cfg.aim_dir_rva == 0 || cfg.ball_stride_bytes == 0) {
        return res;
    }

    int32_t raw_count = 0;
    uintptr_t balls_ptr = 0;
    if (!safe_read_ptr<int32_t>(cfg.module_base + cfg.balls_count_rva, &raw_count) ||
        !safe_read_ptr<uintptr_t>(cfg.module_base + cfg.balls_array_rva, &balls_ptr)) {
        return res;
    }
    if (raw_count <= 0 || static_cast<size_t>(raw_count) > kMaxBalls || balls_ptr == 0) {
        return res;
    }

    float aim_x_f = 0.0f;
    float aim_y_f = 0.0f;
    const uintptr_t aim_base = cfg.module_base + cfg.aim_dir_rva;
    if (!safe_read_ptr<float>(aim_base + cfg.aim_x_offset, &aim_x_f) ||
        !safe_read_ptr<float>(aim_base + cfg.aim_y_offset, &aim_y_f)) {
        return res;
    }

    aim::Vec2 aim_dir{static_cast<double>(aim_x_f), static_cast<double>(aim_y_f)};
    if (!is_finite_double(aim_dir.x) || !is_finite_double(aim_dir.y) || aim::vlen2(aim_dir) <= 1e-12) {
        return res;
    }
    aim_dir = aim::vnorm(aim_dir);

    aim::Ball balls[kMaxBalls]{};
    size_t valid_balls = 0;
    bool has_cue = false;
    aim::Vec2 cue_pos{0.0, 0.0};

    for (size_t i = 0; i < static_cast<size_t>(raw_count); ++i) {
        const uintptr_t elem = balls_ptr + i * cfg.ball_stride_bytes;
        if (elem < balls_ptr) {
            break;
        }
        int32_t id = -1;
        float bx_f = 0.0f;
        float by_f = 0.0f;
        uint8_t present_b = 0;

        if (!safe_read_ptr<int32_t>(elem + cfg.ball_id_offset, &id) ||
            !safe_read_ptr<float>(elem + cfg.ball_x_offset, &bx_f) ||
            !safe_read_ptr<float>(elem + cfg.ball_y_offset, &by_f) ||
            !safe_read_ptr<uint8_t>(elem + cfg.ball_present_offset, &present_b)) {
            continue;
        }

        const double bx = static_cast<double>(bx_f);
        const double by = static_cast<double>(by_f);
        if (!is_finite_double(bx) || !is_finite_double(by)) {
            continue;
        }

        const bool present = (present_b != 0);
        balls[valid_balls] = aim::Ball{aim::Vec2{bx, by}, id, present};
        if (id == 0 && present) {
            cue_pos = aim::Vec2{bx, by};
            has_cue = true;
        }
        ++valid_balls;
    }

    if (!has_cue || valid_balls == 0) {
        return res;
    }

    res.segment_count = aim::simulatePath(
        cue_pos,
        aim_dir,
        balls,
        valid_balls,
        playfield_half_x_m,
        playfield_half_y_m,
        ball_radius_m,
        max_bounces,
        max_dist_m,
        res.segments,
        8,
        &res.hit_ball_id,
        &res.contact_point
    );
    res.ok = (res.segment_count > 0);
    return res;
}

} // namespace rebase_live
