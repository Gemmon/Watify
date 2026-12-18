plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    // Pictures of @Preview without a device, only on request (see `screenshotTests` below).
    alias(libs.plugins.compose.screenshot) apply false
}

// Compose Preview Screenshot Testing (src/screenshotTest). Usual tasks do not see it:
// ./gradlew -Pandroid.experimental.enableScreenshotTest=true :app:updateDebugScreenshotTest
// The PNGs land in app/src/screenshotTestDebug/reference/ and are not committed.
val screenshotTests = providers.gradleProperty("android.experimental.enableScreenshotTest")
    .map { it.toBoolean() }.getOrElse(false)
if (screenshotTests) apply(plugin = "com.android.compose.screenshot")

// The API: a debug build talks to the local stack through `adb reverse` (see README), a release build
// to the deployed one. To point a debug build there too:
// ./gradlew installDebug -Pwatify.apiUrl=https://watify.pages.dev/api/
val debugApiUrl = providers.gradleProperty("watify.apiUrl").getOrElse("http://localhost:8000/")
val releaseApiUrl = providers.gradleProperty("watify.apiUrl.release").getOrElse("https://watify.pages.dev/api/")
// The web app: shared playlist links point there, and the app opens them (D-087).
val webUrl = providers.gradleProperty("watify.webUrl").getOrElse("https://watify.pages.dev")

android {
    namespace = "app.watify"
    compileSdk {
        version = release(37)
    }

    androidResources {
        generateLocaleConfig = true
    }

    defaultConfig {
        applicationId = "app.watify"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "WEB_BASE_URL", "\"$webUrl\"")
        manifestPlaceholders["webHost"] = webUrl.substringAfter("://").substringBefore("/").substringBefore(":")
    }

    buildTypes {
        debug {
            buildConfigField("String", "API_BASE_URL", "\"$debugApiUrl\"")
        }
        release {
            buildConfigField("String", "API_BASE_URL", "\"$releaseApiUrl\"")
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
        // java.time with the newest rules on older devices.
        isCoreLibraryDesugaringEnabled = true
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        // android.util.Log and the like return defaults in JVM tests instead of throwing.
        unitTests.isReturnDefaultValues = true
        // For the tests against a running API (package app.watify.live, see README).
        unitTests.all { test ->
            // Numbers and dates follow the system language (D-091); the tests expect English on every machine.
            listOf("user.language", "user.language.format").forEach { test.systemProperty(it, "en") }
            listOf("user.country", "user.country.format").forEach { test.systemProperty(it, "US") }
            listOf("watify.live", "watify.live.container").forEach { name ->
                providers.gradleProperty(name).orNull?.let { test.systemProperty(name, it) }
            }
        }
    }
    if (screenshotTests) experimentalProperties["android.experimental.enableScreenshotTest"] = true

    lint {
        // The generated client is in :api, a plain JVM module without Android lint.
        abortOnError = true
        checkDependencies = false
    }
}

dependencies {
    implementation(project(":api"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.datasource.okhttp)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.datasource)
    implementation(libs.androidx.media3.database)
    implementation(libs.androidx.work.runtime)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.reorderable)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.okhttp.mockwebserver)

    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)

    if (screenshotTests) {
        "screenshotTestImplementation"(libs.screenshot.validation.api)
        // Runs the view models of whole-screen previews at once.
        "screenshotTestImplementation"(libs.kotlinx.coroutines.test)
        "screenshotTestImplementation"(libs.androidx.compose.ui.tooling)
    }
}
