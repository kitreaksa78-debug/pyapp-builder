package com.rebase.poolreader

object NativeBridge {
    init {
        System.loadLibrary("pool_reader")
    }

    external fun nativeLoadConfig(configText: String): Boolean
    external fun nativeSetVerifySimMode(enabled: Boolean, angleDeg: Float, power: Float, spinX: Float, spinY: Float)
    external fun nativeGetStatusText(): String
    external fun nativeGetModuleChecklist(): String
    external fun nativeStepAndSolve(): FloatArray
    external fun nativeShutdown()
}
