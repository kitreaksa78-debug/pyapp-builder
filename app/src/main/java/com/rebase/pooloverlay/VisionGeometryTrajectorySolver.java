package com.rebase.pooloverlay;

import android.graphics.Bitmap;
import android.graphics.Color;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Enhanced 8 Ball Pool solver (v40):
 * - Synchronized with AimConfig toggles (Auto Aim, First Contact, Next Ball Path, Cushion, Pocket Guide).
 * - Multi-band white aim guide + cue-stick axis fallback with frame hold-over so aim stays locked smoothly.
 * - Computes Ghost Ball impact point, First Contact ball, multi-ball Next-Ball chain, and 6-Pocket alignment.
 */
public final class VisionGeometryTrajectorySolver implements TrajectorySolver {
    public interface CalibrationUpdateListener {
        void onCalibrationRefined(TableCalibration updatedCalibration);
    }

    public static final class Ball {
        public final float x;
        public final float y;
        public final float radius;
        public final boolean isCue;
        public final int colorArgb;
        public final float whiteRatio;

        public Ball(float x, float y, float radius, boolean isCue, int colorArgb) {
            this(x, y, radius, isCue, colorArgb, 0f);
        }

        public Ball(float x, float y, float radius, boolean isCue, int colorArgb, float whiteRatio) {
            this.x = x;
            this.y = y;
            this.radius = radius;
            this.isCue = isCue;
            this.colorArgb = colorArgb;
            this.whiteRatio = whiteRatio;
        }
    }

    private static final float EPSILON = 1e-4f;
    private static final int MAX_MISSED_AIM_FRAMES = 25;
    private volatile TableCalibration calibration;
    private volatile CalibrationUpdateListener calibrationListener;
    private volatile AimConfig aimConfig = new AimConfig();

    public VisionGeometryTrajectorySolver() {
        this.calibration = TableCalibration.defaultCalibration();
    }

    public VisionGeometryTrajectorySolver(TableCalibration initialCalibration) {
        this.calibration = initialCalibration != null
                ? initialCalibration
                : TableCalibration.defaultCalibration();
    }

    public TableCalibration getCalibration() {
        return calibration;
    }

    public static final class WhiteLineContact {
        public final float startX;
        public final float startY;
        public final float contactX;
        public final float contactY;
        public final float dirX;
        public final float dirY;
        public final boolean hitObjectBall;
        public final Ball targetBall;
        public final String contactLabel;

        public WhiteLineContact(
                float startX, float startY,
                float contactX, float contactY,
                float dirX, float dirY,
                boolean hitObjectBall,
                Ball targetBall,
                String contactLabel) {
            this.startX = startX;
            this.startY = startY;
            this.contactX = contactX;
            this.contactY = contactY;
            this.dirX = dirX;
            this.dirY = dirY;
            this.hitObjectBall = hitObjectBall;
            this.targetBall = targetBall;
            this.contactLabel = contactLabel;
        }
    }

    private volatile WhiteLineContact lastWhiteLineContact = null;

    public WhiteLineContact getLastWhiteLineContact() {
        return lastWhiteLineContact;
    }

