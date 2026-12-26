package net.ryuya_dev.appbatterytools

import java.lang.reflect.Modifier
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.MethodData

/** 難読化されたクラス名に依存せず、導入済み APK の処理内容から各項目を特定する。 */
internal object CleanupDiscovery {
    private const val MULTICAST = "android.net.wifi.WifiManager\$MulticastLock"

    fun explore(packageName: String, bridge: DexKitBridge): Map<String, String?> =
        when (packageName) {
            Targets.KEIKYU -> keikyu(bridge)
            Targets.HOME_ASSISTANT -> homeAssistant(bridge)
            Targets.WEATHER -> weather(bridge)
            Targets.SMARTTHINGS -> smartThings(bridge)
            Targets.TAPO -> tapo(bridge)
            Targets.SIMEJI -> simeji(bridge)
            else -> error("Unknown cleanup target")
        }

    private fun MethodData.calls(owner: String, name: String): Boolean = invokes.any {
        it.declaredClassName == owner && it.name == name
    }

    private fun keikyu(bridge: DexKitBridge): Map<String, String> {
        val schedule =
            bridge
                .findMethod {
                    matcher {
                        usingStrings("<ALARM> NextAlarm Set: action=")
                        paramTypes("android.content.Context", "long", "java.lang.String")
                        returnType("void")
                    }
                }
                .single {
                    Modifier.isStatic(it.modifiers) &&
                        it.calls("android.app.AlarmManager", "setAndAllowWhileIdle") &&
                        it.calls("android.app.AlarmManager", "setExactAndAllowWhileIdle")
                }
        val cancel =
            checkNotNull(schedule.declaredClass)
                .findMethod {
                    matcher {
                        usingStrings("<ALARM> Alarm Cancelled: action=")
                        paramTypes("android.content.Context", "java.lang.String")
                        returnType("void")
                    }
                }
                .single {
                    Modifier.isStatic(it.modifiers) &&
                        it.calls("android.app.AlarmManager", "cancel")
                }
        return mapOf(
            "contract" to "keikyu-appbox-marketing-alarms",
            "keikyu_schedule" to schedule.descriptor,
            "keikyu_cancel" to cancel.descriptor,
        )
    }

    private fun homeAssistant(bridge: DexKitBridge): Map<String, String> {
        val create =
            bridge
                .findClass {
                    matcher {
                        usingStrings(
                            "io.homeassistant.companion.android.background.PROCESS_UPDATES",
                        )
                    }
                }
                .flatMap { it.methods }
                .single { method ->
                    method.paramTypeNames.isEmpty() &&
                        method.returnTypeName ==
                            "com.google.android.gms.location.LocationRequest" &&
                        method.usingNumbers
                            .map { it.longValue() }
                            .containsAll(listOf(60_000L, 30_000L, 200_000L, 102L))
                }
        return mapOf(
            "contract" to "homeassistant-location-batching",
            "homeassistant_request" to create.descriptor,
        )
    }

    private fun weather(bridge: DexKitBridge): Map<String, String?> {
        val start =
            bridge
                .findMethod {
                    matcher { usingStrings(listOf("WxBeacon2の定期受信間隔: %d sec")) }
                }
                .single { it.paramTypeNames.isEmpty() && it.returnTypeName == "void" }
        check(start.calls("java.util.Timer", "scheduleAtFixedRate"))
        val field =
            start.usingFields
                .map { it.field }
                .distinctBy { it.descriptor }
                .single {
                    it.typeName == "java.util.Timer" &&
                        it.declaredClassName == start.declaredClassName
                }
        val stop =
            checkNotNull(start.declaredClass).methods.single {
                it.paramTypeNames.isEmpty() &&
                    it.returnTypeName == "void" &&
                    it.calls("java.util.Timer", "purge") &&
                    !it.calls("java.util.Timer", "cancel") &&
                    it.usingFields.any { use -> use.field.descriptor == field.descriptor }
            }
        // 有効設定の変更と間隔の変更がいずれもこの停止処理を通ることを確認する。
        check(stop.callers.count { it.declaredClassName == start.declaredClassName } >= 2)
        return mapOf(
            "contract" to "weather-owned-timer",
            "weather_stop" to stop.descriptor,
            "weather_timer_field" to field.descriptor,
        )
    }

