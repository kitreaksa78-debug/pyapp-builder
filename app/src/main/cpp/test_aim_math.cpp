// test_aim_math.cpp — isolated checks for aim_math. No game required.
#include "aim_math.h"
#include <cstdio>
#include <cmath>
#include <cstdlib>

static int failures = 0;
static void check(bool ok, const char* what) {
    if (!ok) { ++failures; std::printf("FAIL: %s\n", what); }
}
static bool near(double a, double b, double eps = 1e-9) { return std::fabs(a - b) < eps; }

int main() {
    using namespace aim;

    // --- rayCircleT ---
    // Unit circle at origin, ray from (-5,0) along +X: contact at t = 4.
    check(near(rayCircleT({-5,0}, {1,0}, {0,0}, 1.0), 4.0), "rayCircleT head-on");
    // Parallel miss.
    check(rayCircleT({-5,2}, {1,0}, {0,0}, 1.0) < 0.0, "rayCircleT miss");
    // 45-degree approach to circle radius 1 centered (3,0) from origin: dist 3, impact at d = 3-1 = 2.
    {
        Vec2 d = vnorm(Vec2{1,0});
        check(near(rayCircleT({0,0}, d, {3,0}, 1.0), 2.0), "rayCircleT ghost");
    }
    // Origin inside circle -> -1.
    check(rayCircleT({0,0}, {1,0}, {0,0}, 1.0) < 0.0, "rayCircleT inside");

    // --- bounceInPlayfield ---
    // Table half-extents (1.27, 0.635) (9ft x 4.5ft full size, meters), ball r 0.028575.
    // Ball at origin traveling +X: limX = 1.27-0.028575 = 1.241425, so tWall = that.
    {
        double hx = 1.27, hy = 0.635, r = 0.028575;
        CushionHit ch = bounceInPlayfield({0,0}, {1,0}, 10.0, hx, hy, r);
        check(ch.hit && near(ch.t, hx - r), "bounce t");
        check(near(ch.reflected.x, -1.0) && near(ch.reflected.y, 0.0), "bounce reflection");
        check(near(ch.point.x, hx - r), "bounce point");
    }
    // Cushion farther than maxDist -> no hit.
    {
        CushionHit ch = bounceInPlayfield({0,0}, {1,0}, 0.5, 1.27, 0.635, 0.028575);
        check(!ch.hit && near(ch.t, 0.5), "no bounce within range");
    }
    // Mostly +X in a square: long rail first, only x reflects, y component kept.
    {
        Vec2 d = vnorm(Vec2{1,0.1});
        CushionHit ch = bounceInPlayfield({0,0}, d, 10.0, 1.0, 1.0, 0.0);
        check(ch.hit && near(ch.t, 1.0 / d.x), "x-rail bounce t");
        check(near(ch.reflected.x, -d.x) && near(ch.reflected.y, d.y), "x-rail bounce dir");
        check(near(vlen(ch.reflected), 1.0), "reflection preserves length");
    }

    // --- simulatePath ---
    {
        double hx = 1.27, hy = 0.635, r = 0.028575;
        Ball balls[2] = { {{0,0}, 0, true}, {{0.5,0}, 5, true} };
        PathSegment segs[8]; int hitId = -1; Vec2 contact{0,0};
        // Straight shot at ball 5: ghost contact at t = 0.5 - 2r.
        int n = simulatePath({-0.5,0}, {1,0}, balls, 2, hx, hy, r, 3, 5.0, segs, 8, &hitId, &contact);
        check(n == 1, "path single segment");
        check(hitId == 5, "path hit ball id");
        check(near(contact.x, 0.5 - 2.0*r) && near(contact.y, 0.0), "path contact point");
        check(near(segs[0].from.x, -0.5) && near(segs[0].to.x, contact.x), "path segment ends");

        // Aim away from balls into the +X cushion at x = limX, then continue:
        balls[1] = {{-2.0, 0.5}, 5, true};   // off-axis, not in the rebound path
        hitId = -1;
        n = simulatePath({0,0}, {1,0}, balls, 2, hx, hy, r, 3, 3.0, segs, 8, &hitId, &contact);
        check(n == 2, "path with one cushion");
        check(hitId == -1, "no ball hit");
        check(segs[0].to.x > 1.2 && near(segs[1].from.x, segs[0].to.x), "cushion segment");
        check(segs[1].to.x < segs[1].from.x, "reflected direction reversed");
    }

    // --- worldToScreen ---
    {
        double v[16], p[16], vp[16];
        buildLookAtRH({0,0,-5}, {0,0,0}, {0,1,0}, v);
        buildPerspectiveRH(60.0 * M_PI / 180.0, 16.0/9.0, 0.1, 100.0, p);
        mat4Mul(p, v, vp);
        double sx, sy, sz;
        check(worldToScreen({0,0,0}, vp, 1600, 900, &sx, &sy, &sz), "w2s origin visible");
        check(near(sx, 800.0) && near(sy, 450.0), "w2s origin centered");
        check(worldToScreen({1,0,0}, vp, 1600, 900, &sx, &sy, &sz), "w2s side visible");
        // Camera at -Z faces +Z, so its screen-right is world -X: +X lands left of center.
        check(sx < 800.0 && near(sy, 450.0), "w2s side left of center");
        check(worldToScreen({-1,0,0}, vp, 1600, 900, &sx, &sy, &sz), "w2s other side visible");
        check(sx > 800.0 && near(sy, 450.0), "w2s other side right of center");
        check(!worldToScreen({0,0,-10}, vp, 1600, 900, &sx, &sy, &sz), "w2s behind camera rejected");
    }

    // --- smoothAngle ---
    {
        double s = smoothAngle(0.0, 1.0, 1.0/60.0, 0.15, 10.0);
        check(s > 0.0 && s < 1.0, "smoothing moves toward target");
        // Clamped: huge target delta, max turn 0.5 rad/s, dt 0.1 -> step <= 0.05.
        double s2 = smoothAngle(0.0, 100.0, 0.1, 0.05, 0.5);
        check(s2 <= 0.05 + 1e-12, "smoothing clamps turn rate");
        // No time passes -> no movement.
        check(near(smoothAngle(0.3, 2.0, 0.0, 0.15, 10.0), 0.3), "smoothing dt=0");
    }

    if (failures == 0) { std::printf("ALL CHECKS PASSED\n"); return 0; }
    std::printf("%d CHECK(S) FAILED\n", failures);
    return 1;
}
