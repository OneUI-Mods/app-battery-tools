package net.ryuya_dev.appbatterytools

import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [GenerationStore.buildGenerationKey] がモジュール版と OS フィンガープリントを含むことを検証するテスト。 */
class ModuleProviderKeyTest {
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
