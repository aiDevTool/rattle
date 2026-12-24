package ai.dev.tools.rattle.ide.antt

import ai.dev.tools.rattle.lang.kindText
import ai.dev.tools.rattle.antt.lexer.AnttTokens
import ai.dev.tools.rattle.antt.project.AnttProjects
import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.antt.psi.AnttElementTypes
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.antt.psi.AnttImportItem
import ai.dev.tools.rattle.antt.psi.AnttModulePath
import ai.dev.tools.rattle.antt.psi.AnttNameRef
import ai.dev.tools.rattle.antt.psi.AnttSignature
import ai.dev.tools.rattle.antt.psi.AnttUseDecl
import ai.dev.tools.rattle.antt.resolve.AnttNameReference
import ai.dev.tools.rattle.antt.resolve.AnttNames
import ai.dev.tools.rattle.antt.resolve.AnttResolveContext
import ai.dev.tools.rattle.antt.resolve.AnttResolver
import ai.dev.tools.rattle.antt.resolve.AnttScope
import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.resolve.RtProofState
import ai.dev.tools.rattle.tools.RattleKnownFacts
import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.PrioritizedLookupElement
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.icons.AllIcons
import com.intellij.openapi.editor.EditorModificationUtil
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil

/**
 * What can be written at the caret of an AnTT file: a module of a path, a name of a `use` line's module,
 * what follows the dot of a module or a type, and in a term the variables and the names in scope.
 */
class AnttCompletionContributor : CompletionContributor() {
    override fun fillCompletionVariants(parameters: CompletionParameters, result: CompletionResultSet) {
        val position = parameters.position
        if (position.containingFile !is AnttFile) return
        if (position.node.elementType !== AnttTokens.NAME) return
        val ref = position.parent as? AnttNameRef ?: return
        // A name of AnTT may hold signs, as `zero-add` and `◌+◌` do, so the word before the caret is all of it.
        val prefix = position.text.substring(0, (parameters.offset - position.textRange.startOffset).coerceIn(0, position.textLength))
        val collector = Collector(result.withPrefixMatcher(prefix))
        val context = AnttResolveContext()
        when (val holder = ref.parent) {
            is AnttModulePath -> path(holder, ref, collector, context)
            is AnttImportItem -> items(holder, collector, context)
            else -> term(ref, collector, context)
        }
    }

    private class Collector(private val result: CompletionResultSet) {
        private val seen = HashSet<String>()

        fun add(name: String, element: PsiElement?, priority: Double = 0.0, typeText: String? = null, tail: String = "") {
            if (name.isEmpty() || !seen.add(name)) return
            result.addElement(PrioritizedLookupElement.withPriority(AnttLookups.of(name, element, typeText, tail), priority))
        }

        fun keyword(word: String, tail: String = " ") {
            if (!seen.add(word)) return
            val element = LookupElementBuilder.create(word).bold().withInsertHandler { context, _ ->
                if (tail.isNotEmpty()) EditorModificationUtil.insertStringAtCaret(context.editor, tail)
            }
            result.addElement(PrioritizedLookupElement.withPriority(element, -10.0))
        }
    }

    // Paths of modules

    private fun path(path: AnttModulePath, ref: AnttNameRef, collector: Collector, context: AnttResolveContext) {
        val segments = path.segments
        val index = segments.indexOf(ref)
        if (index > 0) {
            for (module in AnttResolver.resolve(segments[index - 1], context)) modules(module, collector)
            return
        }
        // The first name: a child or a name of another line, and then a library.
        for (container in AnttScope.containers(path)) {
            for ((name, entries) in AnttScope.table(container).entries) {
                val entry = entries.firstOrNull { it is AnttDefinedName && (it.isModuleLine || it.kind == "module") || it.parent is AnttModulePath }
                if (entry != null && !PsiTreeUtil.isAncestor(path.parent, entry, false)) collector.add(name, entry, 2.0, "module")
            }
        }
        val library = AnttProjects.virtualFile(path)?.let(AnttProjects::libraryOf)
        if (library != null) {
            collector.add(library.name, null, 1.0, RattleBundle.message("antt.completion.contributor.this.library"))
            for (mount in library.mounts.keys) collector.add(mount.first(), null, 1.0, "library")
        }
        collector.add("Prim", null, 0.0, "prelude")
        collector.keyword("package", ".")
    }

    /** The modules below a module: its files, its named blocks, and the modules that it passes on. */
    private fun modules(module: PsiElement, collector: Collector) {
        if (module is AnttFile) {
            val folder = AnttProjects.virtualFile(module)?.let(AnttProjects::childrenFolder)
            for (child in folder?.children.orEmpty()) {
                val name = when {
                    child.isDirectory -> child.name.takeIf { child.findChild(AnttProjects.ROOT_FILE) != null }
                    child.extension == "antt" && child.name != AnttProjects.ROOT_FILE -> child.nameWithoutExtension
                    else -> null
                }
                if (name != null) collector.add(name, null, 1.0, "module")
            }
        }
        for ((name, entries) in AnttResolver.allMembers(module, AnttResolveContext())) {
            val entry = entries.firstOrNull { it is AnttDefinedName && it.kind == "module" || it.parent is AnttModulePath || it is AnttDefinedName && it.parent is AnttUseDecl }
            if (entry != null) collector.add(name, entry, 0.5, "module")
        }
    }

