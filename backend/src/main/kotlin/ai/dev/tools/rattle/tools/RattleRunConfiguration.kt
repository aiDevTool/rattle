package ai.dev.tools.rattle.tools

import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.lang.RattleIcons
import ai.dev.tools.rattle.project.RtBuildFile
import com.intellij.execution.ExecutionException
import com.intellij.execution.Executor
import com.intellij.execution.configurations.CommandLineState
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.LocatableConfigurationBase
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.configurations.SimpleConfigurationType
import com.intellij.execution.process.KillableColoredProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessTerminatedListener
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.NotNullLazyValue
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.RawCommandLineEditor
import com.intellij.ui.components.JBTextField
import com.intellij.util.execution.ParametersListUtil
import com.intellij.util.ui.FormBuilder
import org.jdom.Element
import java.io.File
import javax.swing.JComponent

/** What a run configuration of Rattle does with its target. */
enum class RattleCommand(val title: String) {
    /** Proves the crate and everything below it, and compiles it: the only command that gives a verdict. */
    BUILD("bazel build"),
    RUN("bazel run"),
    TEST("bazel test"),

    /** `bazel run TARGET.dev`: rechecks what changed, and gives no verdict. */
    DEV("bazel run .dev"),

    /** `rattle build --unproved`: compiles with no proofs, and needs no Bazel but for the library. */
    UNPROVED("rattle build --unproved"),
    ;

    override fun toString(): String = title
}

class RattleRunConfigurationType : SimpleConfigurationType(
    ID,
    "Rattle",
    RattleBundle.message("run.configuration.build.prove.run.or.test.a.crate"),
    NotNullLazyValue.createValue { RattleIcons.RATTLE_FILE },
) {
    override fun createTemplateConfiguration(project: Project): RunConfiguration = RattleRunConfiguration(project, this, "Rattle")

    companion object {
        const val ID = "RattleRunConfiguration"
    }
}

