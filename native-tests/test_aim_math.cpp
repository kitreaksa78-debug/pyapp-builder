#include "aim_math.h"

#include <cmath>
#include <cstdio>

using namespace aim;

static int g_failures = 0;

static void check(bool ok, const char* what) {
    std::printf("%s  %s\n", ok ? "PASS" : "FAIL", what);
    if (!ok) ++g_failures;
}

static bool near(double a, double b, double eps = 1e-9) { return std::fabs(a - b) <= eps; }
static bool nearV(Vec2 a, Vec2 b, double eps = 1e-9) { return near(a.x, b.x, eps) && near(a.y, b.y, eps); }

int main() {
    const Table table{-1.0, 1.0, -1.0, 1.0, 0.1};
    Segment seg[16];

    {   // straight shot, head-on contact
        Ball balls[] = {{{1.0, 0.0}, 5}};
        TraceResult r = tracePath({0, 0}, {1, 0}, table, balls, 1, 10.0, 3, seg, 16);
        check(r.hitBall && r.hitBallId == 5, "head-on: hits ball 5");
        check(nearV(r.cueCenterAtHit, {0.8, 0.0}), "head-on: cue centre at contact is (0.8, 0)");
        Collision c = idealCollision({1, 0}, r.cueCenterAtHit, r.objectCenter);
        check(nearV(c.objectDir, {1, 0}) && near(c.objectFactor, 1.0), "head-on: object takes all speed");
        check(near(c.cueFactor, 0.0) && nearV(c.cueDir, {0, 0}), "head-on: cue ball stops");
    }
    {   // 30 degree cut: object leaves at 30 deg, cue at -60 deg (90 deg apart)
        Ball balls[] = {{{1.0, 0.1}, 7}};
        TraceResult r = tracePath({0, 0}, {1, 0}, table, balls, 1, 10.0, 3, seg, 16);
        check(r.hitBall && near(r.cueCenterAtHit.x, 1.0 - std::sqrt(0.03), 1e-9), "cut: contact x = 1 - sqrt(0.03)");
        Collision c = idealCollision({1, 0}, r.cueCenterAtHit, r.objectCenter);
        check(near(std::atan2(c.objectDir.y, c.objectDir.x), M_PI / 6, 1e-9), "cut: object direction 30 deg");
        check(near(dot(c.objectDir, c.cueDir), 0.0, 1e-9), "cut: object and cue directions are perpendicular");
        check(near(c.objectFactor, std::sqrt(3.0) / 2, 1e-9) && near(c.cueFactor, 0.5, 1e-9), "cut: speed shares sqrt(3)/2 and 1/2");
    }
    {   // cushion bounces, expected vertices computed by hand
        TraceResult r = tracePath({0, 0}, {2, 1}, table, nullptr, 0, 100.0, 2, seg, 16);
        check(r.segmentCount == 3 && r.bounces == 2, "bounce: 3 segments after 2 reflections");
        check(nearV(seg[0].to, {1.0, 0.5}) && nearV(seg[1].to, {0.0, 1.0}) && nearV(seg[2].to, {-1.0, 0.5}),
              "bounce: vertices (1,0.5) (0,1) (-1,0.5)");
    }
    {   // a ball beyond maxDist must not be reported as hit
        Ball balls[] = {{{1.0, 0.0}, 3}};
        TraceResult r = tracePath({0, 0}, {1, 0}, table, balls, 1, 0.5, 3, seg, 16);
        check(!r.hitBall && r.segmentCount == 1 && near(r.distance, 0.5), "range: ball outside maxDist is not a hit");
    }
    {   // ball behind the cue ball is ignored
        Ball balls[] = {{{-0.5, 0.0}, 3}};
        TraceResult r = tracePath({0, 0}, {1, 0}, table, balls, 1, 10.0, 0, seg, 16);
        check(!r.hitBall && r.segmentCount == 1 && nearV(seg[0].to, {1.0, 0.0}), "behind: ignored, stops at cushion with 0 bounces");
    }
    {   // ball reached only after one cushion bounce
        Ball balls[] = {{{-0.5, 0.0}, 9}};
        TraceResult r = tracePath({0, 0}, {1, 0}, table, balls, 1, 10.0, 2, seg, 16);
        check(r.hitBall && r.hitBallId == 9 && r.bounces == 1 && near(r.cueCenterAtHit.x, -0.3, 1e-9),
              "rebound: hits ball 9 after one bounce, contact x = -0.3");
    }
    {   // exact corner: both axes reflect, no crash, path returns
        TraceResult r = tracePath({0, 0}, {1, 1}, table, nullptr, 0, 100.0, 1, seg, 16);
        check(r.segmentCount == 2 && nearV(seg[0].to, {1, 1}) && nearV(seg[1].to, {-1, -1}), "corner: reflects back along the diagonal");
    }
    {   // invalid input
        check(tracePath({5, 0}, {1, 0}, table, nullptr, 0, 10, 1, seg, 16).segmentCount == 0, "invalid: origin outside table gives no path");
        check(tracePath({0, 0}, {0, 0}, table, nullptr, 0, 10, 1, seg, 16).segmentCount == 0, "invalid: zero direction gives no path");
        check(tracePath({0, 0}, {1, 0}, table, nullptr, 0, 10, 5, seg, 2).segmentCount == 2, "invalid: output capped at maxSegments");
    }
    std::printf("%s (%d failures)\n", g_failures ? "FAILED" : "ALL PASSED", g_failures);
    return g_failures ? 1 : 0;
}
