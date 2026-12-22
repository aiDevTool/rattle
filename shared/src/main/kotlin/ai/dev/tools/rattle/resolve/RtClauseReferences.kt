package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.antt.lexer.AnttLexer
import ai.dev.tools.rattle.antt.lexer.AnttTokens
import ai.dev.tools.rattle.antt.resolve.AnttResolveContext
import ai.dev.tools.rattle.antt.resolve.AnttResolver
import ai.dev.tools.rattle.lang.AnttLanguage
import ai.dev.tools.rattle.psi.RtAnttBlock
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtClause
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtGhostUse
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtSelfParameter
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.PsiReference
import com.intellij.psi.impl.source.tree.LeafElement
import com.intellij.psi.tree.IElementType
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiTreeUtil

/**
 * The names of Rattle's code in the AnTT text of a clause: a function's parameters, `self`, its ghost
 * parameters, the variables around a closure or a `prove!`, and in a type's invariant its fields.
 *
 * The text is not parsed here. A name counts unless a `.` comes before it, as in `p.now`, or the text binds
 * it somewhere itself, with a `λ`, a `let` or a `(name : Type)`: then it is taken to be AnTT's own
 * everywhere in that text, which misses a usage at worst and never invents one.
 */
object RtClauseReferences {
    class Name(val range: TextRange, val name: String)

    private class Token(val type: IElementType, val start: Int, val end: Int)

    private val OPENERS = setOf(AnttTokens.LPAREN, AnttTokens.LBRACE, AnttTokens.LINSTANCE)

    /** `data` for `«data»`: the marks let a name be a word that AnTT reserves. */
    fun unmarked(text: String): String = if (text.length > 2 && text.startsWith("«") && text.endsWith("»")) text.substring(1, text.length - 1) else text

    /** How AnTT writes a name. */
    fun spell(name: String): String = if (name in AnttTokens.RESERVED_WORDS || name == "deriving") "«$name»" else name

    /** The names of a clause's text that may be Rattle's, with their places in the text. */
    fun names(code: CharSequence): List<Name> {
        val tokens = ArrayList<Token>()
        val lexer = AnttLexer()
        lexer.start(code, 0, code.length, 0)
        while (true) {
            val type = lexer.tokenType ?: break
            if (type !== AnttTokens.WHITE_SPACE && !AnttTokens.COMMENTS.contains(type)) tokens += Token(type, lexer.tokenStart, lexer.tokenEnd)
            lexer.advance()
        }
        fun text(token: Token): String = unmarked(code.subSequence(token.start, token.end).toString())
        val bound = HashSet<String>()
        for ((index, token) in tokens.withIndex()) {
            when {
                token.type === AnttTokens.LAMBDA -> {
                    var i = index + 1
                    while (i < tokens.size && tokens[i].type !== AnttTokens.DOT) {
                        if (tokens[i].type === AnttTokens.NAME) bound += text(tokens[i])
                        i++
                    }
                }
                token.type === AnttTokens.LET -> {
                    var i = index + 1
                    while (i < tokens.size && tokens[i].type !== AnttTokens.EQ && tokens[i].type !== AnttTokens.COLON) {
                        if (tokens[i].type === AnttTokens.NAME) bound += text(tokens[i])
                        i++
                    }
                }
                token.type in OPENERS -> {
                    // `(a b : T)`
                    var i = index + 1
                    while (i < tokens.size && tokens[i].type === AnttTokens.NAME) i++
                    if (i > index + 1 && i < tokens.size && tokens[i].type === AnttTokens.COLON) {
                        for (j in index + 1 until i) bound += text(tokens[j])
                    }
                }
                token.type === AnttTokens.BAR -> {
                    // `| pattern ↦ ..`
                    var i = index + 1
                    while (i < tokens.size && tokens[i].type !== AnttTokens.MAPS_TO && tokens[i].type !== AnttTokens.BAR) i++
                    if (i < tokens.size && tokens[i].type === AnttTokens.MAPS_TO) {
                        for (j in index + 1 until i) if (tokens[j].type === AnttTokens.NAME) bound += text(tokens[j])
                    }
                }
            }
        }
        val found = ArrayList<Name>()
        for ((index, token) in tokens.withIndex()) {
            if (token.type !== AnttTokens.NAME) continue
            if (index > 0 && tokens[index - 1].type === AnttTokens.DOT && tokens[index - 1].end == token.start) continue
            val name = text(token)
            if (name !in bound && isRattleName(name)) found += Name(TextRange(token.start, token.end), name)
        }
        return found
    }

