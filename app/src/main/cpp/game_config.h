#pragma once
// All build-dependent game values live here and nowhere else.
// kUnset means "not measured yet"; it is distinct from a real zero.
// Nothing in this file has been verified against any 8 Ball Pool build.
#include <cstdint>

namespace cfg {

constexpr uint64_t kUnset = UINT64_MAX;

// Shared library inside the game process whose mapping holds the aim-line data,
// e.g. "libunity.so" or "libil2cpp.so". UNKNOWN: leave empty until measured.
constexpr const char* kModuleName = "";

// Offset of the aim-line structure from the module's lowest mapped address.
// Source: none yet. UNKNOWN.
constexpr uint64_t kLongLineModuleOffset = kUnset;

// Offset of the float inside that structure. Taken from the supplied code
// ("target_addr + 0x10"), which called its own addresses examples.
// Unverified: confirm in ReClass on the real build.
constexpr uint64_t kLongLineFieldOffset = 0x10;

// Value written. Taken from the supplied code. Uncalibrated.
constexpr float kLongLineValue = 9999.0f;

}  // namespace cfg
