package net.ryuya_dev.appbatterytools

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.app.Service
import android.content.ComponentCallbacks2
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import io.github.libxposed.api.XposedInterface.HookHandle
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap

/** 大容量RAM端末でバックグラウンドアプリが解放しないGPUテクスチャ・スクラッチバッファ・ グリフキャッシュを、非表示の待機状態に限って安全に回収するポリシー。 */
internal object BackgroundGraphicsTrimPolicy {
    const val RULE: String = "android-bg-gpu-trim-v1"
    const val CONTRACT: String = "android-bg-gpu-trim"
    // Samsung Freecess がバックグラウンド 3〜5 秒でプロセスを凍結する前に回収を完了させるため 1.5 秒とする。
    const val IDLE_DELAY_MS: Long = 1_500L
    const val INITIAL_DELAY_MS: Long = 1_500L

    /** Android 17 で追加された整数引数を許容し、表示フラグが先頭にある形式だけを使う。 */
    fun visibilityMethod(type: Class<*>): Method? {
        val methods = type.declaredMethods
        for (name in listOf("handleAppVisibility", "dispatchAppVisibility")) {
            val match = methods.singleOrNull { method ->
                val parameters = method.parameterTypes
                method.name == name &&
                    method.returnType == Void.TYPE &&
                    parameters.firstOrNull() == Boolean::class.javaPrimitiveType &&
                    (parameters.size == 1 ||
                        (parameters.size == 2 && parameters[1] == Int::class.javaPrimitiveType))
            }
            if (match != null) return match
        }
        return null
    }

    /** 表示中Activityも可視ウィンドウも無い場合のみトリム対象とする。 */
    fun shouldTrim(startedActivities: Int, hasVisibleWindow: Boolean?): Boolean =
        startedActivities <= 0 && hasVisibleWindow == false
}

/** Android標準のプラットフォームAPIを用いて、プロセス内の未使用GPUキャッシュを安全に解放するヘルパ。 */
@SuppressLint(
    "BlockedPrivateApi",
    "DiscouragedPrivateApi",
    "SoonBlockedPrivateApi",
    "PrivateApi",
)
internal object PlatformGraphicsTrim {
    private val hardwareRendererClass: Class<*>? = runCatching {
        Class.forName("android.graphics.HardwareRenderer")
    }
        .getOrNull()

    private val trimCachesMethod: Method? = runCatching {
        hardwareRendererClass
            ?.getDeclaredMethod("trimCaches", Int::class.javaPrimitiveType)
            ?.apply { isAccessible = true }
    }
        .getOrNull()

    private val cacheTrimAll: Int? = runCatching {
        hardwareRendererClass
            ?.getDeclaredField("CACHE_TRIM_ALL")
            ?.apply { isAccessible = true }
            ?.getInt(null)
    }
        .getOrNull()

    private val trimMemoryMethod: Method? = runCatching {
        hardwareRendererClass
            ?.getDeclaredMethod("trimMemory", Int::class.javaPrimitiveType)
            ?.apply { isAccessible = true }
    }
        .getOrNull()

    private val windowManagerGlobalClass: Class<*>? = runCatching {
        Class.forName("android.view.WindowManagerGlobal")
    }
        .getOrNull()

    private val wmgGetInstance: Method? = runCatching {
        windowManagerGlobalClass?.getMethod("getInstance")
    }
        .getOrNull()

    private val wmgTrimMemory: Method? = runCatching {
        windowManagerGlobalClass?.getMethod("trimMemory", Int::class.javaPrimitiveType)
    }
        .getOrNull()

    private val wmgViewsField: Field? = runCatching {
        windowManagerGlobalClass?.getDeclaredField("mViews")?.apply { isAccessible = true }
    }
        .getOrNull()

    private val wmgLockField: Field? = runCatching {
        windowManagerGlobalClass?.getDeclaredField("mLock")?.apply { isAccessible = true }
    }
        .getOrNull()

    /** 取得不能は null とし、可視ウィンドウがないと確認できた場合だけ false を返す。 */
    fun hasVisibleWindow(): Boolean? = runCatching {
        val instance = wmgGetInstance?.invoke(null) ?: return null
        val lock = wmgLockField?.get(instance) ?: instance
        synchronized(lock) {
            val views = wmgViewsField?.get(instance) as? List<*> ?: return null
            views.any { (it as? View ?: return null).windowVisibility == View.VISIBLE }
        }
    }
        .getOrNull()

