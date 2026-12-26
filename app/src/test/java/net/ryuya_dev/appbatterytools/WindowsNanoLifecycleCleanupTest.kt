package net.ryuya_dev.appbatterytools

import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class WindowsNanoLifecycleCleanupTest {
    private val errors = ConcurrentLinkedQueue<Throwable>()
    private val changes = AtomicInteger()
    private val servers = ConcurrentLinkedQueue<Pair<Any, Thread>>()
    private val calls = ConcurrentLinkedQueue<Pair<Any, Thread>>()
    private val finalizations = ConcurrentLinkedQueue<Pair<Any, Thread>>()
    private val order = ConcurrentLinkedQueue<Pair<String, Any>>()
    private val cleanup =
        WindowsNanoLifecycleCleanup(
            { errors.add(it) },
            { changes.incrementAndGet() },
            serverClose = {
                servers.add(it to Thread.currentThread())
                order.add("Close" to it)
            },
            serverFinalize = ::finalizeHandle,
            clientFinalize = ::finalizeHandle,
        )
    private val close: (Any) -> Unit = {
        calls.add(it to Thread.currentThread())
        order.add("Close" to it)
    }

    private fun finalizeHandle(handle: Any) {
        cleanup.nativeFinalize(handle) {
            finalizations.add(handle to Thread.currentThread())
            assertNull(cleanup.nativeFinalize(handle) { fail("解放処理に再入した") })
            order.add("finalize" to handle)
        }
    }

    private fun drain(lifecycle: WindowsNanoLifecycleCleanup = cleanup) {
        // クライアントの処理から追加されるサーバーの処理まで待つ。
        repeat(2) {
            val done = CountDownLatch(1)
            lifecycle.submit { done.countDown() }
            assertTrue(done.await(3, TimeUnit.SECONDS))
        }
        assertTrue(errors.toString(), errors.isEmpty())
    }

    @After fun retire() = cleanup.retire()

    @Test
    fun explicitServerCloseFinalizesOnceOnWorkerAfterSynchronousNotification() {
        val server = Any()
        repeat(2) {
            cleanup.explicit(server, true) {
                cleanup.onClosed(server, close, ::finalizeHandle) {}
                if (it == 0) assertTrue(cleanup.idle())
                cleanup.nativeClose(server, close, ::finalizeHandle) { close(server) }
            }
        }
        drain()
        assertNull(cleanup.nativeFinalize(server) { fail("サーバーを再解放した") })
        assertEquals(listOf("Close" to server, "finalize" to server), order.toList())
        assertSame(Thread.currentThread(), calls.single().second)
        assertNotSame(Thread.currentThread(), finalizations.single().second)
        assertEquals("WindowsNanoClose", finalizations.single().second.name)
        assertEquals(1, changes.get())
    }

    private fun assertClientThenServer(client: Any, server: Any) {
        drain()
        assertNull(cleanup.nativeFinalize(client) { fail("クライアントを再解放した") })
        assertNull(cleanup.nativeFinalize(server) { fail("サーバーを再解放した") })
        assertEquals(
            listOf(
                "Close" to client,
                "finalize" to client,
                "Close" to server,
                "finalize" to server,
            ),
            order.toList(),
        )
        val worker = servers.single().second
        assertNotSame(Thread.currentThread(), worker)
        assertTrue(finalizations.all { it.second === worker })
    }

    @Test
    fun clientNotificationClosesAndFinalizesBothInOrderOnOneWorker() {
        val client = Any()
        val server = Any()
        cleanup.associateServer(client, server)
        cleanup.onClosed(client, close, ::finalizeHandle) { assertTrue(order.isEmpty()) }
        assertClientThenServer(client, server)
        assertSame(servers.single().second, calls.single().second)
        assertEquals(2, changes.get())
    }

    @Test
    fun explicitClientFinalizesBeforeServerEvenWithSynchronousNotification() {
        val client = Any()
        val server = Any()
        cleanup.associateServer(client, server)
        val result =
            cleanup.explicit(client, false) {
                cleanup.nativeClose(client, close, ::finalizeHandle) {
                    cleanup.onClosed(client, close, ::finalizeHandle) {}
                    drain()
                    assertTrue(order.isEmpty())
                    close(client)
                    client
                }
            }
        assertSame(client, result)
        assertClientThenServer(client, server)
        assertSame(Thread.currentThread(), calls.single().second)
        assertEquals(2, changes.get())
    }

    @Test
    fun duplicateNotificationsWhileQueuedCannotFinalizeBeforeClose() {
        val client = Any()
        val server = Any()
        cleanup.associateServer(client, server)
        val gate = CountDownLatch(1)
        cleanup.submit { check(gate.await(3, TimeUnit.SECONDS)) }
        try {
            repeat(3) { cleanup.onClosed(client, close, ::finalizeHandle) {} }
            assertNull(cleanup.nativeFinalize(client) { fail("予約済みの解放に割り込んだ") })
            assertTrue(order.isEmpty())
        } finally {
            gate.countDown()
        }
        assertClientThenServer(client, server)
    }

    @Test
    fun unmanagedFinalizerPassesThroughEvenForAnEqualHandle() {
        val managed = listOf(1)
        val other = listOf(1)
        assertTrue(cleanup.finalizeLater(managed, ::finalizeHandle))
        assertFalse(cleanup.finalizeLater(managed, ::finalizeHandle))
        drain()
        assertSame(managed, finalizations.single().first)
        assertNull(cleanup.nativeFinalize(managed) { fail("解放済み") })
        repeat(2) { assertSame(other, cleanup.nativeFinalize(other) { other }) }
    }

    @Test
    fun disconnectReleasesOnlyTheAssociatedServerAfterTheCallback() {
        val first = listOf(1)
        val second = listOf(1)
        val firstServer = listOf(2)
        val secondServer = listOf(2)
        cleanup.associateServer(first, firstServer)
        cleanup.associateServer(second, secondServer)
        cleanup.explicit(first, false) { CompletableFuture.completedFuture(null) }
        assertFalse(cleanup.idle())
        cleanup.onClosed(first, close) {
            assertTrue(servers.isEmpty())
            assertTrue(calls.isEmpty())
        }
        cleanup.onClosed(first, close) {}
        drain()
        assertSame(first, calls.single().first)
        assertSame(firstServer, servers.single().first)
        assertSame(calls.single().second, servers.single().second)
        assertNotSame(Thread.currentThread(), servers.single().second)
        assertEquals(2, changes.get())

        cleanup.onClosed(second, close) {}
        drain()
        assertEquals(2, servers.size)
        assertSame(secondServer, servers.last().first)
    }

    @Test
    fun lateClientDisconnectDoesNotReleaseTheActiveClientsServer() {
        val active = Any()
        val late = Any()
        val server = Any()
        cleanup.associateServer(active, server)
        cleanup.associateServer(late, server)
        cleanup.onClosed(late, close) {}
        drain()
        assertTrue(servers.isEmpty())
        assertTrue(finalizations.isEmpty())
        cleanup.onClosed(active, close) {}
        drain()
        assertSame(server, servers.single().first)
        assertSame(server, finalizations.single().first)
    }

    @Test
    fun nativeClientCloseWithoutNotificationReleasesServerOnceOnWorker() {
        val client = Any()
        val server = Any()
        cleanup.associateServer(client, server)
        repeat(2) {
            cleanup.explicit(client, false) {
                cleanup.nativeClose(client, close, ::finalizeHandle) {
                    assertTrue(servers.isEmpty())
                    close(client)
                }
            }
        }
        assertClientThenServer(client, server)
        assertSame(Thread.currentThread(), calls.single().second)
        assertEquals(2, changes.get())
    }

    @Test
    fun directNativeCloseOfAssociatedClientHandlesSynchronousNotification() {
        val client = Any()
        val server = Any()
        cleanup.associateServer(client, server)
        cleanup.nativeClose(client, close, ::finalizeHandle) {
            cleanup.onClosed(client, close, ::finalizeHandle) {}
            drain()
            assertTrue(order.isEmpty())
            close(client)
        }
        cleanup.onClosed(client, close, ::finalizeHandle) {}
        assertClientThenServer(client, server)
    }

    @Test
    fun notificationOnAnotherThreadWaitsForNativeCloseToReturn() {
        val client = Any()
        val server = Any()
        cleanup.associateServer(client, server)
        cleanup.explicit(client, false) {
            cleanup.nativeClose(client, close, ::finalizeHandle) {
                CompletableFuture.runAsync { cleanup.onClosed(client, close, ::finalizeHandle) {} }
                    .get(3, TimeUnit.SECONDS)
                drain()
                assertTrue(order.isEmpty())
                close(client)
            }
        }
        assertClientThenServer(client, server)
    }

    @Test
    fun failedNativeCloseWaitsForActualDisconnection() {
        val client = Any()
        val server = Any()
        cleanup.associateServer(client, server)
        assertThrows(IllegalStateException::class.java) {
            cleanup.explicit(client, false) {
                cleanup.nativeClose(client, close, ::finalizeHandle) { error("終了失敗") }
            }
        }
        drain()
        assertTrue(servers.isEmpty())
        assertTrue(finalizations.isEmpty())
        cleanup.onClosed(client, close, ::finalizeHandle) {}
        drain()
        assertSame(server, servers.single().first)
        assertEquals(listOf(client, server), finalizations.map { it.first })
    }

    @Test
    fun missingFinalizersStillPassBothHookedClosesOnlyOnce() {
        lateinit var lifecycle: WindowsNanoLifecycleCleanup
        val throughHook: (Any) -> Unit = { handle ->
            lifecycle.nativeClose(handle, close) { close(handle) }
        }
        lifecycle = WindowsNanoLifecycleCleanup({ errors.add(it) }, {}, throughHook)
        val client = Any()
        val server = Any()
        try {
            lifecycle.associateServer(client, server)
            lifecycle.onClosed(client, throughHook, null) {}
            drain(lifecycle)
            lifecycle.associateServer(client, server)
            throughHook(client)
            throughHook(server)
            assertTrue(errors.toString(), errors.isEmpty())
            assertEquals(listOf(client, server), calls.map { it.first })
            assertTrue(calls.all { it.second !== Thread.currentThread() })
            assertSame(client, lifecycle.nativeFinalize(client) { client })
            assertSame(server, lifecycle.nativeFinalize(server) { server })
        } finally {
            lifecycle.retire()
        }
    }

    @Test
    fun serverAlreadyStoppedByHostIsNotClosedAgainEvenForLateClient() {
        val server = Any()
        val client = Any()
        cleanup.associateServer(client, server)
        cleanup.explicit(server, true) {
            cleanup.onClosed(server, close) {}
            cleanup.nativeClose(server, close) { close(server) }
        }
        cleanup.onClosed(client, close) {}
        val late = Any()
        cleanup.associateServer(late, server)
        cleanup.closeLater(late, close)
        drain()
        assertTrue(servers.isEmpty())
        assertEquals(3, calls.size)
        assertSame(Thread.currentThread(), calls.single { it.first === server }.second)
    }

    @Test
    fun serverQueuedByDisconnectIsNotClosedAgainByHost() {
        val server = Any()
        val client = Any()
        cleanup.associateServer(client, server)
        val gate = CountDownLatch(1)
        cleanup.submit { check(gate.await(3, TimeUnit.SECONDS)) }
        try {
            cleanup.onClosed(client, close) {}
            // クライアントの終了後、予約済みのサーバー終了より先にホストから終了する。
            cleanup.submit {
                cleanup.explicit(server, true) {
                    cleanup.onClosed(server, close) {}
                    cleanup.nativeClose(server, close) { close(server) }
                }
            }
        } finally {
            gate.countDown()
        }
        drain()
        assertSame(client, calls.single().first)
        assertSame(server, servers.single().first)
    }

    @Test
    fun nativeCallbacksCloseOnOneDaemonEvenForEqualHandles() {
        val first = listOf(1)
        val other = listOf(1)
        val caller = Thread.currentThread()
        repeat(3) { cleanup.onClosed(first, close) {} }
        cleanup.onClosed(other, close) {}
        drain()
        assertEquals(2, calls.size)
        assertSame(first, calls.first().first)
        assertSame(other, calls.last().first)
        val worker = calls.first().second
        assertNotSame(caller, worker)
        assertSame(worker, calls.last().second)
        assertTrue(worker.isDaemon)
        assertEquals("WindowsNanoClose", worker.name)
        assertEquals(2, changes.get())
        assertTrue(servers.isEmpty())
    }

    @Test
    fun workerExitsAfterIdleAndRestartsForAnotherHandle() {
        cleanup.onClosed(Any(), close) {}
        drain()
        val first = calls.single().second
        first.join(5_000)
        assertFalse(first.isAlive)
        assertTrue(cleanup.idle())
        cleanup.onClosed(Any(), close) {}
        drain()
        assertNotSame(first, calls.last().second)
    }

    class LateClient {
        val calls = AtomicInteger()

        fun close() {
            calls.incrementAndGet()
        }
    }

    class Handoff(val data: Any?) {
        fun future() = CompletableFuture.completedFuture(this)
    }

    @Test
    fun failedHandoffSharesOwnershipWithNativeCleanup() {
        val late =
            WindowsClientCleanup(
                Handoff::class.java.getMethod("future"),
                Handoff::class.java.getMethod("getData"),
                LateClient::class.java.getMethod("close"),
                cleanup,
            )
        val client = LateClient()
        assertFalse(late.afterOpened(Handoff(client), client))
        assertTrue(late.afterOpened(Handoff(null), client))
        drain()
        assertEquals(1, client.calls.get())
        assertSame(client, finalizations.single().first)
        assertNotSame(Thread.currentThread(), finalizations.single().second)
        cleanup.onClosed(client, { client.close() }, ::finalizeHandle) {}
        drain()
        assertEquals(1, client.calls.get())
        assertEquals(1, finalizations.size)
        assertEquals(1, changes.get())
    }

    @Test
    fun explicitServerCloseOwnsItsCallbackButNotAnotherHandle() {
        val server = Any()
        val other = Any()
        cleanup.explicit(server, true) {
            cleanup.onClosed(server, close) {}
            assertTrue(cleanup.idle())
            cleanup.onClosed(other, close) {}
            cleanup.nativeClose(server, close) { close(server) }
        }
        cleanup.onClosed(server, close) {}
        drain()
        assertEquals(2, calls.size)
        assertSame(Thread.currentThread(), calls.single { it.first === server }.second)
        assertNotSame(Thread.currentThread(), calls.single { it.first === other }.second)
    }

    @Test
    fun skippedCloseAsyncDoesNotClaimTheHandle() {
        val client = Any()
        cleanup.explicit(client, false) { CompletableFuture.completedFuture(null) }
        cleanup.onClosed(client, close) {}
        cleanup.explicit(client, false) { cleanup.nativeClose(client, close) { close(client) } }
        drain()
        assertSame(client, calls.single().first)
        assertNotSame(Thread.currentThread(), calls.single().second)
    }

    @Test
    fun explicitClientCloseAndSynchronousCallbackAreNotRepeated() {
        val client = Any()
        cleanup.explicit(client, false) {
            cleanup.nativeClose(client, close) {
                close(client)
                cleanup.onClosed(client, close) {}
            }
        }
        cleanup.onClosed(client, close) {}
        drain()
        assertSame(Thread.currentThread(), calls.single().second)
    }

    @Test
    fun explicitCloseReenteredByNativeNotificationIsOffloaded() {
        val server = Any()
        cleanup.onClosed(server, close) {
            cleanup.explicit(server, true) {
                cleanup.onClosed(server, close) {}
                cleanup.nativeClose(server, close) { close(server) }
            }
        }
        drain()
        assertNotSame(Thread.currentThread(), calls.single().second)
    }

    @Test
    fun concurrentNativeAndExplicitClosuresClaimEachHandleOnce() {
        val handles = List(128) { Any() }
        val start = CountDownLatch(1)
        val threads =
            List(6) { index ->
                thread {
                    start.await()
                    for (handle in handles) {
                        if (index % 2 == 0) cleanup.onClosed(handle, close, ::finalizeHandle) {}
                        else
                            cleanup.explicit(handle, true) {
                                cleanup.onClosed(handle, close, ::finalizeHandle) {}
                                cleanup.nativeClose(handle, close, ::finalizeHandle) {
                                    close(handle)
                                }
                            }
                    }
                }
            }
        start.countDown()
        threads.forEach {
            it.join(3000)
            assertFalse(it.isAlive)
        }
        drain()
        assertEquals(handles.size, calls.size)
        assertEquals(handles.toSet(), calls.map { it.first }.toSet())
        for (actions in order.groupBy({ it.second }, { it.first }).values) {
            assertEquals(listOf("Close", "finalize"), actions)
        }
    }

    @Test
    fun otherFeaturesUsingTheSameNativeMethodAreUnaffected() {
        val external = Any()
        repeat(2) { cleanup.nativeClose(external, close) { close(external) } }
        assertEquals(2, calls.size)
        assertTrue(cleanup.idle())
    }

    @Test
    fun throwingOriginalRestoresStateAndAllowsLaterNotification() {
        val server = Any()
        assertThrows(IllegalStateException::class.java) {
            cleanup.explicit(server, true) { error("中断") }
        }
        cleanup.onClosed(server, close) {}
        drain()
        assertSame(server, calls.single().first)
    }
}
