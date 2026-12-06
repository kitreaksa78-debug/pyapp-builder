package com.rebase.poollive

/** JNI surface of libpoollive.so. Only ever called from [RootMain], inside the root process. */
class NativeBridge {
    /** Returns "" on success, otherwise the list of config problems. */
    external fun init(configText: String): String

    /** Returns a "STATUS ..." line or a complete "FRAME ... END" block. */
    external fun step(): String
}
