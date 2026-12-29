package net.ryuya_dev.appbatterytools

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test

class CleanupTargetsTest {
    @Test
    fun scopeMatchesManifestAndTargetsAndExcludesPairipAndLspatch() {
        val scope = File("src/main/resources/META-INF/xposed/scope.list").readLines()
        val packages =
            DocumentBuilderFactory.newInstance()
                .newDocumentBuilder()
                .parse(File("src/main/AndroidManifest.xml"))
                .getElementsByTagName("package")
        val queries =
            (0 until packages.length).map {
                packages.item(it).attributes.getNamedItem("android:name").nodeValue
            }
        assertEquals(43, scope.size)
        assertEquals(scope.size, scope.distinct().size)
        assertEquals(Targets.all.map { it.packageName }.sorted(), scope.sorted())
        assertEquals(scope.sorted(), queries.sorted())
        // Vector の注入直後にクラッシュするため、設定の ON/OFF にかかわらず対象外とする。
        for (name in listOf("org.kustom.widget", "dev.raincord.app", "flar2.devcheck")) {
            assertFalse(name, name in scope)
            assertFalse(name, name in queries)
            assertNull(name, Targets.find(name))
        }
    }

    @Test
    fun sesameOptionsAreIndependentAndOnlyPermanentBlockingDefaultsToOff() {
        val target = checkNotNull(Targets.find(Targets.SESAME))
        val keys =
            listOf(
                "sesame_bg_ble",
                "sesame_wifi",
                "sesame_ble_off",
                "sesame_bg_gpu_trim",
                "sesame_compact_spacer",
            )
        assertEquals(keys, target.options.map { it.key })
        assertEquals(R.string.sesame_detail, target.detail)
        assertEquals("sesame_bg_gpu_trim", target.backgroundGraphicsOption?.key)
        assertEquals(R.string.bg_gpu_trim, target.backgroundGraphicsOption?.label)
        assertEquals(R.string.sesame_compact_spacer, target.options.last().label)
        assertTrue(target.options.last().defaultEnabled)
        assertEquals("framework-ble-wifi-v1", target.rule)
        assertTrue(target.isFrameworkOnly)
        assertEquals(
            "f2ac719bf1457a88171aecbcb97b64c5a58eef3af8414cbd7d92afc649fd68ab",
            target.certificate,
        )
        assertEquals(
            listOf("sesame_ble_off"),
            Targets.all.flatMap { it.options }.filterNot { it.defaultEnabled }.map { it.key },
        )
        assertTrue(Targets.optionKeys.containsAll(keys))
        for (mask in 0 until (1 shl keys.size)) {
            val enabled = keys.filterIndexed { index, _ -> mask and (1 shl index) != 0 }
            assertEquals(mask != 0, target.hasEnabledOption(enabled::contains))
        }
        for (name in listOf(Targets.GOVEE, Targets.SESAME)) {
            assertEquals(
                mapOf("contract" to "android-ble-wifi"),
                ExtraDiscovery.explore(name, "missing.apk"),
            )
        }
    }

    @Test
    fun systemUiIsASeparateFrameworkOnlyHostNextToMicrog() {
        val target = checkNotNull(Targets.find("com.android.systemui"))
        assertEquals(Targets.SYSTEMUI, target.packageName)
        assertEquals("SystemUI (Secure Folder MicroG & DevCheck)", target.name)
        assertEquals(Targets.MICROG, Targets.all[Targets.all.indexOf(target) - 1].packageName)
        assertTrue(target.isFrameworkOnly)
        assertEquals("", target.certificate)
        assertEquals("systemui-secure-folder-microg-v1", target.rule)
        assertEquals(R.string.secure_folder_microg_detail, target.detail)
        assertEquals(
            listOf(
                Targets.Option("secure_folder_microg_only", R.string.secure_folder_microg_only),
                Targets.Option("devcheck_bg_stop", R.string.devcheck_bg_stop),
            ),
            target.options,
        )
        assertTrue(target.options.all { it.defaultEnabled })
        assertNull(target.backgroundGraphicsOption)
        assertEquals(
            mapOf("contract" to SecureFolderMicrogPolicy.CONTRACT),
            ExtraDiscovery.explore(target.packageName, "missing.apk"),
        )
    }

    @Test
    fun cleanupTargetsKeepTheirDedicatedSettingsAndIndependentGraphicsSwitches() {
        val expected =
            mapOf(
                Targets.KEIKYU to ("keikyu_marketing_alarms" to "keikyu_bg_gpu_trim"),
                Targets.HOME_ASSISTANT to ("homeassistant_location" to "homeassistant_bg_gpu_trim"),
                Targets.GOVEE to ("govee_wifi" to "govee_bg_gpu_trim"),
                Targets.ECOVACS to ("ecovacs_release" to "ecovacs_bg_gpu_trim"),
                Targets.WEATHER to ("weather_timer" to "weather_bg_gpu_trim"),
                Targets.SMARTTHINGS to ("smartthings_release" to "smartthings_bg_gpu_trim"),
                Targets.TAPO to ("tapo_release" to "tapo_bg_gpu_trim"),
            )
        for ((name, keys) in expected) {
            val target = checkNotNull(Targets.find(name))
            val (original, graphics) = keys
            assertEquals(listOf(original, graphics), target.options.map { it.key })
            assertEquals(
                Targets.Option(graphics, R.string.bg_gpu_trim),
                target.backgroundGraphicsOption,
            )
            assertTrue(target.certificate.isNotEmpty())
            for (enabled in
                listOf(emptySet(), setOf(original), setOf(graphics), setOf(original, graphics))) {
                assertEquals(enabled.isNotEmpty(), target.hasEnabledOption(enabled::contains))
            }
        }
        assertNull(Targets.find(Targets.WINDOWS)?.backgroundGraphicsOption)
    }

