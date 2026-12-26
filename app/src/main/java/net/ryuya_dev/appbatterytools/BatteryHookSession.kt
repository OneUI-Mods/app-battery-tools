package net.ryuya_dev.appbatterytools

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import dev.ryuya.xposedkit.AutoDeoptSession
import dev.ryuya.xposedkit.HookTransaction
import dev.ryuya.xposedkit.HotReloadGate
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean

/** プラットフォームコールバックを元の世代に維持しつつ保護モードでフックする。 */
internal class BatteryHookSession(private val framework: XposedInterface) {
    private class OnceHookHandle(private val delegate: XposedInterface.HookHandle) :
        XposedInterface.HookHandle by delegate {
        private val unhooked = AtomicBoolean(false)

        override fun unhook() {
            if (unhooked.compareAndSet(false, true)) delegate.unhook()
        }
    }

    private class ReadinessEntry(val test: () -> Boolean)

    private class NotReadySignal : Throwable(null, null, false, false)

    private val gate = HotReloadGate { error ->
        runCatching {
            framework.log(Log.WARN, "AppBatteryTools", "ホストリスナーの退役処理に失敗しました", error)
        }
    }
    private val readinessLock = Any()
    private val readiness = ArrayList<ReadinessEntry>()
    private val transactionLock = Any()
    private var activeTransaction: HookTransaction? = null
    @Volatile private var autoDeopt: AutoDeoptSession? = null
    @Volatile private var hostClassLoader: ClassLoader? = null

    init {
        gate.track()
    }

    val isRetired: Boolean
        get() = gate.isRetired

    /** 入れ子の登録をまとめ、最外側の登録が失敗した場合だけ逆順に取り消す。 */
    fun <T> transaction(block: () -> T): T {
        val created =
            synchronized(transactionLock) {
                if (activeTransaction != null) null
                else
                    HookTransaction { error ->
                        framework.log(Log.WARN, "AppBatteryTools", "フック登録の取り消しに失敗しました", error)
                    }
                        .also { activeTransaction = it }
            } ?: return block()
        var succeeded = false
        try {
            val result = block()
            created.commit()
            succeeded = true
            return result
        } finally {
            synchronized(transactionLock) { activeTransaction = null }
            if (!succeeded) created.rollback()
        }
    }

    fun beginAutoDeopt(context: Context, moduleInfo: ApplicationInfo?, moduleVersion: Int) {
        check(retireAutoDeopt())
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
        val session = autoDeopt ?: return
        gate.addRequiredRetireAction(session.asRetireHandle())
        session.scheduleCallGraph(context)
    }

    fun retireAutoDeopt(): Boolean {
        val session = autoDeopt ?: return true
        session.requestRetire()
        if (!session.awaitRetire()) return false
        autoDeopt = null
        hostClassLoader = null
        return true
    }

    fun hook(
        target: Executable,
        exceptionMode: XposedInterface.ExceptionMode = XposedInterface.ExceptionMode.PROTECTIVE,
    ) = Target(target, exceptionMode)

    inner class Target(
        private val method: Executable,
        private val exceptionMode: XposedInterface.ExceptionMode,
    ) {
        /** 登録失敗時の巻き戻しと世代交代のどちらでも一度だけ解除する。 */
        fun interceptUntilRetirement(callback: XposedInterface.Hooker) {
            val handle = intercept(callback)
            onRetire { handle.unhook() }
        }

        fun intercept(callback: XposedInterface.Hooker): XposedInterface.HookHandle {
            val handle =
                OnceHookHandle(
                    framework.hook(method).setExceptionMode(exceptionMode).intercept { chain ->
                        gate.invoke(chain) { callback.intercept(chain) }
                    },
                )
            synchronized(transactionLock) { activeTransaction?.addHook(handle) }
            recordHook(method)
            return handle
        }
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
        val entry = ReadinessEntry(test)
        synchronized(readinessLock) { readiness.add(entry) }
        synchronized(transactionLock) {
            activeTransaction?.addCleanup {
                synchronized(readinessLock) { readiness.remove(entry) }
            }
        }
    }

    fun onRetire(action: () -> Unit) {
        val executed = AtomicBoolean(false)
        val onceAction: () -> Unit = { if (executed.compareAndSet(false, true)) action() }
        val registration = gate.addRetireAction(onceAction)
        synchronized(transactionLock) {
            activeTransaction?.addCleanup {
                registration.cancel()
                onceAction()
            }
        }
    }

    fun tryRetire(save: () -> Unit): Boolean {
        if (gate.isFullyRetired) return false
        val retired =
            try {
                gate.tryRetire {
                    val ready = synchronized(readinessLock) { readiness.all { it.test() } }
                    // 停止できなければ旧フックを稼働させたまま、次の更新要求で再確認する。
                    if (!ready || !retireAutoDeopt()) throw NotReadySignal()
                    save()
                }
            } catch (_: NotReadySignal) {
                return false
            }
        if (retired) synchronized(readinessLock) { readiness.clear() }
        return retired
    }
}
