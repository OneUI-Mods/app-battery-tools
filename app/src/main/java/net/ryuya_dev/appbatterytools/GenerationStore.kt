package net.ryuya_dev.appbatterytools

import java.io.*
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * 世代ごとの探索結果を永続化するストア。
 *
 * 中断回数が 3 回に達した場合は手動のリセットか世代の変更まで再探索を停止する。
 */
class GenerationStore(private val directory: File) {
    data class Result(val state: String, val bindings: Map<String, String?> = emptyMap()) {
        val discoveryState: String
            get() =
                if (interruptedAttempts(this) >= MAX_INTERRUPTED_ATTEMPTS) "interrupted_limit"
                else state
    }

    fun readExisting(generation: String): Result? {
        val file = File(directory, digest(generation) + ".bin")
        return if (file.exists()) read(file) else null
    }

    // 世代の切り替えや削除中も同一のロックファイルを維持する。
    private fun <T> locked(block: () -> T): T =
        synchronized(locks.computeIfAbsent(directory.absolutePath) { Any() }) {
            check(directory.isDirectory || directory.mkdirs() || directory.isDirectory)
            FileChannel.open(
                    File(directory, ".guard").toPath(),
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE,
                )
                .use { channel -> channel.lock().use { block() } }
        }

    fun readOrExplore(generation: String, explore: () -> Map<String, String?>): Result =
        checkNotNull(
            readOrExploreIfCurrent(
                generation,
                { save ->
                    save()
                    true
                },
                explore,
            ),
        )

    /** 中断記録と最終結果の確定をリセット世代の照合と不可分にする。探索中は照合用のロックを持たない。 */
    internal fun readOrExploreIfCurrent(
        generation: String,
        commit: (() -> Unit) -> Boolean,
        explore: () -> Map<String, String?>,
    ): Result? = locked {
        val key = digest(generation)
        val file = File(directory, "$key.bin")
        val existing = if (file.exists()) read(file) else null
        if (existing != null && !isRetryable(existing)) return@locked existing
        val attempt = (existing?.let(::interruptedAttempts) ?: 0) + 1
        val marker = Result("interrupted", mapOf(ATTEMPTS_KEY to attempt.toString()))
        if (!commit { write(file, marker) }) return@locked null
        val result =
            try {
                Result("ready", explore())
            } catch (_: Exception) {
                Result("failed")
            } catch (_: LinkageError) {
                Result("native-unavailable")
            }
        if (
            !commit {
                write(file, result)
                pruneExcept(file.name)
            }
        )
            return@locked null
        result
    }

    /** 旧形式の世代別ロックも掃除し、現在使用中のディレクトリロックは残す。 */
    private fun pruneExcept(keep: String?) {
        for (entry in checkNotNull(directory.listFiles())) {
            if (entry.name != keep && entry.extension in setOf("bin", "lock", "tmp")) {
                Files.deleteIfExists(entry.toPath())
            }
        }
    }

    fun clear() {
        if (directory.exists()) locked { pruneExcept(null) }
    }

    private fun read(file: File): Result =
        try {
            check(file.length() <= MAX_BYTES)
            decode(file.readBytes())
        } catch (_: Exception) {
            Result("corrupt")
        }

    private fun write(file: File, result: Result) {
        val bytes = encode(result)
        val pending = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(pending).use { out ->
            out.write(bytes)
            out.fd.sync()
        }
        Files.move(
            pending.toPath(),
            file.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
    }

    companion object {
        private val locks = java.util.concurrent.ConcurrentHashMap<String, Any>()
        const val MAX_BYTES = 16 * 1024 * 1024
        const val MAX_INTERRUPTED_ATTEMPTS = 3
        internal const val ATTEMPTS_KEY = "__attempts"
        private const val MAGIC = 0x4f554431

        /** 中断結果に記録された試行回数を返す（旧フォーマットの記録なし中断は 1 回扱い）。 */
        fun interruptedAttempts(result: Result): Int {
            if (result.state != "interrupted") return 0
            return result.bindings[ATTEMPTS_KEY]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        }

        /** 上限回数未満の `interrupted` のみ再探索を許可する。 */
        fun isRetryable(result: Result): Boolean =
            result.state == "interrupted" && interruptedAttempts(result) < MAX_INTERRUPTED_ATTEMPTS

        /**
         * モジュール版・OS フィンガープリント・対象 APK 情報から一意な世代キーを生成する。
         *
         * 解析ルール定数の更新漏れがあってもモジュール更新や OS 更新で確実に再探索される。
         */
        fun buildGenerationKey(
            rule: String,
            moduleVersionCode: Int,
            fingerprint: String,
            hostVersionCode: Long,
            lastUpdateTime: Long,
            certificate: String,
            fileSignatures: List<String>,
        ): String =
            listOf(
                    rule,
                    "mod=$moduleVersionCode",
                    "fp=$fingerprint",
                    hostVersionCode.toString(),
                    lastUpdateTime.toString(),
                    certificate,
                    fileSignatures.joinToString("|"),
                )
                .joinToString("|")

        fun digest(value: String): String {
            return digestBytes(value.toByteArray(Charsets.UTF_8))
        }

        fun digestBytes(value: ByteArray): String {
            val bytes = MessageDigest.getInstance("SHA-256").digest(value)
            val hex = "0123456789abcdef"
            val output = CharArray(bytes.size * 2)
            for (i in bytes.indices) {
                val byte = bytes[i].toInt() and 255
                output[i * 2] = hex[byte ushr 4]
                output[i * 2 + 1] = hex[byte and 15]
            }
            return output.concatToString()
        }

        fun encode(result: Result): ByteArray =
            ByteArrayOutputStream()
                .also { bytes ->
                    GZIPOutputStream(bytes).use { gzip ->
                        DataOutputStream(gzip).use { out ->
                            require(result.bindings.size <= 40_000)
                            out.writeInt(MAGIC)
                            out.writeUTF(result.state)
                            out.writeInt(result.bindings.size)
                            for ((key, value) in result.bindings.toSortedMap()) {
                                require(key.length <= 4096 && (value?.length ?: 0) <= 4096)
                                out.writeUTF(key)
                                out.writeBoolean(value != null)
                                if (value != null) out.writeUTF(value)
                            }
                        }
                    }
                }
                .toByteArray()

        fun decode(bytes: ByteArray): Result {
            require(bytes.size <= MAX_BYTES)
            // 展開サイズに上限を設け、独自形式のデータのみを読み取る。
            val expanded =
                GZIPInputStream(ByteArrayInputStream(bytes)).use { input ->
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        require(out.size() + count <= MAX_BYTES)
                        out.write(buffer, 0, count)
                    }
                    out.toByteArray()
                }
            return DataInputStream(ByteArrayInputStream(expanded)).use { input ->
                require(input.readInt() == MAGIC)
                val state = input.readUTF()
                require(state in setOf("ready", "failed", "interrupted", "native-unavailable"))
                val count = input.readInt()
                require(count in 0..40_000)
                val map = linkedMapOf<String, String?>()
                repeat(count) {
                    val key = input.readUTF()
                    require(key.length <= 4096 && !map.containsKey(key))
                    val value = if (input.readBoolean()) input.readUTF() else null
                    require((value?.length ?: 0) <= 4096)
                    map[key] = value
                }
                require(input.available() == 0)
                Result(state, map)
            }
        }
    }
}
