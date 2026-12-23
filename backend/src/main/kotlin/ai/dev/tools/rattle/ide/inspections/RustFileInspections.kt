package ai.dev.tools.rattle.ide.inspections

import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.project.RtBuildFile
import ai.dev.tools.rattle.psi.RtAttribute
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtPsiFactory
import ai.dev.tools.rattle.resolve.RtCrates
import com.intellij.codeInspection.InspectionManager
import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.LocalQuickFix
import com.intellij.codeInspection.ProblemDescriptor
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.SyntaxTraverser
import com.intellij.psi.tree.TokenSet

/**
 * A `.rs` file of a crate of Rattle is in the Rust dialect, and can't have a contract or ghost code: a
 * clause, a ghost field or member, a level, `prove!`. The compiler refuses each; this marks them before
 * it runs. The file is whatever the IDE takes a `.rs` file for, so its text is read here as Rattle's.
 */
class RattleRustFileContractInspection : LocalInspectionTool() {
    override fun checkFile(file: PsiFile, manager: InspectionManager, isOnTheFly: Boolean): Array<ProblemDescriptor>? {
        if (file is RtFile || !file.name.endsWith(".rs")) return null
        val virtual = file.originalFile.virtualFile ?: return null
        if (!isOfRattle(virtual)) return null
        val text = file.viewProvider.contents
        // Nearly no `.rs` file has one of these words, and then it is not parsed.
        if (WORDS.none { text.contains(it) } && !TARGET.containsMatchIn(text) && !text.contains('#')) return null
        val found = contracts(file.project, text.toString())
        if (found.isEmpty()) return null
        return found.map { (range, message) ->
            val fixes = if (message == MESSAGE) arrayOf<LocalQuickFix>(RenameToRattleFix()) else emptyArray()
            manager.createProblemDescriptor(file, range, message, ProblemHighlightType.GENERIC_ERROR, isOnTheFly, *fixes)
        }.toTypedArray()
    }

    /** Renames the file to `.rt` and says at its top that it stays in the Rust dialect. */
    private class RenameToRattleFix : LocalQuickFix {
        override fun getFamilyName(): String = RattleBundle.message("rust.file.inspections.rename.to.rt.and.add.dialect.rust")

        override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
            val file = descriptor.psiElement?.containingFile ?: return
            val virtual = file.virtualFile ?: return
            val document = PsiDocumentManager.getInstance(project).getDocument(file) ?: return
            val text = document.charsSequence
            if (!text.contains(ATTRIBUTE)) document.insertString(attributePlace(text), "$ATTRIBUTE\n")
            PsiDocumentManager.getInstance(project).commitDocument(document)
            virtual.rename(this, virtual.nameWithoutExtension + ".rt")
        }
    }

    companion object {
        val MESSAGE: String get() = RattleBundle.message("rust.file.inspections.a.rs.file.cant.have.a.contract")
        val DIALECT_MESSAGE: String get() = RattleBundle.message("rust.file.inspections.a.rs.files.name.already.picks.its")
        const val ATTRIBUTE: String = "#![dialect(Rust)]"

        private val WORDS = listOf(
            "requires", "ensures", "ghost", "panics_only_if", "total_if", "always", "canceled", "spec", "level", "prove!",
        )

        /** `for "x86-64-v3" { .. }`, the clause with no word of its own. */
        private val TARGET = Regex("""\bfor\s*"""")

        private val NAMES = Regex("""\b(requires|ensures|ghost)\b""")

        /** The attributes that only proofs read. */
        private val CONTRACT_ATTRIBUTES = setOf("never_panics", "partial", "total", "unconfined")

        private val CONTRACTS = TokenSet.create(
            RtElementTypes.CLAUSE, RtElementTypes.GHOST_FIELD, RtElementTypes.GHOST_ITEM, RtElementTypes.GHOST_USE,
            RtElementTypes.LEVEL_PARAMETER, RtElementTypes.PROVE_EXPR,
        )

        /** Whether a file is of a crate that Rattle builds: its `BUILD.bazel` has a rule of Rattle's. */
        fun isOfRattle(file: VirtualFile): Boolean {
            var folder = file.parent
            while (folder != null) {
                val build = RtBuildFile.FILE_NAMES.firstNotNullOfOrNull { folder!!.findChild(it) }
                if (build != null) {
                    val rules = try {
                        RtBuildFile.parse(VfsUtilCore.loadText(build))
                    } catch (e: java.io.IOException) {
                        return false
                    }
                    return rules.any { it.kind.startsWith("rattle_") }
                }
                folder = folder.parent
            }
            // With no build file: a file beside Rattle's own.
            return RtCrates.rootFile(file) != null
        }

        /**
         * Where the text has a contract or ghost code, or an attribute that a `.rs` file may not have, each
         * with its message. One inside another is not repeated.
         *
         * As in the compiler's `driver/src/modules/rs_files.rt`: in a `.rs` file `requires`, `ensures` and
         * `ghost` are names, so the text is first read with them as names. If that reading has errors, the
         * words may have been meant as Rattle's, and what they then make is reported.
         */
        fun contracts(project: Project, text: String): List<Pair<TextRange, String>> {
            val asNames = RtPsiFactory.createFile(project, NAMES.replace(text) { it.value.dropLast(1) + "_" })
            val found = contractsIn(asNames)
            val errors = errorsIn(asNames)
            if (errors > 0) {
                val asRattle = RtPsiFactory.createFile(project, text)
                val meant = contractsIn(asRattle)
                if (meant.isNotEmpty() && errorsIn(asRattle) < errors) return meant.map { it to MESSAGE }
            }
            val result = found.mapTo(ArrayList()) { it to MESSAGE }
            if (found.isEmpty() && errors == 0) {
                for (attribute in SyntaxTraverser.psiTraverser(asNames).filter(RtAttribute::class.java)) {
                    val name = attribute.attributeName ?: continue
                    val message = if (name == "dialect") DIALECT_MESSAGE else if (name in CONTRACT_ATTRIBUTES) MESSAGE else continue
                    val at = PsiTreeUtil.findChildOfType(attribute, RtPath::class.java) ?: attribute
                    result += at.textRange to message
                }
            }
            return result
        }

        private fun errorsIn(file: PsiFile): Int = SyntaxTraverser.psiTraverser(file).filter(PsiErrorElement::class.java).size()

        private fun contractsIn(file: PsiFile): List<TextRange> {
            val found = ArrayList<TextRange>()
            for (element in SyntaxTraverser.psiTraverser(file)) {
                if (element.node.elementType !in CONTRACTS) continue
                val range = element.textRange
                if (found.none { it.contains(range) }) found += range
            }
            return found
        }

        /** After the comments and inner attributes at the file's top. */
        fun attributePlace(text: CharSequence): Int {
            var place = 0
            var i = 0
            while (i < text.length) {
                val end = text.indexOf('\n', i).let { if (it < 0) text.length else it + 1 }
                val line = text.subSequence(i, end).trim()
                if (line.startsWith("//") && !line.startsWith("///") || line.startsWith("#!") || line.isEmpty()) {
                    if (line.isNotEmpty()) place = end
                    i = end
                } else {
                    break
                }
            }
            return place
        }
    }
}
