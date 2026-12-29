package net.ryuya_dev.appbatterytools

import android.annotation.SuppressLint
import java.lang.reflect.Modifier
import org.luckypray.dexkit.DexKitBridge

/** 導入世代ごとに解析結果を一度だけ保存し、フック内での再探索を避ける。 */
internal object ExtraDiscovery {
    @SuppressLint("DuplicateCreateDexKit") // プロバイダーの世代別キャッシュを作成するときだけ呼び出す。
    fun explore(
        packageName: String,
        apk: String,
        framework: String = CameraWorkerDiscovery.FRAMEWORK,
    ): Map<String, String?> {
        // この二つの対象では Android の標準 API だけを扱い、難読化されたメソッドに触れない。
        if (packageName == Targets.GOVEE || packageName == Targets.SESAME)
            return mapOf("contract" to "android-ble-wifi")
        if (packageName == Targets.WALLPAPER) return mapOf("contract" to "android-wallpaper-trim")
        when (Targets.find(packageName)?.rule) {
            SecureFolderMicrogPolicy.RULE ->
                return mapOf("contract" to SecureFolderMicrogPolicy.CONTRACT)
            FrameworkBatteryPolicy.RULE ->
                return mapOf("contract" to FrameworkBatteryPolicy.CONTRACT)
            BackgroundGraphicsTrimPolicy.RULE ->
                return mapOf("contract" to BackgroundGraphicsTrimPolicy.CONTRACT)
        }
        System.loadLibrary("dexkit")
        return DexKitBridge.create(apk).use { bridge ->
            bridge.setThreadNum(2)
            when (packageName) {
                Targets.GALAXY_STORE -> GalaxyStoreDiscovery.explore(bridge)
                Targets.WINDOWS -> windows(bridge)
                Targets.EQ -> equalizer(bridge)
                Targets.ECOVACS -> ecovacs(bridge)
                Targets.ISLAND -> island(bridge)
                Targets.SEAD -> CameraWorkerDiscovery.explore(bridge, framework)
                Targets.LANDROP,
                Targets.CONTINUITY -> LifecycleDiscovery.explore(packageName, bridge)
                Targets.KEIKYU,
                Targets.HOME_ASSISTANT,
                Targets.WEATHER,
                Targets.SMARTTHINGS,
                Targets.TAPO,
                Targets.SIMEJI -> CleanupDiscovery.explore(packageName, bridge)
                else -> error("Unknown target")
            }
        }
    }

    private fun windows(bridge: DexKitBridge): Map<String, String?> {
        val database =
            bridge
                .findMethod { matcher { usingStrings(listOf("beacon_database")) } }
                .single {
                    it.paramTypeNames == listOf("android.content.Context") &&
                        it.returnTypeName != "void" &&
                        !Modifier.isStatic(it.modifiers)
                }
        val adapter =
            bridge
                .findClass {
                    matcher {
                        usingStrings(listOf("keepalive.mtutimeoutmultiplier", "open.timeout"))
                    }
                }
                .single { type ->
                    type.methods.any {
                        it.name == "OnOpened" &&
                            it.paramTypeNames.size == 1 &&
                            it.returnTypeName == "void"
                    }
                }
        val opened =
            adapter.methods.single {
                it.name == "OnOpened" &&
                    it.paramTypeNames.size == 1 &&
                    it.returnTypeName == "void" &&
                    it.invokes.any { call ->
                        call.declaredClassName == "java.util.concurrent.CompletableFuture" &&
                            call.name == "complete"
                    }
            }
        val getter =
            opened.invokes
                .distinctBy { it.descriptor }
                .single {
                    it.declaredClassName == adapter.name &&
                        it.paramTypeNames.isEmpty() &&
                        it.returnTypeName == "java.util.concurrent.CompletableFuture"
                }
        val client = checkNotNull(bridge.getClassData(opened.paramTypeNames.single()))
        check(Modifier.isInterface(client.modifiers))
        val close =
            client.methods.single {
                it.name == "Close" && it.paramTypeNames.isEmpty() && it.returnTypeName == "void"
            }
        val resultConstructor =
            opened.invokes.single {
                it.name == "<init>" &&
                    it.paramTypeNames.size == 2 &&
                    it.paramTypeNames.last() == client.name
            }
        val result = checkNotNull(bridge.getClassData(resultConstructor.declaredClassName))
        val data =
            checkNotNull(result.superClass).methods.single {
                it.paramTypeNames.isEmpty() &&
                    it.returnTypeName == "java.lang.Object" &&
                    !Modifier.isStatic(it.modifiers)
            }
        // Samsung の SDK を含まない版や、候補を一意に絞れない版でも他の機能は利用できる。
        val twoPhoneMode =
            bridge
                .findMethod { matcher { usingStrings(listOf("UserInfo@isTwoPhoneModeEnabled")) } }
                .singleOrNull {
                    Modifier.isStatic(it.modifiers) &&
                        it.returnTypeName == "boolean" &&
                        it.paramTypeNames == listOf("android.content.Context")
                }
        val capabilitySendCommand =
            bridge
                .findMethod {
                    matcher {
                        usingStrings(listOf("CompatibilityContentProviderHelper", "packageName = "))
                    }
                }
                .singleOrNull {
                    Modifier.isStatic(it.modifiers) &&
                        it.returnTypeName == "android.os.Bundle" &&
                        it.paramTypeNames ==
                            listOf(
                                "android.net.Uri",
                                "android.content.Context",
                                "java.lang.String",
                                "android.os.Bundle",
                            )
                }
        return buildMap {
            put("contract", "windows-resources")
            put("database", database.descriptor)
            put("opened", opened.descriptor)
            put("opened_future", getter.descriptor)
            put("result_data", data.descriptor)
            put("client_close", close.descriptor)
            if (twoPhoneMode != null) put("two_phone_mode", twoPhoneMode.descriptor)
            if (capabilitySendCommand != null)
                put("capability_send_command", capabilitySendCommand.descriptor)
            putAll(WindowsNanoDiscovery.explore(bridge, adapter, close))
        }
    }

