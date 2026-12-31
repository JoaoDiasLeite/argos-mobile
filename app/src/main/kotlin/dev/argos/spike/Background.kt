package dev.argos.spike

import android.os.Handler
import android.os.Looper
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Where slow work goes, and the way back to the main thread. */
object Background {
    /** Short guest commands (account checks). One at a time. */
    val io: ExecutorService = Executors.newSingleThreadExecutor()

    /** Reading and writing a file of the phone, which must not wait for a guest command. */
    val files: ExecutorService = Executors.newSingleThreadExecutor()

    /** The installation, which can take minutes and must not hold up [io]. */
    val setup: ExecutorService = Executors.newSingleThreadExecutor()

    /** Git over every project, for Home: a big one must not hold up [io]. */
    val repositories: ExecutorService = Executors.newSingleThreadExecutor()

    /** Network checks that may wait for a timeout. */
    val net: ExecutorService = Executors.newFixedThreadPool(3)

    private val mainHandler = Handler(Looper.getMainLooper())

    fun main(block: () -> Unit) {
        mainHandler.post(block)
    }
}
