package net.ryuya_dev.appbatterytools

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProtectedAppDetectorTest {
    @get:Rule val folder = TemporaryFolder()

    private fun apk(fileName: String, vararg entries: String): String {
        val file = folder.newFile(fileName)
        ZipOutputStream(file.outputStream()).use { archive ->
            for (entry in entries) {
                archive.putNextEntry(ZipEntry(entry))
                archive.closeEntry()
            }
        }
        return file.path
    }

    @Test
    fun cleanApkIgnoresSimilarNames() {
        val base =
            apk(
                "base.apk",
                "classes.dex",
                "lib/notlibpairipcore.so",
                "libpairipcore.so.bak",
                "assets/lspatch2/loader.dex",
                "other/assets/lspatch/loader.dex",
            )
        assertNull(ProtectedAppDetector.detect(listOf(base)))
        assertNull(ProtectedAppDetector.detect(null))
    }

    @Test
    fun detectsPairipInBase() {
        val base = apk("base.apk", "lib/arm64-v8a/libpairipcore.so")
        assertEquals(Protection.PAIRIP, ProtectedAppDetector.detect(listOf(base)))
    }

    @Test
    fun checksSplitsAfterCleanBase() {
        val base = apk("base.apk", "classes.dex")
        val split = apk("split_config.arm64_v8a.apk", "lib/arm64-v8a/libpairipcore.so")
        assertEquals(Protection.PAIRIP, ProtectedAppDetector.detect(listOf(base, split)))
    }

    @Test
    fun extractedLibraryShortCircuitsBeforeReadingPaths() {
        val directory = folder.newFolder("native")
        File(directory, "libpairipcore.so").createNewFile()
        val paths = Iterable<String> { error("展開済みのため APK は不要") }
        assertEquals(Protection.PAIRIP, ProtectedAppDetector.detect(paths, directory.path))
    }

    @Test
    fun detectsEmbeddedLspatch() {
        val base = apk("base.apk", "assets/lspatch/loader.dex")
        assertEquals(Protection.LSPATCH, ProtectedAppDetector.detect(listOf(base)))
    }

    @Test
    fun ignoresCaseAndReturnsFirstMatchInArchiveOrder() {
        val base = apk("base.apk", "ASSETS/LsPatch/", "libpairipcore.so")
        val split = apk("split.apk", "LiBPairipCore.So")
        assertEquals(Protection.LSPATCH, ProtectedAppDetector.detect(listOf(base, split)))
        assertEquals(Protection.PAIRIP, ProtectedAppDetector.detect(listOf(split)))
    }

    @Test
    fun missingOrCorruptFilesDoNotHideLaterSplits() {
        val missing = File(folder.root, "missing.apk").path
        val invalid = folder.newFile("invalid.apk").path
        assertNull(ProtectedAppDetector.detect(listOf(missing)))
        assertNull(ProtectedAppDetector.detect(listOf(invalid)))
        val split = apk("split.apk", "assets/lspatch/config.json")
        assertEquals(
            Protection.LSPATCH,
            ProtectedAppDetector.detect(listOf(missing, invalid, split)),
        )
    }
}
