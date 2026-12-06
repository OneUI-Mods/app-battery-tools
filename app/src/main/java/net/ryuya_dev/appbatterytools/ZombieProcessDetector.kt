package net.ryuya_dev.appbatterytools

import java.util.Locale

/** ps出力から抽出した1プロセス分のスナップショット。 */
internal data class ProcessEntry(
    val pid: Int,
    val ppid: Int,
    val uid: Int,
    val state: String,
    val rssKb: Long,
    val elapsedSeconds: Long,
    val elapsedText: String,
    val name: String,
    val cmdline: String,
)

/** ゾンビ・残留プロセスとして検知された理由。 */
internal enum class ZombieReason {
    /** 同一のroot/shell補助サービスが複数重複して残っている古いプロセス。 */
    DUPLICATE_ROOT_SERVICE,
    /** 親となる本体アプリが終了しているのに残留しているroot/shell補助サービス。 */
    ORPHAN_USER_SERVICE,
    /** OSレベルで終了済みだが親に回収されていないDefunct (Z) プロセス。 */
    DEFUNCT,
}

/** ゾンビ・残留プロセス候補。 */
internal data class ZombieCandidate(
    val process: ProcessEntry,
    val reason: ZombieReason,
    val ownerPackage: String?,
    val killable: Boolean,
)

/** 正常に稼働中のroot/shell補助プロセス情報（手動タスクキル一覧用）。 */
internal data class HelperProcessInfo(
    val process: ProcessEntry,
    val ownerPackage: String,
    val ownerRunning: Boolean,
    val duplicateCount: Int,
    val killable: Boolean,
)

/** プロセススキャン解析結果。 */
internal data class ZombieScanReport(
    val zombies: List<ZombieCandidate>,
    val activeHelpers: List<HelperProcessInfo>,
    val totalProcesses: Int,
) {
    val totalZombieRssKb: Long
        get() = zombies.sumOf { it.process.rssKb }

    val killableZombies: List<ZombieCandidate>
        get() = zombies.filter { it.killable }
}

/** ps出力の解析と、重複残留したShizuku/root UserService・親アプリ不在の残留サービス・ Defunct (Z) プロセスの検知を行う純粋ロジック。 */
internal object ZombieProcessDetector {
    private val packagePrefixRegex = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")
    private val whitespaceRegex = Regex("\\s+")

    /** タスクキル対象から絶対に除外するシステム・基盤プロセス名。 */
    private val protectedExactNames =
        setOf(
            "init",
            "system_server",
            "surfaceflinger",
            "zygote",
            "zygote64",
            "webview_zygote",
            "usap64",
            "servicemanager",
            "hwservicemanager",
            "vndservicemanager",
            "shizuku_server",
            "sui",
            "vectord",
            "adbd",
            "tailadb-adbd",
            "lmkd",
            "vold",
            "netd",
            "logd",
            "installd",
            "storaged",
            "keystore2",
            "com.android.systemui",
            "com.sec.android.app.launcher",
            "net.ryuya_dev.appbatterytools",
        )

    private val protectedPrefixes =
        listOf(
            "android.",
            "vendor.",
            "zn-",
            "com.android.systemui:",
            "com.sec.android.app.launcher:",
            "net.ryuya_dev.appbatterytools:",
        )

    /** `ps -A -o PID,PPID,UID,STAT,RSS,ETIME,ARGS` の標準出力を解析する。 */
    fun parsePsOutput(output: String): List<ProcessEntry> {
        val result = ArrayList<ProcessEntry>()
        for (rawLine in output.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val tokens = line.split(whitespaceRegex, limit = 7)
            if (tokens.size < 7) continue
            val pid = tokens[0].toIntOrNull() ?: continue
            val ppid = tokens[1].toIntOrNull() ?: continue
            val uid = tokens[2].toIntOrNull() ?: continue
            val state = tokens[3]
            val rssKb = tokens[4].toLongOrNull() ?: continue
            val elapsedText = tokens[5]
            val cmdline = tokens[6].trim()
            if (cmdline.isEmpty()) continue
            val name = cmdline.substringBefore(' ')
            result.add(
                ProcessEntry(
                    pid = pid,
                    ppid = ppid,
                    uid = uid,
                    state = state,
                    rssKb = rssKb,
                    elapsedSeconds = parseElapsedSeconds(elapsedText),
                    elapsedText = elapsedText,
                    name = name,
                    cmdline = cmdline,
                ),
            )
        }
        return result
    }

