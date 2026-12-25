package net.ryuya_dev.appbatterytools

import java.util.IdentityHashMap

/** エリアサービス自身の登録だけを管理し、他の位置情報購読には触れない。 */
internal class LocationLeases<O : Any, C : Any, L : Any>(
    private val remove: (C, L) -> Unit,
    private val failure: (Throwable) -> Unit,
) {
    private data class Lease<C, L>(val client: C, val callback: L)

    private val leases = IdentityHashMap<O, MutableList<Lease<C, L>>>()

    @Synchronized
    fun start(owner: O) {
        leases.getOrPut(owner) { mutableListOf() }
    }

    @Synchronized
    fun registered(owner: O, client: C, callback: L) {
        val current = leases[owner]
        if (current == null) {
            // 登録完了より先に破棄された所有者を復活させない。
            release(Lease(client, callback))
        } else if (current.none { it.client === client && it.callback === callback }) {
            current.add(Lease(client, callback))
        }
    }

    @Synchronized fun isIdle(): Boolean = leases.isEmpty()

    data class Removal(val requested: Int, val failed: Int)

    @Synchronized
    fun stop(owner: O): Removal {
        val released = leases.remove(owner) ?: return Removal(0, 0)
        val failures = released.count { !release(it) }
        return Removal(released.size, failures)
    }

    private fun release(lease: Lease<C, L>): Boolean =
        try {
            remove(lease.client, lease.callback)
            true
        } catch (error: Exception) {
            failure(error)
            false
        }
}
