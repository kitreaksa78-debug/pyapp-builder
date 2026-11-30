package com.rebase.pooloverlay;

import android.graphics.Bitmap;
import android.graphics.Color;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 100% on-device Pure Java real-time vision + 2D raycast/reflection solver:
 * - Scales P1..P4 rail coordinates (P1: 293,122 | P2: 284,699 | P3: 1356,705 | P4: 1363,119)
 *   to the live capture frame dimensions.
 * - Detects circular cue & object balls on the table, snaps contacted ball colors to distinct
 *   pool hues, and draws matching colored trajectory lines.
 */
public final class VisionGeometryTrajectorySolver implements TrajectorySolver {
    public static final class Ball {
        public final float x;
        public final float y;
        public final float radius;
        public final boolean isCue;
        public final int colorArgb;

        public Ball(float x, float y, float radius, boolean isCue, int colorArgb) {
            this.x = x;
            this.y = y;
            this.radius = radius;
            this.isCue = isCue;
            this.colorArgb = colorArgb;
        }
    }

    private static final float EPSILON = 1e-4f;
    private volatile TableCalibration calibration;

    private float smoothedCueX = Float.NaN;
    private float smoothedCueY = Float.NaN;
    private float smoothedDirX = Float.NaN;
    private float smoothedDirY = Float.NaN;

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

    public TableCalibration getCalibration() {
        return calibration;
    }