    /** `MM:SS` / `HH:MM:SS` / `D-HH:MM:SS` 形式の経過時間を秒へ変換する。 */
    fun parseElapsedSeconds(text: String): Long {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return 0L
        var days = 0L
        var clockPart = trimmed
        val dashIndex = trimmed.indexOf('-')
        if (dashIndex >= 0) {
            days = trimmed.substring(0, dashIndex).toLongOrNull() ?: return 0L
            clockPart = trimmed.substring(dashIndex + 1)
        }
        val parts = clockPart.split(':')
        val clockSeconds =
            when (parts.size) {
                2 -> {
                    val minutes = parts[0].toLongOrNull() ?: return 0L
                    val seconds = parts[1].toLongOrNull() ?: return 0L
                    minutes * 60L + seconds
                }
                3 -> {
                    val hours = parts[0].toLongOrNull() ?: return 0L
                    val minutes = parts[1].toLongOrNull() ?: return 0L
                    val seconds = parts[2].toLongOrNull() ?: return 0L
                    hours * 3600L + minutes * 60L + seconds
                }
                else -> return 0L
            }
        return days * 86_400L + clockSeconds
    }

    /** プロセス一覧からゾンビ候補と稼働中のroot/shell補助プロセスを抽出する。 */
    fun analyze(processes: List<ProcessEntry>): ZombieScanReport {
        val runningAppPackages = HashSet<String>()
        for (entry in processes) {
            // アプリUID（10000以上、マルチユーザー含む）の稼働中パッケージを収集する。
            if (entry.uid % 100_000 >= 10_000 && !isDefunct(entry)) {
                val base = entry.name.substringBefore(':')
                if (packagePrefixRegex.matches(base)) {
                    runningAppPackages.add(base)
                }
            }
        }

        val zombies = ArrayList<ZombieCandidate>()
        val flaggedPids = HashSet<Int>()

        // 1. OSレベルのDefunct (Z) プロセスを検知する（直接killは不可のため情報表示のみ）。
        for (entry in processes) {
            if (isDefunct(entry)) {
                val owner = extractOwnerPackage(entry.name)
                zombies.add(
                    ZombieCandidate(
                        process = entry,
                        reason = ZombieReason.DEFUNCT,
                        ownerPackage = owner,
                        killable = false,
                    ),
                )
                flaggedPids.add(entry.pid)
            }
        }

        // 2. root / shell (uid 0 / 2000) のアプリ補助プロセス（pkg:suffix, ppid=1）をグループ化する。
        val rootHelpers = processes.filter { entry ->
            entry.pid !in flaggedPids && isAppHelperProcess(entry)
        }
        val groupedByName = rootHelpers.groupBy { it.name }
        val activeHelpers = ArrayList<HelperProcessInfo>()

        for ((_, group) in groupedByName) {
            val ownerPackage = extractOwnerPackage(group.first().name) ?: continue
            val ownerRunning = ownerPackage in runningAppPackages
            // 最も新しいプロセス（経過時間が短い順、同値ならPIDが大きい順）を先頭にする。
            val sorted =
                group.sortedWith(
                    compareBy<ProcessEntry> { it.elapsedSeconds }.thenByDescending { it.pid },
                )

            if (sorted.size >= 2) {
                // 2個目以降の古い重複プロセスはすべて重複残留ゾンビとして検知する。
                for (index in 1 until sorted.size) {
                    val stale = sorted[index]
                    zombies.add(
                        ZombieCandidate(
                            process = stale,
                            reason = ZombieReason.DUPLICATE_ROOT_SERVICE,
                            ownerPackage = ownerPackage,
                            killable = isSafeToKill(stale),
                        ),
                    )
                    flaggedPids.add(stale.pid)
                }
            }

            val newest = sorted.first()
            if (!ownerRunning) {
                // 親アプリが既に終了しているなら、最新プロセスも残留サービスとして検知する。
                zombies.add(
                    ZombieCandidate(
                        process = newest,
                        reason = ZombieReason.ORPHAN_USER_SERVICE,
                        ownerPackage = ownerPackage,
                        killable = isSafeToKill(newest),
                    ),
                )
                flaggedPids.add(newest.pid)
            } else {
                activeHelpers.add(
                    HelperProcessInfo(
                        process = newest,
                        ownerPackage = ownerPackage,
                        ownerRunning = true,
                        duplicateCount = sorted.size,
                        killable = isSafeToKill(newest),
                    ),
                )
            }
        }

        // メモリ消費が大きい順・PID順で見やすく整列する。
        val sortedZombies =
            zombies.sortedWith(
                compareBy<ZombieCandidate> {
                        when (it.reason) {
                            ZombieReason.DUPLICATE_ROOT_SERVICE -> 0
                            ZombieReason.ORPHAN_USER_SERVICE -> 1
                            ZombieReason.DEFUNCT -> 2
                        }
                    }
                    .thenByDescending { it.process.rssKb }
                    .thenBy { it.process.pid },
            )
        val sortedHelpers =
            activeHelpers.sortedWith(
                compareByDescending<HelperProcessInfo> { it.process.rssKb }
                    .thenBy { it.process.name },
            )

        return ZombieScanReport(
            zombies = sortedZombies,
            activeHelpers = sortedHelpers,
            totalProcesses = processes.size,
        )
    }