    // Lists of `from .. use`

    private fun items(item: AnttImportItem, collector: Collector, context: AnttResolveContext) {
        val decl = item.parent as? AnttUseDecl ?: return
        val before = item.qualifier
        val bases = if (before != null) {
            before.nameRef?.let { AnttResolver.resolve(it, context) }.orEmpty()
        } else {
            decl.path?.let { AnttResolver.path(it, context).lastOrNull() }.orEmpty()
        }
        val written = decl.items.filter { it !== item }.mapNotNull { it.nameRef?.referenceName }.toSet()
        for (base in bases) {
            for ((name, entries) in AnttResolver.allMembers(base, context)) {
                if (name in written) continue
                val entry = entries.first()
                // A `mod` line is brought by `use a.b`, on a line of its own.
                if (entry is AnttDefinedName && entry.isModuleLine) continue
                collector.add(name, entry)
            }
        }
    }

    // Terms

    private fun term(ref: AnttNameRef, collector: Collector, context: AnttResolveContext) {
        val qualifier = ref.qualifier
        if (qualifier != null) {
            for (target in AnttResolver.resolve(qualifier, context)) {
                for ((name, entries) in AnttResolver.allMembers(target, context)) collector.add(name, entries.first())
                if (target is AnttFile) modules(target, collector)
            }
            // What a proof reads off a record of the build's: `now.count`, `known.args.limit`.
            val own = RtProofState.members(ref)
            for (member in own) collector.add(member.name, member.element, 3.0, member.note)
            // The steps that the last check printed for the function's goals: `known.if-x-y`, `known.push.ensures`.
            val taken = own.map { it.name }.toSet()
            for ((name, note) in RattleKnownFacts.members(ref)) if (name !in taken) collector.add(name, null, 2.5, note)
            return
        }
        variables(ref, collector)
        for (container in AnttScope.containers(ref)) {
            for ((name, entries) in AnttScope.table(container).entries) {
                val entry = entries.first()
                // An operator is listed once, by its whole name, and not by each of its words.
                val whole = (entry as? AnttDefinedName)?.name ?: (entry as? AnttNameRef)?.referenceName
                if (whole != name) continue
                collector.add(name, entry, if (container is AnttFile) 1.0 else 2.0)
            }
        }
        val declaration = PsiTreeUtil.findFirstParent(ref) { it.node?.elementType in AnttElementTypes.DECLARATIONS }
        val startsLine = declaration != null && declaration.node.elementType === AnttElementTypes.CLAUSE && declaration.firstChild === ref
        if (startsLine) LINE_KEYWORDS.forEach { collector.keyword(it) } else TERM_KEYWORDS.forEach { collector.keyword(it) }
    }

    /** The variables that are bound before the caret in the declaration around it. */
    private fun variables(ref: AnttNameRef, collector: Collector) {
        val declaration = PsiTreeUtil.findFirstParent(ref) { it.node?.elementType in AnttElementTypes.DECLARATIONS } ?: return
        // A `where` function sees the variables of the clause that it hangs on.
        var outer: PsiElement = declaration
        while (true) {
            val block = outer.parent?.takeIf { it.node?.elementType === AnttElementTypes.BLOCK } ?: break
            val holder = block.parent?.takeIf { it.node?.elementType === AnttElementTypes.CLAUSE } ?: break
            outer = holder
        }
        val limit = ref.textRange.startOffset
        for (candidate in PsiTreeUtil.findChildrenOfType(outer, AnttNameRef::class.java)) {
            if (candidate === ref || candidate.textRange.startOffset >= limit) continue
            if ((candidate.reference as AnttNameReference).isBinder) collector.add(candidate.referenceName, candidate, 5.0, "variable")
        }
    }

    companion object {
        /** The words that begin a declaration. */
        val LINE_KEYWORDS = listOf(
            "data", "record", "mod", "from", "use", "pub", "mutual", "abbrev", "unfoldable", "instance", "axiom", "open",
            "infix", "infixl", "infixr", "ruleset", "unfolding",
        )

        /** The words of a term. */
        val TERM_KEYWORDS = listOf("λ", "let", "in", "elim", "where", "record", "Type", "do")
    }
}

object AnttLookups {
    private val SPACES = Regex("\\s+")

    /** How a name is shown in the list: with its type, if it has a signature. */
    fun of(name: String, element: PsiElement?, typeText: String? = null, tail: String = ""): LookupElement {
        var builder = if (element != null) LookupElementBuilder.createWithSmartPointer(AnttNames.spell(name), element) else LookupElementBuilder.create(name)
        builder = when (element) {
            is AnttDefinedName -> {
                val type = (element.parent as? AnttSignature)?.type?.text?.replace(SPACES, " ")
                builder.withIcon(element.icon).withTypeText(typeText ?: type?.let { if (it.length > 50) it.take(47) + "…" else it } ?: element.kindText)
            }
            is AnttFile -> builder.withIcon(AllIcons.Nodes.Package).withTypeText(typeText ?: "module")
            else -> builder.withTypeText(typeText)
        }
        if (tail.isNotEmpty()) builder = builder.withInsertHandler { context, _ -> EditorModificationUtil.insertStringAtCaret(context.editor, tail) }
        return builder
    }
}
