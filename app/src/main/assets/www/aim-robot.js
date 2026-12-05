/**
 * aim 8pallpool — Clean Geometric Trajectory Robot Overlay
 * Passive white-line & ball-cluster recognition + full geometric trajectory rendering.
 * Zero debug borders, zero pocket rings, zero power-bar truncation.
 */
(function () {
    'use strict';

    const STORAGE_KEY = 'aim_8pallpool_config_v1';
    const LOGICAL_W = 900;
    const LOGICAL_H = 600;

    // Default 900x600 Miniclip 8 Ball Pool playable inner felt bounds (2:1 ratio)
    const DEFAULT_CONFIG = {
        enabled: true,
        maxBounces: 2,
        ballRadius: 10.5,
        table: {
            left: 112,
            top: 122,
            right: 788,
            bottom: 460
        },
        pillPos: { x: 740, y: 10 }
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
    let sampleCanvas = null;
    let sampleCtx = null;
    let engineCanvas = null;

    // Live interaction & tracking state
    let isAiming = false;
    let lastPointer = null;       // { x, y } in 900x600 logical coordinates
    let activeCueBall = null;     // { x, y }
    let activeAimDir = null;      // { dx, dy } unit vector
    let cachedBalls = [];         // [{ x, y, isWhite }]
    let feltColor = null;         // [r, g, b]
    let rafPending = false;
    let lastSampleTime = 0;
    let calibratingMode = false;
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
        const pr = config.ballRadius * 2.1;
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
     * Silently samples the game canvas into a lightweight downscaled buffer (450x300)
     * to recognize the felt color, white cue ball, white aiming line, and object balls.
     * Runs only when aiming is active; never draws any scan UI.
     */
    function analyzeTableFrame() {
        if (!engineCanvas || !engineCanvas.width || !engineCanvas.height) return;
        const SCALE = 0.5; // 450x300 fast sample
        const sw = Math.round(LOGICAL_W * SCALE);
        const sh = Math.round(LOGICAL_H * SCALE);

        if (!sampleCanvas) {
            sampleCanvas = document.createElement('canvas');
            sampleCanvas.width = sw;
            sampleCanvas.height = sh;
            sampleCtx = sampleCanvas.getContext('2d', { willReadFrequently: true });
        }

        try {
            sampleCtx.drawImage(engineCanvas, 0, 0, sw, sh);
            const t = config.table;
            const x0 = Math.max(0, Math.floor(t.left * SCALE));
            const y0 = Math.max(0, Math.floor(t.top * SCALE));
            const x1 = Math.min(sw - 1, Math.ceil(t.right * SCALE));
            const y1 = Math.min(sh - 1, Math.ceil(t.bottom * SCALE));
            const w = x1 - x0;
            const h = y1 - y0;
            if (w <= 10 || h <= 10) return;

            const imgData = sampleCtx.getImageData(x0, y0, w, h).data;

            // 1. Estimate dominant felt color using sparse histogram
            const rBins = new Int32Array(16);
            const gBins = new Int32Array(16);
            const bBins = new Int32Array(16);
            const rSum = new Int32Array(16);
            const gSum = new Int32Array(16);
            const bSum = new Int32Array(16);

            for (let py = 2; py < h - 2; py += 4) {
                for (let px = 2; px < w - 2; px += 4) {
                    const idx = (py * w + px) * 4;
                    const r = imgData[idx];
                    const g = imgData[idx + 1];
                    const b = imgData[idx + 2];
                    const maxC = Math.max(r, g, b);
                    const minC = Math.min(r, g, b);
                    // Skip very bright whites/blacks when estimating felt
                    if (minC > 205 || maxC < 20) continue;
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
            const fr = rBins[bestR] ? Math.round(rSum[bestR] / rBins[bestR]) : 16;
            const fg = gBins[bestG] ? Math.round(gSum[bestG] / gBins[bestG]) : 108;
            const fb = bBins[bestB] ? Math.round(bSum[bestB] / bBins[bestB]) : 66;
            feltColor = [fr, fg, fb];

            // 2. Detect non-felt pixels (balls & white aiming line)
            const gridStep = 2;
            const gw = Math.ceil(w / gridStep);
            const gh = Math.ceil(h / gridStep);
            const mask = new Uint8Array(gw * gh);      // 1 = non-felt, 2 = bright white
            const whitePts = [];

            for (let gy = 0; gy < gh; gy++) {
                const py = gy * gridStep;
                for (let gx = 0; gx < gw; gx++) {
                    const px = gx * gridStep;
                    const lx = (x0 + px) / SCALE;
                    const ly = (y0 + py) / SCALE;
                    if (isNearPocket(lx, ly)) continue;

                    const idx = (py * w + px) * 4;
                    const r = imgData[idx];
                    const g = imgData[idx + 1];
                    const b = imgData[idx + 2];

                    const isBrightWhite = r > 225 && g > 225 && b > 225 && (Math.max(r, g, b) - Math.min(r, g, b) < 28);
                    if (isBrightWhite) {
                        mask[gy * gw + gx] = 2;
                        whitePts.push({ x: lx, y: ly });
                    } else if (colorDistSq(r, g, b, fr, fg, fb) > 1900) {
                        mask[gy * gw + gx] = 1;
                    }
                }
            }

            // 3. Connected-component clustering for balls
            const visited = new Uint8Array(gw * gh);
            const balls = [];
            const minPts = 8;
            const maxPts = 140;

            for (let gy = 0; gy < gh; gy++) {
                for (let gx = 0; gx < gw; gx++) {
                    const startIdx = gy * gw + gx;
                    if (!mask[startIdx] || visited[startIdx]) continue;

                    const queue = [startIdx];
                    visited[startIdx] = 1;
                    let sumX = 0, sumY = 0, count = 0, whiteCount = 0;
                    let minGX = gx, maxGX = gx, minGY = gy, maxGY = gy;

                    for (let head = 0; head < queue.length; head++) {
                        const cur = queue[head];
                        const cx = cur % gw;
                        const cy = (cur - cx) / gw;
                        sumX += (x0 + cx * gridStep) / SCALE;
                        sumY += (y0 + cy * gridStep) / SCALE;
                        count++;
                        if (mask[cur] === 2) whiteCount++;
                        if (cx < minGX) minGX = cx;
                        if (cx > maxGX) maxGX = cx;
                        if (cy < minGY) minGY = cy;
                        if (cy > maxGY) maxGY = cy;

                        const nbs = [cur - 1, cur + 1, cur - gw, cur + gw];
                        for (let k = 0; k < 4; k++) {
                            const nb = nbs[k];
                            if (nb >= 0 && nb < gw * gh && !visited[nb] && mask[nb]) {
                                const nbx = nb % gw;
                                if (Math.abs(nbx - cx) <= 1) {
                                    visited[nb] = 1;
                                    queue.push(nb);
                                }
                            }
                        }
                    }

                    const spanW = (maxGX - minGX + 1) * (gridStep / SCALE);
                    const spanH = (maxGY - minGY + 1) * (gridStep / SCALE);
                    const expectedD = config.ballRadius * 2;

                    // Filter out thin aiming lines or giant HUD elements; keep circular ball clusters
                    if (
                        count >= minPts &&
                        count <= maxPts &&
                        spanW >= expectedD * 0.55 && spanW <= expectedD * 1.9 &&
                        spanH >= expectedD * 0.55 && spanH <= expectedD * 1.9
                    ) {
                        const aspect = spanW / spanH;
                        if (aspect > 0.55 && aspect < 1.8) {
                            balls.push({
                                x: sumX / count,
                                y: sumY / count,
                                isWhite: whiteCount / count > 0.45,
                                whiteScore: whiteCount
                            });
                        }
                    }
                }
            }

            cachedBalls = balls;

            // Identify cue ball (highest white score)
            let bestCue = null;
            for (let i = 0; i < balls.length; i++) {
                if (balls[i].isWhite && (!bestCue || balls[i].whiteScore > bestCue.whiteScore)) {
                    bestCue = balls[i];
                }
            }
            if (bestCue) {
                activeCueBall = { x: bestCue.x, y: bestCue.y };
            }

            // 4. Recognize the white aiming line from the cue ball
            if (activeCueBall && whitePts.length > 6) {
                const dir = detectWhiteLineDirection(activeCueBall, whitePts);
                if (dir) {
                    activeAimDir = dir;
                }
            }
        } catch (err) {
            // Silent fallback if canvas is tainted or unavailable
        }
    }

    /**
     * Finds the dominant ray direction of white aiming-line pixels originating from cueBall.
     */
    function detectWhiteLineDirection(cueBall, whitePts) {
        const minD = config.ballRadius * 1.7;
        const maxD = 420;
        const BINS = 360; // 1-degree resolution, refined locally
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
            // Weight pixels further along a clean ray slightly higher
            votes[bin] += 1 + Math.min(d / 150, 1.5);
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

        if (bestBin === -1 || bestScore < 4.5) return null;

        // Refine sub-degree angle via weighted vector average around bestBin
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
            const dot = ux * cosB + uy * sinB;
            if (dot > 0.992) { // within ~7 degrees
                sx += ux;
                sy += uy;
            }
        }

        const mag = Math.hypot(sx, sy);
        if (mag < 1e-4) return null;
        return { dx: sx / mag, dy: sy / mag };
    }

    /**
     * Swept-circle vs circle raycast: returns distance t along ray (ox, oy) + t*(dx, dy)
     * where a moving ball of radius R collides with target ball at (bx, by) of radius R.
     */
    function raycastBall(ox, oy, dx, dy, bx, by, R) {
        const fx = ox - bx;
        const fy = oy - by;
        const sumR = 2 * R;
        const b = 2 * (fx * dx + fy * dy);
        const c = fx * fx + fy * fy - sumR * sumR;
        const disc = b * b - 4 * c;
        if (disc < 0) return null;
        const sqrtD = Math.sqrt(disc);
        const t = (-b - sqrtD) / 2;
        if (t <= 0.5) return null;
        return t;
    }

    /**
     * Raycast against inner cushion bounds (center of ball stops at table edge +/- R).
     */
    function raycastCushion(ox, oy, dx, dy, R) {
        const t = config.table;
        const minX = t.left + R;
        const maxX = t.right - R;
        const minY = t.top + R;
        const maxY = t.bottom - R;

        let bestT = Infinity;
        let hitAxis = null; // 'x' or 'y'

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

    /**
     * Traces a full geometric ball path across up to `maxBounces` cushions,
     * stopping only if it hits a target ball (excluding `ignoreIdx`).
     */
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

    function renderOverlay() {
        rafPending = false;
        if (!overlayCtx || !overlayCanvas) return;

        overlayCtx.clearRect(0, 0, LOGICAL_W, LOGICAL_H);

        // Table calibration drag preview (only when user explicitly clicks Calibrate)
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

        if (!config.enabled) return;

        // Need an active cue ball + aim direction (from white-line detection or active pointer)
        let cue = activeCueBall;
        let dir = activeAimDir;

        if (!dir && cue && lastPointer && isAiming) {
            const dx = lastPointer.x - cue.x;
            const dy = lastPointer.y - cue.y;
            const mag = Math.hypot(dx, dy);
            if (mag > 4) dir = { dx: dx / mag, dy: dy / mag };
        }

        if (!cue || !dir) return;

        const R = config.ballRadius;
        const balls = cachedBalls;
        const ignore = new Set();

        // Exclude cue ball itself from target list
        for (let i = 0; i < balls.length; i++) {
            if (Math.hypot(balls[i].x - cue.x, balls[i].y - cue.y) < R * 1.1) {
                ignore.add(i);
            }
        }

        // 1. Cue ball full geometric path (White)
        const cueTrace = traceGeometricPath(cue.x, cue.y, dir.dx, dir.dy, balls, ignore, config.maxBounces);
        drawPathSegments(overlayCtx, cueTrace.segments, '#FFFFFF', 1.6, false);

        if (cueTrace.hitBall) {
            const hit1 = cueTrace.hitBall;
            const nx = hit1.ball.x - hit1.ghostX;
            const ny = hit1.ball.y - hit1.ghostY;
            const nMag = Math.hypot(nx, ny) || 1;
            const ux = nx / nMag;
            const uy = ny / nMag;

            // Ghost ball circle & exact contact point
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
        }
    }

    function scheduleUpdate(forceSample = false) {
        const now = performance.now();
        if (config.enabled && !calibratingMode && (forceSample || now - lastSampleTime > 32)) {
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

        // Dedicated transparent trajectory canvas inside #game-wrapper (900x600)
        overlayCanvas = document.createElement('canvas');
        overlayCanvas.id = 'aim-8ballpool-overlay';
        overlayCanvas.width = LOGICAL_W;
        overlayCanvas.height = LOGICAL_H;
        overlayCanvas.style.cssText = 'position:absolute;top:0;left:0;width:900px;height:600px;pointer-events:none;z-index:5000;';
        wrapper.appendChild(overlayCanvas);
        overlayCtx = overlayCanvas.getContext('2d');

        engineCanvas = document.getElementById('engine');

        // Minimalist, collapsible floating robot pill
        const pill = document.createElement('div');
        pill.id = 'aim-robot-pill';
        pill.style.cssText = [
            'position:absolute',
            `left:${config.pillPos.x}px`,
            `top:${config.pillPos.y}px`,
            'z-index:9998',
            'display:flex',
            'align-items:center',
            'gap:6px',
            'padding:4px 9px',
            'border-radius:999px',
            'background:rgba(15,18,24,0.78)',
            'border:1px solid rgba(255,255,255,0.18)',
            'color:#fff',
            'font-family:system-ui,-apple-system,sans-serif',
            'font-size:11px',
            'font-weight:600',
            'cursor:pointer',
            'user-select:none',
            'backdrop-filter:blur(6px)',
            'box-shadow:0 2px 8px rgba(0,0,0,0.4)'
        ].join(';');

        const statusDot = document.createElement('span');
        statusDot.style.cssText = `width:7px;height:7px;border-radius:50%;background:${config.enabled ? '#00E676' : '#757575'};display:inline-block;`;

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

        pill.appendChild(statusDot);
        pill.appendChild(label);
        pill.appendChild(bounceBtn);
        pill.appendChild(calibBtn);
        wrapper.appendChild(pill);

        // Toggle robot on/off
        label.addEventListener('click', (e) => {
            e.stopPropagation();
            config.enabled = !config.enabled;
            statusDot.style.background = config.enabled ? '#00E676' : '#757575';
            saveConfig(config);
            scheduleUpdate(true);
        });
        statusDot.addEventListener('click', (e) => {
            e.stopPropagation();
            label.click();
        });

        // Cycle cushion bounces (1 -> 2 -> 3)
        bounceBtn.addEventListener('click', (e) => {
            e.stopPropagation();
            config.maxBounces = (config.maxBounces % 3) + 1;
            bounceBtn.textContent = `${config.maxBounces}B`;
            saveConfig(config);
            scheduleUpdate(false);
        });

        // Optional quick table calibration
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


    }

    function onMove(clientX, clientY) {
        if (calibratingMode) return;
        const pt = clientToLogical(clientX, clientY);
        lastPointer = pt;
        if (isInsideTable(pt.x, pt.y, 40)) {
            isAiming = true;
            scheduleUpdate(false);
        }
    }

    function onStart(clientX, clientY) {
        if (calibratingMode) return;
        const pt = clientToLogical(clientX, clientY);
        lastPointer = pt;
        if (isInsideTable(pt.x, pt.y, 40)) {
            isAiming = true;
            scheduleUpdate(true);
        }
    }

    // Register immediately in <head> before body touch-blocker runs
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
