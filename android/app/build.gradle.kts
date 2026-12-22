import com.mikepenz.aboutlibraries.plugin.StrictMode

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.aboutlibraries)
}

val transcribe =
    providers.environmentVariable("TRANSCRIBE_CPP").orNull
        ?: error("Enter the Android dev shell (nix develop .#android) or reload direnv")

android {
    namespace = "computer.bake.well"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    // What the flake's dev shell provides; AGP cannot install into the Nix store.
    buildToolsVersion = "37.0.0"

    ndkVersion = "30.0.16248370"
    externalNativeBuild.cmake {
        path = file("src/main/cpp/CMakeLists.txt")
        version = "4.1.2"
    }

    defaultConfig {
        ndk.abiFilters += listOf("arm64-v8a", "x86_64")
        externalNativeBuild.cmake.arguments += "-DTRANSCRIBE_CPP=$transcribe"
        applicationId = "computer.bake.well"
        minSdk = 33
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.miuix.ui)
    implementation(libs.miuix.glass)
    implementation(libs.miuix.nav)
    implementation(libs.miuix.preference)
    implementation(libs.adaptive)
    implementation(libs.markdown.renderer)
    implementation(libs.aboutlibraries.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
}

val knownLicenses = setOf("Apache-2.0", "CC-BY-4.0", "MIT")

val attributions =
    tasks.register<Attributions>("attributions") {
        transcribe.fileProvider(providers.environmentVariable("TRANSCRIBE_CPP").map(::File))
        iconify.fileProvider(providers.environmentVariable("SOLAR_ICONS").map(::File))
        spdx.fileProvider(providers.environmentVariable("SPDX_LICENSES").map(::File))
        licenses = knownLicenses
        config = layout.buildDirectory.dir("generated/attributions")
    }

aboutLibraries {
    offlineMode = true
    collect {
        configPath = attributions.flatMap { it.config }
        includePlatform = false
    }
    library {
        requireLicense = true
        // Empty on Android, where they only depend on the androidx originals.
        exclusionPatterns.add("""org\.jetbrains\.(compose|androidx)\..*""".toPattern())
    }
    license {
        strictMode = StrictMode.FAIL
        allowedLicenses = knownLicenses
    }
}

abstract class SpeechAssets : Sync() {
    @get:OutputDirectory abstract val assets: DirectoryProperty
}

androidComponents {
    onVariants { variant ->
        val speechAssets =
            tasks.register<SpeechAssets>(
                "generateSpeechAssets${variant.name.replaceFirstChar(Char::uppercase)}"
            ) {
                from(providers.environmentVariable("TRANSCRIBE_CATALOG")) {
                    rename { "catalog.db" }
                }
                filePermissions { unix("644") }
                into(assets)
            }
        variant.sources.assets?.addGeneratedSourceDirectory(speechAssets, SpeechAssets::assets)
        val solar =
            tasks.register<SolarIcons>(
                "solarIcons${variant.name.replaceFirstChar(Char::uppercase)}"
            ) {
                iconify.fileProvider(providers.environmentVariable("SOLAR_ICONS").map(::File))
                names = layout.projectDirectory.file("solar.txt")
                code = layout.buildDirectory.dir("generated/solar/${variant.name}/kotlin")
                resources = layout.buildDirectory.dir("generated/solar/${variant.name}/resources")
            }
        variant.sources.kotlin?.addGeneratedSourceDirectory(solar, SolarIcons::code)
        variant.sources.resources?.addGeneratedSourceDirectory(solar, SolarIcons::resources)
    }
}
