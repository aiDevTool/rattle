package ai.dev.tools.rattle.testutil

/** A text with tags, such as `<fd>name</fd>`, and where each tag's text lies in the text without them. */
class Tagged(marked: String) {
    data class Range(val tag: String, val start: Int, val end: Int)

    val text: String
    val ranges: List<Range>

    init {
        val plain = StringBuilder()
        val found = ArrayList<Range>()
        val open = ArrayList<Pair<String, Int>>()
        var i = 0
        while (i < marked.length) {
            val match = if (marked[i] == '<') TAG.matchAt(marked, i) else null
            if (match == null) {
                plain.append(marked[i])
                i++
                continue
            }
            val name = match.groupValues[2]
            if (match.groupValues[1].isEmpty()) {
                open += name to plain.length
            } else {
                val (opened, start) = open.removeLast()
                check(opened == name) { "<$opened> is closed by </$name>" }
                found += Range(name, start, plain.length)
            }
            i = match.range.last + 1
        }
        check(open.isEmpty()) { "unclosed tags: $open" }
        text = plain.toString()
        ranges = found.sortedWith(compareBy({ it.start }, { it.end }))
    }

    companion object {
        private val TAG = Regex("<(/?)([a-z]{1,3})>")
    }
}