    private static WhiteLineContact findWhiteLineContact(
            float startX, float startY,
            float dirX, float dirY,
            List<Ball> balls,
            float left, float top, float right, float bottom,
            float ballRadius) {
        float len = (float) Math.hypot(dirX, dirY);
        if (len < EPSILON) return null;
        float dx = dirX / len;
        float dy = dirY / len;

        float minX = left + ballRadius;
        float maxX = right - ballRadius;
        float minY = top + ballRadius;
        float maxY = bottom - ballRadius;

        float tWall = Float.POSITIVE_INFINITY;
        String railName = "RAIL";
        if (dx > EPSILON) {
            float t = (maxX - startX) / dx;
            if (t >= 0f && t < tWall) { tWall = t; railName = "RIGHT RAIL"; }
        } else if (dx < -EPSILON) {
            float t = (minX - startX) / dx;
            if (t >= 0f && t < tWall) { tWall = t; railName = "LEFT RAIL"; }
        }
        if (dy > EPSILON) {
            float t = (maxY - startY) / dy;
            if (t >= 0f && t < tWall) { tWall = t; railName = "BOTTOM RAIL"; }
        } else if (dy < -EPSILON) {
            float t = (minY - startY) / dy;
            if (t >= 0f && t < tWall) { tWall = t; railName = "TOP RAIL"; }
        }

        float tBall = Float.POSITIVE_INFINITY;
        Ball hitBall = null;
        float combinedR = ballRadius * 2.00f;
        float combinedRSq = combinedR * combinedR;

        for (Ball b : balls) {
            if (b == null || b.isCue) continue;
            float ocX = startX - b.x;
            float ocY = startY - b.y;
            float halfB = ocX * dx + ocY * dy;
            if (halfB >= 0f) continue;
            float c = ocX * ocX + ocY * ocY - combinedRSq;
            float disc = halfB * halfB - c;
            if (disc < 0f) continue;
            float t = -halfB - (float) Math.sqrt(disc);
            if (t >= 0f && t < tBall) {
                tBall = t;
                hitBall = b;
            }
        }

        if (hitBall != null && tBall <= tWall) {
            float cx = startX + dx * tBall;
            float cy = startY + dy * tBall;
            int num = identifyBallNumber(hitBall.colorArgb, hitBall.whiteRatio);
            String label = "CONTACT BALL #" + num;
            return new WhiteLineContact(startX, startY, cx, cy, dx, dy, true, hitBall, label);
        }

        if (Float.isFinite(tWall) && tWall > 0f) {
            float cx = startX + dx * tWall;
            float cy = startY + dy * tWall;
            return new WhiteLineContact(startX, startY, cx, cy, dx, dy, false, null, "CONTACT " + railName);
        }
        return null;
    }

    public static final class AutoTargetSolution {
        public final float cueX;
        public final float cueY;
        public final float ghostX;
        public final float ghostY;
        public final float targetX;
        public final float targetY;
        public final float pocketX;
        public final float pocketY;
        public final int ballNumber;
        public final int pocketIndex;
        public final float score;
        public final List<float[]> screenLines;

        public AutoTargetSolution(
                float cueX, float cueY,
                float ghostX, float ghostY,
                float targetX, float targetY,
                float pocketX, float pocketY,
                int ballNumber, int pocketIndex, float score,
                List<float[]> screenLines) {
            this.cueX = cueX;
            this.cueY = cueY;
            this.ghostX = ghostX;
            this.ghostY = ghostY;
            this.targetX = targetX;
            this.targetY = targetY;
            this.pocketX = pocketX;
            this.pocketY = pocketY;
            this.ballNumber = ballNumber;
            this.pocketIndex = pocketIndex;
            this.score = score;
            this.screenLines = screenLines;
        }
    }

    private volatile AutoTargetSolution lastAutoTarget = null;

    public AutoTargetSolution getLastAutoTarget() {
        return lastAutoTarget;
    }

    private AutoTargetSolution computeAutoTargetSolution(
            Ball cueBall,
            List<Ball> balls,
            float left, float top, float right, float bottom,
            float ballRadius,
            float viewScaleX, float viewScaleY) {
        // Auto-target guessing disabled: strictly follow the real white aim line & actual hits.
        return null;
    }

    private static boolean segmentNearBall(
            float x1, float y1, float x2, float y2, float bx, float by, float minDist) {
        float vx = x2 - x1;
        float vy = y2 - y1;
        float lenSq = vx * vx + vy * vy;
        if (lenSq < 1e-5f) {
            return Math.hypot(bx - x1, by - y1) < minDist;
        }
        float t = ((bx - x1) * vx + (by - y1) * vy) / lenSq;
        t = Math.max(0f, Math.min(1f, t));
        float projX = x1 + t * vx;
        float projY = y1 + t * vy;
        return Math.hypot(bx - projX, by - projY) < minDist;
    }

    private static boolean isAimGuidePixel(int[] pixels, int w, int h, int px, int py, int[] feltRgb) {
        if (px < 0 || px >= w || py < 0 || py >= h) return false;
        int argb = pixels[py * w + px];
        int red = (argb >> 16) & 0xFF;
        int green = (argb >> 8) & 0xFF;
        int blue = argb & 0xFF;
        int maxC = Math.max(red, Math.max(green, blue));
        int minC = Math.min(red, Math.min(green, blue));
        int dr = red - feltRgb[0];
        int dg = green - feltRgb[1];
        int db = blue - feltRgb[2];
        int contrastSq = dr * dr + dg * dg + db * db;
        return maxC >= 195 && (maxC - minC) <= 52 && contrastSq >= 2500;
    }

