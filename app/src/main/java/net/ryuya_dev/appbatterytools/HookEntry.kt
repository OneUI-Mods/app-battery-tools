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
import dev.ryuya.xposedkit.PendingOldHooks
import dev.ryuya.xposedkit.ProcessGuards
import io.github.libxposed.api.XposedInterface.HookHandle
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.HotReloadedParam
import io.github.libxposed.api.XposedModuleInterface.HotReloadingParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.lang.reflect.InvocationTargetException
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean
import net.ryuya_dev.appbatterytools.startup.FirstUnlockGate
import net.ryuya_dev.appbatterytools.startup.guardStartup

/** attach 直後は Context 側の参照が未設定でも、呼び出し先の Application は既に使える。 */
internal inline fun <T : Any> startupApplication(attached: T?, fallback: () -> T?): T? =
    attached ?: fallback()

/** リフレクションの例外だけを順に展開し、ログと診断情報に同じ原因を使う。 */
internal inline fun describeHookError(error: Throwable, log: (Throwable) -> Unit): String {
    val cause =
        generateSequence(error) { (it as? InvocationTargetException)?.targetException }.last()
    log(cause)
    val detail = cause.message?.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
    return "${cause.javaClass.simpleName}$detail".take(200)
}

/** 初期化の受理と登録完了の順序が逆でも、起動用フックを一度だけ解除する。 */
internal class BootstrapHooks {
    private val bootstrapHandles = ArrayList<HookHandle>(2)
    @Volatile
    var released = false
        private set

    fun track(handle: HookHandle) {
        synchronized(this) {
            if (!released) {
                bootstrapHandles.add(handle)
                return
            }
        }
        guardStartup { handle.unhook() }
    }

    fun release(): Boolean {
        val handles =
            synchronized(this) {
                if (released) return false
                released = true
                bootstrapHandles.toList().also { bootstrapHandles.clear() }
            }
        for (handle in handles) guardStartup { handle.unhook() }
        return true
    }
}

/** 対象アプリの初期化とホットリロードを管理し、許可されたフックを登録する。 */
class HookEntry : XposedModule() {
    private var lifecyclePrepared = false
    private val reconnectScheduled = AtomicBoolean()
    private var initialized = false
    private val bootstrap = BootstrapHooks()
    private var startupApks: InstalledApks? = null
    private val firstUnlock = FirstUnlockGate()
    private val session = BatteryHookSession(this)
    private val pendingOldHooks = PendingOldHooks { error ->
        Log.w("AppBatteryTools", "旧世代フックの解除に失敗しました", error)
    }
    private val main = Handler(Looper.getMainLooper())
    private var readyHost: Context? = null
    private var onInstalled: (() -> Unit)? = null
    @Volatile private var reconnectHost: Context? = null
    @Volatile private var retired = false
    private val reportWorkerDelegate = lazy {
        BackgroundExecutors.serial("BatteryReport", daemon = true, idleMillis = 1_000)
    }
    private val reportWorker by reportWorkerDelegate
    private var accessRequested = false
    private var discoveryObserver: ContentObserver? = null
    private var storeHooks: GalaxyStoreHooks? = null
    private var storeState: Array<*>? = null
    private var activeGuard: AppCrashGuard? = null
    private var healthyRunnable: Runnable? = null

