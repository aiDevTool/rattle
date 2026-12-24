package ai.dev.tools.rattle.tools

import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.ide.intentions.Generated
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.project.RtBuildFile
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.resolve.RtCrates
import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.LazyRunConfigurationProducer
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.lineMarker.ExecutorAction
import com.intellij.execution.lineMarker.RunLineMarkerContributor
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.util.Ref
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil

/** What a place in the code can run: a command, on a target, perhaps for one function. */
data class RattleRunTarget(val command: RattleCommand, val target: String, val only: String = "", val workingDirectory: String = "")

object RattleRunTargets {
    /** The rules of a crate's folder that name it or its tests. */
    fun rules(folder: VirtualFile): List<RtBuildFile.Rule> {
        val build = RtBuildFile.FILE_NAMES.firstNotNullOfOrNull { folder.findChild(it) } ?: return emptyList()
        return try {
            RtBuildFile.parse(VfsUtilCore.loadText(build))
        } catch (_: java.io.IOException) {
            emptyList()
        }
    }

    private fun make(folder: VirtualFile, command: RattleCommand, rule: String, only: String = ""): RattleRunTarget? {
        val label = RattleLabels.of(folder, rule) ?: return null
        return RattleRunTarget(command, label, only, RattleLabels.workspaceOf(folder)?.path.orEmpty())
    }

    private fun crateRule(function: RtFunction): Pair<VirtualFile, RtBuildFile.Rule>? {
        val file = function.containingFile?.originalFile as? RtFile ?: return null
        val virtual = file.virtualFile ?: return null
        val folder = RtCrates.crateFolder(virtual) ?: return null
        val name = RtCrates.crateName(file)
        val rules = rules(folder).filter { it.kind == "rattle_binary" || it.kind == "rattle_library" }
        val rule = rules.firstOrNull { it.crateName == name } ?: rules.singleOrNull() ?: return null
        return folder to rule
    }

    /** `bazel run` for the `main` of a crate that is a program. */
    fun program(function: RtFunction): RattleRunTarget? {
        if (function.name != "main" || function.parent !is RtFile) return null
        val file = function.containingFile?.originalFile as? RtFile ?: return null
        if (RtCrates.rootOf(file)?.virtualFile != file.virtualFile) return null
        val (folder, rule) = crateRule(function) ?: return null
        if (rule.kind != "rattle_binary") return null
        return make(folder, RattleCommand.RUN, rule.name)
    }

    /** `bazel test` of the `rattle_test` that runs the tests of a function's crate. */
    fun test(function: RtFunction): RattleRunTarget? {
        if (!function.isTest) return null
        val (folder, rule) = crateRule(function) ?: return null
        val test = rules(folder).firstOrNull { it.kind == "rattle_test" && it.crate?.substringAfterLast(':') == rule.name } ?: return null
        return make(folder, RattleCommand.TEST, test.name)
    }

    /** The trial of a crate's proofs for one function, as `bazel run //a:a.dev -- --only f`. */
    fun check(function: RtFunction): RattleRunTarget? {
        val generated = Generated.of(function) ?: return null
        val (folder, rule) = crateRule(function) ?: return null
        // A crate that is not proved, or one of a variant such as `name.proved`, has no trial.
        if (!rule.hasDev) return null
        // A crate's tests are proved by the trial of its NAME.tests.
        val name = if (function.isTest) rule.name + ".tests" else rule.name
        return make(folder, RattleCommand.DEV, name, generated.name)
    }

    private val RULE = Regex("\\b(rattle_library|rattle_binary|rattle_test)\\s*\\(")

