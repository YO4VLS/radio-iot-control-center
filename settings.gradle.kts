pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral() } }
rootProject.name = "RadioIoTControl"
include(":app")
// Radio Propagation Lab, vendored at the commit in propagation/UPSTREAM.json. Change it there, then run tools/sync_propagation.py.
for (name in listOf("propagation-api", "propagation-core", "terrain-engine", "propagation-ui", "itm-native", "propagation-runtime")) {
    include(":$name"); project(":$name").projectDir = file("propagation/$name")
}
