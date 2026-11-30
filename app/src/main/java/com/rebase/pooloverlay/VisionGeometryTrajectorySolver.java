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
    private static final int MAX_MISSED_AIM_FRAMES = 5;
    private volatile TableCalibration calibration;
    private volatile CalibrationUpdateListener calibrationListener;
    private volatile AimConfig aimConfig = new AimConfig();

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
        if (cueBall == null || balls == null || balls.isEmpty()) {
            return null;
        }
        float midX = (left + right) * 0.5f;
        float[][] pockets = new float[][]{
                {left, top}, {midX, top}, {right, top},
                {left, bottom}, {midX, bottom}, {right, bottom}
        };

        float contactDist = ballRadius * 2.00f;
        float bestScore = Float.NEGATIVE_INFINITY;
        AutoTargetSolution best = null;

        for (Ball obj : balls) {
            if (obj == null || obj.isCue) continue;
            int bNum = identifyBallNumber(obj.colorArgb, obj.whiteRatio);
            for (int pIdx = 0; pIdx < pockets.length; pIdx++) {
                float[] p = pockets[pIdx];
                float dxTP = p[0] - obj.x;
                float dyTP = p[1] - obj.y;
                float distTP = (float) Math.hypot(dxTP, dyTP);
                if (distTP < ballRadius * 1.3f) continue;

                float dirTPx = dxTP / distTP;
                float dirTPy = dyTP / distTP;
                float ghostX = obj.x - dirTPx * contactDist;
                float ghostY = obj.y - dirTPy * contactDist;

                float dxCG = ghostX - cueBall.x;
                float dyCG = ghostY - cueBall.y;
                float distCG = (float) Math.hypot(dxCG, dyCG);
                if (distCG < ballRadius * 0.9f) continue;

                float dirCGx = dxCG / distCG;
                float dirCGy = dyCG / distCG;

                // Cut angle alignment: cue ball must hit from behind ghost ball toward pocket
                float cutDot = dirCGx * dirTPx + dirCGy * dirTPy;
                if (cutDot <= 0.05f) continue;

                boolean blocked = false;
                for (Ball other : balls) {
                    if (other == null || other.isCue || other == obj) continue;
                    if (segmentNearBall(cueBall.x, cueBall.y, ghostX, ghostY,
                            other.x, other.y, ballRadius * 1.82f)
                            || segmentNearBall(obj.x, obj.y, p[0], p[1],
                            other.x, other.y, ballRadius * 1.82f)) {
                        blocked = true;
                        break;
                    }
                }
                if (blocked) continue;

                // Prefer straighter cuts, shorter distances, and corner/side pocket angles
                float score = cutDot * 120f - (distCG + distTP) * 0.06f;
                if (score > bestScore) {
                    bestScore = score;
                    List<float[]> lines = new ArrayList<>();
                    // Line 1: Cue ball -> Ghost contact point
                    lines.add(new float[]{
                            cueBall.x * viewScaleX, cueBall.y * viewScaleY,
                            ghostX * viewScaleX, ghostY * viewScaleY,
                            Color.rgb(255, 255, 255), 4.5f
                    });
                    // Line 2: Object ball -> Pocket
                    lines.add(new float[]{
                            obj.x * viewScaleX, obj.y * viewScaleY,
                            p[0] * viewScaleX, p[1] * viewScaleY,
                            Color.rgb(255, 210, 40), 4.5f
                    });
                    best = new AutoTargetSolution(
                            cueBall.x * viewScaleX, cueBall.y * viewScaleY,
                            ghostX * viewScaleX, ghostY * viewScaleY,
                            obj.x * viewScaleX, obj.y * viewScaleY,
                            p[0] * viewScaleX, p[1] * viewScaleY,
                            bNum, pIdx + 1, score, lines
                    );
                }
            }
        }
        return best;
    }

    private volatile List<BallMarker> detectedMarkers = Collections.emptyList();
    private volatile String lastScanSummary = "SCAN: READY";
    private volatile float lastScanConfidence = 0f;
    private volatile float[] lastScannedRay = null;

    public List<BallMarker> getDetectedMarkers() {
        return detectedMarkers;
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

    private float smoothedCueX = Float.NaN;
    private float smoothedCueY = Float.NaN;
    private float smoothedDirX = Float.NaN;
    private float smoothedDirY = Float.NaN;
    private int missedAimFrames = 0;
    private int refineCooldown = 0;

    public VisionGeometryTrajectorySolver() {
        this(TableCalibration.fourCornerPreset());
    }

    public VisionGeometryTrajectorySolver(TableCalibration calibration) {
        this.calibration = calibration;
    }

    public void setAimConfig(AimConfig config) {
        if (config != null) {
            this.aimConfig = config;
        }
    }

    public void setCalibration(TableCalibration calibration) {
        if (calibration != null && calibration.isValid()) {
            this.calibration = calibration;
        }
    }

    public void setCalibrationUpdateListener(CalibrationUpdateListener listener) {
        this.calibrationListener = listener;
    }

    public TableCalibration getCalibration() {
        return calibration;
    }

    public void requestImmediateRefine() {
        this.refineCooldown = 0;
    }

    public void clearState() {
        resetTracking();
    }

    @Override
    public List<TrajectorySegment> solve(Bitmap frame, int overlayWidth, int overlayHeight) {
        TableCalibration cal = this.calibration;
        AimConfig cfg = this.aimConfig;
        if (frame == null || frame.isRecycled() || overlayWidth <= 0 || overlayHeight <= 0) {
            resetTracking();
            return Collections.emptyList();
        }
        if (cal == null || !cal.isValid()) {
            resetTracking();
            return Collections.emptyList();
        }

        int frameW = frame.getWidth();
        int frameH = frame.getHeight();
        if (frameW < 128 || frameH < 128 || frameW <= frameH) {
            resetTracking();
            return Collections.emptyList();
        }

        TableCalibration fittedCal = cal.fittedToScreen(frameW, frameH);
        float scaleX = frameW / fittedCal.referenceWidth;
        float scaleY = frameH / fittedCal.referenceHeight;

        float tableLeft = fittedCal.minX(scaleX);
        float tableRight = fittedCal.maxX(scaleX);
        float tableTop = fittedCal.minY(scaleY);
        float tableBottom = fittedCal.maxY(scaleY);

        int[] fullPixels = new int[frameW * frameH];
        frame.getPixels(fullPixels, 0, frameW, 0, 0, frameW, frameH);

        if (refineCooldown <= 0) {
            refineCooldown = 16;
            float[] refinedBounds = detectActualTableBounds(
                    fullPixels, frameW, frameH, tableLeft, tableTop, tableRight, tableBottom
            );
            if (refinedBounds != null) {
                float nLeft = refinedBounds[0];
                float nTop = refinedBounds[1];
                float nRight = refinedBounds[2];
                float nBottom = refinedBounds[3];
                if (Math.abs(nLeft - tableLeft) > 3f
                        || Math.abs(nTop - tableTop) > 3f
                        || Math.abs(nRight - tableRight) > 3f
                        || Math.abs(nBottom - tableBottom) > 3f) {
                    float blend = 0.55f;
                    tableLeft = tableLeft + blend * (nLeft - tableLeft);
                    tableTop = tableTop + blend * (nTop - tableTop);
                    tableRight = tableRight + blend * (nRight - tableRight);
                    tableBottom = tableBottom + blend * (nBottom - tableBottom);

                    float tiltY = (tableBottom - tableTop) * 0.005f;
                    TableCalibration updated = fittedCal.withCorners(
                            tableLeft, tableTop + tiltY,
                            tableLeft, tableBottom,
                            tableRight, tableBottom + tiltY,
                            tableRight, tableTop,
                            frameW, frameH
                    );
                    if (updated.isValid()) {
                        this.calibration = updated;
                        fittedCal = updated;
                        CalibrationUpdateListener cb = this.calibrationListener;
                        if (cb != null) {
                            cb.onCalibrationRefined(updated);
                        }
                    }
                }
            }
        } else {
            refineCooldown--;
        }

        float playW = tableRight - tableLeft;
        float playH = tableBottom - tableTop;
        if (playW <= 24f || playH <= 24f) {
            resetTracking();
            return Collections.emptyList();
        }

        float ballRadius = fittedCal.ballRadiusRatio * playW;
        int stride = fittedCal.scanStridePx;

        int x0 = Math.max(0, Math.round(tableLeft));
        int y0 = Math.max(0, Math.round(tableTop));
        int x1 = Math.min(frameW, Math.round(tableRight));
        int y1 = Math.min(frameH, Math.round(tableBottom));
        int roiW = x1 - x0;
        int roiH = y1 - y0;
        if (roiW <= 24 || roiH <= 24) {
            resetTracking();
            return Collections.emptyList();
        }

        int[] roiPixels = extractRoi(fullPixels, frameW, x0, y0, roiW, roiH);
        if (!isPoolTableFeltPresent(roiPixels, roiW, roiH)) {
            resetTracking();
            return Collections.emptyList();
        }

        int[] feltRgb = estimateFeltColor(roiPixels, roiW, roiH);
        List<Ball> balls = detectPoolBallsOnly(roiPixels, roiW, roiH, x0, y0, feltRgb, ballRadius, stride);

        float markerScaleX = (float) overlayWidth / (float) frameW;
        float markerScaleY = (float) overlayHeight / (float) frameH;
        List<BallMarker> markers = new ArrayList<>();
        for (Ball ball : balls) {
            if (ball.isCue) continue;
            int number = identifyBallNumber(ball.colorArgb, ball.whiteRatio);
            if (number >= 1 && number <= 15) {
                boolean isStripe = number >= 9;
                markers.add(new BallMarker(
                        ball.x * markerScaleX,
                        ball.y * markerScaleY,
                        ball.radius * Math.min(markerScaleX, markerScaleY),
                        number,
                        ball.colorArgb,
                        isStripe
                ));
            }
        }
        detectedMarkers = Collections.unmodifiableList(markers);

        if (!cfg.autoAim) {
            return Collections.emptyList();
        }

        Ball rawCue = selectStrictWhiteCueBall(roiPixels, roiW, roiH, x0, y0, balls, feltRgb);
        if (rawCue == null) {
            resetTracking();
            return Collections.emptyList();
        }

        if (Float.isNaN(smoothedCueX) || Math.hypot(rawCue.x - smoothedCueX, rawCue.y - smoothedCueY) > ballRadius * 3.5f) {
            smoothedCueX = rawCue.x;
            smoothedCueY = rawCue.y;
        } else {
            float posAlpha = 0.88f;
            smoothedCueX = smoothedCueX + posAlpha * (rawCue.x - smoothedCueX);
            smoothedCueY = smoothedCueY + posAlpha * (rawCue.y - smoothedCueY);
        }
        Ball cueBall = new Ball(smoothedCueX, smoothedCueY, rawCue.radius, true, rawCue.colorArgb);

        float[] rawDir = detectAimDirection(
                fullPixels, frameW, frameH,
                roiPixels, roiW, roiH, x0, y0,
                cueBall, feltRgb, ballRadius, balls
        );
        if (rawDir != null) {
            missedAimFrames = 0;
            int modeCode = rawDir.length >= 3 ? Math.round(rawDir[2]) : 1;
            float conf = rawDir.length >= 4 ? rawDir[3] : 75f;
            lastScanConfidence = conf;
            String modeLabel = modeCode == 1
                    ? "WHITE-LINE LOCK"
                    : (modeCode == 2 ? "CUE-STICK SCAN" : (modeCode == 3 ? "AUTO-MIX PREVIEW" : "DEFAULT RAY"));
            lastScanSummary = "SCAN OK • " + modeLabel + " (" + Math.round(conf) + "%)";
            if (Float.isNaN(smoothedDirX)) {
                smoothedDirX = rawDir[0];
                smoothedDirY = rawDir[1];
            } else {
                float dot = smoothedDirX * rawDir[0] + smoothedDirY * rawDir[1];
                float dirAlpha = dot < 0.96f ? 0.98f : 0.92f;
                float nx = smoothedDirX + dirAlpha * (rawDir[0] - smoothedDirX);
                float ny = smoothedDirY + dirAlpha * (rawDir[1] - smoothedDirY);
                float nLen = (float) Math.hypot(nx, ny);
                if (nLen > EPSILON) {
                    smoothedDirX = nx / nLen;
                    smoothedDirY = ny / nLen;
                }
            }
            float mScaleX = (float) overlayWidth / (float) frameW;
            float mScaleY = (float) overlayHeight / (float) frameH;
            float rayLen = Math.max(frameW, frameH) * 0.45f;
            lastScannedRay = new float[]{
                    cueBall.x * mScaleX,
                    cueBall.y * mScaleY,
                    (cueBall.x + smoothedDirX * rayLen) * mScaleX,
                    (cueBall.y + smoothedDirY * rayLen) * mScaleY
            };
        } else if (!Float.isNaN(smoothedDirX) && missedAimFrames < MAX_MISSED_AIM_FRAMES) {
            missedAimFrames++;
        } else {
            smoothedDirX = Float.NaN;
            smoothedDirY = Float.NaN;
            return Collections.emptyList();
        }

        int effectiveBounces = cfg.cushionPrediction ? cfg.maxBounces : 0;
        int effectiveChainDepth = cfg.objectBallPath ? cfg.maxChainDepth : 0;

        List<TrajectorySegment> frameSegments = traceTrajectory(
                cueBall,
                smoothedDirX,
                smoothedDirY,
                balls,
                tableLeft,
                tableTop,
                tableRight,
                tableBottom,
                ballRadius,
                effectiveBounces,
                effectiveChainDepth,
                cfg.pocketPrediction
        );

        if (frameSegments.isEmpty()) {
            return Collections.emptyList();
        }

        WhiteLineContact contact = findWhiteLineContact(
                cueBall.x, cueBall.y, smoothedDirX, smoothedDirY,
                balls, tableLeft, tableTop, tableRight, tableBottom, ballRadius
        );
        float viewScaleX = (float) overlayWidth / (float) frameW;
        float viewScaleY = (float) overlayHeight / (float) frameH;
        lastAutoTarget = computeAutoTargetSolution(
                cueBall, balls, tableLeft, tableTop, tableRight, tableBottom,
                ballRadius, viewScaleX, viewScaleY
        );
        float viewScaleY = (float) overlayHeight / (float) frameH;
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

    private void resetTracking() {
        detectedMarkers = Collections.emptyList();
        smoothedCueX = Float.NaN;
        smoothedCueY = Float.NaN;
        smoothedDirX = Float.NaN;
        smoothedDirY = Float.NaN;
        missedAimFrames = 0;
    }
    private static int[] extractRoi(int[] fullPixels, int fullW, int x0, int y0, int roiW, int roiH) {
        int[] out = new int[roiW * roiH];
        for (int row = 0; row < roiH; row++) {
            System.arraycopy(fullPixels, (y0 + row) * fullW + x0, out, row * roiW, roiW);
        }
        return out;
    }

    private static boolean isFeltPixel(int argb) {
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        boolean isBlueTealFelt = (b >= 70) && (g >= 45) && (b - r >= 25) && (g - r >= -10);
        boolean isGreenFelt = (g >= 85) && (g - r >= 25) && (g - b >= 10);
        return isBlueTealFelt || isGreenFelt;
    }

    /**
     * Scans the central/expanded game table region on the user's phone to find the actual
     * horizontal and vertical extent of the pool felt playfield.
     */
    private static float[] detectActualTableBounds(
            int[] fullPixels,
            int w,
            int h,
            float hintLeft,
            float hintTop,
            float hintRight,
            float hintBottom) {
        int searchX0 = Math.max(0, Math.round(Math.min(hintLeft, w * 0.08f)));
        int searchX1 = Math.min(w - 1, Math.round(Math.max(hintRight, w * 0.92f)));
        int searchY0 = Math.max(0, Math.round(Math.min(hintTop, h * 0.06f)));
        int searchY1 = Math.min(h - 1, Math.round(Math.max(hintBottom, h * 0.94f)));

        int midYStart = searchY0 + (searchY1 - searchY0) / 4;
        int midYEnd = searchY1 - (searchY1 - searchY0) / 4;
        int midXStart = searchX0 + (searchX1 - searchX0) / 4;
        int midXEnd = searchX1 - (searchX1 - searchX0) / 4;

        int foundLeft = -1;
        int foundRight = -1;
        for (int x = searchX0; x <= searchX1; x += 2) {
            int feltHits = 0;
            int samples = 0;
            for (int y = midYStart; y <= midYEnd; y += 4) {
                samples++;
                if (isFeltPixel(fullPixels[y * w + x])) {
                    feltHits++;
                }
            }
            if (samples > 0 && ((float) feltHits / samples) >= 0.45f) {
                if (foundLeft < 0) foundLeft = x;
                foundRight = x;
            }
        }

        int foundTop = -1;
        int foundBottom = -1;
        for (int y = searchY0; y <= searchY1; y += 2) {
            int feltHits = 0;
            int samples = 0;
            int row = y * w;
            for (int x = midXStart; x <= midXEnd; x += 4) {
                samples++;
                if (isFeltPixel(fullPixels[row + x])) {
                    feltHits++;
                }
            }
            if (samples > 0 && ((float) feltHits / samples) >= 0.45f) {
                if (foundTop < 0) foundTop = y;
                foundBottom = y;
            }
        }

        if (foundLeft < 0 || foundRight <= foundLeft || foundTop < 0 || foundBottom <= foundTop) {
            return null;
        }
        float detectedW = foundRight - foundLeft;
        float detectedH = foundBottom - foundTop;
        if (detectedW < w * 0.25f || detectedH < h * 0.25f) {
            return null;
        }
        return new float[]{foundLeft, foundTop, foundRight, foundBottom};
    }

    private static boolean isPoolTableFeltPresent(int[] pixels, int w, int h) {
        int insetX = Math.max(8, w / 8);
        int insetY = Math.max(8, h / 8);
        int step = Math.max(2, Math.min(w, h) / 24);

        int total = 0;
        int feltCount = 0;
        for (int y = insetY; y < h - insetY; y += step) {
            int row = y * w;
            for (int x = insetX; x < w - insetX; x += step) {
                total++;
                if (isFeltPixel(pixels[row + x])) {
                    feltCount++;
                }
            }
        }
        return total > 0 && ((float) feltCount / total) >= 0.45f;
    }

    private static int[] estimateFeltColor(int[] pixels, int w, int h) {
        long sumR = 0L;
        long sumG = 0L;
        long sumB = 0L;
        int count = 0;

        int insetX = Math.max(8, w / 10);
        int insetY = Math.max(8, h / 10);
        int step = Math.max(2, Math.min(w, h) / 28);

        for (int y = insetY; y < h - insetY; y += step) {
            int row = y * w;
            for (int x = insetX; x < w - insetX; x += step) {
                int c = pixels[row + x];
                sumR += (c >> 16) & 0xFF;
                sumG += (c >> 8) & 0xFF;
                sumB += c & 0xFF;
                count++;
            }
        }

        if (count == 0) {
            return new int[]{24, 110, 145};
        }
        return new int[]{
                (int) (sumR / count),
                (int) (sumG / count),
                (int) (sumB / count)
        };
    }

    private static boolean hasCircularBallCore(
            int[] pixels,
            int w,
            int h,
            float localCx,
            float localCy,
            float radius,
            int[] feltRgb) {
        int rCheck = Math.max(2, Math.round(radius * 0.55f));
        int xStart = Math.max(0, Math.round(localCx) - rCheck);
        int xEnd = Math.min(w - 1, Math.round(localCx) + rCheck);
        int yStart = Math.max(0, Math.round(localCy) - rCheck);
        int yEnd = Math.min(h - 1, Math.round(localCy) + rCheck);

        int total = 0;
        int matching = 0;
        float maxDistSq = rCheck * rCheck;

        for (int py = yStart; py <= yEnd; py++) {
            float dy = py - localCy;
            int row = py * w;
            for (int px = xStart; px <= xEnd; px++) {
                float dx = px - localCx;
                if (dx * dx + dy * dy > maxDistSq) {
                    continue;
                }
                total++;
                int argb = pixels[row + px];
                int r = (argb >> 16) & 0xFF;
                int g = (argb >> 8) & 0xFF;
                int b = argb & 0xFF;

                int dr = r - feltRgb[0];
                int dg = g - feltRgb[1];
                int db = b - feltRgb[2];
                int distSq = dr * dr + dg * dg + db * db;
                int maxC = Math.max(r, Math.max(g, b));
                int minC = Math.min(r, Math.min(g, b));
                boolean isWhite = maxC >= 195 && (maxC - minC) <= 45;

                if (distSq > 2400 || isWhite) {
                    matching++;
                }
            }
        }
        return total > 0 && ((float) matching / total) >= 0.55f;
    }

    /**
     * Strictly verifies that a candidate ball is the white cue ball rather than a striped ball
     * with white ends, a light yellow/silver ball, or a non-ball object.
     */
    private static boolean isStrictWhiteCueBall(
            int[] roiPixels,
            int roiW,
            int roiH,
            int offsetX,
            int offsetY,
            Ball candidate,
            int[] feltRgb) {
        float localCx = candidate.x - offsetX;
        float localCy = candidate.y - offsetY;
        float rInner = Math.max(2f, candidate.radius * 0.55f);
        float rOuter = Math.max(rInner + 1f, candidate.radius * 0.85f);

        int x0 = Math.max(0, Math.round(localCx - rOuter));
        int x1 = Math.min(roiW - 1, Math.round(localCx + rOuter));
        int y0 = Math.max(0, Math.round(localCy - rOuter));
        int y1 = Math.min(roiH - 1, Math.round(localCy + rOuter));

        int totalSamples = 0;
        int strictWhiteSamples = 0;
        int coloredSamples = 0;
        long sumR = 0L;
        long sumG = 0L;
        long sumB = 0L;

        float outerSq = rOuter * rOuter;
        for (int py = y0; py <= y1; py++) {
            float dy = py - localCy;
            int row = py * roiW;
            for (int px = x0; px <= x1; px++) {
                float dx = px - localCx;
                if (dx * dx + dy * dy > outerSq) {
                    continue;
                }
                int argb = roiPixels[row + px];
                int r = (argb >> 16) & 0xFF;
                int g = (argb >> 8) & 0xFF;
                int b = argb & 0xFF;

                int maxC = Math.max(r, Math.max(g, b));
                int minC = Math.min(r, Math.min(g, b));
                int chroma = maxC - minC;

                int drFelt = r - feltRgb[0];
                int dgFelt = g - feltRgb[1];
                int dbFelt = b - feltRgb[2];
                int feltDistSq = drFelt * drFelt + dgFelt * dgFelt + dbFelt * dbFelt;

                totalSamples++;
                sumR += r;
                sumG += g;
                sumB += b;

                if (maxC >= 205 && chroma <= 36) {
                    strictWhiteSamples++;
                } else if (feltDistSq > 2600 && chroma > 48) {
                    coloredSamples++;
                }
            }
        }

        if (totalSamples < 4) {
            return false;
        }
        float whiteRatio = (float) strictWhiteSamples / totalSamples;
        float coloredRatio = (float) coloredSamples / totalSamples;

        float avgR = (float) sumR / totalSamples;
        float avgG = (float) sumG / totalSamples;
        float avgB = (float) sumB / totalSamples;
        float avgMax = Math.max(avgR, Math.max(avgG, avgB));
        float avgMin = Math.min(avgR, Math.min(avgG, avgB));
        float avgChroma = avgMax - avgMin;

        // Cue ball must be predominantly pure white with low color chroma and minimal colored stripe/solid area.
        return whiteRatio >= 0.62f
                && coloredRatio <= 0.14f
                && avgMax >= 195f
                && avgChroma <= 34f;
    }

    private static Ball selectStrictWhiteCueBall(
            int[] roiPixels,
            int roiW,
            int roiH,
            int offsetX,
            int offsetY,
            List<Ball> balls,
            int[] feltRgb) {
        Ball bestCue = null;
        for (Ball b : balls) {
            if (!b.isCue) {
                continue;
            }
            if (isStrictWhiteCueBall(roiPixels, roiW, roiH, offsetX, offsetY, b, feltRgb)) {
                bestCue = b;
                break;
            }
        }
        return bestCue;
    }

    private static int sampleBallDominantColor(
            int[] pixels,
            int w,
            int h,
            int offsetX,
            int offsetY,
            float cx,
            float cy,
            float radius,
            int[] feltRgb,
            boolean isCue) {
        if (isCue) {
            return Color.argb(245, 250, 252, 255);
        }

        // Sample the inner face of the ball, not the surrounding felt or its bright rim.
        float innerRadius = Math.max(2f, radius * 0.62f);
        int x0 = Math.max(0, Math.round(cx - offsetX - innerRadius));
        int x1 = Math.min(w - 1, Math.round(cx - offsetX + innerRadius));
        int y0 = Math.max(0, Math.round(cy - offsetY - innerRadius));
        int y1 = Math.min(h - 1, Math.round(cy - offsetY + innerRadius));

        int[] hueVotes = new int[8]; // red, orange, yellow, green, blue, purple, maroon, other
        int darkSamples = 0;
        int coloredSamples = 0;
        float[] hsv = new float[3];

        for (int py = y0; py <= y1; py++) {
            int row = py * w;
            for (int px = x0; px <= x1; px++) {
                float dx = px - (cx - offsetX);
                float dy = py - (cy - offsetY);
                if (dx * dx + dy * dy > innerRadius * innerRadius) continue;

                int argb = pixels[row + px];
                Color.colorToHSV(argb, hsv);
                float saturation = hsv[1];
                float value = hsv[2];

                if (value < 0.22f) {
                    darkSamples++;
                    continue;
                }
                // Ignore white stripe/highlights. The remaining saturated pixels describe
                // the actual ball color even when the ball is a stripe.
                if (saturation < 0.28f || value < 0.28f) continue;

                float hue = hsv[0];
                int bucket;
                if (hue < 12f || hue >= 345f) bucket = 0;
                else if (hue < 38f) bucket = 1;
                else if (hue < 72f) bucket = 2;
                else if (hue < 170f) bucket = 3;
                else if (hue < 250f) bucket = 4;
                else if (hue < 315f) bucket = 5;
                else bucket = 6;
                hueVotes[bucket]++;
                coloredSamples++;
            }
        }

        if (coloredSamples == 0) {
            if (darkSamples > 0) return Color.argb(250, 35, 38, 45);
            return Color.argb(250, 235, 190, 35);
        }

        int bestBucket = 0;
        for (int i = 1; i < hueVotes.length; i++) {
            if (hueVotes[i] > hueVotes[bestBucket]) bestBucket = i;
        }
        switch (bestBucket) {
            case 0: return Color.argb(250, 235, 45, 55);
            case 1: return Color.argb(250, 245, 125, 25);
            case 2: return Color.argb(250, 250, 210, 25);
            case 3: return Color.argb(250, 35, 195, 85);
            case 4: return Color.argb(250, 35, 125, 245);
            case 5: return Color.argb(250, 145, 65, 220);
            case 6: return Color.argb(250, 125, 35, 55);
            default: return Color.argb(250, 230, 190, 40);
        }
    }

    private static int identifyBallNumber(int colorArgb, float whiteRatio) {
        float[] hsv = new float[3];
        Color.colorToHSV(colorArgb, hsv);
        float hue = hsv[0];
        float saturation = hsv[1];
        float value = hsv[2];

        // 8-ball is dark/low-value with low color saturation.
        if (value < 0.25f || (value < 0.34f && saturation < 0.24f)) {
            return 8;
        }

        int baseNumber;
        if (hue < 14f || hue >= 342f) {
            // Red / Crimson / Maroon range (3, 7, 11, 15)
            baseNumber = value < 0.66f ? 7 : 3;
        } else if (hue < 38f) {
            // Orange range (5, 13)
            baseNumber = 5;
        } else if (hue < 74f) {
            // Yellow range (1, 9)
            baseNumber = 1;
        } else if (hue < 172f) {
            // Green range (6, 14)
            baseNumber = 6;
        } else if (hue < 252f) {
            // Blue range (2, 10)
            baseNumber = 2;
        } else {
            // Purple / Violet range (4, 12)
            baseNumber = 4;
        }

        // Stripe balls have distinct white ends/bands compared to solid balls.
        boolean stripe = whiteRatio >= 0.17f;
        return stripe ? baseNumber + 8 : baseNumber;
    }

    private static List<Ball> detectPoolBallsOnly(
            int[] pixels,
            int w,
            int h,
            int offsetX,
            int offsetY,
            int[] feltRgb,
            float expectedRadius,
            int stride) {
        int gridW = (w + stride - 1) / stride;
        int gridH = (h + stride - 1) / stride;
        boolean[] foreground = new boolean[gridW * gridH];
        boolean[] pureWhiteMask = new boolean[gridW * gridH];

        int feltR = feltRgb[0];
        int feltG = feltRgb[1];
        int feltB = feltRgb[2];

        for (int gy = 0; gy < gridH; gy++) {
            int py = Math.min(h - 1, gy * stride);
            int rowOffset = py * w;
            for (int gx = 0; gx < gridW; gx++) {
                int px = Math.min(w - 1, gx * stride);
                int argb = pixels[rowOffset + px];
                int r = (argb >> 16) & 0xFF;
                int g = (argb >> 8) & 0xFF;
                int b = argb & 0xFF;

                int dr = r - feltR;
                int dg = g - feltG;
                int db = b - feltB;
                int colorDistSq = dr * dr + dg * dg + db * db;

                int maxC = Math.max(r, Math.max(g, b));
                int minC = Math.min(r, Math.min(g, b));
                boolean isPureWhite = maxC >= 205 && (maxC - minC) <= 36;

                int idx = gy * gridW + gx;
                if (colorDistSq > 2500 || isPureWhite) {
                    foreground[idx] = true;
                    pureWhiteMask[idx] = isPureWhite;
                }
            }
        }

        boolean[] visited = new boolean[gridW * gridH];
        int[] queue = new int[gridW * gridH];
        List<Ball> detected = new ArrayList<>();

        float expectedDiameter = Math.max(4f, expectedRadius * 2f);
        float minDiamPx = expectedDiameter * 0.62f;
        float maxDiamPx = expectedDiameter * 1.48f;

        float expectedAreaSamples = (float) (Math.PI * expectedRadius * expectedRadius) / (stride * stride);
        int minSamples = Math.max(3, Math.round(expectedAreaSamples * 0.34f));
        int maxSamples = Math.max(minSamples + 10, Math.round(expectedAreaSamples * 2.05f));

        for (int start = 0; start < foreground.length; start++) {
            if (!foreground[start] || visited[start]) {
                continue;
            }

            int head = 0;
            int tail = 0;
            queue[tail++] = start;
            visited[start] = true;

            long sumX = 0L;
            long sumY = 0L;
            int whiteCount = 0;
            int minGx = Integer.MAX_VALUE;
            int maxGx = Integer.MIN_VALUE;
            int minGy = Integer.MAX_VALUE;
            int maxGy = Integer.MIN_VALUE;

            while (head < tail) {
                int cur = queue[head++];
                int cy = cur / gridW;
                int cx = cur - cy * gridW;

                sumX += cx;
                sumY += cy;
                if (pureWhiteMask[cur]) {
                    whiteCount++;
                }
                if (cx < minGx) minGx = cx;
                if (cx > maxGx) maxGx = cx;
                if (cy < minGy) minGy = cy;
                if (cy > maxGy) maxGy = cy;

                for (int ny = cy - 1; ny <= cy + 1; ny++) {
                    if (ny < 0 || ny >= gridH) continue;
                    for (int nx = cx - 1; nx <= cx + 1; nx++) {
                        if (nx < 0 || nx >= gridW) continue;
                        int nIdx = ny * gridW + nx;
                        if (foreground[nIdx] && !visited[nIdx]) {
                            visited[nIdx] = true;
                            queue[tail++] = nIdx;
                        }
                    }
                }
            }

            if (tail < minSamples || tail > maxSamples) {
                continue;
            }

            float boxW = (maxGx - minGx + 1) * stride;
            float boxH = (maxGy - minGy + 1) * stride;
            if (boxW < minDiamPx || boxW > maxDiamPx || boxH < minDiamPx || boxH > maxDiamPx) {
                continue;
            }

            float aspect = boxW / Math.max(1f, boxH);
            if (aspect < 0.72f || aspect > 1.38f) {
                continue;
            }

            float localCx = ((float) sumX / tail) * stride;
            float localCy = ((float) sumY / tail) * stride;
            if (!hasCircularBallCore(pixels, w, h, localCx, localCy, expectedRadius, feltRgb)) {
                continue;
            }

            float centerX = offsetX + localCx;
            float centerY = offsetY + localCy;
            float whiteRatio = (float) whiteCount / tail;
            boolean isCue = whiteRatio >= 0.62f;
            int colorArgb = sampleBallDominantColor(
                    pixels, w, h, offsetX, offsetY, centerX, centerY, expectedRadius, feltRgb, isCue
            );

            detected.add(new Ball(centerX, centerY, expectedRadius, isCue, colorArgb, whiteRatio));
        }

        return detected;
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

        // Pass 1: Detect the forward white/bright aiming guide line (including dashed/dotted lines).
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

        // Pass 2: Verify or recover direction using the cue stick behind the cue ball.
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

        // Pass 3 (Idle / Before Shot): Synthesize a live preview aim line toward the cleanest
        // pocketable object ball on the table so live aim & mix lines stay visible even before aiming.
        float tableL = offsetX;
        float tableT = offsetY;
        float tableR = offsetX + roiW;
        float tableB = offsetY + roiH;
        float midX = (tableL + tableR) * 0.5f;
        float[][] pockets = new float[][]{
                {tableL, tableT}, {midX, tableT}, {tableR, tableT},
                {tableL, tableB}, {midX, tableB}, {tableR, tableB}
        };

        float bestIdleScore = Float.NEGATIVE_INFINITY;
        float[] bestIdleDir = null;
        float contactDist = ballRadius * 2.02f;

        for (Ball target : balls) {
            if (target == null || target.isCue) continue;
            for (float[] p : pockets) {
                float toPocketX = p[0] - target.x;
                float toPocketY = p[1] - target.y;
                float pocketDist = (float) Math.hypot(toPocketX, toPocketY);
                if (pocketDist < ballRadius * 1.5f) continue;

                float pDirX = toPocketX / pocketDist;
                float pDirY = toPocketY / pocketDist;
                float ghostX = target.x - pDirX * contactDist;
                float ghostY = target.y - pDirY * contactDist;

                float toGhostX = ghostX - cueBall.x;
                float toGhostY = ghostY - cueBall.y;
                float cueToGhostDist = (float) Math.hypot(toGhostX, toGhostY);
                if (cueToGhostDist < ballRadius * 1.2f) continue;

                float aimX = toGhostX / cueToGhostDist;
                float aimY = toGhostY / cueToGhostDist;

                // Ensure cue ball approaches from behind the ghost point (not through the object ball).
                float cutAlignment = aimX * pDirX + aimY * pDirY;
                if (cutAlignment <= 0.12f) continue;

                boolean blocked = false;
                for (Ball blocker : balls) {
                    if (blocker == null || blocker.isCue || blocker == target) continue;
                    if (segmentNearBall(cueBall.x, cueBall.y, ghostX, ghostY, blocker.x, blocker.y, ballRadius * 1.85f)
                            || segmentNearBall(target.x, target.y, p[0], p[1], blocker.x, blocker.y, ballRadius * 1.85f)) {
                        blocked = true;
                        break;
                    }
                }
                if (blocked) continue;

                float score = cutAlignment * 100f - (cueToGhostDist + pocketDist) * 0.08f;
                if (score > bestIdleScore) {
                    bestIdleScore = score;
                    bestIdleDir = new float[]{aimX, aimY};
                }
            }
        }

        if (bestIdleDir != null) {
            return new float[]{bestIdleDir[0], bestIdleDir[1], 3.0f, 82f};
        }
        return new float[]{1f, 0f, 4.0f, 55f};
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
