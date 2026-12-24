package net.ryuya_dev.appbatterytools

import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** root（su）経由でオンデマンドにプロセス一覧を取得し、安全確認済みのゾンビ・残留プロセスのみを タスクキルするユーティリティ。常駐スレッドや定期ポーリングは一切持たない。 */
internal object RootProcessManager {
    private const val COMMAND_TIMEOUT_SECONDS = 5L
    private const val NORMAL_STREAM_JOIN_MS = 1_000L
    private const val ABORT_STREAM_JOIN_MS = 500L
    private const val PS_COMMAND = "ps -A -o PID,PPID,UID,STAT,RSS,ETIME,ARGS"

    sealed class ScanResult {
        data class Success(val report: ZombieScanReport) : ScanResult()

        data class RootUnavailable(val detail: String) : ScanResult()

        data class Error(val detail: String) : ScanResult()
    }

    data class KillResult(
        val killedPids: List<Int>,
        val failedPids: List<Int>,
        val rootUnavailable: Boolean = false,
    )

    /** 現在の全プロセスをroot権限でスキャンし、ゾンビおよび補助プロセスを解析する。 */
    fun scan(): ScanResult {
        val exec = runRootCommand(PS_COMMAND)
        if (exec.rootUnavailable) {
            return ScanResult.RootUnavailable(exec.stderr.ifBlank { "su unavailable" })
        }
        if (exec.exitCode != 0 || exec.stdout.isBlank()) {
            return ScanResult.Error(exec.stderr.ifBlank { "exit=${exec.exitCode}" })
        }
        val entries = ZombieProcessDetector.parsePsOutput(exec.stdout)
        return ScanResult.Success(ZombieProcessDetector.analyze(entries))
    }

    /** 安全性検証を通過したプロセスのみをPID指定で終了する。 */
    fun killProcesses(targets: List<ProcessEntry>): KillResult {
        val safePids =
            targets.filter { ZombieProcessDetector.isSafeToKill(it) }.map { it.pid }.distinct()
        if (safePids.isEmpty()) {
            return KillResult(emptyList(), emptyList())
        }

        val pidArgs = safePids.joinToString(" ")
        // 検証済みの正の整数PIDのみを渡し、終了後に/proc/<pid>の消滅を確認する。
        val command =
            "kill -9 $pidArgs 2>/dev/null || true; " +
                "for p in $pidArgs; do " +
                "if [ -d /proc/\$p ]; then echo ALIVE:\$p; else echo DEAD:\$p; fi; " +
                "done"
        val exec = runRootCommand(command)
        if (exec.rootUnavailable) {
            return KillResult(emptyList(), safePids, rootUnavailable = true)
        }

        val killed = ArrayList<Int>()
        val failed = ArrayList<Int>()
        val statusByPid = HashMap<Int, Boolean>()
        for (line in exec.stdout.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("DEAD:")) {
                trimmed.removePrefix("DEAD:").toIntOrNull()?.let { statusByPid[it] = true }
            } else if (trimmed.startsWith("ALIVE:")) {
                trimmed.removePrefix("ALIVE:").toIntOrNull()?.let { statusByPid[it] = false }
            }
        }
        for (pid in safePids) {
            if (statusByPid[pid] == true) killed.add(pid) else failed.add(pid)
        }
        return KillResult(killed, failed)
    }

    internal data class CommandOutput(
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
        val rootUnavailable: Boolean,
    )

    private fun runRootCommand(command: String): CommandOutput =
        runProcess(listOf("su", "-c", command))

    internal fun runProcess(
        command: List<String>,
        timeoutMillis: Long = COMMAND_TIMEOUT_SECONDS * 1_000L,
    ): CommandOutput {
        // 画面破棄で中断された操作に続く再スキャンでは、子プロセスを起動しない。
        if (Thread.currentThread().isInterrupted) {
            return CommandOutput(-1, "", "interrupted", rootUnavailable = false)
        }
        val process =
            try {
                ProcessBuilder(command).start()
            } catch (error: Exception) {
                return CommandOutput(-1, "", error.message.orEmpty(), rootUnavailable = true)
            }
        runCatching { process.outputStream.close() }

        val stdoutLock = Any()
        val stderrLock = Any()
        val stdoutBuilder = StringBuilder()
        val stderrBuilder = StringBuilder()
        val stdoutThread =
            readStream("RootCmd-stdout", process.inputStream, stdoutLock, stdoutBuilder)
        val stderrThread =
            readStream("RootCmd-stderr", process.errorStream, stderrLock, stderrBuilder)

        try {
            if (!process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)) {
                terminateProcess(process, stdoutThread, stderrThread)
                return CommandOutput(
                    -1,
                    readBuffer(stdoutLock, stdoutBuilder),
                    "timeout",
                    rootUnavailable = false,
                )
            }
            // 子孫プロセスがパイプを保持していても、出力の回収を無期限に待たない。
            stdoutThread.join(NORMAL_STREAM_JOIN_MS)
            stderrThread.join(NORMAL_STREAM_JOIN_MS)
            closeStreams(process)
        } catch (_: InterruptedException) {
            terminateProcess(process, stdoutThread, stderrThread)
            Thread.currentThread().interrupt()
            return CommandOutput(-1, "", "interrupted", rootUnavailable = false)
        }

        val exitCode = process.exitValue()
        val stdout = readBuffer(stdoutLock, stdoutBuilder)
        val stderr = readBuffer(stderrLock, stderrBuilder).trim()
        val denied =
            exitCode == 126 ||
                exitCode == 127 ||
                (exitCode != 0 &&
                    (stderr.contains("permission denied", ignoreCase = true) ||
                        stderr.contains("not allowed", ignoreCase = true) ||
                        stderr.contains("not found", ignoreCase = true) ||
                        stdout.isEmpty()))
        return CommandOutput(exitCode, stdout, stderr, rootUnavailable = denied)
    }

    private fun readStream(
        name: String,
        stream: InputStream,
        lock: Any,
        output: StringBuilder,
    ): Thread =
        thread(isDaemon = true, name = name) {
            runCatching {
                stream.bufferedReader().use { reader ->
                    val buffer = CharArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = reader.read(buffer)
                        if (count < 0) break
                        synchronized(lock) { output.appendRange(buffer, 0, count) }
                    }
                }
            }
        }

    private fun readBuffer(lock: Any, output: StringBuilder): String =
        synchronized(lock) { output.toString() }

    private fun terminateProcess(process: Process, stdoutThread: Thread, stderrThread: Thread) {
        runCatching { process.destroyForcibly() }
        closeStreams(process)
        runCatching { process.waitFor(200, TimeUnit.MILLISECONDS) }
        stdoutThread.interrupt()
        stderrThread.interrupt()
        runCatching { stdoutThread.join(ABORT_STREAM_JOIN_MS) }
        runCatching { stderrThread.join(ABORT_STREAM_JOIN_MS) }
    }

    private fun closeStreams(process: Process) {
        runCatching { process.inputStream.close() }
        runCatching { process.errorStream.close() }
        runCatching { process.outputStream.close() }
    }
}