    /** What the rule around an offset of a build file's text gives: its trial, and to build, run or test it. */
    fun ofRule(file: VirtualFile, text: CharSequence, offset: Int): List<RattleRunTarget> {
        if (file.name !in RtBuildFile.FILE_NAMES) return emptyList()
        val folder = file.parent ?: return emptyList()
        val start = RULE.findAll(text).map { it.range.first }.lastOrNull { it <= offset } ?: return emptyList()
        val rule = RtBuildFile.parse(text.subSequence(start, text.length)).firstOrNull() ?: return emptyList()
        val dev = if (rule.hasDev) make(folder, RattleCommand.DEV, rule.name) else null
        return when (rule.kind) {
            "rattle_test" -> listOfNotNull(make(folder, RattleCommand.TEST, rule.name))
            "rattle_binary" -> listOfNotNull(
                dev,
                make(folder, RattleCommand.RUN, rule.name),
                make(folder, RattleCommand.BUILD, rule.name),
            )
            else -> listOfNotNull(dev, make(folder, RattleCommand.BUILD, rule.name))
        }
    }

    fun functionAt(element: PsiElement?): RtFunction? {
        val function = PsiTreeUtil.getParentOfType(element, RtFunction::class.java, false) ?: return null
        // Only its header stands for the function: in its body, the function around is no better a guess.
        val body = function.block
        return function.takeIf { body == null || element == null || !PsiTreeUtil.isAncestor(body, element, false) }
    }
}

abstract class RattleRunProducer : LazyRunConfigurationProducer<RattleRunConfiguration>() {
    override fun getConfigurationFactory(): ConfigurationFactory =
        ConfigurationTypeUtil.findConfigurationType(RattleRunConfigurationType::class.java)

    protected abstract fun target(context: ConfigurationContext): RattleRunTarget?

    override fun setupConfigurationFromContext(configuration: RattleRunConfiguration, context: ConfigurationContext, source: Ref<PsiElement>): Boolean {
        val target = target(context) ?: return false
        configuration.command = target.command
        configuration.target = target.target
        configuration.only = target.only
        configuration.workingDirectory = target.workingDirectory
        if (target.command == RattleCommand.TEST) configuration.options = "--test_output=errors"
        configuration.name = configuration.suggestedName() ?: return false
        return true
    }

    override fun isConfigurationFromContext(configuration: RattleRunConfiguration, context: ConfigurationContext): Boolean {
        val target = target(context) ?: return false
        return configuration.command == target.command && configuration.target == target.target && configuration.only == target.only
    }
}

class RattleProgramRunProducer : RattleRunProducer() {
    override fun target(context: ConfigurationContext): RattleRunTarget? =
        RattleRunTargets.functionAt(context.psiLocation)?.let(RattleRunTargets::program)
}

class RattleTestRunProducer : RattleRunProducer() {
    override fun target(context: ConfigurationContext): RattleRunTarget? =
        RattleRunTargets.functionAt(context.psiLocation)?.let(RattleRunTargets::test)
}

class RattleCheckRunProducer : RattleRunProducer() {
    override fun target(context: ConfigurationContext): RattleRunTarget? =
        RattleRunTargets.functionAt(context.psiLocation)?.let(RattleRunTargets::check)
}

/** For the rule under the caret of a `BUILD.bazel`: the first of what it gives. */
class RattleRuleRunProducer : RattleRunProducer() {
    override fun target(context: ConfigurationContext): RattleRunTarget? {
        val file = context.psiLocation?.containingFile ?: return null
        val virtual = file.originalFile.virtualFile ?: return null
        if (virtual.name !in RtBuildFile.FILE_NAMES) return null
        val offset = CommonDataKeys.CARET.getData(context.dataContext)?.offset ?: context.psiLocation?.textOffset ?: return null
        return RattleRunTargets.ofRule(virtual, file.viewProvider.contents, offset).firstOrNull()
    }
}

/** The arrows in the gutter at `main` and at each `#[test]`. */
class RattleRunLineMarkerContributor : RunLineMarkerContributor() {
    override fun getInfo(element: PsiElement): Info? {
        if (element.node.elementType !== RtTokens.IDENTIFIER) return null
        val function = element.parent as? RtFunction ?: return null
        if (function.nameIdentifier !== element) return null
        val icon = when {
            RattleRunTargets.test(function) != null -> AllIcons.RunConfigurations.TestState.Run
            RattleRunTargets.program(function) != null -> AllIcons.RunConfigurations.TestState.Run
            else -> return null
        }
        return Info(icon, ExecutorAction.getActions(0)) { RattleBundle.message("run.producers.run", function.name) }
    }
}
