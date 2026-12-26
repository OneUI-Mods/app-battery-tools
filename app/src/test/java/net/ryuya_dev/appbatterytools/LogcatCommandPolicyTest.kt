package net.ryuya_dev.appbatterytools

import org.junit.Assert.*
import org.junit.Test

class LogcatCommandPolicyTest {
    @Test
    fun blocksDirectExecutablesAndShellCommandPositions() {
        for (command in
            listOf(
                "logcat",
                " /system/bin/logcat -v time",
                "/vendor/bin/logcat",
                "sh -c 'logcat -d'",
                "/system/bin/sh -c \"echo ok && /system/bin/logcat -b main\"",
            )) {
            assertTrue(command, LogcatCommandPolicy.blocks(command))
        }
        for (script in
            listOf(
                "logcat -d | grep tag",
                "exec /system/bin/logcat",
                "a;logcat",
                "false || logcat",
                "'/system/bin/logcat' -c",
                "TAG=foo logcat",
                "echo x\nlogcat",
            )) {
            assertTrue(script, LogcatCommandPolicy.blocks(listOf("sh", "-c", script)))
        }
        assertTrue(LogcatCommandPolicy.blocks(listOf("/system/bin/logcat", "-v", "threadtime")))
    }

    @Test
    fun leavesOtherCommandsAndQuotedArgumentsUntouched() {
        for (command in
            listOf(
                "",
                "logcatd",
                "/tmp/logcat.txt",
                "echo logcat",
                "cat /tmp/logcat",
                "sh /tmp/logcat",
                "sh -c 'echo logcat'",
                "sh -c 'echo x # ; logcat'",
            )) {
            assertFalse(command, LogcatCommandPolicy.blocks(command))
        }
        assertFalse(LogcatCommandPolicy.blocks(emptyList()))
        assertFalse(LogcatCommandPolicy.blocks(listOf("sh", "-c", "printf 'x; logcat'")))
        assertFalse(LogcatCommandPolicy.blocks(listOf("/system/bin/sh", "-c", "echo hi", "logcat")))
        assertFalse(LogcatCommandPolicy.blocks(listOf("sh", "-c", "echo x\\; logcat")))
        assertFalse(LogcatCommandPolicy.blocks(listOf("echo", "/system/bin/logcat")))
    }
}
