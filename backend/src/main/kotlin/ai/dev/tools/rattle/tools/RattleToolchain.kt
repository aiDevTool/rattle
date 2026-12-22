package ai.dev.tools.rattle.tools

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.util.SystemInfo
import com.intellij.util.EnvironmentUtil
import java.io.File

/**
 * Where the tools of Rattle are on this machine. Each path that is left empty is looked for: on `PATH`,
 * and then where a checkout of Rattle builds it (`rattle/build/rattle`, `antt/target/release/antt`).
 * The paths are this machine's, so they are kept in the workspace file and not shared.
 */
@Service(Service.Level.PROJECT)
@State(name = "RattleToolchain", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
class RattleToolchain(private val project: Project) : PersistentStateComponent<RattleToolchain.Paths> {
    class Paths {
        @JvmField var rattle: String = ""
        @JvmField var antt: String = ""
        @JvmField var bazel: String = ""
        @JvmField var format: String = ""

        /** The checkout of Rattle's repository: the folder that holds `rattle/` and `antt/`. */
        @JvmField var sources: String = ""
        @JvmField var checkAntt: Boolean = true
        @JvmField var formatWithTools: Boolean = false
    }

    private var paths = Paths()

    override fun getState(): Paths = paths

    override fun loadState(state: Paths) {
        paths = state
    }

    val settings: Paths get() = paths

    /** The checkout that is set, or the project's own folder if it is one, or a folder above or in it. */
    fun sources(): File? {
        paths.sources.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { isCheckout(it) }?.let { return it }
        var folder: File? = project.guessProjectDir()?.path?.let(::File)
        val own = folder
        while (folder != null) {
            if (isCheckout(folder)) return folder
            folder = folder.parentFile
        }
        return own?.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }?.firstOrNull { isCheckout(it) }
    }

    fun rattle(): File? = tool(paths.rattle, "rattle", "rattle/build/rattle")

    fun antt(): File? = tool(paths.antt, "antt", "antt/target/release/antt", "rattle/build/antt")

    fun bazel(): File? = tool(paths.bazel, "bazel") ?: onPath("bazelisk")

    /** The formatter of `tools/format/cli`, as Bazel builds it. */
    fun format(): File? = tool(paths.format, "rattle_format", "rattle/bazel-bin/tools/format/cli/rattle_format")

    private fun tool(set: String, name: String, vararg built: String): File? {
        if (set.isNotBlank()) return File(set).takeIf { it.isFile && it.canExecute() }
        onPath(name)?.let { return it }
        val sources = sources() ?: return null
        return built.map { File(sources, it) }.firstOrNull { it.isFile && it.canExecute() }
    }

    companion object {
        fun of(project: Project): RattleToolchain = project.service()

        /** The first file of that name that can run in a folder of `PATH`, as the user's shell has it. */
        fun onPath(name: String): File? {
            val path = EnvironmentUtil.getValue("PATH") ?: return null
            val names = if (SystemInfo.isWindows) listOf("$name.exe", "$name.cmd", "$name.bat", name) else listOf(name)
            for (folder in path.split(File.pathSeparatorChar)) {
                if (folder.isBlank()) continue
                names.map { File(folder, it) }.firstOrNull { it.isFile && it.canExecute() }?.let { return it }
            }
            return null
        }

        fun isCheckout(folder: File): Boolean =
            File(folder, "rattle/library/core").isDirectory && File(folder, "antt").isDirectory
    }
}
