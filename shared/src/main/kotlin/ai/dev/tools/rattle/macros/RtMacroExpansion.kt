package ai.dev.tools.rattle.macros

import ai.dev.tools.rattle.lang.RattleLanguage
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtBlock
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtItem
import ai.dev.tools.rattle.psi.RtItemsOwner
import ai.dev.tools.rattle.psi.RtMacroCall
import ai.dev.tools.rattle.psi.RtMacroRules
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.resolve.RtCrates
import ai.dev.tools.rattle.resolve.RtModuleScope
import ai.dev.tools.rattle.resolve.RtPathResolver
import ai.dev.tools.rattle.resolve.RtResolveContext
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.RecursionManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil

/** What a macro's call stands for. */
enum class RtExpansionKind { ITEMS, EXPRESSION, TYPE }

/**
 * What a call of a `macro_rules!` macro turns into: a file that no editor shows, whose names are resolved
 * as if its text stood where the call does.
 */
class RtExpansion(
    val call: PsiElement,
    val definition: RtMacroRules,
    val kind: RtExpansionKind,
    val file: RtFile,
    /** The expansion alone, without what [file] wraps an expression or a type in. */
    val text: String,
    /** Where [text] starts in [file]. */
    val prefix: Int,
    private val starts: IntArray,
    private val tokens: List<RtToken>,
) {
    /** The block that holds the statements of an expression's expansion. */
    val block: RtBlock? get() = PsiTreeUtil.getChildOfType(file, RtFunction::class.java)?.block.takeIf { kind == RtExpansionKind.EXPRESSION }

    /** The type that a type's expansion is. */
    val type: PsiElement? get() = file.firstChild?.node?.getChildren(RtElementTypes.TYPES)?.firstOrNull()?.psi.takeIf { kind == RtExpansionKind.TYPE }

    /** Where in the file of the call the token at [offset] of the expansion's file was written, or -1. */
    fun originOf(offset: Int): Int {
        val inText = offset - prefix
        var index = java.util.Arrays.binarySearch(starts, inText)
        if (index < 0) index = -index - 2
        val token = tokens.getOrNull(index) ?: return -1
        if (token.origin < 0 || inText >= starts[index] + token.text.length) return -1
        return token.origin + (inText - starts[index])
    }
}

object RtMacroExpansions {
    /** The call that a file is the expansion of. */
    val EXPANDED_FROM: Key<PsiElement> = Key.create("rattle.expanded.from")

    val KIND: Key<RtExpansionKind> = Key.create("rattle.expansion.kind")

    private const val MAX_DEPTH = 24

    private const val EXPRESSION_PREFIX = "fn expansion() {\n"

    private const val TYPE_PREFIX = "type Expansion = "

    /** How many expansions the element is inside. */
    fun depth(element: PsiElement): Int {
        var depth = 0
        var file = element.containingFile
        while (true) {
            val call = file?.getUserData(EXPANDED_FROM) ?: return depth
            depth++
            file = call.containingFile
        }
    }

    /** The place in a file that a person wrote which the element comes from: the call, for one of an expansion. */
    fun source(element: PsiElement): PsiElement {
        var place = element
        while (true) {
            place = place.containingFile?.getUserData(EXPANDED_FROM) ?: return place
        }
    }

    fun isCall(element: PsiElement): Boolean {
        val type = element.node?.elementType
        return type === RtElementTypes.MACRO_CALL || type === RtElementTypes.MACRO_EXPR || type === RtElementTypes.MACRO_TYPE
    }

    /** The text of a call's brackets and what they hold, with where it starts in the call's file. */
    private fun arguments(call: PsiElement): Pair<String, Int>? {
        val bang = call.node.findChildByType(RtTokens.BANG) ?: return null
        val whole = call.text
        var start = bang.startOffset - call.node.startOffset + 1
        while (start < whole.length && whole[start].isWhitespace()) start++
        if (start >= whole.length || whole[start] !in "([{") return null
        // An item's call may end with a `;`.
        var end = whole.length
        while (end > start && (whole[end - 1].isWhitespace() || whole[end - 1] == ';')) end--
        return whole.substring(start, end) to call.node.startOffset + start
    }

    private fun kindOf(call: PsiElement): RtExpansionKind? = when (call.node.elementType) {
        RtElementTypes.MACRO_CALL -> RtExpansionKind.ITEMS
        RtElementTypes.MACRO_EXPR -> RtExpansionKind.EXPRESSION
        RtElementTypes.MACRO_TYPE -> RtExpansionKind.TYPE
        else -> null
    }

    private fun definitionOf(rules: RtMacroRules): RtMacroDefinition? = CachedValuesManager.getCachedValue(rules) {
        CachedValueProvider.Result.create(RtMacroDefinition.parse(rules.text), PsiModificationTracker.MODIFICATION_COUNT)
    }

    /** The macro of this file that a call names, with no look at any other file: the last one written above it. */
    fun localMacro(file: RtFile, name: String, before: Int): RtMacroRules? {
        val all = PsiTreeUtil.collectElementsOfType(file, RtMacroRules::class.java).filter { it.name == name }
        return all.lastOrNull { it.textOffset < before } ?: all.firstOrNull()
    }