    @Override
    public List<TrajectorySegment> solve(Bitmap frame, int overlayWidth, int overlayHeight) {
        TableCalibration cal = this.calibration;
        if (frame == null || frame.isRecycled() || overlayWidth <= 0 || overlayHeight <= 0) {
            return Collections.emptyList();
        }
        if (cal == null || !cal.isValid()) {
            return Collections.emptyList();
        }

        int frameW = frame.getWidth();
        int frameH = frame.getHeight();
        if (frameW < 64 || frameH < 64) {
            return Collections.emptyList();
        }

        float scaleX = frameW / cal.referenceWidth;
        float scaleY = frameH / cal.referenceHeight;

        float tableLeft = cal.minX(scaleX);
        float tableRight = cal.maxX(scaleX);
        float tableTop = cal.minY(scaleY);
        float tableBottom = cal.maxY(scaleY);

        float playW = tableRight - tableLeft;
        float playH = tableBottom - tableTop;
        if (playW <= 24f || playH <= 24f) {
            return Collections.emptyList();
        }

        float ballRadius = cal.ballRadiusRatio * playW;
        int stride = cal.scanStridePx;

        int x0 = Math.max(0, Math.round(tableLeft));
        int y0 = Math.max(0, Math.round(tableTop));
        int x1 = Math.min(frameW, Math.round(tableRight));
        int y1 = Math.min(frameH, Math.round(tableBottom));
        int roiW = x1 - x0;
        int roiH = y1 - y0;
        if (roiW <= 24 || roiH <= 24) {
            return Collections.emptyList();
        }

        int[] pixels = new int[roiW * roiH];
        frame.getPixels(pixels, 0, roiW, x0, y0, roiW, roiH);

        int[] feltRgb = estimateFeltColor(pixels, roiW, roiH);
        List<Ball> balls = detectPoolBallsOnly(pixels, roiW, roiH, x0, y0, feltRgb, ballRadius, stride);
        Ball rawCue = selectCueBall(balls);

        if (rawCue == null && !Float.isNaN(smoothedCueX)) {
            rawCue = new Ball(smoothedCueX, smoothedCueY, ballRadius, true, Color.argb(245, 250, 252, 255));
        }
        if (rawCue == null) {
            return Collections.emptyList();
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

        float[] rawDir = detectAimDirection(pixels, roiW, roiH, x0, y0, cueBall, feltRgb, ballRadius, balls);
        if (rawDir != null) {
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
        } else if (Float.isNaN(smoothedDirX)) {
            smoothedDirX = cueBall.x < (tableLeft + playW * 0.5f) ? 1f : -1f;
            smoothedDirY = 0f;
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
                cal.maxBounces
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
                boolean isWhite = maxC >= 180 && (maxC - minC) <= 65;

                if (distSq > 2400 || isWhite) {
                    matching++;
                }
            }
        }
        return total > 0 && ((float) matching / total) >= 0.50f;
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

        int rSearch = Math.max(2, Math.round(radius * 0.72f));
        int xStart = Math.max(0, Math.round(cx - offsetX) - rSearch);
        int xEnd = Math.min(w - 1, Math.round(cx - offsetX) + rSearch);
        int yStart = Math.max(0, Math.round(cy - offsetY) - rSearch);
        int yEnd = Math.min(h - 1, Math.round(cy - offsetY) + rSearch);

        long sumR = 0L;
        long sumG = 0L;
        long sumB = 0L;
        int samples = 0;

        int feltR = feltRgb[0];
        int feltG = feltRgb[1];
        int feltB = feltRgb[2];

        for (int py = yStart; py <= yEnd; py++) {
            int row = py * w;
            for (int px = xStart; px <= xEnd; px++) {
                int argb = pixels[row + px];
                int r = (argb >> 16) & 0xFF;
                int g = (argb >> 8) & 0xFF;
                int b = argb & 0xFF;

                int drFelt = r - feltR;
                int dgFelt = g - feltG;
                int dbFelt = b - feltB;
                int distFelt = drFelt * drFelt + dgFelt * dgFelt + dbFelt * dbFelt;

                int maxC = Math.max(r, Math.max(g, b));
                int minC = Math.min(r, Math.min(g, b));
                boolean isSpecularWhite = maxC >= 225 && (maxC - minC) <= 28;

                if (distFelt > 1800 && !isSpecularWhite) {
                    sumR += r;
                    sumG += g;
                    sumB += b;
                    samples++;
                }
            }
        }

        if (samples == 0) {
            return Color.argb(250, 255, 215, 25);
        }

        int r = (int) (sumR / samples);
        int g = (int) (sumG / samples);
        int b = (int) (sumB / samples);

        int maxC = Math.max(r, Math.max(g, b));
        int minC = Math.min(r, Math.min(g, b));
        if (maxC < 75 && (maxC - minC) < 35) {
            return Color.argb(250, 80, 85, 100);
        }

        if (r >= 175 && g >= 150 && b < 110) {
            return Color.argb(250, 255, 215, 25);
        }
        if (r >= 185 && g >= 85 && g < 155 && b < 95) {
            return Color.argb(250, 255, 130, 25);
        }
        if (r >= 165 && g < 95 && b < 95) {
            return Color.argb(250, 245, 55, 55);
        }
        if (r >= 95 && r < 170 && g < 75 && b < 80) {
            return Color.argb(250, 165, 35, 55);
        }
        if (r >= 90 && g < 105 && b >= 135) {
            return Color.argb(250, 155, 75, 255);
        }
        if (b >= 145 && r < 115 && g < 150) {
            return Color.argb(250, 45, 145, 255);
        }
        if (g >= 130 && r < 120 && b < 130) {
            return Color.argb(250, 35, 215, 95);
        }

        int boostMax = Math.max(r, Math.max(g, b));
        if (boostMax > 0 && boostMax < 200) {
            float scale = 200f / boostMax;
            r = Math.min(255, Math.round(r * scale));
            g = Math.min(255, Math.round(g * scale));
            b = Math.min(255, Math.round(b * scale));
        }
        return Color.argb(250, r, g, b);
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
        boolean[] whiteMask = new boolean[gridW * gridH];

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
                boolean isBrightWhite = maxC >= 188 && (maxC - minC) <= 58;

                int idx = gy * gridW + gx;
                if (colorDistSq > 2500 || isBrightWhite) {
                    foreground[idx] = true;
                    whiteMask[idx] = isBrightWhite;
                }
            }
        }

        boolean[] visited = new boolean[gridW * gridH];
        int[] queue = new int[gridW * gridH];
        List<Ball> detected = new ArrayList<>();

        float expectedDiameter = Math.max(4f, expectedRadius * 2f);
        float minDiamPx = expectedDiameter * 0.58f;
        float maxDiamPx = expectedDiameter * 1.55f;

        float expectedAreaSamples = (float) (Math.PI * expectedRadius * expectedRadius) / (stride * stride);
        int minSamples = Math.max(3, Math.round(expectedAreaSamples * 0.30f));
        int maxSamples = Math.max(minSamples + 10, Math.round(expectedAreaSamples * 2.15f));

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
                if (whiteMask[cur]) {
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
            if (aspect < 0.68f || aspect > 1.45f) {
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
            boolean isCue = whiteRatio >= 0.42f;
            int colorArgb = sampleBallDominantColor(
                    pixels, w, h, offsetX, offsetY, centerX, centerY, expectedRadius, feltRgb, isCue
            );

            detected.add(new Ball(centerX, centerY, expectedRadius, isCue, colorArgb));
        }

        return detected;
    }

    private static Ball selectCueBall(List<Ball> balls) {
        for (Ball b : balls) {
            if (b.isCue) {
                return b;
            }
        }
        return null;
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
        float localCx = cueBall.x - offsetX;
        float localCy = cueBall.y - offsetY;

        float innerR = ballRadius * 1.15f;
        float outerR = ballRadius * 10.0f;
        int radialSteps = 32;
        int angleBins = 720;

        float bestScore = 0f;
        double bestAngle = Double.NaN;

        for (int i = 0; i < angleBins; i++) {
            double theta = (2.0 * Math.PI * i) / angleBins;
            float cos = (float) Math.cos(theta);
            float sin = (float) Math.sin(theta);

            float score = 0f;
            int validSamples = 0;
            for (int s = 0; s < radialSteps; s++) {
                float t = (float) s / (radialSteps - 1);
                float r = innerR + t * (outerR - innerR);
                int px = Math.round(localCx + cos * r);
                int py = Math.round(localCy + sin * r);
                if (px < 0 || px >= w || py < 0 || py >= h) {
                    break;
                }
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

                if ((maxC >= 175 && (maxC - minC) <= 80 && contrastSq > 2200) || contrastSq > 6500) {
                    score += 1.0f;
                }
                validSamples++;
            }

            if (validSamples >= 5 && score > bestScore) {
                bestScore = score;
                bestAngle = theta;
            }
        }

        if (!Double.isNaN(bestAngle) && bestScore >= 2.5f) {
            return new float[]{(float) Math.cos(bestAngle), (float) Math.sin(bestAngle)};
        }

        Ball nearest = null;
        float bestDistSq = Float.POSITIVE_INFINITY;
        for (Ball b : balls) {
            if (b == cueBall || b.isCue) continue;
            float dx = b.x - cueBall.x;
            float dy = b.y - cueBall.y;
            float dSq = dx * dx + dy * dy;
            if (dSq > 16f && dSq < bestDistSq) {
                bestDistSq = dSq;
                nearest = b;
            }
        }
        if (nearest != null) {
            float dx = nearest.x - cueBall.x;
            float dy = nearest.y - cueBall.y;
            float len = (float) Math.hypot(dx, dy);
            if (len > EPSILON) {
                return new float[]{dx / len, dy / len};
            }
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
                    segments.add(new TrajectorySegment(
                            hitBall.x,
                            hitBall.y,
                            hitBall.x + nx * (ballRadius * 16f),
                            hitBall.y + ny * (ballRadius * 16f),
                            TrajectorySegment.Kind.OBJECT_BALL_PATH,
                            contactedBallColor
                    ));

                    float dot = dx * nx + dy * ny;
                    float tangX = dx - dot * nx;
                    float tangY = dy - dot * ny;
                    float tangLen = (float) Math.hypot(tangX, tangY);
                    if (tangLen > EPSILON) {
                        tangX /= tangLen;
                        tangY /= tangLen;
                        segments.add(new TrajectorySegment(
                                ghostX,
                                ghostY,
                                ghostX + tangX * (ballRadius * 10f),
                                ghostY + tangY * (ballRadius * 10f),
                                TrajectorySegment.Kind.CUSHION_REFLECTION,
                                contactedBallColor
                        ));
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
}
