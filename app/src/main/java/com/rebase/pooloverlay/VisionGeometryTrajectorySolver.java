package com.rebase.pooloverlay;

import android.graphics.Bitmap;
import android.graphics.Color;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Real-time vision & geometry trajectory solver for 8 Ball Pool screen overlays (v55).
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

    private static final float EPSILON = 1e-4f;
    private static final int MAX_MISSED_AIM_FRAMES = 25;

    private volatile TableCalibration calibration;
    private volatile CalibrationUpdateListener calibrationListener;
    private volatile AimConfig aimConfig = new AimConfig();
    private volatile List<BallMarker> detectedMarkers = Collections.emptyList();
    private volatile WhiteLineContact lastWhiteLineContact = null;
    private volatile AutoTargetSolution lastAutoTarget = null;
    private volatile String lastScanSummary = "SCAN: READY";
    private volatile float lastScanConfidence = 0f;
    private volatile float[] lastScannedRay = null;

    private float smoothedDirX = Float.NaN;
    private float smoothedDirY = Float.NaN;
    private int missedAimFrames = 0;

    public VisionGeometryTrajectorySolver() {
        this.calibration = TableCalibration.fourCornerPreset();
    }

    public VisionGeometryTrajectorySolver(TableCalibration initialCalibration) {
        this.calibration = initialCalibration != null
                ? initialCalibration
                : TableCalibration.fourCornerPreset();
    }

    public TableCalibration getCalibration() {
        return calibration;
    }

    public void setCalibration(TableCalibration cal) {
        if (cal != null) {
            this.calibration = cal;
            CalibrationUpdateListener listener = this.calibrationListener;
            if (listener != null) {
                listener.onCalibrationRefined(cal);
            }
        }
    }

    public void setCalibrationUpdateListener(CalibrationUpdateListener listener) {
        this.calibrationListener = listener;
    }

    public void setAimConfig(AimConfig config) {
        if (config != null) {
            this.aimConfig = config;
        }
    }

    public void clearState() {
        smoothedDirX = Float.NaN;
        smoothedDirY = Float.NaN;
        missedAimFrames = 0;
        lastWhiteLineContact = null;
        lastAutoTarget = null;
        lastScannedRay = null;
        detectedMarkers = Collections.emptyList();
    }

    public void requestImmediateRefine() {
        missedAimFrames = 0;
    }

    public List<BallMarker> getDetectedMarkers() {
        return detectedMarkers;
    }

    public WhiteLineContact getLastWhiteLineContact() {
        return lastWhiteLineContact;
    }

    public AutoTargetSolution getLastAutoTarget() {
        return lastAutoTarget;
    }

    public String getLastScanSummary() {
        return lastScanSummary;
    }

    public float getLastScanConfidence() {
        return lastScanConfidence;
    }

    public float[] getLastScannedRay() {
        return lastScannedRay;
    }

    @Override
    public List<TrajectorySegment> solve(Bitmap frame, int overlayWidth, int overlayHeight) {
        if (frame == null || frame.isRecycled() || overlayWidth <= 0 || overlayHeight <= 0) {
            return Collections.emptyList();
        }

        int frameW = frame.getWidth();
        int frameH = frame.getHeight();
        if (frameW <= 0 || frameH <= 0) {
            return Collections.emptyList();
        }

        AimConfig cfg = this.aimConfig != null ? this.aimConfig : new AimConfig();
        TableCalibration baseCal = this.calibration != null
                ? this.calibration.fittedToScreen(frameW, frameH)
                : TableCalibration.fromScreenSize(frameW, frameH);

        float sx = frameW / Math.max(1f, baseCal.referenceWidth);
        float sy = frameH / Math.max(1f, baseCal.referenceHeight);
        float tableLeft = baseCal.minX(sx);
        float tableRight = baseCal.maxX(sx);
        float tableTop = baseCal.minY(sy);
        float tableBottom = baseCal.maxY(sy);
        float tableW = Math.max(1f, tableRight - tableLeft);
        float tableH = Math.max(1f, tableBottom - tableTop);
        float ballRadius = Math.max(6f, Math.min(tableW, tableH) * 0.023f);

        int[] fullPixels = new int[frameW * frameH];
        frame.getPixels(fullPixels, 0, frameW, 0, 0, frameW, frameH);

        int x0 = Math.max(0, Math.min(frameW - 1, Math.round(tableLeft)));
        int y0 = Math.max(0, Math.min(frameH - 1, Math.round(tableTop)));
        int x1 = Math.max(x0 + 1, Math.min(frameW, Math.round(tableRight)));
        int y1 = Math.max(y0 + 1, Math.min(frameH, Math.round(tableBottom)));
        int roiW = x1 - x0;
        int roiH = y1 - y0;
        int[] roiPixels = new int[roiW * roiH];
        for (int ry = 0; ry < roiH; ry++) {
            System.arraycopy(fullPixels, (y0 + ry) * frameW + x0, roiPixels, ry * roiW, roiW);
        }

        int[] feltRgb = sampleFeltColor(roiPixels, roiW, roiH);
        List<Ball> balls = detectBalls(roiPixels, roiW, roiH, x0, y0, feltRgb, ballRadius);

        Ball cueBall = null;
        for (Ball b : balls) {
            if (b.isCue) {
                cueBall = b;
                break;
            }
        }

        if (cueBall == null) {
            missedAimFrames++;
            if (missedAimFrames > MAX_MISSED_AIM_FRAMES || Float.isNaN(smoothedDirX) || Float.isNaN(smoothedDirY)) {
                detectedMarkers = Collections.emptyList();
                lastWhiteLineContact = null;
                lastAutoTarget = null;
                lastScanSummary = "SCAN: NO CUE BALL";
                return Collections.emptyList();
            }
            cueBall = new Ball(
                    (tableLeft + tableRight) * 0.35f,
                    (tableTop + tableBottom) * 0.5f,
                    ballRadius,
                    true,
                    Color.WHITE
            );
        }

        float viewScaleX = (float) overlayWidth / (float) frameW;
        float viewScaleY = (float) overlayHeight / (float) frameH;

        List<BallMarker> markers = new ArrayList<>();
        for (Ball b : balls) {
            if (b.isCue) continue;
            int num = identifyBallNumber(b.colorArgb, b.whiteRatio);
            boolean isStripe = num >= 9;
            markers.add(new BallMarker(
                    b.x * viewScaleX,
                    b.y * viewScaleY,
                    b.radius * Math.min(viewScaleX, viewScaleY),
                    num,
                    b.colorArgb,
                    isStripe
            ));
        }
        this.detectedMarkers = markers;

        float[] rawDir = detectAimDirection(
                fullPixels, frameW, frameH,
                roiPixels, roiW, roiH, x0, y0,
                cueBall, feltRgb, ballRadius, balls
        );

        if (rawDir != null) {
            missedAimFrames = 0;
            int modeCode = rawDir.length >= 3 ? Math.round(rawDir[2]) : 1;
            float conf = rawDir.length >= 4 ? rawDir[3] : 85f;
            lastScanConfidence = conf;
            String modeLabel = modeCode == 1 ? "WHITE-LINE LOCK" : "CUE-STICK SCAN";
            lastScanSummary = "SCAN OK • " + modeLabel + " (" + Math.round(conf) + "%)";

            if (Float.isNaN(smoothedDirX)) {
                smoothedDirX = rawDir[0];
                smoothedDirY = rawDir[1];
            } else {
                float dot = smoothedDirX * rawDir[0] + smoothedDirY * rawDir[1];
                float dirAlpha = dot < 0.99f ? 0.995f : 0.97f;
                float nx = smoothedDirX + dirAlpha * (rawDir[0] - smoothedDirX);
                float ny = smoothedDirY + dirAlpha * (rawDir[1] - smoothedDirY);
                float nLen = (float) Math.hypot(nx, ny);
                if (nLen > EPSILON) {
                    smoothedDirX = nx / nLen;
                    smoothedDirY = ny / nLen;
                }
            }

            float rayLen = Math.max(frameW, frameH) * 0.45f;
            lastScannedRay = new float[]{
                    cueBall.x * viewScaleX,
                    cueBall.y * viewScaleY,
                    (cueBall.x + smoothedDirX * rayLen) * viewScaleX,
                    (cueBall.y + smoothedDirY * rayLen) * viewScaleY
            };
        } else {
            missedAimFrames++;
            if (missedAimFrames > MAX_MISSED_AIM_FRAMES || Float.isNaN(smoothedDirX) || Float.isNaN(smoothedDirY)) {
                lastWhiteLineContact = null;
                lastScanSummary = "SCAN: WAITING FOR AIM LINE";
                return Collections.emptyList();
            }
        }

        int bounces = Math.max(1, Math.min(4, cfg.maxBounces > 0 ? cfg.maxBounces : baseCal.maxBounces));
        int chainDepth = Math.max(1, Math.min(6, cfg.maxChainDepth > 0 ? cfg.maxChainDepth : 1));
        List<TrajectorySegment> frameSegments = traceTrajectory(
                cueBall, smoothedDirX, smoothedDirY, balls,
                tableLeft, tableTop, tableRight, tableBottom,
                ballRadius, bounces, chainDepth, cfg.pocketPrediction
        );

        WhiteLineContact contact = findWhiteLineContact(
                cueBall.x, cueBall.y, smoothedDirX, smoothedDirY,
                balls, tableLeft, tableTop, tableRight, tableBottom, ballRadius
        );
        if (contact != null) {
            lastWhiteLineContact = new WhiteLineContact(
                    contact.startX * viewScaleX,
                    contact.startY * viewScaleY,
                    contact.contactX * viewScaleX,
                    contact.contactY * viewScaleY,
                    contact.dirX,
                    contact.dirY,
                    contact.hitObjectBall,
                    contact.targetBall,
                    contact.contactLabel
            );
            if (lastScanSummary != null && !lastScanSummary.contains("->")) {
                lastScanSummary = lastScanSummary + " -> " + contact.contactLabel;
            }
        } else {
            lastWhiteLineContact = null;
        }

        List<TrajectorySegment> scaled = new ArrayList<>(frameSegments.size());
        for (TrajectorySegment seg : frameSegments) {
            if (seg == null) continue;
            scaled.add(new TrajectorySegment(
                    seg.startX * viewScaleX,
                    seg.startY * viewScaleY,
                    seg.endX * viewScaleX,
                    seg.endY * viewScaleY,
                    seg.kind,
                    seg.colorArgb
            ));
        }
        return scaled;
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
                ballRadius, maxBounces, 1, true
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

        float tableW = Math.max(1f, right - left);
        float tableH = Math.max(1f, bottom - top);
        float midX = (left + right) * 0.5f;
        float[][] pockets = new float[][]{
                {left, top}, {midX, top}, {right, top},
                {left, bottom}, {midX, bottom}, {right, bottom}
        };
        float pocketCaptureR = Math.max(ballRadius * 1.95f, tableW * 0.025f);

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
                if (target == cueBall || target.isCue) continue;
                float ocX = curX - target.x;
                float ocY = curY - target.y;
                float bHalf = ocX * dx + ocY * dy;
                if (bHalf >= 0f) continue;
                float c = ocX * ocX + ocY * ocY - combinedRSq;
                float disc = bHalf * bHalf - c;
                if (disc < 0f) continue;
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

                int ballColor = hitBall.colorArgb != 0 ? hitBall.colorArgb : Color.argb(245, 255, 210, 40);
                segments.add(new TrajectorySegment(hitBall.x, hitBall.y, ghostX, ghostY, TrajectorySegment.Kind.TARGET_CONTACT, ballColor));

                float nx = hitBall.x - ghostX;
                float ny = hitBall.y - ghostY;
                float nLen = (float) Math.hypot(nx, ny);
                if (nLen > EPSILON) {
                    nx /= nLen;
                    ny /= nLen;
                    float objLen = Math.max(tableW, tableH) * 0.42f;
                    float objEndX = hitBall.x + nx * objLen;
                    float objEndY = hitBall.y + ny * objLen;

                    TrajectorySegment.Kind objKind = TrajectorySegment.Kind.OBJECT_BALL_PATH;
                    if (checkPockets) {
                        for (float[] p : pockets) {
                            float px = p[0] - hitBall.x;
                            float py = p[1] - hitBall.y;
                            float pDist = (float) Math.hypot(px, py);
                            if (pDist > EPSILON) {
                                float align = (nx * px + ny * py) / pDist;
                                if (align >= 0.965f) {
                                    objEndX = p[0];
                                    objEndY = p[1];
                                    objKind = TrajectorySegment.Kind.POCKET_GUIDE;
                                    break;
                                }
                            }
                        }
                    }
                    segments.add(new TrajectorySegment(hitBall.x, hitBall.y, objEndX, objEndY, objKind, ballColor));

                    float tx = -ny;
                    float ty = nx;
                    if (tx * dx + ty * dy < 0f) {
                        tx = -tx;
                        ty = -ty;
                    }
                    float deflX = dx * 0.45f + tx * 0.55f;
                    float deflY = dy * 0.45f + ty * 0.55f;
                    float dLen = (float) Math.hypot(deflX, deflY);
                    if (dLen > EPSILON) {
                        dx = deflX / dLen;
                        dy = deflY / dLen;
                        curX = ghostX;
                        curY = ghostY;
                        continue;
                    }
                }
                break;
            }

            if (Float.isFinite(tWall) && tWall > 0f) {
                float wallX = curX + dx * tWall;
                float wallY = curY + dy * tWall;
                segments.add(new TrajectorySegment(curX, curY, wallX, wallY, segKind, cueSegColor));

                boolean nearPocket = false;
                if (checkPockets) {
                    for (float[] p : pockets) {
                        if (Math.hypot(wallX - p[0], wallY - p[1]) <= pocketCaptureR) {
                            nearPocket = true;
                            break;
                        }
                    }
                }
                if (nearPocket) {
                    break;
                }

                float dot = dx * wallNx + dy * wallNy;
                dx = dx - 2f * dot * wallNx;
                dy = dy - 2f * dot * wallNy;
                float rLen = (float) Math.hypot(dx, dy);
                if (rLen <= EPSILON) break;
                dx /= rLen;
                dy /= rLen;
                curX = wallX;
                curY = wallY;
            } else {
                break;
            }
        }

        return segments;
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
            return new WhiteLineContact(startX, startY, cx, cy, dx, dy, true, hitBall, "CONTACT BALL #" + num);
        }

        if (Float.isFinite(tWall) && tWall > 0f) {
            float cx = startX + dx * tWall;
            float cy = startY + dy * tWall;
            return new WhiteLineContact(startX, startY, cx, cy, dx, dy, false, null, "CONTACT " + railName);
        }
        return null;
    }

    private static float[] detectAimDirection(
            int[] fullPixels,
            int fullW,
            int fullH,
            int[] roiPixels,
            int roiW,
            int roiH,
            int offsetX,
            int offsetY,
            Ball cueBall,
            int[] feltRgb,
            float ballRadius,
            List<Ball> balls) {
        float localCx = cueBall.x - offsetX;
        float localCy = cueBall.y - offsetY;
        int angleBins = 720;
        float maxDistance = (float) Math.hypot(roiW, roiH);
        float startDistance = Math.max(ballRadius * 1.20f, 4f);

        float bestGuideScore = 0f;
        double bestGuideAngle = Double.NaN;

        for (int i = 0; i < angleBins; i++) {
            double theta = (2.0 * Math.PI * i) / angleBins;
            float cos = (float) Math.cos(theta);
            float sin = (float) Math.sin(theta);
            float perpX = -sin;
            float perpY = cos;

            float score = 0f;
            int whiteHits = 0;
            int streak = 0;
            int bestStreak = 0;
            int gapTolerance = 0;
            int samples = 0;

            for (float distance = startDistance; distance <= maxDistance; distance += 2.0f) {
                float fx = localCx + cos * distance;
                float fy = localCy + sin * distance;
                int px = Math.round(fx);
                int py = Math.round(fy);
                if (px < 2 || px >= roiW - 2 || py < 2 || py >= roiH - 2) break;

                boolean insideBall = false;
                float absX = offsetX + fx;
                float absY = offsetY + fy;
                for (Ball ball : balls) {
                    if (ball.isCue) continue;
                    float bx = absX - ball.x;
                    float by = absY - ball.y;
                    if (bx * bx + by * by <= ball.radius * ball.radius * 0.80f) {
                        insideBall = true;
                        break;
                    }
                }
                if (insideBall) {
                    if (whiteHits >= 3) score += 6.5f;
                    break;
                }

                boolean centerWhite = isAimGuidePixel(roiPixels, roiW, roiH, px, py, feltRgb);
                boolean sideWhite = isAimGuidePixel(roiPixels, roiW, roiH, Math.round(fx + perpX), Math.round(fy + perpY), feltRgb)
                        || isAimGuidePixel(roiPixels, roiW, roiH, Math.round(fx - perpX), Math.round(fy - perpY), feltRgb);
                boolean tooWide = isAimGuidePixel(roiPixels, roiW, roiH, Math.round(fx + perpX * 2.8f), Math.round(fy + perpY * 2.8f), feltRgb)
                        && isAimGuidePixel(roiPixels, roiW, roiH, Math.round(fx - perpX * 2.8f), Math.round(fy - perpY * 2.8f), feltRgb);

                samples++;
                if ((centerWhite || sideWhite) && !tooWide) {
                    whiteHits++;
                    streak++;
                    gapTolerance = 2;
                    score += centerWhite ? 1.35f : 0.95f;
                    if (streak > bestStreak) bestStreak = streak;
                } else if (gapTolerance > 0) {
                    gapTolerance--;
                } else {
                    streak = 0;
                }
            }

            if (samples >= 5 && whiteHits >= 2) {
                score += bestStreak * 1.4f;
                if (score > bestGuideScore) {
                    bestGuideScore = score;
                    bestGuideAngle = theta;
                }
            }
        }

        float bestStickScore = 0f;
        double bestForwardFromStick = Double.NaN;
        float stickStart = Math.max(ballRadius * 1.45f, 5f);
        float stickEnd = Math.min(Math.max(fullW, fullH) * 0.45f, ballRadius * 20f);

        for (int i = 0; i < 360; i++) {
            double forwardTheta = (2.0 * Math.PI * i) / 360.0;
            float fCos = (float) Math.cos(forwardTheta);
            float fSin = (float) Math.sin(forwardTheta);
            float bCos = -fCos;
            float bSin = -fSin;

            float stickScore = 0f;
            int stickHits = 0;
            for (float d = stickStart; d <= stickEnd; d += 3.0f) {
                int sx = Math.round(cueBall.x + bCos * d);
                int sy = Math.round(cueBall.y + bSin * d);
                if (sx < 2 || sx >= fullW - 2 || sy < 2 || sy >= fullH - 2) break;

                int argb = fullPixels[sy * fullW + sx];
                int r = (argb >> 16) & 0xFF;
                int g = (argb >> 8) & 0xFF;
                int b = argb & 0xFF;
                int dr = r - feltRgb[0];
                int dg = g - feltRgb[1];
                int db = b - feltRgb[2];
                int feltDiff = dr * dr + dg * dg + db * db;

                if (feltDiff > 2800) {
                    stickHits++;
                    stickScore += 1.0f;
                } else if (stickHits > 4) {
                    break;
                }
            }
            if (stickHits >= 6 && stickScore > bestStickScore) {
                bestStickScore = stickScore;
                bestForwardFromStick = forwardTheta;
            }
        }

        if (!Double.isNaN(bestGuideAngle) && bestGuideScore >= 5.0f) {
            return new float[]{
                    (float) Math.cos(bestGuideAngle),
                    (float) Math.sin(bestGuideAngle),
                    1.0f,
                    Math.min(100f, bestGuideScore * 4.5f)
            };
        }
        if (!Double.isNaN(bestForwardFromStick) && bestStickScore >= 8f) {
            return new float[]{
                    (float) Math.cos(bestForwardFromStick),
                    (float) Math.sin(bestForwardFromStick),
                    2.0f,
                    Math.min(100f, bestStickScore * 5.0f)
            };
        }
        return null;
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

    private static int[] sampleFeltColor(int[] roiPixels, int roiW, int roiH) {
        long rSum = 0;
        long gSum = 0;
        long bSum = 0;
        long count = 0;
        int stepX = Math.max(1, roiW / 24);
        int stepY = Math.max(1, roiH / 24);
        for (int y = stepY; y < roiH - stepY; y += stepY) {
            for (int x = stepX; x < roiW - stepX; x += stepX) {
                int argb = roiPixels[y * roiW + x];
                rSum += (argb >> 16) & 0xFF;
                gSum += (argb >> 8) & 0xFF;
                bSum += argb & 0xFF;
                count++;
            }
        }
        if (count == 0) {
            return new int[]{24, 118, 168};
        }
        return new int[]{
                (int) (rSum / count),
                (int) (gSum / count),
                (int) (bSum / count)
        };
    }

    private static List<Ball> detectBalls(
            int[] roiPixels,
            int roiW,
            int roiH,
            int offsetX,
            int offsetY,
            int[] feltRgb,
            float ballRadius) {
        List<Ball> found = new ArrayList<>();
        int step = Math.max(3, Math.round(ballRadius * 0.45f));
        float minDistSq = (ballRadius * 1.45f) * (ballRadius * 1.45f);

        for (int y = step; y < roiH - step; y += step) {
            for (int x = step; x < roiW - step; x += step) {
                int argb = roiPixels[y * roiW + x];
                int r = (argb >> 16) & 0xFF;
                int g = (argb >> 8) & 0xFF;
                int b = argb & 0xFF;

                int dr = r - feltRgb[0];
                int dg = g - feltRgb[1];
                int db = b - feltRgb[2];
                int distSq = dr * dr + dg * dg + db * db;
                if (distSq < 3200) continue;

                float absX = offsetX + x;
                float absY = offsetY + y;

                boolean duplicate = false;
                for (Ball existing : found) {
                    float dx = existing.x - absX;
                    float dy = existing.y - absY;
                    if (dx * dx + dy * dy < minDistSq) {
                        duplicate = true;
                        break;
                    }
                }
                if (duplicate) continue;

                int maxC = Math.max(r, Math.max(g, b));
                int minC = Math.min(r, Math.min(g, b));
                boolean isCue = maxC >= 225 && (maxC - minC) <= 28;
                found.add(new Ball(absX, absY, ballRadius, isCue, argb, 0.10f));
            }
        }
        return found;
    }

    private static int identifyBallNumber(int colorArgb, float whiteRatio) {
        float[] hsv = new float[3];
        Color.colorToHSV(colorArgb, hsv);
        float hue = hsv[0];
        float saturation = hsv[1];
        float value = hsv[2];

        if (value < 0.25f || (value < 0.34f && saturation < 0.24f)) {
            return 8;
        }

        int baseNumber;
        if (hue < 14f || hue >= 342f) {
            baseNumber = value < 0.66f ? 7 : 3;
        } else if (hue < 38f) {
            baseNumber = 5;
        } else if (hue < 74f) {
            baseNumber = 1;
        } else if (hue < 172f) {
            baseNumber = 6;
        } else if (hue < 252f) {
            baseNumber = 2;
        } else {
            baseNumber = 4;
        }

        boolean stripe = whiteRatio >= 0.17f;
        return stripe ? baseNumber + 8 : baseNumber;
    }
}
