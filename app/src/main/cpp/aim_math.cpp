// aim_math.cpp
#include "aim_math.h"

namespace aim {

Vec2  vadd(Vec2 a, Vec2 b) { return {a.x + b.x, a.y + b.y}; }
Vec2  vsub(Vec2 a, Vec2 b) { return {a.x - b.x, a.y - b.y}; }
Vec2  vscale(Vec2 a, double s) { return {a.x * s, a.y * s}; }
double vlen(Vec2 a) { return std::sqrt(vlen2(a)); }
double vlen2(Vec2 a) { return a.x * a.x + a.y * a.y; }
Vec2  vnorm(Vec2 a) { double l = vlen(a); return l > 0.0 ? vscale(a, 1.0 / l) : Vec2{0.0, 0.0}; }
double vdot(Vec2 a, Vec2 b) { return a.x * b.x + a.y * b.y; }

double angleDelta(double from, double to) {
    double d = std::fmod(to - from + M_PI, 2.0 * M_PI);
    if (d < 0.0) d += 2.0 * M_PI;
    return d - M_PI;
}

double rayCircleT(Vec2 o, Vec2 d, Vec2 c, double r) {
    Vec2 oc = vsub(o, c);
    double b = vdot(d, oc);            // d is unit length
    double cc = vlen2(oc) - r * r;
    if (cc < 0.0) return -1.0;         // origin inside the circle: not a valid contact
    double disc = b * b - cc;
    if (disc < 0.0) return -1.0;
    double sq = std::sqrt(disc);
    double t1 = -b - sq, t2 = -b + sq;
    if (t1 > 1e-9) return t1;
    if (t2 > 1e-9) return t2;
    return -1.0;
}

CushionHit bounceInPlayfield(Vec2 o, Vec2 d, double maxDist,
                             double hx, double hy, double ballRadius) {
    double limX = hx - ballRadius, limY = hy - ballRadius;
    double tX = -1.0, tY = -1.0;
    if (d.x > 1e-12)      tX = ( limX - o.x) / d.x;
    else if (d.x < -1e-12) tX = (-limX - o.x) / d.x;
    if (d.y > 1e-12)      tY = ( limY - o.y) / d.y;
    else if (d.y < -1e-12) tY = (-limY - o.y) / d.y;

    double tWall = -1.0; int axis = -1;
    if (tX >= 0.0 && tX <= maxDist && (tWall < 0.0 || tX < tWall)) { tWall = tX; axis = 0; }
    if (tY >= 0.0 && tY <= maxDist && (tWall < 0.0 || tY < tWall)) { tWall = tY; axis = 1; }

    CushionHit r{};
    if (tWall < 0.0) {
        r.t = maxDist; r.point = vadd(o, vscale(d, maxDist));
        r.reflected = d; r.hit = false;
        return r;
    }
    r.t = tWall; r.point = vadd(o, vscale(d, tWall));
    r.reflected = d; r.hit = true;
    if (axis == 0) r.reflected.x = -d.x; else r.reflected.y = -d.y;
    return r;
}

int simulatePath(Vec2 cuePos, Vec2 aimDir,
                 const Ball* balls, std::size_t ballCount,
                 double hx, double hy, double ballRadius,
                 int maxBounces, double maxDist,
                 PathSegment* segments, int maxSegments,
                 int* hitBallId, Vec2* contactPoint) {
    Vec2 p = cuePos, d = vnorm(aimDir);
    double remaining = maxDist;
    int n = 0, bounces = 0;
    if (hitBallId) *hitBallId = -1;

    while (remaining > 1e-9 && (bounces <= maxBounces)) {
        double tBall = -1.0; int hitId = -1;
        for (std::size_t i = 0; i < ballCount; ++i) {
            if (!balls[i].present || balls[i].id == 0) continue;
            double t = rayCircleT(p, d, balls[i].pos, 2.0 * ballRadius);
            if (t >= 0.0 && (tBall < 0.0 || t < tBall)) { tBall = t; hitId = balls[i].id; }
        }
        double travel = (tBall >= 0.0 && tBall < remaining) ? tBall : remaining;
        CushionHit ch = bounceInPlayfield(p, d, travel, hx, hy, ballRadius);
        if (n < maxSegments) { segments[n].from = p; segments[n].to = ch.point; ++n; }
        remaining -= ch.t;
        if (ch.hit) {
            p = ch.point; d = ch.reflected; ++bounces;
        } else {
            if (hitId >= 0 && hitBallId) { *hitBallId = hitId; if (contactPoint) *contactPoint = ch.point; }
            break;
        }
    }
    return n;
}

void mat4Identity(double m[16]) {
    for (int i = 0; i < 16; ++i) m[i] = 0.0;
    m[0] = m[5] = m[10] = m[15] = 1.0;
}

static Vec3 vsub3(Vec3 a, Vec3 b) { return {a.x-b.x, a.y-b.y, a.z-b.z}; }
static double dot3(Vec3 a, Vec3 b) { return a.x*b.x + a.y*b.y + a.z*b.z; }
static Vec3 cross3(Vec3 a, Vec3 b) { return {a.y*b.z-a.z*b.y, a.z*b.x-a.x*b.z, a.x*b.y-a.y*b.x}; }
static Vec3 norm3(Vec3 a) { double l = std::sqrt(dot3(a,a)); return l>0 ? Vec3{a.x/l,a.y/l,a.z/l} : Vec3{0,0,0}; }

void buildLookAtRH(Vec3 eye, Vec3 at, Vec3 up, double m[16]) {
    Vec3 z = norm3(vsub3(eye, at));
    Vec3 x = norm3(cross3(up, z));
    Vec3 y = cross3(z, x);
    m[0]=x.x; m[1]=x.y; m[2]=x.z;  m[3]=-dot3(x, eye);
    m[4]=y.x; m[5]=y.y; m[6]=y.z;  m[7]=-dot3(y, eye);
    m[8]=z.x; m[9]=z.y; m[10]=z.z; m[11]=-dot3(z, eye);
    m[12]=0;  m[13]=0;  m[14]=0;   m[15]=1;
}

void buildPerspectiveRH(double fovYRad, double aspect, double zNear, double zFar, double m[16]) {
    double f = 1.0 / std::tan(fovYRad / 2.0);
    for (int i = 0; i < 16; ++i) m[i] = 0.0;
    m[0] = f / aspect;
    m[5] = f;
    m[10] = (zFar + zNear) / (zNear - zFar);
    m[11] = 2.0 * zFar * zNear / (zNear - zFar);
    m[14] = -1.0;
}

void mat4Mul(const double a[16], const double b[16], double out[16]) {
    double r[16];
    for (int i = 0; i < 4; ++i)
        for (int j = 0; j < 4; ++j)
            r[i*4+j] = a[i*4+0]*b[0*4+j] + a[i*4+1]*b[1*4+j] +
                       a[i*4+2]*b[2*4+j] + a[i*4+3]*b[3*4+j];
    for (int i = 0; i < 16; ++i) out[i] = r[i];
}

bool worldToScreen(Vec3 v, const double vp[16], double w, double h,
                   double* outX, double* outY, double* outDepth) {
    double cx = vp[0]*v.x + vp[1]*v.y + vp[2]*v.z  + vp[3];
    double cy = vp[4]*v.x + vp[5]*v.y + vp[6]*v.z  + vp[7];
    double cz = vp[8]*v.x + vp[9]*v.y + vp[10]*v.z + vp[11];
    double cw = vp[12]*v.x + vp[13]*v.y + vp[14]*v.z + vp[15];
    if (!(cw > 1e-6)) return false;              // behind camera or on the plane
    double nx = cx / cw, ny = cy / cw, nz = cz / cw;
    if (!std::isfinite(nx) || !std::isfinite(ny) || !std::isfinite(nz)) return false;
    if (outX) *outX = (nx * 0.5 + 0.5) * w;
    if (outY) *outY = (1.0 - (ny * 0.5 + 0.5)) * h;   // pixel row, top-left origin
    if (outDepth) *outDepth = nz;
    return true;
}

double smoothAngle(double current, double target, double dtSec,
                   double tauSec, double maxTurnRadPerSec) {
    if (dtSec <= 0.0 || tauSec <= 0.0) return current;
    double delta = angleDelta(current, target);
    double maxStep = maxTurnRadPerSec * dtSec;
    if (delta >  maxStep) delta =  maxStep;
    if (delta < -maxStep) delta = -maxStep;
    double k = 1.0 - std::exp(-dtSec / tauSec);
    return current + delta * k;
}

} // namespace aim
