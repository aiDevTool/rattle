package ai.dev.tools.rattle.ide.inspections

import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.antt.psi.AnttNamedDecl
import ai.dev.tools.rattle.antt.psi.AnttNameRef
import ai.dev.tools.rattle.antt.psi.AnttUseDecl
import ai.dev.tools.rattle.antt.resolve.AnttScope
import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.psi.RtAnttBlock
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtModDecl
import ai.dev.tools.rattle.resolve.RtAnttBridge
import ai.dev.tools.rattle.resolve.RtClauseChainReference
import ai.dev.tools.rattle.resolve.RtCrates
import ai.dev.tools.rattle.resolve.RtGhostItemReference
import ai.dev.tools.rattle.resolve.RtGhostPathReference
import ai.dev.tools.rattle.resolve.RtModules
import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.LocalQuickFix
import com.intellij.codeInspection.ProblemDescriptor
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.PsiReference

/**
 * Whether a module surely has no such name. It may have one that is not in sight if it passes on, with
 * `use *`, the names of a module that is not here, such as one of a library that the project has no text
 * of. A name that the module has, but that leads on to such a library, is there too.
 */
internal object AnttModules {
    fun lacks(target: PsiElement, name: String, seen: MutableSet<PsiElement> = HashSet()): Boolean {
        val container = when {
            target is AnttFile -> target
            target is AnttDefinedName -> (target.parent as? AnttNamedDecl)?.block
            else -> null
        } ?: return false
        if (!seen.add(container)) return true
        val table = AnttScope.table(container)
        if (name in table.entries) return false
        for (glob in table.globs) {
            val last = glob.path?.segments?.lastOrNull() ?: return false
            val modules = targets(last.reference)
            if (modules.isEmpty() || modules.any { !lacks(it, name, seen) }) return false
        }
        return true
    }

    fun targets(reference: PsiReference?): List<PsiElement> =
        (reference as? PsiPolyVariantReference)?.multiResolve(false)?.mapNotNull { it.element }.orEmpty()
}

/**
 * A module or a name of an import that is not there: in a `use` line of AnTT, in a `ghost { from .. use .. };`
 * of Rattle, and after `specs.` in a clause. Nothing is said of a path whose first name is unknown, since
 * that is a library whose text the project may not have.
 */
class AnttUnresolvedImportInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        val file = holder.file
        if (file !is AnttFile && file !is RtFile) return PsiElementVisitor.EMPTY_VISITOR
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                when (element) {
                    is AnttUseDecl -> use(element)
                    is RtAnttBlock -> block(element)
                }
            }

            private fun use(decl: AnttUseDecl) {
                val segments = decl.path?.segments ?: return
                var modules: List<PsiElement> = emptyList()
                for ((index, segment) in segments.withIndex()) {
                    modules = AnttModules.targets(segment.reference)
                    if (modules.isEmpty()) {
                        if (index > 0) noModule(segment, segment.referenceName, segments.take(index).joinToString(".") { it.referenceName })
                        return
                    }
                }
                if (!decl.isFrom) return
                val path = segments.joinToString(".") { it.referenceName }
                for (item in decl.items) {
                    if (item.isGlob) continue
                    val name: AnttNameRef = item.nameRef ?: continue
                    if (modules.all { AnttModules.lacks(it, name.referenceName) } && AnttModules.targets(name.reference).isEmpty()) {
                        holder.registerProblem(name, RattleBundle.message("unresolved.inspections.no.in.module", name.referenceName, path), ProblemHighlightType.LIKE_UNKNOWN_SYMBOL)
                    }
                }
            }

            private fun noModule(at: PsiElement, name: String, outer: String) {
                holder.registerProblem(at, RattleBundle.message("unresolved.inspections.no.module.in", name, outer), ProblemHighlightType.LIKE_UNKNOWN_SYMBOL)
            }

            private fun block(block: RtAnttBlock) {
                var pathKnown = false
                var modules: List<PsiElement> = emptyList()
                for (reference in block.references) {
                    when (reference) {
                        is RtGhostPathReference -> {
                            if (reference.index == 0) pathKnown = true
                            if (!pathKnown) continue
                            modules = AnttModules.targets(reference)
                            if (modules.isEmpty()) {
                                pathKnown = false
                                if (reference.index > 0) {
                                    val outer = reference.names.take(reference.index).joinToString(".")
                                    holder.registerProblem(
                                        block, RattleBundle.message("unresolved.inspections.no.module.in", reference.names[reference.index], outer),
                                        ProblemHighlightType.LIKE_UNKNOWN_SYMBOL, reference.rangeInElement,
                                    )
                                }
                            }
                        }
                        is RtGhostItemReference -> {
                            if (!pathKnown || reference.index != 0) continue
                            if (modules.any { !AnttModules.lacks(it, reference.import.item[0].name) }) continue
                            if (AnttModules.targets(reference).isNotEmpty()) continue
                            val path = reference.import.path.joinToString(".") { it.name }
                            holder.registerProblem(
                                block, RattleBundle.message("unresolved.inspections.no.in.module", reference.import.item[0].name, path),
                                ProblemHighlightType.LIKE_UNKNOWN_SYMBOL, reference.rangeInElement,
                            )
                        }
                        is RtClauseChainReference -> {
                            if (reference.index != 1 || reference.names[0] != RtAnttBridge.SPECS) continue
                            val specs = RtAnttBridge.specs(block) ?: continue
                            if (!AnttModules.lacks(specs, reference.names[1]) || AnttModules.targets(reference).isNotEmpty()) continue
                            // A name alone may be defined there; one before a dot is a module.
                            val fixes = if (reference.names.size == 2) arrayOf<LocalQuickFix>(CreateSpecFix(reference.names[1])) else emptyArray()
                            holder.registerProblem(
                                block, RattleBundle.message("unresolved.inspections.no.in.the.crates.specs", reference.names[1]),
                                ProblemHighlightType.LIKE_UNKNOWN_SYMBOL, reference.rangeInElement, *fixes,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Starts a definition in the crate's `specs/Lib.antt`, with holes for its type and its body. */
private class CreateSpecFix(private val name: String) : LocalQuickFix {
    override fun getFamilyName(): String = RattleBundle.message("unresolved.inspections.create.the.definition.in.the.crates.specs")

    override fun getName(): String = RattleBundle.message("unresolved.inspections.create.in.specs.lib.antt", name)

    override fun generatePreview(project: Project, previewDescriptor: ProblemDescriptor): com.intellij.codeInsight.intention.preview.IntentionPreviewInfo =
        com.intellij.codeInsight.intention.preview.IntentionPreviewInfo.EMPTY

    override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
        val specs = RtAnttBridge.specs(descriptor.psiElement ?: return) ?: return
        val file = specs.virtualFile ?: return
        val document = com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(file) ?: return
        val documents = com.intellij.psi.PsiDocumentManager.getInstance(project)
        documents.doPostponedOperationsAndUnblockDocument(document)
        val all = document.charsSequence
        val gap = if (all.isEmpty() || all.endsWith("\n\n")) "" else if (all.endsWith("\n")) "\n" else "\n\n"
        val written = ai.dev.tools.rattle.antt.resolve.AnttNames.spell(name)
        val text = "abbrev pub $written : ?\n$written = ?\n"
        val at = document.textLength + gap.length + text.indexOf('?')
        document.insertString(document.textLength, gap + text)
        documents.commitDocument(document)
        if (!com.intellij.openapi.application.ApplicationManager.getApplication().isUnitTestMode) {
            com.intellij.openapi.fileEditor.OpenFileDescriptor(project, file, at).navigate(true)
        }
    }
}

/** `mod name;` with no `name.rt` and no `name/mod.rt`. */
class RattleMissingModuleFileInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        if (holder.file !is RtFile) return PsiElementVisitor.EMPTY_VISITOR
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (element !is RtModDecl || RtCrates.hasFile(element)) return
                val name = element.name ?: return
                val at = element.nameIdentifier ?: return
                val hasPath = element.attributes.any { it.attributeName == "path" }
                if (hasPath) {
                    holder.registerProblem(at, RattleBundle.message("unresolved.inspections.no.file.at.the.path.of.module", name), ProblemHighlightType.LIKE_UNKNOWN_SYMBOL)
                } else {
                    holder.registerProblem(
                        at, RattleBundle.message("unresolved.inspections.no.file.for.module.neither.rt.nor", name),
                        ProblemHighlightType.LIKE_UNKNOWN_SYMBOL, CreateModuleFileFix(name),
                    )
                }
            }
        }
    }

    private class CreateModuleFileFix(private val name: String) : LocalQuickFix {
        override fun getFamilyName(): String = RattleBundle.message("unresolved.inspections.create.the.modules.file")

        override fun getName(): String = RattleBundle.message("unresolved.inspections.create.file.rt", name)

        override fun startInWriteAction(): Boolean = true

        override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
            val declaration = descriptor.psiElement?.parent as? RtModDecl ?: return
            val place = RtModules.containing(declaration)?.let(RtCrates::childPlace) ?: return
            var directory = place.first
            for (folder in place.second) directory = directory.findChild(folder) ?: directory.createChildDirectory(this, folder)
            val file = directory.findChild("$name.rt") ?: directory.createChildData(this, "$name.rt")
            if (!com.intellij.openapi.application.ApplicationManager.getApplication().isUnitTestMode) {
                OpenFileDescriptor(project, file).navigate(true)
            }
        }

        // It makes a file, which a preview has no way to show.
        override fun generatePreview(project: Project, previewDescriptor: ProblemDescriptor): com.intellij.codeInsight.intention.preview.IntentionPreviewInfo =
            com.intellij.codeInsight.intention.preview.IntentionPreviewInfo.EMPTY
    }
}

