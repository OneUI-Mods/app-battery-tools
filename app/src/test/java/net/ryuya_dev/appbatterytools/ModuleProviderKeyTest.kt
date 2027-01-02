package net.ryuya_dev.appbatterytools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [GenerationStore.buildGenerationKey] がモジュール版と OS フィンガープリントを含むことを検証するテスト。 */
class ModuleProviderKeyTest {
    @Test
    fun inspectionKeyInvalidatesOnUpdateOrFileSetChange() {
        val key =
            InspectionKey(
                hostVersionCode = 10,
                lastUpdateTime = 100,
                apk = "base.apk",
                nativeLibraryDir = "lib/arm64",
                files = listOf("base.apk", "split.apk", "split_config.ja.apk"),
            )
        assertEquals(key, key.copy(files = key.files.toMutableList()))
        assertNotEquals(key, key.copy(hostVersionCode = 11))
        assertNotEquals(key, key.copy(lastUpdateTime = 101))
        assertNotEquals(key, key.copy(apk = "other.apk"))
        assertNotEquals(key, key.copy(nativeLibraryDir = null))
        assertNotEquals(key, key.copy(files = key.files.dropLast(1)))
        assertNotEquals(key, key.copy(files = key.files.reversed()))
        val camera = key.copy(frameworkSignature = "framework.jar:20:1")
        assertNotEquals(camera, camera.copy(frameworkSignature = "framework.jar:20:2"))
    }

    @Test
    fun generationKeyChangesOnModuleVersionAndFingerprintUpdate() {
        val base =
            GenerationStore.buildGenerationKey(
                rule = "sample-rule-v1",
                moduleVersionCode = 45,
                fingerprint = "samsung/a/b:16/FP1",
                hostVersionCode = 1000L,
                lastUpdateTime = 123456L,
                certificate = "cert-hash",
                fileSignatures = listOf("/data/app/base.apk:1024:999"),
            )
        val nextModule =
            GenerationStore.buildGenerationKey(
                rule = "sample-rule-v1",
                moduleVersionCode = 46,
                fingerprint = "samsung/a/b:16/FP1",
                hostVersionCode = 1000L,
                lastUpdateTime = 123456L,
                certificate = "cert-hash",
                fileSignatures = listOf("/data/app/base.apk:1024:999"),
            )
        val nextOs =
            GenerationStore.buildGenerationKey(
                rule = "sample-rule-v1",
                moduleVersionCode = 45,
                fingerprint = "samsung/a/b:17/FP2",
                hostVersionCode = 1000L,
                lastUpdateTime = 123456L,
                certificate = "cert-hash",
                fileSignatures = listOf("/data/app/base.apk:1024:999"),
            )

        assertTrue(base.contains("mod=45"))
        assertTrue(base.contains("fp=samsung/a/b:16/FP1"))
        assertNotEquals(base, nextModule)
        assertNotEquals(base, nextOs)
    }
}
