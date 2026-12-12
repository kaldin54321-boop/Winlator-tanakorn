package com.winlator.store.xbox

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Small asynchronous cover loader for the Xbox screens (no extra dependencies). */
internal object XboxImages {
    private val cache = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val executor = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())

    fun load(url: String?, view: ImageView, placeholder: Int = 0) {
        view.tag = url.orEmpty()
        if (url.isNullOrBlank()) {
            if (placeholder != 0) view.setImageResource(placeholder) else view.setImageDrawable(null)
            return
        }
        cache.get(url)?.let {
            view.setImageBitmap(it)
            return
        }
        if (placeholder != 0) view.setImageResource(placeholder) else view.setImageDrawable(null)
        executor.execute {
            val bitmap = download(url)
            if (bitmap != null) cache.put(url, bitmap)
            main.post {
                if (view.tag == url && bitmap != null) view.setImageBitmap(bitmap)
            }
        }
    }

    private fun download(url: String): Bitmap? = try {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 20_000
        connection.setRequestProperty("User-Agent", "Mozilla/5.0")
        val code = connection.responseCode
        val bitmap = if (code in 200..299) connection.inputStream.use { BitmapFactory.decodeStream(it) } else null
        connection.disconnect()
        bitmap
    } catch (_: Exception) {
        null
    }
}
