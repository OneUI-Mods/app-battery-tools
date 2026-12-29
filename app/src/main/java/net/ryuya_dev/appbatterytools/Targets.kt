package net.ryuya_dev.appbatterytools

/** 確認済みの対象ごとに操作と設定を定義する。 */
object Targets {
    const val DIGIPOLICE = "jp.co.dawncorp.DigiPolice"
    const val CERTIFICATE = "70c0b904316960cb6797e20dc94ea7d96e39a0606b653f10c9367696e161fbd7"
    const val RULE = "digipolice-service-location-cleanup-v2"
    const val AREA_PREFERENCES = "titanium"
    const val AREA_KEY = "IS_ARROWED_AREA_NOTIFICATION"
    const val AUTHORITY = "net.ryuya_dev.appbatterytools.module"

    data class Option(val key: String, val label: Int, val defaultEnabled: Boolean = true)

    data class Target(
        val packageName: String,
        val name: String,
        val certificate: String,
        val rule: String,
        val detail: Int,
        val options: List<Option>,
    ) {
        val isFrameworkOnly: Boolean
            get() =
                rule == BackgroundGraphicsTrimPolicy.RULE ||
                    rule == FrameworkBatteryPolicy.RULE ||
                    rule == SecureFolderMicrogPolicy.RULE ||
                    // セサミは署名を固定したまま、初回起動時も探索待ちなしで登録する。
                    (packageName == SESAME && rule == "framework-ble-wifi-v1")

        fun hasEnabledOption(enabled: (String) -> Boolean) = options.any { enabled(it.key) }

        /** 専用の設定を持つ対象だけがバックグラウンド GPU 解放を利用する。 */
        val backgroundGraphicsOption: Option? = options.singleOrNull {
            it.key.endsWith("_bg_gpu_trim")
        }
    }

    const val WINDOWS = "com.microsoft.appmanager"
    const val KEIKYU = "keikyu.kq_app"
    const val HOME_ASSISTANT = "io.homeassistant.companion.android"
    const val GOVEE = "com.govee.home"
    const val SESAME = "co.candyhouse.sesame2"
    const val EQ = "rakkashin.earpieceeq"
    const val ECOVACS = "com.eco.global.app"
    const val WEATHER = "wni.WeathernewsTouch.jp"
    const val SMARTTHINGS = "com.samsung.android.oneconnect"
    const val TAPO = "com.tplink.iot"
    const val SIMEJI = "com.adamrocker.android.input.simeji"
    const val LANDROP = "app.landrop.landrop_flutter"
    const val CONTINUITY = "com.samsung.android.mcfds"
    const val SEAD = "com.samsung.android.sead"
    const val WALLPAPER = "jp.kamesan.android.multiple_picture_wallpaper_2"
    const val ISLAND = "com.pryshedko.mtisland"
    const val LINE = "jp.naver.line.android"
    const val OTORA = "app.otora.monitor"
    const val MICROG = "app.morphe.android.gms"
    const val SYSTEMUI = "com.android.systemui"
    const val THREADS = "com.instagram.barcelona"
    const val INSTAGRAM = "com.instagram.android"
    const val SHEALTH = "com.sec.android.app.shealth"
    const val CHATGPT = "com.openai.chatgpt"
    const val SPEEDTEST = "org.zwanoo.android.speedtest"
    const val REDDIT = "com.reddit.frontpage"
    const val TWITTER = "com.twitter.android"
    const val YOUTUBE_MORPHE = "app.morphe.android.youtube"
    const val YOUTUBE = "com.google.android.youtube"
    const val GOOGLE_APP = "com.google.android.googlequicksearchbox"
    const val SMARTCAPTURE = "com.samsung.android.app.smartcapture"
    const val SETTINGS = "com.android.settings"
    const val MACRODROID = "com.arlosoft.macrodroid"
    const val SAMSUNG_EMAIL = "com.samsung.android.email.provider"
    const val ONEDRIVE = "com.microsoft.skydrive"
    const val UGREEN = "com.ugreen.aiot.connect"
    const val TELEGRAM = "org.telegram.messenger.web"
    const val NATURE_REMO = "global.nature.remo"
    const val GITHUB = "com.github.android"
    const val GOOGLE_PHOTOS = "com.google.android.apps.photos"
    const val MUSE = "com.facebook.aura"
    const val GALAXY_STORE = "com.sec.android.app.samsungapps"
    const val STORE_BANNER = "store_banner"

