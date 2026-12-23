package ai.dev.tools.rattle.ide.intentions

import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.index.RtNamesIndex
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtConstant
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtEnumItem
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtItem
import ai.dev.tools.rattle.psi.RtMembers
import ai.dev.tools.rattle.psi.RtModItem
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.psi.RtStaticItem
import ai.dev.tools.rattle.psi.RtStructItem
import ai.dev.tools.rattle.psi.RtTraitItem
import ai.dev.tools.rattle.psi.RtTypeAlias
import ai.dev.tools.rattle.psi.RtUseItem
import ai.dev.tools.rattle.resolve.RtContainers
import ai.dev.tools.rattle.resolve.RtCrates
import ai.dev.tools.rattle.resolve.RtNamespace
import ai.dev.tools.rattle.resolve.RtResolveContext
import ai.dev.tools.rattle.types.RtTy
import ai.dev.tools.rattle.types.RtTyping
import com.intellij.codeInsight.intention.impl.BaseIntentionAction
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.util.PsiTreeUtil

/** `let n = make();` becomes `let n: u8 = make();`, with the type that the plugin finds for the value. */
class SpecifyTypeIntention : RattleIntention(RattleBundle.message("type.intentions.specify.a.variables.type")) {
    override fun change(file: RtFile, leaf: PsiElement): Change? {
        val binding = leaf.parent as? RtBindingPat ?: return null
        if (binding.nameIdentifier !== leaf || !binding.isDeclaration) return null
        val let = binding.parent?.takeIf { it.node.elementType === RtElementTypes.LET_STMT } ?: return null
        if (let.node.getChildren(RtElementTypes.TYPES).isNotEmpty()) return null
        val type = RtTyping.typeOfBinding(binding)
        if (!canBeWritten(type)) return null
        val end = binding.textRange.endOffset
        return Change(RattleBundle.message("type.intentions.specify.the.type.explicitly"), TextRange(end, end), ": ${type.render()}")
    }

    /** A closure's type and one that is partly unknown have no spelling. */
    private fun canBeWritten(type: RtTy): Boolean {
        var whole = true
        type.visit {
            if (it === RtTy.Unknown || it === RtTy.Integer || it === RtTy.Float || it === RtTy.Never || it is RtTy.Function ||
                it is RtTy.Projection || (it is RtTy.Bounded && !it.isDyn)
            ) {
                whole = false
            }
        }
        return whole
    }
}

/** `let n: u8 = make();` becomes `let n = make();`. */
class RemoveTypeIntention : RattleIntention(RattleBundle.message("type.intentions.remove.a.variables.type")) {
    override fun change(file: RtFile, leaf: PsiElement): Change? {
        val let = PsiTreeUtil.findFirstParent(leaf) { it.node?.elementType === RtElementTypes.LET_STMT } ?: return null
        val type = let.node.getChildren(RtElementTypes.TYPES).firstOrNull() ?: return null
        val pattern = let.node.getChildren(RtElementTypes.PATTERNS).firstOrNull() ?: return null
        // Without a value, only the type says what the variable is.
        if (let.node.getChildren(RtElementTypes.EXPRESSIONS).isEmpty()) return null
        val at = leaf.textRange.startOffset
        if (at < pattern.startOffset || at > type.textRange.endOffset) return null
        return Change(RattleBundle.message("type.intentions.remove.the.explicit.type"), TextRange(pattern.textRange.endOffset, type.textRange.endOffset), "")
    }
}

/** Adds the `use` line for a name that the file does not know and another module declares. */
class ImportIntention : BaseIntentionAction() {
    override fun getFamilyName(): String = RattleBundle.message("type.intentions.import.a.name")

    override fun startInWriteAction(): Boolean = false

    private fun pathAt(editor: Editor, file: PsiFile): RtPath? {
        if (file !is RtFile) return null
        val offset = editor.caretModel.offset
        for (at in intArrayOf(offset, offset - 1)) {
            val leaf = if (at >= 0) file.findElementAt(at) else null
            if (leaf?.node?.elementType !== RtTokens.IDENTIFIER) continue
            val path = leaf.parent as? RtPath ?: continue
            if (path.qualifier != null || path.typeQualifier != null || path.isAbsolute) continue
            // Only the first name of `a::b` can be imported.
            var top: RtPath = path
            while (top.parent is RtPath) top = top.parent as RtPath
            if (PsiTreeUtil.getParentOfType(top, RtUseItem::class.java) != null) continue
            val holder = top.parent?.node?.elementType
            if (holder === RtElementTypes.META || holder === RtElementTypes.MACRO_EXPR || holder === RtElementTypes.MACRO_CALL) continue
            return path
        }
        return null
    }