    /** The `macro_rules!` that the call runs. */
    fun macroOf(call: PsiElement): RtMacroRules? {
        val path = PsiTreeUtil.getChildOfType(call, RtPath::class.java) ?: return null
        return RtModuleScope.beforeExpansion {
            RtPathResolver.resolve(path, RtResolveContext()).filterIsInstance<RtMacroRules>().firstOrNull()
        }
    }

    /** What the call turns into, or null if it runs no macro of the code, or none of the macro's rules fits. */
    fun of(call: PsiElement): RtExpansion? {
        if (!isCall(call)) return null
        return CachedValuesManager.getCachedValue(call) {
            val expansion = RecursionManager.doPreventingRecursion(call, false) {
                if (depth(call) >= MAX_DEPTH) null else macroOf(call)?.let { expand(call, it) }
            }
            CachedValueProvider.Result.create(expansion, PsiModificationTracker.MODIFICATION_COUNT)
        }
    }

    /** `$crate` in a macro of another crate is that crate's name, and otherwise `crate`. */
    private fun crateOf(call: PsiElement, rules: RtMacroRules): String {
        val home = (rules.containingFile?.originalFile as? RtFile) ?: return "crate"
        val here = (call.containingFile?.originalFile as? RtFile) ?: return "crate"
        if (RtCrates.rootOf(home) == RtCrates.rootOf(here)) return "crate"
        return RtCrates.crateName(home)?.let { "::$it" } ?: "crate"
    }

    fun expand(call: PsiElement, rules: RtMacroRules, crate: String? = null): RtExpansion? {
        ProgressManager.checkCanceled()
        val kind = kindOf(call) ?: return null
        val definition = definitionOf(rules) ?: return null
        val (text, base) = arguments(call) ?: return null
        val group = RtMacroTokens.read(text, base)?.singleOrNull() as? RtTokenGroup ?: return null
        val tokens = definition.expand(group.children, crate ?: crateOf(call, rules)) ?: return null
        val starts = IntArray(tokens.size)
        val written = RtMacroTokens.render(tokens, starts)
        val (prefix, suffix) = when (kind) {
            RtExpansionKind.ITEMS -> "" to ""
            RtExpansionKind.EXPRESSION -> EXPRESSION_PREFIX to "\n}"
            RtExpansionKind.TYPE -> TYPE_PREFIX to ";"
        }
        val file = PsiFileFactory.getInstance(call.project)
            .createFileFromText("expansion.rt", RattleLanguage, prefix + written + suffix, false, false) as? RtFile ?: return null
        file.putUserData(EXPANDED_FROM, call)
        file.putUserData(KIND, kind)
        return RtExpansion(call, rules, kind, file, written, prefix.length, starts, tokens)
    }

    /** The items of an owner, with those that its macros' calls write in place of the calls. */
    fun items(owner: RtItemsOwner): List<RtItem> {
        val plain = owner.items
        if (plain.none { it is RtMacroCall }) return plain
        return CachedValuesManager.getCachedValue(owner) {
            val all = RecursionManager.doPreventingRecursion(owner, false) {
                val found = ArrayList<RtItem>()
                for (item in owner.items) {
                    val expansion = if (item is RtMacroCall) of(item) else null
                    if (expansion == null) found += item else found += items(expansion.file)
                }
                found
            }
            CachedValueProvider.Result.create(all ?: owner.items, PsiModificationTracker.MODIFICATION_COUNT)
        }
    }

    /** The expansions of every call among a file's items, and of the calls in those, and so on. */
    fun filesOf(file: RtFile): List<RtFile> = CachedValuesManager.getCachedValue(file) {
        val found = ArrayList<RtFile>()
        RecursionManager.doPreventingRecursion(file, false) {
            for (call in PsiTreeUtil.collectElementsOfType(file, RtMacroCall::class.java)) {
                val expansion = of(call) ?: continue
                found += expansion.file
                found += filesOf(expansion.file)
            }
        }
        CachedValueProvider.Result.create(found as List<RtFile>, PsiModificationTracker.MODIFICATION_COUNT)
    }

    /** The impls that the macros of a file write. */
    fun impls(file: RtFile): List<RtImplItem> =
        filesOf(file).flatMap { PsiTreeUtil.collectElementsOfType(it, RtImplItem::class.java) }

    /**
     * The expansions of a file's calls of its own macros, found with no look at any other file, so that
     * an index can tell what the file declares. They are made anew at each call.
     */
    fun localFiles(file: RtFile, home: RtFile = file, before: Int? = null, depth: Int = 0): List<RtFile> {
        if (depth > 6) return emptyList()
        val found = ArrayList<RtFile>()
        for (call in PsiTreeUtil.collectElementsOfType(file, RtMacroCall::class.java)) {
            val name = call.macroName ?: continue
            if (call.path?.textContains(':') == true) continue
            val rules = localMacro(home, name, before ?: call.textOffset) ?: continue
            val expansion = expand(call, rules, "crate") ?: continue
            found += expansion.file
            found += localFiles(expansion.file, home, before ?: call.textOffset, depth + 1)
        }
        return found
    }
}