    private fun smartThings(bridge: DexKitBridge): Map<String, String?> {
        val subscribe =
            bridge
                .findMethod {
                    matcher {
                        usingStrings(listOf("[Diagnostics] DiscoveryModelCore", "invalid IPv4, "))
                    }
                }
                .single {
                    it.paramTypeNames == listOf("io.reactivex.FlowableEmitter") &&
                        it.returnTypeName == "void"
                }
        check(subscribe.calls("android.net.wifi.WifiManager", "createMulticastLock"))
        check(subscribe.calls(MULTICAST, "acquire"))
        check(subscribe.calls("io.reactivex.FlowableEmitter", "setCancellable"))
        check(!subscribe.calls(MULTICAST, "release"))
        val field =
            subscribe.usingFields
                .map { it.field }
                .distinctBy { it.descriptor }
                .single { it.typeName == MULTICAST }
        // R8 が複数の参照を Object 型のフィールドにまとめることがある。
        // 合成フィールドの名前や位置を仮定せず、実際の値が確認済みのロック所有者か照合する。
        val ownerFields =
            subscribe.usingFields
                .map { it.field }
                .distinctBy { it.descriptor }
                .filter {
                    it.declaredClassName == subscribe.declaredClassName &&
                        !Modifier.isStatic(it.modifiers) &&
                        it.typeName in listOf(field.declaredClassName, "java.lang.Object")
                }
        check(ownerFields.size in 1..4)
        val cancelRegistration =
            bridge
                .findMethod {
                    matcher {
                        paramTypes("io.reactivex.functions.Cancellable")
                        returnType("void")
                    }
                }
                .single {
                    !Modifier.isAbstract(it.modifiers) &&
                        it.declaredClass?.interfaces?.any { type ->
                            type.name == "io.reactivex.FlowableEmitter"
                        } == true
                }
        return mapOf(
            "contract" to "smartthings-mdns-handoff",
            "smart_subscribe" to subscribe.descriptor,
            "smart_owner_fields" to ownerFields.joinToString("\n") { it.descriptor },
            "smart_lock" to field.descriptor,
            "smart_cancellable" to cancelRegistration.descriptor,
        )
    }

    private fun tapo(bridge: DexKitBridge): Map<String, String?> {
        val type =
            bridge
                .findClass { matcher { usingStrings(listOf("chipBrowseMulticastLock")) } }
                .single()
        val lock =
            type.fields.single { it.typeName == MULTICAST && !Modifier.isStatic(it.modifiers) }
        val map =
            type.fields.single {
                it.typeName == "java.util.HashMap" && !Modifier.isStatic(it.modifiers)
            }
        val start =
            type.methods.single {
                it.paramTypeNames.size == 4 &&
                    it.paramTypeNames.take(3) == listOf("java.lang.String", "long", "long") &&
                    it.returnTypeName == "void" &&
                    it.calls(MULTICAST, "acquire") &&
                    it.calls("android.net.nsd.NsdManager", "discoverServices")
            }
        check(!start.calls(MULTICAST, "release"))
        check(start.usingFields.any { it.field.descriptor == lock.descriptor })
        check(start.usingFields.any { it.field.descriptor == map.descriptor })
        check(
            type.methods.any {
                it.calls(MULTICAST, "release") &&
                    it.calls("android.net.nsd.NsdManager", "stopServiceDiscovery")
            },
        )
        return mapOf(
            "contract" to "tapo-failed-mdns-acquisition",
            "tapo_start" to start.descriptor,
            "tapo_lock" to lock.descriptor,
            "tapo_callbacks" to map.descriptor,
        )
    }

    private fun simeji(bridge: DexKitBridge): Map<String, String?> {
        val reporter =
            bridge
                .findMethod { matcher { usingStrings(listOf("anr_reports")) } }
                .single {
                    it.paramTypeNames.isEmpty() &&
                        it.returnTypeName == "void" &&
                        Modifier.isStatic(it.modifiers)
                }
        val initializers =
            reporter.callers.filter { it.declaredClassName == reporter.declaredClassName }
        val scheduler =
            initializers
                .flatMap { it.invokes }
                .distinctBy { it.descriptor }
                .single {
                    it.paramTypeNames.isEmpty() &&
                        it.returnTypeName == "void" &&
                        Modifier.isStatic(it.modifiers) &&
                        it.calls(
                            "java.util.concurrent.ScheduledExecutorService",
                            "scheduleAtFixedRate",
                        ) &&
                        it.usingNumbers.any { number -> number.longValue() == 500L }
                }
        check(
            checkNotNull(scheduler.declaredClass).methods.any {
                it.calls("android.app.ActivityManager", "getProcessesInErrorState")
            },
        )
        // キーボード非表示時にレベル40相当のキャッシュ解放を呼ぶための管理クラスを一意に特定する
        val memoryManager =
            bridge
                .findClass {
                    matcher {
                        usingStrings(listOf("device_memory", "/proc/meminfo", "MemoryManager"))
                    }
                }
                .single()
        val trimSingleton =
            memoryManager.methods.single {
                Modifier.isStatic(it.modifiers) &&
                    it.paramTypeNames.isEmpty() &&
                    it.returnTypeName == memoryManager.name
            }
        val trimBackground =
            memoryManager.methods.single { method ->
                !Modifier.isStatic(method.modifiers) &&
                    method.paramTypeNames.isEmpty() &&
                    method.returnTypeName == "void" &&
                    method.usingNumbers.any { it.longValue() == 40L } &&
                    method.invokes.any { call ->
                        call.name == "trimMemory" && call.paramTypeNames == listOf("int")
                    }
            }
        return mapOf(
            "contract" to "simeji-sdk-anr-and-memory",
            "simeji_schedule" to scheduler.descriptor,
            "simeji_trim_singleton" to trimSingleton.descriptor,
            "simeji_trim_bg" to trimBackground.descriptor,
        )
    }
}
