// Klient API generowany z ../backend/openapi.json (OpenAPI Generator, `kotlin` / `jvm-retrofit2` /
// kotlinx.serialization). Wygenerowany kod jest commitowany w api/src/main/kotlin — regeneracja:
//
//     ./gradlew :api:generateApiClient
//
// CI uruchamia to samo zadanie i sprawdza `git diff` — nieaktualny klient przerywa build.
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
    // Stałe opcje = powtarzalny wynik (bez znaczników czasu, bez docs/testów).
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
    // Liczby JSON jako Double: domyślny BigDecimal jest serializowany jako napis ("4.5"), a backend
    // przyjmuje ocenę tylko jako liczbę JSON (napis → 422 float_type, docs/community-spec.md).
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
    // Pole formularza z enumem zdefiniowanym w miejscu (np. `visibility` w POST /recordings) dostaje
    // domyślną wartość `Visibility.PUBLIC` bez importu takiego typu — kod się nie kompiluje.
    // Zamieniamy ją na null: Retrofit pomija część o wartości null, więc obowiązuje domyślna
    // wartość z backendu.
    filesMatching("**/apis/*.kt") {
        filter { line ->
            line.replace(Regex("""(: kotlin\.String\? = )[A-Z]\w*\.[A-Z_]+\b"""), "$1null")
        }
    }
}
