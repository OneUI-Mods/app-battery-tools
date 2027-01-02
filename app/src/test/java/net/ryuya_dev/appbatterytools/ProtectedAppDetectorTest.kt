package net.ryuya_dev.appbatterytools

import android.content.pm.ApplicationInfo
import java.io.File
import java.io.IOException
import java.util.Enumeration
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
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

    @Test
    fun onlyKnownResourceSplitNamesAreSkipped() {
        for (qualifier in
            listOf(
                "ja",
                "fil",
                "zh_rCN",
                "pt-BR",
                "es_419",
                "ldpi",
                "mdpi",
                "hdpi",
                "xhdpi",
                "xxhdpi",
                "xxxhdpi",
                "tvdpi",
                "nodpi",
                "anydpi",
            )) {
            val path = "/data/app/example/split_config.$qualifier.apk"
            assertTrue(path, ProtectedAppDetector.isResourceOnlySplit(path))
        }
        for (name in
            listOf(
                "base.apk",
                "split.apk",
                "feature.apk",
                "split_config.apk",
                "split_config..apk",
                "split_config.ja.apk.bak",
                "split_feature.config.ja.apk",
                "split_config.feature.apk",
                "split_config.arm64_v8a.apk",
                "split_config.armeabi_v7a.apk",
                "split_config.armeabi.apk",
                "split_config.x86_64.apk",
                "split_config.x86.apk",
                "split_config.mips.apk",
                "split_config.en_x86.apk",
            )) {
            assertFalse(
                name,
                ProtectedAppDetector.isResourceOnlySplit("/split_config.ja.apk/$name"),
            )
        }
    }

    @Test
    fun unmodifiedSystemAppRequiresBothFlagsAndPartition() {
        val system = ApplicationInfo.FLAG_SYSTEM
        val updated = system or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
        for (partition in listOf("system", "system_ext", "product", "vendor", "apex")) {
            val path = "/$partition/app/example.apk"
            assertTrue(ProtectedAppDetector.isUnmodifiedSystemApp(system, path))
            assertFalse(ProtectedAppDetector.isUnmodifiedSystemApp(updated, path))
            assertFalse(ProtectedAppDetector.isUnmodifiedSystemApp(0, path))
        }
        for (path in listOf(null, "/data/app/base.apk", "/system_other/base.apk")) {
            assertFalse(ProtectedAppDetector.isUnmodifiedSystemApp(system, path))
        }
    }

    @Test
    fun unmodifiedSystemAppStillChecksExtractedLibraryFirst() {
        val directory = folder.newFolder("native")
        fun detect() =
            ProtectedAppDetector.detectFast(
                "base.apk",
                nativeLibraryDir = directory.path,
                unmodifiedSystemApp = true,
            ) {
                throw AssertionError("システム APK を開きました")
            }
        assertNull(detect())
        File(directory, "libpairipcore.so").createNewFile()
        assertEquals(Protection.PAIRIP, detect())
    }

    private fun indexedArchive(path: String) =
        object : ZipFile(path) {
            override fun entries(): Enumeration<out ZipEntry> =
                throw AssertionError("高速検査で目録を列挙しました")
        }

    @Test
    fun fastLookupDetectsKnownBaseEntriesWithoutEnumeration() {
        for ((index, name) in
            listOf("config.json", "metaloader.dex", "loader.dex", "origin.apk", "").withIndex()) {
            val base =
                apk(if (index == 0) "base.apk" else "base-$index.apk", "assets/lspatch/$name")
            assertEquals(
                Protection.LSPATCH,
                ProtectedAppDetector.detectFast(base, openArchive = ::indexedArchive),
            )
        }
        for ((index, prefix) in
            listOf("lib/arm64-v8a/", "lib/armeabi-v7a/", "lib/x86_64/", "lib/x86/", "")
                .withIndex()) {
            val base = apk("library-$index.apk", "${prefix}libpairipcore.so")
            assertEquals(
                Protection.PAIRIP,
                ProtectedAppDetector.detectFast(base, openArchive = ::indexedArchive),
            )
        }
    }

    @Test
    fun fastLookupSkipsResourceArchivesAndChecksFeatureAndAbiSplits() {
        val base = apk("base.apk", "classes.dex")
        val language = apk("split_config.ja.apk", "assets/lspatch/config.json")
        val density = apk("split_config.xxhdpi.apk", "libpairipcore.so")
        val feature = apk("split.apk", "classes.dex")
        val abi = apk("split_config.arm64_v8a.apk", "lib/arm64-v8a/libpairipcore.so")
        val opened = mutableListOf<String>()
        val result =
            ProtectedAppDetector.detectFast(base, arrayOf(language, density, feature, abi)) {
                opened.add(it)
                indexedArchive(it)
            }
        assertEquals(Protection.PAIRIP, result)
        assertEquals(listOf(base, feature, abi), opened)
        assertNull(ProtectedAppDetector.detect(listOf(language, density)))
    }

    @Test
    fun fastLookupCachesMissesUntilFilesOrNativeDirectoryChange() {
        val base = apk("base.apk", "classes.dex")
        val split = apk("split.apk", "classes.dex")
        val directory = folder.newFolder("native")
        var opens = 0
        fun detect(nativeDir: String? = null) =
            ProtectedAppDetector.detectFast(base, arrayOf(split), nativeDir) {
                opens++
                indexedArchive(it)
            }
        repeat(2) { assertNull(detect()) }
        assertEquals(2, opens)
        assertNull(detect(directory.path))
        assertEquals(4, opens)
        val file = File(split)
        assertTrue(file.setLastModified(file.lastModified() - 60_000))
        assertNull(detect(directory.path))
        assertEquals(6, opens)
        ZipOutputStream(file.outputStream()).use {
            it.putNextEntry(ZipEntry("lib/arm64-v8a/libpairipcore.so"))
            it.closeEntry()
        }
        repeat(2) { assertEquals(Protection.PAIRIP, detect(directory.path)) }
        assertEquals(8, opens)
    }

    @Test
    fun failedFastLookupIsRetriedAndDoesNotHideLaterSplits() {
        val base = apk("base.apk", "assets/lspatch/config.json")
        assertNull(ProtectedAppDetector.detectFast(base) { throw IOException() })
        assertEquals(Protection.LSPATCH, ProtectedAppDetector.detectFast(base))
        val invalid = folder.newFile("invalid.apk").path
        val split = apk("split.apk", "libpairipcore.so")
        assertEquals(Protection.PAIRIP, ProtectedAppDetector.detectFast(invalid, arrayOf(split)))
    }

    @Test
    fun approvalIsBoundToHostModuleSystemAndEverySplit() {
        val base = apk("base.apk", "classes.dex")
        val language = apk("split_config.ja.apk", "resources.arsc")
        fun token(
            name: String = "example.host",
            splits: Array<String> = arrayOf(language),
            directory: String? = null,
            version: Int = 71,
            system: String = "android-17",
        ) = InstalledApks(base, splits, directory, name).approvalToken(version, system)
        val approved = token()
        assertEquals(approved, token())
        assertNotEquals(approved, token(name = "another.host"))
        assertNotEquals(approved, token(splits = emptyArray()))
        assertNotEquals(approved, token(directory = "lib"))
        assertNotEquals(approved, token(version = 72))
        assertNotEquals(approved, token(system = "android-17-update"))
        val file = File(language)
        assertTrue(file.setLastModified(file.lastModified() - 60_000))
        assertNotEquals(approved, token())
    }

    @Test
    fun approvalRequiresStableMetadataIncludingResourceSplits() {
        val base = apk("base.apk", "classes.dex")
        val language = apk("split_config.ja.apk", "resources.arsc")
        val splits = arrayOf(language)
        val stable = InstalledApks(base, splits, null)
        splits[0] = "other.apk"
        assertNull(ProtectedAppDetector.inspectForApproval(stable))
        var revision = 0
        val changing =
            InstalledApks(base, arrayOf(language), null) { path ->
                if (path == language) "$path:${revision++}" else path
            }
        assertThrows(IllegalStateException::class.java) {
            ProtectedAppDetector.inspectForApproval(changing)
        }
    }

    @Test
    fun approvalCoversUnknownPathsAndAllSplitsEvenWhenFastLookupMisses() {
        val base = apk("base.apk", "classes.dex")
        for ((split, protection) in
            listOf(
                apk("split.apk", "assets/lspatch/config.json") to Protection.LSPATCH,
                apk("split_feature.apk", "ASSETS/LsPatch/other.bin") to Protection.LSPATCH,
                apk("split_config.ja.apk", "assets/lspatch/extra") to Protection.LSPATCH,
                apk("split_config.hdpi.apk", "other/LiBPairipCore.So") to Protection.PAIRIP,
            )) {
            assertNull(ProtectedAppDetector.detectFast(base, arrayOf(split)))
            val apks = InstalledApks(base, arrayOf(split), null)
            assertEquals(protection, ProtectedAppDetector.inspectForApproval(apks))
        }
        val unknown = apk("other.apk", "ASSETS/LsPatch/unlisted")
        assertNull(ProtectedAppDetector.detectFast(unknown))
        assertEquals(
            Protection.LSPATCH,
            ProtectedAppDetector.inspectForApproval(InstalledApks(unknown, null, null)),
        )
        val corrupt = folder.newFile("broken.apk").path
        assertThrows(IOException::class.java) {
            ProtectedAppDetector.inspectForApproval(InstalledApks(base, arrayOf(corrupt), null))
        }
    }
}
