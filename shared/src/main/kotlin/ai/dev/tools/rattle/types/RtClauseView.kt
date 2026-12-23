package ai.dev.tools.rattle.types

import ai.dev.tools.rattle.psi.RtAnttBlock
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtGhostItem
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.resolve.RtCrates
import ai.dev.tools.rattle.resolve.RtImpls
import ai.dev.tools.rattle.resolve.RtResolveContext
import com.intellij.psi.util.PsiTreeUtil

/**
 * How a clause sees a value. A clause is mathematics: a `u8` is a natural number there, a signed integer
 * a `ℤ`, a `Vec` and a slice a list, and what a reference points to is `x.now`, or `x.old` and `x.new`.
 *
 * It follows the compiler's `proving/statements/src/sources.rt`: a `char` is its number, a float a `Float`,
 * a tuple of up to twelve fields a flat product, and a type with an `impl Model` the `Value` that it gives.
 * Any other struct or enum is `types.NAME`, as its own crate's clauses write it.
 */
object RtClauseView {
    /** A variable in a clause: the words that follow its name, and the type of what they give. */
    class Seen(val suffixes: List<String>, val type: String?) {
        /** `x.old, x.new : List ℕ`. */
        fun render(name: String): String? {
            if (suffixes.isEmpty() && type == null) return null
            val names = if (suffixes.isEmpty()) name else suffixes.joinToString(", ") { "$name.$it" }
            return names + type?.let { " : $it" }.orEmpty()
        }
    }

    private val UNSIGNED = setOf("u8", "u16", "u32", "u64", "u128", "usize")
    private val SIGNED = setOf("i8", "i16", "i32", "i64", "i128", "isize")
    private val FLOATS = setOf("f32", "f64")
    private val LISTS = setOf("Vec")
    private val OPTIONS = setOf("Option", "Slot")

    /** The most fields that the logic's `TupleOf` makes a flat product of. */
    private const val MAX_FLAT_FIELDS = 12

    const val NOW = "now"
    const val OLD = "old"
    const val NEW = "new"

    /** What a `&pin const` holds: the plain reference, whose `now` is the value. */
    const val REFERENCE = "reference"

    /** The words that a clause puts after a reference's name. */
    fun suffixes(type: RtTy): List<String> = when {
        type !is RtTy.Ref -> emptyList()
        type.isPinned -> if (type.isMutable) emptyList() else listOf("$REFERENCE.$NOW")
        type.isMutable -> listOf(OLD, NEW)
        else -> listOf(NOW)
    }

    fun ofVariable(type: RtTy): Seen {
        val words = suffixes(type)
        return if (type is RtTy.Ref && words.isNotEmpty()) Seen(words, of(type.inner)) else Seen(emptyList(), of(type))
    }

    /** The type of the value in a clause, or null where nothing says. */
    fun of(type: RtTy): String? = of(type, RtResolveContext())

    private fun of(type: RtTy, context: RtResolveContext): String? = when (type) {
        is RtTy.Primitive -> when (type.name) {
            in UNSIGNED, "char" -> "ℕ"
            in SIGNED -> "ℤ"
            in FLOATS -> "Float"
            "bool" -> "Bool"
            "str" -> "List ℕ"
            else -> null
        }
        is RtTy.Never -> "⊤"
        is RtTy.Slice -> applied("List", listOf(type.element), context)
        is RtTy.Array -> applied("List", listOf(type.element), context)
        is RtTy.Tuple -> when {
            type.elements.isEmpty() -> "⊤"
            type.elements.size == 1 -> of(type.elements.single(), context)
            type.elements.size > MAX_FLAT_FIELDS -> null
            else -> type.elements.map { of(it, context)?.let(::atom) }.takeIf { null !in it }?.joinToString(" × ")
        }
        is RtTy.Adt -> model(type, context) ?: when (type.item.name) {
            in LISTS -> type.arguments.firstOrNull()?.let { applied("List", listOf(it), context) }
            in OPTIONS -> type.arguments.firstOrNull()?.let { applied("Option", listOf(it), context) }
            else -> named(type, context)
        }
        is RtTy.Param -> type.render()
        else -> null
    }

    private fun atom(text: String): String = if (' ' in text) "($text)" else text

    private fun applied(head: String, arguments: List<RtTy>, context: RtResolveContext): String? {
        val inner = arguments.map { of(it, context)?.let(::atom) }
        if (null in inner) return null
        return (listOf(head) + inner.filterNotNull()).joinToString(" ")
    }

    private val NAME = Regex("(?<![\\p{L}\\p{N}_.\\-])[\\p{L}_][\\p{L}\\p{N}_]*(?![\\p{L}\\p{N}_\\-])")

    /** The `Value` of the type's `impl Model`, with the type's arguments in the places of its parameters. */
    private fun model(type: RtTy.Adt, context: RtResolveContext): String? = context.guarded<String?>("clause view" to type, null) {
        for (impl in RtImpls.of(type.item, context)) {
            if (impl.traitPath?.referenceName != "Model") continue
            val value = PsiTreeUtil.getChildrenOfTypeAsList(impl.members, RtGhostItem::class.java).firstOrNull { it.name == "Value" } ?: continue
            val text = PsiTreeUtil.getChildOfType(value, RtAnttBlock::class.java)?.text?.trim()?.removePrefix("{")?.removeSuffix("}")?.trim() ?: continue
            if (text.isEmpty()) continue
            val parameters = (RtLowering.lower(impl.selfType, context) as? RtTy.Adt)?.arguments.orEmpty()
            val given = HashMap<String, String?>()
            parameters.forEachIndexed { index, parameter ->
                val name = (parameter as? RtTy.Param)?.parameter?.name ?: return@forEachIndexed
                given[name] = type.arguments.getOrNull(index)?.let { of(it, context) }
            }
            var known = true
            val written = NAME.replace(text.replace(Regex("\\s+"), " ")) { match ->
                if (match.value !in given) return@replace match.value
                val seen = given[match.value]
                if (seen == null) known = false
                atom(seen.orEmpty())
            }
            return@guarded written.takeIf { known }
        }
        null
    }

    /** `types.Point`, or `types.shapes-Point ℕ` for a `shapes::Point<u8>`. */
    private fun named(type: RtTy.Adt, context: RtResolveContext): String? {
        val item: RtNamedElement = type.item
        if (item.containingFile?.originalFile !is RtFile) return null
        val name = item.name ?: return null
        // The module's path starts with its crate's name, which `types` stands for.
        val modules = RtCrates.modulePath(item)?.split("::")?.drop(1) ?: return null
        return applied("types." + (modules + name).joinToString("-"), type.arguments, context)
    }
}
