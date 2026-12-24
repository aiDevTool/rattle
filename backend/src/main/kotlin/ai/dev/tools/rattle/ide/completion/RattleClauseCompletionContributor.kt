package ai.dev.tools.rattle.ide.completion

import ai.dev.tools.rattle.lang.kindText
import ai.dev.tools.rattle.lang.RattleKinds
import ai.dev.tools.rattle.antt.resolve.AnttResolveContext
import ai.dev.tools.rattle.antt.resolve.AnttResolver
import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.ide.antt.AnttLookups
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtAnttBlock
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtClause
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtGhostUse
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.resolve.RtAnttBridge
import ai.dev.tools.rattle.resolve.RtClauseReferences
import ai.dev.tools.rattle.resolve.RtContainers
import ai.dev.tools.rattle.resolve.RtLexicalScope
import ai.dev.tools.rattle.resolve.RtNamespace
import ai.dev.tools.rattle.resolve.RtProofState
import ai.dev.tools.rattle.resolve.RtResolveContext
import ai.dev.tools.rattle.types.RtClauseView
import ai.dev.tools.rattle.types.RtTyping
import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.PrioritizedLookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil

/**
 * What can be written in the AnTT text of a clause: the function's parameters, `result`, the names of the
 * crate's `specs` after `specs.`, its types after `types.`, and what the file's `ghost` items bring.
 */
class RattleClauseCompletionContributor : CompletionContributor() {
    override fun fillCompletionVariants(parameters: CompletionParameters, result: CompletionResultSet) {
        val position = parameters.position
        if (position.node.elementType !== RtTokens.ANTT_CODE) return
        val block = position.parent as? RtAnttBlock ?: return
        val holder = block.parent ?: return
        val type = holder.node.elementType
        if (type !== RtElementTypes.CLAUSE && type !== RtElementTypes.GHOST_FIELD && type !== RtElementTypes.PROVE_EXPR) return
        val text = position.text
        val caret = (parameters.offset - position.textRange.startOffset).coerceIn(0, text.length)
        var start = caret
        while (start > 0 && isNamePart(text[start - 1])) start--
        val matching = result.withPrefixMatcher(text.substring(start, caret))
        val seen = HashSet<String>()
        fun add(name: String, element: PsiElement?, typeText: String?, priority: Double, tail: String = "") {
            if (!seen.add(name)) return
            val lookup = if (element is RtNamedElement) {
                LookupElementBuilder.createWithSmartPointer(RtClauseReferences.spell(name), element).withIcon(element.getIcon(0)).withTypeText(typeText)
            } else {
                AnttLookups.of(name, element, typeText, tail)
            }
            matching.addElement(PrioritizedLookupElement.withPriority(lookup, priority))
        }

        val chain = chainBefore(text, start)
        if (chain.isNotEmpty()) {
            when (chain[0]) {
                RtAnttBridge.SPECS -> {
                    val context = AnttResolveContext()
                    var targets: List<PsiElement> = listOfNotNull(RtAnttBridge.specs(block))
                    for (name in chain.drop(1)) targets = targets.flatMap { AnttResolver.members(it, name, context) }
                    for (target in targets) {
                        for ((name, entries) in AnttResolver.allMembers(target, context)) add(name, entries.first(), null, 0.0)
                    }
                }
                RtAnttBridge.TYPES -> {
                    val context = RtResolveContext()
                    var targets: List<PsiElement> = listOfNotNull(RtAnttBridge.crateRoot(block))
                    chain.drop(1).forEachIndexed { index, name ->
                        targets = if (index == 0) RtAnttBridge.types(block, name, context) else RtAnttBridge.typeMembers(targets, name, context)
                    }
                    for (target in targets) {
                        for ((name, elements) in RtContainers.allMembers(target, context, associated = false)) {
                            val element = elements.first()
                            if (element is RtFunction) continue
                            add(name, element, (element as? RtNamedElement)?.kindText, 0.0)
                        }
                    }
                }
            }
            if (chain[0] != RtAnttBridge.SPECS && chain[0] != RtAnttBridge.TYPES) {
                // After a variable: `now`, or `old` and `new`, for what a reference points to, and then its fields.
                val variable = RtClauseReferences.resolve(block, chain[0], RtResolveContext()).firstOrNull()
                if (variable != null) {
                    for (member in RtProofState.membersOf(variable, chain.drop(1))) add(member.name, member.element, member.note, 0.0)
                }
            }
            return
        }

        val context = RtResolveContext()
        if (type === RtElementTypes.GHOST_FIELD) {
            // A type's invariant is about its fields.
            for (field in PsiTreeUtil.getChildrenOfTypeAsList(holder.parent, RtNamedElement::class.java)) {
                if (field !== holder && field.node.elementType === RtElementTypes.NAMED_FIELD) field.name?.let { add(it, field, RattleKinds.shown("field"), 5.0) }
            }
        } else {
            for ((name, elements) in RtLexicalScope.visible(block, RtNamespace.VALUES_ONLY, context)) {
                val element = elements.firstOrNull { it is RtBindingPat } ?: continue
                // How the clause sees it: a `u8` as a `ℕ`, and what a `&mut` points to as `x.old` and `x.new`.
                val seen = RtClauseView.ofVariable(RtTyping.typeOfBinding(element as RtBindingPat, context)).render(name)
                add(name, element, seen ?: element.kindText, 5.0)
            }
            val function = PsiTreeUtil.getParentOfType(block, RtFunction::class.java)
            if (function?.selfParameter != null) add("self", null, RattleBundle.message("clause.completion.contributor.the.receiver"), 5.0)
            if (type === RtElementTypes.CLAUSE) {
                for (ghost in PsiTreeUtil.getChildrenOfTypeAsList(holder.parent, RtClause::class.java)) {
                    if (ghost !== holder && ghost.keyword == "ghost") ghost.name?.let { add(it, ghost, "ghost", 5.0) }
                }
                if (function?.returnType != null && (holder as? RtClause)?.keyword != "requires") add("result", null, RattleBundle.message("clause.completion.contributor.what.the.function.returns"), 4.0)
            }
        }
        for (use in PsiTreeUtil.findChildrenOfType(block.containingFile, RtGhostUse::class.java)) {
            for (import in use.anttBlock?.code?.let { RtClauseReferences.ghostImports(it.text) }.orEmpty()) {
                add(import.importedName, RtClauseReferences.ghostTargets(use, import, import.item.size - 1).firstOrNull(), "ghost", 3.0)
            }
        }
        if (RtAnttBridge.specs(block) != null) add(RtAnttBridge.SPECS, null, RattleBundle.message("clause.completion.contributor.the.crates.specs"), 2.0, ".")
        add(RtAnttBridge.TYPES, null, RattleBundle.message("clause.completion.contributor.the.crates.types"), 2.0, ".")
    }

    private fun isNamePart(c: Char): Boolean = !c.isWhitespace() && c !in "\"(),.;@{}«»⦃⦄"

    /** The names before the dot that ends at [start]: `specs` and `linux` for `specs.linux.`. */
    private fun chainBefore(text: String, start: Int): List<String> {
        val names = ArrayList<String>()
        var end = start
        while (end > 0 && text[end - 1] == '.') {
            var from = end - 1
            while (from > 0 && isNamePart(text[from - 1])) from--
            if (from == end - 1) break
            names.add(0, text.substring(from, end - 1))
            end = from
        }
        return names
    }
}
