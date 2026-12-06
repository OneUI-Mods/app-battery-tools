package net.ryuya_dev.appbatterytools

import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/** root（su）経由でオンデマンドにプロセス一覧を取得し、安全確認済みのゾンビ・残留プロセスのみを タスクキルするユーティリティ。常駐スレッドや定期ポーリングは一切持たない。 */
internal object RootProcessManager {
    private const val COMMAND_TIMEOUT_SECONDS = 5L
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

    private data class CommandOutput(
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
        val rootUnavailable: Boolean,
    )

    private fun runRootCommand(command: String): CommandOutput {
        val process =
            try {
                ProcessBuilder("su", "-c", command).start()
            } catch (error: Exception) {
                return CommandOutput(-1, "", error.message.orEmpty(), rootUnavailable = true)
            }

        val stdoutBuilder = StringBuilder()
        val stderrBuilder = StringBuilder()
        val stderrThread = Thread {
            runCatching {
                BufferedReader(InputStreamReader(process.errorStream)).use { reader ->
                    var line = reader.readLine()
                    while (line != null) {
                        stderrBuilder.append(line).append('\n')
                        line = reader.readLine()
                    }
                }
            }
        }
            .apply { start() }

        runCatching {
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    stdoutBuilder.append(line).append('\n')
                    line = reader.readLine()
                }
            }
        }

        val finished = process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            stderrThread.join(500)
            return CommandOutput(-1, stdoutBuilder.toString(), "timeout", rootUnavailable = false)
        }
        stderrThread.join(500)

        val exitCode = process.exitValue()
        val stderr = stderrBuilder.toString().trim()
        val denied =
            exitCode == 126 ||
                exitCode == 127 ||
                (exitCode != 0 &&
                    (stderr.contains("permission denied", ignoreCase = true) ||
                        stderr.contains("not allowed", ignoreCase = true) ||
                        stderr.contains("not found", ignoreCase = true) ||
                        stdoutBuilder.isEmpty()))
        return CommandOutput(exitCode, stdoutBuilder.toString(), stderr, rootUnavailable = denied)
    }
}
