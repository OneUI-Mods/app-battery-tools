package net.ryuya_dev.appbatterytools

import android.content.pm.PackageItemInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import java.lang.ref.WeakReference
import kotlin.math.max
import kotlin.math.roundToInt

/** アイコンの層構成と描画用の画像を分けて保持し、アダプティブアイコンの単色層も維持する。 */
internal class LazyAppIcons(
    private val budgetBytes: Int,
    private val replacements: WeakIdentitySet,
) {
    private val lock = Any()
    private val loading = ThreadLocal<Boolean>()

    private data class Size(val width: Int, val height: Int)

    private class Shape(val sizes: List<Size?>, val source: WeakReference<Drawable>)

    private val shapes = LruCache<String, Shape>(512)

    /** 背景、前景、単色層、通常アイコンの順に保持する。 */
    private class Loaded(val layers: Array<Drawable?>, val bytes: Int)

    private val cache =
        object : LruCache<String, Loaded>(budgetBytes) {
            override fun sizeOf(key: String, value: Loaded) = value.bytes.coerceAtLeast(1)
        }

    val isLoading: Boolean
        get() = loading.get() == true

    private fun key(info: PackageItemInfo) =
        "${info.javaClass.name}/${info.packageName}/${info.name}/${info.icon}"

    private fun bytes(drawable: Drawable?): Int =
        (drawable as? BitmapDrawable)?.bitmap?.allocationByteCount
            ?: (drawable?.let {
                it.intrinsicWidth.coerceAtLeast(1) * it.intrinsicHeight.coerceAtLeast(1) * 4
            } ?: 0)

    private fun split(icon: Drawable): Array<Drawable?> =
        if (icon is AdaptiveIconDrawable)
            arrayOf(icon.background, icon.foreground, icon.monochrome, null)
        else arrayOf(null, null, null, icon)

    /** 描画するビットマップだけを長辺 [limit] ピクセル以下に縮小する。 */
    private fun shrink(drawable: Drawable?, limit: Int): Drawable? {
        val bitmap = (drawable as? BitmapDrawable)?.bitmap ?: return drawable
        val side = max(bitmap.width, bitmap.height)
        if (side <= limit) return drawable
        val scale = limit.toFloat() / side
        return BitmapDrawable(
            null,
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).roundToInt().coerceAtLeast(1),
                (bitmap.height * scale).roundToInt().coerceAtLeast(1),
                true,
            ),
        )
    }

    /** 初回の画像がまだ生きていれば再利用し、回収された場合だけ読み直す。 */
    private fun load(
        info: PackageItemInfo,
        manager: PackageManager,
        shape: Shape,
        key: String,
    ): Loaded? {
        cache.get(key)?.let {
            return it
        }
        val icon =
            shape.source.get()
                ?: run {
                    loading.set(true)
                    try {
                        info.loadIcon(manager)
                    } finally {
                        loading.remove()
                    }
                }
                ?: return null
        val layers =
            split(icon)
                .mapIndexed<Drawable?, Drawable?> { index, layer ->
                    shrink(layer, if (index == 3) ICON_SIDE else LAYER_SIDE)
                }
                .toTypedArray()
        val loaded = Loaded(layers, layers.sumOf { bytes(it) })
        cache.put(key, loaded)
        return loaded
    }

    fun fromCache(info: PackageItemInfo, manager: PackageManager): Drawable? {
        val key = key(info)
        val shape = shapes.get(key) ?: return null
        return create(info, manager, key, shape)
    }

    fun wrap(info: PackageItemInfo, manager: PackageManager, original: Drawable): Drawable {
        val key = key(info)
        val sizes =
            split(original).map { layer ->
                layer?.let { Size(it.intrinsicWidth, it.intrinsicHeight) }
            }
        val shape = Shape(sizes, WeakReference(original))
        shapes.put(key, shape)
        return create(info, manager, key, shape)
    }

    private fun create(
        info: PackageItemInfo,
        manager: PackageManager,
        key: String,
        shape: Shape,
    ): Drawable {
        fun layer(index: Int) =
            shape.sizes[index]?.let {
                Layer(info, manager, key, shape, index, it.width, it.height).also {
                    replacements.add(it)
                }
            }
        // ホストが個々のレイヤーだけを保持する場合も退役を待つ。
        return layer(3)
            ?: AdaptiveIconDrawable(layer(0), layer(1), layer(2)).also { replacements.add(it) }
    }

    private inner class Layer(
        private val info: PackageItemInfo,
        private val manager: PackageManager,
        private val key: String,
        private val shape: Shape,
        private val index: Int,
        private val width: Int,
        private val height: Int,
    ) : Drawable() {
        private var alphaValue = 255
        private var filter: ColorFilter? = null
        private var tint: ColorStateList? = null
        private var blend: BlendMode? = null

        override fun draw(canvas: Canvas) {
            if (alphaValue == 0 || bounds.isEmpty) return
            synchronized(lock) {
                val layer = load(info, manager, shape, key)?.layers?.getOrNull(index) ?: return
                layer.bounds = bounds
                layer.alpha = alphaValue
                layer.colorFilter = filter
                layer.setTintList(tint)
                if (blend != null) layer.setTintBlendMode(blend)
                layer.state = state
                layer.draw(canvas)
            }
        }

        override fun getIntrinsicWidth() = width

        override fun getIntrinsicHeight() = height

        override fun setAlpha(alpha: Int) {
            alphaValue = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            filter = colorFilter
        }

        override fun setTintList(tint: ColorStateList?) {
            this.tint = tint
        }

        override fun setTintBlendMode(blendMode: BlendMode?) {
            blend = blendMode
        }

        override fun isStateful() = true

        override fun onStateChange(state: IntArray) = true

        @Deprecated("Deprecated in Drawable") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private companion object {
        const val ICON_SIDE = 144

        /** 108 dp の層の中央 72 dp に対し、表示部分の長辺を 144 px 確保する。 */
        const val LAYER_SIDE = 216
    }
}
