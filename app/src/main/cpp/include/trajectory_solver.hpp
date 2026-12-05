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

struct BallState {
    int32_t id = -1; // 0 = cue ball by convention, >= 1 = object balls
    Vec2 pos{};
    float radius = 0.0f;
    bool active = false;
};

struct PhysicsConfig {
    // Uncalibrated defaults for isolated testing; override with build-measured values.
    float max_shot_speed = 1200.0f;   // table units / sec at power = 1.0
    float power_exponent = 1.5f;      // v0 = max_shot_speed * pow(power, power_exponent)
    float table_deceleration = 220.0f; // constant rolling deceleration a > 0 (units / sec^2)
    float wall_restitution = 0.80f;   // [0.0, 1.0]
    float ball_restitution = 0.95f;   // [0.0, 1.0]
    int max_bounces = 4;
};

struct GameSnapshot {
    TableBounds table{};
    std::vector<BallState> balls;
    int32_t cue_ball_index = -1;
    float cue_angle_rad = 0.0f;
    float cue_power = 0.0f; // normalized [0.0, 1.0]
};

struct LineSegment {
    Vec2 start{};
    Vec2 end{};
    float speed_start = 0.0f;
    float speed_end = 0.0f;
};

struct TrajectoryResult {
    bool valid = false;
    std::string error;

    // Cue ball path before hitting an object ball (may include cushion bounces if power allows)
    std::vector<LineSegment> cue_pre_impact;

    bool hit_object_ball = false;
    int32_t hit_ball_id = -1;
    Vec2 ghost_ball_pos{};

    // Paths after impact, truncated by real shot power & table friction
    std::vector<LineSegment> object_ball_path;
    std::vector<LineSegment> cue_post_impact_path;
};

TrajectoryResult solve_trajectory(const GameSnapshot& snapshot, const PhysicsConfig& physics);

} // namespace pool