    public static List<TrajectorySegment> traceTrajectory(
            Ball cueBall,
            float dirX,
            float dirY,
            List<Ball> allBalls,
            float left,
            float top,
            float right,
            float bottom,
            float ballRadius,
            int maxBounces) {
        return traceTrajectory(
                cueBall, dirX, dirY, allBalls,
                left, top, right, bottom,
                ballRadius, maxBounces, 4, true
        );
    }

    public static List<TrajectorySegment> traceTrajectory(
            Ball cueBall,
            float dirX,
            float dirY,
            List<Ball> allBalls,
            float left,
            float top,
            float right,
            float bottom,
            float ballRadius,
            int maxBounces,
            int maxChainDepth,
            boolean checkPockets) {
        float len = (float) Math.hypot(dirX, dirY);
        if (!Float.isFinite(len) || len < EPSILON) {
            return Collections.emptyList();
        }

        float dx = dirX / len;
        float dy = dirY / len;
        float curX = cueBall.x;
        float curY = cueBall.y;

        float minX = left + ballRadius;
        float maxX = right - ballRadius;
        float minY = top + ballRadius;
        float maxY = bottom - ballRadius;
        if (maxX <= minX || maxY <= minY) {
            return Collections.emptyList();
        }

        float midX = (left + right) * 0.5f;
        float[][] pockets = new float[][]{
                {left, top}, {midX, top}, {right, top},
                {left, bottom}, {midX, bottom}, {right, bottom}
        };
        float pocketCaptureR = Math.max(ballRadius * 1.95f, (right - left) * 0.025f);

        List<TrajectorySegment> segments = new ArrayList<>();
        int cueColor = cueBall.colorArgb != 0 ? cueBall.colorArgb : Color.argb(245, 250, 252, 255);

        for (int bounce = 0; bounce <= maxBounces; bounce++) {
            float tWall = Float.POSITIVE_INFINITY;
            float wallNx = 0f;
            float wallNy = 0f;

            if (dx > EPSILON) {
                float tx = (maxX - curX) / dx;
                if (tx >= 0f && tx < tWall) {
                    tWall = tx;
                    wallNx = -1f;
                    wallNy = 0f;
                }
            } else if (dx < -EPSILON) {
                float tx = (minX - curX) / dx;
                if (tx >= 0f && tx < tWall) {
                    tWall = tx;
                    wallNx = 1f;
                    wallNy = 0f;
                }
            }

            if (dy > EPSILON) {
                float ty = (maxY - curY) / dy;
                if (ty >= 0f && ty < tWall) {
                    tWall = ty;
                    wallNx = 0f;
                    wallNy = -1f;
                }
            } else if (dy < -EPSILON) {
                float ty = (minY - curY) / dy;
                if (ty >= 0f && ty < tWall) {
                    tWall = ty;
                    wallNx = 0f;
                    wallNy = 1f;
                }
            }

            float tBall = Float.POSITIVE_INFINITY;
            Ball hitBall = null;
            float combinedR = ballRadius * 2.02f;
            float combinedRSq = combinedR * combinedR;

            for (Ball target : allBalls) {
                if (target == cueBall || target.isCue) {
                    continue;
                }
                float ocX = curX - target.x;
                float ocY = curY - target.y;
                float bHalf = ocX * dx + ocY * dy;
                if (bHalf >= 0f) {
                    continue;
                }
                float c = ocX * ocX + ocY * ocY - combinedRSq;
                float disc = bHalf * bHalf - c;
                if (disc < 0f) {
                    continue;
                }
                float tHit = -bHalf - (float) Math.sqrt(disc);
                if (tHit >= 0f && tHit < tBall) {
                    tBall = tHit;
                    hitBall = target;
                }
            }

            TrajectorySegment.Kind segKind = bounce == 0
                    ? TrajectorySegment.Kind.PRIMARY_AIM
                    : TrajectorySegment.Kind.CUSHION_REFLECTION;
            int cueSegColor = bounce == 0 ? cueColor : Color.argb(240, 0, 210, 255);

            if (hitBall != null && tBall <= tWall) {
                float ghostX = curX + dx * tBall;
                float ghostY = curY + dy * tBall;
                segments.add(new TrajectorySegment(curX, curY, ghostX, ghostY, segKind, cueSegColor));

                int contactedBallColor = hitBall.colorArgb != 0
                        ? hitBall.colorArgb
                        : Color.argb(250, 255, 215, 25);

                float impX = hitBall.x - ghostX;
                float impY = hitBall.y - ghostY;
                float impLen = (float) Math.hypot(impX, impY);
                if (impLen > EPSILON) {
                    float nx = impX / impLen;
                    float ny = impY / impLen;

                    // Target ball ring + ghost cue ball contact position.
                    segments.add(new TrajectorySegment(
                            hitBall.x, hitBall.y, ghostX, ghostY,
                            TrajectorySegment.Kind.TARGET_CONTACT, contactedBallColor
                    ));

                    // Trace first object ball and subsequent next-ball chain up to maxChainDepth.
                    if (maxChainDepth > 0) {
                        List<Ball> chainVisited = new ArrayList<>();
                        chainVisited.add(hitBall);
                        float objectStartX = hitBall.x + nx * (ballRadius * 1.02f);
                        float objectStartY = hitBall.y + ny * (ballRadius * 1.02f);
                        traceObjectBallChain(
                                hitBall, objectStartX, objectStartY, nx, ny,
                                allBalls, minX, minY, maxX, maxY, ballRadius,
                                maxBounces, maxChainDepth, 1,
                                pockets, pocketCaptureR, checkPockets,
                                chainVisited, segments
                        );
                    }

                    // Cue ball tangent deflection path after impact.
                    float dot = dx * nx + dy * ny;
                    float tangX = dx - dot * nx;
                    float tangY = dy - dot * ny;
                    float tangLen = (float) Math.hypot(tangX, tangY);
                    if (tangLen > EPSILON) {
                        tangX /= tangLen;
                        tangY /= tangLen;
                        float cuePostT = Float.POSITIVE_INFINITY;
                        if (tangX > EPSILON) cuePostT = Math.min(cuePostT, (maxX - ghostX) / tangX);
                        else if (tangX < -EPSILON) cuePostT = Math.min(cuePostT, (minX - ghostX) / tangX);
                        if (tangY > EPSILON) cuePostT = Math.min(cuePostT, (maxY - ghostY) / tangY);
                        else if (tangY < -EPSILON) cuePostT = Math.min(cuePostT, (minY - ghostY) / tangY);
                        if (Float.isFinite(cuePostT) && cuePostT > EPSILON) {
                            segments.add(new TrajectorySegment(
                                    ghostX, ghostY,
                                    ghostX + tangX * cuePostT, ghostY + tangY * cuePostT,
                                    TrajectorySegment.Kind.CUSHION_REFLECTION,
                                    Color.argb(235, 0, 220, 255)
                            ));
                        }
                    }
                }
                break;
            }

            if (!Float.isFinite(tWall) || tWall <= EPSILON) {
                break;
            }

            float hitX = curX + dx * tWall;
            float hitY = curY + dy * tWall;
            segments.add(new TrajectorySegment(curX, curY, hitX, hitY, segKind, cueSegColor));

            // Stop cue reflection if it drops directly into a pocket.
            if (checkPockets && isNearAnyPocket(hitX, hitY, pockets, pocketCaptureR)) {
                break;
            }

            float dot = dx * wallNx + dy * wallNy;
            dx = dx - 2f * dot * wallNx;
            dy = dy - 2f * dot * wallNy;
            float refLen = (float) Math.hypot(dx, dy);
            if (refLen < EPSILON) {
                break;
            }
            dx /= refLen;
            dy /= refLen;

            curX = hitX + dx * 0.5f;
            curY = hitY + dy * 0.5f;
        }

        return segments;
    }

