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
    private val cleanup =
        WindowsNanoLifecycleCleanup({ errors.add(it) }, { changes.incrementAndGet() })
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
