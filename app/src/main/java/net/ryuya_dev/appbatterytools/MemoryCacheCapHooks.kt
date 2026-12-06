package net.ryuya_dev.appbatterytools

import android.content.Context
import android.os.Bundle
import io.github.libxposed.api.XposedInterface.HookHandle
import org.luckypray.dexkit.wrap.DexMethod

/** 大容量RAM端末で常駐アプリの画像メモリキャッシュが過剰に膨らむのを防ぐため、 機能・描画品質を維持できる上限へ安全に丸めるポリシーとフック。 */
internal object MemoryCacheCapPolicy {
    /** 常駐オーバーレイ・ウィジェット描画で十分な画像メモリキャッシュ上限（16 MiB） */
    const val MAX_CACHE_BYTES_LONG: Long = 16L * 1024L * 1024L
    const val MAX_CACHE_BYTES_INT: Int = 16 * 1024 * 1024

    /** 指定サイズ（Long）が上限を超える場合のみ上限値へ丸める。 */
    fun capBytes(requested: Long, limit: Long = MAX_CACHE_BYTES_LONG): Long =
        if (requested > limit) limit else requested

    /** 指定サイズ（Int）が上限を超える場合のみ上限値へ丸める。 */
    fun capBytes(requested: Int, limit: Int = MAX_CACHE_BYTES_INT): Int =
        if (requested > limit) limit else requested
}

/** Dynamic Island (Coil) および KWGT の画像メモリキャッシュ上限を適正化するフック。 */
internal class MemoryCacheCapHooks(
    private val module: BatteryHookSession,
    private val context: Context,
    private val report: (String, Throwable?, Int?) -> Unit,
    private val changed: () -> Unit,
) {
    private val handles = mutableListOf<HookHandle>()

    /** Dynamic Island (mtisland) の画像メモリキャッシュ上限を 16 MiB に抑える。 */
    fun installIsland(config: Bundle) {
        val ctor =
            DexMethod(checkNotNull(config.getString("island_cache_ctor")))
                .getConstructorInstance(context.classLoader)
                .apply { isAccessible = true }
        handles +=
            module.hook(ctor).intercept { chain ->
                val rawSize = chain.args.getOrNull(0) as? Long
                if (rawSize != null) {
                    val capped = MemoryCacheCapPolicy.capBytes(rawSize)
                    if (capped != rawSize) {
                        val updatedArgs = chain.args.toTypedArray()
                        updatedArgs[0] = capped
                        changed()
                        return@intercept chain.proceed(updatedArgs)
                    }
                }
                chain.proceed()
            }
        module.beforeRetirement { true }
        module.onRetire { handles.forEach { runCatching { it.unhook() } } }
    }

    /** KWGT の画像メモリキャッシュ上限計算結果を 16 MiB 以下に抑える。 */
    fun installKwgt(config: Bundle) {
        val sizeMethod =
            DexMethod(checkNotNull(config.getString("kwgt_cache_size")))
                .getMethodInstance(context.classLoader)
                .apply { isAccessible = true }
        handles +=
            module.hook(sizeMethod).intercept { chain ->
                val result = chain.proceed()
                val rawSize = result as? Int ?: return@intercept result
                val capped = MemoryCacheCapPolicy.capBytes(rawSize)
                if (capped != rawSize) {
                    changed()
                    capped
                } else {
                    result
                }
            }
        module.beforeRetirement { true }
        module.onRetire { handles.forEach { runCatching { it.unhook() } } }
    }
}