    private static boolean isNearAnyPocket(float x, float y, float[][] pockets, float pocketR) {
        if (pockets == null) return false;
        float rSq = pocketR * pocketR;
        for (float[] p : pockets) {
            float dx = x - p[0];
            float dy = y - p[1];
            if (dx * dx + dy * dy <= rSq) {
                return true;
            }
        }
        return false;
    }

    private static void traceObjectBallChain(
            Ball movingBall,
            float startX,
            float startY,
            float dirX,
            float dirY,
            List<Ball> allBalls,
            float minX,
            float minY,
            float maxX,
            float maxY,
            float ballRadius,
            int maxBounces,
            int maxChainDepth,
            int depth,
            float[][] pockets,
            float pocketCaptureR,
            boolean checkPockets,
            List<Ball> visited,
            List<TrajectorySegment> out) {
        if (depth > maxChainDepth) return;
        float len = (float) Math.hypot(dirX, dirY);
        if (!Float.isFinite(len) || len < EPSILON) return;
        float dx = dirX / len;
        float dy = dirY / len;
        float curX = startX;
        float curY = startY;
        int movingColor = movingBall != null && movingBall.colorArgb != 0
                ? movingBall.colorArgb
                : Color.argb(245, 255, 195, 0);

        int bounceCount = 0;
        while (bounceCount <= Math.max(0, maxBounces)) {
            float tWall = Float.POSITIVE_INFINITY;
            boolean hitVerticalWall = false;
            if (dx > EPSILON) {
                float t = (maxX - curX) / dx;
                if (t >= 0f && t < tWall) { tWall = t; hitVerticalWall = true; }
            } else if (dx < -EPSILON) {
                float t = (minX - curX) / dx;
                if (t >= 0f && t < tWall) { tWall = t; hitVerticalWall = true; }
            }
            if (dy > EPSILON) {
                float t = (maxY - curY) / dy;
                if (t >= 0f && t < tWall) { tWall = t; hitVerticalWall = false; }
            } else if (dy < -EPSILON) {
                float t = (minY - curY) / dy;
                if (t >= 0f && t < tWall) { tWall = t; hitVerticalWall = false; }
            }

            float tBall = Float.POSITIVE_INFINITY;
            Ball nextBall = null;
            float combinedR = ballRadius * 2.02f;
            float combinedRSq = combinedR * combinedR;
            for (Ball candidate : allBalls) {
                if (candidate == null || candidate.isCue || candidate == movingBall
                        || visited.contains(candidate)) continue;
                float ox = curX - candidate.x;
                float oy = curY - candidate.y;
                float halfB = ox * dx + oy * dy;
                if (halfB >= 0f) continue;
                float c = ox * ox + oy * oy - combinedRSq;
                float disc = halfB * halfB - c;
                if (disc < 0f) continue;
                float t = -halfB - (float) Math.sqrt(disc);
                if (t >= 0f && t < tBall) { tBall = t; nextBall = candidate; }
            }

            if (nextBall != null && tBall <= tWall) {
                float contactX = curX + dx * tBall;
                float contactY = curY + dy * tBall;
                if (tBall > EPSILON) {
                    out.add(new TrajectorySegment(
                            curX, curY, contactX, contactY,
                            TrajectorySegment.Kind.OBJECT_BALL_PATH, movingColor
                    ));
                }
                int nextColor = nextBall.colorArgb != 0 ? nextBall.colorArgb : Color.YELLOW;
                out.add(new TrajectorySegment(
                        nextBall.x, nextBall.y, contactX, contactY,
                        TrajectorySegment.Kind.TARGET_CONTACT, nextColor
                ));

                float nx = nextBall.x - contactX;
                float ny = nextBall.y - contactY;
                float nLen = (float) Math.hypot(nx, ny);
                if (nLen < EPSILON) return;
                nx /= nLen;
                ny /= nLen;
                visited.add(nextBall);
                float nextStartX = nextBall.x + nx * (ballRadius * 1.02f);
                float nextStartY = nextBall.y + ny * (ballRadius * 1.02f);
                traceObjectBallChain(
                        nextBall, nextStartX, nextStartY, nx, ny,
                        allBalls, minX, minY, maxX, maxY, ballRadius,
                        maxBounces, maxChainDepth, depth + 1,
                        pockets, pocketCaptureR, checkPockets,
                        visited, out
                );
                return;
            }

            if (!Float.isFinite(tWall) || tWall <= EPSILON) return;
            float wallX = curX + dx * tWall;
            float wallY = curY + dy * tWall;

            if (checkPockets && isNearAnyPocket(wallX, wallY, pockets, pocketCaptureR)) {
                out.add(new TrajectorySegment(
                        curX, curY, wallX, wallY,
                        TrajectorySegment.Kind.POCKET_GUIDE,
                        Color.argb(250, 0, 255, 145)
                ));
                return;
            }

            TrajectorySegment.Kind pathKind = bounceCount == 0
                    ? TrajectorySegment.Kind.OBJECT_BALL_PATH
                    : TrajectorySegment.Kind.CUSHION_REFLECTION;
            int segCol = bounceCount == 0 ? movingColor : Color.argb(235, 40, 190, 255);
            out.add(new TrajectorySegment(curX, curY, wallX, wallY, pathKind, segCol));

            if (bounceCount >= Math.max(0, maxBounces)) return;
            if (hitVerticalWall) dx = -dx; else dy = -dy;
            curX = wallX + dx * 1.5f;
            curY = wallY + dy * 1.5f;
            bounceCount++;
        }
    }
}
