dependencies {
    intellijPlatform {
        bundledModule("intellij.platform.kernel.backend")
        bundledModule("intellij.platform.rpc.backend")
        bundledModule("intellij.platform.backend")

        compatiblePlugin("com.jetbrains.rust")
    }

    implementation(project(":shared"))
}
