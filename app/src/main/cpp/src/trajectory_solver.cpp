#include "trajectory_solver.hpp"

#include <algorithm>
#include <cmath>
#include <limits>

namespace pool {

namespace {

constexpr float kEps = 1e-5f;

bool is_finite_vec(Vec2 v) {
    return std::isfinite(v.x) && std::isfinite(v.y);
}

float dot(Vec2 a, Vec2 b) {
    return a.x * b.x + a.y * b.y;
}

float length_sq(Vec2 v) {
    return v.x * v.x + v.y * v.y;
}

float length(Vec2 v) {
    return std::sqrt(length_sq(v));
}

Vec2 normalize(Vec2 v) {
    const float len = length(v);
    if (len < kEps) return {0.0f, 0.0f};
    return {v.x / len, v.y / len};
}

struct CushionHit {
    bool hit = false;
    float distance = std::numeric_limits<float>::infinity();
    Vec2 normal{}; // inward normal from cushion
};

CushionHit ray_vs_cushions(Vec2 origin, Vec2 dir, const TableBounds& bounds, float radius) {
    CushionHit best;
    const float min_x = bounds.min_x + radius;
    const float max_x = bounds.max_x - radius;
    const float min_y = bounds.min_y + radius;
    const float max_y = bounds.max_y - radius;

    if (min_x >= max_x || min_y >= max_y) return best;

    auto check_plane = [&](float target, float o_comp, float d_comp, Vec2 inward_normal) {
        if (std::abs(d_comp) < kEps) return;
        const float t = (target - o_comp) / d_comp;
        if (t > kEps && t < best.distance) {
            best.hit = true;
            best.distance = t;
            best.normal = inward_normal;
        }
    };

    if (dir.x < -kEps) check_plane(min_x, origin.x, dir.x, {1.0f, 0.0f});
    if (dir.x > kEps)  check_plane(max_x, origin.x, dir.x, {-1.0f, 0.0f});
    if (dir.y < -kEps) check_plane(min_y, origin.y, dir.y, {0.0f, 1.0f});
    if (dir.y > kEps)  check_plane(max_y, origin.y, dir.y, {0.0f, -1.0f});

    return best;
}

// Swept circle vs static circle (combined radius R_cue + R_obj)
bool ray_vs_circle(Vec2 origin, Vec2 dir, Vec2 center, float combined_radius, float& out_t) {
    const Vec2 m{origin.x - center.x, origin.y - center.y};
    const float b = dot(m, dir);
    const float c = dot(m, m) - combined_radius * combined_radius;

    // Already overlapping
    if (c <= 0.0f) {
        if (b < 0.0f) {
            out_t = 0.0f;
            return true;
        }
        return false;
    }

    // Pointing away
    if (b > 0.0f) return false;

    const float disc = b * b - c;
    if (disc < 0.0f) return false;

    const float t = -b - std::sqrt(disc);
    if (t < 0.0f) return false;
    out_t = t;
    return true;
}

void trace_ball_with_cushions(
    Vec2 start_pos,
    Vec2 start_dir,
    float start_speed,
    float radius,
    const TableBounds& table,
    const PhysicsConfig& physics,
    std::vector<LineSegment>& out_segments) {

    Vec2 pos = start_pos;
    Vec2 dir = normalize(start_dir);
    float speed = start_speed;

    if (length_sq(dir) < kEps || speed <= kEps) return;

    const float two_a = 2.0f * physics.table_deceleration;
    const int max_segs = std::max(1, physics.max_bounces + 1);

    for (int i = 0; i < max_segs && speed > kEps; ++i) {
        const float stop_dist = (speed * speed) / two_a;
        const CushionHit wall = ray_vs_cushions(pos, dir, table, radius);

        if (!wall.hit || stop_dist <= wall.distance) {
            const Vec2 end_pos{pos.x + dir.x * stop_dist, pos.y + dir.y * stop_dist};
            out_segments.push_back({pos, end_pos, speed, 0.0f});
            break;
        }

        const float speed_at_wall = std::sqrt(std::max(0.0f, speed * speed - two_a * wall.distance));
        const Vec2 wall_pos{pos.x + dir.x * wall.distance, pos.y + dir.y * wall.distance};
        out_segments.push_back({pos, wall_pos, speed, speed_at_wall});

        // Reflect direction across cushion normal
        const float dn = dot(dir, wall.normal);
        dir = normalize({dir.x - 2.0f * dn * wall.normal.x, dir.y - 2.0f * dn * wall.normal.y});
        pos = wall_pos;
        speed = speed_at_wall * physics.wall_restitution;
    }
}

} // namespace

TrajectoryResult solve_trajectory(const GameSnapshot& snapshot, const PhysicsConfig& physics) {
    TrajectoryResult res;

    // Validate physics parameters
    if (!std::isfinite(physics.max_shot_speed) || physics.max_shot_speed <= 0.0f ||
        !std::isfinite(physics.power_exponent) || physics.power_exponent <= 0.0f ||
        !std::isfinite(physics.table_deceleration) || physics.table_deceleration <= 0.0f ||
        !std::isfinite(physics.wall_restitution) || physics.wall_restitution < 0.0f || physics.wall_restitution > 1.0f ||
        !std::isfinite(physics.ball_restitution) || physics.ball_restitution < 0.0f || physics.ball_restitution > 1.0f) {
        res.error = "Invalid physics configuration";
        return res;
    }

    // Validate table bounds
    if (!std::isfinite(snapshot.table.min_x) || !std::isfinite(snapshot.table.max_x) ||
        !std::isfinite(snapshot.table.min_y) || !std::isfinite(snapshot.table.max_y) ||
        snapshot.table.min_x >= snapshot.table.max_x ||
        snapshot.table.min_y >= snapshot.table.max_y) {
        res.error = "Invalid table bounds";
        return res;
    }

    if (!std::isfinite(snapshot.cue_angle_rad) || !std::isfinite(snapshot.cue_power)) {
        res.error = "Non-finite cue angle or power";
        return res;
    }

    if (snapshot.cue_ball_index < 0 ||
        static_cast<size_t>(snapshot.cue_ball_index) >= snapshot.balls.size()) {
        res.error = "Invalid cue_ball_index";
        return res;
    }

    const BallState& cue = snapshot.balls[static_cast<size_t>(snapshot.cue_ball_index)];
    if (!cue.active || !is_finite_vec(cue.pos) || !std::isfinite(cue.radius) || cue.radius <= 0.0f) {
        res.error = "Invalid cue ball state";
        return res;
    }

    const float clamped_power = std::clamp(snapshot.cue_power, 0.0f, 1.0f);
    res.valid = true;
    if (clamped_power <= kEps) {
        return res; // Valid zero-power state: no motion
    }

    float speed = physics.max_shot_speed * std::pow(clamped_power, physics.power_exponent);
    Vec2 pos = cue.pos;
    Vec2 dir{std::cos(snapshot.cue_angle_rad), std::sin(snapshot.cue_angle_rad)};

    const float two_a = 2.0f * physics.table_deceleration;
    const int max_segs = std::max(1, physics.max_bounces + 1);

    for (int bounce = 0; bounce < max_segs && speed > kEps; ++bounce) {
        const float stop_dist = (speed * speed) / two_a;
        const CushionHit wall = ray_vs_cushions(pos, dir, snapshot.table, cue.radius);

        // Find closest active object ball hit along current ray
        int hit_idx = -1;
        float best_ball_t = std::numeric_limits<float>::infinity();

        for (size_t i = 0; i < snapshot.balls.size(); ++i) {
            if (static_cast<int32_t>(i) == snapshot.cue_ball_index) continue;
            const BallState& obj = snapshot.balls[i];
            if (!obj.active || !is_finite_vec(obj.pos) || !std::isfinite(obj.radius) || obj.radius <= 0.0f) {
                continue;
            }
            float t = 0.0f;
            if (ray_vs_circle(pos, dir, obj.pos, cue.radius + obj.radius, t)) {
                if (t < best_ball_t) {
                    best_ball_t = t;
                    hit_idx = static_cast<int>(i);
                }
            }
        }

        const float wall_t = wall.hit ? wall.distance : std::numeric_limits<float>::infinity();
        const float nearest_event_t = std::min(best_ball_t, wall_t);

        // If cue ball stops before hitting either a ball or a cushion
        if (!std::isfinite(nearest_event_t) || stop_dist <= nearest_event_t) {
            const Vec2 end_pos{pos.x + dir.x * stop_dist, pos.y + dir.y * stop_dist};
            res.cue_pre_impact.push_back({pos, end_pos, speed, 0.0f});
            return res;
        }

        // Ball collision happens before cushion
        if (hit_idx >= 0 && best_ball_t <= wall_t) {
            const BallState& target = snapshot.balls[static_cast<size_t>(hit_idx)];
            const Vec2 ghost{pos.x + dir.x * best_ball_t, pos.y + dir.y * best_ball_t};
            const float speed_at_hit = std::sqrt(std::max(0.0f, speed * speed - two_a * best_ball_t));

            res.cue_pre_impact.push_back({pos, ghost, speed, speed_at_hit});
            res.hit_object_ball = true;
            res.hit_ball_id = target.id;
            res.ghost_ball_pos = ghost;

            const Vec2 normal = normalize({target.pos.x - ghost.x, target.pos.y - ghost.y});
            const float dir_dot_n = std::max(0.0f, dot(dir, normal));
            const float impulse_scale = 0.5f * (1.0f + physics.ball_restitution);

            // Object ball velocity along impact normal
            const float obj_speed = speed_at_hit * dir_dot_n * impulse_scale;
            trace_ball_with_cushions(
                target.pos, normal, obj_speed, target.radius,
                snapshot.table, physics, res.object_ball_path);

            // Cue ball post-impact velocity (stun/center-ball deflection)
            const Vec2 cue_vel_dir{
                dir.x - dir_dot_n * impulse_scale * normal.x,
                dir.y - dir_dot_n * impulse_scale * normal.y
            };
            const float cue_after_speed = speed_at_hit * length(cue_vel_dir);
            if (cue_after_speed > kEps) {
                trace_ball_with_cushions(
                    ghost, cue_vel_dir, cue_after_speed, cue.radius,
                    snapshot.table, physics, res.cue_post_impact_path);
            }
            return res;
        }

        // Otherwise cushion bounce first
        const float speed_at_wall = std::sqrt(std::max(0.0f, speed * speed - two_a * wall.distance));
        const Vec2 wall_pos{pos.x + dir.x * wall.distance, pos.y + dir.y * wall.distance};
        res.cue_pre_impact.push_back({pos, wall_pos, speed, speed_at_wall});

        const float dn = dot(dir, wall.normal);
        dir = normalize({dir.x - 2.0f * dn * wall.normal.x, dir.y - 2.0f * dn * wall.normal.y});
        pos = wall_pos;
        speed = speed_at_wall * physics.wall_restitution;
    }

    return res;
}

} // namespace pool
