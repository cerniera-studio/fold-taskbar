pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "FoldTaskbar"
include(":app")
include(":kit")
project(":kit").projectDir = file("kit/kit")
// The emulator's stand-in app (.github/cortesia.sh), only when its test asks for it
if (System.getenv("CORTESIA_STAGE") != null) {
    include(":stage")
    project(":stage").projectDir = file(".github/stage")
}
