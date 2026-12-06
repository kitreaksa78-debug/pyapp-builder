package com.rebase.poollive

import java.io.File

/**
 * Entry point of the root helper: `su -c "CLASSPATH=<apk> app_process / com.rebase.poollive.RootMain <lib> <cfg>"`.
 * It reads the game's memory through the native library and prints text frames to stdout.
 * It uses no Android framework classes because there is no Context in this process.
 */
object RootMain {
    @JvmStatic
    fun main(args: Array<String>) {
        if (args.size < 2) {
            println("STATUS usage: RootMain <libPath> <configPath>")
            return
        }
        System.load(args[0])
        val bridge = NativeBridge()
        val configError = bridge.init(File(args[1]).readText())
        if (configError.isNotEmpty()) {
            println("STATUS config error: $configError")
            System.out.flush()
            return
        }

        var lastStatus = ""
        var lastBeat = 0L
        while (true) {
            val out = bridge.step()
            if (out.startsWith("STATUS")) {
                if (out != lastStatus) {
                    println(out)
                    lastStatus = out
                }
            } else {
                print(out) // frame text already ends with a newline
                lastStatus = ""
            }
            // A heartbeat makes a closed pipe visible, so this process exits when the app is gone.
            val now = System.currentTimeMillis()
            if (now - lastBeat >= 1000) {
                println("HB")
                lastBeat = now
            }
            if (System.out.checkError()) return
            Thread.sleep(33)
        }
    }
}
