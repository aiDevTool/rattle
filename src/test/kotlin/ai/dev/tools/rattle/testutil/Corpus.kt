package ai.dev.tools.rattle.testutil

import java.io.File

/**
 * A checkout of https://github.com/anthropics/rattle, if this machine has one. The corpus tests read every
 * file of it, and pass with a note where there is none.
 */
object Corpus {
    val root: File? = System.getProperty("rattle.corpus")?.let(::File)?.takeIf { it.isDirectory }

    private fun files(extension: String): List<File> {
        val root = root ?: return emptyList()
        return root.walkTopDown()
            .onEnter { it.name != ".git" && it.name != "target" && it.name != "node_modules" }
            .filter { it.isFile && it.extension == extension && it.exists() }
            .sortedBy { it.path }
            .toList()
    }

    val rattleFiles: List<File> by lazy { files("rt") }

    val anttFiles: List<File> by lazy { files("antt") }

    fun relative(file: File): String = file.relativeTo(root!!).path
}
