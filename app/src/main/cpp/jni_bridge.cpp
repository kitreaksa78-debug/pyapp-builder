// JNI entry points. Called from RootMain, which runs as root through
// `su -c app_process`, never from the app's own (unprivileged) process.
#include "game_state.h"
#include "live_config.h"
#include "process_mem.h"

#include <chrono>
#include <cstdio>
#include <jni.h>
#include <string>

namespace {

using Clock = std::chrono::steady_clock;

struct Session {
    poollive::LiveConfig cfg;
    poollive::ProcessMemory mem;
    bool configured = false;
    uint64_t seq = 0;
    Clock::time_point lastAttachTry{};
    std::string lastNotice;
};

Session g_session;

jstring toJava(JNIEnv* env, const std::string& s) { return env->NewStringUTF(s.c_str()); }

}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_rebase_poollive_NativeBridge_init(JNIEnv* env, jobject, jstring configText) {
    const char* raw = env->GetStringUTFChars(configText, nullptr);
    const std::string text = raw ? raw : "";
    if (raw) env->ReleaseStringUTFChars(configText, raw);

    std::string err;
    poollive::LiveConfig cfg;
    if (!poollive::parseConfig(text, cfg, err)) {
        g_session.configured = false;
        return toJava(env, err);
    }
    g_session.cfg = cfg;
    g_session.mem.detach();
    g_session.configured = true;
    g_session.seq = 0;
    return toJava(env, "");
}

// Returns either "STATUS <text>" or a full "FRAME ... END" block.
extern "C" JNIEXPORT jstring JNICALL
Java_com_rebase_poollive_NativeBridge_step(JNIEnv* env, jobject) {
    Session& s = g_session;
    if (!s.configured) return toJava(env, "STATUS not configured");

    if (!s.mem.attached() || !s.mem.alive()) {
        s.mem.detach();
        const auto now = Clock::now();
        if (now - s.lastAttachTry < std::chrono::seconds(1)) return toJava(env, "STATUS waiting for game");
        s.lastAttachTry = now;
        std::string err;
        if (!s.mem.attachPackage(s.cfg.package, s.cfg.module, err)) return toJava(env, "STATUS waiting: " + err);
        return toJava(env, "STATUS attached pid=" + std::to_string(s.mem.pid()) +
                           " module=" + s.mem.module().path +
                           " base=0x" + [&] { char b[32]; std::snprintf(b, sizeof(b), "%llx", (unsigned long long)s.mem.module().base); return std::string(b); }() +
                           " size=" + std::to_string(s.mem.module().size));
    }

    const poollive::ReadFn read = [&](uintptr_t a, void* o, size_t n) { return s.mem.read(a, o, n); };
    poollive::Snapshot snap;
    std::string err;
    if (!poollive::readSnapshot(s.cfg, s.mem.module().base, s.mem.module().size, read, snap, err)) {
        return toJava(env, "STATUS read failed: " + err);
    }
    return toJava(env, poollive::buildFrameText(s.cfg, snap, ++s.seq));
}
