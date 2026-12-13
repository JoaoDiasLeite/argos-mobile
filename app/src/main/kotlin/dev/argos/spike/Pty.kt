package dev.argos.spike

/** JNI bridge to `app/src/main/c/pty.c`. */
object Pty {
    init {
        System.loadLibrary("argospty")
    }

    /** Starts `argv` on a new pseudo-terminal. Returns `[master fd, pid]`. */
    @JvmStatic
    external fun spawn(argv: Array<String>, env: Array<String>, rows: Int, cols: Int): IntArray

    /** Blocks until the process ends. Returns its exit status, or 128 + signal. */
    @JvmStatic
    external fun waitFor(pid: Int): Int
}
