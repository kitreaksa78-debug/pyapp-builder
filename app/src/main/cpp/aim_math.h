#pragma once
#include <cstddef>

// Pure 2D billiard geometry. Every length is in "game units": whatever unit the
// game stores ball positions in. Nothing here assumes meters or pixels.
namespace aim {

struct Vec2 {
    double x = 0.0;
    double y = 0.0;
};

Vec2 add(Vec2 a, Vec2 b);
Vec2 sub(Vec2 a, Vec2 b);
Vec2 scale(Vec2 a, double s);
double dot(Vec2 a, Vec2 b);
double len2(Vec2 a);
double len(Vec2 a);
Vec2 norm(Vec2 a);

struct Ball {
    Vec2 pos;
    int id = 0;
};

// Limits for the CENTRE of a ball (the point where a ball centre sits when the
// ball touches a cushion). ballRadius is used only for ball-to-ball contact.
struct Table {
    double minX = 0.0, maxX = 0.0;
    double minY = 0.0, maxY = 0.0;
    double ballRadius = 0.0;
};

struct Segment {
    Vec2 from;
    Vec2 to;
};

struct TraceResult {
    int segmentCount = 0;
    int bounces = 0;           // cushion reflections actually applied
    bool hitBall = false;
    int hitBallId = -1;
    Vec2 cueCenterAtHit;       // centre of the travelling ball when it touches
    Vec2 objectCenter;         // centre of the ball it touches
    double distance = 0.0;     // total length of the traced path
};

// Traces a ball from `origin` along `dir`, reflecting ideally off the four
// cushions (angle in = angle out, no spin, no energy loss). Stops at the first
// ball contact among `obstacles` (may be null), after `maxBounces` reflections
// or after `maxDist`. Returns zero segments if the origin is outside the table
// limits or the direction is zero. At most `maxSegments` are written.
TraceResult tracePath(Vec2 origin, Vec2 dir, const Table& table,
                      const Ball* obstacles, std::size_t obstacleCount,
                      double maxDist, int maxBounces,
                      Segment* out, int maxSegments);

struct Collision {
    Vec2 objectDir;        // unit vector, line of centres at contact
    double objectFactor;   // share of incoming speed carried by the object ball
    Vec2 cueDir;           // unit vector of the cue ball after contact (zero if it stops)
    double cueFactor;      // share of incoming speed kept by the cue ball
};

// Equal-mass, frictionless, spin-free sphere collision: the object ball leaves
// along the line of centres, the cue ball keeps the tangential component.
Collision idealCollision(Vec2 incomingDir, Vec2 cueCenterAtHit, Vec2 objectCenter);

}  // namespace aim
