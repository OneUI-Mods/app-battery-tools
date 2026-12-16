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

/** Only the area service owns cleanup. Original request parameters and results pass through. */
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
            // Scope is chosen in the framework. Processes without a supported app keep no module
            // code.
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
            // The protected bootstrap calls Application.attach reflectively for its real app.
            // Do not intercept that bootstrap or Instrumentation. One queued callback runs
            // after the synchronous application creation; it is not a polling loop.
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
        // API 102 PackageReady can arrive after Application.attach. Instrumentation still owns
        // the subsequent onCreate call, including for applications overriding onCreate.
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
        // Permission results can arrive after another lifecycle event completed setup.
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
        // Covers discovery finishing between the first read and observer registration.
        if (install(context)) {
            context.contentResolver.unregisterContentObserver(observer)
            discoveryObserver = null
            finishInstallation(context)
        }
    }

    private fun finishInstallation(context: Context) {
        initialized = true
        readyHost = context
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
        if (context.packageName == Targets.GALAXY_STORE) {
            val enabled = config.getBoolean("enabled") && config.getBoolean(Targets.STORE_BANNER)
            if (!enabled && storeState == null) {
                report(context, "disabled")
                return true
            }
            if (!armCrashGuard(context, config)) return true
            try {
                check(config.getString("apk") == context.applicationInfo.sourceDir)
                val hooks =
                    GalaxyStoreHooks(session, context, enabled, storeState) { state, error, count ->
                        report(context, state, error, count)
                    }
                hooks.install(config)
                storeHooks = hooks
                storeState = null
                return true
            } catch (error: Throwable) {
                disarmActiveGuard()
                throw error
            }
        }
        if (!config.getBoolean("enabled")) {
            report(context, "disabled")
            return true
        }
        val target = Targets.find(context.packageName)
        if (target != null && target.options.none { config.getBoolean(it.key) }) {
            report(context, "disabled")
            return true
        }
        if (context.packageName != Targets.DIGIPOLICE) {
            if (!armCrashGuard(context, config)) return true
            try {
                check(config.getString("apk") == context.applicationInfo.sourceDir)
                ExtraHooks(session, context) { state, error, count ->
                        report(context, state, error, count)
                    }
                    .install(config)
                return true
            } catch (error: Throwable) {
                disarmActiveGuard()
                throw error
            }
        }
        if (!config.getBoolean("digipolice")) {
            report(context, "disabled")
            return true
        }
        if (!armCrashGuard(context, config)) return true
        val loader = context.classLoader
        fun type(key: String) = Class.forName(checkNotNull(config.getString(key)), false, loader)
        val service: Class<*>
        val client: Class<*>
        val callback: Class<*>
        val register: java.lang.reflect.Method
        val remove: java.lang.reflect.Method
        val start: java.lang.reflect.Method
        val destroy: java.lang.reflect.Method
        try {
            service = type("service")
            check(Service::class.java.isAssignableFrom(service))
            // The proof must belong to this exact installed APK, never a plugin with a similar
            // name.
            check(config.getString("apk") == context.applicationInfo.sourceDir)
            client = type("client")
            callback = type("callback")
            val request =
                Class.forName("com.google.android.gms.location.LocationRequest", false, loader)
            register =
                client.getDeclaredMethod(
                    checkNotNull(config.getString("register")),
                    request,
                    callback,
                    Looper::class.java,
                )
            remove = client.getDeclaredMethod(checkNotNull(config.getString("remove")), callback)
            check(
                register.returnType == remove.returnType &&
                    register.returnType.name == config.getString("task"),
            )
            start =
                service.getDeclaredMethod(
                    "onStartCommand",
                    Intent::class.java,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                )
            destroy =
                try {
                    service.getDeclaredMethod("onDestroy")
                } catch (_: NoSuchMethodException) {
                    Service::class.java.getDeclaredMethod("onDestroy")
                }
            remove.isAccessible = true
        } catch (error: Throwable) {
            disarmActiveGuard()
            throw error
        }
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
        // Only entries whose original onStartCommand has completed can be stopped. An FGS
        // start request must first satisfy the platform's startForeground deadline.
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
                                // No ServiceRecord is created, so no FGS deadline is armed.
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
                        // Sticky/system/external starts bypass ContextWrapper interception.
                        // Preserve native foreground setup before removing this service.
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
            // No partial interception survives an installation failure.
            for (handle in installed.asReversed()) runCatching { handle.unhook() }
            areaSettingsListener?.let(preferences::unregisterOnSharedPreferenceChangeListener)
            areaSettingsListener = null
            main.removeCallbacks(stopDisabledService)
            disarmActiveGuard()
            throw error
        }
        return true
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
