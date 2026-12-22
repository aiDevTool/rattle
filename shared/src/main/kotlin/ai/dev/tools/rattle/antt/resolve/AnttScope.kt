package ai.dev.tools.rattle.antt.resolve

import ai.dev.tools.rattle.antt.lexer.AnttTokens
import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.antt.psi.AnttElementTypes
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.antt.psi.AnttNamedDecl
import ai.dev.tools.rattle.antt.psi.AnttSignature
import ai.dev.tools.rattle.antt.psi.AnttUseDecl
import com.intellij.psi.PsiElement
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker

object AnttNames {
    private const val PLACE = '◌'

    /** A name without the marks of an escape: `in` for `«in»`. */
    fun plain(text: String): String = if (text.indexOf('«') < 0) text else text.replace("«", "").replace("»", "")

    /** A name as a text writes it: between `«` and `»` if it is a reserved word. */
    fun spell(name: String): String {
        val plain = plain(name)
        return if (plain in AnttTokens.RESERVED_WORDS || plain in AnttTokens.MARKS || plain == "deriving") "«$plain»" else plain
    }

    /** The words of an operator's name, by which a term writes it: `+` for `◌+◌`, `if`, `then` and `else` for `if◌then◌else◌`. */
    fun parts(name: String): List<String> =
        if (name.indexOf(PLACE) < 0) emptyList() else name.split(PLACE).filter { it.isNotEmpty() }

    fun isOperator(name: String): Boolean = name.indexOf(PLACE) >= 0
}

/**
 * The names of a file or a block: what it declares and what its `use` lines bring. An entry is the name
 * where it is declared, or, for a `use` line with no `as`, the name on that line.
 */
class AnttTable(val entries: Map<String, List<PsiElement>>, val globs: List<AnttUseDecl>)

object AnttScope {
    fun table(container: PsiElement): AnttTable = CachedValuesManager.getCachedValue(container) {
        CachedValueProvider.Result.create(build(container), PsiModificationTracker.MODIFICATION_COUNT)
    }

    private fun build(container: PsiElement): AnttTable {
        val entries = LinkedHashMap<String, MutableList<PsiElement>>()
        val globs = ArrayList<AnttUseDecl>()
        collect(container, entries, globs)
        return AnttTable(entries, globs)
    }

    private fun add(entries: MutableMap<String, MutableList<PsiElement>>, name: String, entry: PsiElement) {
        entries.getOrPut(name) { ArrayList() }.add(entry)
        for (part in AnttNames.parts(name)) entries.getOrPut(part) { ArrayList() }.add(entry)
    }

    private fun declare(entries: MutableMap<String, MutableList<PsiElement>>, name: AnttDefinedName?) {
        if (name != null) add(entries, name.name, name)
    }

    private fun collect(container: PsiElement, entries: MutableMap<String, MutableList<PsiElement>>, globs: MutableList<AnttUseDecl>) {
        var child = container.firstChild
        while (child != null) {
            when (child.node.elementType) {
                AnttElementTypes.SIGNATURE -> (child as AnttSignature).definedNames.forEach { declare(entries, it) }
                AnttElementTypes.DATA_DECL -> {
                    val data = child as AnttNamedDecl
                    declare(entries, data.definedName)
                    // A constructor is a name of the block that holds its type.
                    members(data).forEach { declare(entries, it) }
                }
                AnttElementTypes.RECORD_DECL, AnttElementTypes.RULESET_DECL -> declare(entries, (child as AnttNamedDecl).definedName)
                AnttElementTypes.MOD_DECL, AnttElementTypes.MODULE_DECL -> {
                    val module = child as AnttNamedDecl
                    val name = module.definedName
                    // `mod _ (Γ) where` is a block of parameters, and no module.
                    if (name != null) declare(entries, name) else module.block?.let { collect(it, entries, globs) }
                }
                AnttElementTypes.MUTUAL_DECL -> child.node.findChildByType(AnttElementTypes.BLOCK)?.psi?.let { collect(it, entries, globs) }
                AnttElementTypes.USE_DECL -> use(child as AnttUseDecl, entries, globs)
            }
            child = child.nextSibling
        }
    }

    private fun use(decl: AnttUseDecl, entries: MutableMap<String, MutableList<PsiElement>>, globs: MutableList<AnttUseDecl>) {
        if (!decl.isFrom) {
            val alias = decl.alias
            val last = decl.path?.segments?.lastOrNull()
            if (alias != null) declare(entries, alias) else if (last != null) add(entries, last.referenceName, last)
            return
        }
        for (item in decl.items) {
            if (item.isGlob) {
                if (decl !in globs) globs += decl
                continue
            }
            val name = item.importedName ?: continue
            add(entries, name, item.alias ?: item.nameRef ?: continue)
        }
    }

    /** The constructors of a data type or the fields of a record. */
    fun members(type: AnttNamedDecl): List<AnttDefinedName> {
        val block = type.block ?: return emptyList()
        val found = ArrayList<AnttDefinedName>()
        var child = block.firstChild
        while (child != null) {
            if (child is AnttSignature) found += child.definedNames
            child = child.nextSibling
        }
        return found
    }

    /** The files and blocks around a place, from the nearest: where a bare name is looked for. */
    fun containers(place: PsiElement): Sequence<PsiElement> = sequence {
        var element: PsiElement? = place
        while (element != null) {
            val type = element.node?.elementType
            if (element is AnttFile) {
                yield(element)
                break
            }
            if (type === AnttElementTypes.BLOCK) yield(element)
            // The `where` block of a clause holds names for the clause itself.
            if ((type === AnttElementTypes.CLAUSE || type === AnttElementTypes.SIGNATURE) && element !== place) {
                element.node.findChildByType(AnttElementTypes.BLOCK)?.psi?.let { yield(it) }
            }
            element = element.parent
        }
    }
}