    /** アプリ由来のroot/shell補助プロセス（例: flar2.devcheck:shzk）かを判定する。 */
    fun isAppHelperProcess(entry: ProcessEntry): Boolean {
        if (entry.pid <= 1 || entry.ppid != 1) return false
        if (entry.uid != 0 && entry.uid != 2000) return false
        if (isDefunct(entry)) return false
        if (isProtectedName(entry.name)) return false
        val colonIndex = entry.name.indexOf(':')
        if (colonIndex <= 0 || colonIndex == entry.name.lastIndex) return false
        val owner = entry.name.substring(0, colonIndex)
        return packagePrefixRegex.matches(owner)
    }

    /** タスクキルを実行してよい安全な対象かを厳格に検証する。 */
    fun isSafeToKill(entry: ProcessEntry): Boolean {
        if (entry.pid <= 1) return false
        if (entry.name.startsWith("[")) return false
        if (isDefunct(entry)) return false
        if (isProtectedName(entry.name)) return false
        return isAppHelperProcess(entry)
    }

    /** KB単位のメモリ量を人間が読みやすい表記（MB / KB）へ整形する。 */
    fun formatMemoryKb(rssKb: Long): String {
        if (rssKb <= 0L) return "0 KB"
        return if (rssKb >= 1024L) {
            String.format(Locale.US, "%.1f MB", rssKb / 1024.0)
        } else {
            "$rssKb KB"
        }
    }

    private fun isDefunct(entry: ProcessEntry): Boolean = entry.state.startsWith("Z")

    private fun isProtectedName(name: String): Boolean {
        if (name in protectedExactNames) return true
        return protectedPrefixes.any { name.startsWith(it) }
    }

    private fun extractOwnerPackage(name: String): String? {
        val base = name.substringBefore(':')
        return if (packagePrefixRegex.matches(base)) base else null
    }
}
