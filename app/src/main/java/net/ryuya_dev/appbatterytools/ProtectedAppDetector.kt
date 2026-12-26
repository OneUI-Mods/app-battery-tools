package net.ryuya_dev.appbatterytools

import android.content.pm.ApplicationInfo
import java.io.File
import java.util.zip.ZipFile

internal enum class Protection(val state: String) {
    PAIRIP("protected_pairip"),
    LSPATCH("protected_lspatch");

    companion object {
        fun fromState(state: String?): Protection? = entries.firstOrNull { it.state == state }
    }
}

/** フック登録前に展開済みライブラリと APK の目録だけを確認する。 */
internal object ProtectedAppDetector {
    private const val LIBRARY = "libpairipcore.so"
    private const val ASSETS = "assets/lspatch/"

    fun detect(appInfo: ApplicationInfo?): Protection? {
        if (appInfo == null) return null
        val paths = buildList {
            appInfo.sourceDir?.let(::add)
            appInfo.splitSourceDirs?.let(::addAll)
        }
        return detect(paths, appInfo.nativeLibraryDir)
    }

    fun detect(apkPaths: Iterable<String>, nativeLibraryDir: String? = null): Protection? {
        if (
            nativeLibraryDir != null &&
                runCatching { File(nativeLibraryDir, LIBRARY).exists() }.getOrDefault(false)
        )
            return Protection.PAIRIP

        for (path in apkPaths) {
            // 更新中に一部の APK が読めなくても残りの分割 APK は調べる。
            val protection = runCatching { ZipFile(path).use(::inspect) }.getOrNull()
            if (protection != null) return protection
        }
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
