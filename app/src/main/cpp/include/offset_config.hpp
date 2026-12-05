#pragma once

#include <cstdint>
#include <optional>
#include <string>
#include <vector>

namespace pool {

enum class OffsetKind {
    RVA,
    RuntimeVA
};

struct BuildOffsetConfig {
    std::string target_package = "com.miniclip.eightballpool";
    std::string target_module = "libgame.so"; // Unverified: confirm exact .so name in /proc/<pid>/maps
    std::string build_version = "UNSET";
    OffsetKind offset_kind = OffsetKind::RVA;

    // Optional module size validation (0 or nullopt = skip size check)
    std::optional<uint64_t> expected_module_size;

    // Required: Ball State
    std::optional<uint64_t> ball_manager_ptr;
    std::optional<uint64_t> ball_array_offset;
    std::optional<uint64_t> ball_count_offset;
    std::optional<uint64_t> ball_stride;
    std::optional<uint64_t> ball_pos_x;
    std::optional<uint64_t> ball_pos_y;
    std::optional<uint64_t> ball_radius;
    std::optional<uint64_t> ball_active;
    std::optional<uint64_t> ball_id;

    // Required: Cue & Power (either cue_angle_offset OR cue_dir_x_offset + cue_dir_y_offset)
    std::optional<uint64_t> cue_manager_ptr;
    std::optional<uint64_t> cue_angle_offset; // radians
    std::optional<uint64_t> cue_dir_x_offset; // alternative unit vector X
    std::optional<uint64_t> cue_dir_y_offset; // alternative unit vector Y
    std::optional<uint64_t> cue_power_offset; // normalized [0.0, 1.0]

    // Optional: Spin (English) in [-1.0, 1.0]
    std::optional<uint64_t> cue_spin_x_offset; // side spin
    std::optional<uint64_t> cue_spin_y_offset; // +follow / -draw

    // Required: Table Bounds
    std::optional<uint64_t> table_bounds_offset; // 4 floats: minX, maxX, minY, maxY

    // Optional: 6 Pockets
    std::optional<uint64_t> pockets_offset; // pointer/address to array of 6 pocket structs
    std::optional<uint64_t> pocket_stride;
    std::optional<uint64_t> pocket_pos_x;
    std::optional<uint64_t> pocket_pos_y;
    std::optional<uint64_t> pocket_radius;

    // Optional: Match / Turn State
    std::optional<uint64_t> match_manager_ptr;
    std::optional<uint64_t> is_aiming_offset;    // uint8_t (1 = aiming, 0 = balls moving/opponent)
    std::optional<uint64_t> player_group_offset; // uint8_t (0=Any, 1=Solid, 2=Stripe, 3=EightBall)

    // Physics parameters (uncalibrated defaults; override per build)
    std::optional<float> max_shot_speed;        // table units / sec at power = 1.0
    std::optional<float> power_exponent;        // speed = max_shot_speed * pow(power, exponent)
    std::optional<float> table_deceleration;    // friction deceleration a > 0 (units / sec^2)
    std::optional<float> wall_restitution;      // [0.0, 1.0]
    std::optional<float> ball_restitution;      // [0.0, 1.0]
    std::optional<float> spin_follow_factor;    // follow/draw transfer factor
    std::optional<float> spin_side_wall_factor; // side spin cushion deflection factor

    [[nodiscard]] std::vector<std::string> missing_required_fields() const;
    [[nodiscard]] bool is_ready_for_memory_read() const;
};

bool parse_offset_config(const std::string& text, BuildOffsetConfig& out_config, std::string& out_error);

} // namespace pool
