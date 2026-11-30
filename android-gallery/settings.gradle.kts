include(":app")
include(":core")
rootProject.name = "HiddenGallery"

if (file("pro/build.gradle.kts").exists()) {
    include(":pro")
}
