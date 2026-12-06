#pragma once
#include <cstdint>
#include <string>
#include <vector>

namespace poollive {

// Address recipe: start at moduleBase + rva, then for each offset read a
// 64-bit pointer at the current address, remove its tag byte and add the
// offset. The resulting address is what the field lives at.
struct Chain {
    uint64_t rva = 0;
    std::vector<int64_t> offsets;
};

enum class CountKind { I32, U32, EndPointer };
enum class CoordType { F32, F64 };
enum class PresentMode { NonzeroOnTable, ZeroOnTable };
enum class AimKind { DirXY, AngleRad };

struct LiveConfig {
    std::string package;
    std::string module;

    // ball-centre limits and ball radius, in game units
    double tableMinX = 0, tableMaxX = 0, tableMinY = 0, tableMaxY = 0;
    double ballRadius = 0;
    int32_t cueBallId = 0;

    Chain ballsArray;
    bool ballsArrayIsPointer = false;
    bool ballsElemIsPointer = false;
    Chain ballsCount;
    CountKind ballsCountKind = CountKind::I32;
    uint64_t ballsStride = 0;  // distance between array slots in bytes
    uint64_t ballIdOff = 0, ballXOff = 0, ballYOff = 0, ballPresentOff = 0;
    PresentMode presentMode = PresentMode::NonzeroOnTable;
    CoordType ballCoordType = CoordType::F32;

    Chain aim;
    AimKind aimKind = AimKind::DirXY;
    CoordType aimValueType = CoordType::F32;
    uint64_t aimAOff = 0;  // x (dir_xy) or angle (angle_rad)
    uint64_t aimBOff = 0;  // y (dir_xy only)
};

// Parses "key=value" lines. Every missing or malformed required key is listed
// in `err`; returns false in that case.
bool parseConfig(const std::string& text, LiveConfig& out, std::string& err);

}  // namespace poollive
