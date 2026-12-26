package net.ryuya_dev.appbatterytools

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Intent
import android.os.SystemClock
import io.github.libxposed.api.XposedInterface.Chain
import java.util.WeakHashMap
import java.util.concurrent.Executor

internal class AlarmThrottleHooks(
    private val module: BatteryHookSession,
    private val group: AlarmThrottlePolicy.Group,
    private val interactive: () -> Boolean,
    private val startedActivities: () -> Int,
    private val changed: () -> Unit,
) {
    private val metadata = WeakHashMap<PendingIntent, PendingIntentMeta>()
    private val replacing = ThreadLocal<Boolean>()

    fun install() {
        module.onRetire { synchronized(metadata) { metadata.clear() } }
        if (group != AlarmThrottlePolicy.Group.BACKGROUND) {
            val factories = setOf("getBroadcast", "getService", "getForegroundService")
            for (method in PendingIntent::class.java.declaredMethods) {
                if (method.name !in factories || method.returnType != PendingIntent::class.java)
                    continue
                val intentIndex = method.parameterTypes.indexOf(Intent::class.java)
                if (intentIndex < 0) continue
                module.hook(method).interceptUntilRetirement { chain ->
                    val intent = chain.args[intentIndex] as? Intent
                    val result = chain.proceed()
                    if (result is PendingIntent && intent != null) {
                        synchronized(metadata) {
                            // 同一トークンの再取得時は、新しく返されたインスタンスを弱参照する。
                            metadata.remove(result)
                            metadata[result] =
                                PendingIntentMeta(intent.action, intent.component?.className)
                        }
                    }
                    result
                }
            }
        }
        val schedules =
            setOf(
                "set",
                "setExact",
                "setWindow",
                "setAndAllowWhileIdle",
                "setExactAndAllowWhileIdle",
                "setInexactRepeating",
                "setRepeating",
            )
        for (method in AlarmManager::class.java.declaredMethods) {
            if (method.name !in schedules || method.returnType != Void.TYPE) continue
            val types = method.parameterTypes
            if (
                types.getOrNull(0) != Int::class.javaPrimitiveType ||
                    types.getOrNull(1) != Long::class.javaPrimitiveType
            )
                continue
            val operationIndex = types.indexOf(PendingIntent::class.java)
            if (operationIndex < 0 && AlarmManager.OnAlarmListener::class.java !in types) continue
            val idle = method.name.endsWith("AllowWhileIdle")
            module.hook(method).interceptUntilRetirement { chain ->
                if (replacing.get() == true) return@interceptUntilRetirement chain.proceed()
                val operation = chain.args.getOrNull(operationIndex) as? PendingIntent
                val background = group == AlarmThrottlePolicy.Group.BACKGROUND
                val meta =
                    if (background || operation == null) null
                    else synchronized(metadata) { metadata[operation] }
                if (meta == null && !background && group != AlarmThrottlePolicy.Group.KWGT)
                    return@interceptUntilRetirement chain.proceed()
                val decision =
                    AlarmThrottlePolicy.decide(
                        group,
                        meta,
                        chain.args[0] as Int,
                        chain.args[1] as Long,
                        idle,
                        when (group) {
                            AlarmThrottlePolicy.Group.MICROG,
                            AlarmThrottlePolicy.Group.HEALTH,
                            AlarmThrottlePolicy.Group.KWGT -> interactive()
                            else -> true
                        },
                        startedActivities(),
                        System.currentTimeMillis(),
                        SystemClock.elapsedRealtime(),
                    )
                when (decision) {
                    AlarmThrottlePolicy.Allow -> chain.proceed()
                    AlarmThrottlePolicy.Drop -> {
                        changed()
                        null
                    }
                    is AlarmThrottlePolicy.Rewrite -> rewrite(chain, operation, decision)
                }
            }
        }
    }

    private fun rewrite(
        chain: Chain,
        operation: PendingIntent?,
        result: AlarmThrottlePolicy.Rewrite,
    ): Any? {
        val type = result.newType
        val trigger = result.newTriggerAtMs
        if (!result.downgradeFromExactAllowIdle) {
            val args = chain.args.toTypedArray()
            args[0] = type
            args[1] = trigger
            return chain.proceed(args).also { changed() }
        }
        val manager = chain.thisObject as AlarmManager
        // 直接通知型でもアプリが指定した実行先とリスナーをそのまま使う。
        val executor = chain.args.filterIsInstance<Executor>().firstOrNull()
        val listener = chain.args.filterIsInstance<AlarmManager.OnAlarmListener>().firstOrNull()
        if (operation == null && (executor == null || listener == null)) return chain.proceed()
        replacing.set(true)
        try {
            if (operation != null) manager.set(type, trigger, operation)
            else
                manager.setWindow(
                    type,
                    trigger,
                    600_000L,
                    chain.args[2] as? String,
                    checkNotNull(executor),
                    checkNotNull(listener),
                )
        } finally {
            replacing.remove()
        }
        changed()
        return null
    }
}
