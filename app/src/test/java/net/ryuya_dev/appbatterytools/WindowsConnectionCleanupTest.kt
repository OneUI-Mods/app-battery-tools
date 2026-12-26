package net.ryuya_dev.appbatterytools

import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** 端末の通信や JNI を起動せず、探索後のフィールドと呼び出し関係を再現する。 */
class WindowsConnectionCleanupTest {
    class OpenResult(val data: Any?)

    class Server {
        @JvmField val connect = Any()
        val opened = CompletableFuture<OpenResult>()
    }

    class Handle(@JvmField val client: Any = Any()) {
        var closes = 0
        val disconnect = CompletableFuture<Unit>()

        fun closeAsync(): CompletableFuture<Unit> {
            closes++
            return disconnect
        }
    }

    class Candidate(val id: String, @JvmField var handle: Handle? = null) {
        @JvmField val server = Server()
        var stops = 0
        var beforeStop: (() -> Boolean)? = null

        fun stop(trace: Any) {
            check(trace is Owner)
            stops++
            if (beforeStop?.invoke() == true) return
            server.opened.complete(OpenResult(null))
            handle?.closeAsync()
        }
    }

    class Owner {
        @JvmField val options = ConcurrentHashMap<String, Candidate>()
        val winner = CompletableFuture<Handle>()

        fun register() = Unit

        fun connected() = Unit
    }

    private val errors = ConcurrentLinkedQueue<Throwable>()
    private val closedServers = ConcurrentLinkedQueue<Any>()
    private val finalizedServers = ConcurrentLinkedQueue<Any>()
    private val cleanup =
        WindowsNanoLifecycleCleanup(
            { errors.add(it) },
            {},
            serverClose = { closedServers.add(it) },
            serverFinalize = { finalizedServers.add(it) },
        )
    private val owner = Owner()
    private val methods =
        mapOf(
            "nano_register" to Owner::class.java.getMethod("register"),
            "nano_connected" to Owner::class.java.getMethod("connected"),
            "nano_winner" to Owner::class.java.getMethod("getWinner"),
            "nano_id" to Candidate::class.java.getMethod("getId"),
            "nano_stop" to Candidate::class.java.getMethod("stop", Any::class.java),
            "nano_handle_close" to Handle::class.java.getMethod("closeAsync"),
            "nano_disconnect" to Handle::class.java.getMethod("getDisconnect"),
            "opened_future" to Server::class.java.getMethod("getOpened"),
            "result_data" to OpenResult::class.java.getMethod("getData"),
        )
    private val fields =
        mapOf(
            "nano_options" to Owner::class.java.getField("options"),
            "nano_client" to Candidate::class.java.getField("handle"),
            "nano_server" to Candidate::class.java.getField("server"),
            "server_connect_field" to Server::class.java.getField("connect"),
        )
    private val connections =
        WindowsConnectionCleanup(
            cleanup,
            Handle::class.java.getField("client"),
            methods::getValue,
            fields::getValue,
            { errors.add(it) },
            {},
        )

    private fun register(candidate: Candidate) {
        assertSame(
            candidate,
            connections.registering(owner, owner) {
                owner.options[candidate.id] = candidate
                candidate
            },
        )
    }

    private fun drain() {
        repeat(2) {
            val done = CountDownLatch(1)
            cleanup.submit { done.countDown() }
            assertTrue(done.await(3, TimeUnit.SECONDS))
        }
        assertTrue(errors.toString(), errors.isEmpty())
    }

    @After fun retire() = cleanup.retire()

    @Test
    fun stopsOnlyTheReplacedCandidate() {
        val first = Candidate("wifi")
        val other = Candidate("usb")
        val replacement = Candidate("wifi")
        register(first)
        register(other)
        register(first)
        register(replacement)
        drain()
        assertEquals(1, first.stops)
        assertEquals(0, replacement.stops)
        assertEquals(0, other.stops)
        assertSame(replacement, owner.options["wifi"])
    }

