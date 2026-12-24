package ai.dev.tools.rattle.macros

import ai.dev.tools.rattle.lang.RattleLanguage
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtBlock
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtMeta
import ai.dev.tools.rattle.psi.RtGhostField
import ai.dev.tools.rattle.psi.RtAttribute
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
enum class RtExpansionKind { ITEMS, EXPRESSION, TYPE, PATTERN }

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

    /** The pattern that a pattern's expansion is. */
    val pattern: PsiElement?
        get() {
            if (kind != RtExpansionKind.PATTERN) return null
            val let = PsiTreeUtil.getChildOfType(file, RtFunction::class.java)?.block?.node?.findChildByType(RtElementTypes.LET_STMT)
            return let?.getChildren(RtElementTypes.PATTERNS)?.firstOrNull()?.psi
        }

    /** Where in [file] the tokens are that were written at [origin] of the call's file. */
    fun placesOf(origin: Int): List<Int> {
        val found = ArrayList<Int>()
        for (index in tokens.indices) {
            // A place may be inside a token, as a name in a format string is.
            val from = tokens[index].origin
            if (from >= 0 && origin >= from && origin < from + tokens[index].text.length) found += prefix + starts[index] + (origin - from)
        }
        return found
    }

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

    /** What a file is, for the file of an expansion. */
    val EXPANSION: Key<RtExpansion> = Key.create("rattle.expansion")

    private const val MAX_DEPTH = 24

    private const val EXPRESSION_PREFIX = "fn expansion() {\n"

    private const val TYPE_PREFIX = "type Expansion = "

    private const val PATTERN_PREFIX = "fn expansion() {\n    let "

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

    /**
     * The place in a file that a person wrote which the element comes from. For what a macro wrote, that
     * is the name among the call's arguments that the element's name was written as, or else the call.
     */
    fun source(element: PsiElement): PsiElement {
        var place = element
        var offset = ((element as? com.intellij.psi.PsiNameIdentifierOwner)?.nameIdentifier ?: element).textRange.startOffset
        var isExact = true
        while (true) {
            val file = place.containingFile ?: return place
            val call = file.getUserData(EXPANDED_FROM) ?: break
            val origin = if (isExact) file.getUserData(EXPANSION)?.originOf(offset) ?: -1 else -1
            if (origin < 0) {
                isExact = false
                offset = call.textRange.startOffset
            } else {
                offset = origin
            }
            place = call
        }
        if (place === element || !isExact) return place
        return place.containingFile?.findElementAt(offset) ?: place
    }

    fun isCall(element: PsiElement): Boolean {
        val type = element.node?.elementType
        return type === RtElementTypes.MACRO_CALL || type === RtElementTypes.MACRO_EXPR || type === RtElementTypes.MACRO_TYPE ||
            type === RtElementTypes.MACRO_PAT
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
        RtElementTypes.MACRO_PAT -> RtExpansionKind.PATTERN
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

    /** The macros that the file's own macros write, as `macro_rules! $name { .. }` in a rule gives one. */
    fun writtenMacros(file: RtFile): List<RtMacroRules> = CachedValuesManager.getCachedValue(file) {
        val found = localFiles(file).flatMap { PsiTreeUtil.collectElementsOfType(it, RtMacroRules::class.java) }
        CachedValueProvider.Result.create(found, PsiModificationTracker.MODIFICATION_COUNT)
    }

    /** The `macro_rules!` that the call runs. */
    fun macroOf(call: PsiElement): RtMacroRules? {
        val path = PsiTreeUtil.getChildOfType(call, RtPath::class.java) ?: return null
        return RtModuleScope.beforeExpansion {
            RtPathResolver.resolve(path, RtResolveContext()).filterIsInstance<RtMacroRules>().firstOrNull()
        }
    }

    /**
     * The message of the `compile_error!` that the call is or that it turns into, however deep, or null: the
     * compiler refuses such a call ("this expands to a `compile_error!`").
     */
    fun requestedError(call: PsiElement): String? {
        if (!isCall(call)) return null
        return CachedValuesManager.getCachedValue(call) {
            val message = RecursionManager.doPreventingRecursion(call, false) {
                val rules = macroOf(call)
                val own = rules?.let(::definitionOf)?.let { definition ->
                    val (text, base) = arguments(call) ?: return@let null
                    (RtMacroTokens.read(text, base)?.singleOrNull() as? RtTokenGroup)?.let { definition.requestedError(it.children) }
                }
                own ?: of(call)?.file?.let { file ->
                    var found: String? = null
                    PsiTreeUtil.processElements(file) { inner ->
                        if (isCall(inner)) found = requestedError(inner)
                        found == null
                    }
                    found
                }
            }
            CachedValueProvider.Result.create(message, PsiModificationTracker.MODIFICATION_COUNT)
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

    /** The names in an item's `#[derive(..)]`, each of which may be a macro with a `derive()` rule. */
    fun deriveNames(item: RtItem): List<RtPath> = item.attributes.filter { it.attributeName == "derive" }.flatMap { attribute ->
        PsiTreeUtil.findChildrenOfType((attribute.meta as? RtMeta)?.arguments, RtPath::class.java).filter { it.parent !is RtPath }
    }

    private fun isDeriveName(element: PsiElement): Boolean =
        element is RtPath && PsiTreeUtil.getParentOfType(element, RtAttribute::class.java)?.attributeName == "derive"

    private fun derivedItem(name: PsiElement): RtItem? = PsiTreeUtil.getParentOfType(name, RtAttribute::class.java)?.parent as? RtItem

    /**
     * What a derive's rule takes: the item without its `#[derive(..)]` and its ghost fields, as in the
     * compiler's `syntax/expand/src/derive.rt`. What is left out is blank here, so that each token stays
     * where it is in the file.
     */
    private fun deriveInput(item: RtItem): String {
        val text = StringBuilder(item.text)
        val start = item.textRange.startOffset
        fun blank(from: Int, to: Int) {
            for (index in from - start until to - start) if (!text[index].isWhitespace()) text.setCharAt(index, ' ')
        }
        for (attribute in item.attributes) {
            if (attribute.attributeName == "derive") blank(attribute.textRange.startOffset, attribute.textRange.endOffset)
        }
        for (field in PsiTreeUtil.findChildrenOfType(item, RtGhostField::class.java)) {
            var end = field.textRange.endOffset
            var next = field.nextSibling
            while (next is com.intellij.psi.PsiWhiteSpace || next is com.intellij.psi.PsiComment) next = next.nextSibling
            if (next?.node?.elementType === RtTokens.COMMA) end = next.textRange.endOffset
            blank(field.textRange.startOffset, end)
        }
        return text.toString()
    }

    /** What `#[derive(NAME)]` adds to its item, if `NAME` is a macro with a `derive()` rule that fits the item. */
    fun ofDerive(name: RtPath): RtExpansion? {
        if (!isDeriveName(name)) return null
        return CachedValuesManager.getCachedValue(name) {
            val expansion = RecursionManager.doPreventingRecursion(name, false) {
                if (depth(name) >= MAX_DEPTH) return@doPreventingRecursion null
                val rules = RtModuleScope.beforeExpansion { RtPathResolver.macros(name).firstOrNull() }
                rules?.takeIf { definitionOf(it)?.derives == true }?.let { expand(name, it) }
            }
            CachedValueProvider.Result.create(expansion, PsiModificationTracker.MODIFICATION_COUNT)
        }
    }

    /** What the derives of an item add to it. */
    fun derived(item: RtItem): List<RtExpansion> = deriveNames(item).mapNotNull(::ofDerive)

    fun expand(call: PsiElement, rules: RtMacroRules, crate: String? = null): RtExpansion? {
        ProgressManager.checkCanceled()
        val definition = definitionOf(rules) ?: return null
        val kind: RtExpansionKind
        val tokens: List<RtToken>
        if (isDeriveName(call)) {
            val item = derivedItem(call) ?: return null
            kind = RtExpansionKind.ITEMS
            val trees = RtMacroTokens.read(deriveInput(item), item.textRange.startOffset) ?: return null
            tokens = definition.derive(trees, crate ?: crateOf(call, rules)) ?: return null
        } else {
            kind = kindOf(call) ?: return null
            val (text, base) = arguments(call) ?: return null
            val group = RtMacroTokens.read(text, base)?.singleOrNull() as? RtTokenGroup ?: return null
            tokens = definition.expand(group.children, crate ?: crateOf(call, rules)) ?: return null
        }
        val starts = IntArray(tokens.size)
        val written = RtMacroTokens.render(tokens, starts)
        val (prefix, suffix) = when (kind) {
            RtExpansionKind.ITEMS -> "" to ""
            RtExpansionKind.EXPRESSION -> EXPRESSION_PREFIX to "\n}"
            RtExpansionKind.TYPE -> TYPE_PREFIX to ";"
            RtExpansionKind.PATTERN -> PATTERN_PREFIX to " = ();\n}"
        }
        val file = PsiFileFactory.getInstance(call.project)
            .createFileFromText("expansion.rt", RattleLanguage, prefix + written + suffix, false, false) as? RtFile ?: return null
        file.putUserData(EXPANDED_FROM, call)
        file.putUserData(KIND, kind)
        val expansion = RtExpansion(call, rules, kind, file, written, prefix.length, starts, tokens)
        file.putUserData(EXPANSION, expansion)
        return expansion
    }

    /**
     * The mark of a name, as in the compiler's `syntax/src/tokens.rt`: each use of a macro gives the names
     * in its rules a new mark, and a variable or a label is seen only by the names of its own mark. Here
     * the mark is the call whose macro's rules wrote the name, and null for a name of the source. A name
     * that a call passes to its macro keeps the mark that it has where the call stands.
     */
    fun markOf(name: PsiElement): PsiElement? {
        var file = name.containingFile ?: return null
        var offset = name.textRange.startOffset
        while (true) {
            val expansion = file.getUserData(EXPANSION) ?: return null
            val origin = expansion.originOf(offset)
            if (origin < 0) return expansion.call
            file = expansion.call.containingFile ?: return null
            offset = origin
        }
    }

    /**
     * Whether the name at [place] may mean the variable or the label [declaration]. They have to be of one
     * mark. A macro that is defined in a body is the exception: a name in its rules also sees what was
     * declared before the macro, with the mark that the macro's own text has.
     */
    fun sees(place: PsiElement, declaration: PsiElement): Boolean {
        val placeFile = place.containingFile ?: return true
        val declarationFile = declaration.containingFile ?: return true
        // Nearly always neither is of a macro.
        if (placeFile.getUserData(EXPANSION) == null && declarationFile.getUserData(EXPANSION) == null) return true
        val name = (declaration as? com.intellij.psi.PsiNameIdentifierOwner)?.nameIdentifier ?: declaration
        val placeMark = markOf(PsiTreeUtil.firstChild(place))
        val declarationMark = markOf(name)
        if (placeMark === declarationMark) return true
        if (placeMark == null) return false
        val rules = (of(placeMark) ?: return false).definition
        if (PsiTreeUtil.getParentOfType(rules, RtBlock::class.java) == null) return false
        return declarationFile === rules.containingFile && declaration.textOffset < rules.textOffset && markOf(rules) === declarationMark
    }

    /** The items of an owner, with those that its macros' calls write in place of the calls. */
    fun items(owner: RtItemsOwner): List<RtItem> {
        val plain = owner.items
        if (plain.none { it is RtMacroCall || it.attributes.any { attribute -> attribute.attributeName == "derive" } }) return plain
        return CachedValuesManager.getCachedValue(owner) {
            val all = RecursionManager.doPreventingRecursion(owner, false) {
                val found = ArrayList<RtItem>()
                for (item in owner.items) {
                    val expansion = if (item is RtMacroCall) of(item) else null
                    if (expansion == null) found += item else found += items(expansion.file)
                    if (item !is RtMacroCall) for (derive in derived(item)) found += items(derive.file)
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
            for (attribute in PsiTreeUtil.collectElementsOfType(file, RtAttribute::class.java)) {
                if (attribute.attributeName != "derive") continue
                for (expansion in (attribute.parent as? RtItem)?.let(::derived).orEmpty()) {
                    if (!PsiTreeUtil.isAncestor(attribute, expansion.call, false)) continue
                    found += expansion.file
                    found += filesOf(expansion.file)
                }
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
        for (attribute in PsiTreeUtil.collectElementsOfType(file, RtAttribute::class.java)) {
            if (attribute.attributeName != "derive") continue
            val item = attribute.parent as? RtItem ?: continue
            for (name in deriveNames(item)) {
                if (name.textContains(':') || !PsiTreeUtil.isAncestor(attribute, name, false)) continue
                val rules = localMacro(home, name.text, before ?: name.textOffset) ?: continue
                val expansion = expand(name, rules, "crate") ?: continue
                found += expansion.file
                found += localFiles(expansion.file, home, before ?: name.textOffset, depth + 1)
            }
        }
        return found
    }
}