    override fun isAvailable(project: Project, editor: Editor?, file: PsiFile?): Boolean {
        val path = pathAt(editor ?: return false, file ?: return false) ?: return false
        val found = candidates(path)
        if (found.isEmpty()) return false
        text = if (found.size == 1) RattleBundle.message("type.intentions.import.name", found[0]) else RattleBundle.message("type.intentions.import.one.of", path.referenceName)
        return true
    }

    override fun invoke(project: Project, editor: Editor?, file: PsiFile?) {
        if (editor == null || file !is RtFile) return
        val path = pathAt(editor, file) ?: return
        val found = candidates(path)
        when {
            found.isEmpty() -> return
            found.size == 1 || ApplicationManager.getApplication().isUnitTestMode -> add(project, file, found[0])
            else -> JBPopupFactory.getInstance().createPopupChooserBuilder(found)
                .setTitle(RattleBundle.message("type.intentions.import.title"))
                .setItemChosenCallback { add(project, file, it) }
                .createPopup()
                .showInBestPositionFor(editor)
        }
    }

    private fun add(project: Project, file: RtFile, path: String) {
        WriteCommandAction.runWriteCommandAction(project, RattleBundle.message("type.intentions.import.name", path), null, {
            val document = PsiDocumentManager.getInstance(project).getDocument(file) ?: return@runWriteCommandAction
            val uses = file.items.filterIsInstance<RtUseItem>()
            val last = uses.lastOrNull()
            if (last != null) {
                document.insertString(last.textRange.endOffset, "\nuse $path;")
            } else {
                // Before the first item, and so after the file's own attributes and comments.
                val first = file.items.firstOrNull { it.node.elementType !== RtElementTypes.INNER_ATTR }
                val at = first?.textRange?.startOffset ?: 0
                document.insertString(at, "use $path;\n\n")
            }
            PsiDocumentManager.getInstance(project).commitDocument(document)
        }, file)
    }

    companion object {
        private fun isModuleLevel(element: PsiElement): Boolean {
            val parent = element.parent
            return parent is RtFile || (parent is RtMembers && parent.parent is RtModItem)
        }

        /** The paths that would bring the name of an unresolved [path], the shortest first. */
        fun candidates(path: RtPath): List<String> {
            val name = path.referenceName ?: return emptyList()
            val reference = path.reference as? PsiPolyVariantReference ?: return emptyList()
            if (reference.multiResolve(false).isNotEmpty()) return emptyList()
            val project = path.project
            val own = (path.containingFile?.originalFile as? RtFile)?.let { RtCrates.crateName(it) }
            val manager = PsiManager.getInstance(project)
            val wanted = ai.dev.tools.rattle.resolve.RtPathResolver.namespaces(path)
            val context = RtResolveContext()
            val found = LinkedHashSet<String>()
            for (virtual in RtNamesIndex.files(project, RtNamesIndex.ITEM + name).sortedBy { it.path }) {
                val file = manager.findFile(virtual) as? RtFile ?: continue
                if (file == path.containingFile?.originalFile) continue
                val items = PsiTreeUtil.collectElementsOfType(file, RtNamedElement::class.java).filter { item ->
                    item.name == name && isModuleLevel(item) && RtNamespace.fits(item, wanted) &&
                        (item is RtFunction || item is RtStructItem || item is RtEnumItem || item is RtTraitItem || item is RtTypeAlias ||
                            item is RtConstant || item is RtStaticItem)
                }
                for (item in items) {
                    val module = RtCrates.modulePath(item)?.split("::") ?: continue
                    val isOwn = module[0] == own
                    if (!isOwn && !(item as RtItem).isPublic) continue
                    val shortest = shortest(path, item, module, name, context)
                    val segments = if (isOwn) listOf("crate") + shortest.drop(1) else shortest
                    found += (segments + name).joinToString("::")
                }
            }
            return found.sortedWith(compareBy({ it.count { c -> c == ':' } }, { it }))
        }

        /** The first modules of [module] that already pass the name on, as `std::collections` does for `HashMap`. */
        private fun shortest(place: PsiElement, target: PsiElement, module: List<String>, name: String, context: RtResolveContext): List<String> {
            var container: PsiElement = RtCrates.crateNamed(place, module[0]).firstOrNull() ?: return module
            for (depth in 1 until module.size) {
                if (target in RtContainers.members(container, name, RtNamespace.ITEMS, context, associated = false)) return module.take(depth)
                container = RtContainers.members(container, module[depth], RtNamespace.TYPES_ONLY, context, associated = false).firstOrNull()
                    ?: return module
            }
            return module
        }
    }
}
