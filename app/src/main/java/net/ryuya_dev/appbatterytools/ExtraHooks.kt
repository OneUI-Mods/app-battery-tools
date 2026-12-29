package net.ryuya_dev.appbatterytools

import android.app.Application
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Environment
import android.os.SystemClock
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicInteger
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod

/** 更新画面の表示など、同じヘルパーを経由する操作は再利用しない。 */
internal fun isCacheableCapabilityCall(
    uriString: String?,
    method: String?,
    hasExtras: Boolean,
): Boolean =
    uriString == "content://com.samsung.android.mdx.windowslink.Capability.Provider" &&
        method?.startsWith("capability_") == true &&
        !hasExtras

/** スキャンを省いた場合もホストの完了待ちを解き、実行中のタスクから外せるようにする。 */
internal fun MediaRescanThrottlePolicy.completeIfThrottled(
    paths: Array<String>,
    rootPath: String,
    nowMs: Long,
    callback: MediaScannerConnection.OnScanCompletedListener?,
): Boolean {
    if (!shouldThrottle(paths, rootPath, nowMs)) return false
    runCatching { callback?.onScanCompleted(paths[0], null) }.getOrNull()
    return true
}

internal class ExtraHooks(
    private val module: BatteryHookSession,
    private val context: Application,
    private val report: (String, Throwable?, Int?) -> Unit,
) {
    companion object {
        fun windowsTelemetryJobs() =
            JobFilterPolicy.Rules(
                blockedServices = setOf("JobInfoSchedulerService"),
                blockedTraceTags =
                    setOf("TelemetryCensusWorker", "EventAggregatorWorker", "BeaconWorker"),
            )
    }

    private val actions = AtomicInteger()

    private fun method(config: Bundle, key: String): Method =
        DexMethod(checkNotNull(config.getString(key)))
            .getMethodInstance(context.classLoader)
            .apply { isAccessible = true }

    private fun changed() {
        // キャッシュが短時間に何度も使われても、初回だけ報告する。
        if (actions.incrementAndGet() == 1) report("active", null, 1)
    }

    private inline fun safely(block: () -> Unit) {
        try {
            block()
        } catch (failure: Exception) {
            report("error", failure, null)
        } catch (failure: LinkageError) {
            report("error", failure, null)
        }
    }

    fun install(config: Bundle) {
        val target = checkNotNull(Targets.find(context.packageName))
        if (
            target.packageName != Targets.SYSTEMUI && !target.hasEnabledOption(config::getBoolean)
        ) {
            report("disabled", null, null)
            return
        }
        module.transaction {
            if (target.rule == FrameworkBatteryPolicy.RULE) {
                check(config.getString("contract") == FrameworkBatteryPolicy.CONTRACT)
                FrameworkBatteryHooks(module, context, report, ::changed).install(target, config)
                report("active", null, null)
                return@transaction
            }
            when (context.packageName) {
                Targets.WINDOWS -> {
                    if (config.getBoolean("windows_database")) windowsDatabase(config)
                    val nano =
                        if (config.getBoolean("windows_nano_lifecycle")) {
                            WindowsNanoHooks(
                                    module,
                                    context.classLoader,
                                    config,
                                    { report("error", it, null) },
                                    ::changed,
                                )
                                .install()
                        } else null
                    if (config.getBoolean("windows_connections")) windowsClients(config, nano)
                    if (
                        config.getBoolean("windows_two_phone_cache") &&
                            config.getString("two_phone_mode") != null
                    ) {
                        val cache = TimedBooleanCache()
                        module.hook(method(config, "two_phone_mode")).interceptUntilRetirement {
                            chain ->
                            cache.getOrCompute(SystemClock.elapsedRealtime(), ::changed) {
                                chain.proceed() as Boolean
                            }
                        }
                    }
                    if (
                        config.getBoolean("windows_capability_cache") &&
                            config.getString("capability_send_command") != null
                    ) {
                        windowsCapabilityCache(config)
                    }
                    if (config.getBoolean("windows_media_rescan_throttle")) windowsMediaRescan()
                    if (config.getBoolean("windows_telemetry_jobs")) {
                        BackgroundJobFilterHooks(
                                module,
                                context,
                                windowsTelemetryJobs(),
                                interactive = { true },
                                startedActivities = { 0 },
                                changed = ::changed,
                            )
                            .install()
                    }
                }
                Targets.SYSTEMUI -> {
                    check(config.getString("contract") == SecureFolderMicrogPolicy.CONTRACT)
                    SecureFolderMicrogHooks(module, context, report).install()
                    return@transaction
                }
                Targets.GOVEE -> {
                    BleWifiHooks(
                            module,
                            context,
                            report,
                            requireWifi = config.getBoolean("govee_wifi"),
                        )
                        .install()
                    return@transaction
                }
                Targets.SESAME -> {
                    val requireForeground = config.getBoolean("sesame_bg_ble")
                    val requireWifi = config.getBoolean("sesame_wifi")
                    val alwaysBlock = config.getBoolean("sesame_ble_off")
                    val useBleHook = requireForeground || requireWifi || alwaysBlock
                    val useGpuTrim = config.getBoolean("sesame_bg_gpu_trim")
                    val useSpacerFix = config.getBoolean("sesame_compact_spacer")
                    if (useBleHook) {
                        BleWifiHooks(
                                module,
                                context,
                                report,
                                requireWifi = requireWifi,
                                requireForeground = requireForeground,
                                alwaysBlock = alwaysBlock,
                            )
                            .install()
                    }
                    if (useGpuTrim) {
                        // 回収完了の通知で探索の停止理由を上書きしない。
                        fun changed() {
                            if (!useBleHook) this@ExtraHooks.changed()
                        }
                        BackgroundGraphicsTrimHooks(module, context, report, ::changed).install()
                    }
                    if (useSpacerFix) SesameWebSpacerHooks(module, context).install()
                    if (!useBleHook) report("active", null, null)
                    return@transaction
                }
                Targets.ISLAND -> {
                    if (config.getBoolean("island_previews")) {
                        WidgetPreviewHooks(module, report).install()
                    }
                    if (config.getBoolean("island_image_cache")) {
                        MemoryCacheCapHooks(module, context, report, ::changed)
                            .installIsland(config)
                    }
                    if (config.getBoolean("island_gpu_trim")) {
                        IslandGraphicsTrimHooks(module, report, ::changed).install()
                    }
                    report("active", null, null)
                    return@transaction
                }
                Targets.WALLPAPER -> {
                    WallpaperTrimHooks(module, report).install()
                    report("active", null, null)
                    return@transaction
                }
                Targets.EQ -> equalizer(config)
                Targets.ECOVACS -> ecovacs(config)
                Targets.LANDROP,
                Targets.CONTINUITY ->
                    LifecycleHooks(module, context, report, ::changed).install(config)
                Targets.SEAD -> {
                    if (config.getString("contract") == "sead-private-worker-unavailable") {
                        report("unsupported", null, null)
                        return@transaction
                    }
                    LifecycleHooks(module, context, report, ::changed).install(config)
                }
                Targets.KEIKYU,
                Targets.HOME_ASSISTANT,
                Targets.WEATHER,
                Targets.SMARTTHINGS,
                Targets.TAPO,
                Targets.SIMEJI -> CleanupHooks(module, context, report, ::changed).install(config)
                else -> {
                    val option = checkNotNull(target.backgroundGraphicsOption)
                    check(
                        target.rule == BackgroundGraphicsTrimPolicy.RULE &&
                            config.getBoolean(option.key),
                    )
                    BackgroundGraphicsTrimHooks(module, context, report, ::changed).install()
                }
            }
            report("active", null, null)
        }
    }

    private fun windowsDatabase(config: Bundle) {
        val factory = method(config, "database")
        val shared = BoundedMemo<Unit, Any?>(1)
        module.beforeRetirement { shared.size == 0 }
        val close =
            factory.returnType.methods.single {
                it.name == "close" && it.parameterCount == 0 && it.returnType == Void.TYPE
            }
        module.hook(close).intercept { chain ->
            shared.invalidate(chain.thisObject)
            chain.proceed()
        }
        module.hook(factory).intercept { chain ->
            var created = false
            val result =
                shared.getOrCompute(Unit) {
                    created = true
                    chain.proceed()
                }
            if (result == null) shared.invalidate(null)
            if (!created) changed()
            result
        }
    }

    private fun windowsClients(config: Bundle, nano: WindowsNanoLifecycleCleanup?) {
        val cleanup =
            WindowsClientCleanup(
                method(config, "opened_future"),
                method(config, "result_data"),
                method(config, "client_close"),
                nano,
            )
        module.hook(method(config, "opened")).intercept { chain ->
            val result = chain.proceed()
            safely {
                val released =
                    cleanup.afterOpened(
                        checkNotNull(chain.thisObject),
                        checkNotNull(chain.args[0]),
                    )
                // 非同期の解放はワーカー自身が完了を通知する。
                if (released && nano == null) changed()
            }
            result
        }
    }

    private fun windowsCapabilityCache(config: Bundle) {
        val cache = TimedKeyedCache<String, Bundle>()
        module.hook(method(config, "capability_send_command")).interceptUntilRetirement { chain ->
            val uri = (chain.args[0] as? Uri)?.toString()
            val command =
                chain.args[2] as? String ?: return@interceptUntilRetirement chain.proceed()
            if (!isCacheableCapabilityCall(uri, command, hasExtras = chain.args[3] != null))
                return@interceptUntilRetirement chain.proceed()

            // 提供元と呼び出し元のどちらにもキャッシュ内の Bundle を共有しない。
            val result =
                cache.getOrCompute(command, SystemClock.elapsedRealtime(), ::changed) {
                    (chain.proceed() as? Bundle)?.let(::Bundle)
                }
            result?.let(::Bundle)
        }
    }

    private fun windowsMediaRescan() {
        val policy = MediaRescanThrottlePolicy()
        // 実ファイルにはアクセスせず、現在のユーザーのルートと照合する。
        @Suppress("DEPRECATION")
        val rootPath = Environment.getExternalStorageDirectory().absolutePath
        val scan =
            MediaScannerConnection::class
                .java
                .getMethod(
                    "scanFile",
                    Context::class.java,
                    Array<String>::class.java,
                    Array<String>::class.java,
                    MediaScannerConnection.OnScanCompletedListener::class.java,
                )
        module.hook(scan).interceptUntilRetirement { chain ->
            @Suppress("UNCHECKED_CAST")
            val paths =
                chain.args[1] as? Array<String> ?: return@interceptUntilRetirement chain.proceed()
            val callback = chain.args[3] as? MediaScannerConnection.OnScanCompletedListener
            if (
                !policy.completeIfThrottled(
                    paths,
                    rootPath,
                    SystemClock.elapsedRealtime(),
                    callback,
                )
            )
                return@interceptUntilRetirement chain.proceed()
            changed()
            null
        }
    }

    private fun equalizer(config: Bundle) {
        val identity = method(config, "eq_identity")
        val select = method(config, "eq_select")
        val hashes = BoundedMemo<Triple<String, String, String>, Any?>(32)
        val patterns = BoundedMemo<String, Any>(2)
        val selecting = ThreadLocal<Boolean>()
        module.hook(identity).intercept { chain ->
            if (chain.args.any { it !is String }) return@intercept chain.proceed()
            val key =
                Triple(
                    chain.args[0] as String,
                    chain.args[1] as String,
                    chain.args[2] as String,
                )
            var computed = false
            val result =
                hashes.getOrCompute(key) {
                    computed = true
                    chain.proceed()
                }
            if (!computed) changed()
            result
        }
        module.hook(select).intercept { chain ->
            val previous = selecting.get()
            selecting.set(true)
            try {
                chain.proceed()
            } finally {
                selecting.set(previous)
            }
        }
        module
            .hook(
                java.util.regex.Pattern::class
                    .java
                    .getDeclaredMethod(
                        "compile",
                        String::class.java,
                    ),
            )
            .intercept { chain ->
                if (selecting.get() != true || chain.args[0] != "[0-9a-f]{64}")
                    return@intercept chain.proceed()
                patterns.getOrCompute("[0-9a-f]{64}") { checkNotNull(chain.proceed()) }
            }
    }

    private fun ecovacs(config: Bundle) {
        val loader = context.classLoader
        val field =
            DexField(checkNotNull(config.getString("matter_lock"))).getFieldInstance(loader).apply {
                isAccessible = true
            }
        val controller =
            DexField(checkNotNull(config.getString("matter_controller")))
                .getFieldInstance(loader)
                .apply { isAccessible = true }
        val lifecycle = MatterLifecycle()
        module.beforeRetirement {
            synchronized(lifecycle) { controller.get(null) == null }
        }
        fun acquire() {
            val lock = field.get(null) as? WifiManager.MulticastLock ?: return
            if (!lock.isHeld) lock.acquire()
        }
        fun release() {
            val lock = field.get(null) as? WifiManager.MulticastLock ?: return
            if (controller.get(null) == null && lock.isHeld) {
                lock.release()
                changed()
            }
        }
        module.hook(method(config, "matter_initialize")).intercept { chain ->
            val result = chain.proceed()
            safely { synchronized(lifecycle) { acquire() } }
            result
        }
        module.hook(method(config, "matter_create")).intercept { chain ->
            safely {
                synchronized(lifecycle) {
                    lifecycle.creating()
                    acquire()
                }
            }
            try {
                chain.proceed()
            } finally {
                safely {
                    synchronized(lifecycle) {
                        val present = controller.get(null) != null
                        if (present) acquire()
                        if (lifecycle.created(present)) release()
                    }
                }
            }
        }
        module.hook(method(config, "matter_destroy")).intercept { chain ->
            try {
                chain.proceed()
            } finally {
                safely {
                    synchronized(lifecycle) {
                        if (lifecycle.stopped(controller.get(null) != null)) release()
                    }
                }
            }
        }
    }
}
