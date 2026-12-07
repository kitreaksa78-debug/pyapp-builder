#include "aim_math.h"

namespace aim {

namespace {

Vec2 vadd(Vec2 a, Vec2 b) { return {a.x + b.x, a.y + b.y}; }
Vec2 vsub(Vec2 a, Vec2 b) { return {a.x - b.x, a.y - b.y}; }
Vec2 vscale(Vec2 a, double s) { return {a.x * s, a.y * s}; }
double vlen2(Vec2 a) { return a.x * a.x + a.y * a.y; }
double vdot(Vec2 a, Vec2 b) { return a.x * b.x + a.y * b.y; }

Vec2 vnorm(Vec2 a) {
    double l2 = vlen2(a);
    if (!(l2 > 1e-18)) return {0.0, 0.0};
    double inv = 1.0 / std::sqrt(l2);
    return {a.x * inv, a.y * inv};
}

double rayCircleT(Vec2 o, Vec2 d, Vec2 c, double r) {
    Vec2 oc = vsub(o, c);
    double b = vdot(d, oc);
    double cc = vlen2(oc) - r * r;
    if (cc < 0.0) return -1.0;
    double disc = b * b - cc;
    if (disc < 0.0) return -1.0;
    double sq = std::sqrt(disc);
    double t1 = -b - sq;
    double t2 = -b + sq;
    if (t1 > 1e-9) return t1;
    if (t2 > 1e-9) return t2;
    return -1.0;
}

} // namespace

CushionHit bounceInPlayfield(Vec2 o, Vec2 d, double maxDist,
                             double hx, double hy, double ballRadius) {
    double limX = hx - ballRadius;
    double limY = hy - ballRadius;
    double tX = -1.0;
    double tY = -1.0;

    if (d.x > 1e-12)      tX = ( limX - o.x) / d.x;
    else if (d.x < -1e-12) tX = (-limX - o.x) / d.x;

    if (d.y > 1e-12)      tY = ( limY - o.y) / d.y;
    else if (d.y < -1e-12) tY = (-limY - o.y) / d.y;

    double tWall = -1.0;
    int axis = -1;
    if (tX >= 0.0 && tX <= maxDist && (tWall < 0.0 || tX < tWall)) {
        tWall = tX;
        axis = 0;
    }
    if (tY >= 0.0 && tY <= maxDist && (tWall < 0.0 || tY < tWall)) {
        tWall = tY;
        axis = 1;
    }

    CushionHit r{};
    if (tWall < 0.0) {
        r.t = maxDist;
        r.point = vadd(o, vscale(d, maxDist));
        r.reflected = d;
        r.hit = false;
        return r;
    }

    r.t = tWall;
    r.point = vadd(o, vscale(d, tWall));
    r.reflected = d;
    r.hit = true;
    if (axis == 0) r.reflected.x = -d.x;
    else r.reflected.y = -d.y;
    return r;
}

int simulatePath(Vec2 cuePos, Vec2 aimDir,
                 const Ball* balls, std::size_t ballCount,
                 double hx, double hy, double ballRadius,
                 int maxBounces, double maxDist,
                 PathSegment* segments, int maxSegments,
                 int* hitBallId, Vec2* contactPoint) {
    Vec2 p = cuePos;
    Vec2 d = vnorm(aimDir);
    double remaining = maxDist;
    int n = 0;
    int bounces = 0;
    if (hitBallId) *hitBallId = -1;

    while (remaining > 1e-9 && bounces <= maxBounces && n < maxSegments) {
        double tBall = -1.0;
        int hitId = -1;
        for (std::size_t i = 0; i < ballCount; ++i) {
            if (!balls[i].present || balls[i].id == 0) continue;
            double t = rayCircleT(p, d, balls[i].pos, 2.0 * ballRadius);
            if (t >= 0.0 && (tBall < 0.0 || t < tBall)) {
                tBall = t;
                hitId = balls[i].id;
            }
        }

        double travel = (tBall >= 0.0 && tBall < remaining) ? tBall : remaining;
        CushionHit ch = bounceInPlayfield(p, d, travel, hx, hy, ballRadius);
        segments[n].from = p;
        segments[n].to = ch.point;
        ++n;
        remaining -= ch.t;

        if (ch.hit) {
            p = ch.point;
            d = ch.reflected;
            ++bounces;
        } else {
            if (hitId >= 0 && hitBallId) {
                *hitBallId = hitId;
                if (contactPoint) *contactPoint = ch.point;
            }
            break;
        }
    }
    return n;
}

} // namespace aim
