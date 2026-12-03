pluginManagement {
  repositories {
    google {
      content {
        includeGroupByRegex("com\\.android.*")
        includeGroupByRegex("com\\.google.*")
        includeGroupByRegex("androidx.*")
      }
    }
    mavenCentral()
    gradlePluginPortal()
  }
}

plugins { id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0" }

// Ensure the Secrets Gradle Plugin's default properties file exists.
// Some ZIP import/build runners omit hidden files such as .env.example.
val envExampleFile = rootDir.resolve(".env.example")
if (!envExampleFile.exists()) {
  envExampleFile.writeText(
    "# Optional environment values for local builds.\n" +
    "# Do not put real API keys in this file.\n"
  )
}

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    mavenCentral()
  }
}

rootProject.name = "Pool Aim Assist"

include(":app")
