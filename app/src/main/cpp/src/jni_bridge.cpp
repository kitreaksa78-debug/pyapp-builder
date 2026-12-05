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

constexpr size_t kHeaderSize = 16;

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
    if (!g_config.is_ready_for_memory_read()) {
        g_last_status = "Config loaded (offsets incomplete)";
    } else {
        g_last_status = "Config ready";
    }
    return JNI_TRUE;
}

JNIEXPORT jstring JNICALL
Java_com_rebase_poolreader_NativeBridge_nativeGetStatusText(JNIEnv* env, jclass /* clazz */) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return env->NewStringUTF(g_last_status.c_str());
}

JNIEXPORT jfloatArray JNICALL
Java_com_rebase_poolreader_NativeBridge_nativeStepAndSolve(JNIEnv* env, jclass /* clazz */) {
    std::lock_guard<std::mutex> lock(g_mutex);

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

    pool::PhysicsConfig phys;
    if (g_config.max_shot_speed) phys.max_shot_speed = *g_config.max_shot_speed;
    if (g_config.power_exponent) phys.power_exponent = *g_config.power_exponent;
    if (g_config.table_deceleration) phys.table_deceleration = *g_config.table_deceleration;
    if (g_config.wall_restitution) phys.wall_restitution = *g_config.wall_restitution;
    if (g_config.ball_restitution) phys.ball_restitution = *g_config.ball_restitution;
    if (g_config.spin_follow_factor) phys.spin_follow_factor = *g_config.spin_follow_factor;
    if (g_config.spin_side_wall_factor) phys.spin_side_wall_factor = *g_config.spin_side_wall_factor;

    const pool::TrajectoryResult res = pool::solve_trajectory(snap, phys);
    if (!res.valid) {
        g_last_status = res.error;
        jfloat header[kHeaderSize] = {};
        header[0] = static_cast<jfloat>(status_to_code(pool::ReadStatus::InvalidGameData));
        jfloatArray arr = env->NewFloatArray(kHeaderSize);
        if (arr) env->SetFloatArrayRegion(arr, 0, kHeaderSize, header);
        return arr;
    }

    g_last_status = res.is_aiming ? "OK" : "Waiting for aim";
    const size_t n1 = res.cue_pre_impact.size();
    const size_t n2 = res.object_ball_path.size();
    const size_t n3 = res.cue_post_impact_path.size();

    std::vector<jfloat> packed;
    packed.reserve(kHeaderSize + (n1 + n2 + n3) * 4);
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

    jfloatArray arr = env->NewFloatArray(static_cast<jsize>(packed.size()));
    if (arr) {
        env->SetFloatArrayRegion(arr, 0, static_cast<jsize>(packed.size()), packed.data());
    }
    return arr;
}

JNIEXPORT void JNICALL
Java_com_rebase_poolreader_NativeBridge_nativeShutdown(JNIEnv* /* env */, jclass /* clazz */) {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_reader.detach();
    g_last_status = "Detached";
}

} // extern "C"
