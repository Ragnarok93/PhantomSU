@file:Suppress("UnstableApiUsage")

import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Keep this module's output under the repository-root build/ directory.
layout.buildDirectory.set(rootProject.layout.buildDirectory.dir("app"))

val appName = "PhantomSU"
val appVersionName = "0.1"

val gitVersionCode = runCatching {
    providers.exec {
        commandLine("git", "rev-list", "--count", "HEAD")
    }.standardOutput.asText.get().trim().toInt()
}.getOrElse {
    logger.warn("git rev-list failed (${it.message}); versionCode falls back to 1")
    1
}

val srmVersion = runCatching {
    Regex("""#define\s+SRM_VERSION\s+"([^"]+)"""").find(rootProject.file("srm/src/srm.h").readText())?.groupValues?.get(1)
}.getOrNull() ?: "0.0.0"

val srmHarnessAssetsDir = layout.buildDirectory.dir("generated/srmHarnessAssets")
val prepareSrmHarnessAssets = tasks.register("prepareSrmHarnessAssets") {
    description = "Stage packaged SRM harness artifacts and a version/hash manifest."
    val outDir = srmHarnessAssetsDir.get().asFile.resolve("srm")
    val prebuilt = rootProject.file("srm/prebuilt/android")
    val tools = rootProject.file("srm/tools")
    val checksumsFile = File(prebuilt, "SHA256SUMS")
    val binaries = listOf("srmd", "srm", "ksud", "su", "bpf_diag", "libjailbreak.so", "libexecshim.so", "libexecshim32.so", "busybox")
    val scripts = listOf("gateway.sh", "boot_hook.sh", "module_install.sh")
    val version = srmVersion
    val managerVersion = appVersionName
    val code = gitVersionCode
    inputs.property("srmVersion", version)
    inputs.property("managerVersion", managerVersion)
    inputs.property("managerVersionCode", code)
    inputs.files(binaries.map { File(prebuilt, it) } + scripts.map { File(tools, it) })
    inputs.file(checksumsFile)
    outputs.dir(srmHarnessAssetsDir)
    doLast {
        check(checksumsFile.isFile) { "missing checked-in SRM checksum manifest: ${checksumsFile.absolutePath}" }
        val checksumLines = checksumsFile.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        val expected = LinkedHashMap<String, String>()
        for (line in checksumLines) {
            val parts = line.split(Regex("\\s+"), limit = 2)
            check(parts.size == 2 && parts[0].matches(Regex("[0-9a-fA-F]{64}"))) {
                "malformed line in srm/prebuilt/android/SHA256SUMS: $line"
            }
            val name = parts[1].removePrefix("*").trim()
            check(expected.put(name, parts[0].lowercase(Locale.ROOT)) == null) {
                "duplicate entry for $name in srm/prebuilt/android/SHA256SUMS"
            }
        }
        check(expected.keys == binaries.toSet()) {
            "srm/prebuilt/android/SHA256SUMS must list exactly the packaged SRM binaries; " +
                "missing=${binaries.filterNot { it in expected }} extra=${expected.keys.filterNot { it in binaries }}"
        }
        for (name in binaries) {
            val file = File(prebuilt, name)
            check(file.isFile) { "missing SRM prebuilt binary: ${file.absolutePath}" }
            val actual = MessageDigest.getInstance("SHA-256")
                .digest(file.readBytes())
                .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
            check(actual == expected[name]) {
                "SRM prebuilt $name does not match srm/prebuilt/android/SHA256SUMS " +
                    "(expected ${expected[name]}, got $actual)"
            }
        }
        outDir.deleteRecursively()
        outDir.mkdirs()
        val names = binaries + scripts
        val lines = mutableListOf(
            "format=1",
            "srm_version=$version",
            "manager_version=$managerVersion",
            "manager_version_code=$code",
        )
        for (name in names) {
            val src = if (name in binaries) File(prebuilt, name) else File(tools, name)
            check(src.isFile) { "missing SRM harness artifact: ${src.absolutePath}" }
            val dest = File(outDir, name)
            if (name in scripts) {
                // Android's /system/bin/sh rejects CRLF scripts; always package LF.
                dest.writeText(src.readText().replace("\r\n", "\n").replace('\r', '\n'))
            } else {
                src.copyTo(dest, overwrite = true)
            }
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(dest.readBytes())
                .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
            lines += "$name=$digest"
        }
        lines += "files=${names.joinToString(",")}"
        File(outDir, "manifest.txt").writeText(lines.joinToString("\n", postfix = "\n"))
    }
}

val signingProperties = Properties()
runCatching { signingProperties.load(project.rootProject.file("local.properties").inputStream()) }
val signingKeystorePath = (signingProperties.getProperty("KEYSTORE_PATH") ?: System.getenv("KEYSTORE_PATH"))?.trim()?.takeIf { it.isNotEmpty() }
val signingKeystorePwd = signingProperties.getProperty("KEYSTORE_PASS") ?: System.getenv("KEYSTORE_PASS")
val signingAlias = signingProperties.getProperty("KEY_ALIAS") ?: System.getenv("KEY_ALIAS")
val signingPwd = signingProperties.getProperty("KEY_PASSWORD") ?: System.getenv("KEY_PASSWORD")
val signingKeystoreFile = signingKeystorePath?.let(::file)?.takeIf { it.isFile && it.length() > 0L }
val releaseSigningReady = signingKeystoreFile != null &&
    !signingKeystorePwd.isNullOrBlank() && !signingAlias.isNullOrBlank() && !signingPwd.isNullOrBlank()
val allowDebugSignedRelease = providers.gradleProperty("allowDebugSignedRelease")
    .orNull?.toBooleanStrictOrNull() == true

val buildInfoSrc = layout.buildDirectory.dir("generated/source/buildInfo")

val generateBuildInfo = tasks.register("generateBuildInfo") {
    description = "generateBuildInfo"
    val outputDirectory = buildInfoSrc
    outputs.dir(outputDirectory)
    // Always rewrite so the debug UI shows the timestamp of the installed build.
    outputs.upToDateWhen { false }
    doLast {
        val directory = outputDirectory.get().asFile.resolve("com/ghostlock/app")
        directory.mkdirs()
        // CPP-BUILD-02: this task is the only writer of the directory, so any
        // other file is a stale duplicate that must not reach the Kotlin build.
        directory.listFiles()?.forEach { stale -> if (stale.isFile) stale.delete() }
        val timeMillis = System.currentTimeMillis()
        val label = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
            .format(Date(timeMillis))
        directory.resolve("BuildInfo.kt").writeText(
            buildString {
                appendLine("package com.ghostlock.app")
                appendLine()
                appendLine("/** Generated per build; shown only by debug builds. */")
                appendLine("object BuildInfo {")
                appendLine("    const val BUILD_TIME_EPOCH_MILLIS: Long = ${timeMillis}L")
                appendLine("    const val BUILD_TIME_LABEL: String = \"$label\"")
                appendLine("}")
            },
        )
    }
}

android {
    namespace = "com.ghostlock.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    defaultConfig {
        applicationId = "com.phantomsu.app"
        /* Reverted to the original targets. A target of 28 did let the app
         * execute the staged payload (untrusted_app_27), but the next stage is
         * perf_event_open, which SELinux denies to every app domain on this
         * firmware (errno=13), so the headless payload cannot run as an app at
         * all. The low target bought nothing. */
        minSdk = 31
        targetSdk = 37
        versionCode = gitVersionCode
        versionName = appVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    androidResources {
        localeFilters += listOf("en", "zh")
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
    sourceSets {
        named("main") {
            kotlin.directories.add(buildInfoSrc.get().asFile.absolutePath)
            assets.srcDir(srmHarnessAssetsDir.get().asFile.absolutePath)
        }
    }
    // Production release builds must use release signing. Non-production CI test
    // builds can opt in explicitly with -PallowDebugSignedRelease=true; a missing
    // key can never silently fall back to debug signing.
    if (releaseSigningReady) {
        signingConfigs {
            create("release") {
                storeFile = signingKeystoreFile
                storePassword = signingKeystorePwd
                keyAlias = signingAlias
                keyPassword = signingPwd
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }
    buildTypes {
        release {
            optimization.enable = true
            vcsInfo.include = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = when {
                releaseSigningReady -> signingConfigs.getByName("release")
                allowDebugSignedRelease -> signingConfigs.getByName("debug")
                else -> null
            }
        }
        debug {
            // Debug installs always use the debug key so they cannot replace a
            // production-signed release install by accident.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    buildFeatures {
        buildConfig = true
        aidl = true
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    // The native exploit runtime is deliberately shipped only for arm64.
    lint {
        disable += "ChromeOsAbiSupport"
    }
    packaging {
        jniLibs {
            useLegacyPackaging = true
            excludes += "lib/*/libandroidx.graphics.path.so"
        }
        dex {
            useLegacyPackaging = true
        }
    }
    splits {
        abi {
            isEnable = true
            isUniversalApk = false
            reset()
            include("arm64-v8a")
        }
    }
}

androidComponents {
    onVariants(selector().withBuildType("release")) {
        it.packaging.resources.excludes
            .add("**")
    }
}

val validateReleaseSigning = tasks.register("validateReleaseSigning") {
    description = "Reject release packaging unless release signing is configured."
    val signingReady = releaseSigningReady
    val allowDebug = allowDebugSignedRelease
    doLast {
        if (!signingReady && !allowDebug) {
            throw org.gradle.api.GradleException(
                "Release signing is not configured. Set KEYSTORE_PATH, KEYSTORE_PASS, " +
                    "KEY_ALIAS and KEY_PASSWORD for a production release, or pass " +
                    "-PallowDebugSignedRelease=true for a non-production test build.",
            )
        }
        if (!signingReady && allowDebug) {
            logger.warn("Building a temporary debug-signed release APK; this is not a production artifact.")
        }
    }
}

val signingGuardedReleaseTasks = setOf(
    "assembleRelease", "bundleRelease", "packageRelease",
    "packageReleaseBundle", "packageReleaseUniversalApk",
)
tasks.matching { it.name in signingGuardedReleaseTasks }.configureEach {
    dependsOn(validateReleaseSigning)
}

base {
    archivesName.set("$appName-v$appVersionName($gitVersionCode)")
}

kotlin {
    jvmToolchain(21)
}

// The exporter-agreement test compares against the freshly exported .bin set.
tasks.withType<Test>().configureEach {
    dependsOn(":profile-core:exportKernelProfiles")
}

tasks.named("preBuild") {
    dependsOn(generateBuildInfo)
}

/* The packaged SRM harness assets only need pinned prebuilt artifacts, so this
 * stays off preBuild and never requires the NDK for JVM unit tests. */
tasks.matching { task ->
    task.name.startsWith("merge") && task.name.endsWith("Assets")
}.configureEach {
    dependsOn(prepareSrmHarnessAssets)
}

/* Lint reads the generated SRM asset directory too; declare the dependency so
 * Gradle task validation does not report an implicit input dependency. */
tasks.matching { task ->
    task.name.startsWith("lint") ||
        (task.name.startsWith("generate") &&
            (task.name.endsWith("LintReportModel") || task.name.endsWith("LintVitalReportModel")))
}.configureEach {
    dependsOn(prepareSrmHarnessAssets)
}

/* The arm64 native payload is only needed by the tasks that merge/package the
 * APK/AAB. Keeping it off preBuild means pure JVM unit tests
 * (:app:testDebugUnitTest) no longer build the native binaries, so a developer
 * machine without the NDK / aarch64 Rust target can still run them. */
tasks.matching { task ->
    (task.name.startsWith("merge") && task.name.endsWith("JniLibFolders")) ||
        (task.name.startsWith("merge") && task.name.endsWith("NativeLibs"))
}.configureEach {
    dependsOn(rootProject.tasks.named("prepareGhostlockJniLibs"))
    dependsOn(rootProject.tasks.named("prepareGhostlockExtractJniLibs"))
    dependsOn(rootProject.tasks.named("verifyS20Payload"))
}

dependencies {
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.foundation:foundation:1.12.1")
    implementation("androidx.compose.runtime:runtime-saveable:1.12.1")
    implementation("androidx.compose.material3:material3:1.3.2")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("com.typesafe:config:1.4.9")
    implementation("org.apache.commons:commons-compress:1.28.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("top.yukonga.miuix.kmp:miuix-ui:0.9.4") {
        exclude(group = "androidx.compose.material3", module = "material3")
    }
    implementation("top.yukonga.miuix.kmp:miuix-nav:0.9.4") {
        exclude(group = "androidx.compose.material3", module = "material3")
    }
    implementation("top.yukonga.miuix.kmp:miuix-icons:0.9.4") {
        exclude(group = "androidx.compose.material3", module = "material3")
    }
    implementation("top.yukonga.miuix.kmp:miuix-preference:0.9.4") {
        exclude(group = "androidx.compose.material3", module = "material3")
    }
    implementation(project(":profile-core"))

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation("androidx.compose.ui:ui-test-junit4:1.12.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:1.12.1")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.12.1")
}

/* Miuix currently requests a newer prerelease Material 3. Keep the unified
 * APK on the stable 1.3.2 artifact already used by the integrated manager. */
configurations.configureEach {
    resolutionStrategy.force("androidx.compose.material3:material3:1.3.2")
}
