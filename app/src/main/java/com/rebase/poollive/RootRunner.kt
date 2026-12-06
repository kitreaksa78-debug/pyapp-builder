package com.rebase.poollive

import android.content.Context
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

/** Starts the root helper through `su` and turns its stdout into frames and status text. */
class RootRunner(
    private val context: Context,
    private val onFrame: (Frame) -> Unit,
    private val onStatus: (String) -> Unit,
) {
    @Volatile private var process: Process? = null
    @Volatile private var stopped = false

    fun start(flatConfig: String) {
        val info = context.applicationInfo
        val lib = File(info.nativeLibraryDir, "libpoollive.so")
        if (!lib.isFile) {
            onStatus("libpoollive.so is not extracted at ${lib.absolutePath}")
            return
        }
        val cfg = File(context.filesDir, "live.cfg")
        cfg.writeText(flatConfig)

        val command = "CLASSPATH='${info.sourceDir}' exec app_process /system/bin " +
            "com.rebase.poollive.RootMain '${lib.absolutePath}' '${cfg.absolutePath}'"
        val p = try {
            ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        } catch (e: Exception) {
            onStatus("cannot run su (is the device rooted?): ${e.message}")
            return
        }
        process = p
        onStatus("root helper started")

        Thread({ readLoop(p) }, "root-reader").apply { isDaemon = true }.start()
    }

    private fun readLoop(p: Process) {
        val block = ArrayList<String>()
        var inFrame = false
        try {
            BufferedReader(InputStreamReader(p.inputStream)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    when {
                        line == "HB" -> Unit
                        line.startsWith("FRAME") -> { block.clear(); block.add(line); inFrame = true }
                        line == "END" && inFrame -> {
                            inFrame = false
                            FrameParser.parse(block)?.let(onFrame)
                        }
                        inFrame -> block.add(line)
                        line.startsWith("STATUS ") -> onStatus(line.removePrefix("STATUS "))
                        else -> onStatus("root: $line")
                    }
                }
            }
        } catch (e: Exception) {
            if (!stopped) onStatus("reader error: ${e.message}")
        }
        if (!stopped) onStatus("root helper exited")
    }

    fun stop() {
        stopped = true
        process?.destroy()
        process = null
    }
}
