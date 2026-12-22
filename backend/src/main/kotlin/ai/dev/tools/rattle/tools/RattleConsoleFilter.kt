package ai.dev.tools.rattle.tools

import com.intellij.execution.filters.ConsoleFilterProvider
import com.intellij.execution.filters.Filter
import com.intellij.execution.filters.OpenFileHyperlinkInfo
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.guessProjectDir
import java.io.File

/** Finds the files that the compiler's messages name, which it writes as it was given them. */
object RattlePlaces {
    /**
     * A path of a message: as it is if it is absolute, and else under the folder that the build ran in.
     * Bazel runs a step somewhere else, so a path that isn't there is looked for by its end in the project.
     */
    fun file(project: Project, path: String, root: String?): VirtualFile? {
        val local = LocalFileSystem.getInstance()
        val given = File(path)
        if (given.isAbsolute) return local.findFileByIoFile(given)
        for (base in listOfNotNull(root, project.guessProjectDir()?.path)) {
            local.findFileByIoFile(File(base, path))?.takeIf { !it.isDirectory }?.let { return it }
        }
        if (DumbService.isDumb(project)) return null
        val wanted = path.removePrefix("./").split('/')
        return ReadAction.computeBlocking<VirtualFile?, RuntimeException> {
            FilenameIndex.getVirtualFilesByName(wanted.last(), GlobalSearchScope.allScope(project))
                .filter { it.path.split('/').takeLast(wanted.size) == wanted }
                .minByOrNull { it.path.length }
        }
    }

    /** The offset in a text of a line and a column that count from 1, where a column counts characters. */
    fun offset(text: CharSequence, line: Int, column: Int): Int {
        var start = 0
        var current = 1
        while (current < line) {
            val end = text.indexOf('\n', start)
            if (end < 0) return text.length
            start = end + 1
            current++
        }
        var offset = start
        var left = column - 1
        while (left > 0 && offset < text.length && text[offset] != '\n') {
            offset += Character.charCount(Character.codePointAt(text, offset))
            left--
        }
        return offset.coerceAtMost(text.length)
    }

    private fun CharSequence.indexOf(char: Char, from: Int): Int {
        for (i in from until length) if (this[i] == char) return i
        return -1
    }
}

/** Makes a link of each `PATH:LINE:COLUMN` that follows `-->` or a note's `at`. */
class RattleConsoleFilter(private val project: Project, private val root: String?) : Filter {
    override fun applyFilter(line: String, entireLength: Int): Filter.Result? {
        val text = line.trimEnd('\n', '\r')
        val (place, range) = RattleOutput.placeIn(text) ?: return null
        val file = RattlePlaces.file(project, place.path, root) ?: return null
        val start = entireLength - line.length
        // The editor counts a column in UTF-16 units, which differ only past the basic plane.
        val link = OpenFileHyperlinkInfo(project, file, place.line - 1, place.column - 1)
        return Filter.Result(start + range.first, start + range.last + 1, link)
    }
}

/** The same links in any console of the project, as in Bazel's own or a terminal's. */
class RattleConsoleFilterProvider : ConsoleFilterProvider {
    override fun getDefaultFilters(project: Project): Array<Filter> =
        arrayOf(RattleConsoleFilter(project, RattleLabels.workspaceOf(project.guessProjectDir())?.path))
}
