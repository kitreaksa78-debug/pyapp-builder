#include "aim_math.h"
#include <jni.h>
#include <sstream>
#include <string>

extern "C" JNIEXPORT jstring JNICALL
Java_com_rebase_aimwebview_MainActivity_nativeSampleTrajectory(
    JNIEnv* env,
    jobject /* thiz */,
    jdouble cueX,
    jdouble cueY,
    jdouble dirX,
    jdouble dirY
) {
    aim::Ball sampleBalls[2] = {
        {{0.35, 0.05}, 1, true},
        {{-0.25, -0.20}, 8, true}
    };
    aim::PathSegment segs[6];
    int hitId = -1;
    aim::Vec2 contact{0.0, 0.0};

    int n = aim::simulatePath(
        aim::Vec2{cueX, cueY},
        aim::Vec2{dirX, dirY},
        sampleBalls,
        2,
        1.27,
        0.635,
        0.028575,
        2,
        3.5,
        segs,
        6,
        &hitId,
        &contact
    );

    std::ostringstream oss;
    oss << "{\"segments\":" << n
        << ",\"hitBallId\":" << hitId
        << ",\"contactX\":" << contact.x
        << ",\"contactY\":" << contact.y << "}";
    return env->NewStringUTF(oss.str().c_str());
}
