// Reads a forked child that holds SYNTHETIC game-like data. This checks the
// reader, module lookup, chain resolution, tag stripping and snapshot decoding.
// It says nothing about the real game's layout.
#include "game_state.h"
#include "live_config.h"
#include "process_mem.h"

#include <cmath>
#include <csignal>
#include <cstdio>
#include <cstring>
#include <sys/wait.h>
#include <unistd.h>

using namespace poollive;

struct FakeBall {
    int32_t id;
    float x;
    float y;
    uint8_t onTable;
    uint8_t pad[3];
};
struct FakeRoot {
    uint64_t pad0;
    FakeBall* balls;   // stored with a heap tag in the top byte
    int32_t count;
    int32_t pad1;
    float aim[2];
};
alignas(64) static FakeRoot g_root;
static FakeBall g_balls[4];

static int g_failures = 0;
static void check(bool ok, const char* what) {
    std::printf("%s  %s\n", ok ? "PASS" : "FAIL", what);
    if (!ok) ++g_failures;
}

int main() {
    int pipefd[2];
    if (pipe(pipefd) != 0) return 2;

    const pid_t child = fork();
    if (child == 0) {
        g_balls[0] = {0, 0.0f, 0.0f, 1, {0, 0, 0}};     // cue ball
        g_balls[1] = {3, 1.0f, 0.1f, 1, {0, 0, 0}};     // object ball
        g_balls[2] = {4, 0.5f, -0.5f, 0, {0, 0, 0}};    // pocketed
        g_balls[3] = {5, 99.0f, 99.0f, 1, {0, 0, 0}};   // implausible position
        g_root.balls = reinterpret_cast<FakeBall*>(reinterpret_cast<uintptr_t>(g_balls) | (0xb4ull << 56));
        g_root.count = 4;
        g_root.aim[0] = 1.0f;
        g_root.aim[1] = 0.0f;
        const char go = 1;
        (void)!write(pipefd[1], &go, 1);
        for (;;) pause();
    }
    char go = 0;
    (void)!read(pipefd[0], &go, 1);

    ProcessMemory mem;
    std::string err;
    check(mem.attachPid(child, "test_process_reader", err), "attach to child and find its module in /proc/pid/maps");
    if (!mem.attached()) { std::printf("attach error: %s\n", err.c_str()); kill(child, SIGKILL); return 1; }
    check(mem.alive(), "alive() true for the running child");

    const ModuleRange& mod = mem.module();
    const uintptr_t rootAddr = reinterpret_cast<uintptr_t>(&g_root);
    check(mod.base <= rootAddr && rootAddr < mod.base + mod.size, "module range covers the data we placed");
    const uint64_t rootRva = rootAddr - mod.base;

    char cfgText[1024];
    std::snprintf(cfgText, sizeof(cfgText),
        "package=test.pkg\nmodule=test_process_reader\n"
        "table_min_x=-2\ntable_max_x=2\ntable_min_y=-1\ntable_max_y=1\nball_radius=0.1\ncue_ball_id=0\n"
        "balls_array_chain=%llu\nballs_array_is_pointer=true\nballs_elem_is_pointer=false\n"
        "balls_count_chain=%llu\nballs_count_kind=i32\nballs_stride=%zu\n"
        "balls_id_off=%zu\nballs_x_off=%zu\nballs_y_off=%zu\nballs_present_off=%zu\n"
        "balls_present_mode=nonzero_on_table\nballs_coord_type=f32\n"
        "aim_chain=%llu\naim_kind=dir_xy\naim_value_type=f32\naim_a_off=0\naim_b_off=4\n",
        (unsigned long long)(rootRva + offsetof(FakeRoot, balls)),
        (unsigned long long)(rootRva + offsetof(FakeRoot, count)), sizeof(FakeBall),
        offsetof(FakeBall, id), offsetof(FakeBall, x), offsetof(FakeBall, y), offsetof(FakeBall, onTable),
        (unsigned long long)(rootRva + offsetof(FakeRoot, aim)));

    LiveConfig cfg;
    check(parseConfig(cfgText, cfg, err), "parseConfig accepts a complete config");

    LiveConfig bad;
    check(!parseConfig("package=x\n", bad, err) && err.find("module") != std::string::npos, "parseConfig lists missing keys");

    ReadFn rd = [&](uintptr_t a, void* o, size_t n) { return mem.read(a, o, n); };
    Snapshot snap;
    const bool ok = readSnapshot(cfg, mod.base, mod.size, rd, snap, err);
    if (!ok) std::printf("snapshot error: %s\n", err.c_str());
    check(ok, "readSnapshot succeeds through a tagged pointer");
    check(ok && std::fabs(snap.cue.x) < 1e-6 && std::fabs(snap.cue.y) < 1e-6, "cue ball found at (0,0)");
    check(ok && snap.balls.size() == 1 && snap.balls[0].id == 3, "pocketed and implausible balls excluded, ball 3 kept");
    check(ok && snap.ballsDropped == 1, "implausible ball counted as dropped");
    check(ok && std::fabs(snap.aimDir.x - 1.0) < 1e-6 && std::fabs(snap.aimDir.y) < 1e-6, "aim direction (1,0)");

    if (ok) {
        const std::string frame = buildFrameText(cfg, snap, 1);
        std::printf("--- frame text ---\n%s------------------\n", frame.c_str());
        check(frame.find("HIT 3 ") != std::string::npos, "frame reports contact with ball 3");
        check(frame.find("OSEG ") != std::string::npos && frame.find("CSEG ") != std::string::npos, "frame has object and cue post-contact lines");
        check(frame.rfind("END\n") == frame.size() - 4, "frame ends with END");
    }

    // an rva outside the module must be rejected, not read
    LiveConfig outside = cfg;
    outside.ballsCount.rva = mod.size + 8;
    Snapshot s2;
    check(!readSnapshot(outside, mod.base, mod.size, rd, s2, err) && err.find("outside module") != std::string::npos, "rva beyond module size is rejected");

    // unreadable memory must fail cleanly
    uint8_t scratch[8];
    check(!mem.read(0x10, scratch, sizeof(scratch)), "read of unmapped address fails");

    kill(child, SIGKILL);
    waitpid(child, nullptr, 0);
    check(!mem.alive(), "alive() false after the child exits");

    std::printf("%s (%d failures)\n", g_failures ? "FAILED" : "ALL PASSED", g_failures);
    return g_failures ? 1 : 0;
}
