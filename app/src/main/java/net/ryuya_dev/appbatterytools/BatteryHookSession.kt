package net.ryuya_dev.appbatterytools

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import dev.ryuya.xposedkit.AutoDeoptSession
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.lang.reflect.Method
import java.util.concurrent.locks.ReentrantReadWriteLock

/** プラットフォームコールバックを元の世代に維持しつつ保護モードでフックする。 */
internal class BatteryHookSession(private val framework: XposedInterface) {
    private val active = ReentrantReadWriteLock()
    private val readiness = ArrayList<() -> Boolean>()
    private val cleanup = ArrayList<() -> Unit>()
    @Volatile private var retired = false
    @Volatile private var autoDeopt: AutoDeoptSession? = null
    @Volatile private var hostClassLoader: ClassLoader? = null

    fun beginAutoDeopt(context: Context, moduleInfo: ApplicationInfo?, moduleVersion: Int) {
        retireAutoDeopt()
        val loader = context.classLoader
        hostClassLoader = loader
        autoDeopt =
            AutoDeoptSession(
                module = framework,
                loader = loader,
                moduleInfo = moduleInfo,
                moduleVersion = moduleVersion,
                feature = "app_battery_${context.packageName}",
                logTag = "AppBatteryTools",
            )
    }

    fun scheduleAutoDeopt(context: Context) {
        autoDeopt?.scheduleCallGraph(context)
    }

    fun retireAutoDeopt() {
        autoDeopt?.retire()
        autoDeopt = null
        hostClassLoader = null
    }

    fun hook(target: Executable) = Target(target)

    inner class Target(private val method: Executable) {
        fun intercept(callback: XposedInterface.Hooker): XposedInterface.HookHandle =
            framework
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    if (retired) chain.proceed()
                    else {
                        val lock = active.readLock()
                        lock.lock()
                        try {
                            if (retired) chain.proceed() else callback.intercept(chain)
                        } finally {
                            lock.unlock()
                        }
                    }
                }
                .also { recordHook(method) }
    }

    private fun recordHook(method: Executable) {
        val deopt = autoDeopt ?: return
        try {
            if (method is Method) deopt.record(method)
            // コンストラクタも同期処理の対象に含め、ホストが読み込んだクラスだけに限定する。
            val loader = hostClassLoader ?: return
            if (method.declaringClass.classLoader === loader) {
                deopt.deoptimizeClassesSync(method.declaringClass)
            }
        } catch (error: Throwable) {
            // 登録済みのフックを呼び出し側で解除できるよう、必ずハンドルを返す。
            runCatching {
                framework.log(Log.WARN, "AppBatteryTools", "最適化解除に失敗しました: $method", error)
            }
        }
    }

    fun beforeRetirement(test: () -> Boolean) {
        readiness.add(test)
    }

    fun onRetire(action: () -> Unit) {
        cleanup.add(action)
    }

    fun tryRetire(save: () -> Unit): Boolean {
        val lock = active.writeLock()
        if (!lock.tryLock()) return false
        try {
            if (!readiness.all { it() }) return false
            save()
            retired = true
        } finally {
            lock.unlock()
        }
        retireAutoDeopt()
        for (action in cleanup.asReversed()) {
            try {
                action()
            } catch (error: Exception) {
                framework.log(
                    Log.WARN,
                    "AppBatteryTools",
                    "Could not retire a host listener",
                    error,
                )
            }
        }
        cleanup.clear()
        readiness.clear()
        return true
    }
}
