import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.tasks.aware.SplitModeAware

plugins {
    application
    id("org.jetbrains.intellij.platform")
    id("org.jetbrains.kotlin.jvm")
    id("rpc") apply false
    id("org.jetbrains.kotlin.plugin.serialization") apply false
}

subprojects {
    apply(plugin = "org.jetbrains.intellij.platform.module")
    apply(plugin = "rpc")
    apply(plugin = "org.jetbrains.kotlin.jvm")
    apply(plugin = "org.jetbrains.kotlin.plugin.serialization")
}

// Read more: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin.html
dependencies {
    intellijPlatform {
        intellijIdea("2026.2.5.1")

        pluginModule(implementation(project(":shared")))
        pluginModule(implementation(project(":frontend")))
        pluginModule(implementation(project(":backend")))
        pluginModule(implementation(project(":copyright")))
        pluginModule(implementation(project(":duplicates")))
        pluginModule(implementation(project(":structuralsearch")))
        // For the tests of what the plugin adds to the platform's own plugins.
        bundledPlugin("com.intellij.copyright")
        bundledModule("intellij.platform.duplicatesDetector")
        bundledModule("intellij.platform.structuralSearch")

        testFramework(TestFrameworkType.Platform)
        pluginVerifier()
    }

    testImplementation(libs.junit)
    testImplementation(libs.opentest4j)
}

tasks.test {
    // The corpus tests read every Rattle and AnTT file of a checkout of https://github.com/anthropics/rattle.
    val corpus = providers.gradleProperty("rattle.corpus")
        .orElse(layout.projectDirectory.dir("reference/rattle-lang").asFile.absolutePath)
    systemProperty("rattle.corpus", corpus.get())
    // `-Prattle.spacing.write=FILE` has RattleSpacingCorpusTest write the formatter's table of spaces anew.
    providers.gradleProperty("rattle.spacing.write").orNull?.let { systemProperty("rattle.spacing.write", it) }
    maxHeapSize = "2g"
}

intellijPlatform {
    splitMode = true
    pluginInstallationTarget = SplitModeAware.PluginInstallationTarget.BOTH

    pluginConfiguration {
        version = project.version.toString()
        ideaVersion {
            sinceBuild = "262"
            untilBuild = provider { null }
        }
    }

    // `PUBLISH_TOKEN=.. ./gradlew publishPlugin` sends the built zip to JetBrains Marketplace.
    publishing {
        token = providers.environmentVariable("PUBLISH_TOKEN")
    }

    pluginVerification {
        ides {
            current()
            // Other IDEs on this machine, as in `-Prattle.verify.ides=/Applications/RustRover.app`.
            providers.gradleProperty("rattle.verify.ides").orNull
                ?.split(',')?.map(String::trim)?.filter(String::isNotEmpty)?.forEach { local(it) }
        }
    }
}

// The check of typing in the client of Remote Development (docs/PLAN.md, M5): the host opens a project, and the
// client runs a script of the bundled Performance Testing plugin that types in it.
//   ./gradlew runIdeBackend -Prattle.split.project=DIR [-Prattle.split.output=FILE, for Tools | Read Rattle's Output]
//   ./gradlew runIdeFrontend -Prattle.split.script=FILE
tasks.named<org.jetbrains.intellij.platform.gradle.tasks.RunIdeTask>("runIdeBackend") {
    providers.gradleProperty("rattle.split.project").orNull?.let { project ->
        argumentProviders.add(CommandLineArgumentProvider { listOf(project) })
        // Nobody is there to answer whether the project is trusted.
        jvmArgs("-Didea.trust.all.projects=true")
    }
    providers.gradleProperty("rattle.split.output").orNull?.let { jvmArgs("-Drattle.output.file=$it") }
}
tasks.named<org.jetbrains.intellij.platform.gradle.tasks.RunIdeTask>("runIdeFrontend") {
    providers.gradleProperty("rattle.split.script").orNull?.let { jvmArgs("-Dtestscript.filename=$it") }
}
