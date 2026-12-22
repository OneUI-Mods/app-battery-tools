package net.ryuya_dev.appbatterytools

import android.app.Application
import android.app.BroadcastOptions
import android.app.Instrumentation
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import io.github.libxposed.api.XposedInterface.HookHandle
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.HotReloadedParam
import io.github.libxposed.api.XposedModuleInterface.HotReloadingParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.util.IdentityHashMap
import net.ryuya_dev.appbatterytools.startup.FirstUnlockGate

/** 対象アプリの初期化とホットリロードを管理し、許可されたフックを登録する。 */
class HookEntry : XposedModule() {
    private var areaSettingsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var lifecyclePrepared = false
    private var initialized = false
    private val firstUnlock = FirstUnlockGate()
    private val session = BatteryHookSession(this)
    private val main = Handler(Looper.getMainLooper())
    private var readyHost: Context? = null
    private var onInstalled: (() -> Unit)? = null
    @Volatile private var reconnectHost: Context? = null
    @Volatile private var retired = false
    private var accessRequested = false
    private var discoveryObserver: ContentObserver? = null
    private var storeHooks: GalaxyStoreHooks? = null
    private var storeState: Array<*>? = null
    private var activeGuard: AppCrashGuard? = null
    private var healthyRunnable: Runnable? = null

    override fun onPackageReady(param: PackageReadyParam) {
        NativeHeapPurge.configure(moduleApplicationInfo)
        Log.i(
            "AppBatteryTools",
            "PackageReady ${param.packageName}; build=${BuildConfig.VERSION_CODE}",
        )
        if (param.isFirstPackage && Targets.find(param.packageName) == null) {
            // フレームワーク側のスコープに含まれていても、対象外のプロセスではモジュールを切り離す。
            detach()
            return
        }
        if (
            param.packageName == Targets.GALAXY_STORE &&
                Application.getProcessName() != Targets.GALAXY_STORE
        ) {
            if (param.isFirstPackage) detach()
            return
        }
        if (lifecyclePrepared || Targets.find(param.packageName) == null) return
        lifecyclePrepared = true
        if (param.packageName == Targets.GOVEE) {
            // 保護された起動処理がリフレクションで Application.attach を呼ぶため、
            // 起動処理と Instrumentation へのフックを避け、アプリ生成後に一度だけ確認する。
            Handler(Looper.getMainLooper()).post {
                val ready = currentApplication()
                if (ready?.baseContext != null && ready.packageName == Targets.GOVEE) {
                    initialize(ready)
                } else Log.w("AppBatteryTools", "Protected application was not ready")
            }
            return
        }
        val application = currentApplication()
        if (application?.baseContext != null && Targets.find(application.packageName) != null) {
            initialize(application)
            return
        }
        session
            .hook(Application::class.java.getDeclaredMethod("attach", Context::class.java))
            .intercept { chain ->
                val result = chain.proceed()
                initialize(chain.args[0] as Context)
                result
            }
        // API 102 では Application.attach の後に PackageReady が届く場合がある。
        // onCreate を上書きしたアプリでも、その呼び出しは Instrumentation を通る。
        session
            .hook(
                Instrumentation::class
                    .java
                    .getDeclaredMethod("callApplicationOnCreate", Application::class.java),
            )
            .intercept { chain ->
                val context = chain.args[0] as Application
                initialize(context)
                chain.proceed()
            }
    }

    override fun onHotReloading(param: HotReloadingParam): Boolean =
        MainThreadReload.run(main) handOff@{
            val context = readyHost ?: reconnectHost ?: return@handOff false
            if (
                !session.tryRetire {
                    val state = storeHooks?.handoff()
                    param.setSavedInstanceState(
                        if (state == null) context else arrayOf(context, state),
                    )
                }
            )
                return@handOff false
            retired = true
            cancelHealthyTimer()
            activeGuard = null
            discoveryObserver?.let {
                runCatching { context.contentResolver.unregisterContentObserver(it) }
                discoveryObserver = null
            }
            main.removeCallbacksAndMessages(null)
            onInstalled = null
            true
        }

    override fun onHotReloaded(param: HotReloadedParam) {
        NativeHeapPurge.configure(moduleApplicationInfo)
        val saved = param.savedInstanceState
        val handoff = saved as? Array<*>
        val context = requireNotNull((handoff?.getOrNull(0) ?: saved) as? Context)
        storeState = handoff?.getOrNull(1) as? Array<*>
        check(Targets.find(context.packageName) != null)
        val oldHooks = param.oldHookHandles
        reconnectHost = context
        check(
            MainThreadReload.run(main) {
                lifecyclePrepared = true
                onInstalled = {
                    reconnectHost = null
                    oldHooks.forEach { it.unhook() }
                    Log.i(
                        "AppBatteryTools",
                        "ONEUI_MODS_HOT_RELOAD package=${BuildConfig.APPLICATION_ID} " +
                            "version=${BuildConfig.VERSION_CODE} pid=${Process.myPid()}",
                    )
                }
                initialize(context)
                true
            },
        ) {
            "Battery host main thread was unavailable"
        }
    }

