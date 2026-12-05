#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace pool {

// 2D table coordinate system:
// - Plane (x, y) in game table units, origin and bounds given by TableBounds.
// - Angles in radians (0 = +X, pi/2 = +Y).
struct Vec2 {
    float x = 0.0f;
    float y = 0.0f;
};

struct TableBounds {
    float min_x = 0.0f;
    float max_x = 0.0f;
    float min_y = 0.0f;
    float max_y = 0.0f;
};

struct Pocket {
    Vec2 pos{};
    float radius = 0.0f;
};

enum class BallGroup : int32_t {
    Any = 0,
    Solid = 1,
    Stripe = 2,
    EightBall = 3
};

struct BallState {
    int32_t id = -1; // 0 = cue, 1..7 = solid, 8 = 8-ball, 9..15 = stripe
    Vec2 pos{};
    float radius = 0.0f;
    bool active = false;
};

struct PhysicsConfig {
    // Uncalibrated defaults for isolated testing; override with build-measured values.
    float max_shot_speed = 1200.0f;      // table units / sec at power = 1.0
    float power_exponent = 1.5f;         // v0 = max_shot_speed * pow(power, power_exponent)
    float table_deceleration = 220.0f;   // constant rolling deceleration a > 0 (units / sec^2)
    float wall_restitution = 0.80f;      // [0.0, 1.0]
    float ball_restitution = 0.95f;      // [0.0, 1.0]
    float spin_follow_factor = 0.45f;    // uncalibrated follow/draw transfer
    float spin_side_wall_factor = 0.35f; // uncalibrated side-spin cushion deflection
    int max_bounces = 4;
};

struct GameSnapshot {
    TableBounds table{};
    std::vector<Pocket> pockets;
    std::vector<BallState> balls;
    int32_t cue_ball_index = -1;
    float cue_angle_rad = 0.0f;
    float cue_power = 0.0f;    // normalized [0.0, 1.0]
    float cue_spin_x = 0.0f;   // side spin [-1.0, 1.0]
    float cue_spin_y = 0.0f;   // +follow / -draw [-1.0, 1.0]
    bool is_aiming = true;
    BallGroup player_group = BallGroup::Any;
};

struct LineSegment {
    Vec2 start{};
    Vec2 end{};
    float speed_start = 0.0f;
    float speed_end = 0.0f;
};

struct TrajectoryResult {
    bool valid = false;
    bool is_aiming = true;
    std::string error;

    std::vector<LineSegment> cue_pre_impact;

    bool hit_object_ball = false;
    bool hit_legal_target = true;
    int32_t hit_ball_id = -1;
    Vec2 ghost_ball_pos{};

    bool object_pocketed = false;
    bool cue_scratched = false;

    std::vector<LineSegment> object_ball_path;
    std::vector<LineSegment> cue_post_impact_path;
};

bool is_legal_target_ball(int32_t ball_id, BallGroup group);
TrajectoryResult solve_trajectory(const GameSnapshot& snapshot, const PhysicsConfig& physics);

} // namespace pool