class RattleRunConfiguration(project: Project, factory: ConfigurationFactory, name: String) :
    LocatableConfigurationBase<RunProfileState>(project, factory, name) {
    var command: RattleCommand = RattleCommand.DEV

    /** A Bazel label, as `//tests/programs/cat` or `//library/std:std`. */
    var target: String = ""

    /** For [RattleCommand.DEV]: check only the functions whose names in proofs start so, as `vec-impl-Vec-T-push`. */
    var only: String = ""

    /** Options of Bazel, or of `rattle build`. */
    var options: String = ""

    /** What the program or the check gets after `--`. */
    var arguments: String = ""

    /** The Bazel module's root. Empty: the nearest folder above the project's that has a `MODULE.bazel`. */
    var workingDirectory: String = ""

    override fun getConfigurationEditor(): SettingsEditor<out RunConfiguration> = RattleRunConfigurationEditor()

    override fun writeExternal(element: Element) {
        super.writeExternal(element)
        element.setAttribute("command", command.name)
        element.setAttribute("target", target)
        element.setAttribute("only", only)
        element.setAttribute("options", options)
        element.setAttribute("arguments", arguments)
        element.setAttribute("workingDirectory", workingDirectory)
    }

    override fun readExternal(element: Element) {
        super.readExternal(element)
        command = element.getAttributeValue("command")?.let { name -> RattleCommand.entries.firstOrNull { it.name == name } } ?: RattleCommand.DEV
        target = element.getAttributeValue("target").orEmpty()
        only = element.getAttributeValue("only").orEmpty()
        options = element.getAttributeValue("options").orEmpty()
        arguments = element.getAttributeValue("arguments").orEmpty()
        workingDirectory = element.getAttributeValue("workingDirectory").orEmpty()
    }

    override fun suggestedName(): String? {
        if (target.isBlank()) return null
        val label = RattleLabels.short(target)
        return when (command) {
            RattleCommand.BUILD -> RattleBundle.message("run.configuration.build", label)
            RattleCommand.RUN -> RattleBundle.message("run.configuration.run", label)
            RattleCommand.TEST -> RattleBundle.message("run.configuration.test", label)
            RattleCommand.DEV -> if (only.isBlank()) RattleBundle.message("run.configuration.check", label) else RattleBundle.message("run.configuration.check", only)
            RattleCommand.UNPROVED -> RattleBundle.message("run.configuration.build.unproved", label)
        }
    }

    fun root(): File? {
        if (workingDirectory.isNotBlank()) return File(workingDirectory)
        return RattleLabels.workspaceOf(project.guessProjectDir())?.let { File(it.path) }
    }

    override fun checkConfiguration() {
        if (target.isBlank()) throw RuntimeConfigurationError(RattleBundle.message("run.configuration.no.target.is.given.such.as.tests"))
        if (RtBuildFile.label(target) == null) throw RuntimeConfigurationError(RattleBundle.message("run.configuration.is.no.label.like.package.name", target))
        val toolchain = RattleToolchain.of(project)
        if (command == RattleCommand.UNPROVED) {
            if (toolchain.rattle() == null) throw RuntimeConfigurationError(RattleBundle.message("run.configuration.the.compiler.isnt.found.give.its.path"))
        } else if (toolchain.bazel() == null) {
            throw RuntimeConfigurationError(RattleBundle.message("run.configuration.bazel.isnt.found.give.its.path.in"))
        }
        val root = root() ?: throw RuntimeConfigurationError(RattleBundle.message("run.configuration.no.folder.above.the.projects.has.a.module.give"))
        if (!root.isDirectory) throw RuntimeConfigurationError(RattleBundle.message("run.configuration.the.working.directory.isnt.a.folder", root))
    }

    /** The words of the command, with the tool's own name first. */
    fun words(tool: String): List<String> {
        val options = ParametersListUtil.parse(options)
        val arguments = ParametersListUtil.parse(arguments)
        val words = arrayListOf(tool)
        when (command) {
            RattleCommand.BUILD -> {
                words += "build"
                words += options
                words += target
            }
            RattleCommand.TEST -> {
                words += "test"
                words += options
                words += target
            }
            RattleCommand.RUN -> {
                words += "run"
                words += options
                words += target
                if (arguments.isNotEmpty()) {
                    words += "--"
                    words += arguments
                }
            }
            RattleCommand.DEV -> {
                words += "run"
                words += options
                words += RattleLabels.dev(target)
                val passed = (if (only.isBlank()) emptyList() else listOf("--only", only.trim())) + arguments
                if (passed.isNotEmpty()) {
                    words += "--"
                    words += passed
                }
            }
            RattleCommand.UNPROVED -> {
                val root = root()?.let { LocalFileSystem.getInstance().findFileByIoFile(it) }
                val sources = RattleToolchain.of(project).sources()
                words += RattleUnproved.words(root, sources, target, options)
            }
        }
        return words
    }

    override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState = object : CommandLineState(environment) {
        init {
            addConsoleFilters(RattleConsoleFilter(project, root()?.path))
        }

        override fun startProcess(): ProcessHandler {
            val toolchain = RattleToolchain.of(project)
            val tool = if (command == RattleCommand.UNPROVED) toolchain.rattle() else toolchain.bazel()
            tool ?: throw ExecutionException(RattleBundle.message("run.configuration.the.tool.for.isnt.found.give.its", command.title))
            val root = root() ?: throw ExecutionException(RattleBundle.message("run.configuration.no.folder.above.the.projects.has.a.module"))
            val line = GeneralCommandLine(words(tool.path))
                .withWorkingDirectory(root.toPath())
                .withCharset(Charsets.UTF_8)
                .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)
            val handler = KillableColoredProcessHandler(line)
            ProcessTerminatedListener.attach(handler)
            if (command != RattleCommand.RUN && command != RattleCommand.TEST) {
                // What the compiler says of the crate's goals goes to the Rattle Goals window when it ends.
                val output = StringBuilder()
                handler.addProcessListener(object : ProcessListener {
                    override fun onTextAvailable(event: ProcessEvent, outputType: Key<*>) {
                        synchronized(output) { output.append(event.text) }
                    }

                    override fun processTerminated(event: ProcessEvent) {
                        val text = synchronized(output) { output.toString() }
                        RattleGoals.of(project).report(suggestedName() ?: name, root.path, RattleOutput.parse(text), event.exitCode)
                    }
                })
            }
            return handler
        }
    }
}

/** Bazel's labels, and the module that a folder is in. */
object RattleLabels {
    private val MARKERS = listOf("MODULE.bazel", "WORKSPACE.bazel", "WORKSPACE")

    fun workspaceOf(file: VirtualFile?): VirtualFile? {
        var folder = file?.let { if (it.isDirectory) it else it.parent }
        while (folder != null) {
            val here = folder
            if (MARKERS.any { here.findChild(it)?.isDirectory == false }) return here
            folder = folder.parent
        }
        return null
    }

    /** `//a/b:b` as `//a/b`, which is the same target. */
    fun short(label: String): String {
        val parsed = RtBuildFile.label(label) ?: return label
        val path = parsed.packagePath ?: return label
        return if (path.substringAfterLast('/') == parsed.target) "//$path" else "//$path:${parsed.target}"
    }

    /** The label of a rule in the build file of [folder], or nothing outside a Bazel module. */
    fun of(folder: VirtualFile, rule: String): String? {
        val root = workspaceOf(folder) ?: return null
        val path = com.intellij.openapi.vfs.VfsUtilCore.getRelativePath(folder, root) ?: return null
        return short("//$path:$rule")
    }

