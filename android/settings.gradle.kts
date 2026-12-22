pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    versionCatalogs {
        create("nix") {
            val catalog =
                providers.environmentVariable("NIX_VERSIONS").orNull
                    ?: error("Enter the Android dev shell (nix develop .#android) or reload direnv")
            from(files(catalog))
        }
    }
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "well"

include(":app")
