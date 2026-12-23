package ai.dev.tools.rattle.ide.intentions

import ai.dev.tools.rattle.antt.resolve.AnttNames
import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtTraitItem
import ai.dev.tools.rattle.resolve.RtAnttBridge
import ai.dev.tools.rattle.resolve.RtCrates
import ai.dev.tools.rattle.resolve.RtProofs
import com.intellij.codeInsight.intention.impl.BaseIntentionAction
import com.intellij.codeInsight.intention.preview.IntentionPreviewInfo
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil

/** What the build calls a function, and where its crate keeps its AnTT. */
internal class Generated(val function: RtFunction, val name: String, val crate: String, val folder: VirtualFile) {
    /** The name as a definition of AnTT writes it: between marks if it is a reserved word. */
    val defined: String get() = AnttNames.spell(name)

    companion object {
        private val WORD = Regex("[A-Za-z_][A-Za-z_0-9]*")

        /** For the function whose `fn` or name is at the caret, if the build's name for it is plain to tell. */
        fun at(editor: Editor, file: PsiFile): Generated? {
            if (file !is RtFile) return null
            val offset = editor.caretModel.offset
            for (at in intArrayOf(offset, offset - 1)) {
                val leaf = (if (at >= 0) file.findElementAt(at) else null) ?: continue
                val type = leaf.node.elementType
                if (type !== RtTokens.FN && type !== RtTokens.IDENTIFIER) continue
                val function = leaf.parent as? RtFunction ?: continue
                of(function)?.let { return it }
            }
            return null
        }

        fun of(function: RtFunction): Generated? {
            val own = function.name ?: return null
            if (function.block == null) return null
            val file = function.containingFile?.originalFile as? RtFile ?: return null
            val folder = RtAnttBridge.crateFolder(function) ?: return null
            val crate = RtCrates.crateName(file) ?: return null
            val path = RtCrates.modulePath(function)?.split("::") ?: return null
            val parts = ArrayList(path.drop(1))
            val owner = function.owner
            when (owner) {
                is RtTraitItem -> return null
                is RtImplItem -> {
                    // A type with arguments has them in the name too, in a way that is the build's to say.
                    val type = owner.selfType?.text ?: return null
                    if (!WORD.matches(type) || owner.node.findChildByType(RtElementTypes.TYPE_PARAMETER_LIST) != null) return null
                    parts += "impl"
                    val trait = owner.traitRef?.text
                    if (trait != null) {
                        if (!WORD.matches(trait)) return null
                        parts += trait
                        parts += "for"
                    }
                    parts += type
                }
                null -> if (function.parent !is RtFile && function.parent?.parent?.node?.elementType !== RtElementTypes.MOD_ITEM) return null
            }
            parts += own
            val name = parts.joinToString("-")
            // The name has to lead back to the function, as the names of the build do.
            val root = RtCrates.rootOf(file) ?: return null
            if (RtAnttBridge.generated(root, "$name-needs").none { it.isEquivalentTo(function) }) return null
            return Generated(function, name, crate, folder)
        }
    }
}

/** Writes into the AnTT files of a crate. */
object AnttFileWriter {
    /** Adds [text] to the file at [path] under the crate's folder, which starts with [head] if it is new. */
    fun append(project: Project, folder: VirtualFile, path: String, head: String, imports: List<String>, text: String) {
        val names = path.split('/')
        val directory = VfsUtil.createDirectoryIfMissing(folder, names.dropLast(1).joinToString("/")) ?: return
        var file = directory.findChild(names.last())
        if (file == null) {
            file = directory.createChildData(this, names.last())
            VfsUtil.saveText(file, head)
        }
        val document = FileDocumentManager.getInstance().getDocument(file) ?: return
        val documents = PsiDocumentManager.getInstance(project)
        documents.doPostponedOperationsAndUnblockDocument(document)
        for (line in imports) {
            if (document.charsSequence.lines().any { it.trim() == line }) continue
            // After the imports that the file has, or else after its `mod .. where` line.
            val lines = document.charsSequence.lines()
            var after = maxOf(
                lines.indexOfLast { it.startsWith("from ") || it.startsWith("use ") },
                lines.indexOfLast { it.startsWith("mod ") && it.trimEnd().endsWith("where") },
            )
            if (after < 0) {
                document.insertString(0, line + "\n\n")
            } else {
                // An import of several lines ends where the indented lines after it do.
                while (after + 1 < lines.size && lines[after + 1].startsWith(" ") && lines[after + 1].isNotBlank()) after++
                val blank = if (lines[after].startsWith("mod ")) "\n" else ""
                document.insertString(document.getLineEndOffset(after), "\n" + blank + line)
            }
        }
        val all = document.charsSequence
        val gap = when {
            all.isEmpty() -> ""
            all.endsWith("\n\n") -> ""
            all.endsWith("\n") -> "\n"
            else -> "\n\n"
        }
        val start = document.textLength + gap.length
        document.insertString(document.textLength, gap + text)
        documents.commitDocument(document)
        FileDocumentManager.getInstance().saveDocument(document)
        val hole = text.indexOf('?').coerceAtLeast(0)
        if (!ApplicationManager.getApplication().isUnitTestMode) {
            OpenFileDescriptor(project, file, start + hole).navigate(true)
        }
    }
}

