#include "game_state.h"

#include <algorithm>
#include <cmath>
#include <cstdio>

namespace poollive {
namespace {

constexpr size_t kMaxBalls = 64;
constexpr uint64_t kUserSpaceLimit = 1ull << 48;

bool plausiblePointer(uint64_t p) { return p >= 0x10000 && p < kUserSpaceLimit; }

bool readCoord(const ReadFn& read, uintptr_t addr, CoordType type, double* out) {
    if (type == CoordType::F32) {
        float f = 0;
        if (!read(addr, &f, sizeof(f))) return false;
        *out = f;
    } else {
        double d = 0;
        if (!read(addr, &d, sizeof(d))) return false;
        *out = d;
    }
    return std::isfinite(*out);
}

bool readPointer(const ReadFn& read, uintptr_t addr, uint64_t* out) {
    uint64_t v = 0;
    if (!read(addr, &v, sizeof(v))) return false;
    v = untagPointer(v);
    if (!plausiblePointer(v)) return false;
    *out = v;
    return true;
}

}  // namespace

uint64_t untagPointer(uint64_t p) { return p & 0x00FFFFFFFFFFFFFFull; }

bool resolveChain(const Chain& chain, uintptr_t moduleBase, size_t moduleSize,
                  const ReadFn& read, uintptr_t* out, std::string& err) {
    if (moduleBase == 0 || chain.rva >= moduleSize) { err = "rva outside module image"; return false; }
    uint64_t addr = moduleBase + chain.rva;
    for (size_t i = 0; i < chain.offsets.size(); ++i) {
        uint64_t next = 0;
        if (!readPointer(read, static_cast<uintptr_t>(addr), &next)) {
            err = "chain step " + std::to_string(i) + ": unreadable or implausible pointer";
            return false;
        }
        const int64_t off = chain.offsets[i];
        if ((off < 0 && next < static_cast<uint64_t>(-off)) || next + static_cast<uint64_t>(off) >= kUserSpaceLimit) {
            err = "chain step " + std::to_string(i) + ": offset leaves user address space";
            return false;
        }
        addr = next + static_cast<uint64_t>(off);
    }
    *out = static_cast<uintptr_t>(addr);
    return true;
}

bool readSnapshot(const LiveConfig& cfg, uintptr_t moduleBase, size_t moduleSize,
                  const ReadFn& read, Snapshot& out, std::string& err) {
    Snapshot s;

    uintptr_t arraySlot = 0, countAddr = 0;
    if (!resolveChain(cfg.ballsArray, moduleBase, moduleSize, read, &arraySlot, err)) { err = "balls_array_chain: " + err; return false; }
    if (!resolveChain(cfg.ballsCount, moduleBase, moduleSize, read, &countAddr, err)) { err = "balls_count_chain: " + err; return false; }

    uint64_t arrayBase = arraySlot;
    if (cfg.ballsArrayIsPointer && !readPointer(read, arraySlot, &arrayBase)) { err = "balls array pointer unreadable or null"; return false; }

    uint64_t count = 0;
    if (cfg.ballsCountKind == CountKind::EndPointer) {
        uint64_t end = 0;
        if (!readPointer(read, countAddr, &end)) { err = "balls end pointer unreadable"; return false; }
        if (end < arrayBase || (end - arrayBase) % cfg.ballsStride != 0) { err = "end pointer inconsistent with array base and stride"; return false; }
        count = (end - arrayBase) / cfg.ballsStride;
    } else {
        int32_t raw = 0;
        if (!read(countAddr, &raw, sizeof(raw))) { err = "ball count unreadable"; return false; }
        if (cfg.ballsCountKind == CountKind::I32 && raw < 0) { err = "negative ball count"; return false; }
        count = static_cast<uint32_t>(raw);
    }
    if (count == 0) { err = "ball count is 0 (no table on screen?)"; return false; }
    if (count > kMaxBalls) { err = "ball count " + std::to_string(count) + " exceeds limit " + std::to_string(kMaxBalls); return false; }

    const double marginX = 2.0 * cfg.ballRadius, marginY = 2.0 * cfg.ballRadius;
    bool haveCue = false;
    for (uint64_t i = 0; i < count; ++i) {
        ++s.ballsRead;
        uint64_t elem = arrayBase + i * cfg.ballsStride;
        if (cfg.ballsElemIsPointer && !readPointer(read, static_cast<uintptr_t>(elem), &elem)) { ++s.ballsDropped; continue; }

        int32_t id = 0;
        uint8_t present = 0;
        double x = 0, y = 0;
        if (!read(static_cast<uintptr_t>(elem + cfg.ballIdOff), &id, sizeof(id)) ||
            !read(static_cast<uintptr_t>(elem + cfg.ballPresentOff), &present, sizeof(present)) ||
            !readCoord(read, static_cast<uintptr_t>(elem + cfg.ballXOff), cfg.ballCoordType, &x) ||
            !readCoord(read, static_cast<uintptr_t>(elem + cfg.ballYOff), cfg.ballCoordType, &y)) {
            ++s.ballsDropped;
            continue;
        }
        const bool onTable = cfg.presentMode == PresentMode::NonzeroOnTable ? present != 0 : present == 0;
        if (!onTable) continue;
        if (x < cfg.tableMinX - marginX || x > cfg.tableMaxX + marginX ||
            y < cfg.tableMinY - marginY || y > cfg.tableMaxY + marginY) { ++s.ballsDropped; continue; }

        if (id == cfg.cueBallId) { s.cue = {x, y}; haveCue = true; }
        else s.balls.push_back(aim::Ball{{x, y}, id});
    }
    if (!haveCue) { err = "cue ball (id " + std::to_string(cfg.cueBallId) + ") not found on table among " + std::to_string(s.ballsRead) + " balls"; return false; }

    uintptr_t aimAddr = 0;
    if (!resolveChain(cfg.aim, moduleBase, moduleSize, read, &aimAddr, err)) { err = "aim_chain: " + err; return false; }
    double a = 0, b = 0;
    if (!readCoord(read, static_cast<uintptr_t>(aimAddr + cfg.aimAOff), cfg.aimValueType, &a)) { err = "aim value A unreadable or not finite"; return false; }
    if (cfg.aimKind == AimKind::DirXY) {
        if (!readCoord(read, static_cast<uintptr_t>(aimAddr + cfg.aimBOff), cfg.aimValueType, &b)) { err = "aim value B unreadable or not finite"; return false; }
        s.aimDir = aim::norm({a, b});
    } else {
        s.aimDir = {std::cos(a), std::sin(a)};
    }
    if (aim::len2(s.aimDir) < 0.5) { err = "aim direction is zero"; return false; }

    out = std::move(s);
    return true;
}

namespace {

aim::Vec2 clampToTable(aim::Vec2 p, const aim::Table& t) {
    return {std::clamp(p.x, t.minX, t.maxX), std::clamp(p.y, t.minY, t.maxY)};
}

void appendSegments(std::string& text, const char* tag, const aim::Segment* seg, int n) {
    char buf[160];
    for (int i = 0; i < n; ++i) {
        std::snprintf(buf, sizeof(buf), "%s %.6g %.6g %.6g %.6g\n", tag,
                      seg[i].from.x, seg[i].from.y, seg[i].to.x, seg[i].to.y);
        text += buf;
    }
}

}  // namespace

std::string buildFrameText(const LiveConfig& cfg, const Snapshot& snap, uint64_t seq) {
    constexpr int kMaxSeg = 8;
    constexpr int kCueBounces = 3;
    constexpr int kAfterBounces = 2;
    constexpr double kTraceDiagonals = 4.0;  // cue path length cap, in table diagonals
    constexpr double kAfterDiagonals = 0.6;  // post-contact lines at full speed share

    const aim::Table table{cfg.tableMinX, cfg.tableMaxX, cfg.tableMinY, cfg.tableMaxY, cfg.ballRadius};
    const double diag = std::hypot(table.maxX - table.minX, table.maxY - table.minY);

    aim::Segment cueSeg[kMaxSeg];
    const aim::TraceResult cue = aim::tracePath(snap.cue, snap.aimDir, table,
        snap.balls.data(), snap.balls.size(), kTraceDiagonals * diag, kCueBounces, cueSeg, kMaxSeg);

    char buf[256];
    std::string text;
    std::snprintf(buf, sizeof(buf), "FRAME %llu balls=%d dropped=%d\n", static_cast<unsigned long long>(seq),
                  static_cast<int>(snap.balls.size()) + 1, snap.ballsDropped);
    text += buf;
    std::snprintf(buf, sizeof(buf), "CUE %.6g %.6g\nAIM %.6g %.6g\n", snap.cue.x, snap.cue.y, snap.aimDir.x, snap.aimDir.y);
    text += buf;
    appendSegments(text, "SEG", cueSeg, cue.segmentCount);

    if (cue.hitBall) {
        std::snprintf(buf, sizeof(buf), "HIT %d %.6g %.6g %.6g %.6g\n", cue.hitBallId,
                      cue.cueCenterAtHit.x, cue.cueCenterAtHit.y, cue.objectCenter.x, cue.objectCenter.y);
        text += buf;

        const aim::Vec2 incoming = aim::norm(aim::sub(cueSeg[cue.segmentCount - 1].to, cueSeg[cue.segmentCount - 1].from));
        const aim::Collision col = aim::idealCollision(incoming, cue.cueCenterAtHit, cue.objectCenter);

        aim::Segment after[kMaxSeg];
        if (col.objectFactor > 1e-9) {
            const aim::TraceResult o = aim::tracePath(clampToTable(cue.objectCenter, table), col.objectDir, table,
                nullptr, 0, kAfterDiagonals * diag * col.objectFactor, kAfterBounces, after, kMaxSeg);
            appendSegments(text, "OSEG", after, o.segmentCount);
        }
        if (col.cueFactor > 1e-9) {
            const aim::TraceResult c = aim::tracePath(clampToTable(cue.cueCenterAtHit, table), col.cueDir, table,
                nullptr, 0, kAfterDiagonals * diag * col.cueFactor, kAfterBounces, after, kMaxSeg);
            appendSegments(text, "CSEG", after, c.segmentCount);
        }
    }
    text += "END\n";
    return text;
}

}  // namespace poollive
