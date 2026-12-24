package net.ryuya_dev.appbatterytools

import android.content.Context
import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.inputmethod.EditorInfo
import io.github.libxposed.api.XposedInterface.HookHandle
import java.lang.reflect.Method
import org.luckypray.dexkit.wrap.DexMethod

/**
 * Simejiのキーボードが一定時間非表示のままになったときだけ、 CPUグリフキャッシュ・GPUキャッシュ・キーボード描画バッファ・未使用画像キャッシュ・Scudo空きプールを解放するフック。
 * Android Insets APIによるIME非表示遷移（hideWindow / onFinishInputView）も確実に捕捉し、
 * 定期タイマーや常駐サービスは追加せず、非表示ごとに1回だけ遅延実行する。
 */
internal class SimejiMemoryTrimHooks(
    private val module: BatteryHookSession,
    private val context: Context,
    private val report: (String, Throwable?, Int?) -> Unit,
    private val changed: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val handles = mutableListOf<HookHandle>()
    private var visible = false
    @Volatile private var retired = false

    private var singletonMethod: Method? = null
    private var trimBackgroundMethod: Method? = null

    private val trimTask = Runnable {
        if (retired || visible) return@Runnable
        try {
            // Insetsアニメーション経路ではDecorViewがVISIBLEのまま非表示になることがあるため、
            // コンテキストを維持したまま安全なtrimCachesを必ず実行し、不可視時は全面解放も行う。
            if (!PlatformGraphicsTrim.hasVisibleWindow()) {
                PlatformGraphicsTrim.trimCompleteIfHidden()
            } else {
                runCatching { PlatformGraphicsTrim.trimCaches() }
            }
            // Simeji自身のレベル40相当トリムを呼び、描画バッファと未使用画像キャッシュを解放する。
            val singleton = singletonMethod?.invoke(null)
            if (singleton != null) {
                trimBackgroundMethod?.invoke(singleton)
            }
            // 解放済みのScudoネイティブヒープ空きプールをOSへ返却する。
            runCatching { NativeHeapPurge.purge() }
            changed()
        } catch (error: Exception) {
            report("error", error, null)
        } catch (error: LinkageError) {
            report("error", error, null)
        }
    }

    private fun markVisible() {
        main.post {
            if (retired) return@post
            visible = true
            main.removeCallbacks(trimTask)
        }
    }

    private fun markHidden() {
        main.post {
            if (retired) return@post
            visible = false
            main.removeCallbacks(trimTask)
            main.postDelayed(trimTask, TRIM_DELAY_MS)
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

        val imsClass = InputMethodService::class.java
        module.onRetire {
            retired = true
            main.removeCallbacks(trimTask)
            handles.asReversed().forEach { runCatching { it.unhook() } }
            handles.clear()
        }
        handles +=
            module.hook(imsClass.getDeclaredMethod("onWindowShown")).intercept { chain ->
                markVisible()
                chain.proceed()
            }
        handles +=
            module.hook(imsClass.getDeclaredMethod("onWindowHidden")).intercept { chain ->
                val result = chain.proceed()
                markHidden()
                result
            }
        runCatching {
            val startInput =
                imsClass.getDeclaredMethod(
                    "onStartInputView",
                    EditorInfo::class.java,
                    Boolean::class.javaPrimitiveType,
                )
            handles +=
                module.hook(startInput).intercept { chain ->
                    markVisible()
                    chain.proceed()
                }
        }
        runCatching {
            val finishInput =
                imsClass.getDeclaredMethod("onFinishInputView", Boolean::class.javaPrimitiveType)
            handles +=
                module.hook(finishInput).intercept { chain ->
                    val result = chain.proceed()
                    markHidden()
                    result
                }
        }
        runCatching {
            val hideWindow = imsClass.getDeclaredMethod("hideWindow")
            handles +=
                module.hook(hideWindow).intercept { chain ->
                    val result = chain.proceed()
                    markHidden()
                    result
                }
        }
        // ホットリロード時点で既にキーボード非表示なら初回1回だけ遅延解放を予約する。
        main.post {
            if (retired) return@post
            if (!visible) {
                main.removeCallbacks(trimTask)
                main.postDelayed(trimTask, TRIM_DELAY_MS)
            }
        }
        module.beforeRetirement { true }
    }

    private companion object {
        const val TRIM_DELAY_MS = 4_000L
    }
}
