package com.rebase.pooloverlay;

import android.graphics.Bitmap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 100% on-device Pure Java vision + 2D raycast/reflection solver (no API or network calls).
 * Automatically runs even when the Floating Mod Menu is minimized or untouched.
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

    private static final float EPSILON = 1e-4f;
    private volatile TableCalibration calibration;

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

        boolean portrait = frameH > frameW;
        float tableLeft = (portrait ? cal.topRatio : cal.leftRatio) * frameW;
        float tableTop = (portrait ? cal.leftRatio : cal.topRatio) * frameH;
        float tableRight = (portrait ? cal.bottomRatio : cal.rightRatio) * frameW;
        float tableBottom = (portrait ? cal.rightRatio : cal.bottomRatio) * frameH;
        float playW = tableRight - tableLeft;
        float playH = tableBottom - tableTop;
        if (playW <= 20f || playH <= 20f) {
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
        if (roiW <= 20 || roiH <= 20) {
            return Collections.emptyList();
        }

        int[] pixels = new int[roiW * roiH];
        frame.getPixels(pixels, 0, roiW, x0, y0, roiW, roiH);

        int[] feltRgb = estimateFeltColor(pixels, roiW, roiH);
        List<Ball> balls = detectBalls(pixels, roiW, roiH, x0, y0, feltRgb, ballRadius, stride);
        Ball cueBall = selectCueBall(balls);
        if (cueBall == null) {
            return Collections.emptyList();
        }

        float[] aimDir = detectAimDirection(pixels, roiW, roiH, x0, y0, cueBall, feltRgb, ballRadius);
        if (aimDir == null) {
            return Collections.emptyList();
        }

        List<TrajectorySegment> frameSegments = traceTrajectory(
                cueBall,
                aimDir[0],
                aimDir[1],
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

    private static int[] estimateFeltColor(int[] pixels, int w, int h) {
        long sumR = 0L;
        long sumG = 0L;
        long sumB = 0L;
        int count = 0;

        int insetX = Math.max(6, w / 16);
        int insetY = Math.max(6, h / 16);
        int step = Math.max(2, Math.min(w, h) / 36);

        for (int x = insetX; x < w - insetX; x += step) {
            int c1 = pixels[insetY * w + x];
            int c2 = pixels[(h - 1 - insetY) * w + x];
            sumR += ((c1 >> 16) & 0xFF) + ((c2 >> 16) & 0xFF);
            sumG += ((c1 >> 8) & 0xFF) + ((c2 >> 8) & 0xFF);
            sumB += (c1 & 0xFF) + (c2 & 0xFF);
            count += 2;
        }

        if (count == 0) {
            return new int[]{24, 110, 68};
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
                if (colorDistSq > 3000 || isBrightWhite) {
                    foreground[idx] = true;
                    whiteMask[idx] = isBrightWhite;
                }
            }
        }

        boolean[] visited = new boolean[gridW * gridH];
        int[] queue = new int[gridW * gridH];
        List<Ball> detected = new ArrayList<>();

        float expectedAreaSamples = (float) (Math.PI * expectedRadius * expectedRadius) / (stride * stride);
        int minSamples = Math.max(3, Math.round(expectedAreaSamples * 0.28f));
        int maxSamples = Math.max(minSamples + 12, Math.round(expectedAreaSamples * 2.6f));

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
        float outerR = ballRadius * 7.5f;
        int radialSteps = 26;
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

                if (maxC >= 195 && (maxC - minC) <= 65 && contrastSq > 3500) {
                    score += 1.0f;
                }
                validSamples++;
            }

            if (validSamples >= 6 && score > bestScore) {
                bestScore = score;
                bestAngle = theta;
            }
        }

        if (Double.isNaN(bestAngle) || bestScore < 4.5f) {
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
