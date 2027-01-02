package net.ryuya_dev.appbatterytools

import android.content.pm.ApplicationInfo
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import java.io.File
import java.util.zip.ZipFile

internal enum class Protection(val state: String) {
    PAIRIP("protected_pairip"),
    LSPATCH("protected_lspatch");

    companion object {
        fun fromState(state: String?): Protection? = entries.firstOrNull { it.state == state }
    }
}

/** 高速検査と確認済み世代の照合で、同じファイル情報を使い回す。 */
internal class InstalledApks(
    val sourceDir: String?,
    splitSourceDirs: Array<out String>?,
    val nativeLibraryDir: String?,
    private val packageName: String? = null,
    private val signatureOf: (String) -> String = ProtectedAppDetector::fileSignature,
) {
    constructor(
        app: ApplicationInfo,
    ) : this(
        app.sourceDir,
        app.splitSourceDirs,
        app.nativeLibraryDir,
        app.packageName,
        ::installedSignature,
    )

    val splitSourceDirs = splitSourceDirs.orEmpty().copyOf()
    val signatures by lazy { readSignatures() }

    private fun readSignatures(): List<String> = buildList {
        add(sourceDir?.let(signatureOf).orEmpty())
        for (path in splitSourceDirs) add(signatureOf(path))
    }

    fun unchanged() = signatures == readSignatures()

    // ホストと共有するのは世代のハッシュだけで、他アプリのパスは公開しない。
    val token by lazy { approvalToken(BuildConfig.VERSION_CODE, Build.FINGERPRINT) }

    internal fun approvalToken(moduleVersion: Int, fingerprint: String): String =
        GenerationStore.digest(
            buildString {
                append(moduleVersion).append('\u0000')
                append(fingerprint).append('\u0000')
                append(packageName).append('\u0000')
                append(nativeLibraryDir)
                for (signature in signatures) append('\u0000').append(signature)
            },
        )
}

/** 一回の stat でサイズと更新時刻を取得し、同名・同サイズの置換も識別する。 */
private fun installedSignature(path: String): String =
    try {
        val stat = Os.stat(path)
        "$path:${stat.st_size}:${stat.st_mtim.tv_sec}:${stat.st_mtim.tv_nsec}:" +
            "${stat.st_ino}:${stat.st_ctim.tv_sec}:${stat.st_ctim.tv_nsec}"
    } catch (_: ErrnoException) {
        // 更新中に消えたパスを、確認済みのファイルと同じ世代にしない。
        "$path:unavailable"
    }

/** フック登録前に展開済みライブラリと APK の目録だけを確認する。 */
internal object ProtectedAppDetector {
    const val CHECKED_APKS = "checked_apks"
    private const val LIBRARY = "libpairipcore.so"
    private const val ASSETS = "assets/lspatch/"
    private const val CONFIG_PREFIX = "split_config."
    private val libraryEntries =
        arrayOf(
            "lib/arm64-v8a/$LIBRARY",
            "lib/armeabi-v7a/$LIBRARY",
            "lib/x86_64/$LIBRARY",
            "lib/x86/$LIBRARY",
            LIBRARY,
        )
    private val patchEntries =
        arrayOf(
            "${ASSETS}config.json",
            "${ASSETS}metaloader.dex",
            "${ASSETS}loader.dex",
            "${ASSETS}origin.apk",
            ASSETS,
        )
    private val abiNames = arrayOf("arm64_v8a", "armeabi_v7a", "armeabi", "x86_64", "x86", "mips")
    private val locale by lazy { Regex("[a-z]{2,3}([_-][a-zA-Z0-9]+)?") }

    /** ファイル名は高速検査の対象を絞るためだけに使う。 */
    fun isResourceOnlySplit(path: String): Boolean {
        val name = path.substringAfterLast('/')
        if (
            name.length <= CONFIG_PREFIX.length + 4 ||
                !name.startsWith(CONFIG_PREFIX) ||
                !name.endsWith(".apk")
        )
            return false
        val qualifier = name.substring(CONFIG_PREFIX.length, name.length - 4)
        if (abiNames.any { qualifier.contains(it, ignoreCase = true) }) return false
        return when (qualifier) {
            "ldpi",
            "mdpi",
            "hdpi",
            "xhdpi",
            "xxhdpi",
            "xxxhdpi",
            "tvdpi",
            "nodpi",
            "anydpi" -> true
            else -> locale.matches(qualifier)
        }
    }

    fun isUnmodifiedSystemApp(appInfo: ApplicationInfo): Boolean =
        isUnmodifiedSystemApp(appInfo.flags, appInfo.sourceDir)

