// The Android app of mycroblog (ADR-0002 §1, ADR-0010). The build logic shared by the modules is the included build
// build-logic, as convention plugins; the versions are in gradle/libs.versions.toml.
pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

// In a linked worktree, `.git` is a file. Each one would build everything again, so only the main checkout builds on a
// developer's machine (ADR-0012 §6).
if (System.getenv("CI") == null && rootDir.resolve("../../.git").isFile) {
    throw GradleException(
        "This is a linked worktree, where nothing is built (ADR-0012 §6): switch to its branch in the main checkout.",
    )
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "mycroblog"

include(":app")

// The common modules (ADR-0010 §6). They depend on no feature.
include(":core:model", ":core:api", ":core:data", ":core:designsystem", ":core:social")

// Each feature is a key module (api: only its destination keys) and an implementation module (impl), ADR-0010 §6.
listOf(
    "timeline", "notifications", "search", "messages", "profile", "bookmarks",
    "events", "voice", "settings",
).forEach {
    include(":feature:$it:api", ":feature:$it:impl")
}
