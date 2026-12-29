package net.ryuya_dev.appbatterytools

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Bundle
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod

/** ホストのイベントに合わせてリソースを解放し、定期処理は追加しない。 */
internal class CleanupHooks(
    private val module: BatteryHookSession,
    private val context: Context,
    private val report: (String, Throwable?, Int?) -> Unit,
    private val changed: () -> Unit,
) {
    private fun method(config: Bundle, key: String) =
        DexMethod(checkNotNull(config.getString(key)))
            .getMethodInstance(context.classLoader)
            .apply { isAccessible = true }

    private fun field(config: Bundle, key: String) =
        DexField(checkNotNull(config.getString(key))).getFieldInstance(context.classLoader).apply {
            isAccessible = true
        }

    private inline fun safely(block: () -> Unit) {
        try {
            block()
        } catch (error: Exception) {
            report("error", error, null)
        } catch (error: LinkageError) {
            report("error", error, null)
        }
    }

    fun install(config: Bundle) {
        when (context.packageName) {
            Targets.KEIKYU -> if (config.getBoolean("keikyu_marketing_alarms")) keikyu(config)
            Targets.HOME_ASSISTANT ->
                if (config.getBoolean("homeassistant_location")) homeAssistant(config)
            Targets.WEATHER -> if (config.getBoolean("weather_timer")) weather(config)
            Targets.SMARTTHINGS -> if (config.getBoolean("smartthings_release")) smartThings(config)
            Targets.TAPO -> if (config.getBoolean("tapo_release")) tapo(config)
            Targets.SIMEJI -> {
                if (config.getBoolean("simeji_anr")) {
                    module.hook(method(config, "simeji_schedule")).intercept {
                        changed()
                        null // 調査済み診断SDKのANR定期監視登録のみ抑止する
                    }
                }
                if (config.getBoolean("simeji_memory_trim")) {
                    SimejiMemoryTrimHooks(module, context, report, changed).install(config)
                }
            }
            else -> error("Unknown cleanup target")
        }
    }

    private fun keikyu(config: Bundle) {
        val cancel = method(config, "keikyu_cancel")
        module.hook(method(config, "keikyu_schedule")).intercept { chain ->
            val action = chain.args[2]
            if (!KeikyuMarketingAlarms.shouldCancel(action)) return@intercept chain.proceed()
            safely { cancel.invoke(null, chain.args[0], action) }
            changed()
            null
        }
    }

    private fun homeAssistant(config: Bundle) {
        val create = method(config, "homeassistant_request")
        val batching = HomeAssistantLocation(context.classLoader, create.returnType)
        module.hook(create).intercept { chain ->
            val original = chain.proceed() ?: return@intercept null
            val request = batching.rebuild(original) { report("error", it, null) }
            if (request !== original) changed()
            request
        }
    }

    private fun weather(config: Bundle) {
        val timer = OwnedTimerCleanup(field(config, "weather_timer_field"))
        module.hook(method(config, "weather_stop")).intercept { chain ->
            safely {
                if (timer.beforeStop(chain.thisObject)) changed()
            }
            chain.proceed()
        }
    }

    private class SmartFrame(
        val owner: Any,
        val emitter: Any,
        val ticket: ResourceHandoffs.Ticket<WifiManager.MulticastLock>,
    )

    private fun smartThings(config: Bundle) {
        val lock = field(config, "smart_lock")
        val captures =
            checkNotNull(config.getString("smart_owner_fields")).lines().map {
                DexField(it).getFieldInstance(context.classLoader).apply { isAccessible = true }
            }
        val handoffs = ResourceHandoffs<WifiManager.MulticastLock>()
        val current = ThreadLocal<SmartFrame?>()
        module
            .hook(
                WifiManager::class
                    .java
                    .getDeclaredMethod("createMulticastLock", String::class.java),
            )
            .intercept { chain ->
                val result = chain.proceed()
                val frame = current.get()
                if (
                    frame != null &&
                        chain.args[0] == lock.declaringClass.name &&
                        result is WifiManager.MulticastLock
                ) {
                    handoffs.created(frame.ticket, result)
                }
                result
            }
        module.hook(method(config, "smart_cancellable")).intercept { chain ->
            val frame = current.get()?.takeIf { it.emitter === chain.thisObject }
            // キャンセル済みの場合は setCancellable 内でリソースと参照が解放されるため、先に取得する。
            val resource = frame?.let { lock.get(it.owner) as? WifiManager.MulticastLock }
            val result = chain.proceed()
            if (frame != null && chain.args[0] != null) handoffs.accepted(frame.ticket, resource)
            result
        }
        module.hook(method(config, "smart_subscribe")).intercept { chain ->
            val instance = chain.thisObject ?: return@intercept chain.proceed()
            val owners =
                captures
                    .mapNotNull { it.get(instance) }
                    .filter { lock.declaringClass.isInstance(it) }
            val owner =
                owners.firstOrNull()?.takeIf { candidate -> owners.all { it === candidate } }
                    ?: return@intercept chain.proceed()
            val emitter = chain.args[0] ?: return@intercept chain.proceed()
            val previous = current.get()
            val frame = SmartFrame(owner, emitter, handoffs.begin(owner))
            current.set(frame)
            try {
                chain.proceed()
            } finally {
                current.set(previous)
                safely {
                    handoffs
                        .finish(frame.ticket) { resource ->
                            if (resource.isHeld) {
                                resource.release()
                                changed()
                            }
                            if (lock.get(owner) === resource) lock.set(owner, null)
                        }
                        .forEach { report("error", it, null) }
                }
            }
        }
    }

    private fun tapo(config: Bundle) {
        val lock = field(config, "tapo_lock")
        val callbacks = field(config, "tapo_callbacks")
        val current = ThreadLocal<AcquiredReferences<WifiManager.MulticastLock>?>()
        module.hook(WifiManager.MulticastLock::class.java.getDeclaredMethod("acquire")).intercept {
            chain ->
            val result = chain.proceed()
            (chain.thisObject as? WifiManager.MulticastLock)?.let {
                current.get()?.acquired(it)
            }
            result
        }
        module.hook(method(config, "tapo_start")).intercept { chain ->
            val instance = chain.thisObject ?: return@intercept chain.proceed()
            val resource =
                lock.get(instance) as? WifiManager.MulticastLock ?: return@intercept chain.proceed()
            val handle = chain.args[1] as? Long ?: return@intercept chain.proceed()
            val previous = current.get()
            val acquisitions = AcquiredReferences(resource)
            current.set(acquisitions)
            var completed = false
            try {
                val result = chain.proceed()
                completed = true
                result
            } finally {
                current.set(previous)
                safely {
                    val registered =
                        (callbacks.get(instance) as? Map<*, *>)?.containsKey(handle) ?: true
                    acquisitions.rollback(completed, registered) {
                        // 他のブラウザーを維持し、今回の呼び出しで取得した分だけを解放する。
                        if (it.isHeld) {
                            it.release()
                            changed()
                        }
                    }
                }
            }
        }
    }
}
