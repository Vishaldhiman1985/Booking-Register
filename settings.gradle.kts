pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        // CI-only Maven Central mirror for the dependency groups affected by repeated resolution failures.
        if (System.getenv("PMS_CI_CENTRAL_MIRROR") == "true") {
            maven {
                name = "PmsCiCentralMirror"
                url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
                content {
                    includeGroupByRegex("org\\.jetbrains\\.kotlin(\\..*)?")
                    includeGroupByRegex("org\\.robolectric(\\..*)?")
                }
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
// The daemon JDK is pinned in gradle/gradle-daemon-jvm.properties.
// Existing JDK installation/provisioning is sufficient; no settings-level
// auto-provisioning resolver plugin is required for this Android build.
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // CI-only Maven Central mirror for the dependency groups affected by repeated resolution failures.
        if (System.getenv("PMS_CI_CENTRAL_MIRROR") == "true") {
            maven {
                name = "PmsCiCentralMirror"
                url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
                content {
                    includeGroupByRegex("org\\.jetbrains\\.kotlin(\\..*)?")
                    includeGroupByRegex("org\\.robolectric(\\..*)?")
                }
            }
        }
        mavenCentral()
    }
}

rootProject.name = "Booking Register"
include(":app")
 