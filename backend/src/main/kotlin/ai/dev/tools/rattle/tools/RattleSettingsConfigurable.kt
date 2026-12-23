package ai.dev.tools.rattle.tools

import ai.dev.tools.rattle.ide.RattleBundle
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import java.io.File

/** Settings | Languages & Frameworks | Rattle: the tools, and what the editor asks of them. */
class RattleSettingsConfigurable(private val project: Project) : BoundConfigurable("Rattle") {
    override fun createPanel(): DialogPanel {
        val toolchain = RattleToolchain.of(project)
        val paths = toolchain.settings

        fun found(file: File?): String = file?.path?.let { RattleBundle.message("settings.configurable.found", it) } ?: RattleBundle.message("settings.configurable.not.found")

        return panel {
            group(RattleBundle.message("settings.configurable.toolchain")) {
                row(RattleBundle.message("settings.configurable.rattles.repository")) {
                    textFieldWithBrowseButton(FileChooserDescriptorFactory.singleDir().withTitle(RattleBundle.message("settings.configurable.rattles.repository.title")), project)
                        .bindText(paths::sources)
                        .align(AlignX.FILL)
                        .comment(RattleBundle.message("settings.configurable.the.checkout.that.holds.code.rattle.code", found(toolchain.sources())))
                }
                row("bazel:") {
                    textFieldWithBrowseButton(FileChooserDescriptorFactory.singleFile().withTitle("Bazel"), project)
                        .bindText(paths::bazel)
                        .align(AlignX.FILL)
                        .comment(RattleBundle.message("settings.configurable.empty.code.bazel.code.or.code.bazelisk", found(toolchain.bazel())))
                }
                row("rattle:") {
                    textFieldWithBrowseButton(FileChooserDescriptorFactory.singleFile().withTitle(RattleBundle.message("settings.configurable.the.rattle.compiler")), project)
                        .bindText(paths::rattle)
                        .align(AlignX.FILL)
                        .comment(RattleBundle.message("settings.configurable.empty.code.rattle.code.on.path.or", found(toolchain.rattle())))
                }
                row("antt:") {
                    textFieldWithBrowseButton(FileChooserDescriptorFactory.singleFile().withTitle("AnTT"), project)
                        .bindText(paths::antt)
                        .align(AlignX.FILL)
                        .comment(RattleBundle.message("settings.configurable.empty.code.antt.code.on.path.or", found(toolchain.antt())))
                }
                row("rattle_format:") {
                    textFieldWithBrowseButton(FileChooserDescriptorFactory.singleFile().withTitle(RattleBundle.message("settings.configurable.rattles.formatter")), project)
                        .bindText(paths::format)
                        .align(AlignX.FILL)
                        .comment(RattleBundle.message("settings.configurable.empty.code.rattle.format.code.on.path", found(toolchain.format())))
                }
            }
            group(RattleBundle.message("settings.configurable.editor")) {
                row {
                    checkBox(RattleBundle.message("settings.configurable.check.antt.files.with.antt.as.they"))
                        .bindSelected(paths::checkAntt)
                        .comment(RattleBundle.message("settings.configurable.runs.code.antt.check.allow.holes.code"))
                }
                row {
                    checkBox(RattleBundle.message("settings.configurable.reformat.code.uses.rattle.format.and.antt"))
                        .bindSelected(paths::formatWithTools)
                        .comment(RattleBundle.message("settings.configurable.for.a.whole.file.where.the.tool"))
                }
            }
        }
    }
}