    private fun frameworkTarget(
        packageName: String,
        name: String,
        detail: Int,
        option: Option,
        graphicsKey: String? = null,
    ) =
        Target(
            packageName,
            name,
            "",
            FrameworkBatteryPolicy.RULE,
            detail,
            buildList {
                add(option)
                if (graphicsKey != null) add(Option(graphicsKey, R.string.bg_gpu_trim))
            },
        )

    private fun graphicsTarget(packageName: String, name: String, optionKey: String) =
        Target(
            packageName,
            name,
            "",
            BackgroundGraphicsTrimPolicy.RULE,
            R.string.bg_gpu_trim_detail,
            listOf(Option(optionKey, R.string.bg_gpu_trim)),
        )

    val all =
        listOf(
            Target(
                GALAXY_STORE,
                "Galaxy Store",
                "fba3af4e7757d9016e953fb3ee4671ca2bd9af725f9a53d52ed4a38eaaa08901",
                "galaxy-store-slot-playback-v3",
                R.string.store_banner_detail,
                listOf(Option(STORE_BANNER, R.string.store_banner)),
            ),
            Target(
                SEAD,
                "Samsung display adjustment",
                "34df0e7a9f1cf1892e45c056b4973cd81ccf148a4050d11aea4ac5a65f900a42",
                "sead-camera-idle-worker-v1",
                R.string.sead_detail,
                listOf(Option("sead_idle", R.string.sead_idle)),
            ),
            Target(
                DIGIPOLICE,
                "Digi Police",
                CERTIFICATE,
                RULE,
                R.string.digi_detail,
                listOf(Option("digipolice", R.string.digi_fix)),
            ),
            Target(
                WINDOWS,
                "Link to Windows",
                "e843ee3da1195d6afb89caa3ce7427b08fc01fd878a24fa56e962c35c71d5e70",
                "windows-owned-resources-v2",
                R.string.windows_telemetry_jobs_detail,
                listOf(
                    Option("windows_database", R.string.windows_database),
                    Option("windows_connections", R.string.windows_connections),
                    Option("windows_nano_lifecycle", R.string.windows_nano_lifecycle),
                    Option("windows_telemetry_jobs", R.string.windows_telemetry_jobs),
                    Option("windows_two_phone_cache", R.string.windows_two_phone_cache),
                    Option("windows_capability_cache", R.string.windows_capability_cache),
                    Option("windows_media_rescan_throttle", R.string.windows_media_rescan_throttle),
                ),
            ),
            Target(
                KEIKYU,
                "Keikyu App",
                "529fe6f320a7f388f72ee840e59fb2add5f6ab6e07361d29857fcc4d229950c3",
                "keikyu-appbox-marketing-alarms-v1",
                R.string.keikyu_detail,
                listOf(
                    Option("keikyu_marketing_alarms", R.string.keikyu_marketing_alarms),
                    Option("keikyu_bg_gpu_trim", R.string.bg_gpu_trim),
                ),
            ),
            Target(
                HOME_ASSISTANT,
                "Home Assistant",
                "11194ba809b42ddf0e1a7dec6842a59c7ff1119c5482e95febffd5c6014daa5a",
                "homeassistant-location-batching-v1",
                R.string.homeassistant_detail,
                listOf(
                    Option("homeassistant_location", R.string.homeassistant_location),
                    Option("homeassistant_bg_gpu_trim", R.string.bg_gpu_trim),
                ),
            ),
            Target(
                GOVEE,
                "Govee Home",
                "94257a44978717e568b00c24bfcc385ec2f1cfeaf42885bbeb3232c94907eb43",
                "framework-ble-wifi-v1",
                R.string.govee_detail,
                listOf(
                    Option("govee_wifi", R.string.ble_wifi),
                    Option("govee_bg_gpu_trim", R.string.bg_gpu_trim),
                ),
            ),
            Target(
                SESAME,
                "Sesame",
                "f2ac719bf1457a88171aecbcb97b64c5a58eef3af8414cbd7d92afc649fd68ab",
                "framework-ble-wifi-v1",
                R.string.sesame_detail,
                listOf(
                    Option("sesame_bg_ble", R.string.sesame_bg_ble),
                    Option("sesame_wifi", R.string.ble_wifi),
                    Option("sesame_ble_off", R.string.sesame_ble_off, defaultEnabled = false),
                    Option("sesame_bg_gpu_trim", R.string.bg_gpu_trim),
                    Option("sesame_compact_spacer", R.string.sesame_compact_spacer),
                ),
            ),
            Target(
                EQ,
                "Earpiece EQ",
                "ef1e2b8d62d9b055b931674f611b31af5e9cdab0465a16294729985f892be6d6",
                "eq-route-computation-v1",
                R.string.eq_detail,
                listOf(Option("eq_events", R.string.eq_events)),
            ),
            Target(
                ECOVACS,
                "ECOVACS HOME",
                "f0e8e70c959a6f949db626d464ade231caa6ff2ce652e5720ec4e41f6fef8be8",
                "ecovacs-matter-release-v1",
                R.string.ecovacs_detail,
                listOf(
                    Option("ecovacs_release", R.string.ecovacs_release),
                    Option("ecovacs_bg_gpu_trim", R.string.bg_gpu_trim),
                ),
            ),
            Target(
                WEATHER,
                "Weathernews",
                "6ccb0ee3a9839b5a7c2b0e1eb8a744b73c730a4695863407efda6f92dd1798d9",
                "weather-owned-timer-v2",
                R.string.weather_timer_detail,
                listOf(
                    Option("weather_timer", R.string.weather_timer),
                    Option("weather_bg_gpu_trim", R.string.bg_gpu_trim),
                ),
            ),
            Target(
                SMARTTHINGS,
                "SmartThings",
                "34df0e7a9f1cf1892e45c056b4973cd81ccf148a4050d11aea4ac5a65f900a42",
                "smartthings-mdns-handoff-v1",
                R.string.smartthings_release_detail,
                listOf(
                    Option("smartthings_release", R.string.smartthings_release),
                    Option("smartthings_bg_gpu_trim", R.string.bg_gpu_trim),
                ),
            ),
            Target(
                TAPO,
                "Tapo",
                "38eff43efb59313414fb442cee16399d48452e3c4b016cc1f2d073e815e243d7",
                "tapo-failed-mdns-acquisition-v1",
                R.string.tapo_release_detail,
                listOf(
                    Option("tapo_release", R.string.tapo_release),
                    Option("tapo_bg_gpu_trim", R.string.bg_gpu_trim),
                ),
            ),
            Target(
                SIMEJI,
                "Simeji",
                "4e5a78c0450316e38afab3ecb6bac9932c095f2b34360c40129857b78657e24f",
                "simeji-sdk-anr-and-memory-v2",
                R.string.simeji_anr_detail,
                listOf(
                    Option("simeji_anr", R.string.simeji_anr),
                    Option("simeji_memory_trim", R.string.simeji_memory_trim),
                ),
            ),
            Target(
                ISLAND,
                "Dynamic Island (mtisland)",
                "63e05db5ac02a4147a134b5209edca396cce8c46a9edb09b3173d3d5c821341e",
                "island-memory-v2",
                R.string.island_detail,
                listOf(
                    Option("island_previews", R.string.island_previews),
                    Option("island_image_cache", R.string.island_image_cache),
                    Option("island_gpu_trim", R.string.island_gpu_trim),
                ),
            ),
            frameworkTarget(
                LINE,
                "LINE",
                R.string.line_telemetry_jobs_detail,
                Option("line_telemetry_jobs", R.string.line_telemetry_jobs),
                graphicsKey = "line_bg_gpu_trim",
            ),
            frameworkTarget(
                OTORA,
                "Otora Monitor",
                R.string.otora_media_session_cache_detail,
                Option("otora_media_session_cache", R.string.otora_media_session_cache),
            ),
            frameworkTarget(
                MICROG,
                "MicroG (Morphe)",
                R.string.microg_mcs_heartbeat_detail,
                Option("microg_mcs_heartbeat", R.string.microg_mcs_heartbeat),
            ),
            Target(
                SYSTEMUI,
                "SystemUI (Secure Folder MicroG & DevCheck)",
                "",
                SecureFolderMicrogPolicy.RULE,
                R.string.secure_folder_microg_detail,
                listOf(
                    Option(SecureFolderMicrogPolicy.OPTION, R.string.secure_folder_microg_only),
                    Option(SecureFolderMicrogPolicy.DEVCHECK_OPTION, R.string.devcheck_bg_stop),
                ),
            ),
            frameworkTarget(
                THREADS,
                "Threads",
                R.string.barcelona_telemetry_alarms_detail,
                Option("barcelona_telemetry_alarms", R.string.barcelona_telemetry_alarms),
                "barcelona_bg_gpu_trim",
            ),
            frameworkTarget(
                INSTAGRAM,
                "Instagram",
                R.string.instagram_telemetry_alarms_detail,
                Option("instagram_telemetry_alarms", R.string.instagram_telemetry_alarms),
                "instagram_bg_gpu_trim",
            ),
            frameworkTarget(
                SHEALTH,
                "Samsung Health",
                R.string.shealth_background_alarms_detail,
                Option("shealth_background_alarms", R.string.shealth_background_alarms),
                "shealth_bg_gpu_trim",
            ),
            frameworkTarget(
                CHATGPT,
                "ChatGPT",
                R.string.chatgpt_background_guard_detail,
                Option("chatgpt_background_guard", R.string.chatgpt_background_guard),
                "chatgpt_bg_gpu_trim",
            ),
            frameworkTarget(
                SPEEDTEST,
                "Speedtest",
                R.string.speedtest_bg_reports_detail,
                Option("speedtest_bg_reports", R.string.speedtest_bg_reports),
                "speedtest_bg_gpu_trim",
            ),
            frameworkTarget(
                REDDIT,
                "Reddit",
                R.string.reddit_background_guard_detail,
                Option("reddit_background_guard", R.string.reddit_background_guard),
                "reddit_bg_gpu_trim",
            ),
            frameworkTarget(
                TWITTER,
                "X (Twitter)",
                R.string.twitter_bg_work_detail,
                Option("twitter_bg_work", R.string.twitter_bg_work),
                "twitter_bg_gpu_trim",
            ),
            frameworkTarget(
                YOUTUBE_MORPHE,
                "YouTube (Morphe)",
                R.string.youtube_morphe_bg_jobs_detail,
                Option("youtube_morphe_bg_jobs", R.string.youtube_morphe_bg_jobs),
                graphicsKey = "youtube_morphe_bg_gpu_trim",
            ),
            frameworkTarget(
                YOUTUBE,
                "YouTube",
                R.string.youtube_bg_jobs_detail,
                Option("youtube_bg_jobs", R.string.youtube_bg_jobs),
                graphicsKey = "youtube_bg_gpu_trim",
            ),
            graphicsTarget(GOOGLE_APP, "Google", "google_app_bg_gpu_trim"),
            graphicsTarget(SMARTCAPTURE, "Samsung Capture", "smartcapture_bg_gpu_trim"),
            graphicsTarget(SETTINGS, "Settings", "settings_bg_gpu_trim"),
            graphicsTarget(MACRODROID, "MacroDroid", "macrodroid_bg_gpu_trim"),
            graphicsTarget(SAMSUNG_EMAIL, "Samsung Email", "samsung_email_bg_gpu_trim"),
            graphicsTarget(ONEDRIVE, "OneDrive", "onedrive_bg_gpu_trim"),
            graphicsTarget(UGREEN, "UgreenConnect", "ugreen_bg_gpu_trim"),
            graphicsTarget(TELEGRAM, "Telegram", "telegram_bg_gpu_trim"),
            graphicsTarget(NATURE_REMO, "Nature Remo", "nature_remo_bg_gpu_trim"),
            graphicsTarget(GITHUB, "GitHub", "github_bg_gpu_trim"),
            graphicsTarget(GOOGLE_PHOTOS, "Google Photos", "google_photos_bg_gpu_trim"),
            graphicsTarget(MUSE, "Muse", "muse_bg_gpu_trim"),
            Target(
                WALLPAPER,
                "Multiple Picture Wallpaper",
                "76e0239e873aac356a9a6ec0191cefbfa18d4800787659ffd224fed2a98628e7",
                "wallpaper-gpu-trim-v1",
                R.string.wallpaper_detail,
                listOf(Option("wallpaper_trim", R.string.wallpaper_trim)),
            ),
            Target(
                LANDROP,
                "LANDrop",
                "0584d275bba139424710e7363a0466f985b3e520f418f39d97276392f30b95f9",
                "landrop-finished-engine-lock-v1",
                R.string.landrop_release_detail,
                listOf(Option("landrop_release", R.string.landrop_release)),
            ),
            Target(
                CONTINUITY,
                "Continuity Service",
                "34df0e7a9f1cf1892e45c056b4973cd81ccf148a4050d11aea4ac5a65f900a42",
                "continuity-complete-stop-batch-v1",
                R.string.continuity_cleanup_detail,
                listOf(Option("continuity_cleanup", R.string.continuity_cleanup)),
            ),
        )
    val optionKeys
        get() = all.flatMap { it.options }.map { it.key }.toSet() + "enabled"

    fun find(packageName: String) = all.singleOrNull { it.packageName == packageName }
}
