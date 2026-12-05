package com.rebase.poolreader

object NativeBridge {
    init {
        System.loadLibrary("pool_reader")
    }

    external fun nativeLoadConfig(configText: String): Boolean
    external fun nativeGetStatusText(): String
    external fun nativeStepAndSolve(): FloatArray
    external fun nativeShutdown()
}
