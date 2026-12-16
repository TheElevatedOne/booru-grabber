package io.github.theelevatedone.boorugrabber.js

import java.io.Closeable

class JsException(message: String) : Exception(message)

/** Thin JNI wrapper around one quickjs-ng runtime. Not thread-safe: use it from one thread only. */
class QuickJs(host: Host) : Closeable {
    fun interface Host {
        fun call(name: String?, a: String?, b: String?): String?
    }

    private var ptr: Long = nativeCreate(host)

    fun eval(code: String, file: String = "<eval>", timeoutMs: Int = 0): String? = check(nativeEval(ptr, code, file, timeoutMs))

    fun call(function: String, vararg args: String?, timeoutMs: Int = 0): String? =
        check(nativeCall(ptr, function, arrayOf(*args), timeoutMs))

    fun gc() = nativeGc(ptr)

    private fun check(r: String?): String? {
        if (r != null && r.isNotEmpty() && r[0] == '\u0001') throw JsException(r.substring(1))
        return r
    }

    override fun close() {
        if (ptr != 0L) nativeDestroy(ptr)
        ptr = 0
    }

    private external fun nativeCreate(host: Host): Long
    private external fun nativeDestroy(ptr: Long)
    private external fun nativeEval(ptr: Long, code: String, file: String, timeoutMs: Int): String?
    private external fun nativeCall(ptr: Long, name: String, args: Array<String?>, timeoutMs: Int): String?
    private external fun nativeGc(ptr: Long)

    companion object {
        init {
            System.loadLibrary("bgjs")
        }
    }
}
