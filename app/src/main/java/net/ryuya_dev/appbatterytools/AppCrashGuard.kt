package net.ryuya_dev.appbatterytools

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import dev.ryuya.xposedkit.CrashGuardPolicy
import dev.ryuya.xposedkit.CrashGuardState
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap

/**
 * 対象アプリ向けの軽量クラッシュガード。
 *
 * ホスト側の DE ストレージにプロセス単位で状態を保存し、600 秒以内にクラッシュを 3 回検出した場合にフック登録を抑止する。
 * 前回の終了理由が不明な場合は、起動後の安定確認が済んでいるかで判定する。
 */
internal class AppCrashGuard(
    private val directory: File,
    processName: String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** ApplicationExitInfo のテスト可能な軽量表現。 */
    internal data class ExitRecord(
        val pid: Int,
        val reason: Int,
        val importance: Int,
        val timestampMs: Long,
        val status: Int = 0,
    )

    data class Decision(
        val allowed: Boolean,
        val crashes: Int,
        val blocked: Boolean,
        val resetByUpdate: Boolean = false,
    )

    private data class Snapshot(
        val moduleVersion: Int = -1,
        val hostVersion: Long = -1L,
        val fingerprint: String = "",
        val resetEpoch: Long = -1L,
        val attempt: Long = 0L,
        val pending: Boolean = false,
        val pendingSince: Long = 0L,
        val crashes: Int = 0,
        val firstCrashAt: Long = 0L,
        val blocked: Boolean = false,
        val pid: Int = -1,
        val lastExitTimestamp: Long = 0L,
    ) {
        val scopeSignature: String
            get() = "$hostVersion|$fingerprint"

        fun resetCrashes(): Snapshot {
            val state = CrashGuardPolicy.evaluateHealthy(moduleVersion, scopeSignature, resetEpoch)
            return copy(
                crashes = state.strikes,
                firstCrashAt = state.windowStartAtMs,
                blocked = state.disabled,
            )
        }
    }

    @Volatile private var armedAttempt = 0L
    private val sanitizedProcess = sanitizeProcessName(processName)
    private val stateFile = File(directory, "guard_${sanitizedProcess}.properties")
    private val lockFile = File(directory, "guard_${sanitizedProcess}.lock")

    /**
     * 起動時の保護判定を行い、フック登録が許可される場合は `pending=true` を永続化する。
     *
     * モジュール版・ホスト版・OS フィンガープリント・手動リセット世代のいずれかが変化した場合は ブロック状態を自動解除する。
     */
    fun arm(
        moduleVersion: Int,
        hostVersion: Long,
        fingerprint: String,
        resetEpoch: Long,
        pid: Int,
        exits: List<ExitRecord> = emptyList(),
    ): Decision = locked {
        val now = clock()
        val current = readSnapshot()
        // 同じ PID で再登録されても、前の世代の遅延書き込みが新しい保護状態を消さないようにする。
        fun saveAttempt(snapshot: Snapshot) {
            val next = current.attempt + 1
            writeSnapshot(snapshot.copy(attempt = next))
            armedAttempt = next
        }
        val sameGeneration =
            current.moduleVersion == moduleVersion &&
                current.hostVersion == hostVersion &&
                current.fingerprint == fingerprint &&
                current.resetEpoch == resetEpoch

        if (!sameGeneration) {
            val fresh =
                Snapshot(
                        moduleVersion = moduleVersion,
                        hostVersion = hostVersion,
                        fingerprint = fingerprint,
                        resetEpoch = resetEpoch,
                        pending = true,
                        pendingSince = now,
                        pid = pid,
                        lastExitTimestamp = exits.maxOfOrNull { it.timestampMs } ?: 0L,
                    )
                    .resetCrashes()
            saveAttempt(fresh)
            return@locked Decision(
                allowed = !fresh.blocked,
                crashes = fresh.crashes,
                blocked = fresh.blocked,
                resetByUpdate = current.moduleVersion != -1,
            )
        }

        if (current.blocked) {
            return@locked Decision(
                allowed = false,
                crashes = current.crashes.coerceAtLeast(MAX_CRASHES),
                blocked = true,
            )
        }

        // 同一プロセスでのホットリロードや再初期化はクラッシュとして計上しない。
        if (current.pid == pid) {
            val refreshed = current.copy(pending = true, pendingSince = now)
            saveAttempt(refreshed)
            return@locked Decision(
                allowed = true,
                crashes = refreshed.crashes,
                blocked = false,
            )
        }

        // パッケージ全体の履歴から、前回の PID に対応する未処理の最新記録だけを判定する。
        val newerExits = exits.filter { it.timestampMs > current.lastExitTimestamp }
        val updatedExitTimestamp =
            maxOf(current.lastExitTimestamp, newerExits.maxOfOrNull { it.timestampMs } ?: 0L)
        val previousExit =
            if (current.pid > 0) {
                newerExits.filter { it.pid == current.pid }.maxByOrNull { it.timestampMs }
            } else null
        val previousUnfinishedInWindow =
            current.pending &&
                current.pendingSince > 0L &&
                now >= current.pendingSince &&
                (now - current.pendingSince) <= CRASH_WINDOW_MS

        val crashWindowActive =
            current.crashes > 0 &&
                current.firstCrashAt > 0L &&
                now >= current.firstCrashAt &&
                (now - current.firstCrashAt) <= CRASH_WINDOW_MS
        val benignExit = previousExit != null && isBenignExit(previousExit)
        val crashEventTime = previousExit?.timestampMs?.takeIf { it in 1L..now } ?: now
        val countCrash =
            when {
                previousExit != null && isCrashExit(previousExit) ->
                    now - crashEventTime <= CRASH_WINDOW_MS
                benignExit -> false
                else -> previousUnfinishedInWindow
            }

        if (countCrash) {
            val scopeSignature = current.scopeSignature
            val windowStart = if (crashWindowActive) current.firstCrashAt else 0L
            val state =
                CrashGuardState(
                    moduleVersion = moduleVersion,
                    scopeSignature = scopeSignature,
                    strikes = if (crashWindowActive) current.crashes else 0,
                    disabled = current.blocked,
                    resetEpoch = current.resetEpoch,
                    lastAttemptAtMs = windowStart,
                    windowStartAtMs = windowStart,
                )
            // 前回の終了を計上するため、今回の登録可否は加算後の状態で判定する。
            val (_, nextState) =
                CrashGuardPolicy.evaluateBegin(
                    current = state,
                    moduleVersion = moduleVersion,
                    scopeSignature = scopeSignature,
                    resetEpoch = resetEpoch,
                    nowMs =
                        if (crashWindowActive) maxOf(crashEventTime, current.firstCrashAt)
                        else crashEventTime,
                    maxStrikes = MAX_CRASHES,
                    strikeWindowMs = CRASH_WINDOW_MS,
                )
            val nextCrashes = nextState.strikes
            val nextFirstCrashAt = nextState.windowStartAtMs
            val nextBlocked = nextState.disabled
            val updated =
                current.copy(
                    pending = !nextBlocked,
                    pendingSince = if (nextBlocked) 0L else now,
                    crashes = nextCrashes,
                    firstCrashAt = nextFirstCrashAt,
                    blocked = nextBlocked,
                    pid = pid,
                    lastExitTimestamp = updatedExitTimestamp,
                )
            saveAttempt(updated)
            return@locked Decision(
                allowed = !nextBlocked,
                crashes = nextCrashes,
                blocked = nextBlocked,
            )
        }

        // OS による回収などは、時間窓内の実クラッシュの履歴を消さない。
        val base = if (benignExit && crashWindowActive) current else current.resetCrashes()
        val restarted =
            base.copy(
                pending = true,
                pendingSince = now,
                pid = pid,
                lastExitTimestamp = updatedExitTimestamp,
            )
        saveAttempt(restarted)
        Decision(
            allowed = !restarted.blocked,
            crashes = restarted.crashes,
            blocked = restarted.blocked,
        )
    }

    /** 安定確認と登録中止の記録は同じ直列ワーカーに渡す。 */
    fun healthyAsync(pid: Int) = finishAsync(pid, healthy = true)

    fun disarmAsync(pid: Int) = finishAsync(pid, healthy = false)

    private fun finishAsync(pid: Int, healthy: Boolean) {
        val expected = armedAttempt
        worker.execute {
            runCatching { finish(pid, expected, healthy) }
                .onFailure { Log.w("AppBatteryTools", "クラッシュ保護状態の更新に失敗しました", it) }
        }
    }

    fun healthy(pid: Int): Boolean = finish(pid, armedAttempt, healthy = true)

    fun disarm(pid: Int): Boolean = finish(pid, armedAttempt, healthy = false)

    private fun finish(pid: Int, expected: Long, healthy: Boolean): Boolean = locked {
        val current = readSnapshot()
        if (
            current.pid != pid || current.blocked || !current.pending || current.attempt != expected
        )
            return@locked false
        val next = if (healthy) current.resetCrashes() else current
        writeSnapshot(next.copy(pending = false, pendingSince = 0L))
        true
    }

    private fun <T> locked(block: () -> T): T {
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory) {
            "Guard directory unavailable"
        }
        val jvmLock = processLocks.computeIfAbsent(stateFile.absolutePath) { Any() }
        return synchronized(jvmLock) {
            FileChannel.open(
                    lockFile.toPath(),
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE,
                )
                .use { channel -> channel.lock().use { block() } }
        }
    }

    private fun readSnapshot(): Snapshot {
        if (!stateFile.isFile) return Snapshot()
        return try {
            val props = Properties()
            FileInputStream(stateFile).use { props.load(it) }
            Snapshot(
                moduleVersion = props.getProperty(KEY_MODULE_VERSION)?.toIntOrNull() ?: -1,
                hostVersion = props.getProperty(KEY_HOST_VERSION)?.toLongOrNull() ?: -1L,
                fingerprint = props.getProperty(KEY_FINGERPRINT).orEmpty(),
                resetEpoch = props.getProperty(KEY_RESET_EPOCH)?.toLongOrNull() ?: -1L,
                attempt = props.getProperty(KEY_ATTEMPT)?.toLongOrNull() ?: 0L,
                pending = props.getProperty(KEY_PENDING)?.toBooleanStrictOrNull() ?: false,
                pendingSince = props.getProperty(KEY_PENDING_SINCE)?.toLongOrNull() ?: 0L,
                crashes =
                    (props.getProperty(KEY_CRASHES)?.toIntOrNull() ?: 0).coerceIn(0, MAX_CRASHES),
                firstCrashAt = props.getProperty(KEY_FIRST_CRASH_AT)?.toLongOrNull() ?: 0L,
                blocked = props.getProperty(KEY_BLOCKED)?.toBooleanStrictOrNull() ?: false,
                pid = props.getProperty(KEY_PID)?.toIntOrNull() ?: -1,
                lastExitTimestamp =
                    props.getProperty(KEY_LAST_EXIT_TIMESTAMP)?.toLongOrNull() ?: 0L,
            )
        } catch (_: Exception) {
            // 破損ファイルは安全に初期状態へフォールバックする。
            Snapshot()
        }
    }

    private fun writeSnapshot(snapshot: Snapshot) {
        val props =
            Properties().apply {
                setProperty(KEY_MODULE_VERSION, snapshot.moduleVersion.toString())
                setProperty(KEY_HOST_VERSION, snapshot.hostVersion.toString())
                setProperty(KEY_FINGERPRINT, snapshot.fingerprint)
                setProperty(KEY_RESET_EPOCH, snapshot.resetEpoch.toString())
                setProperty(KEY_ATTEMPT, snapshot.attempt.toString())
                setProperty(KEY_PENDING, snapshot.pending.toString())
                setProperty(KEY_PENDING_SINCE, snapshot.pendingSince.toString())
                setProperty(KEY_CRASHES, snapshot.crashes.toString())
                setProperty(KEY_FIRST_CRASH_AT, snapshot.firstCrashAt.toString())
                setProperty(KEY_BLOCKED, snapshot.blocked.toString())
                setProperty(KEY_PID, snapshot.pid.toString())
                setProperty(KEY_LAST_EXIT_TIMESTAMP, snapshot.lastExitTimestamp.toString())
            }
        val pendingFile = File(directory, stateFile.name + ".tmp")
        FileOutputStream(pendingFile).use { out ->
            props.store(out, null)
            out.flush()
            out.fd.sync()
        }
        try {
            Files.move(
                pendingFile.toPath(),
                stateFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                pendingFile.toPath(),
                stateFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }

    companion object {
        const val GUARD_DIR_NAME = "appbatterytools_guard"
        const val HEALTHY_DELAY_MS = 15_000L
        const val CRASH_WINDOW_MS = CrashGuardPolicy.DEFAULT_STRIKE_WINDOW_MS
        const val MAX_CRASHES = CrashGuardPolicy.DEFAULT_MAX_STRIKES

        // JVM 単体テストでも Android の OsConstants に依存せずシグナル番号を判定する。
        private const val SIGNAL_KILL = 9
        private const val SIGNAL_TERM = 15

        private const val KEY_MODULE_VERSION = "moduleVersion"
        private const val KEY_HOST_VERSION = "hostVersion"
        private const val KEY_FINGERPRINT = "fingerprint"
        private const val KEY_RESET_EPOCH = "resetEpoch"
        private const val KEY_ATTEMPT = "attempt"
        private const val KEY_PENDING = "pending"
        private const val KEY_PENDING_SINCE = "pendingSince"
        private const val KEY_CRASHES = "crashes"
        private const val KEY_FIRST_CRASH_AT = "firstCrashAt"
        private const val KEY_BLOCKED = "blocked"
        private const val KEY_PID = "pid"
        private const val KEY_LAST_EXIT_TIMESTAMP = "lastExitTimestamp"

        private val worker = BackgroundExecutors.serial("BatteryCrashGuard", idleMillis = 1_000)
        private val processLocks = ConcurrentHashMap<String, Any>()

        /** ホストの終了履歴を取得する。取得できない場合は従来の未完了判定を使う。 */
        fun collectExitRecords(context: Context): List<ExitRecord> = runCatching {
            val manager =
                context.getSystemService(ActivityManager::class.java) ?: return emptyList()
            manager.getHistoricalProcessExitReasons(context.packageName, 0, 16).map { info ->
                ExitRecord(
                    pid = info.pid,
                    reason = info.reason,
                    importance = info.importance,
                    timestampMs = info.timestamp,
                    status = info.status,
                )
            }
        }
            .getOrDefault(emptyList())

        internal fun isCrashExit(record: ExitRecord): Boolean =
            when (record.reason) {
                ApplicationExitInfo.REASON_CRASH,
                ApplicationExitInfo.REASON_CRASH_NATIVE -> true
                ApplicationExitInfo.REASON_ANR ->
                    record.importance <=
                        ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE
                else -> false
            }

        internal fun isBenignExit(record: ExitRecord): Boolean =
            when (record.reason) {
                // 短命ワーカーの正常終了を除外し、異常シグナルや番号不明の場合は未完了判定に委ねる。
                ApplicationExitInfo.REASON_SIGNALED ->
                    record.status == SIGNAL_KILL || record.status == SIGNAL_TERM
                ApplicationExitInfo.REASON_EXIT_SELF,
                ApplicationExitInfo.REASON_LOW_MEMORY,
                ApplicationExitInfo.REASON_USER_REQUESTED,
                ApplicationExitInfo.REASON_USER_STOPPED,
                ApplicationExitInfo.REASON_DEPENDENCY_DIED,
                ApplicationExitInfo.REASON_PERMISSION_CHANGE,
                ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE,
                ApplicationExitInfo.REASON_PACKAGE_UPDATED,
                ApplicationExitInfo.REASON_OTHER,
                ApplicationExitInfo.REASON_FREEZER,
                ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> true
                ApplicationExitInfo.REASON_ANR ->
                    record.importance >
                        ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE
                else -> false
            }

        /** ホストの DE ストレージ専用サブディレクトリ上にプロセス単位のガードを生成する。 */
        fun forHost(context: Context): AppCrashGuard {
            val deContext = context.createDeviceProtectedStorageContext()
            val dir = File(deContext.filesDir, GUARD_DIR_NAME)
            val process = runCatching {
                Application.getProcessName()
            }
                .getOrNull()
                .orEmpty()
                .ifBlank {
                    context.packageName
                }
            return AppCrashGuard(dir, process)
        }

        /** ホストアプリのバージョンコードを取得する（取得失敗時は -1L）。 */
        fun hostVersionCode(context: Context): Long =
            try {
                context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
            } catch (_: Exception) {
                -1L
            }

        /** 現在の OS フィンガープリントを返す。 */
        fun currentFingerprint(): String = Build.FINGERPRINT.orEmpty()

        /** ファイル名に安全なプロセス識別子へ正規化する。 */
        internal fun sanitizeProcessName(processName: String): String {
            val cleaned =
                buildString(processName.length) {
                    for (ch in processName) {
                        if (ch.isLetterOrDigit() || ch == '.' || ch == '_' || ch == '-') {
                            append(ch)
                        } else {
                            append('_')
                        }
                    }
                }
            return cleaned.ifBlank { "default" }.take(120)
        }
    }
}