    private fun equalizer(bridge: DexKitBridge): Map<String, String?> {
        val identity =
            bridge
                .findMethod { matcher { usingStrings(listOf("SHA-256", "name:")) } }
                .single {
                    it.paramTypeNames == List(3) { "java.lang.String" } &&
                        it.returnTypeName == "java.lang.String"
                }
        check(
            identity.invokes.any {
                it.declaredClassName == "java.security.MessageDigest" && it.name == "digest"
            },
        )
        val select =
            checkNotNull(identity.declaredClass).methods.single {
                it.returnTypeName == "boolean" &&
                    it.paramTypeNames.firstOrNull() == "android.content.Context" &&
                    it.usingStrings.containsAll(
                        listOf("[0-9a-f]{64}", "route_active", "profile_initialized"),
                    )
            }
        return mapOf(
            "contract" to "eq-route-computation",
            "eq_identity" to identity.descriptor,
            "eq_select" to select.descriptor,
        )
    }

    private fun ecovacs(bridge: DexKitBridge): Map<String, String?> {
        val type =
            bridge
                .findClass {
                    matcher {
                        usingStrings(
                            listOf("ecoiot_matter_mdns", "ChipDeviceController already null"),
                        )
                    }
                }
                .single()
        val lock =
            type.fields.single {
                it.typeName == "android.net.wifi.WifiManager\$MulticastLock" &&
                    Modifier.isStatic(it.modifiers)
            }
        val controller =
            type.fields.single {
                it.typeName == "chip.devicecontroller.ChipDeviceController" &&
                    Modifier.isStatic(it.modifiers)
            }
        val initialize =
            type.methods.single {
                it.paramTypeNames == listOf("android.content.Context") &&
                    it.returnTypeName == "void" &&
                    it.usingStrings.contains("ecoiot_matter_mdns")
            }
        val create =
            type.methods.single {
                it.paramTypeNames == listOf("android.content.Context") &&
                    it.returnTypeName == controller.typeName &&
                    it.usingStrings.contains(
                        "Matter controller not configured. Call MatterCloudControllerBootstrap.ensureReady() first (LAN/Matter mode).",
                    )
            }
        val destroy =
            type.methods.single {
                it.paramTypeNames.isEmpty() &&
                    it.returnTypeName == "void" &&
                    it.usingStrings.contains("ChipDeviceController already null")
            }
        check(destroy.invokes.any { it.name == "stopDnssd" })
        // 対象自身の修正を優先し、ライフサイクルの管理を重複させない。
        check(
            destroy.invokes.none { it.name == "release" && it.declaredClassName == lock.typeName },
        )
        return mapOf(
            "contract" to "ecovacs-matter",
            "matter_lock" to lock.descriptor,
            "matter_controller" to controller.descriptor,
            "matter_initialize" to initialize.descriptor,
            "matter_create" to create.descriptor,
            "matter_destroy" to destroy.descriptor,
        )
    }

    /** Dynamic Island (Coil) の画像メモリキャッシュ生成コンストラクタを意味と型から一意に特定する。 */
    private fun island(bridge: DexKitBridge): Map<String, String?> {
        val builder =
            bridge
                .findMethod {
                    matcher { usingStrings(listOf("percent must be in the range [0.0, 1.0].")) }
                }
                .single { method ->
                    method.invokes.any {
                        it.declaredClassName == "android.app.ActivityManager" &&
                            it.name == "getLargeMemoryClass"
                    } &&
                        method.invokes.any {
                            it.declaredClassName == "android.app.ActivityManager" &&
                                it.name == "isLowRamDevice"
                        }
                }
        val cacheCtor =
            builder.invokes
                .distinctBy { it.descriptor }
                .single { call ->
                    call.name == "<init>" &&
                        call.paramTypeNames.size == 2 &&
                        call.paramTypeNames[0] == "long"
                }
        val cacheClass = checkNotNull(bridge.getClassData(cacheCtor.declaredClassName))
        check(cacheClass.fields.any { it.typeName == "long" && !Modifier.isStatic(it.modifiers) })
        return mapOf(
            "contract" to "island-memory",
            "island_cache_ctor" to cacheCtor.descriptor,
        )
    }
}