    /** レンダリングコンテキストを維持したまま、解放可能なGPUスクラッチ／テクスチャ／グリフキャッシュを回収する。 */
    fun trimCaches(): Boolean {
        val method = trimCachesMethod ?: return false
        val all = cacheTrimAll ?: return false
        method.invoke(null, all)
        return true
    }

    /** 可視ウィンドウ保護を持つWindowManagerGlobal経路を優先し、非表示プロセスの GPUコンテキストと描画キャッシュを解放する。 */
    @Suppress("DEPRECATION")
    fun trimCompleteIfHidden() {
        runCatching { trimCaches() }
        val wmg = runCatching { wmgGetInstance?.invoke(null) }.getOrNull()
        if (wmg != null && wmgTrimMemory != null) {
            wmgTrimMemory.invoke(wmg, ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        } else {
            trimMemoryMethod?.invoke(null, ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        }
        // 解放済みScudoネイティブヒープの空きプールもOSへ即時返却する。
        runCatching { NativeHeapPurge.purge() }
    }
}

/**
 * 重量サードパーティアプリが完全にバックグラウンドへ退避してから一定時間経過したとき、 未解放のGPUテクスチャ・グリフキャッシュ・非表示EGL/Vulkanコンテキストを解放するフック。
 * 音声再生・PiP・通知・スクロール状態は維持し、定期ポーリングや常駐サービスは追加しない。
 */
internal class BackgroundGraphicsTrimHooks(
    private val module: BatteryHookSession,
    private val app: Application,
    private val report: (String, Throwable?, Int?) -> Unit,
    private val changed: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    // ウィンドウの削除元がメインスレッド以外でも、表示中の判定を安全に行う。
    private val started =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap<Activity, Boolean>()))
    private val handles = mutableListOf<HookHandle>()
    @Volatile private var retired = false

    private val backgroundCheckTask = Runnable {
        if (!retired) scheduleIfBackground(BackgroundGraphicsTrimPolicy.IDLE_DELAY_MS)
    }

    private val trimTask = Runnable {
        if (retired) return@Runnable
        if (
            !BackgroundGraphicsTrimPolicy.shouldTrim(
                started.size,
                PlatformGraphicsTrim.hasVisibleWindow(),
            )
        ) {
            return@Runnable
        }
        try {
            PlatformGraphicsTrim.trimCompleteIfHidden()
            changed()
        } catch (error: Exception) {
            report("error", error, null)
        } catch (error: LinkageError) {
            report("error", error, null)
        }
    }

    fun install() {
        val callbacks =
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) =
                    Unit

                override fun onActivityStarted(activity: Activity) {
                    if (retired) return
                    started.add(activity)
                    main.removeCallbacks(trimTask)
                }

                override fun onActivityResumed(activity: Activity) {
                    if (retired) return
                    started.add(activity)
                    main.removeCallbacks(trimTask)
                }

                override fun onActivityPaused(activity: Activity) = Unit

