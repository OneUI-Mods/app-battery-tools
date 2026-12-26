package net.ryuya_dev.appbatterytools

import java.lang.reflect.Modifier
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.ClassData
import org.luckypray.dexkit.result.FieldData
import org.luckypray.dexkit.result.MethodData

/** 同じ JNI を使う画面ミラーリング用アダプターは対象に含めない。 */
internal object WindowsNanoDiscovery {
    private const val FUTURE = "java.util.concurrent.CompletableFuture"
    private const val MAP = "java.util.concurrent.ConcurrentHashMap"
    private const val STRING = "java.lang.String"

    private fun MethodData.instance(result: String, vararg parameters: String) =
        !Modifier.isStatic(modifiers) &&
            returnTypeName == result &&
            paramTypeNames == parameters.toList()

    private fun MethodData.calls(method: MethodData) = invokes.any {
        it.descriptor == method.descriptor
    }

    private fun MethodData.uses(field: FieldData) = usingFields.any {
        it.field.descriptor == field.descriptor
    }

    private fun MethodData.isClosedCallback() =
        name == "OnClosed" && instance("void", "int", STRING)

    // Close と同じ実装クラスに宣言された JNI だけを使い、継承した finalize は対象外とする。
    private fun MethodData.nativeFinalize() =
        declaredClass?.methods?.singleOrNull {
            it.name == "finalize" && Modifier.isNative(it.modifiers) && it.instance("void")
        }

    fun explore(
        bridge: DexKitBridge,
        server: ClassData,
        clientClose: MethodData,
    ): Map<String, String> {
        val serverClosed = server.methods.single { it.isClosedCallback() }
        val connectField =
            server.fields.single { field ->
                if (Modifier.isStatic(field.modifiers)) return@single false
                val type = bridge.getClassData(field.typeName) ?: return@single false
                Modifier.isInterface(type.modifiers) &&
                    type.methods.any { it.name == "Close" && it.instance("void") } &&
                    type.methods.any { it.name == "Open" && it.instance("void", STRING) } &&
                    type.methods.any { method ->
                        method.name == "Initialize" &&
                            server.interfaces.any { delegate ->
                                method.instance("void", STRING, delegate.name) &&
                                    delegate.methods.any { it.isClosedCallback() }
                            }
                    }
            }
        val connectClose =
            checkNotNull(bridge.getClassData(connectField.typeName)).methods.single {
                it.name == "Close" && it.instance("void")
            }
        val serverClose =
            server.methods.single {
                it.instance("void") &&
                    it.calls(serverClosed) &&
                    it.calls(connectClose) &&
                    it.uses(connectField)
            }

        val clientClosed =
            bridge
                .findMethod {
                    matcher {
                        name("OnClosed")
                        paramTypes("int", STRING)
                        returnType("void")
                    }
                }
                .single { callback ->
                    val type = callback.declaredClass ?: return@single false
                    callback.isClosedCallback() &&
                        !Modifier.isAbstract(callback.modifiers) &&
                        type.methods.any {
                            it.name == "OnChannelCreated" &&
                                it.paramTypeNames.size == 1 &&
                                it.returnTypeName == "void"
                        } &&
                        type.methods.any {
                            it.name == "OnMissedPackets" && it.instance("void", "int")
                        } &&
                        type.methods.any {
                            it.name == "OnRecoveredPackets" && it.instance("void")
                        } &&
                        type.fields.any { it.typeName == clientClose.declaredClassName } &&
                        type.methods.any { it.instance(FUTURE) && it.calls(clientClose) }
                }
        val client = checkNotNull(clientClosed.declaredClass)
        val clientField =
            client.fields.single {
                it.typeName == clientClose.declaredClassName && !Modifier.isStatic(it.modifiers)
            }
        val closeAsync =
            client.methods.single {
                it.instance(FUTURE) && it.calls(clientClose) && it.uses(clientField)
            }

        // 抽象メソッドはフックできない。明示終了が実際に JNI に進んだ時点を判定する。
        val nativeCloses =
            bridge
                .findMethod {
                    matcher {
                        name("Close")
                        paramTypes()
                        returnType("void")
                    }
                }
                .filter { Modifier.isNative(it.modifiers) && it.instance("void") }
        fun implementation(type: String) = nativeCloses.single { method ->
            method.declaredClass?.interfaces?.any { it.name == type } == true
        }
        val nativeConnectClose = implementation(connectField.typeName)
        val nativeClientClose = implementation(clientField.typeName)
        // 非ルーティング版が消えた世代でも、両アダプターの解放は独立して維持する。
        val optional =
            try {
                service(serverClose, client, closeAsync)
            } catch (_: Exception) {
                emptyMap()
            }
        return buildMap {
            put("server_connect_field", connectField.descriptor)
            put("server_adapter_on_closed", serverClosed.descriptor)
            put("server_adapter_close", serverClose.descriptor)
            put("connect_close", connectClose.descriptor)
            put("connect_native_close", nativeConnectClose.descriptor)
            nativeConnectClose.nativeFinalize()?.let {
                put("connect_native_finalize", it.descriptor)
            }
            put("client_adapter_on_closed", clientClosed.descriptor)
            put("client_adapter_close_async", closeAsync.descriptor)
            put("client_adapter_client_field", clientField.descriptor)
            put("client_native_close", nativeClientClose.descriptor)
            nativeClientClose.nativeFinalize()?.let { put("client_native_finalize", it.descriptor) }
            putAll(optional)
        }
    }

