import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Dedicated production release keystore (credentials loaded from gitignored keystore.properties or CI env vars)
val keystoreProps = Properties().apply {
    val propsFile = File(rootDir, "keystore.properties")
    if (propsFile.exists()) {
        propsFile.inputStream().use { load(it) }
    }
}
val releaseKeystorePath = System.getenv("ANDROID_KEYSTORE_PATH")?.trim()?.takeIf { it.isNotEmpty() }
    ?: keystoreProps.getProperty("storeFile")?.trim().orEmpty()
val releaseKeystoreFile = if (releaseKeystorePath.isNotEmpty()) {
    val candidate = File(releaseKeystorePath)
    if (candidate.isAbsolute) candidate else File(rootDir, releaseKeystorePath)
} else null
val releaseStorePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")?.trim()?.takeIf { it.isNotEmpty() }
    ?: keystoreProps.getProperty("storePassword")?.trim().orEmpty()
val releaseKeyAlias = System.getenv("ANDROID_KEY_ALIAS")?.trim()?.takeIf { it.isNotEmpty() }
    ?: keystoreProps.getProperty("keyAlias")?.trim().orEmpty()
val releaseKeyPassword = System.getenv("ANDROID_KEY_PASSWORD")?.trim()?.takeIf { it.isNotEmpty() }
    ?: keystoreProps.getProperty("keyPassword")?.trim().orEmpty()
val hasReleaseSigning = releaseKeystoreFile != null &&
    releaseKeystoreFile.exists() &&
    releaseStorePassword.isNotEmpty() &&
    releaseKeyAlias.isNotEmpty() &&
    releaseKeyPassword.isNotEmpty()

if (providers.gradleProperty("requireReleaseSigning").orNull == "true" && !hasReleaseSigning) {
    error("Release signing credentials are missing or the keystore cannot be found. Set ANDROID_KEYSTORE_BASE64/ANDROID_KEYSTORE_PATH, ANDROID_KEYSTORE_PASSWORD, ANDROID_KEY_ALIAS, and ANDROID_KEY_PASSWORD.")
}

gradle.taskGraph.whenReady {
    val buildingRelease = allTasks.any { it.project == project && it.name.contains("Release") }
    if (buildingRelease && !hasReleaseSigning) {
        error(
            "Release APK signing credentials are missing. Provide ANDROID_KEYSTORE_PATH (or ANDROID_KEYSTORE_BASE64 decoded in CI), " +
                "ANDROID_KEYSTORE_PASSWORD, ANDROID_KEY_ALIAS, and ANDROID_KEY_PASSWORD (or android/keystore.properties).",
        )
    }
}

fun readBuildEnvValue(key: String): String {
    System.getenv(key)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    val candidates = listOf(
        File(rootDir.parentFile, ".env"),
        File(rootDir, "local.properties"),
    )
    for (file in candidates) {
        if (!file.exists()) continue
        file.readLines().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
            val idx = trimmed.indexOf('=')
            if (idx > 0 && trimmed.substring(0, idx).trim() == key) {
                return trimmed.substring(idx + 1).trim().trim('"', '\'')
            }
        }
    }
    return ""
}

fun escapeBuildConfig(raw: String): String =
    raw.replace("\\", "\\\\").replace("\"", "\\\"")

val googleOAuthClientId = readBuildEnvValue("PLICO_GOOGLE_CLIENT_ID")
val googleOAuthClientSecret = readBuildEnvValue("PLICO_GOOGLE_CLIENT_SECRET")

val appVersionName = providers.gradleProperty("appVersion").orElse("1.0.12").get()
val appVersionCode = providers.gradleProperty("versionCode").orElse("1000012").get().toInt()

android {
    namespace = "com.plico.app"
    compileSdk = 36
    ndkVersion = "27.2.12479018"
    defaultConfig {
        applicationId = "com.plico.app"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
        buildConfigField("String", "PLICO_GOOGLE_CLIENT_ID", "\"${escapeBuildConfig(googleOAuthClientId)}\"")
        buildConfigField("String", "PLICO_GOOGLE_CLIENT_SECRET", "\"${escapeBuildConfig(googleOAuthClientSecret)}\"")
    }
    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }
    buildTypes {
        debug {
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            isDebuggable = false
            isMinifyEnabled = false
            isShrinkResources = false
            ndk { abiFilters += listOf("arm64-v8a") }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/richEditorAssets"))
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.03.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3:1.5.0-alpha04")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("androidx.browser:browser:1.8.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("net.i2p.crypto:eddsa:0.3.0")
}

val desktopProject = rootDir.parentFile.resolve("desktop")
val buildRichEditor = tasks.register<Exec>("buildRichEditor") {
    workingDir(desktopProject)
    if (System.getProperty("os.name").startsWith("Windows")) {
        commandLine("cmd", "/c", "npm.cmd", "run", "build")
    } else {
        commandLine("npm", "run", "build")
    }
    inputs.dir(desktopProject.resolve("src"))
    inputs.files(desktopProject.resolve("package.json"), desktopProject.resolve("package-lock.json"),
        desktopProject.resolve("vite.config.ts"), desktopProject.resolve("tsconfig.json"),
        desktopProject.resolve("editor.html"), desktopProject.resolve("index.html"))
    outputs.dir(desktopProject.resolve("dist"))
}
val prepareEditorAssets = tasks.register<Sync>("prepareEditorAssets") {
    dependsOn(buildRichEditor)
    from(desktopProject.resolve("dist")) {
        include("editor.html", "assets/**")
    }
    into(layout.buildDirectory.dir("generated/richEditorAssets/plico-editor"))
}
tasks.named("preBuild") { dependsOn(prepareEditorAssets) }
