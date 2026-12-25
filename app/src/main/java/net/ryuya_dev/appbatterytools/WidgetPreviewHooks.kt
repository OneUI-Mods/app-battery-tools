package net.ryuya_dev.appbatterytools

import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.pm.PackageItemInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import io.github.libxposed.api.XposedInterface.HookHandle
import kotlin.math.max
import kotlin.math.roundToInt

/** ホストが起動時に保持する全ウィジェットのプレビューを、長辺が最大 [MAX_SIDE] ピクセルの画像に縮小する。 一覧のレイアウトを変えないよう、描画時には元の画像寸法を返す。 */
internal class WidgetPreviewHooks(
    private val module: BatteryHookSession,
    private val report: (String, Throwable?, Int?) -> Unit,
) {
    private val handles = mutableListOf<HookHandle>()
    private var reduced = 0
    private val replacements = WeakIdentitySet()
    private val icons = LazyAppIcons(ICON_CACHE_BYTES, replacements)

    private class ReducedPreview(
        private val bitmap: Bitmap,
        private val width: Int,
        private val height: Int,
    ) : Drawable() {
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val source = Rect(0, 0, bitmap.width, bitmap.height)

        override fun draw(canvas: Canvas) = canvas.drawBitmap(bitmap, source, bounds, paint)

        override fun getIntrinsicWidth() = width

        override fun getIntrinsicHeight() = height

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Drawable") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private fun reduce(original: Drawable): Drawable {
        val width = original.intrinsicWidth
        val height = original.intrinsicHeight
        val side = max(width, height)
        if (width <= 0 || height <= 0 || side <= MAX_SIDE) return original
        val scale = MAX_SIDE.toFloat() / side
        val bitmap =
            Bitmap.createBitmap(
                (width * scale).roundToInt().coerceAtLeast(1),
                (height * scale).roundToInt().coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
        val previous = Rect(original.bounds)
        original.setBounds(0, 0, bitmap.width, bitmap.height)
        try {
            original.draw(Canvas(bitmap))
        } finally {
            original.bounds = previous
        }
        if (++reduced == 1) report("active", null, 1)
        return ReducedPreview(bitmap, width, height).also { replacements.add(it) }
    }

    fun install() {
        val load =
            AppWidgetProviderInfo::class
                .java
                .getDeclaredMethod(
                    "loadPreviewImage",
                    Context::class.java,
                    Int::class.javaPrimitiveType,
                )
        handles +=
            module.hook(load).intercept { chain ->
                val result = chain.proceed() as? Drawable ?: return@intercept null
                try {
                    reduce(result)
                } catch (failure: RuntimeException) {
                    report("error", failure, null)
                    result
                } catch (failure: OutOfMemoryError) {
                    result
                }
            }
        // ホストは起動可能な全アプリのアイコンを保持するが、描画するのは一部だけである。
        val icon =
            PackageItemInfo::class.java.getDeclaredMethod("loadIcon", PackageManager::class.java)
        handles +=
            module.hook(icon).intercept { chain ->
                if (icons.isLoading) return@intercept chain.proceed()
                val info = chain.thisObject as? PackageItemInfo ?: return@intercept chain.proceed()
                val manager = chain.args[0] as? PackageManager ?: return@intercept chain.proceed()
                // レイヤー構成が既知なら、元画像を生成せずに代替オブジェクトを返す。
                try {
                    icons.fromCache(info, manager)?.let {
                        return@intercept it
                    }
                } catch (_: RuntimeException) {
                    return@intercept chain.proceed()
                }
                val original = chain.proceed() as? Drawable ?: return@intercept null
                try {
                    val replacement = icons.wrap(info, manager, original)
                    if (++reduced == 1) report("active", null, 1)
                    replacement
                } catch (_: RuntimeException) {
                    original
                }
            }
        // プレビューとアイコンのどちらもホストから参照されなくなれば退役できる。
        module.beforeRetirement { replacements.isEmpty() }
        module.onRetire { handles.asReversed().forEach { runCatching { it.unhook() } } }
    }

    private companion object {
        const val MAX_SIDE = 256
        const val ICON_CACHE_BYTES = 16 * 1024 * 1024
    }
}