    private fun service(
        serverClose: MethodData,
        client: ClassData,
        closeAsync: MethodData,
    ): Map<String, String> {
        val stop =
            serverClose.callers.single {
                it.returnTypeName == FUTURE &&
                    it.paramTypeNames.size == 1 &&
                    !Modifier.isStatic(it.modifiers)
            }
        val instance = checkNotNull(stop.declaredClass)
        val trace = stop.paramTypeNames.single()
        val clientField =
            instance.fields.single { field ->
                client.interfaces.any { it.name == field.typeName } && stop.uses(field)
            }
        val serverField =
            instance.fields.single { it.typeName == serverClose.declaredClassName && stop.uses(it) }
        val handleClose =
            stop.invokes.single { method ->
                method.instance(FUTURE) &&
                    client.interfaces.any { type ->
                        type.interfaces.any { it.name == method.declaredClassName }
                    }
            }

        // 通常版だけが同じマップから remove(id, instance) に成功した後に停止する。
        val remove =
            stop.callers.single {
                it.paramTypeNames.take(2) == listOf(instance.name, trace) &&
                    it.invokes.any { call ->
                        call.declaredClassName == MAP &&
                            call.name == "remove" &&
                            call.paramTypeNames.size == 2
                    }
            }
        val owner = checkNotNull(remove.declaredClass)
        val options =
            owner.fields.single {
                it.typeName == MAP && !Modifier.isStatic(it.modifiers) && remove.uses(it)
            }
        val register =
            owner.methods.single {
                !Modifier.isStatic(it.modifiers) &&
                    it.returnTypeName == instance.name &&
                    it.paramTypeNames.size == 2 &&
                    it.paramTypeNames.last() == trace &&
                    it.uses(options) &&
                    it.invokes.any { call ->
                        call.declaredClassName in listOf("java.util.Map", MAP) && call.name == "put"
                    }
            }
        val id =
            register.invokes.single {
                it.declaredClassName == instance.name && it.instance(STRING) && remove.calls(it)
            }
        val connected =
            owner.methods.single {
                Modifier.isStatic(it.modifiers) &&
                    it.paramTypeNames ==
                        listOf(owner.name, instance.name, trace, handleClose.declaredClassName) &&
                    it.invokes.any { call ->
                        call.declaredClassName == FUTURE && call.name == "isDone"
                    } &&
                    it.invokes.any { call ->
                        call.declaredClassName == FUTURE && call.name == "complete"
                    }
            }
        val winner = owner.methods.single { it.instance(FUTURE) && connected.calls(it) }
        val disconnect =
            closeAsync.invokes.single { it.declaredClassName == client.name && it.instance(FUTURE) }
        return mapOf(
            "nano_options" to options.descriptor,
            "nano_register" to register.descriptor,
            "nano_id" to id.descriptor,
            "nano_winner" to winner.descriptor,
            "nano_connected" to connected.descriptor,
            "nano_stop" to stop.descriptor,
            "nano_server" to serverField.descriptor,
            "nano_client" to clientField.descriptor,
            "nano_handle_close" to handleClose.descriptor,
            "nano_disconnect" to disconnect.descriptor,
        )
    }
}