    @Test
    fun preservesAReinsertedCandidateWhenTheWorkerCatchesUp() {
        val gate = CountDownLatch(1)
        cleanup.submit { check(gate.await(3, TimeUnit.SECONDS)) }
        val first = Candidate("wifi")
        val second = Candidate("wifi")
        register(first)
        register(second)
        register(first)
        gate.countDown()
        drain()
        assertEquals(0, first.stops)
        assertEquals(1, second.stops)
    }

    @Test
    fun protectsWinningHandleAndOtherWrappersOfTheSameClient() {
        val winner = Handle()
        owner.winner.complete(winner)
        val active = Candidate("wifi", winner)
        val wrapper = Handle(winner.client)
        register(active)
        register(Candidate("wifi"))
        connections.afterConnected(owner, active, owner, winner)
        connections.afterConnected(owner, Candidate("usb", wrapper), owner, wrapper)
        drain()
        assertEquals(0, active.stops)
        assertEquals(0, winner.closes)
        assertEquals(0, wrapper.closes)
    }

    @Test
    fun connectionInProgressAndFailedElectionDoNotIdentifyALoser() {
        val connecting = Candidate("wifi")
        connecting.server.opened.complete(OpenResult(Any()))
        register(connecting)
        register(Candidate("wifi"))
        val handle = Handle()
        val pending = Candidate("usb", handle)
        connections.afterConnected(owner, pending, owner, handle)
        drain()
        owner.winner.cancel(false)
        connections.afterConnected(owner, pending, owner, handle)
        drain()
        assertEquals(0, connecting.stops)
        assertEquals(0, pending.stops)
        assertEquals(0, handle.closes)
    }

    @Test
    fun loserIsStoppedOnceEvenIfAlsoOverwritten() {
        val winner = Handle()
        val loser = Handle()
        val candidate = Candidate("wifi", loser)
        owner.winner.complete(winner)
        register(candidate)
        connections.afterConnected(owner, candidate, owner, loser)
        register(Candidate("wifi"))
        connections.afterConnected(owner, candidate, owner, loser)
        drain()
        assertEquals(1, candidate.stops)
        assertEquals(1, loser.closes)
        assertEquals(0, winner.closes)
    }

    @Test
    fun aClientArrivingDuringStopIsProtectedUntilElectionFinishes() {
        val old = Candidate("wifi")
        val handle = Handle()
        old.beforeStop = {
            cleanup.associateServer(handle.client, old.server.connect)
            old.server.opened.complete(OpenResult(handle.client))
            old.handle = handle
            val server = old.server.connect
            cleanup.explicit(server, true) {
                cleanup.onClosed(server, { closedServers.add(it) }, { finalizedServers.add(it) }) {}
                assertTrue(connections.protectServer(server))
            }
            assertFalse(connections.protectServer(Any()))
            assertSame(handle.disconnect, connections.protectedDisconnect(handle))
            assertNull(connections.protectedDisconnect(Handle()))
            true
        }
        register(old)
        register(Candidate("wifi"))
        drain()
        assertEquals(0, handle.closes)
        assertTrue(closedServers.isEmpty())
        assertTrue(finalizedServers.isEmpty())
        old.beforeStop = null
        owner.winner.complete(Handle())
        connections.afterConnected(owner, old, owner, handle)
        drain()
        assertEquals(1, handle.closes)
        cleanup.onClosed(handle.client, {}) {}
        drain()
        assertSame(old.server.connect, closedServers.single())
        assertSame(old.server.connect, finalizedServers.single())
    }

    @Test
    fun lateLosingHandleIsReleasedAfterItsServerWasAlreadyStopped() {
        val old = Candidate("wifi")
        register(old)
        register(Candidate("wifi"))
        drain()
        owner.winner.complete(Handle())
        val late = Handle()
        old.handle = late
        connections.afterConnected(owner, old, owner, late)
        drain()
        assertEquals(1, old.stops)
        assertEquals(1, late.closes)
    }
}
