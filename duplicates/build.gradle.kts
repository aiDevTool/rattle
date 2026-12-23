dependencies {
    intellijPlatform {
        bundledModule("intellij.platform.duplicatesDetector")
    }

    implementation(project(":shared"))
}