    /** A run of names with dots between them, as `specs.linux.request`, by the places of its names. */
    class Chain(val names: List<Name>)

    private fun tokens(code: CharSequence): List<Token> {
        val tokens = ArrayList<Token>()
        val lexer = AnttLexer()
        lexer.start(code, 0, code.length, 0)
        while (true) {
            val type = lexer.tokenType ?: break
            if (type !== AnttTokens.WHITE_SPACE && !AnttTokens.COMMENTS.contains(type)) tokens += Token(type, lexer.tokenStart, lexer.tokenEnd)
            lexer.advance()
        }
        return tokens
    }

    private fun name(code: CharSequence, token: Token): Name =
        Name(TextRange(token.start, token.end), unmarked(code.subSequence(token.start, token.end).toString()))

    /** The dotted names of a text that begin with one of [heads] and with no dot before it. */
    fun chains(code: CharSequence, heads: Set<String>): List<Chain> {
        val tokens = tokens(code)
        val found = ArrayList<Chain>()
        var index = 0
        while (index < tokens.size) {
            val token = tokens[index]
            val follows = index > 0 && tokens[index - 1].type === AnttTokens.DOT && tokens[index - 1].end == token.start
            if (token.type !== AnttTokens.NAME || follows || code.subSequence(token.start, token.end).toString() !in heads) {
                index++
                continue
            }
            val names = arrayListOf(name(code, token))
            var next = index + 1
            while (next + 1 < tokens.size && tokens[next].type === AnttTokens.DOT && tokens[next].start == tokens[next - 1].end &&
                tokens[next + 1].type === AnttTokens.NAME && tokens[next + 1].start == tokens[next].end
            ) {
                names += name(code, tokens[next + 1])
                next += 2
            }
            if (names.size > 1) found += Chain(names)
            index = next
        }
        return found
    }

    /** Every name of a text that has no dot before it, whatever it is spelled like. */
    fun bareNames(code: CharSequence): List<Name> {
        val tokens = tokens(code)
        return tokens.withIndex().filter { (index, token) ->
            token.type === AnttTokens.NAME && !(index > 0 && tokens[index - 1].type === AnttTokens.DOT && tokens[index - 1].end == token.start)
        }.map { name(code, it.value) }
    }

    /**
     * One name that a `ghost { from a.b use c, d.e as f };` brings: the module's path, the item's own
     * path in it, and the new name if it has one.
     */
    class GhostImport(val path: List<Name>, val item: List<Name>, val alias: Name?) {
        val importedName: String get() = (alias ?: item.last()).name
    }