    override fun onPackageReady(param: PackageReadyParam): Unit = guardStartup {
        if (retired || lifecyclePrepared) return
        if (ProcessGuards.isIsolatedProcess()) {
            if (param.isFirstPackage) detach()
            return
        }
        val processName = runCatching { Application.getProcessName() }.getOrNull()
        val target = Targets.find(param.packageName)
        // 共有 UID では対象パッケージが後から読み込まれることもある。
        if (
            target == null ||
                !ProcessGuards.isEligibleAppProcess(
                    packageName = param.packageName,
                    processName = processName,
                    isFirstPackage = true,
                    requireMainProcess =
                        param.packageName == Targets.GALAXY_STORE ||
                            param.packageName == Targets.SYSTEMUI,
                )
        )
            return
        val appInfo = param.applicationInfo
        val apks = InstalledApks(appInfo)
        val protection = ProtectedAppDetector.detect(appInfo, apks)
        if (protection != null) {
            Log.w(
                "AppBatteryTools",
                "保護機構(${protection.name})を検出したため ${param.packageName} へのフックをスキップします",
            )
            if (param.isFirstPackage) detach()
            return
        }
        NativeHeapPurge.configure(moduleApplicationInfo)
        Log.i(
            "AppBatteryTools",
            "PackageReady ${param.packageName}; build=${BuildConfig.VERSION_CODE}",
        )
        lifecyclePrepared = true
        startupApks = apks
        val defer = param.packageName == Targets.GOVEE || param.packageName == Targets.SYSTEMUI
        if (!defer) {
            val application = currentApplication()
            if (application?.baseContext != null && application.packageName == target.packageName) {
                initialize(application)
                if (bootstrap.released) return
            }
        }
        // 未確認の世代には起動用フックも張らず、アプリ生成後に設定取得と併せて確認する。
        if (defer || !approvedForBootstrap(apks)) {
            main.post {
                guardStartup {
                    val ready = currentApplication()
                    if (ready?.baseContext != null && ready.packageName == target.packageName) {
                        initialize(ready)
                    } else Log.w("AppBatteryTools", "対象アプリの準備が完了していません")
                }
            }
            return
        }
        session
            .hook(Application::class.java.getDeclaredMethod("attach", Context::class.java))
            .intercept { chain ->
                val result = chain.proceed()
                guardStartup {
                    val context = chain.args[0] as Context
                    if (context.packageName == target.packageName) {
                        initialize(context, chain.thisObject as? Application)
                    }
                }
                result
            }
            .also(bootstrap::track)
        if (bootstrap.released) return
        // API 102 では Application.attach の後に PackageReady が届く場合がある。
        // onCreate を上書きしたアプリでも、その呼び出しは Instrumentation を通る。
        session
            .hook(
                Instrumentation::class
                    .java
                    .getDeclaredMethod("callApplicationOnCreate", Application::class.java),
            )
            .intercept { chain ->
                guardStartup {
                    val app = chain.args[0] as Application
                    if (app.packageName == target.packageName) initialize(app)
                }
                chain.proceed()
            }
            .also(bootstrap::track)
    }

    private fun approvedForBootstrap(apks: InstalledApks): Boolean = runCatching {
        getRemotePreferences(ProtectedAppDetector.CHECKED_APKS).getBoolean(apks.token, false)
    }
        .getOrDefault(false)

    override fun onHotReloading(param: HotReloadingParam): Boolean =
        MainThreadReload.retire(main) handOff@{
            if (retired) return@handOff false
            val context = readyHost ?: reconnectHost ?: return@handOff false
            if (
                !session.tryRetire {
                    val state = storeHooks?.handoff() ?: storeState
                    param.setSavedInstanceState(
                        if (state == null) context else arrayOf(context, state),
                    )
                }
            )
                return@handOff false
            retired = true
            bootstrap.release()
            synchronized(reportWorkerDelegate) {
                if (reportWorkerDelegate.isInitialized()) reportWorker.shutdown()
            }
            firstUnlock.cancel()
            pendingOldHooks.unhookAll()
            disarmActiveGuard()
            stopObservingDiscovery(context)
            main.removeCallbacksAndMessages(null)
            onInstalled = null
            true
        }

    override fun onHotReloaded(param: HotReloadedParam): Unit = guardStartup {
        if (!reconnectScheduled.compareAndSet(false, true)) return
        pendingOldHooks.track(param.oldHookHandles)
        var accepted = false
        try {
            val saved = param.savedInstanceState
            val handoff = saved as? Array<*>
            val context = requireNotNull((handoff?.getOrNull(0) ?: saved) as? Context)
            // 更新で対象から外れたホストでは finally で旧フックだけを解除する。
            if (Targets.find(context.packageName) == null) return
            val appInfo = context.applicationInfo
            val apks = InstalledApks(appInfo)
            val protection = ProtectedAppDetector.detect(appInfo, apks)
            if (protection != null) {
                Log.w(
                    "AppBatteryTools",
                    "保護機構(${protection.name})を検出したため ${context.packageName} への再接続をスキップします",
                )
                return
            }
            NativeHeapPurge.configure(moduleApplicationInfo)
            startupApks = apks
            storeState = handoff?.getOrNull(1) as? Array<*>
            reconnectHost = context
            accepted =
                MainThreadReload.install(main, { !retired && reconnectHost === context }) {
                    guardStartup {
                        lifecyclePrepared = true
                        onInstalled = {
                            reconnectHost = null
                            Log.i(
                                "AppBatteryTools",
                                "ONEUI_MODS_HOT_RELOAD package=${BuildConfig.APPLICATION_ID} " +
                                    "version=${BuildConfig.VERSION_CODE} pid=${Process.myPid()}",
                            )
                        }
                        pendingOldHooks.unhookAfter { initialize(context) }
                    }
                }
            check(accepted) { "メインスレッドへの再接続を予約できませんでした" }
        } finally {
            if (!accepted) {
                pendingOldHooks.unhookAll()
                reconnectScheduled.set(false)
            }
        }
    }

