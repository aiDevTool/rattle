package ai.dev.tools.rattle.tools

import ai.dev.tools.rattle.antt.psi.AnttNameRef
import ai.dev.tools.rattle.ide.intentions.Generated
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.resolve.RtProofState
import com.intellij.openapi.util.text.StringUtil

/**
 * The steps that a goal knows, as the last check printed them. The compiler names a step after the code's
 * shape (`if-x-y`, `push`, `borrow-next`, `in-Some`), so its output is where the names are to be had: a
 * proof's `known.` is completed with them, and each step with its fields.
 */
object RattleKnownFacts {
    /** A record's fields as it is printed: `{ result : ℕ; ensures : { value : ⟦..⟧ }; }` has `result` and `ensures`. */
    fun fields(text: String): List<Pair<String, String>> {
        val open = text.indexOf('{')
        if (open < 0) return emptyList()
        val found = ArrayList<Pair<String, String>>()
        var depth = 0
        var start = open + 1
        fun close(end: Int) {
            val part = text.substring(start, end).trim()
            val name = part.substringBefore(" :").trim()
            if (part.isNotEmpty() && name.isNotEmpty() && name.none { it.isWhitespace() }) {
                found += name to part.substringAfter(" :", "").trim()
            }
        }
        var i = open
        while (i < text.length) {
            when (text[i]) {
                '{', '(', '[', '⟦' -> depth++
                '}', ')', ']', '⟧' -> {
                    depth--
                    if (depth == 0) {
                        close(i)
                        return found
                    }
                }
                ';' -> if (depth == 1) {
                    close(i)
                    start = i + 1
                }
                // The ways of a branch come in lines of their own, and are no fields of the step.
                '\n' -> if (depth == 1) {
                    close(i)
                    return found
                }
            }
            i++
        }
        return found
    }

    private fun step(text: String, path: List<String>): String? {
        var current = text
        for (name in path) current = fields(current).firstOrNull { it.first == name }?.second ?: return null
        return current
    }

    /** The names that the last check's goals of a function give after a path of fields, each with its type. */
    fun members(function: RtFunction, path: List<String>): List<Pair<String, String>> {
        val report = RattleGoals.of(function.project).current ?: return emptyList()
        val names = setOfNotNull(Generated.of(function)?.name, function.name)
        val found = LinkedHashMap<String, String>()
        for (diagnostic in report.diagnostics) {
            val goals = diagnostic.goals?.takeIf { it.function in names } ?: continue
            for (fact in goals.goals.flatMap { it.known }) {
                if (path.isEmpty()) {
                    found.putIfAbsent(fact.name, short(fact.text.substringAfter(" : ")))
                } else if (path.first() == fact.name) {
                    val inside = step(fact.text.substringAfter(" : "), path.drop(1)) ?: continue
                    for ((name, type) in fields(inside)) found.putIfAbsent(name, short(type))
                }
            }
        }
        return found.toList()
    }

    fun members(ref: AnttNameRef): List<Pair<String, String>> {
        val (functions, path) = RtProofState.knownChain(ref) ?: return emptyList()
        return functions.flatMap { members(it, path) }.distinctBy { it.first }
    }

    private fun short(type: String): String = StringUtil.shortenTextWithEllipsis(type.lineSequence().first().trim(), 60, 0)
}