    /** What the text of a `ghost { .. };` item brings. */
    fun ghostImports(code: CharSequence): List<GhostImport> {
        val tokens = tokens(code)
        fun text(token: Token) = code.subSequence(token.start, token.end).toString()
        var index = 0
        val first = tokens.getOrNull(0) ?: return emptyList()
        if (first.type !== AnttTokens.FROM && !(first.type === AnttTokens.NAME && text(first) == "from")) return emptyList()
        index++
        val path = ArrayList<Name>()
        while (index < tokens.size && tokens[index].type !== AnttTokens.USE) {
            if (tokens[index].type === AnttTokens.NAME) path += name(code, tokens[index])
            // The levels of `from a.b {𝓁} use` are no part of the path.
            if (tokens[index].type === AnttTokens.LBRACE) {
                while (index < tokens.size && tokens[index].type !== AnttTokens.RBRACE) index++
            }
            index++
        }
        index++
        val found = ArrayList<GhostImport>()
        while (index < tokens.size) {
            if (tokens[index].type !== AnttTokens.NAME) {
                index++
                continue
            }
            val item = arrayListOf(name(code, tokens[index]))
            index++
            while (index + 1 < tokens.size && tokens[index].type === AnttTokens.DOT && tokens[index + 1].type === AnttTokens.NAME) {
                item += name(code, tokens[index + 1])
                index += 2
            }
            var alias: Name? = null
            if (index + 1 < tokens.size && tokens[index].type === AnttTokens.AS && tokens[index + 1].type === AnttTokens.NAME) {
                alias = name(code, tokens[index + 1])
                index += 2
            }
            if (item.last().name != "*") found += GhostImport(path, item, alias)
        }
        return found
    }

    /** The `ghost { from .. use .. };` items of a file with what each brings. */
    private fun ghostUses(file: PsiFile): List<Pair<RtGhostUse, List<GhostImport>>> = CachedValuesManager.getCachedValue(file) {
        val uses = PsiTreeUtil.findChildrenOfType(file, RtGhostUse::class.java).map { use ->
            use to use.anttBlock?.code?.let { ghostImports(it.text) }.orEmpty()
        }
        CachedValueProvider.Result.create(uses, file)
    }

    /** What a `ghost` item of the file brings under a name: the declaration in AnTT. */
    fun ghostImported(place: PsiElement, name: String): List<PsiElement> {
        val file = place.containingFile ?: return emptyList()
        val found = LinkedHashSet<PsiElement>()
        for ((use, imports) in ghostUses(file)) {
            for (import in imports) {
                if (import.importedName == name) found += ghostTargets(use, import, import.item.size - 1)
            }
        }
        return found.toList()
    }

    /** What the name at [index] of an import's own path means. */
    fun ghostTargets(use: PsiElement, import: GhostImport, index: Int): List<PsiElement> {
        val context = AnttResolveContext()
        var targets = AnttResolver.pathOf(use, import.path.map { it.name }, context).lastOrNull().orEmpty()
        for (i in 0..index) targets = targets.flatMap { AnttResolver.members(it, import.item[i].name, context) }.distinct()
        return targets
    }

    private fun hasGhostImport(place: PsiElement, name: String): Boolean {
        val file = place.containingFile ?: return false
        return ghostUses(file).any { (_, imports) -> imports.any { it.importedName == name } }
    }

    /** What the name at [index] of a chain in a clause means: `specs.a.b` in the crate's AnTT, `types.A.b` in its Rattle. */
    fun chainTargets(block: PsiElement, names: List<String>, index: Int, context: RtResolveContext): List<PsiElement> {
        when (names[0]) {
            RtAnttBridge.SPECS -> {
                val antt = AnttResolveContext()
                var targets: List<PsiElement> = listOfNotNull(RtAnttBridge.specs(block))
                for (i in 1..index) targets = targets.flatMap { AnttResolver.members(it, names[i], antt) }.distinct()
                return targets
            }
            RtAnttBridge.TYPES -> {
                if (index == 0) return listOfNotNull(RtAnttBridge.crateRoot(block))
                var targets = RtAnttBridge.types(block, names[1], context)
                for (i in 2..index) targets = RtAnttBridge.typeMembers(targets, names[i], context)
                return targets
            }
        }
        return emptyList()
    }

    private val HEADS = setOf(RtAnttBridge.SPECS, RtAnttBridge.TYPES)

    /** An AnTT name may be an operator or hold a `-`, which no name of Rattle's does. */
    private fun isRattleName(name: String): Boolean =
        (name[0] == '_' || name[0].isLetter()) && name.all { it == '_' || it.isLetterOrDigit() }

