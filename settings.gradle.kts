pluginManagement {
  repositories {
    // BENCH: offline local-m2 only, same as the other bench projects.
    maven { url = uri("file:///home/hatch/workspace/tools/local-m2") }
  }
}

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    maven { url = uri("file:///home/hatch/workspace/tools/local-m2") }
  }
}

rootProject.name = "SignalSentry"
include(":app")
