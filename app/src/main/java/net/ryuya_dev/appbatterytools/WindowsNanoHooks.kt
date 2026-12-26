package net.ryuya_dev.appbatterytools

import android.os.Bundle
import java.lang.reflect.Field
import java.lang.reflect.Method
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod

/** 対象アダプターから呼ばれた終了と、ネイティブ側から届く終了を区別する。 */
internal class WindowsNanoHooks(
    private val module: BatteryHookSession,
    private val loader: ClassLoader,
    private val config: Bundle,
    private val failed: (Throwable) -> Unit,
    private val changed: () -> Unit,
) {
    private val cleanup = WindowsNanoLifecycleCleanup(failed, changed)

    private fun method(key: String) =
        DexMethod(checkNotNull(config.getString(key))).getMethodInstance(loader).apply {
            isAccessible = true
        }

    private fun field(key: String) =
        DexField(checkNotNull(config.getString(key))).getFieldInstance(loader).apply {
            isAccessible = true
        }

    fun install(): WindowsNanoLifecycleCleanup {
        module.beforeRetirement(cleanup::idle)
        module.onRetire(cleanup::retire)
        val client = field("client_adapter_client_field")
        val connections = resolveConnections(client)
        adapter(
            field("server_connect_field"),
            method("server_adapter_on_closed"),
            method("server_adapter_close"),
            method("connect_close"),
            method("connect_native_close"),
            server = true,
            connections,
        )
        adapter(
            client,
            method("client_adapter_on_closed"),
            method("client_adapter_close_async"),
            method("client_close"),
            method("client_native_close"),
            server = false,
            connections,
        )
        connections?.install(module)
        return cleanup
    }

    private fun resolveConnections(client: Field): WindowsConnectionCleanup? {
        if (config.getString("nano_register") == null) return null
        return try {
            WindowsConnectionCleanup(cleanup, client, ::method, ::field, failed, changed)
        } catch (error: Exception) {
            failed(error)
            null
        } catch (error: LinkageError) {
            failed(error)
            null
        }
    }

    private fun adapter(
        field: Field,
        onClosed: Method,
        explicit: Method,
        close: Method,
        nativeClose: Method,
        server: Boolean,
        connections: WindowsConnectionCleanup?,
    ) {
        val release: (Any) -> Unit = { close.invoke(it) }
        module.hook(nativeClose).intercept { chain ->
            val handle = chain.thisObject ?: return@intercept chain.proceed()
            if (server && connections?.protectServer(handle) == true) return@intercept null
            cleanup.nativeClose(handle, release) { chain.proceed() }
        }
        module.hook(explicit).intercept { chain ->
            val adapter = chain.thisObject ?: return@intercept chain.proceed()
            if (!server)
                connections?.protectedDisconnect(adapter)?.let {
                    return@intercept it
                }
            val handle = field.get(adapter) ?: return@intercept chain.proceed()
            cleanup.explicit(handle, server) { chain.proceed() }
        }
        module.hook(onClosed).intercept { chain ->
            val handle = field.get(chain.thisObject) ?: return@intercept chain.proceed()
            cleanup.onClosed(handle, release) { chain.proceed() }
        }
    }
}
