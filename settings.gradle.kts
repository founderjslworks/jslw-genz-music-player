pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // JSLW Media Format (.jslw) – private GitHub Packages of JSL WORKS; CI reads it with JSLW_GENZ_PACKAGES_TOKEN
        maven {
            url = uri("https://maven.pkg.github.com/founderjslworks/jslw-media-format")
            credentials {
                username = providers.gradleProperty("gpr.user").orNull ?: System.getenv("GITHUB_ACTOR")
                password = providers.gradleProperty("gpr.key").orNull ?: System.getenv("JSLW_GENZ_PACKAGES_TOKEN")
            }
        }
    }
}

rootProject.name = "JSLW-GenZ"
include(":app")
