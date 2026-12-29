package net.ryuya_dev.appbatterytools

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import net.ryuya_dev.appbatterytools.AlarmThrottlePolicy.Group
import net.ryuya_dev.appbatterytools.FrameworkBatteryPolicy.Profile
import org.junit.Assert.*
import org.junit.Test

class FrameworkBatteryPolicyTest {
    private val expected =
        mapOf(
            "jp.naver.line.android" to listOf("line_telemetry_jobs", "line_bg_gpu_trim"),
            "app.otora.monitor" to listOf("otora_media_session_cache"),
            "app.morphe.android.gms" to listOf("microg_mcs_heartbeat"),
            "com.instagram.barcelona" to
                listOf("barcelona_telemetry_alarms", "barcelona_bg_gpu_trim"),
            "com.instagram.android" to
                listOf("instagram_telemetry_alarms", "instagram_bg_gpu_trim"),
            "com.sec.android.app.shealth" to
                listOf("shealth_background_alarms", "shealth_bg_gpu_trim"),
            "com.openai.chatgpt" to listOf("chatgpt_background_guard", "chatgpt_bg_gpu_trim"),
            "org.zwanoo.android.speedtest" to
                listOf("speedtest_bg_reports", "speedtest_bg_gpu_trim"),
            "com.reddit.frontpage" to listOf("reddit_background_guard", "reddit_bg_gpu_trim"),
            "com.twitter.android" to listOf("twitter_bg_work", "twitter_bg_gpu_trim"),
            "app.morphe.android.youtube" to
                listOf("youtube_morphe_bg_jobs", "youtube_morphe_bg_gpu_trim"),
            "com.google.android.youtube" to listOf("youtube_bg_jobs", "youtube_bg_gpu_trim"),
        )

    @Test
    fun packagesOptionsAndSigningExceptionsAreExplicitAndUnique() {
        val scoped = File("src/main/resources/META-INF/xposed/scope.list").readLines()
        assertEquals(scoped.distinct(), scoped)
        assertEquals(Targets.all.map { it.packageName }.sorted(), scoped.sorted())
        val options = Targets.all.flatMap { it.options }.map { it.key }
        assertEquals(options.distinct(), options)
        val framework = Targets.all.filter { it.rule == FrameworkBatteryPolicy.RULE }
        assertEquals(
            expected,
            framework.associate { target -> target.packageName to target.options.map { it.key } },
        )
        for (target in Targets.all) assertEquals(
            target.packageName,
            target.isFrameworkOnly && target.packageName != Targets.SESAME,
            target.certificate.isEmpty(),
        )
        assertFalse(
            checkNotNull(Targets.find(Targets.WINDOWS)).copy(certificate = "").isFrameworkOnly,
        )
    }

    @Test
    fun noFrameworkProfileLoadsDexkitOrNeedsAnApk() {
        for (name in expected.keys) {
            assertEquals(
                mapOf("contract" to FrameworkBatteryPolicy.CONTRACT),
                ExtraDiscovery.explore(name, "missing.apk"),
            )
        }
    }

    @Test
    fun jobAndGraphicsSettingsRemainIndependentWithExistingKeys() {
        for ((name, keys) in expected) {
            val target = checkNotNull(Targets.find(name))
            val option = keys.first()
            val gpu = keys.getOrNull(1)
            val primary = FrameworkBatteryPolicy.resolve(target) { it == option }
            assertNotEquals(Profile(), primary)
            assertFalse(primary.trimGraphics)
            assertEquals(Profile(), FrameworkBatteryPolicy.resolve(target) { false })
            assertEquals(
                Profile(trimGraphics = gpu != null),
                FrameworkBatteryPolicy.resolve(target) { it == gpu },
            )
            assertEquals(
                primary.copy(trimGraphics = gpu != null),
                FrameworkBatteryPolicy.resolve(target) { true },
            )
            assertEquals(name == Targets.OTORA, primary.mediaCache)
            assertEquals(name == Targets.CHATGPT, primary.locationGuard)
            assertEquals(gpu != null, primary.jobs != null)
            val group =
                when (name) {
                    Targets.MICROG -> Group.MICROG
                    Targets.THREADS -> Group.THREADS
                    Targets.INSTAGRAM -> Group.INSTAGRAM
                    Targets.SHEALTH -> Group.HEALTH
                    Targets.CHATGPT -> Group.TRANSPORT
                    Targets.SPEEDTEST -> Group.SPEEDTEST
                    Targets.TWITTER,
                    Targets.REDDIT -> Group.BACKGROUND
                    else -> null
                }
            assertEquals(group, primary.alarms)
        }
    }

    @Test
    fun bothLanguagesContainTheActualResourceIdsForLabelsAndDetails() {
        for (locale in listOf("values", "values-ja")) {
            val file = File("src/main/res/$locale/strings.xml")
            val strings =
                DocumentBuilderFactory.newInstance()
                    .newDocumentBuilder()
                    .parse(file)
                    .getElementsByTagName("string")
            val names =
                (0 until strings.length)
                    .map { strings.item(it) }
                    .filter { it.textContent.isNotBlank() }
                    .map { it.attributes.getNamedItem("name").nodeValue }
            assertEquals(names.distinct(), names)
            fun checkLabel(name: String, id: Int) {
                assertTrue("$locale/$name", name in names)
                assertEquals(name, R.string::class.java.getField(name).getInt(null), id)
            }
            val windows = checkNotNull(Targets.find(Targets.WINDOWS))
            checkLabel("windows_telemetry_jobs_detail", windows.detail)
            for (option in windows.options) checkLabel(option.key, option.label)
            for ((pkg, keys) in expected) {
                val target = checkNotNull(Targets.find(pkg))
                checkLabel(keys.first() + "_detail", target.detail)
                for (option in target.options) {
                    checkLabel(
                        if (option == target.backgroundGraphicsOption) "bg_gpu_trim"
                        else option.key,
                        option.label,
                    )
                }
            }
        }
    }
}