    /** What a name of the block's text means in the Rattle code around it. */
    fun resolve(block: RtAnttBlock, name: String, context: RtResolveContext): List<PsiElement> {
        val holder = block.parent ?: return emptyList()
        when (holder.node.elementType) {
            RtElementTypes.CLAUSE -> {
                // A `ghost limit: { ℕ }` beside it.
                val ghost = PsiTreeUtil.getChildrenOfTypeAsList(holder.parent, RtClause::class.java)
                    .firstOrNull { it !== holder && it.keyword == "ghost" && it.name == name }
                if (ghost != null) return listOf(ghost)
            }
            RtElementTypes.GHOST_FIELD -> {
                // A type's invariant is about its fields.
                return PsiTreeUtil.getChildrenOfTypeAsList(holder.parent, RtNamedElement::class.java)
                    .filter { it !== holder && it.name == name && it.node.elementType === RtElementTypes.NAMED_FIELD }
            }
            RtElementTypes.PROVE_EXPR -> {}
            else -> return emptyList()
        }
        if (name == "self") {
            val function = PsiTreeUtil.getParentOfType(block, ai.dev.tools.rattle.psi.RtFunction::class.java)
            return listOfNotNull(function?.selfParameter)
        }
        return RtLexicalScope.resolve(block, name, RtNamespace.VALUES_ONLY, context).filter { it is RtBindingPat || it is RtSelfParameter }
    }

    /** A name of a clause: Rattle's if the code around has it, and else what a `ghost` item of the file brings. */
    fun resolveName(block: RtAnttBlock, name: String, context: RtResolveContext): List<PsiElement> =
        resolve(block, name, context).ifEmpty { ghostImported(block, name) }

    private class Scan(val names: List<Name>, val chains: List<Chain>, val bare: List<Name>)

    private fun scan(block: RtAnttBlock): Scan = CachedValuesManager.getCachedValue(block) {
        val text = block.code?.text.orEmpty()
        val names = names(text)
        val bound = names.mapTo(HashSet()) { it.range }
        // A name that no Rattle code spells, as `get_elem?`, may still be what a `ghost` item brings.
        val bare = bareNames(text).filter { it.range !in bound }
        CachedValueProvider.Result.create(Scan(names, chains(text, HEADS), bare), block)
    }

    private fun cachedImports(block: RtAnttBlock): List<GhostImport> = CachedValuesManager.getCachedValue(block) {
        CachedValueProvider.Result.create(block.code?.let { ghostImports(it.text) }.orEmpty(), block)
    }

    fun of(block: RtAnttBlock): Array<PsiReference> {
        val code = block.code ?: return PsiReference.EMPTY_ARRAY
        val holder = block.parent?.node?.elementType
        val shift = code.startOffsetInParent
        if (holder === RtElementTypes.GHOST_USE) {
            val found = ArrayList<PsiReference>()
            val imports = cachedImports(block)
            imports.firstOrNull()?.path?.forEachIndexed { index, name ->
                found += RtGhostPathReference(block, name.range.shiftRight(shift), name.name, imports[0].path.map { it.name }, index)
            }
            for (import in imports) {
                import.item.forEachIndexed { index, name ->
                    found += RtGhostItemReference(block, name.range.shiftRight(shift), name.name, import, index)
                }
            }
            return found.toTypedArray()
        }
        if (holder !== RtElementTypes.CLAUSE && holder !== RtElementTypes.GHOST_FIELD && holder !== RtElementTypes.PROVE_EXPR) {
            return PsiReference.EMPTY_ARRAY
        }
        val scan = scan(block)
        val found = ArrayList<PsiReference>()
        val heads = scan.chains.mapTo(HashSet()) { it.names[0].range }
        for (name in scan.names) {
            if (name.range !in heads) found += RtClauseNameReference(block, name.range.shiftRight(shift), name.name)
        }
        for (chain in scan.chains) {
            val names = chain.names.map { it.name }
            chain.names.forEachIndexed { index, name ->
                found += RtClauseChainReference(block, name.range.shiftRight(shift), name.name, names, index)
            }
        }
        for (name in scan.bare) {
            if (name.range !in heads && hasGhostImport(block, name.name)) {
                found += RtClauseNameReference(block, name.range.shiftRight(shift), name.name)
            }
        }
        return found.toTypedArray()
    }
}

