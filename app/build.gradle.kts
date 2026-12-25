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
        versionCode = 53
        versionName = "0.9.14"
        ndk {
            // 実機 Galaxy (64bit arm64-v8a) 専用のため libdexkit.so 等の不要 ABI を確実に除外
            abiFilters += "arm64-v8a"
        }
        externalNativeBuild { cmake { abiFilters("arm64-v8a") } }
        testInstrumentationRunner = "net.ryuya_dev.appbatterytools.DiscoveryInstrumentation"
    }
    buildFeatures { buildConfig = true }
    androidResources {
        // 自アプリが提供するロケール（デフォルト英語・日本語）のみ保持
        localeFilters += listOf("en", "ja")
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
    implementation("dev.ryuya.xposedkit:xposed-runtime-kit:0.2.1")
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