    private fun currentApplication(): Application? =
        try {
            Class.forName("android.app.ActivityThread")
                .getDeclaredMethod("currentApplication")
                .invoke(null) as? Application
        } catch (_: ReflectiveOperationException) {
            null
        }

    private fun initialize(context: Context) {
        if (retired || initialized || Targets.find(context.packageName) == null) return
        firstUnlock.run(context) { initializeUnlocked(context) }
    }

    private fun initializeUnlocked(context: Context) {
        if (retired || initialized) return
        try {
            tryInstall(context)
        } catch (error: Exception) {
            if (!accessRequested) {
                accessRequested = true
                val request =
                    Intent(ConfigurationAccess.REQUEST)
                        .setComponent(
                            ComponentName(
                                BuildConfig.APPLICATION_ID,
                                ConfigurationAccessReceiver::class.java.name,
                            ),
                        )
                context.sendOrderedBroadcast(
                    request,
                    null,
                    BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle(),
                    object : BroadcastReceiver() {
                        override fun onReceive(ignored: Context?, intent: Intent?) {
                            try {
                                tryInstall(context)
                            } catch (failure: Exception) {
                                report(context, "error", failure)
                            }
                        }
                    },
                    Handler(Looper.getMainLooper()),
                    0,
                    null,
                    null,
                )
            } else report(context, "error", error)
        } catch (error: LinkageError) {
            report(context, "error", error)
        }
    }