    private fun currentApplication(): Application? =
        try {
            Class.forName("android.app.ActivityThread")
                .getDeclaredMethod("currentApplication")
                .invoke(null) as? Application
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        }

    private fun initialize(context: Context, attached: Application? = null): Unit = guardStartup {
        if (retired || initialized || Targets.find(context.packageName) == null) return
        val app =
            startupApplication(attached) {
                context as? Application ?: context.applicationContext as? Application
            } ?: return
        if (app.packageName != context.packageName) return
        if (!bootstrap.release()) return
        firstUnlock.run(app) { initializeUnlocked(app) }
    }

    private fun initializeUnlocked(app: Application) {
        guardStartup(
            { error ->
                stopObservingDiscovery(app)
                report(app, "error", error)
            },
        ) {
            if (retired || initialized) return
            if (tryInstall(app)) return
            if (discoveryObserver != null) return
            val observer =
                object : ContentObserver(main) {
                    override fun onChange(selfChange: Boolean) {
                        if (discoveryObserver === this) initializeUnlocked(app)
                    }
                }
            app.contentResolver.registerContentObserver(
                ModuleProvider.discoveryUri(app.packageName),
                false,
                observer,
            )
            discoveryObserver = observer
            // 初回の読み取りから監視登録までの間に探索が完了した場合に備える。
            tryInstall(app)
        }
    }

    private fun requestAccess(app: Application) {
        accessRequested = true
        val request =
            Intent(ConfigurationAccess.REQUEST)
                .setComponent(
                    ComponentName(
                        BuildConfig.APPLICATION_ID,
                        ConfigurationAccessReceiver::class.java.name,
                    ),
                )
        app.sendOrderedBroadcast(
            request,
            null,
            BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle(),
            object : BroadcastReceiver() {
                override fun onReceive(ignored: Context?, intent: Intent?) {
                    initializeUnlocked(app)
                }
            },
            main,
            0,
            null,
            null,
        )
    }

    /** 探索の完了通知が必要なときだけ偽を返す。設定アクセスの再試行は一度に限る。 */
    private fun tryInstall(app: Application): Boolean {
        if (retired || initialized) return true
        val config =
            try {
                checkNotNull(callModuleProvider(app, "settings", app.packageName, null))
            } catch (failure: Exception) {
                if (accessRequested) throw failure
                stopObservingDiscovery(app)
                requestAccess(app)
                return true
            }
        val discovery = config.getString("discovery")
        if (Protection.fromState(discovery) != null) {
            // 取得までに対象が更新された場合も、探索待ちや非対応の報告を残さない。
            stopObservingDiscovery(app)
            initialized = true
            return true
        }
        if (!config.getBoolean("ready") && DiscoveryReadiness.pending(discovery)) {
            report(app, "not_ready")
            return false
        }
        // ここからの登録失敗を探索待ちとして再実行しない。
        stopObservingDiscovery(app)
        if (config.getBoolean("ready")) install(app, config) else report(app, "unsupported")
        finishInstallation(app)
        return true
    }

    private fun stopObservingDiscovery(context: Context) {
        val observer = discoveryObserver ?: return
        discoveryObserver = null
        runCatching { context.contentResolver.unregisterContentObserver(observer) }
            .onFailure { Log.w("AppBatteryTools", "探索結果の監視を解除できませんでした", it) }
    }

