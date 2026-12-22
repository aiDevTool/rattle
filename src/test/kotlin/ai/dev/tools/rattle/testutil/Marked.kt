package ai.dev.tools.rattle.testutil

/**
 * Files whose text marks places: `⟦name⟧` is a name that refers to something, and `⟪name⟫` is the declaration
 * that it should name. The marks are no part of the files.
 */
class Marked(files: List<Pair<String, String>>) {
    data class Place(val path: String, val offset: Int)

    val texts: List<Pair<String, String>>
    val references = ArrayList<Place>()
    val declarations = ArrayList<Place>()

    init {
        texts = files.map { (path, marked) ->
            val plain = StringBuilder()
            for (c in marked) {
                when (c) {
                    '⟦' -> references += Place(path, plain.length)
                    '⟪' -> declarations += Place(path, plain.length)
                    '⟧', '⟫' -> {}
                    else -> plain.append(c)
                }
            }
            path to plain.toString()
        }
    }
}
