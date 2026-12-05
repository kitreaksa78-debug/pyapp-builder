package com.example.poolaimassist

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

data class MiniclipAssetSyncStatus(
    val gameWidth: Int = 900,
    val gameHeight: Int = 600,
    val clientVersion: String = "4.4.3_8602f",
    val assetBaseUrl: String = "https://static-web-pool-production.pool.miniclippt.com/game/4.4.3_8602f/js",
    val reachable: Boolean = false,
    val syncedManifestCount: Int = 0,
    val lastCheckMs: Long = 0L,
    val note: String = "Ready"
)

class MiniclipAssetSync {

    @Volatile
    var latestStatus: MiniclipAssetSyncStatus = MiniclipAssetSyncStatus()
        private set

    fun mapScreenToGameCanvas(
        screenX: Float,
        screenY: Float,
        viewportW: Float,
        viewportH: Float
    ): Pt {
        val bw = 900f
        val bh = 600f
        if (viewportW <= 1f || viewportH <= 1f) return Pt(screenX, screenY)
        val aspect = bw / bh
        val vpAspect = viewportW / viewportH
        val scale: Float
        val offsetX: Float
        val offsetY: Float
        if (vpAspect > aspect) {
            scale = viewportH / bh
            offsetX = (viewportW - bw * scale) * 0.5f
            offsetY = 0f
        } else {
            scale = viewportW / bw
            offsetX = 0f
            offsetY = (viewportH - bh * scale) * 0.5f
        }
        val gx = ((screenX - offsetX) / scale).coerceIn(0f, bw)
        val gy = ((screenY - offsetY) / scale).coerceIn(0f, bh)
        return Pt(gx, gy)
    }

    fun mapGameCanvasToScreen(
        gamePt: Pt,
        viewportW: Float,
        viewportH: Float
    ): Pt {
        val bw = 900f
        val bh = 600f
        if (viewportW <= 1f || viewportH <= 1f) return gamePt
        val aspect = bw / bh
        val vpAspect = viewportW / viewportH
        val scale: Float
        val offsetX: Float
        val offsetY: Float
        if (vpAspect > aspect) {
            scale = viewportH / bh
            offsetX = (viewportW - bw * scale) * 0.5f
            offsetY = 0f
        } else {
            scale = viewportW / bw
            offsetX = 0f
            offsetY = (viewportH - bh * scale) * 0.5f
        }
        return Pt(
            x = offsetX + gamePt.x.coerceIn(0f, bw) * scale,
            y = offsetY + gamePt.y.coerceIn(0f, bh) * scale
        )
    }

    suspend fun probeMiniclipAssets(nowMs: Long): MiniclipAssetSyncStatus = withContext(Dispatchers.IO) {
        val endpoints = listOf(
            "https://static-web-pool-production.pool.miniclippt.com/site/master_173/js/require.js",
            "https://static-web-pool-production.pool.miniclippt.com/game/4.4.3_8602f/js/application.js"
        )
        var okCount = 0
        var lastCode = -1
        for (urlStr in endpoints) {
            try {
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    requestMethod = "HEAD"
                    connectTimeout = 2500
                    readTimeout = 2500
                }
                val code = conn.responseCode
                lastCode = code
                if (code in 200..399) okCount++
                conn.disconnect()
            } catch (_: Exception) {
            }
        }
        val reachable = okCount > 0
        val detail = when {
            okCount == endpoints.size -> "MC_SYNC($okCount/${endpoints.size},$lastCode)"
            reachable -> "MC_PARTIAL($okCount/${endpoints.size},$lastCode)"
            else -> "MC_900x600"
        }
        val status = MiniclipAssetSyncStatus(
            reachable = reachable,
            syncedManifestCount = okCount,
            lastCheckMs = nowMs,
            note = detail
        )
        latestStatus = status
        status
    }
}
