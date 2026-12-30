package com.tinydictate.app

object TinyAsrNative {
    init {
        System.loadLibrary("tinyasr_jni")
    }

    external fun nativeVersion(): Int
    external fun nativePinToBigCores(): Int
    external fun nativeLoadModel(asrPath: String, vadPath: String): Long
    external fun nativeFreeModel(modelPtr: Long)
    external fun nativeChunkMs(modelPtr: Long): Int
    external fun nativeSessionNew(modelPtr: Long, lang: String, beam: Int, lowCpu: Boolean): Long
    external fun nativeSessionPush(sessionPtr: Long, pcm: FloatArray, count: Int): String?
    external fun nativeSessionFinish(sessionPtr: Long): String?
    external fun nativeSessionFree(sessionPtr: Long)
}
