package ai.dev.tools.rattle.project

/**
 * What a `BUILD.bazel` file says of the crates of its folder. It is read as text: each call with a `name`
 * is a rule, and the strings of its `deps` and `test_deps` are labels.
 */
object RtBuildFile {
    val FILE_NAMES: Set<String> = setOf("BUILD.bazel", "BUILD")

    data class Rule(
        val kind: String,
        val name: String,
        val deps: List<String>,
        val testDeps: List<String>,
        /** For a `rattle_test`: the crate whose tests it runs, as `:stack`. */
        val crate: String? = null,
    ) {
        /** A crate's name is its target's, up to the first dot. */
        val crateName: String get() = name.substringBefore('.')
    }

    /** A label, such as `@rattle//library/std` or `//tests/a:b` or `:b`. */
    data class Label(val packagePath: String?, val target: String) {
        val crateName: String get() = target.substringBefore('.')
    }

    fun label(text: String): Label? {
        val withoutRepository = if (text.startsWith("@")) text.substringAfter("//", "").let { "//$it" } else text
        return when {
            withoutRepository.startsWith("//") -> {
                val path = withoutRepository.removePrefix("//")
                val packagePath = path.substringBefore(':')
                val target = if (':' in path) path.substringAfter(':') else packagePath.substringAfterLast('/')
                if (target.isEmpty()) null else Label(packagePath, target)
            }
            withoutRepository.startsWith(":") -> Label(null, withoutRepository.removePrefix(":")).takeIf { it.target.isNotEmpty() }
            else -> null
        }
    }

    fun parse(text: CharSequence): List<Rule> {
        val rules = ArrayList<Rule>()
        var i = 0
        val length = text.length
        while (i < length) {
            val c = text[i]
            when {
                c == '#' -> i = lineEnd(text, i)
                c == '"' || c == '\'' -> i = stringEnd(text, i)
                c.isLetter() || c == '_' -> {
                    val start = i
                    while (i < length && (text[i].isLetterOrDigit() || text[i] == '_' || text[i] == '.')) i++
                    val kind = text.subSequence(start, i).toString()
                    var open = i
                    while (open < length && (text[open] == ' ' || text[open] == '\t')) open++
                    if (open < length && text[open] == '(') {
                        val arguments = HashMap<String, List<String>>()
                        i = arguments(text, open + 1, arguments)
                        val name = arguments["name"]?.singleOrNull()
                        if (name != null) {
                            rules += Rule(kind, name, arguments["deps"].orEmpty(), arguments["test_deps"].orEmpty(), arguments["crate"]?.singleOrNull())
                        }
                    }
                }
                else -> i++
            }
        }
        return rules
    }

    private fun lineEnd(text: CharSequence, from: Int): Int {
        var i = from
        while (i < text.length && text[i] != '\n') i++
        return i
    }

    /** The place after the string that starts at [from]. */
    private fun stringEnd(text: CharSequence, from: Int): Int {
        val quote = text[from]
        val isTriple = from + 2 < text.length && text[from + 1] == quote && text[from + 2] == quote
        var i = from + if (isTriple) 3 else 1
        while (i < text.length) {
            val c = text[i]
            when {
                c == '\\' -> i += 2
                c == quote -> {
                    if (!isTriple) return i + 1
                    if (i + 2 < text.length && text[i + 1] == quote && text[i + 2] == quote) return i + 3
                    i++
                }
                c == '\n' && !isTriple -> return i
                else -> i++
            }
        }
        return text.length
    }

    /** Reads a call's arguments from after its `(`, and gives the place after its `)`. */
    private fun arguments(text: CharSequence, from: Int, found: MutableMap<String, List<String>>): Int {
        var i = from
        var depth = 1
        var key: String? = null
        var strings = ArrayList<String>()
        fun close() {
            key?.let { found[it] = strings }
            key = null
            strings = ArrayList()
        }
        while (i < text.length) {
            val c = text[i]
            when {
                c == '#' -> i = lineEnd(text, i)
                c == '"' || c == '\'' -> {
                    val end = stringEnd(text, i)
                    val isTriple = end - i >= 6 && text[i + 1] == c && text[i + 2] == c
                    val margin = if (isTriple) 3 else 1
                    if (key != null && end - margin >= i + margin) strings += text.subSequence(i + margin, end - margin).toString()
                    i = end
                }
                c == '(' || c == '[' || c == '{' -> {
                    depth++
                    i++
                }
                c == ')' || c == ']' || c == '}' -> {
                    depth--
                    i++
                    if (depth == 0) {
                        close()
                        return i
                    }
                }
                c == ',' && depth == 1 -> {
                    close()
                    i++
                }
                depth == 1 && key == null && (c.isLetter() || c == '_') -> {
                    val start = i
                    while (i < text.length && (text[i].isLetterOrDigit() || text[i] == '_')) i++
                    var after = i
                    while (after < text.length && text[after].isWhitespace()) after++
                    if (after < text.length && text[after] == '=' && (after + 1 >= text.length || text[after + 1] != '=')) {
                        key = text.subSequence(start, i).toString()
                        i = after + 1
                    }
                }
                else -> i++
            }
        }
        close()
        return i
    }
}
