package net.ryuya_dev.appbatterytools

import android.content.ComponentCallbacks2
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.Surface
import io.github.libxposed.api.XposedInterface.HookHandle

/**
 * ライブ壁紙プロセスの不要なGPUキャッシュを回収するフック。
 * - すべてのエンジンが非表示になった4秒後に TRIM_MEMORY_COMPLETE でGPUコンテキストを解放する。
 * - 表示中でも描画完了（unlockCanvasAndPost）または再表示から5秒間静止した場合に CACHE_TRIM_RESOURCES
 *   で解放可能なGPUスクラッチ／ステンシルのみ回収し、表示中テクスチャは維持する。
 */
@android.annotation.SuppressLint(
    "BlockedPrivateApi",
    "DiscouragedPrivateApi",
    "SoonBlockedPrivateApi",
)
internal class WallpaperTrimHooks(
    private val module: BatteryHookSession,
    private val report: (String, Throwable?, Int?) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val handles = mutableListOf<HookHandle>()
    private val hidden = java.util.Collections.newSetFromMap(java.util.WeakHashMap<Any, Boolean>())
    @Volatile private var retired = false
    private var trimmed = 0

    private val trim = Runnable {
        if (retired) return@Runnable
        if (hidden.isEmpty()) return@Runnable
        // 全エンジンが非表示の間のみ実行し、プロセス内のGPUキャッシュと未使用ネイティブヒープを全面回収する。
        trimMemory.invoke(null, ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        runCatching { NativeHeapPurge.purge() }
        if (++trimmed == 1) report("active", null, 1)
    }

    private val idleScratchTrim = Runnable {
        if (retired) return@Runnable
        if (engines.isNotEmpty() && hidden.size >= engines.size) return@Runnable
        // アクティブな壁紙テクスチャを残し、解放可能なGPUスクラッチと未使用ネイティブヒープのみ回収する。
        val method = trimCaches ?: return@Runnable
        val level = cacheTrimResources ?: return@Runnable
        runCatching { method.invoke(null, level) }
        runCatching { NativeHeapPurge.purge() }
        if (++trimmed == 1) report("active", null, 1)
    }

    private val rendererClass = Class.forName("android.graphics.HardwareRenderer")
    private val trimMemory =
        rendererClass.getDeclaredMethod("trimMemory", Int::class.javaPrimitiveType).apply {
            isAccessible = true
        }
    private val trimCaches = runCatching {
        rendererClass.getDeclaredMethod("trimCaches", Int::class.javaPrimitiveType).apply {
            isAccessible = true
        }
    }
        .getOrNull()
    private val cacheTrimResources = runCatching {
        rendererClass
            .getDeclaredField("CACHE_TRIM_RESOURCES")
            .apply { isAccessible = true }
            .getInt(null)
    }
        .getOrNull()
    private val engines = java.util.Collections.newSetFromMap(java.util.WeakHashMap<Any, Boolean>())

    fun install() {
        val change =
            WallpaperService.Engine::class
                .java
                .getDeclaredMethod(
                    "doVisibilityChanged",
                    Boolean::class.javaPrimitiveType,
                )
        module.onRetire {
            retired = true
            main.removeCallbacks(trim)
            main.removeCallbacks(idleScratchTrim)
            handles.forEach { runCatching { it.unhook() } }
            handles.clear()
            hidden.clear()
            engines.clear()
        }
        handles +=
            module.hook(change).intercept { chain ->
                val result = chain.proceed()
                if (retired) return@intercept result
                val engine = checkNotNull(chain.thisObject)
                val visible = chain.args[0] as Boolean
                main.post {
                    if (retired) return@post
                    engines.add(engine)
                    if (visible) hidden.remove(engine) else hidden.add(engine)
                    main.removeCallbacks(trim)
                    main.removeCallbacks(idleScratchTrim)
                    if (hidden.size >= engines.size) {
                        main.postDelayed(trim, TRIM_DELAY_MS)
                    } else if (visible) {
                        main.postDelayed(idleScratchTrim, IDLE_SCRATCH_DELAY_MS)
                    }
                }
                result
            }
        runCatching {
            val unlock = Surface::class.java.getMethod("unlockCanvasAndPost", Canvas::class.java)
            handles +=
                module.hook(unlock).intercept { chain ->
                    val result = chain.proceed()
                    if (retired) return@intercept result
                    main.removeCallbacks(idleScratchTrim)
                    main.postDelayed(idleScratchTrim, IDLE_SCRATCH_DELAY_MS)
                    result
                }
        }
        module.beforeRetirement { true }
    }

    private companion object {
        const val TRIM_DELAY_MS = 4_000L
        const val IDLE_SCRATCH_DELAY_MS = 5_000L
    }
}