    private fun finishInstallation(context: Context) {
        // 監視の解除に失敗しても、登録済みのフックを再度インストールしない。
        initialized = true
        readyHost = context
        guardStartup { session.scheduleAutoDeopt(context) }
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
            if (retired || activeGuard !== guard) return@Runnable
            activeGuard = null
            guard.healthyAsync(pid)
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
        guard.disarmAsync(Process.myPid())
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

    private fun install(context: Application, config: Bundle) {
        // 起動中の更新を検出し、分割 APK も含めて確認済みの世代だけを登録する。
        val apks = checkNotNull(startupApks)
        val appInfo = context.applicationInfo
        check(config.getString("apk") == appInfo.sourceDir)
        check(apks.splitSourceDirs.contentEquals(appInfo.splitSourceDirs.orEmpty()))
        check(config.getString(ProtectedAppDetector.CHECKED_APKS) == apks.token)
        startupApks = null
        val target = checkNotNull(Targets.find(context.packageName))
        val enabled =
            config.getBoolean("enabled") &&
                when (context.packageName) {
                    Targets.GALAXY_STORE -> config.getBoolean(Targets.STORE_BANNER)
                    Targets.DIGIPOLICE -> config.getBoolean("digipolice")
                    else -> target.hasEnabledOption(config::getBoolean)
                }
        // Galaxy Store は無効化時も旧世代から引き継いだ状態を復元する。
        val restoreStore = context.packageName == Targets.GALAXY_STORE && storeState != null
        // SystemUI は無効時も設定変更だけを監視する。
        if (!enabled && !restoreStore && target.packageName != Targets.SYSTEMUI) {
            report(context, "disabled")
            return
        }
        if (!armCrashGuard(context, config)) return
        try {
            // 標準 API の組み合わせだけで動作する新規対象では呼び出し元の DEX 解析も開始しない。
            if (!target.isFrameworkOnly) {
                session.beginAutoDeopt(
                    context,
                    runCatching { moduleApplicationInfo }.getOrNull(),
                    BuildConfig.VERSION_CODE,
                )
            }
            fun reportHook(state: String, error: Throwable?, count: Int?) =
                report(context, state, error, count)

            session.transaction {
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
            }
        } catch (error: Throwable) {
            session.retireAutoDeopt()
            disarmActiveGuard()
            throw error
        }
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
        val listening = AtomicBoolean(true)
        val stopDisabledService = Runnable {
            if (!listening.get()) return@Runnable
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
        for (method in listOf("startForegroundService", "startService")) {
            session
                .hook(
                    ContextWrapper::class.java.getDeclaredMethod(method, Intent::class.java),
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
            val areaSettingsListener =
                SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                    if (listening.get() && key == Targets.AREA_KEY && suppressAreaService()) {
                        main.removeCallbacks(stopDisabledService)
                        main.post(stopDisabledService)
                    }
                }
            // 解除までリスナーの強参照を保持し、退役と入れ違いに予約された停止処理も無効にする。
            session.onRetire {
                listening.set(false)
                main.removeCallbacks(stopDisabledService)
                preferences.unregisterOnSharedPreferenceChangeListener(areaSettingsListener)
            }
            preferences.registerOnSharedPreferenceChangeListener(areaSettingsListener)
        }
        session.beforeRetirement { promoted.isEmpty() && leases.isIdle() }
        report(context, "active")
    }

    private fun report(
        context: Context,
        state: String,
        error: Throwable? = null,
        released: Int? = null,
    ) {
        if (retired) return
        guardStartup(::logReportFailure) {
            val appContext = context.applicationContext ?: context
            val packageName = context.packageName
            val payload =
                Bundle().apply {
                    putString("state", state)
                    if (error != null) {
                        val description =
                            describeHookError(error) { cause ->
                                Log.w("AppBatteryTools", "Hook error in $packageName", cause)
                            }
                        putString("error", description)
                    }
                    released?.let { putInt("released", it) }
                }
            // 退役後の初回生成を防ぎ、送信自体はロックの外で直列に実行する。
            val worker =
                synchronized(reportWorkerDelegate) {
                    if (retired) return
                    reportWorker
                }
            BackgroundExecutors.execute(worker, ::logReportFailure) {
                if (!retired) callModuleProvider(appContext, "report", packageName, payload)
            }
        }
    }

    private fun logReportFailure(error: Throwable) {
        Log.w("AppBatteryTools", "診断情報を送信できませんでした", error)
    }
}

/** モジュール更新時の道連れ終了を防ぐため不安定クライアントで ModuleProvider を呼び出す。 */
internal fun callModuleProvider(
    context: Context,
    method: String,
    arg: String?,
    extras: Bundle?,
): Bundle? =
    context.contentResolver.acquireUnstableContentProviderClient(ModuleProvider.URI)?.use {
        it.call(method, arg, extras)
    }
