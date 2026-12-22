package ai.dev.tools.rattle.antt.project

import ai.dev.tools.rattle.antt.psi.AnttFile
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import java.util.concurrent.ConcurrentHashMap

/**
 * A library of AnTT: a folder with `antt-project.json`, whose sources lie under `src/` or the folder that
 * the key `src` names, and whose root module is `Lib.antt` there (`antt/docs/packaging.md` §2.2).
 */
class AnttLibrary(
    val folder: VirtualFile,
    val name: String,
    val sourcePath: String,
    /** The libraries that this one names, each by the folder of its project file: `Rattle.c.specs` to `../c-specs`. */
    val mounts: Map<List<String>, String>,
) {
    val source: VirtualFile? get() = folder.findFileByRelativePath(sourcePath)?.takeIf { it.isDirectory }

    val root: VirtualFile? get() = source?.findChild(AnttProjects.ROOT_FILE)?.takeIf { !it.isDirectory }

    fun mounted(path: List<String>): AnttLibrary? {
        val relative = mounts[path] ?: return null
        val target = folder.findFileByRelativePath(relative) ?: return null
        return AnttProjects.libraryIn(target)
    }
}

object AnttProjects {
    const val PROJECT_FILE = "antt-project.json"
    const val ROOT_FILE = "Lib.antt"
    private const val EXTENSION = "antt"

    private class Parsed(val stamp: Long, val library: AnttLibrary?)

    private val cache = ConcurrentHashMap<String, Parsed>()

    /** What a project file's text says, or nothing if it is no object with a name. */
    fun parse(folder: VirtualFile, text: String): AnttLibrary? {
        val json = try {
            JsonParser.parseString(text) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: return null
        fun string(key: String): String? = json.get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
        val name = string("name") ?: return null
        val mounts = LinkedHashMap<List<String>, String>()
        (json.get("mounts") as? JsonObject)?.entrySet()?.forEach { (path, target) ->
            if (target.isJsonPrimitive && target.asJsonPrimitive.isString && path.isNotBlank()) mounts[path.split('.')] = target.asString
        }
        return AnttLibrary(folder, name, string("src") ?: "src", mounts)
    }

    /** The library whose project file lies in a folder. */
    fun libraryIn(folder: VirtualFile): AnttLibrary? {
        val file = folder.findChild(PROJECT_FILE)?.takeIf { !it.isDirectory } ?: return null
        val stamp = file.modificationStamp
        cache[file.path]?.takeIf { it.stamp == stamp && it.library?.folder?.isValid != false }?.let { return it.library }
        val library = try {
            parse(folder, VfsUtilCore.loadText(file))
        } catch (_: java.io.IOException) {
            null
        }
        cache[file.path] = Parsed(stamp, library)
        return library
    }

    /** The library of a file: that of the nearest project file in its folder or above. */
    fun libraryOf(file: VirtualFile): AnttLibrary? {
        var folder = if (file.isDirectory) file else file.parent
        while (folder != null) {
            libraryIn(folder)?.let { return it }
            folder = folder.parent
        }
        return null
    }

    /** The libraries of a project that are called [name], whoever mounts them. */
    fun librariesNamed(project: Project, name: String): List<AnttLibrary> {
        if (DumbService.isDumb(project)) return emptyList()
        return FilenameIndex.getVirtualFilesByName(PROJECT_FILE, GlobalSearchScope.allScope(project))
            .sortedBy { it.path }
            .mapNotNull { it.parent?.let(::libraryIn) }
            .filter { it.name == name }
    }

    /** The folder that holds the children of a module's file: `A/` for `A.antt`, and its own for `Lib.antt`. */
    fun childrenFolder(file: VirtualFile): VirtualFile? =
        if (file.name == ROOT_FILE) file.parent else file.parent?.findChild(file.nameWithoutExtension)?.takeIf { it.isDirectory }

    /** The file of the module `name` among those of a folder: `name.antt`, or `name/Lib.antt`. */
    fun moduleFile(folder: VirtualFile, name: String): VirtualFile? {
        folder.findChild("$name.$EXTENSION")?.takeIf { !it.isDirectory }?.let { return it }
        return folder.findChild(name)?.takeIf { it.isDirectory }?.findChild(ROOT_FILE)?.takeIf { !it.isDirectory }
    }

    /** The child `name` of the module of a file. */
    fun child(file: VirtualFile, name: String): VirtualFile? {
        if (name == "Lib") return null
        return childrenFolder(file)?.let { moduleFile(it, name) }
    }

    /** A module's whole name, as `std.List.Defs`, or nothing for a file that lies in no library's sources. */
    fun moduleName(file: VirtualFile): String? {
        val library = libraryOf(file) ?: return null
        val source = library.source ?: return null
        val relative = VfsUtilCore.getRelativePath(file, source) ?: return null
        val segments = relative.removeSuffix(".$EXTENSION").split('/').toMutableList()
        if (segments.last() == "Lib") segments.removeAt(segments.size - 1)
        return (listOf(library.name) + segments).joinToString(".")
    }

    fun psi(project: Project, file: VirtualFile?): AnttFile? =
        file?.takeIf { it.isValid }?.let { PsiManager.getInstance(project).findFile(it) as? AnttFile }

    fun virtualFile(element: PsiElement): VirtualFile? =
        element.containingFile?.originalFile?.let { it.virtualFile ?: it.viewProvider.virtualFile }
}
