import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

plugins {
    id("com.android.application")
    id("com.diffplug.spotless")
}

android {
    namespace = "net.ryuya_dev.appbatterytools"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0"
    ndkVersion = "29.0.13113456"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    defaultConfig {
        applicationId = "net.ryuya_dev.appbatterytools"
        minSdk = 35
        targetSdk = 37
        versionCode = 71
        versionName = "0.9.30"
        ndk {
            // 実機 Galaxy (64bit arm64-v8a) 専用のため libdexkit.so 等の不要 ABI を確実に除外
            abiFilters += "arm64-v8a"
        }
        externalNativeBuild { cmake { abiFilters("arm64-v8a") } }
        testInstrumentationRunner = "net.ryuya_dev.appbatterytools.DiscoveryInstrumentation"
    }
    buildFeatures { buildConfig = true }
    androidResources {
        // 対応ロケール（10言語）のリソースのみ保持
        localeFilters +=
            listOf("en", "ja", "ko", "zh-rCN", "zh-rTW", "ru", "pt-rBR", "in", "tr", "es")
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            vcsInfo { include = false }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        jniLibs {
            // Xposed/Vector ロードおよび 16KiB アライメント維持のため非圧縮 STORED 配置を維持
            useLegacyPackaging = false
        }
        resources {
            // libxposed メタデータ (META-INF/xposed/**) と assets/** 以外の不要メタデータを除外
            excludes +=
                listOf(
                    "DebugProbesKt.bin",
                    "kotlin/**",
                    "META-INF/*.version",
                    "META-INF/androidx/**",
                    "META-INF/services/kotlinx.*",
                    "META-INF/LICENSE*",
                    "META-INF/NOTICE*",
                    "META-INF/DEPENDENCIES",
                    "META-INF/AL2.0",
                    "META-INF/LGPL2.1",
                    "META-INF/*.kotlin_module",
                    "kotlin-tooling-metadata.json",
                    "META-INF/com/android/build/gradle/app-metadata.properties",
                )
        }
    }
    lint { abortOnError = true }
}

dependencies {
    implementation("dev.ryuya.xposedkit:xposed-runtime-kit:0.2.2")
    implementation("org.luckypray:dexkit:2.3.1")
    implementation("io.github.libxposed:service:102.0.0")
    compileOnly("io.github.libxposed:api:102.0.0")
    implementation("com.google.android.material:material:1.14.0")
    testImplementation("io.github.libxposed:api:102.0.0")
    testImplementation("junit:junit:4.13.2")
}

spotless {
    kotlin {
        target("src/**/*.kt")
        ktfmt("0.65").kotlinlangStyle()
    }
    kotlinGradle {
        target("*.gradle.kts")
        ktfmt("0.65").kotlinlangStyle()
    }
}

tasks.register("writeRuntimeDependencyList") {
    doLast {
        val components =
            configurations
                .getByName("releaseRuntimeClasspath")
                .resolvedConfiguration
                .resolvedArtifacts
                .map { it.moduleVersion.id.toString() }
                .toSortedSet()
        val output = layout.buildDirectory.file("runtime-dependencies.txt").get().asFile
        output.parentFile.mkdirs()
        output.writeText(components.joinToString("\n") + "\n")
    }
}

