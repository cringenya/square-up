plugins {
    id("com.android.application")
    kotlin("plugin.compose")
}

val apiUrl = providers.gradleProperty("squareUpApiUrl").orElse("http://10.0.2.2:8080")

android {
    namespace = "squareup.mobile"
    compileSdk = 37
    buildFeatures { buildConfig = true }
    defaultConfig {
        applicationId = "ru.itmo.squareup"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
        val escapedApiUrl = apiUrl.get().replace("\\", "\\\\").replace("\"", "\\\"")
        buildConfigField("String", "SQUARE_UP_API_URL", "\"$escapedApiUrl\"")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    implementation(project(":composeApp"))
    implementation("androidx.activity:activity-compose:1.13.0")
}
