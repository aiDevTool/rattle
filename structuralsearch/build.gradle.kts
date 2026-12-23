dependencies {
    intellijPlatform {
        bundledModule("intellij.platform.structuralSearch")
    }

    implementation(project(":shared"))
    implementation(project(":backend"))
}
