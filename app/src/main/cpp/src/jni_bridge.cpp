#include <jni.h>

#include "memory_reader.hpp"
#include "offset_config.hpp"
#include "trajectory_solver.hpp"

#include <mutex>
#include <string>
#include <vector>

namespace {

std::mutex g_mutex;
pool::BuildOffsetConfig g_config;
pool::ProcessMemoryReader g_reader;
std::string g_last_status = "Config not loaded";
bool g_verify_sim_mode = false;
float g_sim_angle_deg = 12.0f;
float g_sim_power = 0.70f;
float g_sim_spin_x = 0.0f;
float g_sim_spin_y = 0.0f;

constexpr size_t kHeaderSize = 18;

int status_to_code(pool::ReadStatus st) {
    switch (st) {
        case pool::ReadStatus::Ok: return 0;
        case pool::ReadStatus::MissingOffsets: return 1;
        case pool::ReadStatus::ProcessNotFound: return 2;
        case pool::ReadStatus::ModuleNotFound: return 3;
        case pool::ReadStatus::ModuleSizeMismatch: return 4;
        case pool::ReadStatus::PermissionDenied: return 5;
        case pool::ReadStatus::ReadFailed: return 6;
        case pool::ReadStatus::InvalidGameData: return 7;
    }
    return 6;
}

pool::GameSnapshot build_verification_snapshot() {
    pool::GameSnapshot snap;
    snap.table = {0.0f, 1000.0f, 0.0f, 500.0f};
    snap.pockets = {
        {{0.0f, 0.0f}, 26.0f},
        {{500.0f, 0.0f}, 24.0f},
        {{1000.0f, 0.0f}, 26.0f},
        {{0.0f, 500.0f}, 26.0f},
        {{500.0f, 500.0f}, 24.0f},
        {{1000.0f, 500.0f}, 26.0f}
    };
    snap.balls = {
        {0, {250.0f, 250.0f}, 14.0f, true}, // Cue ball
        {1, {650.0f, 290.0f}, 14.0f, true}, // Solid 1
        {9, {720.0f, 190.0f}, 14.0f, true}  // Stripe 9
    };
    snap.cue_ball_index = 0;
    snap.cue_angle_rad = g_sim_angle_deg * 3.14159265f / 180.0f;
    snap.cue_power = g_sim_power;
    snap.cue_spin_x = g_sim_spin_x;
    snap.cue_spin_y = g_sim_spin_y;
    snap.is_aiming = true;
    snap.player_group = pool::BallGroup::Solid;
    return snap;
}

jfloatArray pack_result(JNIEnv* env, const pool::GameSnapshot& snap, const pool::TrajectoryResult& res) {
    const size_t n1 = res.cue_pre_impact.size();
    const size_t n2 = res.object_ball_path.size();
    const size_t n3 = res.cue_post_impact_path.size();

    std::vector<const pool::BallState*> active_balls;
    for (const auto& b : snap.balls) {
        if (b.active) active_balls.push_back(&b);
    }
    const size_t nb = active_balls.size();
    const size_t np = snap.pockets.size();

    std::vector<jfloat> packed;
    packed.reserve(kHeaderSize + (n1 + n2 + n3) * 4 + nb * 4 + np * 3);
    packed.push_back(0.0f);
    packed.push_back(snap.table.min_x);
    packed.push_back(snap.table.max_x);
    packed.push_back(snap.table.min_y);
    packed.push_back(snap.table.max_y);
    packed.push_back(snap.cue_power);
    packed.push_back(res.hit_object_ball ? 1.0f : 0.0f);
    packed.push_back(res.ghost_ball_pos.x);
    packed.push_back(res.ghost_ball_pos.y);
    packed.push_back(res.is_aiming ? 1.0f : 0.0f);
    packed.push_back(res.hit_legal_target ? 1.0f : 0.0f);
    packed.push_back(res.object_pocketed ? 1.0f : 0.0f);
    packed.push_back(res.cue_scratched ? 1.0f : 0.0f);
    packed.push_back(static_cast<jfloat>(n1));
    packed.push_back(static_cast<jfloat>(n2));
    packed.push_back(static_cast<jfloat>(n3));
    packed.push_back(static_cast<jfloat>(nb));
    packed.push_back(static_cast<jfloat>(np));

    auto append_segs = [&](const std::vector<pool::LineSegment>& segs) {
        for (const auto& s : segs) {
            packed.push_back(s.start.x);
            packed.push_back(s.start.y);
            packed.push_back(s.end.x);
            packed.push_back(s.end.y);
        }
    };
    append_segs(res.cue_pre_impact);
    append_segs(res.object_ball_path);
    append_segs(res.cue_post_impact_path);

    for (const auto* b : active_balls) {
        packed.push_back(static_cast<jfloat>(b->id));
        packed.push_back(b->pos.x);
        packed.push_back(b->pos.y);
        packed.push_back(b->radius);
    }
    for (const auto& p : snap.pockets) {
        packed.push_back(p.pos.x);
        packed.push_back(p.pos.y);
        packed.push_back(p.radius);
    }

    jfloatArray arr = env->NewFloatArray(static_cast<jsize>(packed.size()));
    if (arr) {
        env->SetFloatArrayRegion(arr, 0, static_cast<jsize>(packed.size()), packed.data());
    }
    return arr;
}

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_rebase_poolreader_NativeBridge_nativeLoadConfig(
    JNIEnv* env, jclass /* clazz */, jstring config_text) {
    const char* raw = env->GetStringUTFChars(config_text, nullptr);
    if (!raw) return JNI_FALSE;
    std::string text(raw);
    env->ReleaseStringUTFChars(config_text, raw);

    std::lock_guard<std::mutex> lock(g_mutex);
    pool::BuildOffsetConfig parsed;
    std::string err;
    if (!pool::parse_offset_config(text, parsed, err)) {
        g_last_status = "Config parse error: " + err;
        return JNI_FALSE;
    }
    g_config = std::move(parsed);
    g_reader.detach();
    g_last_status = g_config.is_ready_for_memory_read()
        ? "Config ready"
        : "Config loaded (offsets incomplete)";
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_rebase_poolreader_NativeBridge_nativeSetVerifySimMode(
    JNIEnv* /* env */, jclass /* clazz */, jboolean enabled, jfloat angle_deg, jfloat power, jfloat spin_x, jfloat spin_y) {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_verify_sim_mode = (enabled == JNI_TRUE);
    g_sim_angle_deg = angle_deg;
    g_sim_power = power;
    g_sim_spin_x = spin_x;
    g_sim_spin_y = spin_y;
}

JNIEXPORT jstring JNICALL
Java_com_rebase_poolreader_NativeBridge_nativeGetStatusText(JNIEnv* env, jclass /* clazz */) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return env->NewStringUTF(g_last_status.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_rebase_poolreader_NativeBridge_nativeGetModuleChecklist(JNIEnv* env, jclass /* clazz */) {
    std::lock_guard<std::mutex> lock(g_mutex);
    auto tag = [](bool ok) { return ok ? "[OK]" : "[UNSET]"; };
    std::string report;
    report += "1. Ball State: " + std::string(tag(g_config.ball_manager_ptr && g_config.ball_array_offset && g_config.ball_pos_x)) + "\n";
    report += "2. Table & Pockets: " + std::string(g_config.table_bounds_offset ? (g_config.pockets_offset ? "[OK+6P]" : "[TABLE ONLY]") : "[UNSET]") + "\n";
    report += "3. Cue & Power: " + std::string(tag(g_config.cue_manager_ptr && g_config.cue_power_offset && (g_config.cue_angle_offset || (g_config.cue_dir_x_offset && g_config.cue_dir_y_offset)))) + "\n";
    report += "4. Spin (English): " + std::string((g_config.cue_spin_x_offset || g_config.cue_spin_y_offset) ? "[OK]" : "[DEFAULT 0,0]") + "\n";
    report += "5. Collision Physics: [SOLVER READY]\n";
    report += "6. Match / Turn State: " + std::string(g_config.match_manager_ptr ? "[OK]" : "[ALWAYS AIMING]");
    return env->NewStringUTF(report.c_str());
}

JNIEXPORT jfloatArray JNICALL
Java_com_rebase_poolreader_NativeBridge_nativeStepAndSolve(JNIEnv* env, jclass /* clazz */) {
    std::lock_guard<std::mutex> lock(g_mutex);

    pool::PhysicsConfig phys;
    if (g_config.max_shot_speed) phys.max_shot_speed = *g_config.max_shot_speed;
    if (g_config.power_exponent) phys.power_exponent = *g_config.power_exponent;
    if (g_config.table_deceleration) phys.table_deceleration = *g_config.table_deceleration;
    if (g_config.wall_restitution) phys.wall_restitution = *g_config.wall_restitution;
    if (g_config.ball_restitution) phys.ball_restitution = *g_config.ball_restitution;
    if (g_config.spin_follow_factor) phys.spin_follow_factor = *g_config.spin_follow_factor;
    if (g_config.spin_side_wall_factor) phys.spin_side_wall_factor = *g_config.spin_side_wall_factor;

    if (g_verify_sim_mode) {
        const pool::GameSnapshot sim_snap = build_verification_snapshot();
        const pool::TrajectoryResult sim_res = pool::solve_trajectory(sim_snap, phys);
        g_last_status = "VERIFY SIM MODE";
        return pack_result(env, sim_snap, sim_res);
    }

    pool::GameSnapshot snap;
    const pool::ReadStatus st = g_reader.read_snapshot(g_config, snap);
    if (st != pool::ReadStatus::Ok) {
        g_last_status = g_reader.last_error();
        jfloat header[kHeaderSize] = {};
        header[0] = static_cast<jfloat>(status_to_code(st));
        jfloatArray arr = env->NewFloatArray(kHeaderSize);
        if (arr) env->SetFloatArrayRegion(arr, 0, kHeaderSize, header);
        return arr;
    }

    const pool::TrajectoryResult res = pool::solve_trajectory(snap, phys);
    if (!res.valid) {
        g_last_status = res.error;
        jfloat header[kHeaderSize] = {};
        header[0] = static_cast<jfloat>(status_to_code(pool::ReadStatus::InvalidGameData));
        jfloatArray arr = env->NewFloatArray(kHeaderSize);
        if (arr) env->SetFloatArrayRegion(arr, 0, kHeaderSize, header);
        return arr;
    }

    g_last_status = res.is_aiming ? "LIVE OK" : "Waiting for aim";
    return pack_result(env, snap, res);
}

JNIEXPORT void JNICALL
Java_com_rebase_poolreader_NativeBridge_nativeShutdown(JNIEnv* /* env */, jclass /* clazz */) {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_reader.detach();
    g_last_status = "Detached";
}

} // extern "C"
