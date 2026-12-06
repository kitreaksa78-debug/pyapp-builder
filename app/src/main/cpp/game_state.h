#pragma once
#include "aim_math.h"
#include "live_config.h"

#include <cstddef>
#include <cstdint>
#include <functional>
#include <string>
#include <vector>

namespace poollive {

using ReadFn = std::function<bool(uintptr_t addr, void* out, size_t n)>;

struct Snapshot {
    std::vector<aim::Ball> balls;  // on-table balls other than the cue ball
    aim::Vec2 cue;
    aim::Vec2 aimDir;              // unit vector
    int ballsRead = 0;
    int ballsDropped = 0;          // unreadable, non-finite or outside the table
};

// Strips the Android heap tag (top byte) from a pointer read out of the game.
uint64_t untagPointer(uint64_t p);

// Resolves a chain to the address it designates. Fails on any unreadable or
// implausible pointer, or if the root rva lies outside the module.
bool resolveChain(const Chain& chain, uintptr_t moduleBase, size_t moduleSize,
                  const ReadFn& read, uintptr_t* out, std::string& err);

bool readSnapshot(const LiveConfig& cfg, uintptr_t moduleBase, size_t moduleSize,
                  const ReadFn& read, Snapshot& out, std::string& err);

// Text frame consumed by the Kotlin overlay. Lengths are game units.
std::string buildFrameText(const LiveConfig& cfg, const Snapshot& snap, uint64_t seq);

}  // namespace poollive
