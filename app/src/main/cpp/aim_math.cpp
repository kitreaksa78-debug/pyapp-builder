#include "aim_math.h"

#include <algorithm>
#include <cmath>
#include <limits>

namespace aim {

Vec2 add(Vec2 a, Vec2 b) { return {a.x + b.x, a.y + b.y}; }
Vec2 sub(Vec2 a, Vec2 b) { return {a.x - b.x, a.y - b.y}; }
Vec2 scale(Vec2 a, double s) { return {a.x * s, a.y * s}; }
double dot(Vec2 a, Vec2 b) { return a.x * b.x + a.y * b.y; }
double len2(Vec2 a) { return dot(a, a); }
double len(Vec2 a) { return std::sqrt(len2(a)); }
Vec2 norm(Vec2 a) {
    const double l = len(a);
    return l > 0.0 ? scale(a, 1.0 / l) : Vec2{0.0, 0.0};
}

namespace {

constexpr double kInf = std::numeric_limits<double>::infinity();

// Distance along unit vector d from o until the centre-to-centre distance
// to c equals `reach`. Returns kInf when there is no contact ahead.
double rayContact(Vec2 o, Vec2 d, Vec2 c, double reach) {
    const Vec2 oc = sub(o, c);
    const double b = dot(d, oc);
    if (b >= 0.0) return kInf;  // moving away from (or tangent to) the ball
    const double disc = b * b - (len2(oc) - reach * reach);
    if (disc < 0.0) return kInf;
    const double t = -b - std::sqrt(disc);
    const double tol = 1e-6 * reach;
    if (t < -tol) return kInf;  // already overlapping: not a new contact
    return std::max(t, 0.0);
}

double wallDistance(double p, double d, double lo, double hi) {
    if (d > 1e-12) return std::max((hi - p) / d, 0.0);
    if (d < -1e-12) return std::max((lo - p) / d, 0.0);
    return kInf;
}

}  // namespace

TraceResult tracePath(Vec2 origin, Vec2 dir, const Table& table,
                      const Ball* obstacles, std::size_t obstacleCount,
                      double maxDist, int maxBounces,
                      Segment* out, int maxSegments) {
    TraceResult r;
    Vec2 d = norm(dir);
    if (len2(d) == 0.0 || maxDist <= 0.0 || maxSegments <= 0) return r;
    if (!(table.minX < table.maxX) || !(table.minY < table.maxY)) return r;

    const double slackX = 1e-6 * (table.maxX - table.minX);
    const double slackY = 1e-6 * (table.maxY - table.minY);
    if (origin.x < table.minX - slackX || origin.x > table.maxX + slackX ||
        origin.y < table.minY - slackY || origin.y > table.maxY + slackY) {
        return r;
    }

    Vec2 p = origin;
    double remaining = maxDist;
    const double reach = 2.0 * table.ballRadius;

    while (remaining > 1e-12 && r.segmentCount < maxSegments) {
        const double tx = wallDistance(p.x, d.x, table.minX, table.maxX);
        const double ty = wallDistance(p.y, d.y, table.minY, table.maxY);
        const double tWall = std::min(tx, ty);

        double tBall = kInf;
        int ballIndex = -1;
        for (std::size_t i = 0; obstacles && i < obstacleCount; ++i) {
            const double t = rayContact(p, d, obstacles[i].pos, reach);
            if (t < tBall) { tBall = t; ballIndex = static_cast<int>(i); }
        }

        if (ballIndex >= 0 && tBall <= remaining && tBall <= tWall) {
            const Vec2 q = add(p, scale(d, tBall));
            out[r.segmentCount++] = {p, q};
            r.distance += tBall;
            r.hitBall = true;
            r.hitBallId = obstacles[ballIndex].id;
            r.cueCenterAtHit = q;
            r.objectCenter = obstacles[ballIndex].pos;
            return r;
        }

        if (tWall <= remaining) {
            Vec2 q = add(p, scale(d, tWall));
            // snap onto the limit that was reached to stop drift
            if (tx <= ty) q.x = d.x > 0 ? table.maxX : table.minX;
            if (ty <= tx) q.y = d.y > 0 ? table.maxY : table.minY;
            out[r.segmentCount++] = {p, q};
            r.distance += tWall;
            remaining -= tWall;
            p = q;
            if (r.bounces >= maxBounces) return r;
            if (tx <= ty) d.x = -d.x;
            if (ty <= tx) d.y = -d.y;
            ++r.bounces;
            continue;
        }

        const Vec2 q = add(p, scale(d, remaining));
        out[r.segmentCount++] = {p, q};
        r.distance += remaining;
        return r;
    }
    return r;
}

Collision idealCollision(Vec2 incomingDir, Vec2 cueCenterAtHit, Vec2 objectCenter) {
    const Vec2 d = norm(incomingDir);
    Vec2 n = norm(sub(objectCenter, cueCenterAtHit));
    if (len2(n) == 0.0) n = d;
    const double along = dot(d, n);
    const Vec2 tangent = sub(d, scale(n, along));
    Collision c;
    c.objectDir = n;
    c.objectFactor = std::max(along, 0.0);
    c.cueFactor = len(tangent);
    c.cueDir = c.cueFactor > 1e-9 ? norm(tangent) : Vec2{0.0, 0.0};
    return c;
}

}  // namespace aim
