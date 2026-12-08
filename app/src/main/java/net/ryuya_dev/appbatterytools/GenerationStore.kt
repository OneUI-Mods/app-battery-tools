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
 * 中断 (`interrupted`) は上限回数（最大 3 回）まで再探索を許可し、手動リセット時の `clear()` や 保存時の旧世代ファイル掃除 (`pruneExcept`)
 * に対応する。
 */
class GenerationStore(private val directory: File) {
    data class Result(val state: String, val bindings: Map<String, String?> = emptyMap())

    fun readExisting(generation: String): Result? {
        val file = File(directory, digest(generation) + ".bin")
        return if (file.exists()) read(file) else null
    }

    private fun <T> locked(generation: String, block: (File) -> T): T {
        // 別プロセスが同時にディレクトリを作成した場合は mkdirs が false を返すことがある。
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory) {
            "Cache directory unavailable"
        }
        val key = digest(generation)
        return synchronized(
            locks.computeIfAbsent(File(directory, "$key.bin").absolutePath) { Any() },
        ) {
            FileChannel.open(
                    File(directory, "$key.lock").toPath(),
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE,
                )
                .use { channel ->
                    channel.lock().use { block(File(directory, "$key.bin")) }
                }
        }
    }

    fun readOrExplore(generation: String, explore: () -> Map<String, String?>): Result =
        locked(generation) { file ->
            var nextAttempt = 1
            if (file.exists()) {
                val existing = read(file)
                if (!isRetryable(existing)) return@locked existing
                nextAttempt = interruptedAttempts(existing) + 1
            }
            // ネイティブ探索の直前に試行回数を記録し、強制終了時の無限リトライを防ぐ。
            write(file, Result("interrupted", mapOf(ATTEMPTS_KEY to nextAttempt.toString())))
            val result =
                try {
                    Result("ready", explore())
                } catch (_: Exception) {
                    Result("failed")
                } catch (_: LinkageError) {
                    Result("native-unavailable")
                }
            write(file, result)
            pruneExcept(generation)
            result
        }

    /** 同一ターゲットディレクトリ内の別世代キャッシュ（.bin / .lock / .tmp）を掃除する。 */
    fun pruneExcept(generation: String) {
        if (!directory.isDirectory) return
        val keepKey = digest(generation)
        val keepNames = setOf("$keepKey.bin", "$keepKey.lock", "$keepKey.bin.tmp")
        val entries = directory.listFiles() ?: return
        for (entry in entries) {
            val name = entry.name
            if (name in keepNames) continue
            if (name.endsWith(".bin") || name.endsWith(".lock") || name.endsWith(".tmp")) {
                runCatching { entry.delete() }
            }
        }
    }

    /** このターゲットに保存された全世代キャッシュ（failed / interrupted を含む）を削除する。 */
    fun clear() {
        if (!directory.isDirectory) return
        val entries = directory.listFiles() ?: return
        for (entry in entries) {
            val name = entry.name
            if (name.endsWith(".bin") || name.endsWith(".lock") || name.endsWith(".tmp")) {
                runCatching { entry.delete() }
            }
        }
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
            // Bound decompression before parsing; no Java object deserialization is used.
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
