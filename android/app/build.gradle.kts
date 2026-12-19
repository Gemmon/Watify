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

// The version (D-096): a release takes both from its tag android-vX.Y.Z through
// scripts/version-from-tag.sh, e.g. -Pwatify.versionCode=10203 -Pwatify.versionName=1.2.3.
// Without them a build is 1 and "1.0", older than every release, so it is offered the update.
val versionCodeProperty = providers.gradleProperty("watify.versionCode").orNull
val versionNameProperty = providers.gradleProperty("watify.versionName").orNull
if ((versionCodeProperty == null) != (versionNameProperty == null)) {
    throw GradleException("Set both watify.versionCode and watify.versionName, or neither.")
}
val appVersionCode = versionCodeProperty?.let { code ->
    // The same rule as scripts/version-from-tag.sh, so a hand-typed pair cannot disagree.
    val parts = Regex("""(0|[1-9]\d{0,5})\.(0|[1-9]\d?)\.(0|[1-9]\d?)""").matchEntire(versionNameProperty!!)
        ?.destructured?.toList()?.map(String::toInt)
        ?: throw GradleException(
            "watify.versionName must be X.Y.Z (whole numbers, Y and Z below 100), not \"$versionNameProperty\".",
        )
    val expected = parts[0] * 10000 + parts[1] * 100 + parts[2]
    if (code != expected.toString() || expected !in 2..2_100_000_000) {
        throw GradleException(
            "watify.versionCode \"$code\" does not fit watify.versionName $versionNameProperty: " +
                "expected $expected, from 2 to 2100000000. Use scripts/version-from-tag.sh.",
        )
    }
    expected
} ?: 1
val appVersionName = versionNameProperty ?: "1.0"

// Release signing (D-096): only when all four variables are set, as in the release workflow; with
// none the release APK stays unsigned, so CI and local builds need no key. Names only, never values.
val releaseSigningVariables = listOf(
    "ANDROID_RELEASE_KEYSTORE_FILE",
    "ANDROID_RELEASE_KEYSTORE_PASSWORD",
    "ANDROID_RELEASE_KEY_ALIAS",
    "ANDROID_RELEASE_KEY_PASSWORD",
).associateWith { name -> providers.environmentVariable(name).orNull?.takeIf(String::isNotEmpty) }
val releaseSigning = releaseSigningVariables.takeIf { variables -> variables.values.any { it != null } }
    ?.mapValues { (name, value) ->
        value ?: throw GradleException(
            "Release signing needs all four of ${releaseSigningVariables.keys.joinToString()}; $name is not set.",
        )
    }
val releaseKeystore = releaseSigning?.let { file(it.getValue("ANDROID_RELEASE_KEYSTORE_FILE")) }
if (releaseKeystore != null && !releaseKeystore.isFile) {
    throw GradleException("ANDROID_RELEASE_KEYSTORE_FILE names no file: $releaseKeystore")
}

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
        versionCode = appVersionCode
        versionName = appVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "WEB_BASE_URL", "\"$webUrl\"")
        manifestPlaceholders["webHost"] = webUrl.substringAfter("://").substringBefore("/").substringBefore(":")
    }

    signingConfigs {
        if (releaseSigning != null) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = releaseSigning.getValue("ANDROID_RELEASE_KEYSTORE_PASSWORD")
                keyAlias = releaseSigning.getValue("ANDROID_RELEASE_KEY_ALIAS")
                keyPassword = releaseSigning.getValue("ANDROID_RELEASE_KEY_PASSWORD")
                // APK signature schemes v2 and v3, AGP's defaults with minSdk 26; v1 is not needed.
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("String", "API_BASE_URL", "\"$debugApiUrl\"")
        }
        release {
            buildConfigField("String", "API_BASE_URL", "\"$releaseApiUrl\"")
            signingConfig = signingConfigs.findByName("release")
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
            proguardFiles("proguard-rules.pro")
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
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)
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
