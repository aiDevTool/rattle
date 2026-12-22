package ai.dev.tools.rattle.tools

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

        fun found(file: File?): String = file?.path?.let { "Found: $it" } ?: "Not found"

        return panel {
            group("Toolchain") {
                row("Rattle's repository:") {
                    textFieldWithBrowseButton(FileChooserDescriptorFactory.singleDir().withTitle("Rattle's Repository"), project)
                        .bindText(paths::sources)
                        .align(AlignX.FILL)
                        .comment("The checkout that holds <code>rattle/</code> and <code>antt/</code>. Empty: the project's folder, or one above or in it. ${found(toolchain.sources())}")
                }
                row("bazel:") {
                    textFieldWithBrowseButton(FileChooserDescriptorFactory.singleFile().withTitle("Bazel"), project)
                        .bindText(paths::bazel)
                        .align(AlignX.FILL)
                        .comment("Empty: <code>bazel</code> or <code>bazelisk</code> on PATH. ${found(toolchain.bazel())}")
                }
                row("rattle:") {
                    textFieldWithBrowseButton(FileChooserDescriptorFactory.singleFile().withTitle("The Rattle Compiler"), project)
                        .bindText(paths::rattle)
                        .align(AlignX.FILL)
                        .comment("Empty: <code>rattle</code> on PATH, or <code>rattle/build/rattle</code> of the repository. ${found(toolchain.rattle())}")
                }
                row("antt:") {
                    textFieldWithBrowseButton(FileChooserDescriptorFactory.singleFile().withTitle("AnTT"), project)
                        .bindText(paths::antt)
                        .align(AlignX.FILL)
                        .comment("Empty: <code>antt</code> on PATH, or <code>antt/target/release/antt</code> of the repository. ${found(toolchain.antt())}")
                }
                row("rattle_format:") {
                    textFieldWithBrowseButton(FileChooserDescriptorFactory.singleFile().withTitle("Rattle's Formatter"), project)
                        .bindText(paths::format)
                        .align(AlignX.FILL)
                        .comment("Empty: <code>rattle_format</code> on PATH, or what <code>bazel build //tools/format/cli:rattle_format</code> leaves in the repository. ${found(toolchain.format())}")
                }
            }
            group("Editor") {
                row {
                    checkBox("Check AnTT files with antt as they are edited")
                        .bindSelected(paths::checkAntt)
                        .comment("Runs <code>antt check --allow-holes</code> on a saved file of a library that has an <code>antt-project.json</code>, and shows its errors and the goals of its holes.")
                }
                row {
                    checkBox("Reformat Code uses rattle_format and antt fmt")
                        .bindSelected(paths::formatWithTools)
                        .comment("For a whole file, where the tool is found. Otherwise the plugin's own formatter lays out the code.")
                }
            }
        }
    }
}