/** A name in the AnTT text of a Rattle file. Renaming what it names rewrites the text. */
abstract class RtAnttTextReference(block: RtAnttBlock, range: TextRange, protected val name: String) : RtReference<RtAnttBlock>(block, range) {
    override fun handleElementRename(newName: String): PsiElement {
        // A name that a `ghost` item brings under a new name stays, whatever its declaration is called.
        val targets = multiResolve(false).mapNotNull { it.element }
        var spelled = newName.removePrefix("r#")
        if (targets.isNotEmpty() && targets.all { it.language === AnttLanguage }) {
            if (targets.any { it is PsiFile }) {
                spelled = spelled.removeSuffix(".antt")
            } else if (targets.none { (it as? PsiNamedElement)?.name == name }) {
                return element
            }
        } else if (targets.any { it is PsiFile }) {
            // `types` is the crate's root, whose name it does not spell.
            return element
        } else {
            // `types.vec-Slots-head` names the type `Slots`, and keeps what stands around its name.
            val target = targets.firstOrNull { it is RtNamedElement } as? RtNamedElement
            val old = target?.name
            if (old != null && old != name) {
                val parts = name.split('-').toMutableList()
                val index = RtAnttBridge.crateRoot(element)?.let { RtAnttBridge.generatedPart(it, name) }?.takeIf { parts[it] == old }
                    ?: parts.lastIndexOf(old).takeIf { it >= 0 }
                    ?: return element
                parts[index] = spelled
                spelled = parts.joinToString("-")
            }
        }
        val code = element.code ?: return element
        val range = rangeInElement.shiftLeft(code.startOffsetInParent)
        val text = code.text
        if (range.endOffset > text.length) return element
        val changed = text.substring(0, range.startOffset) + RtClauseReferences.spell(spelled) + text.substring(range.endOffset)
        (code.node as LeafElement).replaceWithText(changed)
        return element
    }
}

/** A name of a clause's AnTT text: of the Rattle code around it, or one that a `ghost` item of the file brings. */
class RtClauseNameReference(block: RtAnttBlock, range: TextRange, name: String) : RtAnttTextReference(block, range, name) {
    override fun resolveNow(context: RtResolveContext): List<PsiElement> = RtClauseReferences.resolveName(element, name, context)
}

/** A name of `specs.a.b` or `types.A.b` in a clause. */
class RtClauseChainReference(block: RtAnttBlock, range: TextRange, name: String, private val names: List<String>, private val index: Int) :
    RtAnttTextReference(block, range, name) {
    override fun resolveNow(context: RtResolveContext): List<PsiElement> = RtClauseReferences.chainTargets(element, names, index, context)

    override fun handleElementRename(newName: String): PsiElement = if (index == 0) element else super.handleElementRename(newName)
}

/** A name of the module's path in `ghost { from a.b use c };`. */
class RtGhostPathReference(block: RtAnttBlock, range: TextRange, name: String, private val names: List<String>, private val index: Int) :
    RtAnttTextReference(block, range, name) {
    override fun resolveNow(context: RtResolveContext): List<PsiElement> =
        AnttResolver.pathOf(element, names, AnttResolveContext()).getOrNull(index).orEmpty()
}

/** A name that `ghost { from a.b use c };` brings. */
class RtGhostItemReference(
    block: RtAnttBlock,
    range: TextRange,
    name: String,
    private val import: RtClauseReferences.GhostImport,
    private val index: Int,
) : RtAnttTextReference(block, range, name) {
    override fun resolveNow(context: RtResolveContext): List<PsiElement> = RtClauseReferences.ghostTargets(element, import, index)
}
