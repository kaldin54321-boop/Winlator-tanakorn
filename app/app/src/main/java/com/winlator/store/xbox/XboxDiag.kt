package com.winlator.store.xbox

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Xbox store diagnostics. Only step names, error classes, exit codes and the backend's allow-listed
 * diagnostic lines go here; never account names, tokens or game data.
 */
object XboxDiag {
    private const val TAG = "FrostXbox"
    private const val MAX_BYTES = 512 * 1024L
    private val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    private fun file(app: Context): File = File(app.filesDir, "xbox/xbox_diag.txt")

    @JvmStatic
    @Synchronized
    fun log(app: Context?, message: String) {
        Log.i(TAG, message)
        if (app == null) return
        runCatching {
            val f = file(app)
            f.parentFile?.mkdirs()
            if (f.length() > MAX_BYTES) {
                val old = File(f.path + ".1")
                old.delete()
                f.renameTo(old)
            }
            f.appendText("${time.format(Date())} [${android.os.Process.myPid()}] $message\n")
        }
    }
}