    @Test
    fun newGraphicsTargetsHaveOnlyTheFrameworkTrimHook() {
        val expected =
            listOf(
                Triple("com.microsoft.skydrive", "OneDrive", "onedrive_bg_gpu_trim"),
                Triple("com.ugreen.aiot.connect", "UgreenConnect", "ugreen_bg_gpu_trim"),
                Triple("org.telegram.messenger.web", "Telegram", "telegram_bg_gpu_trim"),
                Triple("global.nature.remo", "Nature Remo", "nature_remo_bg_gpu_trim"),
                Triple("com.github.android", "GitHub", "github_bg_gpu_trim"),
                Triple(
                    "com.google.android.apps.photos",
                    "Google Photos",
                    "google_photos_bg_gpu_trim",
                ),
                Triple("com.facebook.aura", "Muse", "muse_bg_gpu_trim"),
            )
        for ((pkg, name, key) in expected) {
            val target = checkNotNull(Targets.find(pkg))
            assertEquals(name, target.name)
            assertTrue(target.isFrameworkOnly)
            assertEquals(BackgroundGraphicsTrimPolicy.RULE, target.rule)
            assertEquals(R.string.bg_gpu_trim_detail, target.detail)
            assertEquals(Targets.Option(key, R.string.bg_gpu_trim), target.options.single())
            assertEquals(target.options.single(), target.backgroundGraphicsOption)
        }
        assertEquals(30, Targets.all.count { it.backgroundGraphicsOption != null })
    }

    @Test
    fun windowsKeepsDexKitAndIsDisabledOnlyWithAllOptionsOff() {
        val windows = checkNotNull(Targets.find(Targets.WINDOWS))
        assertEquals("windows-owned-resources-v2", windows.rule)
        assertFalse(windows.isFrameworkOnly)
        val keys =
            listOf(
                "windows_database",
                "windows_connections",
                "windows_nano_lifecycle",
                "windows_telemetry_jobs",
                "windows_two_phone_cache",
                "windows_capability_cache",
                "windows_media_rescan_throttle",
            )
        assertEquals(keys, windows.options.map { it.key })
        assertTrue(Targets.optionKeys.containsAll(keys))
        for (mask in 0 until (1 shl keys.size)) {
            val enabled = keys.filterIndexed { index, _ -> mask and (1 shl index) != 0 }
            assertEquals(enabled.isNotEmpty(), windows.hasEnabledOption(enabled::contains))
        }
    }

    @Test
    fun cancelsOnlyTheTwoExactMarketingActions() {
        val prefix = "jp.iridge.appbox.marketing.sdk.action."
        assertTrue(KeikyuMarketingAlarms.shouldCancel(prefix + "CHECK_UPDATE_STATUS"))
        assertTrue(KeikyuMarketingAlarms.shouldCancel(prefix + "ACTION_CHECK_ALARM_STATAUS"))
        for (other in
            listOf(
                null,
                "",
                "CHECK_UPDATE_STATUS",
                prefix + "ACTION_CHECK_ALARM_STATUS",
                prefix + "CHECK_UPDATE_STATUS_EXTRA",
                "keikyu.kq_app.CHECK_UPDATE_STATUS",
                "com.google.android.c2dm.intent.RECEIVE",
            )) {
            assertFalse(KeikyuMarketingAlarms.shouldCancel(other))
        }
    }

    data class Request(
        val priority: Int = 102,
        val interval: Long = 60_000,
        val minimum: Long = 30_000,
        val delay: Long = 200_000,
        val distance: Float = 0f,
        val granularity: Int = 2,
    ) {
        class Builder(private var request: Request) {
            fun setIntervalMillis(value: Long) = apply { request = request.copy(interval = value) }

            fun setMinUpdateIntervalMillis(value: Long) = apply {
                request = request.copy(minimum = value)
            }

            fun setMaxUpdateDelayMillis(value: Long) = apply {
                request = request.copy(delay = value)
            }

            fun setMinUpdateDistanceMeters(value: Float) = apply {
                request = request.copy(distance = value)
            }

            fun build(): Request {
                check(request.priority >= 0)
                return request
            }
        }
    }

    @Test
    fun batchingCopiesOnlyTheFourBackgroundSettings() {
        val original = Request()
        val batching =
            HomeAssistantLocation(checkNotNull(javaClass.classLoader), Request::class.java)
        val result = batching.rebuild(original) { throw it }
        assertNotSame(original, result)
        assertEquals(Request(), original)
        assertEquals(Request(102, 300_000, 60_000, 900_000, 50f, 2), result)
    }

    @Test
    fun unavailableBuilderAndFailedBuildReturnExactInputAndReport() {
        val failures = mutableListOf<Throwable>()
        for (original in listOf(Any(), Request(priority = -1))) {
            val batching =
                HomeAssistantLocation(checkNotNull(javaClass.classLoader), original.javaClass)
            assertSame(original, batching.rebuild(original) { failures.add(it) })
        }
        assertEquals(2, failures.size)
    }
}
