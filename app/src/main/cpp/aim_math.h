#pragma once
#include <cmath>
#include <cstddef>

namespace aim {

struct Vec2 { double x, y; };

struct Ball {
    Vec2  pos;
    int   id;
    bool  present;
};

struct CushionHit {
    double t;
    Vec2   point;
    Vec2   reflected;
    bool   hit;
};

struct PathSegment { Vec2 from, to; };

CushionHit bounceInPlayfield(Vec2 o, Vec2 d, double maxDist,
                             double hx, double hy, double ballRadius);

int simulatePath(Vec2 cuePos, Vec2 aimDir,
                 const Ball* balls, std::size_t ballCount,
                 double hx, double hy, double ballRadius,
                 int maxBounces, double maxDist,
                 PathSegment* segments, int maxSegments,
                 int* hitBallId, Vec2* contactPoint);

} // namespace aim