/** `mod Name` of an AnTT file with neither `Name.antt` nor `Name/Lib.antt` among the module's children. */
class AnttMissingModuleFileInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        val file = holder.file as? AnttFile ?: return PsiElementVisitor.EMPTY_VISITOR
        val virtual = ai.dev.tools.rattle.antt.project.AnttProjects.virtualFile(file) ?: return PsiElementVisitor.EMPTY_VISITOR
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (element !is AnttNamedDecl || element.parent !is AnttFile) return
                val type = element.node.elementType
                if (type !== ai.dev.tools.rattle.antt.psi.AnttElementTypes.MOD_DECL && type !== ai.dev.tools.rattle.antt.psi.AnttElementTypes.MODULE_DECL) return
                // With `where` the module is written here: a block, or the head of the file itself.
                if (element.isNamedBlock || element.node.findChildByType(ai.dev.tools.rattle.antt.lexer.AnttTokens.WHERE) != null) return
                val defined = element.definedName ?: return
                val name = defined.name
                if (name == "Lib" || name == "_" || ai.dev.tools.rattle.antt.project.AnttProjects.child(virtual, name) != null) return
                holder.registerProblem(
                    defined, RattleBundle.message("unresolved.inspections.no.file.for.module.neither.antt.nor", name),
                    ProblemHighlightType.LIKE_UNKNOWN_SYMBOL, CreateAnttModuleFix(name),
                )
            }
        }
    }

    private class CreateAnttModuleFix(private val name: String) : LocalQuickFix {
        override fun getFamilyName(): String = RattleBundle.message("unresolved.inspections.create.the.modules.file")

        override fun getName(): String = RattleBundle.message("unresolved.inspections.create.file.antt", name)

        override fun generatePreview(project: Project, previewDescriptor: ProblemDescriptor): com.intellij.codeInsight.intention.preview.IntentionPreviewInfo =
            com.intellij.codeInsight.intention.preview.IntentionPreviewInfo.EMPTY

        override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
            val file = descriptor.psiElement?.containingFile?.virtualFile ?: return
            val parent = file.parent ?: return
            // The children of `A.antt` are in `A/`, and those of `Lib.antt` beside it.
            val folder = if (file.name == "Lib.antt") parent else parent.findChild(file.nameWithoutExtension) ?: parent.createChildDirectory(this, file.nameWithoutExtension)
            val created = folder.findChild("$name.antt") ?: folder.createChildData(this, "$name.antt")
            if (!com.intellij.openapi.application.ApplicationManager.getApplication().isUnitTestMode) {
                OpenFileDescriptor(project, created).navigate(true)
            }
        }
    }
}
