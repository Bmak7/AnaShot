plugins {
    id("com.android.application")
    kotlin("android")
}

val pilotKey = rootProject.file(".local/pilot.pub")
val productionKey = providers.gradleProperty("catalogPublicKey").orNull ?: file("catalog.pub").readText().trim()
val overrideUpdateUrl = providers.gradleProperty("appUpdateUrl").orNull
val overrideVersionCode = providers.gradleProperty("overrideVersionCode").orNull?.toIntOrNull()
val overrideVersionName = providers.gradleProperty("overrideVersionName").orNull
fun publicKeyLiteral(key: String): String {
    require(key.matches(Regex("[A-Za-z0-9+/=]*")))
    return "\"$key\""
}

android {
    namespace = "app.anashot"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.anashot"
        minSdk = 24
        targetSdk = 35
        versionCode = overrideVersionCode ?: 16
        versionName = overrideVersionName ?: "0.6.10"
        buildConfigField("String", "CATALOG", "\"https://github.com/Bmak7/AnaShot-Providers/releases/latest/download/providers.json\"")
        buildConfigField("String", "PUBLIC_KEY", publicKeyLiteral(productionKey))
        buildConfigField("boolean", "LAB", "false")
        buildConfigField("String", "APP_UPDATE_CHANNEL", "\"stable\"")
        buildConfigField("String", "APP_UPDATE_URL", "\"${overrideUpdateUrl ?: "https://github.com/Bmak7/AnaShot/releases/download/stable-channel/app-update.json"}\"")
        buildConfigField("String", "APP_UPDATE_MIRROR_URL", "\"${if (overrideUpdateUrl != null) "" else "https://raw.githubusercontent.com/Bmak7/AnaShot/main/release/stable-update.json"}\"")
        buildConfigField("boolean", "APP_UPDATE_ALLOW_LOCALHOST", (overrideUpdateUrl?.startsWith("http://127.0.0.1:") == true).toString())
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }
    buildTypes {
        create("pilot") {
            initWith(getByName("release"))
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".pilot"
            buildConfigField("String", "APP_UPDATE_CHANNEL", "\"pilot\"")
            buildConfigField("String", "APP_UPDATE_URL", "\"${overrideUpdateUrl ?: "https://github.com/Bmak7/AnaShot/releases/download/pilot-channel/app-update.json"}\"")
            buildConfigField("String", "APP_UPDATE_MIRROR_URL", "\"${if (overrideUpdateUrl != null) "" else "https://raw.githubusercontent.com/Bmak7/AnaShot/main/release/pilot-update.json"}\"")
        }
        create("lab") {
            initWith(getByName("release"))
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".lab"
            buildConfigField("String", "CATALOG", "\"http://127.0.0.1:18731/providers.json\"")
            buildConfigField("String", "PUBLIC_KEY", publicKeyLiteral(if (pilotKey.exists()) pilotKey.readText().trim() else ""))
            buildConfigField("boolean", "LAB", "true")
            buildConfigField("String", "APP_UPDATE_CHANNEL", "\"pilot\"")
            buildConfigField("String", "APP_UPDATE_URL", "\"http://127.0.0.1:18731/app-update.json\"")
            buildConfigField("String", "APP_UPDATE_MIRROR_URL", "\"\"")
            buildConfigField("boolean", "APP_UPDATE_ALLOW_LOCALHOST", "true")
        }
    }
    testOptions { unitTests.isReturnDefaultValues = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    doFirst { require(productionKey.isNotBlank()) { "Provide -PcatalogPublicKey=<base64 DER public key>" } }
}
tasks.matching { it.name == "preLabBuild" }.configureEach {
    doFirst { require(pilotKey.exists()) { "Run python3 tools/pilot.py key first" } }
}
dependencies {
    implementation("androidx.activity:activity-compose:1.9.1")
    implementation("androidx.compose.ui:ui:1.7.8")
    implementation("androidx.compose.foundation:foundation:1.7.8")
    implementation("androidx.compose.material3:material3:1.3.1")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.5.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.5.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation(project(":core"))
    implementation(project(":provider-api"))
    implementation("androidx.work:work-runtime:2.9.0")
}
