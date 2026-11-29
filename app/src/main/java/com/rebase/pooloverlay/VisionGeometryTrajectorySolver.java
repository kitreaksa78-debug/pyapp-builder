package com.rebase.pooloverlay;

import android.graphics.Bitmap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 100% on-device Pure Java real-time vision + 2D raycast/reflection solver.
 * Scans the 6 dark pockets around the pool felt in each frame to determine exact
 * playfield bounds and screen-scaled table dimensions automatically.
 */
public final class VisionGeometryTrajectorySolver implements TrajectorySolver {
    public static final class Ball {
        public final float x;
        public final float y;
        public final float radius;
        public final boolean isCue;

        public Ball(float x, float y, float radius, boolean isCue) {
            this.x = x;
            this.y = y;
            this.radius = radius;
            this.isCue = isCue;
        }
    }

    public static final class Pocket {
        public final float x;
        public final float y;
        public final int score;

        public Pocket(float x, float y, int score) {
            this.x = x;
            this.y = y;
            this.score = score;
        }
    }

    private static final float EPSILON = 1e-4f;
    private volatile TableCalibration calibration;
    private volatile List<Pocket> lastDetectedPockets = Collections.emptyList();

    private float smoothedLeft = Float.NaN;
    private float smoothedTop = Float.NaN;
    private float smoothedRight = Float.NaN;
    private float smoothedBottom = Float.NaN;

    private float smoothedCueX = Float.NaN;
    private float smoothedCueY = Float.NaN;
    private float smoothedDirX = Float.NaN;
    private float smoothedDirY = Float.NaN;

