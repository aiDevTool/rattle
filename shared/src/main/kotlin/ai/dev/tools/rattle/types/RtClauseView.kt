package ai.dev.tools.rattle.types

/**
 * How a clause sees a value. A clause is mathematics: a `u8` is a natural number there, a signed integer
 * a `ℤ`, a `Vec` and a slice a list, and what a reference points to is `x.now`, or `x.old` and `x.new`.
 * Only what the language's reference states is given; of any other type nothing is said.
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
    private val LISTS = setOf("Vec")
    private val OPTIONS = setOf("Option", "Slot")

    const val NOW = "now"
    const val OLD = "old"
    const val NEW = "new"

    /** The words that a clause puts after a reference's name. */
    fun suffixes(type: RtTy): List<String> = when {
        type !is RtTy.Ref || type.isPinned -> emptyList()
        type.isMutable -> listOf(OLD, NEW)
        else -> listOf(NOW)
    }

    fun ofVariable(type: RtTy): Seen = if (type is RtTy.Ref && !type.isPinned) Seen(suffixes(type), of(type.inner)) else Seen(emptyList(), of(type))

    /** The type of the value in a clause, or null where the reference doesn't say. */
    fun of(type: RtTy): String? = when (type) {
        is RtTy.Primitive -> when (type.name) {
            in UNSIGNED -> "ℕ"
            in SIGNED -> "ℤ"
            "bool" -> "Bool"
            else -> null
        }
        is RtTy.Slice -> applied("List", type.element)
        is RtTy.Array -> applied("List", type.element)
        is RtTy.Adt -> when (type.item.name) {
            in LISTS -> type.arguments.firstOrNull()?.let { applied("List", it) }
            in OPTIONS -> type.arguments.firstOrNull()?.let { applied("Option", it) }
            else -> null
        }
        is RtTy.Param -> type.render()
        else -> null
    }

    private fun applied(head: String, argument: RtTy): String? {
        val inner = of(argument) ?: return null
        return if (' ' in inner) "$head ($inner)" else "$head $inner"
    }
}
