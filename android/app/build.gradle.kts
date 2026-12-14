plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    // Zrzuty @Preview bez telefonu — tylko na żądanie (patrz `screenshotTests` niżej).
    alias(libs.plugins.compose.screenshot) apply false
}

// Compose Preview Screenshot Testing (src/screenshotTest), włączane flagą — zwykłe zadania
// (assembleDebug, lintDebug, testDebugUnitTest) go nie widzą:
// ./gradlew -Pandroid.experimental.enableScreenshotTest=true :app:updateDebugScreenshotTest
// PNG trafiają do app/src/screenshotTestDebug/reference/ (nie są commitowane).
val screenshotTests = providers.gradleProperty("android.experimental.enableScreenshotTest")
    .map { it.toBoolean() }.getOrElse(false)
if (screenshotTests) apply(plugin = "com.android.compose.screenshot")

// Adres API: domyślnie lokalny backend przez `adb reverse tcp:8000 tcp:8000` (patrz README).
// Nadpisanie: ./gradlew assembleDebug -Pwatify.apiUrl=http://10.0.2.2:8000/
val debugApiUrl = providers.gradleProperty("watify.apiUrl").getOrElse("http://localhost:8000/")
val releaseApiUrl = providers.gradleProperty("watify.apiUrl.release").getOrElse("https://api.watify.invalid/")

android {
    namespace = "app.watify"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "app.watify"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
        // java.time (daty z API) na minSdk 24.
        isCoreLibraryDesugaringEnabled = true
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        // android.util.Log itp. w testach JVM zwracają wartości domyślne zamiast rzucać.
        unitTests.isReturnDefaultValues = true
    }
    if (screenshotTests) experimentalProperties["android.experimental.enableScreenshotTest"] = true

    lint {
        // Wygenerowany klient leży w osobnym module :api (bez lintu Androida).
        abortOnError = true
        checkDependencies = false
    }
}

dependencies {
    implementation(project(":api"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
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
        "screenshotTestImplementation"(libs.androidx.compose.ui.tooling)
    }
}