    public VisionGeometryTrajectorySolver() {
        this(TableCalibration.honor30Preset());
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

    public List<Pocket> getLastDetectedPockets() {
        return lastDetectedPockets;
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

        // Step 1: Scan the 6 pockets + felt region to determine exact playfield bounds
        float[] liveBounds = detectBoundsFromSixPockets(frame, cal, overlayWidth, overlayHeight);
        float tableLeft = liveBounds[0] * frameW;
        float tableTop = liveBounds[1] * frameH;
        float tableRight = liveBounds[2] * frameW;
        float tableBottom = liveBounds[3] * frameH;

        TableCalibration liveCal = cal.withBounds(liveBounds[0], liveBounds[1], liveBounds[2], liveBounds[3]);
        if (liveCal.isValid()) {
            this.calibration = liveCal;
        }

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
        List<Ball> balls = detectBalls(pixels, roiW, roiH, x0, y0, feltRgb, ballRadius, stride);
        Ball rawCue = selectCueBall(balls);
        if (rawCue == null) {
            smoothedCueX = Float.NaN;
            smoothedCueY = Float.NaN;
            smoothedDirX = Float.NaN;
            smoothedDirY = Float.NaN;
            return Collections.emptyList();
        }

        if (Float.isNaN(smoothedCueX)) {
            smoothedCueX = rawCue.x;
            smoothedCueY = rawCue.y;
        } else {
            float posAlpha = 0.65f;
            smoothedCueX = smoothedCueX + posAlpha * (rawCue.x - smoothedCueX);
            smoothedCueY = smoothedCueY + posAlpha * (rawCue.y - smoothedCueY);
        }
        Ball cueBall = new Ball(smoothedCueX, smoothedCueY, rawCue.radius, true);

        float[] rawDir = detectAimDirection(pixels, roiW, roiH, x0, y0, cueBall, feltRgb, ballRadius);
        if (rawDir == null) {
            return Collections.emptyList();
        }

        if (Float.isNaN(smoothedDirX)) {
            smoothedDirX = rawDir[0];
            smoothedDirY = rawDir[1];
        } else {
            float dirAlpha = 0.60f;
            float nx = smoothedDirX + dirAlpha * (rawDir[0] - smoothedDirX);
            float ny = smoothedDirY + dirAlpha * (rawDir[1] - smoothedDirY);
            float nLen = (float) Math.hypot(nx, ny);
            if (nLen > EPSILON) {
                smoothedDirX = nx / nLen;
                smoothedDirY = ny / nLen;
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
                cal.maxBounces
        );

        if (frameSegments.isEmpty()) {
            return Collections.emptyList();
        }

        float scaleX = (float) overlayWidth / (float) frameW;
        float scaleY = (float) overlayHeight / (float) frameH;
        List<TrajectorySegment> scaled = new ArrayList<>(frameSegments.size());
        for (TrajectorySegment seg : frameSegments) {
            scaled.add(new TrajectorySegment(
                    seg.startX * scaleX,
                    seg.startY * scaleY,
                    seg.endX * scaleX,
                    seg.endY * scaleY,
                    seg.kind
            ));
        }
        return scaled;
    }

    /**
     * Scans the screen for felt and locates candidate dark pockets across the 6 zones
     * (top-left, top-mid, top-right, bottom-left, bottom-mid, bottom-right) to derive
     * accurate playfield bounds.
     */
    private float[] detectBoundsFromSixPockets(
            Bitmap frame,
            TableCalibration fallback,
            int overlayWidth,
            int overlayHeight) {
        int fw = frame.getWidth();
        int fh = frame.getHeight();
        int stepX = Math.max(4, fw / 140);
        int stepY = Math.max(4, fh / 90);

        int cols = (fw + stepX - 1) / stepX;
        int rows = (fh + stepY - 1) / stepY;
        boolean[][] feltGrid = new boolean[rows][cols];
        int feltTotal = 0;

        for (int r = 0; r < rows; r++) {
            int py = Math.min(fh - 1, r * stepY);
            for (int c = 0; c < cols; c++) {
                int px = Math.min(fw - 1, c * stepX);
                int argb = frame.getPixel(px, py);
                int red = (argb >> 16) & 0xFF;
                int green = (argb >> 8) & 0xFF;
                int blue = argb & 0xFF;

                boolean isFelt = ((blue > red + 20 && green > red + 4) || (green > red + 26 && green > blue - 10))
                        && (red + green + blue) > 115
                        && (red + green + blue) < 625;
                if (isFelt) {
                    feltGrid[r][c] = true;
                    feltTotal++;
                }
            }
        }

        boolean portrait = fh > fw;
        float fbL = portrait ? fallback.topRatio : fallback.leftRatio;
        float fbT = portrait ? fallback.leftRatio : fallback.topRatio;
        float fbR = portrait ? fallback.bottomRatio : fallback.rightRatio;
        float fbB = portrait ? fallback.rightRatio : fallback.bottomRatio;

        if (feltTotal < 35) {
            return new float[]{fbL, fbT, fbR, fbB};
        }

        // Find rough felt bounding box first to bound pocket search zones
        int minCol = cols, maxCol = -1, minRow = rows, maxRow = -1;
        for (int r = 0; r < rows; r++) {
            int rowCount = 0;
            for (int c = 0; c < cols; c++) {
                if (feltGrid[r][c]) rowCount++;
            }
            if (rowCount >= Math.max(3, cols / 10)) {
                if (r < minRow) minRow = r;
                if (r > maxRow) maxRow = r;
            }
        }
        for (int c = 0; c < cols; c++) {
            int colCount = 0;
            for (int r = 0; r < rows; r++) {
                if (feltGrid[r][c]) colCount++;
            }
            if (colCount >= Math.max(3, rows / 10)) {
                if (c < minCol) minCol = c;
                if (c > maxCol) maxCol = c;
            }
        }

        if (maxCol <= minCol || maxRow <= minRow) {
            return new float[]{fbL, fbT, fbR, fbB};
        }

        // Scan 6 pocket zones: top-left, top-mid, top-right, bottom-left, bottom-mid, bottom-right
        int[][] zoneBoxes = new int[][]{
                {minCol - 2, minRow - 2, minCol + Math.max(3, (maxCol - minCol) / 6), minRow + Math.max(3, (maxRow - minRow) / 4)},
                {((minCol + maxCol) / 2) - Math.max(3, (maxCol - minCol) / 8), minRow - 2, ((minCol + maxCol) / 2) + Math.max(3, (maxCol - minCol) / 8), minRow + Math.max(3, (maxRow - minRow) / 4)},
                {maxCol - Math.max(3, (maxCol - minCol) / 6), minRow - 2, maxCol + 2, minRow + Math.max(3, (maxRow - minRow) / 4)},
                {minCol - 2, maxRow - Math.max(3, (maxRow - minRow) / 4), minCol + Math.max(3, (maxCol - minCol) / 6), maxRow + 2},
                {((minCol + maxCol) / 2) - Math.max(3, (maxCol - minCol) / 8), maxRow - Math.max(3, (maxRow - minRow) / 4), ((minCol + maxCol) / 2) + Math.max(3, (maxCol - minCol) / 8), maxRow + 2},
                {maxCol - Math.max(3, (maxCol - minCol) / 6), maxRow - Math.max(3, (maxRow - minRow) / 4), maxCol + 2, maxRow + 2}
        };

        List<Pocket> pockets = new ArrayList<>(6);
        float scaleX = (float) overlayWidth / (float) fw;
        float scaleY = (float) overlayHeight / (float) fh;

        for (int[] zb : zoneBoxes) {
            int zc0 = Math.max(0, zb[0]);
            int zr0 = Math.max(0, zb[1]);
            int zc1 = Math.min(cols - 1, zb[2]);
            int zr1 = Math.min(rows - 1, zb[3]);

            int bestScore = 0;
            int bestPx = -1;
            int bestPy = -1;

            for (int r = zr0; r <= zr1; r++) {
                int py = Math.min(fh - 1, r * stepY);
                for (int c = zc0; c <= zc1; c++) {
                    int px = Math.min(fw - 1, c * stepX);
                    int argb = frame.getPixel(px, py);
                    int red = (argb >> 16) & 0xFF;
                    int green = (argb >> 8) & 0xFF;
                    int blue = argb & 0xFF;
                    int luma = (red + green + blue) / 3;

                    // Pockets are dark recesses adjacent to felt
                    boolean nearFelt = false;
                    for (int dr = -2; dr <= 2 && !nearFelt; dr++) {
                        int nr = r + dr;
                        if (nr < 0 || nr >= rows) continue;
                        for (int dc = -2; dc <= 2; dc++) {
                            int nc = c + dc;
                            if (nc >= 0 && nc < cols && feltGrid[nr][nc]) {
                                nearFelt = true;
                                break;
                            }
                        }
                    }

                    if (nearFelt && luma < 75) {
                        int score = 90 - luma;
                        if (score > bestScore) {
                            bestScore = score;
                            bestPx = px;
                            bestPy = py;
                        }
                    }
                }
            }

            if (bestPx >= 0 && bestPy >= 0) {
                pockets.add(new Pocket(bestPx * scaleX, bestPy * scaleY, bestScore));
            }
        }

        lastDetectedPockets = Collections.unmodifiableList(pockets);

        if (pockets.size() < 4) {
            return new float[]{fbL, fbT, fbR, fbB};
        }

        float pMinX = Float.POSITIVE_INFINITY;
        float pMaxX = Float.NEGATIVE_INFINITY;
        float pMinY = Float.POSITIVE_INFINITY;
        float pMaxY = Float.NEGATIVE_INFINITY;

        for (Pocket p : pockets) {
            float fx = p.x / Math.max(1f, scaleX);
            float fy = p.y / Math.max(1f, scaleY);
            if (fx < pMinX) pMinX = fx;
            if (fx > pMaxX) pMaxX = fx;
            if (fy < pMinY) pMinY = fy;
            if (fy > pMaxY) pMaxY = fy;
        }

        float rawL = Math.max(0.02f, Math.min(0.45f, pMinX / fw));
        float rawT = Math.max(0.02f, Math.min(0.45f, pMinY / fh));
        float rawR = Math.max(0.55f, Math.min(0.98f, pMaxX / fw));
        float rawB = Math.max(0.55f, Math.min(0.98f, pMaxY / fh));

        if ((rawR - rawL) < 0.25f || (rawB - rawT) < 0.25f) {
            return new float[]{fbL, fbT, fbR, fbB};
        }

        if (Float.isNaN(smoothedLeft)) {
            smoothedLeft = rawL;
            smoothedTop = rawT;
            smoothedRight = rawR;
            smoothedBottom = rawB;
        } else {
            float alpha = 0.55f;
            smoothedLeft = smoothedLeft + alpha * (rawL - smoothedLeft);
            smoothedTop = smoothedTop + alpha * (rawT - smoothedTop);
            smoothedRight = smoothedRight + alpha * (rawR - smoothedRight);
            smoothedBottom = smoothedBottom + alpha * (rawB - smoothedBottom);
        }

        return new float[]{smoothedLeft, smoothedTop, smoothedRight, smoothedBottom};
    }

    private static int[] estimateFeltColor(int[] pixels, int w, int h) {
        long sumR = 0L;
        long sumG = 0L;
        long sumB = 0L;
        int count = 0;

        int insetX = Math.max(6, w / 14);
        int insetY = Math.max(6, h / 14);
        int step = Math.max(2, Math.min(w, h) / 32);

        for (int x = insetX; x < w - insetX; x += step) {
            int c1 = pixels[insetY * w + x];
            int c2 = pixels[(h - 1 - insetY) * w + x];
            sumR += ((c1 >> 16) & 0xFF) + ((c2 >> 16) & 0xFF);
            sumG += ((c1 >> 8) & 0xFF) + ((c2 >> 8) & 0xFF);
            sumB += (c1 & 0xFF) + (c2 & 0xFF);
            count += 2;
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

    private static List<Ball> detectBalls(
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
                boolean isBrightWhite = maxC >= 200 && (maxC - minC) <= 55;

                int idx = gy * gridW + gx;
                if (colorDistSq > 2800 || isBrightWhite) {
                    foreground[idx] = true;
                    whiteMask[idx] = isBrightWhite;
                }
            }
        }

        boolean[] visited = new boolean[gridW * gridH];
        int[] queue = new int[gridW * gridH];
        List<Ball> detected = new ArrayList<>();

        float expectedAreaSamples = (float) (Math.PI * expectedRadius * expectedRadius) / (stride * stride);
        int minSamples = Math.max(3, Math.round(expectedAreaSamples * 0.25f));
        int maxSamples = Math.max(minSamples + 12, Math.round(expectedAreaSamples * 2.8f));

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
            float aspect = boxW / Math.max(1f, boxH);
            if (aspect < 0.60f || aspect > 1.55f) {
                continue;
            }

            float centerX = offsetX + ((float) sumX / tail) * stride;
            float centerY = offsetY + ((float) sumY / tail) * stride;
            float whiteRatio = (float) whiteCount / tail;
            boolean isCue = whiteRatio >= 0.42f;

            detected.add(new Ball(centerX, centerY, expectedRadius, isCue));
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
            float ballRadius) {
        float localCx = cueBall.x - offsetX;
        float localCy = cueBall.y - offsetY;

        float innerR = ballRadius * 1.25f;
        float outerR = ballRadius * 8.0f;
        int radialSteps = 28;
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

                if (maxC >= 190 && (maxC - minC) <= 70 && contrastSq > 3000) {
                    score += 1.0f;
                }
                validSamples++;
            }

            if (validSamples >= 6 && score > bestScore) {
                bestScore = score;
                bestAngle = theta;
            }
        }

        if (Double.isNaN(bestAngle) || bestScore < 4.0f) {
            return null;
        }

        return new float[]{(float) Math.cos(bestAngle), (float) Math.sin(bestAngle)};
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

            if (hitBall != null && tBall <= tWall) {
                float ghostX = curX + dx * tBall;
                float ghostY = curY + dy * tBall;
                segments.add(new TrajectorySegment(curX, curY, ghostX, ghostY, segKind));

                float impX = hitBall.x - ghostX;
                float impY = hitBall.y - ghostY;
                float impLen = (float) Math.hypot(impX, impY);
                if (impLen > EPSILON) {
                    float nx = impX / impLen;
                    float ny = impY / impLen;
                    segments.add(new TrajectorySegment(
                            hitBall.x,
                            hitBall.y,
                            hitBall.x + nx * (ballRadius * 10f),
                            hitBall.y + ny * (ballRadius * 10f),
                            TrajectorySegment.Kind.OBJECT_BALL_PATH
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
                                ghostX + tangX * (ballRadius * 6f),
                                ghostY + tangY * (ballRadius * 6f),
                                TrajectorySegment.Kind.CUSHION_REFLECTION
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
            segments.add(new TrajectorySegment(curX, curY, hitX, hitY, segKind));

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