/** An intention that writes into a file of the crate's `proofs` or `specs`, and opens it there. */
abstract class RattleAnttFileIntention(private val family: String) : BaseIntentionAction() {
    override fun getFamilyName(): String = family

    override fun generatePreview(project: Project, editor: Editor, file: PsiFile): IntentionPreviewInfo = IntentionPreviewInfo.EMPTY

    protected fun append(project: Project, folder: VirtualFile, path: String, head: String, imports: List<String>, text: String) =
        AnttFileWriter.append(project, folder, path, head, imports, text)

    protected fun textOf(folder: VirtualFile, path: String): String? =
        folder.findFileByRelativePath(path)?.let { FileDocumentManager.getInstance().getDocument(it)?.text ?: VfsUtilCore.loadText(it) }
}

/** The start of a function's answer in `proofs/Lib.antt`. */
class CreateProofIntention : RattleAnttFileIntention(RattleBundle.message("proof.intentions.create.a.proof.for.a.function")) {
    override fun isAvailable(project: Project, editor: Editor?, file: PsiFile?): Boolean {
        val generated = Generated.at(editor ?: return false, file ?: return false) ?: return false
        // What answers for it already has the goals in its type.
        if (RtProofs.of(generated.function).any { it.parent?.text?.contains("-needs") == true }) return false
        text = RattleBundle.message("proof.intentions.create.a.proof.of.in.proofs.lib", generated.function.name)
        return true
    }

    override fun invoke(project: Project, editor: Editor?, file: PsiFile?) {
        val generated = Generated.at(editor ?: return, file ?: return) ?: return
        val needs = "Rattle.${generated.crate}.crate.needs"
        val head = "from RattleGenerated.Prelude use ThisTarget\nmod proofs ⦃this_target : ThisTarget⦄ where\n\nuse $needs as needs\n"
        val existing = textOf(generated.folder, PATH)
        val short = existing == null || existing.lines().any { it.trim() == "use $needs as needs" }
        val goals = (if (short) "needs" else needs) + "." + generated.name + "-needs"
        val generic = generated.function.typeParameterList?.node?.findChildByType(RtElementTypes.TYPE_PARAMETER) != null
        val text = if (generic) {
            "pub ${generated.defined} {𝓁} : (generics : _) → $goals {𝓁} generics\n${generated.defined} _ = ?\n"
        } else {
            "pub ${generated.defined} {𝓁} : $goals {𝓁}\n${generated.defined} = ?\n"
        }
        append(project, generated.folder, PATH, head, emptyList(), text)
    }

    private companion object {
        const val PATH = "proofs/Lib.antt"
    }
}

/** The invariants of a function's loops in `proofs/Invariants.antt`, each to fill in. */
class CreateInvariantsIntention : RattleAnttFileIntention(RattleBundle.message("proof.intentions.create.the.invariants.of.a.functions.loops")) {
    private fun loops(function: RtFunction): List<String> {
        val found = LinkedHashSet<String>()
        PsiTreeUtil.processElements(function) { element: PsiElement ->
            if (RtProofs.isLoop(element) && PsiTreeUtil.getParentOfType(element, RtFunction::class.java) === function) {
                RtProofs.loopName(element)?.let { found += it }
            }
            true
        }
        return found.toList()
    }

    override fun isAvailable(project: Project, editor: Editor?, file: PsiFile?): Boolean {
        val generated = Generated.at(editor ?: return false, file ?: return false) ?: return false
        if (loops(generated.function).isEmpty()) return false
        if (RtProofs.of(generated.function).any { it.parent?.text?.contains("-given") == true }) return false
        text = RattleBundle.message("proof.intentions.create.the.invariants.of.in.proofs.invariants", generated.function.name)
        return true
    }

    override fun invoke(project: Project, editor: Editor?, file: PsiFile?) {
        val generated = Generated.at(editor ?: return, file ?: return) ?: return
        val given = "${generated.name}-given"
        val head = "from RattleGenerated.Prelude use ThisTarget\nmod invariants ⦃this_target : ThisTarget⦄ where\n"
        val text = StringBuilder("abbrev pub ${generated.defined} {𝓁} : $given {𝓁, _}\n${generated.defined} = record {\n")
        for (loop in loops(generated.function)) text.append("  loop-").append(loop).append(" = λ now. ?;\n")
        text.append("}\n")
        append(project, generated.folder, "proofs/Invariants.antt", head, listOf("from Rattle.${generated.crate}.crate.given use $given"), text.toString())
    }
}
