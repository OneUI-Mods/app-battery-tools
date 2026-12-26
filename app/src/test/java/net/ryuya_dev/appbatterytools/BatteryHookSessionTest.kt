package net.ryuya_dev.appbatterytools

import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Chain
import io.github.libxposed.api.XposedInterface.HookBuilder
import io.github.libxposed.api.XposedInterface.HookHandle
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryHookSessionTest {
    private val target = String::class.java.getDeclaredMethod("length")
    private val events = mutableListOf<String>()
    private val active = mutableMapOf<Int, Hooker>()
    private var nextId = 0
    private var expectedMode = XposedInterface.ExceptionMode.PROTECTIVE
    private val framework =
        fake<XposedInterface> { _, method, arguments ->
            when (method) {
                "hook" -> builder()
                "log" -> {
                    events += "log-${arguments.last()!!::class.java.simpleName}"
                    null
                }
                else -> error(method)
            }
        }
    private val session = BatteryHookSession(framework)

    private fun builder(): HookBuilder =
        fake<HookBuilder> { proxy, method, arguments ->
            when (method) {
                "setExceptionMode" -> {
                    assertEquals(expectedMode, arguments.single())
                    proxy
                }
                "intercept" -> {
                    val id = ++nextId
                    active[id] = arguments.single() as Hooker
                    fake<HookHandle> { _, name, _ ->
                        check(name == "unhook")
                        events += "unhook-$id"
                        active.remove(id)
                        null
                    }
                }
                else -> error(method)
            }
        }

    private inline fun <reified T : Any> fake(
        crossinline call: (Any, String, Array<out Any?>) -> Any?,
    ): T {
        val type = T::class.java
        return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            call(proxy, method.name, args ?: emptyArray())
        } as T
    }

    @Test
    fun logcatThrowsOnlyForTheSelectedProcessAndRetiresAllOverloads() {
        expectedMode = XposedInterface.ExceptionMode.PASSTHROUGH
        val hooks = LogcatProcessGuardHooks(session) { events += "blocked" }
        session.transaction { hooks.install() }
        val overloads =
            Runtime::class.java.declaredMethods.count {
                it.name == "exec" && java.lang.reflect.Modifier.isPublic(it.modifiers)
            }
        assertEquals(overloads + 1, active.size)
        val process = active.values.last()
        fun chain(command: String) =
            fake<Chain> { _, method, _ ->
                when (method) {
                    "getThisObject" -> ProcessBuilder(command)
                    "proceed" -> "original"
                    else -> error(method)
                }
            }
        val error =
            assertThrows(java.io.IOException::class.java) {
                process.intercept(chain("/system/bin/logcat"))
            }
        assertEquals("Blocked background logcat by AppBatteryTools", error.message)
        assertEquals("original", process.intercept(chain("echo")))
        for (hook in active.values.toList().dropLast(1)) {
            for (argument in listOf("logcat -d", arrayOf("sh", "-c", "logcat -d"))) {
                assertThrows(java.io.IOException::class.java) {
                    hook.intercept(
                        fake<Chain> { _, name, _ ->
                            check(name == "getArgs")
                            listOf(argument)
                        },
                    )
                }
            }
        }
        assertTrue(session.tryRetire {})
        assertTrue(active.isEmpty())
        assertEquals("original", process.intercept(chain("logcat")))
    }

    @Test
    fun outerFailureRollsBackNestedRegistrationsInReverseOrderOnlyOnce() {
        val failure = IllegalStateException()
        val thrown =
            assertThrows(IllegalStateException::class.java) {
                session.transaction {
                    val first = session.hook(target).intercept { "first" }
                    session.beforeRetirement { false }
                    session.onRetire {
                        events += "listener"
                        first.unhook()
                    }
                    session.transaction {
                        session.hook(target).intercept { "second" }
                        session.beforeRetirement { false }
                        session.onRetire { events += "timer" }
                    }
                    session.hook(target).intercept { "third" }
                    throw failure
                }
            }

        assertSame(failure, thrown)
        val expected = listOf("unhook-3", "timer", "unhook-2", "listener", "unhook-1")
        assertEquals(expected, events)
        assertTrue(active.isEmpty())
        assertFalse(session.isRetired)
        assertTrue(session.tryRetire {})
        assertEquals(expected, events)
    }

    @Test
    fun retryCommitsOnlyNewRegistrationsAndPreservesEarlierReadinessOrder() {
        val shared = {
            events += "shared"
            true
        }
        session.beforeRetirement(shared)
        session.beforeRetirement {
            events += "existing"
            true
        }
        assertThrows(IllegalStateException::class.java) {
            session.transaction {
                session.hook(target).intercept { "old" }
                session.beforeRetirement(shared)
                session.onRetire { events += "old" }
                session.transaction { error("登録失敗") }
            }
        }
        assertEquals(listOf("old", "unhook-1"), events)
        assertTrue(active.isEmpty())
        events.clear()

        session.transaction {
            val handle = session.hook(target).intercept { "new" }
            session.beforeRetirement {
                events += "ready"
                true
            }
            session.onRetire {
                events += "new"
                handle.unhook()
            }
            session.transaction { session.onRetire { events += "nested" } }
        }
        assertEquals(1, active.size)
        assertTrue(events.isEmpty())
        assertTrue(session.tryRetire { events += "save" })
        assertFalse(session.tryRetire { events += "duplicate" })
        assertTrue(active.isEmpty())
        assertEquals(
            listOf("shared", "existing", "ready", "save", "nested", "new", "unhook-2"),
            events,
        )
    }

    @Test
    fun readinessAndSaveFailuresKeepHookActiveUntilRetirementSucceeds() {
        var ready = false
        val chain =
            fake<Chain> { _, method, _ ->
                check(method == "proceed")
                "original"
            }
        session.transaction {
            session.hook(target).intercept { "hooked" }
            session.beforeRetirement { ready }
            session.onRetire { events += "cleanup" }
        }
        val hook = active.values.single()

        assertFalse(session.tryRetire { events += "unexpected" })
        assertFalse(session.isRetired)
        assertEquals("hooked", hook.intercept(chain))
        ready = true
        assertThrows(IllegalStateException::class.java) {
            session.tryRetire { error("保存失敗") }
        }
        assertFalse(session.isRetired)
        assertTrue(events.isEmpty())
        assertEquals("hooked", hook.intercept(chain))

        assertTrue(session.tryRetire { events += "save" })
        assertTrue(session.isRetired)
        assertEquals("original", hook.intercept(chain))
        assertEquals(listOf("save", "cleanup"), events)
    }

    @Test
    fun failingCleanupDoesNotMaskInstallFailureOrPreventOtherCleanup() {
        val failure = IllegalArgumentException()
        val thrown =
            assertThrows(IllegalArgumentException::class.java) {
                session.transaction {
                    session.hook(target).intercept { "hooked" }
                    session.onRetire { error("解除失敗") }
                    throw failure
                }
            }
        assertSame(failure, thrown)
        assertTrue(session.tryRetire {})
        assertEquals(listOf("log-IllegalStateException", "unhook-1"), events)
    }
}
