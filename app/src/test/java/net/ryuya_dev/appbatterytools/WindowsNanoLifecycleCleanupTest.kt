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
    private val cleanup =
        WindowsNanoLifecycleCleanup({ errors.add(it) }, { changes.incrementAndGet() }) {
            servers.add(it to Thread.currentThread())
        }
    private val calls = ConcurrentLinkedQueue<Pair<Any, Thread>>()
    private val close: (Any) -> Unit = { calls.add(it to Thread.currentThread()) }

    private fun drain() {
        val done = CountDownLatch(1)
        cleanup.submit { done.countDown() }
        assertTrue(done.await(3, TimeUnit.SECONDS))
        assertTrue(errors.toString(), errors.isEmpty())
    }

    @After fun retire() = cleanup.retire()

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
        cleanup.onClosed(active, close) {}
        drain()
        assertSame(server, servers.single().first)
    }

    @Test
    fun nativeClientCloseWithoutNotificationReleasesServerOnceOnWorker() {
        val client = Any()
        val server = Any()
        cleanup.associateServer(client, server)
        repeat(2) {
            cleanup.explicit(client, false) {
                cleanup.nativeClose(client, close) {
                    assertTrue(servers.isEmpty())
                    close(client)
                }
            }
        }
        drain()
        assertSame(Thread.currentThread(), calls.single().second)
        assertSame(server, servers.single().first)
        assertNotSame(Thread.currentThread(), servers.single().second)
        assertEquals(1, changes.get())
    }

    @Test
    fun directNativeCloseOfAssociatedClientHandlesSynchronousNotification() {
        val client = Any()
        val server = Any()
        cleanup.associateServer(client, server)
        cleanup.nativeClose(client, close) {
            close(client)
            cleanup.onClosed(client, close) {}
        }
        cleanup.onClosed(client, close) {}
        drain()
        assertSame(client, calls.single().first)
        assertSame(server, servers.single().first)
        assertNotSame(Thread.currentThread(), servers.single().second)
    }

    @Test
    fun failedNativeCloseWaitsForActualDisconnection() {
        val client = Any()
        val server = Any()
        cleanup.associateServer(client, server)
        assertThrows(IllegalStateException::class.java) {
            cleanup.explicit(client, false) {
                cleanup.nativeClose(client, close) { error("終了失敗") }
            }
        }
        drain()
        assertTrue(servers.isEmpty())
        cleanup.onClosed(client, close) {}
        drain()
        assertSame(server, servers.single().first)
    }

    @Test
    fun workerPassesThroughHookedNativeMethodsOnlyOncePerHandle() {
        lateinit var lifecycle: WindowsNanoLifecycleCleanup
        val throughHook: (Any) -> Unit = { handle ->
            lifecycle.nativeClose(handle, close) { close(handle) }
        }
        lifecycle = WindowsNanoLifecycleCleanup({ errors.add(it) }, {}, throughHook)
        val client = Any()
        val server = Any()
        try {
            lifecycle.associateServer(client, server)
            lifecycle.onClosed(client, throughHook) {}
            val done = CountDownLatch(1)
            lifecycle.submit { done.countDown() }
            assertTrue(done.await(3, TimeUnit.SECONDS))
            lifecycle.associateServer(client, server)
            throughHook(client)
            throughHook(server)
            assertTrue(errors.toString(), errors.isEmpty())
            assertEquals(listOf(client, server), calls.map { it.first })
            assertTrue(calls.all { it.second !== Thread.currentThread() })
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
            cleanup.explicit(server, true) {
                cleanup.onClosed(server, close) {}
                cleanup.nativeClose(server, close) { close(server) }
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
        cleanup.onClosed(client, { client.close() }) {}
        drain()
        assertEquals(1, client.calls.get())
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
                        if (index % 2 == 0) cleanup.onClosed(handle, close) {}
                        else
                            cleanup.explicit(handle, true) {
                                cleanup.onClosed(handle, close) {}
                                cleanup.nativeClose(handle, close) { close(handle) }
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