    internal fun isUnmodifiedSystemApp(flags: Int, sourceDir: String?): Boolean =
        flags and ApplicationInfo.FLAG_SYSTEM != 0 &&
            flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0 &&
            sourceDir != null &&
            (sourceDir.startsWith("/system/") ||
                sourceDir.startsWith("/system_ext/") ||
                sourceDir.startsWith("/product/") ||
                sourceDir.startsWith("/vendor/") ||
                sourceDir.startsWith("/apex/"))

    private fun hasExtractedLibrary(directory: String?) =
        directory != null && runCatching { File(directory, LIBRARY).exists() }.getOrDefault(false)

    private data class FastInspection(
        val signatures: List<String>,
        val nativeLibraryDir: String?,
        val protection: Protection?,
    )

    @Volatile private var lastInspection: FastInspection? = null

    internal fun fileSignature(path: String): String {
        val file = File(path)
        return "$path:${file.length()}:${file.lastModified()}"
    }

    fun detect(appInfo: ApplicationInfo?): Protection? = appInfo?.let {
        detect(it, InstalledApks(it))
    }

    fun detect(appInfo: ApplicationInfo, apks: InstalledApks): Protection? =
        detectFast(apks, isUnmodifiedSystemApp(appInfo), ::ZipFile)

    /** ホスト起動時には既知の名前だけを検索し、目録の列挙を行わない。 */
    fun detectFast(
        sourceDir: String?,
        splitSourceDirs: Array<out String>? = null,
        nativeLibraryDir: String? = null,
        unmodifiedSystemApp: Boolean = false,
        openArchive: (String) -> ZipFile = ::ZipFile,
    ): Protection? =
        detectFast(
            InstalledApks(sourceDir, splitSourceDirs, nativeLibraryDir),
            unmodifiedSystemApp,
            openArchive,
        )

    private fun detectFast(
        apks: InstalledApks,
        unmodifiedSystemApp: Boolean,
        openArchive: (String) -> ZipFile,
    ): Protection? {
        if (hasExtractedLibrary(apks.nativeLibraryDir)) return Protection.PAIRIP
        if (unmodifiedSystemApp) return null
        val signatures = apks.signatures
        val cached = lastInspection
        if (
            cached != null &&
                cached.nativeLibraryDir == apks.nativeLibraryDir &&
                cached.signatures == signatures
        )
            return cached.protection

        var complete = true
        fun checkArchive(path: String, checkLspatch: Boolean): Protection? =
            try {
                openArchive(path).use { inspectFast(it, checkLspatch) }
            } catch (_: Exception) {
                // 更新中の読み取り失敗を陰性として記録せず、後続の分割 APK も調べる。
                complete = false
                null
            }

        var result = apks.sourceDir?.let { checkArchive(it, checkLspatch = true) }
        for (path in apks.splitSourceDirs) {
            if (result != null) break
            if (!isResourceOnlySplit(path)) result = checkArchive(path, checkLspatch = false)
        }
        if (complete) lastInspection = FastInspection(signatures, apks.nativeLibraryDir, result)
        return result
    }

    private fun inspectFast(archive: ZipFile, checkLspatch: Boolean): Protection? {
        if (libraryEntries.any { archive.getEntry(it) != null }) return Protection.PAIRIP
        if (checkLspatch && patchEntries.any { archive.getEntry(it) != null })
            return Protection.LSPATCH
        return null
    }

    /** 互換用の検査では大文字小文字を区別せず、目録で最初の一致を優先する。 */
    fun detect(apkPaths: Iterable<String>, nativeLibraryDir: String? = null): Protection? {
        if (hasExtractedLibrary(nativeLibraryDir)) return Protection.PAIRIP
        for (path in apkPaths) {
            if (isResourceOnlySplit(path)) continue
            // 更新中に一部の APK が読めなくても残りの分割 APK は調べる。
            val protection = runCatching { ZipFile(path).use(::inspect) }.getOrNull()
            if (protection != null) return protection
        }
        return null
    }

    /** 未確認の世代だけモジュール側で全目録を検査する。読めない APK は許可しない。 */
    fun inspectForApproval(apks: InstalledApks): Protection? {
        val base = checkNotNull(apks.sourceDir)
        val signatures = apks.signatures
        check(signatures.none { it.endsWith(":unavailable") })
        ZipFile(base).use(::inspect)?.let {
            return it
        }
        for (path in apks.splitSourceDirs) {
            ZipFile(path).use(::inspect)?.let {
                return it
            }
        }
        check(apks.unchanged())
        return null
    }

    private fun inspect(archive: ZipFile): Protection? {
        val entries = archive.entries()
        while (entries.hasMoreElements()) {
            // 全エントリの小文字化による一時文字列の生成を避ける。
            val name = entries.nextElement().name
            if (
                name.endsWith("/$LIBRARY", ignoreCase = true) ||
                    name.equals(LIBRARY, ignoreCase = true)
            )
                return Protection.PAIRIP
            if (name.startsWith(ASSETS, ignoreCase = true)) return Protection.LSPATCH
        }
        return null
    }
}
