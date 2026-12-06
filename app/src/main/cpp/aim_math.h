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

double angleDelta(double from, double to);
double rayCircleT(Vec2 o, Vec2 d, Vec2 c, double r);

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

CushionHit bounceInPlayfield(Vec2 o, Vec2 d, double maxDist,
                             double hx, double hy, double ballRadius);

struct PathSegment { Vec2 from, to; };

int simulatePath(Vec2 cuePos, Vec2 aimDir,
                 const Ball* balls, std::size_t ballCount,
                 double hx, double hy, double ballRadius,
                 int maxBounces, double maxDist,
                 PathSegment* segments, int maxSegments,
                 int* hitBallId, Vec2* contactPoint);

void mat4Identity(double m[16]);
void buildLookAtRH(Vec3 eye, Vec3 at, Vec3 up, double m[16]);
void buildPerspectiveRH(double fovYRad, double aspect, double zNear, double zFar, double m[16]);
void mat4Mul(const double a[16], const double b[16], double out[16]);

bool worldToScreen(Vec3 world, const double vp[16], double w, double h,
                   double* outX, double* outY, double* outDepth);

double smoothAngle(double current, double target, double dtSec,
                   double tauSec, double maxTurnRadPerSec);

} // namespace aim
