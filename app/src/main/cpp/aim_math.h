// aim_math.h
// Pure math for the 8 Ball Pool aim module. No game data, no globals, no I/O.
// Everything here is verifiable without the game; game-dependent inputs arrive
// as plain arguments (ball positions in table space, view-projection matrix).
//
// Table space: top-down 2D, meters. Origin at the center of the bed of the
// table (spot). +X toward the right-hand long rail, +Y toward the top short
// rail, as seen from the camera's dominant top-down view. Left/right-handed
// concerns are irrelevant because we compute in this 2D plane and project with
// the game's own view-projection matrix afterwards.
#pragma once
#include <cmath>
#include <cstddef>

namespace aim {

struct Vec2 { double x, y; };
struct Vec3 { double x, y, z; };

Vec2  vadd(Vec2 a, Vec2 b);
Vec2  vsub(Vec2 a, Vec2 b);
Vec2  vscale(Vec2 a, double s);
double vlen(Vec2 a);
double vlen2(Vec2 a);
Vec2  vnorm(Vec2 a);
double vdot(Vec2 a, Vec2 b);

// Smallest angle difference a->b in (-pi, pi].
double angleDelta(double from, double to);

// First intersection of ray (origin o, unit direction d) with circle
// (center c, radius r). Returns t >= 0 along the ray, or -1.0 if no hit.
double rayCircleT(Vec2 o, Vec2 d, Vec2 c, double r);

struct Ball {
    Vec2  pos;      // table space, meters
    int   id;       // 0 = cue ball; -1 = invalid/not present
    bool  present;  // on table (not potted)
};

// Bounce a ray inside the playfield rectangle. Playfield half-extents are
// (hx, hy); the ball center must stay >= ballRadius from each cushion face.
// Returns the fraction t of the ray that fits before a cushion hit, the point
// of contact, and the reflected direction. If no cushion is hit within the
// remaining length, t is the remaining length and reflected == d.
struct CushionHit {
    double t;        // distance traveled this segment
    Vec2   point;    // contact point (ball center position at contact)
    Vec2   reflected;// unit direction after reflection (== d if none)
    bool   hit;      // true if a cushion was struck
};
CushionHit bounceInPlayfield(Vec2 o, Vec2 d, double maxDist,
                             double hx, double hy, double ballRadius);

struct PathSegment { Vec2 from, to; };

// Full guideline: from cue ball along aim direction, reflect off cushions up
// to maxBounces times, stop at the first ball contact or when travel exceeds
// maxDist. Fills segments (at least 1) and, on a ball hit, the target ball and
// the contact point. Returns number of segments written (<= maxSegments).
int simulatePath(Vec2 cuePos, Vec2 aimDir,
                 const Ball* balls, std::size_t ballCount,
                 double hx, double hy, double ballRadius,
                 int maxBounces, double maxDist,
                 PathSegment* segments, int maxSegments,
                 int* hitBallId, Vec2* contactPoint);

// --- 3D projection -----------------------------------------------------------

// Row-major 4x4. buildViewProjection composes RH look-at + perspective.
void mat4Identity(double m[16]);
void buildLookAtRH(Vec3 eye, Vec3 at, Vec3 up, double m[16]);
void buildPerspectiveRH(double fovYRad, double aspect, double zNear, double zFar, double m[16]);
void mat4Mul(const double a[16], const double b[16], double out[16]);

// Project a world point through the view-projection matrix to pixel
// coordinates. Returns false when the point is behind the camera, too close,
// or produces non-finite results. (0,0) is the top-left of a w x h viewport.
bool worldToScreen(Vec3 world, const double vp[16], double w, double h,
                   double* outX, double* outY, double* outDepth);

// --- aim smoothing -----------------------------------------------------------

// Exponential approach of `current` angle toward `target` with time constant
// `tauSec`, clamped to maxTurnRad per second. dtSec > 0.
double smoothAngle(double current, double target, double dtSec,
                   double tauSec, double maxTurnRadPerSec);

} // namespace aim
