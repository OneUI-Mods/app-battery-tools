package net.ryuya_dev.appbatterytools

import android.content.ComponentCallbacks2
import android.content.Context
import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import io.github.libxposed.api.XposedInterface.HookHandle
import java.lang.reflect.Method
import org.luckypray.dexkit.wrap.DexMethod

/**
 * Simejiのキーボードが一定時間非表示のままになったときだけ、 GPUキャッシュとキーボード描画バッファ・画像キャッシュを解放するフック。
 * 定期タイマーや常駐サービスは追加せず、非表示ごとに1回だけ遅延実行する。
 */
@android.annotation.SuppressLint(
    "BlockedPrivateApi",
    "DiscouragedPrivateApi",
    "SoonBlockedPrivateApi",
)
internal class SimejiMemoryTrimHooks(
    private val module: BatteryHookSession,
    private val context: Context,
    private val report: (String, Throwable?, Int?) -> Unit,
    private val changed: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val handles = mutableListOf<HookHandle>()
    private var visible = false

    private val wmgGetInstance: Method? = runCatching {
        Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance")
    }
        .getOrNull()

    private val wmgTrimMemory: Method? = runCatching {
        Class.forName("android.view.WindowManagerGlobal")
            .getMethod("trimMemory", Int::class.javaPrimitiveType)
    }
        .getOrNull()

    private val trimMemory: Method =
        Class.forName("android.graphics.HardwareRenderer")
            .getDeclaredMethod("trimMemory", Int::class.javaPrimitiveType)
            .apply { isAccessible = true }

    private var singletonMethod: Method? = null
    private var trimBackgroundMethod: Method? = null

    private val trimTask = Runnable {
        if (visible) return@Runnable
        try {
            // 可視ウィンドウ保護のあるWindowManagerGlobal経路を優先し、非表示中のGPUキャッシュを解放する
            val wmg = runCatching { wmgGetInstance?.invoke(null) }.getOrNull()
            if (wmg != null && wmgTrimMemory != null) {
                wmgTrimMemory.invoke(wmg, ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
            } else {
                trimMemory.invoke(null, ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
            }
            // Simeji自身のレベル40相当トリムを呼び、描画バッファと未使用画像キャッシュを解放する
            val singleton = singletonMethod?.invoke(null)
            if (singleton != null) {
                trimBackgroundMethod?.invoke(singleton)
            }
            changed()
        } catch (error: Exception) {
            report("error", error, null)
        } catch (error: LinkageError) {
            report("error", error, null)
        }
    }

    fun install(config: Bundle) {
        val loader = context.classLoader
        singletonMethod =
            config.getString("simeji_trim_singleton")?.let {
                DexMethod(it).getMethodInstance(loader).apply { isAccessible = true }
            }
        trimBackgroundMethod =
            config.getString("simeji_trim_bg")?.let {
                DexMethod(it).getMethodInstance(loader).apply { isAccessible = true }
            }

        val onWindowShown = InputMethodService::class.java.getDeclaredMethod("onWindowShown")
        val onWindowHidden = InputMethodService::class.java.getDeclaredMethod("onWindowHidden")

        handles +=
            module.hook(onWindowShown).intercept { chain ->
                main.post {
                    visible = true
                    main.removeCallbacks(trimTask)
                }
                chain.proceed()
            }
        handles +=
            module.hook(onWindowHidden).intercept { chain ->
                val result = chain.proceed()
                main.post {
                    visible = false
                    main.removeCallbacks(trimTask)
                    main.postDelayed(trimTask, TRIM_DELAY_MS)
                }
                result
            }
        module.beforeRetirement { true }
        module.onRetire {
            main.removeCallbacks(trimTask)
            handles.forEach { runCatching { it.unhook() } }
        }
    }

    private companion object {
        const val TRIM_DELAY_MS = 4_000L
    }
}
