import com.mikepenz.aboutlibraries.plugin.StrictMode

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.aboutlibraries)
}

val transcribeCpp = providers.environmentVariable("TRANSCRIBE_CPP")
val api = nix.versions.api.get().toInt()

android {
    namespace = "computer.bake.well"
    compileSdk { version = release(api) { minorApiLevel = nix.versions.minorApi.get().toInt() } }
    buildToolsVersion = nix.versions.buildTools.get()
    ndkVersion = nix.versions.ndk.get()
    externalNativeBuild.cmake {
        path = file("src/main/cpp/CMakeLists.txt")
        version = nix.versions.cmake.get()
    }

    defaultConfig {
        ndk.abiFilters += "arm64-v8a"
        externalNativeBuild.cmake.arguments += "-DTRANSCRIBE_CPP=${transcribeCpp.get()}"
        applicationId = "computer.bake.well"
        minSdk = 33
        targetSdk = api
        versionCode = 1
        versionName = nix.versions.well.get()
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        val java = JavaVersion.toVersion(nix.versions.java.get())
        sourceCompatibility = java
        targetCompatibility = java
    }

    buildFeatures {
        compose = true
    }

    lint { disable += "ChromeOsAbiSupport" }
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

val knownLicenses = setOf("Apache-2.0", "CC-BY-4.0")

val attributions =
    tasks.register<Attributions>("attributions") {
        transcribe.fileProvider(transcribeCpp.map(::File))
        iconify.fileProvider(providers.environmentVariable("SOLAR_ICONS").map(::File))
        spdx.fileProvider(providers.environmentVariable("SPDX_LICENSES").map(::File))
        notices.fileProvider(providers.environmentVariable("NOTICES").map(::File))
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
        // MIT requires each library's own notice, so Attributions has to have it.
        allowedLicensesMap =
            mapOf(
                "MIT" to
                    Attributions.vendored.map { it.name } +
                        "com.materialkolor:material-color-utilities"
            )
    }
}

androidComponents {
    onVariants { variant ->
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