    private fun tryInstall(context: Context) {
        // 別の初期化経路で登録が完了した後に権限の応答が届く場合がある。
        if (retired || initialized) return
        if (install(context)) {
            discoveryObserver?.let(context.contentResolver::unregisterContentObserver)
            discoveryObserver = null
            finishInstallation(context)
            return
        }
        if (discoveryObserver != null) return
        val observer =
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    initializeUnlocked(context)
                }
            }
        context.contentResolver.registerContentObserver(ModuleProvider.URI, false, observer)
        discoveryObserver = observer
        // 初回の読み取りから監視登録までの間に探索が完了した場合に備える。
        if (install(context)) {
            context.contentResolver.unregisterContentObserver(observer)
            discoveryObserver = null
            finishInstallation(context)
        }
    }

    private fun finishInstallation(context: Context) {
        initialized = true
        readyHost = context
        session.scheduleAutoDeopt(context)
        scheduleHealthyConfirmation()
        onInstalled?.also { onInstalled = null }?.invoke()
    }

    /** 起動から 15 秒間の安定稼働後にクラッシュガードの未完了状態を解除するタイマーを予約する。 */
    private fun scheduleHealthyConfirmation() {
        cancelHealthyTimer()
        val guard = activeGuard ?: return
        val pid = Process.myPid()
        val task = Runnable {
            healthyRunnable = null
            if (retired) return@Runnable
            runCatching { guard.healthy(pid) }
                .onFailure { error ->
                    Log.w(
                        "AppBatteryTools",
                        "Failed to mark CrashGuard healthy: ${error.javaClass.simpleName}",
                    )
                }
        }
        healthyRunnable = task
        main.postDelayed(task, AppCrashGuard.HEALTHY_DELAY_MS)
    }

    /** ホットリロード時や再予約時に旧世代の 15 秒安定確認タイマーを解除する。 */
    private fun cancelHealthyTimer() {
        healthyRunnable?.let(main::removeCallbacks)
        healthyRunnable = null
    }

    /** フック登録の中止（プロセス自体は生存）時に未完了フラグを取り下げる。 */
    private fun disarmActiveGuard() {
        cancelHealthyTimer()
        val guard = activeGuard ?: return
        activeGuard = null
        runCatching { guard.disarm(Process.myPid()) }
    }

    /** 対象ホスト向け CrashGuard の判定を行い、フック登録の可否を返す。 */
    private fun armCrashGuard(context: Context, config: Bundle): Boolean {
        val guard = AppCrashGuard.forHost(context)
        val resetEpoch = config.getLong(ModuleProvider.KEY_RESET_EPOCH, 0L)
        val decision = runCatching {
            guard.arm(
                moduleVersion = BuildConfig.VERSION_CODE,
                hostVersion = AppCrashGuard.hostVersionCode(context),
                fingerprint = AppCrashGuard.currentFingerprint(),
                resetEpoch = resetEpoch,
                pid = Process.myPid(),
                exits = AppCrashGuard.collectExitRecords(context),
            )
        }
            .getOrElse { error ->
                Log.w(
                    "AppBatteryTools",
                    "CrashGuard storage unavailable: ${error.javaClass.simpleName}",
                )
                return true
            }
        if (!decision.allowed) {
            activeGuard = null
            report(context, "guard_blocked")
            Log.w(
                "AppBatteryTools",
                "CrashGuard blocked hooks for ${context.packageName} crashes=${decision.crashes}",
            )
            return false
        }
        activeGuard = guard
        return true
    }

    /** モジュール更新時の道連れ終了を防ぐため不安定クライアントで ModuleProvider を呼び出す。 */
    private fun callModuleProvider(
        context: Context,
        method: String,
        arg: String?,
        extras: Bundle?,
    ): Bundle? =
        context.contentResolver.acquireUnstableContentProviderClient(ModuleProvider.URI)?.use {
            client ->
            client.call(method, arg, extras)
        }

    private fun install(context: Context): Boolean {
        val config = callModuleProvider(context, "settings", context.packageName, null)
        if (config == null || !config.getBoolean("ready")) {
            val pending =
                config == null || DiscoveryReadiness.pending(config.getString("discovery"))
            report(context, if (pending) "not_ready" else "unsupported")
            return !pending
        }
        val enabled =
            config.getBoolean("enabled") &&
                when (context.packageName) {
                    Targets.GALAXY_STORE -> config.getBoolean(Targets.STORE_BANNER)
                    Targets.DIGIPOLICE -> config.getBoolean("digipolice")
                    else ->
                        Targets.find(context.packageName)?.options?.any {
                            config.getBoolean(it.key)
                        } == true
                }
        // Galaxy Store は無効化時も旧世代から引き継いだ状態を復元する。
        val restoreStore = context.packageName == Targets.GALAXY_STORE && storeState != null
        if (!enabled && !restoreStore) {
            report(context, "disabled")
            return true
        }
        if (!armCrashGuard(context, config)) return true
        try {
            // 起動時のフックを除外し、ここから対象アプリのフックだけを記録する。
            session.beginAutoDeopt(
                context,
                runCatching { moduleApplicationInfo }.getOrNull(),
                BuildConfig.VERSION_CODE,
            )
            // 解析結果が現在インストールされている APK のものか確認する。
            check(config.getString("apk") == context.applicationInfo.sourceDir)
            fun reportHook(state: String, error: Throwable?, count: Int?) =
                report(context, state, error, count)

            when (context.packageName) {
                Targets.GALAXY_STORE -> {
                    val hooks =
                        GalaxyStoreHooks(session, context, enabled, storeState, ::reportHook)
                    hooks.install(config)
                    storeHooks = hooks
                    storeState = null
                }
                Targets.DIGIPOLICE -> installDigiPolice(context, config)
                else -> ExtraHooks(session, context, ::reportHook).install(config)
            }
        } catch (error: Throwable) {
            session.retireAutoDeopt()
            disarmActiveGuard()
            throw error
        }
        return true
    }

    /** 元の引数と戻り値を維持し、エリアサービス自身が登録した位置情報の購読だけを解除する。 */
    private fun installDigiPolice(context: Context, config: Bundle) {
        val loader = context.classLoader
        fun type(key: String) = Class.forName(checkNotNull(config.getString(key)), false, loader)
        val service = type("service")
        check(Service::class.java.isAssignableFrom(service))
        val client = type("client")
        val callback = type("callback")
        val request =
            Class.forName("com.google.android.gms.location.LocationRequest", false, loader)
        val register =
            client.getDeclaredMethod(
                checkNotNull(config.getString("register")),
                request,
                callback,
                Looper::class.java,
            )
        val remove = client.getDeclaredMethod(checkNotNull(config.getString("remove")), callback)
        check(
            register.returnType == remove.returnType &&
                register.returnType.name == config.getString("task"),
        )
        val start =
            service.getDeclaredMethod(
                "onStartCommand",
                Intent::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
            )
        val destroy =
            try {
                service.getDeclaredMethod("onDestroy")
            } catch (_: NoSuchMethodException) {
                Service::class.java.getDeclaredMethod("onDestroy")
            }
        remove.isAccessible = true
        val owner = ThreadLocal<Any?>()
        var healthy = true
        val preferences =
            context.getSharedPreferences(Targets.AREA_PREFERENCES, Context.MODE_PRIVATE)
        val settingsReviewed = config.getString("area_guard") == "reviewed"
        fun suppressAreaService(): Boolean {
            val stored =
                try {
                    if (preferences.contains(Targets.AREA_KEY))
                        preferences.getBoolean(Targets.AREA_KEY, true)
                    else null
                } catch (_: ClassCastException) {
                    null
                }
            return AreaPolicy.shouldSuppress(settingsReviewed, stored)
        }
        val main = Handler(Looper.getMainLooper())
        // 起動期限内の startForeground を妨げないよう、元の onStartCommand が完了したサービスだけを停止する。
        val promoted = IdentityHashMap<Service, Int>()
        fun stopPromotedService(instance: Service, startId: Int) {
            try {
                instance.stopForeground(Service.STOP_FOREGROUND_REMOVE)
                instance.stopSelf(startId)
                report(context, "suppressed")
            } catch (error: Exception) {
                report(context, "error", error)
            }
        }
        val stopDisabledService = Runnable {
            if (suppressAreaService()) {
                for ((instance, startId) in promoted.entries.toList()) stopPromotedService(
                    instance,
                    startId,
                )
            }
        }
        val leases =
            LocationLeases<Any, Any, Any>(
                { c, listener ->
                    remove.invoke(c, listener)
                    Unit
                },
                { error -> report(context, "error", error) },
            )
        val installed = mutableListOf<HookHandle>()
        try {
            for (method in listOf("startForegroundService", "startService")) {
                installed +=
                    session
                        .hook(
                            ContextWrapper::class
                                .java
                                .getDeclaredMethod(method, Intent::class.java),
                        )
                        .intercept { chain ->
                            val component = (chain.args[0] as? Intent)?.component
                            if (
                                component?.packageName == Targets.DIGIPOLICE &&
                                    component.className == service.name &&
                                    suppressAreaService()
                            ) {
                                // サービス生成前に抑止するため、フォアグラウンドへの移行期限は発生しない。
                                report(context, "suppressed")
                                component
                            } else chain.proceed()
                        }
            }
            installed +=
                session.hook(register).intercept { chain ->
                    val current = owner.get()
                    val result = chain.proceed()
                    if (current != null && healthy) {
                        try {
                            leases.registered(
                                current,
                                checkNotNull(chain.thisObject),
                                checkNotNull(chain.args[1]),
                            )
                        } catch (error: Exception) {
                            healthy = false
                            report(context, "error", error)
                        }
                    }
                    result
                }
            installed +=
                session.hook(start).intercept { chain ->
                    val instance = chain.thisObject as Service
                    val previous = owner.get()
                    if (healthy) {
                        leases.start(instance)
                        owner.set(instance)
                    }
                    val result =
                        try {
                            chain.proceed()
                        } finally {
                            owner.set(previous)
                        }
                    val startId = chain.args[2] as Int
                    promoted[instance] = startId
                    if (suppressAreaService()) {
                        // システムや外部からの起動では、純正のフォアグラウンド移行が終わってから停止する。
                        stopPromotedService(instance, startId)
                        Service.START_NOT_STICKY
                    } else result
                }
            installed +=
                session.hook(destroy).intercept { chain ->
                    try {
                        chain.proceed()
                    } finally {
                        if (service.isInstance(chain.thisObject)) {
                            promoted.remove(chain.thisObject)
                            val result = leases.stop(checkNotNull(chain.thisObject))
                            if (result.requested > 0 && result.failed == 0)
                                report(context, "removal_requested", released = result.requested)
                        }
                    }
                }
            if (settingsReviewed) {
                areaSettingsListener =
                    SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                        if (key == Targets.AREA_KEY && suppressAreaService()) {
                            main.removeCallbacks(stopDisabledService)
                            main.post(stopDisabledService)
                        }
                    }
                preferences.registerOnSharedPreferenceChangeListener(areaSettingsListener)
            }
            session.beforeRetirement { promoted.isEmpty() && leases.isIdle() }
            session.onRetire {
                main.removeCallbacks(stopDisabledService)
                areaSettingsListener?.let(preferences::unregisterOnSharedPreferenceChangeListener)
                areaSettingsListener = null
            }
            report(context, "active")
        } catch (error: Throwable) {
            // 登録に失敗した場合は、途中まで登録したフックとリスナーを解除する。
            for (handle in installed.asReversed()) runCatching { handle.unhook() }
            areaSettingsListener?.let(preferences::unregisterOnSharedPreferenceChangeListener)
            areaSettingsListener = null
            main.removeCallbacks(stopDisabledService)
            throw error
        }
    }

    private fun report(
        context: Context,
        state: String,
        error: Throwable? = null,
        released: Int? = null,
    ) {
        try {
            callModuleProvider(
                context,
                "report",
                context.packageName,
                Bundle().apply {
                    putString("state", state)
                    if (error != null) putString("error", error.javaClass.simpleName)
                    released?.let { putInt("released", it) }
                },
            )
        } catch (unavailable: Exception) {
            Log.w(
                "AppBatteryTools",
                "Diagnostic provider unavailable: ${unavailable.javaClass.simpleName}",
            )
        }
    }
}
