package com.rebase.pooloverlay;

import android.graphics.Bitmap;
import android.graphics.Color;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Strict 8 Ball Pool solver:
 * - Auto-refines P1..P4 table boundaries from the actual felt playfield on the user's phone.
 * - Strictly identifies the pure white cue ball (high luminance, low saturation, round shape,
 *   not colorful stripes/solids, not bright app icons/badges).
 * - Only runs in landscape game view (w > h) when pool felt & a clear cue ball are present.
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
    private volatile TableCalibration calibration;
    private volatile CalibrationUpdateListener calibrationListener;

    private volatile List<BallMarker> detectedMarkers = Collections.emptyList();

    public List<BallMarker> getDetectedMarkers() {
        return detectedMarkers;
    }

    private float smoothedCueX = Float.NaN;
    private float smoothedCueY = Float.NaN;
    private float smoothedDirX = Float.NaN;
    private float smoothedDirY = Float.NaN;
    private int refineCooldown = 0;
    // Short temporal hysteresis prevents a single noisy capture frame from blanking the live guide.
    private int cueMissFrames = 0;
    private int aimMissFrames = 0;

    public VisionGeometryTrajectorySolver() {
        this(TableCalibration.fourCornerPreset());
    }

    public VisionGeometryTrajectorySolver(TableCalibration calibration) {
        this.calibration = calibration;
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

    @Override
    public List<TrajectorySegment> solve(Bitmap frame, int overlayWidth, int overlayHeight) {
        TableCalibration cal = this.calibration;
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
        // 8 Ball Pool runs in landscape; ignore portrait screens.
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

        // Auto-detect actual table felt bounds on the user's phone screen when needed.
        if (refineCooldown <= 0) {
            refineCooldown = 18;
            float[] refinedBounds = detectActualTableBounds(
                    fullPixels, frameW, frameH, tableLeft, tableTop, tableRight, tableBottom
            );
            if (refinedBounds != null) {
                float nLeft = refinedBounds[0];
                float nTop = refinedBounds[1];
                float nRight = refinedBounds[2];
                float nBottom = refinedBounds[3];
                if (Math.abs(nLeft - tableLeft) > 4f
                        || Math.abs(nTop - tableTop) > 4f
                        || Math.abs(nRight - tableRight) > 4f
                        || Math.abs(nBottom - tableBottom) > 4f) {
                    float blend = 0.45f;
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
                markers.add(new BallMarker(ball.x * markerScaleX, ball.y * markerScaleY,
                        ball.radius * Math.min(markerScaleX, markerScaleY), number, ball.colorArgb));
            }
        }
        detectedMarkers = Collections.unmodifiableList(markers);
        Ball rawCue = selectStrictWhiteCueBall(roiPixels, roiW, roiH, x0, y0, balls, feltRgb);

        if (rawCue == null) {
            cueMissFrames++;
            // Keep the last reliable cue location for at most 7 frames (~230 ms at 30 fps).
            // This avoids flicker from a single animation/glare frame, but never freezes indefinitely.
            if (Float.isNaN(smoothedCueX) || cueMissFrames > 7) {
                resetTracking();
                return Collections.emptyList();
            }
            rawCue = new Ball(smoothedCueX, smoothedCueY, ballRadius, true, Color.WHITE);
        } else {
            cueMissFrames = 0;
        }

        if (Float.isNaN(smoothedCueX)) {
            smoothedCueX = rawCue.x;
            smoothedCueY = rawCue.y;
        } else {
            float posAlpha = 0.85f;
            smoothedCueX = smoothedCueX + posAlpha * (rawCue.x - smoothedCueX);
            smoothedCueY = smoothedCueY + posAlpha * (rawCue.y - smoothedCueY);
        }
        Ball cueBall = new Ball(smoothedCueX, smoothedCueY, rawCue.radius, true, rawCue.colorArgb);

        float[] rawDir = detectAimDirection(roiPixels, roiW, roiH, x0, y0, cueBall, feltRgb, ballRadius, balls);
        if (rawDir != null) {
            aimMissFrames = 0;
            if (Float.isNaN(smoothedDirX)) {
                smoothedDirX = rawDir[0];
                smoothedDirY = rawDir[1];
            } else {
                float dirAlpha = 0.82f;
                float nx = smoothedDirX + dirAlpha * (rawDir[0] - smoothedDirX);
                float ny = smoothedDirY + dirAlpha * (rawDir[1] - smoothedDirY);
                float nLen = (float) Math.hypot(nx, ny);
                if (nLen > EPSILON) {
                    smoothedDirX = nx / nLen;
                    smoothedDirY = ny / nLen;
                }
            }
        } else {
            aimMissFrames++;
            // Continue rendering the last detected direction briefly while the next live frame is scanned.
            if (Float.isNaN(smoothedDirX) || aimMissFrames > 8) {
                return Collections.emptyList();
            }
        }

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
                fittedCal.maxBounces
        );

        if (frameSegments.isEmpty()) {
            return Collections.emptyList();
        }

        float viewScaleX = (float) overlayWidth / (float) frameW;
        float viewScaleY = (float) overlayHeight / (float) frameH;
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
        cueMissFrames = 0;
        aimMissFrames = 0;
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
        return whiteRatio >= 0.48f
                && coloredRatio <= 0.24f
                && avgMax >= 175f
                && avgChroma <= 48f;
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
        if (value < 0.24f || saturation < 0.18f) return 8;

        int solid;
        if (hue < 12f || hue >= 345f) solid = value < 0.68f ? 7 : 3;
        else if (hue < 38f) solid = 5;
        else if (hue < 72f) solid = 1;
        else if (hue < 170f) solid = 6;
        else if (hue < 250f) solid = 2;
        else if (hue < 315f) solid = 4;
        else solid = 7;

        // Stripe balls have a broad white band; highlights on solids occupy much less area.
        return whiteRatio >= 0.20f ? solid + 8 : solid;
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

        // The cue stick often touches the cue ball in the captured frame. A raw
        // foreground connected-component therefore merges the ball and the long
        // stick into one oversized blob, which the old size filter rejects. A 3x3
        // morphological opening removes thin attached strokes while retaining the
        // much larger circular ball cores.
        boolean[] ballMask = morphOpen3x3(foreground, gridW, gridH);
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
            if (!ballMask[start] || visited[start]) {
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
                        if (ballMask[nIdx] && !visited[nIdx]) {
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
            // Allow normal in-game shading/antialiasing on the cue ball.
            boolean isCue = whiteRatio >= 0.48f;
            int colorArgb = sampleBallDominantColor(
                    pixels, w, h, offsetX, offsetY, centerX, centerY, expectedRadius, feltRgb, isCue
            );

            detected.add(new Ball(centerX, centerY, expectedRadius, isCue, colorArgb, whiteRatio));
        }

        return detected;
    }

    private static boolean[] morphOpen3x3(boolean[] source, int w, int h) {
        boolean[] eroded = new boolean[source.length];
        boolean[] opened = new boolean[source.length];
        for (int y = 1; y < h - 1; y++) {
            int row = y * w;
            for (int x = 1; x < w - 1; x++) {
                boolean keep = true;
                for (int dy = -1; dy <= 1 && keep; dy++) {
                    int nrow = (y + dy) * w;
                    for (int dx = -1; dx <= 1; dx++) {
                        if (!source[nrow + x + dx]) { keep = false; break; }
                    }
                }
                eroded[row + x] = keep;
            }
        }
        for (int y = 1; y < h - 1; y++) {
            int row = y * w;
            for (int x = 1; x < w - 1; x++) {
                boolean keep = false;
                for (int dy = -1; dy <= 1 && !keep; dy++) {
                    int nrow = (y + dy) * w;
                    for (int dx = -1; dx <= 1; dx++) {
                        if (eroded[nrow + x + dx]) { keep = true; break; }
                    }
                }
                opened[row + x] = keep;
            }
        }
        return opened;
    }

    private static float[] detectAimDirection(
            int[] pixels,
            int w,
            int h,
            int offsetX,
            int offsetY,
            Ball cueBall,
            int[] feltRgb,
            float ballRadius,
            List<Ball> balls) {
        // The in-game guideline is a thin, antialiased white stroke with a dark outline.
        // Scan radially from the cue-ball edge, tolerate small gaps, and score sustained
        // neutral-bright contrast against the locally estimated felt rather than exact white.
        float cx = cueBall.x - offsetX;
        float cy = cueBall.y - offsetY;
        final int angleBins = 360;       // 1-degree angular resolution
        final float step = 2.25f;
        float maxDistance = Math.min((float) Math.hypot(w, h) * 0.78f, Math.max(w, h));
        float startDistance = Math.max(ballRadius * 1.08f, 4f);
        float bestScore = 0f;
        double bestAngle = Double.NaN;

        for (int i = 0; i < angleBins; i++) {
            double theta = (2.0 * Math.PI * i) / angleBins;
            float cos = (float) Math.cos(theta);
            float sin = (float) Math.sin(theta);
            float score = 0f;
            int supported = 0;
            int run = 0;
            int longestRun = 0;
            int gap = 0;
            int samples = 0;

            for (float d = startDistance; d <= maxDistance; d += step) {
                float fx = cx + cos * d;
                float fy = cy + sin * d;
                int px = Math.round(fx), py = Math.round(fy);
                if (px < 3 || px >= w - 3 || py < 3 || py >= h - 3) break;

                float ax = offsetX + fx, ay = offsetY + fy;
                boolean blocked = false;
                for (Ball ball : balls) {
                    if (ball.isCue) continue;
                    float bx = ax - ball.x, by = ay - ball.y;
                    float stopR = ball.radius * 0.92f;
                    if (bx * bx + by * by <= stopR * stopR) { blocked = true; break; }
                }
                if (blocked) break;

                boolean guide = false;
                // Sample a 7-pixel perpendicular band; this catches thin strokes and antialiasing.
                for (int lateral = -3; lateral <= 3 && !guide; lateral++) {
                    int sx = Math.round(px - sin * lateral);
                    int sy = Math.round(py + cos * lateral);
                    if (sx < 0 || sx >= w || sy < 0 || sy >= h) continue;
                    int argb = pixels[sy * w + sx];
                    int r = (argb >> 16) & 255, g = (argb >> 8) & 255, b = argb & 255;
                    int maxC = Math.max(r, Math.max(g, b));
                    int minC = Math.min(r, Math.min(g, b));
                    int dr = r - feltRgb[0], dg = g - feltRgb[1], db = b - feltRgb[2];
                    int contrastSq = dr * dr + dg * dg + db * db;
                    boolean neutralBright = maxC >= 145 && (maxC - minC) <= 105;
                    boolean clearlyDifferentFromFelt = contrastSq >= 1100;
                    if (neutralBright && clearlyDifferentFromFelt) guide = true;
                }
                samples++;
                if (guide) {
                    supported++;
                    run++;
                    gap = 0;
                    score += 1.0f;
                    longestRun = Math.max(longestRun, run);
                } else {
                    gap++;
                    // Permit tiny antialiasing/compression gaps, but not long interruptions.
                    if (gap <= 2) score += 0.12f;
                    else run = 0;
                }
            }
            float supportRatio = samples > 0 ? (float) supported / samples : 0f;
            score += longestRun * 1.65f + supportRatio * 10f;
            if (samples >= 8 && supported >= 7 && longestRun >= 4
                    && supportRatio >= 0.16f && score > bestScore) {
                bestScore = score;
                bestAngle = theta;
            }
        }
        if (!Double.isNaN(bestAngle) && bestScore >= 17f) {
            return new float[]{(float) Math.cos(bestAngle), (float) Math.sin(bestAngle)};
        }
        return null;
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
            float combinedR = ballRadius * 2f;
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
                    // Mark the exact first object ball selected by the ray-circle collision test.
                    segments.add(new TrajectorySegment(
                            hitBall.x, hitBall.y, hitBall.x, hitBall.y,
                            TrajectorySegment.Kind.TARGET_CONTACT, contactedBallColor
                    ));

                    // Trace a complete chain of stationary-ball collisions. Each struck ball
                    // continues along the line joining the two ball centres at impact.
                    // This is a geometric, no-spin prediction; it is recalculated every frame.
                    List<Ball> chainVisited = new ArrayList<>();
                    chainVisited.add(hitBall);
                    float objectStartX = hitBall.x + nx * (ballRadius * 1.02f);
                    float objectStartY = hitBall.y + ny * (ballRadius * 1.02f);
                    traceObjectBallChain(
                            hitBall, objectStartX, objectStartY, nx, ny,
                            allBalls, minX, minY, maxX, maxY, ballRadius,
                            maxBounces, 0, chainVisited, segments
                    );

                    // The cue ball's tangential post-impact component is also extended
                    // to the next cushion instead of stopping after a short fixed distance.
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
                                    TrajectorySegment.Kind.CUSHION_REFLECTION, contactedBallColor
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

    /**
     * Predicts successive object-ball contacts using equal-radius, stationary-ball geometry.
     * The prediction is intentionally bounded to prevent loops in tightly packed clusters.
     * It does not model spin, English, friction, rail cushions, or pocket capture physics.
     */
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
            int depth,
            List<Ball> visited,
            List<TrajectorySegment> out) {
        final int maxDepth = 12;
        if (depth >= maxDepth || movingBall == null || allBalls == null) return;

        float dLen = (float) Math.hypot(dirX, dirY);
        if (!Float.isFinite(dLen) || dLen < EPSILON) return;
        float dx = dirX / dLen;
        float dy = dirY / dLen;
        float curX = startX;
        float curY = startY;
        int bounceCount = 0;
        int movingColor = movingBall.colorArgb != 0
                ? movingBall.colorArgb : Color.argb(245, 255, 190, 30);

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
            float combinedR = ballRadius * 2f;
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
                    out.add(new TrajectorySegment(curX, curY, contactX, contactY,
                            TrajectorySegment.Kind.OBJECT_BALL_PATH, movingColor));
                }
                out.add(new TrajectorySegment(nextBall.x, nextBall.y, nextBall.x, nextBall.y,
                        TrajectorySegment.Kind.TARGET_CONTACT,
                        nextBall.colorArgb != 0 ? nextBall.colorArgb : Color.YELLOW));

                float nx = nextBall.x - contactX;
                float ny = nextBall.y - contactY;
                float nLen = (float) Math.hypot(nx, ny);
                if (nLen < EPSILON) return;
                nx /= nLen;
                ny /= nLen;
                visited.add(nextBall);
                float nextStartX = nextBall.x + nx * (ballRadius * 1.02f);
                float nextStartY = nextBall.y + ny * (ballRadius * 1.02f);
                traceObjectBallChain(nextBall, nextStartX, nextStartY, nx, ny,
                        allBalls, minX, minY, maxX, maxY, ballRadius,
                        maxBounces, depth + 1, visited, out);
                return;
            }

            if (!Float.isFinite(tWall) || tWall <= EPSILON) return;
            float wallX = curX + dx * tWall;
            float wallY = curY + dy * tWall;
            out.add(new TrajectorySegment(curX, curY, wallX, wallY,
                    TrajectorySegment.Kind.CUSHION_REFLECTION,
                    Color.argb(235, 40, 190, 255)));
            if (bounceCount >= Math.max(0, maxBounces)) return;

            if (hitVerticalWall) dx = -dx; else dy = -dy;
            curX = wallX + dx * 1.5f;
            curY = wallY + dy * 1.5f;
            bounceCount++;
        }
    }
}
