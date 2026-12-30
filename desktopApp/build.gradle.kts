import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose)
}

kotlin {
    jvmToolchain(21)
    // The screens are shared with the Android app: one UI codebase compiled for both platforms.
    sourceSets["main"].kotlin.srcDir("../ui/src/main/kotlin")
    // On-device OCR models, checked against pinned SHA-256 sums when loaded.
    sourceSets["main"].resources.srcDir("../ocr")
    sourceSets["main"].resources.srcDir("../brands")
    sourceSets["main"].resources.srcDir("../fonts")
}

dependencies {
    implementation(project(":core"))
    implementation(libs.zxing.core)
    implementation(libs.jna)
    implementation(libs.onnxruntime)
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.coroutines.swing)

    testImplementation(platform("org.junit:junit-bom:${libs.versions.junit.get()}"))
    testImplementation(libs.junit.jupiter)
    testImplementation(kotlin("test"))
    @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
    testImplementation(compose.uiTest)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.test {
    // Tests that drive a real mouse on a real desktop run on their own (WRITE_INTERACTIVE=1), so CI can report them
    // without letting a quirk of its virtual desktop stop a build from being published.
    useJUnitPlatform { if (System.getenv("WRITE_INTERACTIVE") == "1") includeTags("interactive") else excludeTags("interactive") }
    maxHeapSize = "2g"
    testLogging { events("passed", "skipped", "failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

compose.desktop {
    application {
        mainClass = "app.write.desktop.MainKt"
        jvmArgs += listOf("-Xmx1g")
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Deb)
            packageName = "Write"
            packageVersion = "1.7.1"
            description = "Private notes, kept on your devices."
            vendor = "Write contributors"
            licenseFile.set(rootProject.file("LICENSE"))
            // Only the JDK modules Write needs: a smaller runtime with less attack surface.
            modules("java.base", "java.desktop", "java.logging", "jdk.unsupported", "jdk.crypto.ec")
            linux { iconFile.set(project.file("icon.png")) }
            windows {
                iconFile.set(project.file("write.ico"))
                shortcut = true
                // No folder page: upgrades install straight over the previous version (same upgradeUuid below).
                dirChooser = false
                menuGroup = "Write"
                perUserInstall = true
                upgradeUuid = "6f1c0a52-3b7e-4d0e-9a52-8a3a3e0b9c11"
            }
        }
    }
}

// Resolves the Windows and Linux runtime libraries too, so gradle/verification-metadata.xml pins their checksums
// even when the metadata is generated on a different OS than the one building the release.
val allDesktopPlatforms: Configuration by configurations.creating
dependencies {
    allDesktopPlatforms(compose.desktop.windows_x64)
    allDesktopPlatforms(compose.desktop.linux_x64)
    // Native Skia runtimes: Gradle picks one per OS at build time, so list both to pin their checksums here.
    allDesktopPlatforms("org.jetbrains.skiko:skiko-awt-runtime-windows-x64:0.144.6")
    allDesktopPlatforms("org.jetbrains.skiko:skiko-awt-runtime-linux-x64:0.144.6")
}
tasks.register("resolveAllPlatforms") { doLast { allDesktopPlatforms.resolve() } }
