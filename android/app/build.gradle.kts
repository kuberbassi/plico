plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.plico.app"
    compileSdk = 36
    ndkVersion = "27.2.12479018"
    defaultConfig {
        applicationId = "com.plico.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "0.1.1"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/richEditorAssets"))
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.03.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3:1.5.0-alpha04")
    implementation("dev.chrisbanes.haze:haze:1.7.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("com.google.android.gms:play-services-auth:22.0.0")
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
