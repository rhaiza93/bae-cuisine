package app.toque.ui

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.util.concurrent.Executors

/** Photo recadrée au centre et arrondie, dessinée d'un seul trait. [topOnly] : coins du bas droits. */
class PhotoView(c: android.content.Context, private val radius: Float, private val topOnly: Boolean = false) : ImageView(c) {
    private var bmp: Bitmap? = null
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
    private val r = android.graphics.RectF()

    override fun setImageBitmap(bm: Bitmap?) {
        bmp = bm
        fit()
        invalidate()
    }

    override fun setImageDrawable(d: android.graphics.drawable.Drawable?) {
        if (d == null && bmp != null) { bmp = null; paint.shader = null; invalidate() }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        fit()
    }

    private fun fit() {
        val b = bmp ?: return
        if (width == 0 || height == 0) return
        val k = maxOf(width.toFloat() / b.width, height.toFloat() / b.height)
        val m = android.graphics.Matrix()
        m.setScale(k, k)
        m.postTranslate((width - b.width * k) / 2, (height - b.height * k) / 2)
        paint.shader = android.graphics.BitmapShader(b, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP).apply { setLocalMatrix(m) }
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        if (bmp == null || paint.shader == null) return
        r.set(0f, 0f, width.toFloat(), height + if (topOnly) radius * 2 else 0f)
        if (radius > 0) canvas.drawRoundRect(r, radius, radius, paint) else canvas.drawRect(r, paint)
    }
}

/** Chargement d'images économe en mémoire (sous-échantillonnage + cache) pour 1 Go de RAM. */
object ImageLoader {
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 5 / 1024).toInt()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val exec = Executors.newFixedThreadPool(2) { r -> Thread(r, "toque-images").apply { priority = Thread.NORM_PRIORITY - 1 } }
    private val main = Handler(Looper.getMainLooper())

    fun load(view: ImageView, file: File?, targetWidth: Int) {
        view.tag = file?.absolutePath
        view.setImageDrawable(null)
        if (file == null) return
        val key = file.absolutePath + "@" + targetWidth
        cache.get(key)?.let { view.setImageBitmap(it); return }
        exec.execute {
            // vignette déjà sortie de l'écran (défilement rapide) : la vue montre une autre photo, rien à décoder
            if (view.tag != file.absolutePath) return@execute
            val bmp = decode(file, targetWidth) ?: return@execute
            cache.put(key, bmp)
            main.post { if (view.tag == file.absolutePath) view.setImageBitmap(bmp) }
        }
    }

    /** Le système manque de mémoire (MainActivity.onTrimMemory) : le cache des photos rend sa place. */
    fun trim(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE -> cache.evictAll()
            // RUNNING_LOW, RUNNING_CRITICAL, UI_HIDDEN, BACKGROUND : la moitié suffit, les vignettes se redécodent vite
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> cache.trimToSize(cache.maxSize() / 2)
        }
    }

    private fun decode(file: File, targetWidth: Int): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetWidth) sample *= 2
        BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        })
    } catch (_: Throwable) {
        null
    }
}
