/**
 * aim 8pallpool — Clean Geometric Trajectory Robot Overlay
 * Auto-detects table felt bounds, separates cue ball from thin white aiming line
 * via interior-density filtering, detects line-to-ball contact (#aim-8ballpool-contact),
 * and renders full geometric trajectories (White cue, Yellow ball 1, Red ball 2).
 */
(function () {
    'use strict';

    const STORAGE_KEY = 'aim_8pallpool_config_v3';
    const LOGICAL_W = 900;
    const LOGICAL_H = 600;

    const DEFAULT_CONFIG = {
        enabled: true,
        maxBounces: 2,
        ballRadius: 10,
        table: {
            left: 114,
            top: 148,
            right: 772,
            bottom: 486
        },
        pillPos: { x: 720, y: 6 }
    };

    function loadConfig() {
        try {
            const raw = localStorage.getItem(STORAGE_KEY);
            if (!raw) return JSON.parse(JSON.stringify(DEFAULT_CONFIG));
            const parsed = JSON.parse(raw);
            return {
                enabled: parsed.enabled !== undefined ? parsed.enabled : DEFAULT_CONFIG.enabled,
                maxBounces: parsed.maxBounces || DEFAULT_CONFIG.maxBounces,
                ballRadius: parsed.ballRadius || DEFAULT_CONFIG.ballRadius,
                table: Object.assign({}, DEFAULT_CONFIG.table, parsed.table || {}),
                pillPos: Object.assign({}, DEFAULT_CONFIG.pillPos, parsed.pillPos || {})
            };
        } catch (e) {
            return JSON.parse(JSON.stringify(DEFAULT_CONFIG));
        }
    }

    function saveConfig(cfg) {
        try {
            localStorage.setItem(STORAGE_KEY, JSON.stringify(cfg));
        } catch (e) {}
    }

    // Hook getContext early so WebGL canvas keeps its drawing buffer readable silently
    const origGetContext = HTMLCanvasElement.prototype.getContext;
    HTMLCanvasElement.prototype.getContext = function (type, attrs) {
        if (this && this.id === 'engine' && (type === 'webgl' || type === 'webgl2' || type === 'experimental-webgl')) {
            const nextAttrs = Object.assign({}, attrs || {}, { preserveDrawingBuffer: true });
            return origGetContext.call(this, type, nextAttrs);
        }
        return origGetContext.call(this, type, attrs);
    };

    const config = loadConfig();
    let overlayCanvas = null;
    let overlayCtx = null;
    let contactMarkerEl = null;
    let statusDotEl = null;
    let sampleCanvas = null;
    let sampleCtx = null;
    let engineCanvas = null;

    let isAiming = false;
    let lastPointer = null;
    let activeCueBall = null;
    let activeAimDir = null;
    let cachedBalls = [];
    let rafPending = false;
    let lastSampleTime = 0;
    let calibratingMode = false;
    let manualCalibrated = false;
    let calibStart = null;
    let calibCurrent = null;

    function clientToLogical(clientX, clientY) {
        const wrapper = document.getElementById('game-wrapper');
        if (!wrapper) return { x: clientX, y: clientY };
        const rect = wrapper.getBoundingClientRect();
        if (!rect.width || !rect.height) return { x: clientX, y: clientY };
        return {
            x: ((clientX - rect.left) / rect.width) * LOGICAL_W,
            y: ((clientY - rect.top) / rect.height) * LOGICAL_H
        };
    }

    function isInsideTable(x, y, margin = 0) {
        const t = config.table;
        return x >= t.left - margin && x <= t.right + margin && y >= t.top - margin && y <= t.bottom + margin;
    }

    function colorDistSq(r1, g1, b1, r2, g2, b2) {
        const dr = r1 - r2;
        const dg = g1 - g2;
        const db = b1 - b2;
        return dr * dr + dg * dg + db * db;
    }

    function isNearPocket(x, y) {
        const t = config.table;
        const midX = (t.left + t.right) / 2;
        const pr = config.ballRadius * 2.0;
        const pockets = [
            [t.left, t.top],
            [midX, t.top],
            [t.right, t.top],
            [t.left, t.bottom],
            [midX, t.bottom],
            [t.right, t.bottom]
        ];
        for (let i = 0; i < pockets.length; i++) {
            const dx = x - pockets[i][0];
            const dy = y - pockets[i][1];
            if (dx * dx + dy * dy <= pr * pr) return true;
        }
        return false;
    }

    /**
     * Automatically detects the playable inner felt bounds from the center of the table
     * unless the user manually calibrated custom bounds.
     */
    function autoDetectTableBounds(fullData, fr, fg, fb) {
        if (manualCalibrated) return;
        const midX = 443;
        const midY = 317;
        const feltThresh = 2200;

        // Scan left/right along midY (avoiding center spot)
        let left = DEFAULT_CONFIG.table.left;
        let right = DEFAULT_CONFIG.table.right;
        let top = DEFAULT_CONFIG.table.top;
        let bottom = DEFAULT_CONFIG.table.bottom;

        // Scan left from midX
        let miss = 0;
        for (let x = midX; x >= 60; x -= 2) {
            const idx = (midY * LOGICAL_W + x) * 4;
            if (colorDistSq(fullData[idx], fullData[idx + 1], fullData[idx + 2], fr, fg, fb) > feltThresh) {
                miss++;
                if (miss >= 5) { left = x + 10; break; }
            } else {
                miss = 0;
            }
        }
        // Scan right from midX
        miss = 0;
        for (let x = midX; x <= 840; x += 2) {
            const idx = (midY * LOGICAL_W + x) * 4;
            if (colorDistSq(fullData[idx], fullData[idx + 1], fullData[idx + 2], fr, fg, fb) > feltThresh) {
                miss++;
                if (miss >= 5) { right = x - 10; break; }
            } else {
                miss = 0;
            }
        }
        // Scan up from midY
        miss = 0;
        for (let y = midY; y >= 80; y -= 2) {
            const idx = (y * LOGICAL_W + midX) * 4;
            if (colorDistSq(fullData[idx], fullData[idx + 1], fullData[idx + 2], fr, fg, fb) > feltThresh) {
                miss++;
                if (miss >= 5) { top = y + 10; break; }
            } else {
                miss = 0;
            }
        }
        // Scan down from midY
        miss = 0;
        for (let y = midY; y <= 550; y += 2) {
            const idx = (y * LOGICAL_W + midX) * 4;
            if (colorDistSq(fullData[idx], fullData[idx + 1], fullData[idx + 2], fr, fg, fb) > feltThresh) {
                miss++;
                if (miss >= 5) { bottom = y - 10; break; }
            } else {
                miss = 0;
            }
        }

        const w = right - left;
        const h = bottom - top;
        if (w > 500 && w < 750 && h > 250 && h < 420) {
            config.table = { left, top, right, bottom };
        }
    }

    function analyzeTableFrame() {
        if (!engineCanvas || !engineCanvas.width || !engineCanvas.height) return;

        if (!sampleCanvas) {
            sampleCanvas = document.createElement('canvas');
            sampleCanvas.width = LOGICAL_W;
            sampleCanvas.height = LOGICAL_H;
            sampleCtx = sampleCanvas.getContext('2d', { willReadFrequently: true });
        }

        try {
            sampleCtx.drawImage(engineCanvas, 0, 0, LOGICAL_W, LOGICAL_H);
            const fullData = sampleCtx.getImageData(0, 0, LOGICAL_W, LOGICAL_H).data;

            // 1. Estimate dominant felt color in central play zone
            const rBins = new Int32Array(16);
            const gBins = new Int32Array(16);
            const bBins = new Int32Array(16);
            const rSum = new Int32Array(16);
            const gSum = new Int32Array(16);
            const bSum = new Int32Array(16);

            for (let py = 180; py < 450; py += 6) {
                for (let px = 160; px < 720; px += 6) {
                    const idx = (py * LOGICAL_W + px) * 4;
                    const r = fullData[idx];
                    const g = fullData[idx + 1];
                    const b = fullData[idx + 2];
                    const maxC = Math.max(r, g, b);
                    const minC = Math.min(r, g, b);
                    if (minC > 195 || maxC < 20) continue;
                    const rb = r >> 4;
                    const gb = g >> 4;
                    const bb = b >> 4;
                    rBins[rb]++; gBins[gb]++; bBins[bb]++;
                    rSum[rb] += r; gSum[gb] += g; bSum[bb] += b;
                }
            }

            let bestR = 0, bestG = 0, bestB = 0;
            for (let i = 0; i < 16; i++) {
                if (rBins[i] > rBins[bestR]) bestR = i;
                if (gBins[i] > gBins[bestG]) bestG = i;
                if (bBins[i] > bBins[bestB]) bestB = i;
            }
            const fr = rBins[bestR] ? Math.round(rSum[bestR] / rBins[bestR]) : 35;
            const fg = gBins[bestG] ? Math.round(gSum[bestG] / gBins[bestG]) : 115;
            const fb = bBins[bestB] ? Math.round(bSum[bestB] / bBins[bestB]) : 155;

            autoDetectTableBounds(fullData, fr, fg, fb);

            const t = config.table;
            const x0 = Math.max(0, Math.floor(t.left));
            const y0 = Math.max(0, Math.floor(t.top));
            const x1 = Math.min(LOGICAL_W - 1, Math.ceil(t.right));
            const y1 = Math.min(LOGICAL_H - 1, Math.ceil(t.bottom));
            const w = x1 - x0;
            const h = y1 - y0;
            if (w <= 20 || h <= 20) return;

            // 2. Collect white aiming-line pixels (2px step) & build dense-ball masks (3px step)
            const whitePts = [];
            const isWhiteAt = (lx, ly) => {
                const idx = (ly * LOGICAL_W + lx) * 4;
                const r = fullData[idx];
                const g = fullData[idx + 1];
                const b = fullData[idx + 2];
                return r > 205 && g > 205 && b > 205 && (Math.max(r, g, b) - Math.min(r, g, b) < 38);
            };

            for (let ly = y0; ly < y1; ly += 2) {
                for (let lx = x0; lx < x1; lx += 2) {
                    if (isNearPocket(lx, ly)) continue;
                    if (isWhiteAt(lx, ly)) {
                        whitePts.push({ x: lx, y: ly });
                    }
                }
            }

            const gridStep = 3;
            const gw = Math.ceil(w / gridStep);
            const gh = Math.ceil(h / gridStep);
            const whiteCoreMask = new Uint8Array(gw * gh); // Dense white core (cue ball only, excludes thin line!)
            const objMask = new Uint8Array(gw * gh);       // Non-felt, non-white pixels (colored object balls)

            for (let gy = 0; gy < gh; gy++) {
                const ly = y0 + gy * gridStep;
                for (let gx = 0; gx < gw; gx++) {
                    const lx = x0 + gx * gridStep;
                    if (isNearPocket(lx, ly)) continue;

                    if (isWhiteAt(lx, ly)) {
                        // Interior density check in a 5x5 neighborhood (±4px):
                        // A cue ball interior is solidly white (>= 9 of 13 sampled points),
                        // whereas a 2px aiming line is thin and fails this check!
                        let whiteNeighbors = 0;
                        for (let dy = -4; dy <= 4; dy += 2) {
                            for (let dx = -4; dx <= 4; dx += 2) {
                                const nx = lx + dx;
                                const ny = ly + dy;
                                if (nx >= x0 && nx < x1 && ny >= y0 && ny < y1 && isWhiteAt(nx, ny)) {
                                    whiteNeighbors++;
                                }
                            }
                        }
                        if (whiteNeighbors >= 14) {
                            whiteCoreMask[gy * gw + gx] = 1;
                        }
                    } else {
                        const idx = (ly * LOGICAL_W + lx) * 4;
                        if (colorDistSq(fullData[idx], fullData[idx + 1], fullData[idx + 2], fr, fg, fb) > 1100) {
                            objMask[gy * gw + gx] = 1;
                        }
                    }
                }
            }

            // 3. Cluster dense white cores to find the exact cue ball
            function clusterMask(maskArr, minPts, maxPts, isWhiteCluster) {
                const visited = new Uint8Array(gw * gh);
                const found = [];
                for (let gy = 0; gy < gh; gy++) {
                    for (let gx = 0; gx < gw; gx++) {
                        const startIdx = gy * gw + gx;
                        if (!maskArr[startIdx] || visited[startIdx]) continue;

                        const queue = [startIdx];
                        visited[startIdx] = 1;
                        let sumX = 0, sumY = 0, count = 0;
                        let minGX = gx, maxGX = gx, minGY = gy, maxGY = gy;

                        for (let head = 0; head < queue.length; head++) {
                            const cur = queue[head];
                            const cx = cur % gw;
                            const cy = (cur - cx) / gw;
                            sumX += x0 + cx * gridStep;
                            sumY += y0 + cy * gridStep;
                            count++;
                            if (cx < minGX) minGX = cx;
                            if (cx > maxGX) maxGX = cx;
                            if (cy < minGY) minGY = cy;
                            if (cy > maxGY) maxGY = cy;

                            const nbs = [cur - 1, cur + 1, cur - gw, cur + gw];
                            for (let k = 0; k < 4; k++) {
                                const nb = nbs[k];
                                if (nb >= 0 && nb < gw * gh && !visited[nb] && maskArr[nb]) {
                                    const nbx = nb % gw;
                                    if (Math.abs(nbx - cx) <= 1) {
                                        visited[nb] = 1;
                                        queue.push(nb);
                                    }
                                }
                            }
                        }

                        const spanW = (maxGX - minGX + 1) * gridStep;
                        const spanH = (maxGY - minGY + 1) * gridStep;
                        const expectedD = config.ballRadius * 2;
                        if (
                            count >= minPts &&
                            count <= maxPts &&
                            spanW <= expectedD * 2.1 &&
                            spanH <= expectedD * 2.1
                        ) {
                            found.push({
                                x: sumX / count,
                                y: sumY / count,
                                isWhite: isWhiteCluster,
                                score: count
                            });
                        }
                    }
                }
                return found;
            }

            const cueCandidates = clusterMask(whiteCoreMask, 4, 80, true);
            const objCandidates = clusterMask(objMask, 5, 110, false);

            let bestCue = null;
            for (let i = 0; i < cueCandidates.length; i++) {
                if (!bestCue || cueCandidates[i].score > bestCue.score) {
                    bestCue = cueCandidates[i];
                }
            }
            if (bestCue) {
                activeCueBall = { x: bestCue.x, y: bestCue.y };
            }

            cachedBalls = objCandidates;

            // 4. Recognize the white aiming line from the cue ball
            if (activeCueBall && whitePts.length > 8) {
                const dir = detectWhiteLineDirection(activeCueBall, whitePts);
                if (dir) {
                    activeAimDir = dir;
                }
            }
        } catch (err) {
            // Silent fallback
        }
    }

    function detectWhiteLineDirection(cueBall, whitePts) {
        const minD = config.ballRadius * 1.6;
        const maxD = 520;
        const BINS = 360;
        const votes = new Float32Array(BINS);

        for (let i = 0; i < whitePts.length; i++) {
            const dx = whitePts[i].x - cueBall.x;
            const dy = whitePts[i].y - cueBall.y;
            const d2 = dx * dx + dy * dy;
            if (d2 < minD * minD || d2 > maxD * maxD) continue;
            const d = Math.sqrt(d2);
            let deg = Math.atan2(dy, dx) * (180 / Math.PI);
            if (deg < 0) deg += 360;
            const bin = Math.floor(deg) % BINS;
            votes[bin] += 1 + Math.min(d / 160, 1.5);
        }

        let bestBin = -1;
        let bestScore = 0;
        for (let b = 0; b < BINS; b++) {
            const score = votes[(b - 1 + BINS) % BINS] * 0.5 + votes[b] + votes[(b + 1) % BINS] * 0.5;
            if (score > bestScore) {
                bestScore = score;
                bestBin = b;
            }
        }

        if (bestBin === -1 || bestScore < 6) return null;

        let sx = 0, sy = 0;
        const bestRad = (bestBin * Math.PI) / 180;
        const cosB = Math.cos(bestRad);
        const sinB = Math.sin(bestRad);

        for (let i = 0; i < whitePts.length; i++) {
            const dx = whitePts[i].x - cueBall.x;
            const dy = whitePts[i].y - cueBall.y;
            const d2 = dx * dx + dy * dy;
            if (d2 < minD * minD || d2 > maxD * maxD) continue;
            const d = Math.sqrt(d2);
            const ux = dx / d;
            const uy = dy / d;
            if (ux * cosB + uy * sinB > 0.992) {
                sx += ux;
                sy += uy;
            }
        }

        const mag = Math.hypot(sx, sy);
        if (mag < 1e-4) return null;
        return { dx: sx / mag, dy: sy / mag };
    }

    function raycastBall(ox, oy, dx, dy, bx, by, R) {
        const fx = ox - bx;
        const fy = oy - by;
        const sumR = 2 * R;
        const b = 2 * (fx * dx + fy * dy);
        const c = fx * fx + fy * fy - sumR * sumR;
        const disc = b * b - 4 * c;
        if (disc < 0) return null;
        const t = (-b - Math.sqrt(disc)) / 2;
        if (t <= 0.5) return null;
        return t;
    }

    function raycastCushion(ox, oy, dx, dy, R) {
        const t = config.table;
        const minX = t.left + R;
        const maxX = t.right - R;
        const minY = t.top + R;
        const maxY = t.bottom - R;

        let bestT = Infinity;
        let hitAxis = null;

        if (dx > 1e-6) {
            const tx = (maxX - ox) / dx;
            if (tx > 0.1 && tx < bestT) { bestT = tx; hitAxis = 'x'; }
        } else if (dx < -1e-6) {
            const tx = (minX - ox) / dx;
            if (tx > 0.1 && tx < bestT) { bestT = tx; hitAxis = 'x'; }
        }

        if (dy > 1e-6) {
            const ty = (maxY - oy) / dy;
            if (ty > 0.1 && ty < bestT) { bestT = ty; hitAxis = 'y'; }
        } else if (dy < -1e-6) {
            const ty = (minY - oy) / dy;
            if (ty > 0.1 && ty < bestT) { bestT = ty; hitAxis = 'y'; }
        }

        if (!isFinite(bestT)) return null;
        return { t: bestT, axis: hitAxis, x: ox + dx * bestT, y: oy + dy * bestT };
    }

    function traceGeometricPath(ox, oy, dx, dy, balls, ignoreSet, maxBounces) {
        const R = config.ballRadius;
        const segments = [];
        let cx = ox, cy = oy, cdx = dx, cdy = dy;
        let hitBall = null;

        for (let step = 0; step <= maxBounces; step++) {
            const cushion = raycastCushion(cx, cy, cdx, cdy, R);
            let nearestT = cushion ? cushion.t : Infinity;
            let nearestBallIdx = -1;

            for (let i = 0; i < balls.length; i++) {
                if (ignoreSet.has(i)) continue;
                const t = raycastBall(cx, cy, cdx, cdy, balls[i].x, balls[i].y, R);
                if (t !== null && t < nearestT) {
                    nearestT = t;
                    nearestBallIdx = i;
                }
            }

            if (nearestBallIdx !== -1) {
                const gx = cx + cdx * nearestT;
                const gy = cy + cdy * nearestT;
                segments.push({ x1: cx, y1: cy, x2: gx, y2: gy });
                hitBall = {
                    index: nearestBallIdx,
                    ball: balls[nearestBallIdx],
                    ghostX: gx,
                    ghostY: gy,
                    inDx: cdx,
                    inDy: cdy
                };
                break;
            }

            if (cushion) {
                segments.push({ x1: cx, y1: cy, x2: cushion.x, y2: cushion.y });
                cx = cushion.x;
                cy = cushion.y;
                if (cushion.axis === 'x') cdx = -cdx;
                else cdy = -cdy;
            } else {
                break;
            }
        }

        return { segments, hitBall };
    }

    function drawPathSegments(ctx, segments, color, width, dashed = false) {
        if (!segments.length) return;
        ctx.save();
        ctx.strokeStyle = color;
        ctx.lineWidth = width;
        ctx.lineCap = 'round';
        ctx.lineJoin = 'round';
        ctx.shadowColor = 'rgba(0, 0, 0, 0.75)';
        ctx.shadowBlur = 2;
        if (dashed) ctx.setLineDash([4, 4]);
        ctx.beginPath();
        for (let i = 0; i < segments.length; i++) {
            ctx.moveTo(segments[i].x1, segments[i].y1);
            ctx.lineTo(segments[i].x2, segments[i].y2);
        }
        ctx.stroke();
        ctx.restore();
    }

    function setContactState(hasContact) {
        if (contactMarkerEl) {
            contactMarkerEl.setAttribute('data-contact', hasContact ? '1' : '0');
        }
        if (statusDotEl) {
            if (!config.enabled) {
                statusDotEl.style.background = '#757575';
            } else if (hasContact) {
                statusDotEl.style.background = '#FFD600'; // Yellow glow when white line touches a ball
            } else {
                statusDotEl.style.background = '#00E676';
            }
        }
    }

    function renderOverlay() {
        rafPending = false;
        if (!overlayCtx || !overlayCanvas) return;

        overlayCtx.clearRect(0, 0, LOGICAL_W, LOGICAL_H);

        if (calibratingMode && calibStart && calibCurrent) {
            const x = Math.min(calibStart.x, calibCurrent.x);
            const y = Math.min(calibStart.y, calibCurrent.y);
            const w = Math.abs(calibCurrent.x - calibStart.x);
            const h = Math.abs(calibCurrent.y - calibStart.y);
            overlayCtx.save();
            overlayCtx.strokeStyle = '#00E5FF';
            overlayCtx.lineWidth = 1.5;
            overlayCtx.setLineDash([5, 4]);
            overlayCtx.strokeRect(x, y, w, h);
            overlayCtx.restore();
            return;
        }

        if (!config.enabled) {
            setContactState(false);
            return;
        }

        let cue = activeCueBall;
        let dir = activeAimDir;

        if (!dir && cue && lastPointer && isAiming) {
            const dx = lastPointer.x - cue.x;
            const dy = lastPointer.y - cue.y;
            const mag = Math.hypot(dx, dy);
            if (mag > 4) dir = { dx: dx / mag, dy: dy / mag };
        }

        if (!cue || !dir) {
            setContactState(false);
            return;
        }

        const R = config.ballRadius;
        const balls = cachedBalls;
        const ignore = new Set();

        for (let i = 0; i < balls.length; i++) {
            if (Math.hypot(balls[i].x - cue.x, balls[i].y - cue.y) < R * 1.15) {
                ignore.add(i);
            }
        }

        // 1. Cue ball full geometric path (White)
        const cueTrace = traceGeometricPath(cue.x, cue.y, dir.dx, dir.dy, balls, ignore, config.maxBounces);
        drawPathSegments(overlayCtx, cueTrace.segments, '#FFFFFF', 1.6, false);

        if (cueTrace.hitBall) {
            setContactState(true);
            const hit1 = cueTrace.hitBall;
            const nx = hit1.ball.x - hit1.ghostX;
            const ny = hit1.ball.y - hit1.ghostY;
            const nMag = Math.hypot(nx, ny) || 1;
            const ux = nx / nMag;
            const uy = ny / nMag;

            // Ghost ball & contact point
            overlayCtx.save();
            overlayCtx.strokeStyle = 'rgba(255, 255, 255, 0.9)';
            overlayCtx.lineWidth = 1.3;
            overlayCtx.beginPath();
            overlayCtx.arc(hit1.ghostX, hit1.ghostY, R, 0, Math.PI * 2);
            overlayCtx.stroke();

            overlayCtx.fillStyle = '#00E5FF';
            overlayCtx.beginPath();
            overlayCtx.arc(hit1.ghostX + ux * R, hit1.ghostY + uy * R, 2.3, 0, Math.PI * 2);
            overlayCtx.fill();
            overlayCtx.restore();

            // Cue ball post-impact 90-degree tangent deflection (thin dashed white)
            const dot = hit1.inDx * ux + hit1.inDy * uy;
            let tx = hit1.inDx - dot * ux;
            let ty = hit1.inDy - dot * uy;
            const tMag = Math.hypot(tx, ty);
            if (tMag > 0.05) {
                tx /= tMag;
                ty /= tMag;
                const tangentTrace = traceGeometricPath(hit1.ghostX, hit1.ghostY, tx, ty, balls, ignore, 0);
                drawPathSegments(overlayCtx, tangentTrace.segments, 'rgba(255, 255, 255, 0.65)', 1.2, true);
            }

            // 2. 1st Object Ball full geometric path (Yellow)
            ignore.add(hit1.index);
            const ball1Trace = traceGeometricPath(hit1.ball.x, hit1.ball.y, ux, uy, balls, ignore, 1);
            drawPathSegments(overlayCtx, ball1Trace.segments, '#FFD600', 1.7, false);

            // 3. 2nd Combo Ball full geometric path (Red)
            if (ball1Trace.hitBall) {
                const hit2 = ball1Trace.hitBall;
                const n2x = hit2.ball.x - hit2.ghostX;
                const n2y = hit2.ball.y - hit2.ghostY;
                const n2Mag = Math.hypot(n2x, n2y) || 1;
                const u2x = n2x / n2Mag;
                const u2y = n2y / n2Mag;

                overlayCtx.save();
                overlayCtx.strokeStyle = 'rgba(255, 214, 0, 0.85)';
                overlayCtx.lineWidth = 1.2;
                overlayCtx.beginPath();
                overlayCtx.arc(hit2.ghostX, hit2.ghostY, R, 0, Math.PI * 2);
                overlayCtx.stroke();
                overlayCtx.restore();

                ignore.add(hit2.index);
                const ball2Trace = traceGeometricPath(hit2.ball.x, hit2.ball.y, u2x, u2y, balls, ignore, 1);
                drawPathSegments(overlayCtx, ball2Trace.segments, '#FF3B30', 1.7, false);
            }
        } else {
            setContactState(false);
        }
    }

    function scheduleUpdate(forceSample = false) {
        const now = performance.now();
        if (config.enabled && !calibratingMode && (forceSample || now - lastSampleTime > 40)) {
            lastSampleTime = now;
            analyzeTableFrame();
        }
        if (!rafPending) {
            rafPending = true;
            requestAnimationFrame(renderOverlay);
        }
    }

    function setupUI() {
        const wrapper = document.getElementById('game-wrapper');
        if (!wrapper) return;

        overlayCanvas = document.createElement('canvas');
        overlayCanvas.id = 'aim-8ballpool-overlay';
        overlayCanvas.width = LOGICAL_W;
        overlayCanvas.height = LOGICAL_H;
        overlayCanvas.style.cssText = 'position:absolute;top:0;left:0;width:900px;height:600px;pointer-events:none;z-index:5000;';
        wrapper.appendChild(overlayCanvas);
        overlayCtx = overlayCanvas.getContext('2d');

        // Dedicated ID node tracking white-line-to-ball contact state
        contactMarkerEl = document.createElement('div');
        contactMarkerEl.id = 'aim-8ballpool-contact';
        contactMarkerEl.setAttribute('data-contact', '0');
        contactMarkerEl.style.display = 'none';
        wrapper.appendChild(contactMarkerEl);

        engineCanvas = document.getElementById('engine');

        const pill = document.createElement('div');
        pill.id = 'aim-robot-pill';
        pill.style.cssText = [
            'position:absolute',
            `left:${config.pillPos.x}px`,
            `top:${config.pillPos.y}px`,
            'z-index:10001',
            'display:flex',
            'align-items:center',
            'gap:6px',
            'padding:4px 9px',
            'border-radius:999px',
            'background:rgba(15,18,24,0.82)',
            'border:1px solid rgba(255,255,255,0.2)',
            'color:#fff',
            'font-family:system-ui,-apple-system,sans-serif',
            'font-size:11px',
            'font-weight:600',
            'cursor:pointer',
            'user-select:none',
            'backdrop-filter:blur(6px)',
            'box-shadow:0 2px 8px rgba(0,0,0,0.4)'
        ].join(';');

        statusDotEl = document.createElement('span');
        statusDotEl.id = 'aim-8ballpool-status-dot';
        statusDotEl.style.cssText = `width:7px;height:7px;border-radius:50%;background:${config.enabled ? '#00E676' : '#757575'};display:inline-block;transition:background 0.12s;`;

        const label = document.createElement('span');
        label.textContent = 'aim 8pallpool';

        const bounceBtn = document.createElement('button');
        bounceBtn.title = 'Cushion Bounces';
        bounceBtn.textContent = `${config.maxBounces}B`;
        bounceBtn.style.cssText = 'background:rgba(255,255,255,0.14);border:none;color:#FFD600;border-radius:6px;padding:1px 5px;font-size:10px;cursor:pointer;';

        const calibBtn = document.createElement('button');
        calibBtn.title = 'Calibrate Table Area';
        calibBtn.textContent = '⊞';
        calibBtn.style.cssText = 'background:rgba(255,255,255,0.14);border:none;color:#00E5FF;border-radius:6px;padding:1px 5px;font-size:10px;cursor:pointer;';

        pill.appendChild(statusDotEl);
        pill.appendChild(label);
        pill.appendChild(bounceBtn);
        pill.appendChild(calibBtn);
        wrapper.appendChild(pill);

        label.addEventListener('click', (e) => {
            e.stopPropagation();
            config.enabled = !config.enabled;
            statusDotEl.style.background = config.enabled ? '#00E676' : '#757575';
            saveConfig(config);
            scheduleUpdate(true);
        });
        statusDotEl.addEventListener('click', (e) => {
            e.stopPropagation();
            label.click();
        });

        bounceBtn.addEventListener('click', (e) => {
            e.stopPropagation();
            config.maxBounces = (config.maxBounces % 3) + 1;
            bounceBtn.textContent = `${config.maxBounces}B`;
            saveConfig(config);
            scheduleUpdate(false);
        });

        calibBtn.addEventListener('click', (e) => {
            e.stopPropagation();
            calibratingMode = !calibratingMode;
            calibBtn.style.background = calibratingMode ? '#00E5FF' : 'rgba(255,255,255,0.14)';
            calibBtn.style.color = calibratingMode ? '#000' : '#00E5FF';
            overlayCanvas.style.pointerEvents = calibratingMode ? 'auto' : 'none';
            calibStart = null;
            calibCurrent = null;
            scheduleUpdate(false);
        });

        overlayCanvas.addEventListener('pointerdown', (e) => {
            if (!calibratingMode) return;
            e.stopPropagation();
            calibStart = clientToLogical(e.clientX, e.clientY);
            calibCurrent = calibStart;
            scheduleUpdate(false);
        });
        overlayCanvas.addEventListener('pointermove', (e) => {
            if (!calibratingMode || !calibStart) return;
            e.stopPropagation();
            calibCurrent = clientToLogical(e.clientX, e.clientY);
            scheduleUpdate(false);
        });
        overlayCanvas.addEventListener('pointerup', (e) => {
            if (!calibratingMode || !calibStart) return;
            e.stopPropagation();
            calibCurrent = clientToLogical(e.clientX, e.clientY);
            const left = Math.min(calibStart.x, calibCurrent.x);
            const right = Math.max(calibStart.x, calibCurrent.x);
            const top = Math.min(calibStart.y, calibCurrent.y);
            const bottom = Math.max(calibStart.y, calibCurrent.y);
            if (right - left > 120 && bottom - top > 60) {
                manualCalibrated = true;
                config.table = { left, top, right, bottom };
                saveConfig(config);
            }
            calibratingMode = false;
            calibStart = null;
            calibCurrent = null;
            calibBtn.style.background = 'rgba(255,255,255,0.14)';
            calibBtn.style.color = '#00E5FF';
            overlayCanvas.style.pointerEvents = 'none';
            scheduleUpdate(true);
        });

        setInterval(() => {
            if (config.enabled && !calibratingMode && engineCanvas && engineCanvas.width > 0) {
                scheduleUpdate(true);
            }
        }, 120);
    }

    function onMove(clientX, clientY) {
        if (calibratingMode) return;
        const pt = clientToLogical(clientX, clientY);
        lastPointer = pt;
        if (isInsideTable(pt.x, pt.y, 60)) {
            isAiming = true;
            scheduleUpdate(false);
        }
    }

    function onStart(clientX, clientY) {
        if (calibratingMode) return;
        const pt = clientToLogical(clientX, clientY);
        lastPointer = pt;
        if (isInsideTable(pt.x, pt.y, 60)) {
            isAiming = true;
            scheduleUpdate(true);
        }
    }

    window.addEventListener('pointermove', (e) => onMove(e.clientX, e.clientY), { passive: true });
    window.addEventListener('pointerdown', (e) => onStart(e.clientX, e.clientY), { passive: true });
    window.addEventListener('mousemove', (e) => onMove(e.clientX, e.clientY), { passive: true });
    window.addEventListener('mousedown', (e) => onStart(e.clientX, e.clientY), { passive: true });
    window.addEventListener('touchstart', (e) => {
        if (e.touches && e.touches[0]) onStart(e.touches[0].clientX, e.touches[0].clientY);
    }, { passive: true });
    window.addEventListener('touchmove', (e) => {
        if (e.touches && e.touches[0]) onMove(e.touches[0].clientX, e.touches[0].clientY);
    }, { passive: true });

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', setupUI);
    } else {
        setupUI();
    }
})();
