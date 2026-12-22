package ai.dev.tools.rattle.antt.editor

/**
 * The signs of AnTT that a keyboard lacks, each by the short names it is typed with after a backslash:
 * `\to` for `→`, `\lam` for `λ`. The names follow LaTeX and the input methods of Agda and Lean where those
 * have one. The table holds the signs that the text of Rattle's own libraries uses most.
 */
object AnttSymbols {
    const val ESCAPE = '\\'

    /** A short name with its sign, in the order they are offered. A sign may have several names. */
    val TABLE: List<Pair<String, String>> = listOf(
        // Arrows and binders
        "to" to "→", "->" to "→", "r" to "→",
        "lam" to "λ", "fun" to "λ", "Gl" to "λ",
        "mapsto" to "↦", "|->" to "↦",
        "gets" to "←", "<-" to "←", "l" to "←",
        "iff" to "↔", "<->" to "↔",
        "=>" to "⇒", "implies" to "⇒",
        "all" to "∀", "forall" to "∀",
        "ex" to "∃", "exists" to "∃",
        // Relations
        "equiv" to "≡", "==" to "≡",
        "nequiv" to "≢", "ne" to "≢", "==n" to "≢",
        "neq" to "≠", "!=" to "≠",
        "le" to "≤", "<=" to "≤",
        "ge" to "≥", ">=" to "≥",
        "in" to "∈",
        "sub" to "⊆", "subseteq" to "⊆",
        "sqsub" to "⊑", "[=" to "⊑",
        "simeq" to "≃", "~-" to "≃",
        "approx" to "≈", "~~" to "≈",
        "mid" to "∣", "|" to "∣",
        "parallel" to "∥", "||" to "∥",
        "vdash" to "⊢", "|-" to "⊢",
        ":=" to "≔", "defeq" to "≔",
        // Operators
        "x" to "×", "times" to "×",
        "::" to "∷", "cons" to "∷",
        "." to "∙", "bu" to "∙",
        "cdot" to "·",
        "ast" to "∗", "*" to "∗",
        "star" to "⋆",
        "o" to "∘", "circ" to "∘", "comp" to "∘",
        ";" to "⨾", "seq" to "⨾",
        "u+" to "⊎", "uplus" to "⊎",
        "o+" to "⊕", "oplus" to "⊕",
        "lub" to "⊔", "sqcup" to "⊔",
        "cup" to "∪", "un" to "∪",
        "cap" to "∩", "i" to "∩",
        "pm" to "±",
        "tr" to "▸",
        // Logic
        "not" to "¬", "neg" to "¬",
        "and" to "∧", "wedge" to "∧",
        "or" to "∨", "vee" to "∨",
        "bot" to "⊥", "top" to "⊤",
        "empty" to "∅",
        "inf" to "∞",
        // Brackets and marks of the language
        "slot" to "◌", "_" to "◌",
        "{{" to "⦃", "}}" to "⦄",
        "<" to "⟨", "langle" to "⟨",
        ">" to "⟩", "rangle" to "⟩",
        "<<" to "«", ">>" to "»",
        // Sets of numbers and levels
        "N" to "ℕ", "nat" to "ℕ",
        "Z" to "ℤ", "int" to "ℤ",
        "Q" to "ℚ", "R" to "ℝ", "I" to "𝕀",
        "ell" to "𝓁", "lev" to "ℓ",
        "b0" to "𝟘", "b1" to "𝟙",
        // Subscripts and superscripts
        "_0" to "₀", "_1" to "₁", "_2" to "₂", "_3" to "₃", "_4" to "₄",
        "_5" to "₅", "_6" to "₆", "_7" to "₇", "_8" to "₈", "_9" to "₉",
        "^1" to "¹", "^-" to "⁻",
        // Greek letters
        "alpha" to "α", "Ga" to "α", "beta" to "β", "Gb" to "β", "gamma" to "γ", "Gg" to "γ",
        "delta" to "δ", "Gd" to "δ", "epsilon" to "ε", "Ge" to "ε", "iota" to "ι", "kappa" to "κ",
        "mu" to "μ", "pi" to "π", "rho" to "ρ", "sigma" to "σ", "tau" to "τ", "phi" to "φ",
        "chi" to "χ", "omega" to "ω",
        "Gamma" to "Γ", "Delta" to "Δ", "Sigma" to "Σ", "Phi" to "Φ", "Pi" to "Π", "Omega" to "Ω",
    )

    private val BY_NAME: Map<String, String> = TABLE.toMap()

    /** The sign of a short name, without its backslash. */
    fun symbol(name: String): String? = BY_NAME[name]

    /** The short names of a sign, as a hint of how to type it. */
    fun namesOf(symbol: String): List<String> = TABLE.filter { it.second == symbol }.map { it.first }

    /**
     * Where the short name that ends at [offset] begins, at its backslash: the offset of `\` in `a \to`. A
     * name has no blanks and no second backslash. Nothing if no backslash begins the word before the offset.
     */
    fun startOfName(text: CharSequence, offset: Int): Int? {
        var start = offset
        while (start > 0) {
            val c = text[start - 1]
            if (c == ESCAPE) return start - 1
            if (c.isWhitespace()) return null
            start--
        }
        return null
    }
}
