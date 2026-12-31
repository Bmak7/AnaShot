import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm")
    id("org.jetbrains.compose")
}

kotlin { jvmToolchain(17) }

val productionKey = providers.gradleProperty("catalogPublicKey").orNull
    ?: rootProject.file("app/catalog.pub").readText().trim()

val generateDesktopConfig by tasks.registering {
    val outDir = layout.buildDirectory.dir("generated/source/desktopConfig")
    outputs.dir(outDir)
    doLast {
        val file = outDir.get().file("app/anashot/desktop/DesktopBuildConfig.kt").asFile
        file.parentFile.mkdirs()
        file.writeText(
            """
            package app.anashot.desktop

            internal object DesktopBuildConfig {
                const val VERSION_NAME = "0.6.16"
                const val VERSION_CODE = 20
                const val RUNTIME_VERSION = 1
                const val CATALOG_URL = "https://github.com/Bmak7/AnaShot-Providers/releases/latest/download/providers.json"
                const val APP_UPDATE_URL = "https://github.com/Bmak7/AnaShot/releases/download/desktop-channel/desktop-update.json"
                const val APP_UPDATE_MIRROR_URL = "https://raw.githubusercontent.com/Bmak7/AnaShot/main/release/desktop-update.json"
                const val PUBLIC_KEY = "$productionKey"
            }
            """.trimIndent() + "\n"
        )
    }
}

sourceSets.named("main") {
    kotlin.srcDir(generateDesktopConfig.map { it.outputs.files.singleFile })
}

dependencies {
    implementation(project(":core"))
    implementation(project(":provider-api"))

    implementation(compose.desktop.currentOs)
    implementation(compose.material3)

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.json:json:20240303")
    implementation("net.java.dev.jna:jna:5.14.0")

    testImplementation("junit:junit:4.13.2")
}

val desktopJvmArgs = listOf(
    "-Xms64m",
    "-Xmx384m",
    "-XX:+UseG1GC",
    "-XX:MaxGCPauseMillis=50",
    "-XX:+UseStringDeduplication"
)

tasks.withType<JavaExec>().configureEach {
    jvmArgs(desktopJvmArgs)
    val winRes = project.layout.projectDirectory.dir("resources/windows-x64").asFile
    if (winRes.isDirectory) {
        systemProperty("anashot.native.dir", winRes.absolutePath)
    }
    val provRes = project.layout.projectDirectory.dir("resources/providers").asFile
    if (provRes.isDirectory) {
        systemProperty("anashot.local.providers.dir", provRes.absolutePath)
    }
}

tasks.withType<Test>().configureEach {
    val winRes = project.layout.projectDirectory.dir("resources/windows-x64").asFile
    if (winRes.isDirectory) {
        systemProperty("anashot.native.dir", winRes.absolutePath)
    }
    val provRes = project.layout.projectDirectory.dir("resources/providers").asFile
    if (provRes.isDirectory) {
        systemProperty("anashot.local.providers.dir", provRes.absolutePath)
    }
}

compose.desktop {
    application {
        mainClass = "app.anashot.desktop.PatchBootstrap"
        jvmArgs += desktopJvmArgs

        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Msi)
            packageName = "AnaShot"
            packageVersion = "0.6.16"
            description = "AnaShot Live Football & TV Channels"
            vendor = "AnaShot"
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))

            modules(
                "java.instrument",
                "java.logging",
                "java.naming",
                "java.net.http",
                "java.xml",
                "jdk.crypto.ec",
                "jdk.unsupported"
            )

            windows {
                iconFile.set(project.file("src/main/resources/icons/anashot.ico"))
                menu = true
                menuGroup = "AnaShot"
                shortcut = true
                dirChooser = true
                perUserInstall = false
                upgradeUuid = "c7d419f2-8c6a-4a51-9b3e-6f12e84a9021"
            }
        }
    }
}