    /** The target that rechecks a crate as it is edited: `//a/b:b.dev`. */
    fun dev(label: String): String {
        val parsed = RtBuildFile.label(label) ?: return label
        val repository = if (label.startsWith("@")) label.substringBefore("//") else ""
        val name = parsed.target.removeSuffix(".dev")
        return "$repository//${parsed.packagePath.orEmpty()}:$name.dev"
    }
}

/**
 * The words of `rattle build --unproved`, after the recipe of Rattle's README: the standard library's
 * crates come built, as the `.rti` files that `bazel build --output_groups=code //library/..` leaves, and
 * the crate and the others below it are compiled from their roots.
 */
object RattleUnproved {
    val LIBRARY: List<String> = listOf("core", "os", "access", "heap", "global", "alloc", "std")

    fun words(root: VirtualFile?, sources: File?, target: String, options: List<String>): List<String> {
        val label = RtBuildFile.label(target)
        val name = label?.crateName ?: target
        val words = arrayListOf("build", "--unproved", "--crate-name", name, "--output", "build/$name")
        words += options
        words += "--library-crates"
        words += LIBRARY.joinToString(",")
        val built = sources?.let { File(it, "rattle/bazel-bin/library") }
        for (crate in LIBRARY) words += "$crate=" + (built?.let { File(it, "$crate/$crate.rti").path } ?: "bazel-bin/library/$crate/$crate.rti")

        // The crate and what it names, each once, with what is below first.
        val listed = LinkedHashMap<String, String>()
        fun add(packagePath: String, crate: String) {
            if (crate in LIBRARY || crate in listed) return
            val folder = root?.findFileByRelativePath(packagePath) ?: return
            val build = RtBuildFile.FILE_NAMES.firstNotNullOfOrNull { folder.findChild(it) } ?: return
            val rule = RtBuildFile.parse(com.intellij.openapi.vfs.VfsUtilCore.loadText(build)).firstOrNull { it.crateName == crate && it.kind != "rattle_test" } ?: return
            val source = folder.findFileByRelativePath("src/main.rt") ?: folder.findFileByRelativePath("src/lib.rt")
                ?: folder.findFileByRelativePath("src/main.rs") ?: folder.findFileByRelativePath("src/lib.rs") ?: return
            listed[crate] = "" // Marks it while its own are read, so a cycle ends.
            val below = ArrayList<String>()
            for (dep in rule.deps) {
                val depLabel = RtBuildFile.label(dep) ?: continue
                below += depLabel.crateName
                add(depLabel.packagePath ?: packagePath, depLabel.crateName)
            }
            listed.remove(crate)
            val path = com.intellij.openapi.vfs.VfsUtilCore.getRelativePath(source, root) ?: source.path
            listed[crate] = (listOf("$crate=$path") + below).joinToString(",")
        }
        if (label != null) add(label.packagePath.orEmpty(), name)
        words += listed.values
        return words
    }
}

private class RattleRunConfigurationEditor : SettingsEditor<RattleRunConfiguration>() {
    private val command = ComboBox(RattleCommand.entries.toTypedArray())
    private val target = JBTextField()
    private val only = JBTextField()
    private val options = RawCommandLineEditor()
    private val arguments = RawCommandLineEditor()
    private val workingDirectory = JBTextField()

    init {
        target.emptyText.text = "//PACKAGE:NAME"
        only.emptyText.text = RattleBundle.message("run.configuration.for.dev.a.functions.name.in.proofs")
        workingDirectory.emptyText.text = RattleBundle.message("run.configuration.the.folder.of.module.bazel")
        command.addActionListener { only.isEnabled = command.selectedItem == RattleCommand.DEV }
    }

    override fun resetEditorFrom(configuration: RattleRunConfiguration) {
        command.selectedItem = configuration.command
        target.text = configuration.target
        only.text = configuration.only
        options.text = configuration.options
        arguments.text = configuration.arguments
        workingDirectory.text = configuration.workingDirectory
        only.isEnabled = configuration.command == RattleCommand.DEV
    }

    override fun applyEditorTo(configuration: RattleRunConfiguration) {
        configuration.command = command.selectedItem as? RattleCommand ?: RattleCommand.DEV
        configuration.target = target.text.trim()
        configuration.only = only.text.trim()
        configuration.options = options.text.trim()
        configuration.arguments = arguments.text.trim()
        configuration.workingDirectory = workingDirectory.text.trim()
    }

    override fun createEditor(): JComponent = FormBuilder.createFormBuilder()
        .addLabeledComponent(RattleBundle.message("run.configuration.command"), command)
        .addLabeledComponent(RattleBundle.message("run.configuration.target"), target)
        .addLabeledComponent(RattleBundle.message("run.configuration.only"), only)
        .addLabeledComponent(RattleBundle.message("run.configuration.options"), options)
        .addLabeledComponent(RattleBundle.message("run.configuration.arguments"), arguments)
        .addLabeledComponent(RattleBundle.message("run.configuration.working.directory"), workingDirectory)
        .panel
}