/** 静的な非互換リスト、手元の APK、接続中の実機をビルドごとに照合する。 */
class ScopeSafety(
    scope: File,
    private val sdk: File,
    private val toolsVersion: String,
    private val logger: Logger,
) {
    private val suffix = if (File.separatorChar == '\\') ".exe" else ""
    private val packages =
        scope.readLines().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.toSet()

    init {
        val blocked =
            mapOf(
                "org.kustom.widget" to "PAIRIP",
                "flar2.devcheck" to "PAIRIP",
                "dev.raincord.app" to "LSPATCH",
            )
        val validPackage = Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")
        for (name in packages) {
            blocked[name]?.let { throw GradleException("scope.list: $name ($it) は対象外です") }
            if (!validPackage.matches(name)) throw GradleException("scope.list: 不正なパッケージ名 $name")
        }
        if (packages.isEmpty()) throw GradleException("scope.list が空です")
        logger.lifecycle("verifyScopeSafety: scope.list ${packages.size} 件")
    }

    // APK の本体や DEX を取り出さず、ZIP の目録だけで候補を絞る。
    private fun protectionIn(apk: File): String? {
        ZipFile(apk).use { archive ->
            val entries = archive.entries()
            while (entries.hasMoreElements()) {
                val name = entries.nextElement().name
                if (
                    name.endsWith("/libpairipcore.so", true) ||
                        name.equals("libpairipcore.so", true)
                )
                    return "PAIRIP"
                if (name.startsWith("assets/lspatch/", true)) return "LSPATCH"
            }
        }
        return null
    }

    // 応答しない端末が通常のビルドを止めないよう、出力を読みながら時間を制限する。
    private fun command(vararg args: String, input: File? = null): Pair<Int, String> {
        val builder = ProcessBuilder(*args).redirectErrorStream(true)
        if (input != null) builder.redirectInput(input)
        val process = builder.start()
        process.onExit().orTimeout(15, TimeUnit.SECONDS).exceptionally { process.destroyForcibly() }
        return try {
            val output = process.inputStream.bufferedReader().use { it.readText() }
            process.waitFor() to output.trim()
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    private fun packageFromPath(apk: File): String? {
        val stem = apk.nameWithoutExtension
        return packages.firstOrNull { name ->
            stem == name ||
                stem.startsWith("$name-") ||
                stem.startsWith("${name}_") ||
                apk.toPath().any { it.toString() == name }
        }
    }

    // 名前を変更した APK や分割 APK は、目録に該当項目があるときだけ実際のパッケージ名も照会する。
    private fun packageFromManifest(apk: File): String? {
        val aapt = File(sdk, "build-tools/$toolsVersion/aapt2$suffix")
        val (code, output) = command(aapt.path, "dump", "packagename", apk.path)
        return if (code == 0) output.lineSequence().lastOrNull() else null
    }

    fun checkLocal(workspace: File, extra: File?) {
        if (extra != null && !extra.isDirectory)
            throw GradleException("scopeApkDir が見つかりません: $extra")
        var scanned = 0
        for (root in listOfNotNull(extra, workspace).distinct()) {
            if (!root.isDirectory) continue
            Files.walk(root.toPath()).use { paths ->
                for (path in paths.iterator()) {
                    if (
                        !path.fileName.toString().endsWith(".apk", true) ||
                            !Files.isRegularFile(path)
                    )
                        continue
                    val apk = path.toFile()
                    val kind =
                        try {
                            protectionIn(apk)
                        } catch (error: IOException) {
                            if (root == extra || packageFromPath(apk) != null)
                                throw GradleException("APK を検査できません: $apk", error)
                            continue
                        }
                    scanned++
                    if (kind == null) continue
                    val name = packageFromPath(apk) ?: packageFromManifest(apk)
                    if (name in packages) throw GradleException("$name $apk $kind を検出しました")
                }
            }
        }
        logger.lifecycle("verifyScopeSafety: ローカル $scanned APK の目録を確認")
    }

    private val adb =
        File(sdk, "platform-tools/adb$suffix").takeIf { it.canExecute() }?.path ?: "adb"

    private fun devices(): List<String> {
        val (code, output) = command(adb, "devices")
        if (code != 0) return emptyList()
        val online = Regex("^(\\S+)\\s+device$")
        return output
            .lineSequence()
            .mapNotNull { online.matchEntire(it.trim())?.groupValues?.get(1) }
            .filterNot { it.startsWith("emulator-") }
            .toList()
    }

    private fun checkDevice(serial: String, script: File): String? {
        // パッケージ名は検証済み。端末にはスクリプトも APK も保存しない。
        val shell = "sh -s -- ${packages.joinToString(" ")}"
        val scan =
            "if command -v su >/dev/null && su -c 'test \"\$(id -u)\" = 0' </dev/null >/dev/null 2>&1; " +
                "then exec su -c '$shell'; else exec $shell; fi"
        val start = System.nanoTime()
        val (code, output) = command(adb, "-s", serial, "shell", "-T", scan, input = script)
        val elapsed = (System.nanoTime() - start) / 1_000_000
        val lines = output.lines()
        // 接続エラーと異なり、検出結果は終了コードや必須指定にかかわらず失敗とする。
        lines
            .firstOrNull { it.startsWith("BLOCK ") }
            ?.let {
                throw GradleException("$serial ${it.removePrefix("BLOCK ")} を検出しました")
            }
        val counts = lines.mapNotNull { Regex("OK (\\d+) (\\d+)").matchEntire(it)?.groupValues }
        if (code != 0 || counts.size != 2) return "$serial $output"
        val installed = counts.sumOf { it[1].toInt() }
        val apks = counts.sumOf { it[2].toInt() }
        logger.lifecycle(
            "verifyScopeSafety: $serial $installed/${packages.size} 件 $apks APK (${elapsed} ms)",
        )
        return null
    }

    fun checkDevices(script: File, required: Boolean) {
        val devices =
            try {
                devices()
            } catch (_: IOException) {
                emptyList()
            }
        val checks = devices.map { serial ->
            CompletableFuture.supplyAsync {
                try {
                    checkDevice(serial, script)
                } catch (error: IOException) {
                    "$serial ${error.message}"
                }
            }
        }
        val failures =
            if (checks.isEmpty()) listOf("adb が利用できないか、オンラインの実機がありません")
            else checks.mapNotNull { it.join() }
        if (failures.isEmpty()) return
        val warning = "verifyScopeSafety: 実機検査未完了 (${failures.joinToString()})"
        if (required) throw GradleException(warning)
        logger.warn(warning)
    }
}

val verifyScopeSafety =
    tasks.register("verifyScopeSafety") {
        group = "verification"
        description = "Vector の対象アプリに Pairip / LSPatch が含まれていないことを確認します。"
        val scope = file("src/main/resources/META-INF/xposed/scope.list")
        val script = rootProject.file("tools/verify_device_scope.sh")
        val workspace = rootProject.file("../.workspace")
        val extra = providers.gradleProperty("scopeApkDir").orNull?.let { rootProject.file(it) }
        val skip = providers.gradleProperty("skipDeviceScopeCheck").orNull.toBoolean()
        val required = providers.gradleProperty("requireDeviceScopeCheck").orNull.toBoolean()
        val sdk = androidComponents.sdkComponents.sdkDirectory
        val toolsVersion = android.buildToolsVersion
        // 実機やローカル APK の状態は毎回変わり得るため、前回の結果は再利用しない。
        doLast {
            val safety = ScopeSafety(scope, sdk.get().asFile, toolsVersion, logger)
            if (skip && required)
                throw GradleException("skipDeviceScopeCheck と requireDeviceScopeCheck は併用できません")
            safety.checkLocal(workspace, extra)
            if (skip) logger.lifecycle("verifyScopeSafety: 指定により実機検査を省略")
            else safety.checkDevices(script, required)
        }
    }

tasks.named("preBuild") { dependsOn(verifyScopeSafety) }
