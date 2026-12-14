// The API client, generated from ../backend/openapi.json (OpenAPI Generator, `kotlin` / `jvm-retrofit2` /
// kotlinx.serialization). The result is committed in api/src/main/kotlin. To generate it again:
//
//     ./gradlew :api:generateApiClient
//
// CI runs the same task and checks `git diff`: an outdated client breaks the build.
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.openapitools.generator.gradle.plugin.tasks.GenerateTask

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.openapi.generator)
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
}

dependencies {
    api(libs.retrofit)
    api(libs.retrofit.converter.kotlinx.serialization)
    implementation(libs.retrofit.converter.scalars)
    implementation(libs.okhttp.logging.interceptor)
    api(libs.okhttp)
    api(libs.kotlinx.serialization.json)
}

val openApiSpec = rootProject.layout.projectDirectory.file("../backend/openapi.json")
val generatorOut = layout.buildDirectory.dir("openapi")

val openApiGenerateRaw = tasks.register<GenerateTask>("openApiGenerateRaw") {
    generatorName.set("kotlin")
    library.set("jvm-retrofit2")
    inputSpec.set(openApiSpec.asFile.absolutePath)
    outputDir.set(generatorOut.get().asFile.absolutePath)
    packageName.set("app.watify.api")
    apiPackage.set("app.watify.api.apis")
    modelPackage.set("app.watify.api.models")
    // Fixed options give a repeatable result: no timestamps, docs or tests.
    configOptions.set(
        mapOf(
            "serializationLibrary" to "kotlinx_serialization",
            "useCoroutines" to "true",
            "dateLibrary" to "java8",
            "enumPropertyNaming" to "UPPERCASE",
            "omitGradleWrapper" to "true",
            "omitGradlePluginVersions" to "true",
            "hideGenerationTimestamp" to "true",
        ),
    )
    // JSON numbers as Double: the default BigDecimal is written as a string ("4.5"), which the
    // API refuses.
    typeMappings.set(mapOf("number" to "kotlin.Double"))
    generateApiDocumentation.set(false)
    generateModelDocumentation.set(false)
    generateApiTests.set(false)
    generateModelTests.set(false)
    cleanupOutput.set(true)
    notCompatibleWithConfigurationCache("OpenAPI Generator nie wspiera configuration cache")
}

tasks.register<Sync>("generateApiClient") {
    group = "openapi"
    description = "Regeneruje klienta API (api/src/main/kotlin) z ../backend/openapi.json"
    dependsOn(openApiGenerateRaw)
    from(generatorOut.map { it.dir("src/main/kotlin") })
    into(layout.projectDirectory.dir("src/main/kotlin"))
    // Two fixes of generator output, applied here so nobody edits generated files by hand:
    // - `Problem` allows extra members, and the generator makes the data class extend HashMap with
    //   a syntax error. Unknown members are ignored by the serializer, so the parent is dropped.
    // - `explicitNulls = false`: a null optional field means "not sent". Sent as JSON null it would
    //   clear the bio, the avatar or a correction (PATCH /me, PUT /tracks/{id}/overrides).
    filesMatching("**/models/Problem.kt") {
        filter { line -> line.replace(Regex("""^\) : kotlin\.collections\.HashMap<.*\{$"""), ") {") }
    }
    filesMatching("**/infrastructure/Serializer.kt") {
        filter { line ->
            line.replace(Regex("""^(\s*)encodeDefaults = true$"""), "$1encodeDefaults = true\n$1explicitNulls = false")
        }
    }
}