                override fun onActivityStopped(activity: Activity) {
                    if (retired) return
                    started.remove(activity)
                    scheduleIfBackground(BackgroundGraphicsTrimPolicy.IDLE_DELAY_MS)
                }

                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) =
                    Unit

                override fun onActivityDestroyed(activity: Activity) {
                    if (retired) return
                    started.remove(activity)
                    scheduleIfBackground(BackgroundGraphicsTrimPolicy.IDLE_DELAY_MS)
                }
            }

        module.onRetire {
            retired = true
            // 専用ハンドラに残る初回確認と、ウィンドウの非表示確認も解除する。
            main.removeCallbacksAndMessages(null)
            handles.asReversed().forEach { runCatching { it.unhook() } }
            handles.clear()
            runCatching { app.unregisterActivityLifecycleCallbacks(callbacks) }
            started.clear()
        }
        app.registerActivityLifecycleCallbacks(callbacks)
        // Google Discover のような非Activityオーバーレイウィンドウの非表示遷移も拾ってGPUキャッシュを回収する。
        installWindowVisibilityHooks()
        // ホットリロード時点で既にバックグラウンド待機中のプロセスも初回1回だけ回収対象とする。
        main.post {
            if (retired) return@post
            if (started.isEmpty() && PlatformGraphicsTrim.hasVisibleWindow() == false) {
                scheduleIfBackground(BackgroundGraphicsTrimPolicy.INITIAL_DELAY_MS)
            }
        }
        module.beforeRetirement { true }
    }

    /** オーバーレイウィンドウの非表示化・削除イベントをフックし、バックグラウンド回収を予約する。 */
    @SuppressLint(
        "BlockedPrivateApi",
        "DiscouragedPrivateApi",
        "SoonBlockedPrivateApi",
        "PrivateApi",
    )
    private fun installWindowVisibilityHooks() {
        runCatching {
            val viewRootClass = Class.forName("android.view.ViewRootImpl")
            val visibilityMethod =
                BackgroundGraphicsTrimPolicy.visibilityMethod(viewRootClass) ?: return@runCatching
            handles +=
                module.hook(visibilityMethod).intercept { chain ->
                    val result = chain.proceed()
                    if (retired) return@intercept result
                    val visible = chain.args.getOrNull(0) as? Boolean
                    if (visible == true) {
                        main.removeCallbacks(trimTask)
                    } else if (visible == false) {
                        postBackgroundCheck()
                    }
                    result
                }
        }
        runCatching {
            val wmgClass = Class.forName("android.view.WindowManagerGlobal")
            val removeView =
                wmgClass.getDeclaredMethod(
                    "removeView",
                    View::class.java,
                    Boolean::class.javaPrimitiveType,
                )
            handles +=
                module.hook(removeView).intercept { chain ->
                    val result = chain.proceed()
                    postBackgroundCheck()
                    result
                }
        }
        // SmartCapture のような非Activityサービス完了時にも、可視ウィンドウが無ければ遅延回収を予約する。
        runCatching {
            val serviceDestroy = Service::class.java.getDeclaredMethod("onDestroy")
            handles +=
                module.hook(serviceDestroy).intercept { chain ->
                    val result = chain.proceed()
                    postBackgroundCheck()
                    result
                }
        }
    }

    private fun postBackgroundCheck() {
        if (retired || started.isNotEmpty()) return
        main.removeCallbacks(backgroundCheckTask)
        main.post(backgroundCheckTask)
    }

    private fun scheduleIfBackground(delayMs: Long) {
        if (retired || started.isNotEmpty()) return
        main.removeCallbacks(trimTask)
        main.postDelayed(trimTask, delayMs)
    }
}

/**
 * Dynamic Island (mtisland) の常時表示ピルを維持したまま、通知展開・アニメーション後に
 * 蓄積する解放可能なGPUスクラッチレンダーターゲット（数十MB）を遅延回収するフック。
 */
@SuppressLint("BlockedPrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi", "PrivateApi")
internal class IslandGraphicsTrimHooks(
    private val module: BatteryHookSession,
    private val report: (String, Throwable?, Int?) -> Unit,
    private val changed: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val handles = mutableListOf<HookHandle>()
    @Volatile private var retired = false

    private val trimTask = Runnable {
        if (retired) return@Runnable
        try {
            // 可視ピルの描画コンテキストは維持したまま、解放可能なスクラッチGPUテクスチャと未使用ネイティブヒープを回収する。
            val trimmed = PlatformGraphicsTrim.trimCaches()
            val purged = runCatching { NativeHeapPurge.purge() }.getOrDefault(false)
            if (trimmed || purged) {
                changed()
            }
        } catch (error: Exception) {
            report("error", error, null)
        } catch (error: LinkageError) {
            report("error", error, null)
        }
    }

    private val scratch = IdleTrimTask(main, trimTask)

    fun install() {
        val wmgClass = Class.forName("android.view.WindowManagerGlobal")
        val updateLayout =
            wmgClass.getDeclaredMethod(
                "updateViewLayout",
                View::class.java,
                ViewGroup.LayoutParams::class.java,
            )
        val removeView =
            wmgClass.getDeclaredMethod(
                "removeView",
                View::class.java,
                Boolean::class.javaPrimitiveType,
            )
        module.onRetire {
            retired = true
            scratch.retire()
            handles.asReversed().forEach { runCatching { it.unhook() } }
            handles.clear()
        }
        handles +=
            module.hook(updateLayout).intercept { chain ->
                val result = chain.proceed()
                scratch.schedule(LAYOUT_IDLE_DELAY_MS)
                result
            }
        handles +=
            module.hook(removeView).intercept { chain ->
                val result = chain.proceed()
                scratch.schedule(LAYOUT_IDLE_DELAY_MS)
                result
            }
        // ホットリロード／起動直後に既存のスクラッチ蓄積も1回回収する。
        scratch.schedule(INITIAL_DELAY_MS)
        module.beforeRetirement { true }
    }

    private companion object {
        const val LAYOUT_IDLE_DELAY_MS: Long = 5_000L
        const val INITIAL_DELAY_MS: Long = 4_000L
    }
}
