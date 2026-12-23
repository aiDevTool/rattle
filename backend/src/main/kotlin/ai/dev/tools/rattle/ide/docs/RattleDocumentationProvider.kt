package ai.dev.tools.rattle.ide.docs

import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtAlias
import ai.dev.tools.rattle.psi.RtAttribute
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtClause
import ai.dev.tools.rattle.psi.RtConstant
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtEnumItem
import ai.dev.tools.rattle.psi.RtEnumVariant
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtGhostField
import ai.dev.tools.rattle.psi.RtGhostItem
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtItem
import ai.dev.tools.rattle.psi.RtMacroRules
import ai.dev.tools.rattle.psi.RtMembers
import ai.dev.tools.rattle.psi.RtModDecl
import ai.dev.tools.rattle.psi.RtModItem
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtNamedField
import ai.dev.tools.rattle.psi.RtStaticItem
import ai.dev.tools.rattle.psi.RtStructItem
import ai.dev.tools.rattle.psi.RtTraitItem
import ai.dev.tools.rattle.psi.RtTypeAlias
import ai.dev.tools.rattle.resolve.RtCrates
import ai.dev.tools.rattle.resolve.RtInference
import ai.dev.tools.rattle.resolve.RtResolveContext
import ai.dev.tools.rattle.types.RtClauseView
import ai.dev.tools.rattle.types.RtTyping
import com.intellij.lang.documentation.AbstractDocumentationProvider
import com.intellij.lang.documentation.DocumentationMarkup
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiWhiteSpace

/**
 * Quick Documentation: where a declaration is, how it is declared, what its doc comment says, and for a
 * function its contract.
 */
class RattleDocumentationProvider : AbstractDocumentationProvider() {
    override fun getQuickNavigateInfo(element: PsiElement?, originalElement: PsiElement?): String? {
        val named = element as? RtNamedElement ?: return (element as? RtFile)?.let { "crate ${RtCrates.crateName(it) ?: it.name}" }
        return StringUtil.escapeXmlEntities(RattleDocs.signature(named))
    }

    override fun generateDoc(element: PsiElement?, originalElement: PsiElement?): String? = when (element) {
        is RtNamedElement -> RattleDocs.render(element)
        is RtFile -> RattleDocs.renderFile(element)
        else -> null
    }
}

object RattleDocs {
    private val SPACES = Regex("\\s+")

    private fun oneLine(text: String): String = text.trim().replace(SPACES, " ")

    /** The node's text from its first child that is no attribute up to the child of one of the [ends]. */
    private fun header(element: PsiElement, vararg ends: com.intellij.psi.tree.IElementType): String {
        val node = element.node
        var first = node.firstChildNode
        while (first != null && (first.elementType === RtElementTypes.OUTER_ATTR || first.psi is PsiWhiteSpace || first.psi is PsiComment)) {
            first = first.treeNext
        }
        first ?: return ""
        var end = first
        while (end != null && end.elementType !in ends) end = end.treeNext
        val to = end?.startOffset ?: node.textRange.endOffset
        return oneLine(element.containingFile.text.substring(first.startOffset, to))
    }

    /** How the thing is declared, on one line and without its body. */
    fun signature(element: RtNamedElement): String = when (element) {
        is RtFunction -> header(element, RtElementTypes.CLAUSE, RtElementTypes.BLOCK, RtTokens.SEMICOLON)
        is RtStructItem -> header(element, RtElementTypes.NAMED_FIELDS, RtElementTypes.TUPLE_FIELDS, RtElementTypes.WHERE_CLAUSE, RtTokens.SEMICOLON)
        is RtEnumItem -> header(element, RtElementTypes.ENUM_BODY, RtElementTypes.WHERE_CLAUSE)
        is RtTraitItem, is RtModItem -> header(element, RtElementTypes.MEMBERS, RtElementTypes.WHERE_CLAUSE)
        is RtConstant, is RtStaticItem, is RtTypeAlias, is RtModDecl -> header(element, RtTokens.SEMICOLON)
        is RtMacroRules -> "macro_rules! ${element.name}"
        is RtNamedField -> oneLine(element.text)
        is RtEnumVariant -> listOfNotNull(element.enum?.name, oneLine(element.text)).joinToString("::")
        is RtGhostField, is RtGhostItem -> oneLine(element.text).removeSuffix(";")
        is RtClause -> oneLine(element.text)
        is RtAlias -> oneLine(element.parent.text)
        is RtBindingPat -> binding(element)
        else -> "${element.kind} ${element.name}"
    }

    private fun binding(element: RtBindingPat): String {
        val holder = element.parent
        val written = holder?.node?.getChildren(RtElementTypes.TYPES)?.firstOrNull()?.text?.let(::oneLine)
        val type = written ?: RtTyping.typeOfBinding(element).takeIf { it.isKnown }?.render()
        val word = if (element.kind == "parameter") "" else "let "
        return word + oneLine(element.text) + type?.let { ": $it" }.orEmpty()
    }

    /** The trait, the impl or the type that holds a member, a field or a variant. */
    private fun owner(element: RtNamedElement): String? {
        val holder = when (element) {
            is RtNamedField, is RtGhostField -> element.parent?.parent
            is RtEnumVariant -> element.enum
            else -> (element.parent as? RtMembers)?.parent
        }
        return when (holder) {
            is RtImplItem -> holder.presentableText
            is RtTraitItem -> "trait ${holder.name}"
            is RtStructItem -> "struct ${holder.name}"
            is RtEnumItem -> "enum ${holder.name}"
            is RtEnumVariant -> "variant ${holder.name}"
            else -> null
        }
    }

    /** The text of the doc comments above a declaration, without their marks. */
    fun docText(element: PsiElement): String {
        val lines = ArrayList<String>()
        var before = element.prevSibling
        while (before != null) {
            if (before is PsiWhiteSpace) {
                before = before.prevSibling
                continue
            }
            val type = before.node.elementType
            if (type === RtTokens.OUTER_LINE_DOC) {
                lines.add(0, before.text.removePrefix("///").removePrefix(" "))
            } else if (type === RtTokens.OUTER_BLOCK_DOC) {
                val inner = before.text.removePrefix("/**").removeSuffix("*/").trimIndent().lines()
                    .map { it.trimStart().removePrefix("*").removePrefix(" ") }
                lines.addAll(0, inner)
            } else if (before !is PsiComment) {
                break
            } else {
                break
            }
            before = before.prevSibling
        }
        return lines.joinToString("\n").trim('\n')
    }

    /** The `//!` lines at the top of a file or of a module's braces. */
    fun innerDocText(holder: PsiElement): String {
        val lines = ArrayList<String>()
        var child = holder.firstChild
        while (child != null) {
            val type = child.node.elementType
            when {
                child is PsiWhiteSpace || type === RtTokens.LBRACE || type === RtTokens.LINE_COMMENT || type === RtTokens.BLOCK_COMMENT -> {}
                type === RtTokens.INNER_LINE_DOC -> lines += child.text.removePrefix("//!").removePrefix(" ")
                type === RtTokens.INNER_BLOCK_DOC -> lines += child.text.removePrefix("/*!").removeSuffix("*/").trimIndent().lines()
                else -> break
            }
            child = child.nextSibling
        }
        return lines.joinToString("\n").trim('\n')
    }

    /** A doc comment as HTML: paragraphs, `code`, fenced code, headings and lists. */
    fun markdown(text: String): String {
        if (text.isBlank()) return ""
        val html = StringBuilder()
        val paragraph = ArrayList<String>()
        var list = false
        fun inline(line: String): String =
            StringUtil.escapeXmlEntities(line)
                .replace(Regex("`([^`]+)`"), "<code>$1</code>")
                .replace(Regex("\\*\\*([^*]+)\\*\\*"), "<b>$1</b>")
                .replace(Regex("\\[([^\\]]+)]\\(([^)\\s]+)\\)"), "$1")
        fun flush() {
            if (paragraph.isNotEmpty()) html.append("<p>").append(paragraph.joinToString(" ") { inline(it) }).append("</p>")
            paragraph.clear()
        }
        fun endList() {
            if (list) html.append("</ul>")
            list = false
        }
        val lines = text.lines()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            when {
                trimmed.startsWith("```") -> {
                    flush()
                    endList()
                    val code = ArrayList<String>()
                    i++
                    while (i < lines.size && !lines[i].trim().startsWith("```")) code += lines[i++]
                    html.append("<pre>").append(StringUtil.escapeXmlEntities(code.joinToString("\n"))).append("</pre>")
                }
                trimmed.isEmpty() -> {
                    flush()
                    endList()
                }
                trimmed.startsWith("#") -> {
                    flush()
                    endList()
                    html.append("<p><b>").append(inline(trimmed.trimStart('#').trim())).append("</b></p>")
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                    flush()
                    if (!list) html.append("<ul>")
                    list = true
                    html.append("<li>").append(inline(trimmed.substring(2))).append("</li>")
                }
                else -> {
                    endList()
                    paragraph += trimmed
                }
            }
            i++
        }
        flush()
        endList()
        return html.toString()
    }

    private fun section(html: StringBuilder, title: String, body: String) {
        html.append(DocumentationMarkup.SECTION_HEADER_START).append(title).append(DocumentationMarkup.SECTION_SEPARATOR)
            .append(body).append(DocumentationMarkup.SECTION_END)
    }

    fun render(element: RtNamedElement): String {
        val html = StringBuilder()
        html.append(DocumentationMarkup.DEFINITION_START)
        val place = listOfNotNull(RtCrates.modulePath(element), owner(element))
        if (place.isNotEmpty() && element !is RtBindingPat) {
            html.append(DocumentationMarkup.GRAYED_START).append(StringUtil.escapeXmlEntities(place.joinToString(" · ")))
                .append(DocumentationMarkup.GRAYED_END).append("<br>")
        }
        html.append("<code>").append(StringUtil.escapeXmlEntities(signature(element))).append("</code>")
        html.append(DocumentationMarkup.DEFINITION_END)
        val doc = markdown(docText(if (element is RtBindingPat) element else element))
        val inner = if (element is RtModItem) markdown(element.members?.let(::innerDocText).orEmpty()) else ""
        if (doc.isNotEmpty() || inner.isNotEmpty()) {
            html.append(DocumentationMarkup.CONTENT_START).append(doc).append(inner).append(DocumentationMarkup.CONTENT_END)
        }
        val sections = StringBuilder()
        if (element is RtItem) {
            val marks = element.attributes.mapNotNull(RtAttribute::attributeName).filter { it in CONTRACT_MARKS }
            if (marks.isNotEmpty()) {
                section(sections, RattleBundle.message("documentation.provider.marks"), marks.joinToString("<br>") { "<code>#[$it]</code> — ${CONTRACT_MARKS.getValue(it)}" })
            }
        }
        if (element is RtBindingPat) {
            // A clause is mathematics: it sees a `u8` as a `ℕ`, and what a `&mut` points to as `x.old` and `x.new`.
            val seen = element.name?.let { RtClauseView.ofVariable(RtTyping.typeOfBinding(element)).render(it) }
            if (seen != null) section(sections, "In a clause:", "<code>${StringUtil.escapeXmlEntities(seen)}</code>")
        }
        if (element is RtFunction && element.clauses.isNotEmpty()) {
            section(
                sections, RattleBundle.message("documentation.provider.contract"),
                element.clauses.joinToString("") { "<pre>${StringUtil.escapeXmlEntities(it.text.trimIndent())}</pre>" },
            )
        }
        if (element is RtStructItem) {
            val invariants = element.namedFields.filterIsInstance<RtGhostField>()
            if (invariants.isNotEmpty()) {
                section(sections, RattleBundle.message("documentation.provider.invariants"), invariants.joinToString("") { "<pre>${StringUtil.escapeXmlEntities(oneLine(it.text))}</pre>" })
            }
        }
        if (sections.isNotEmpty()) {
            html.append(DocumentationMarkup.SECTIONS_START).append(sections).append(DocumentationMarkup.SECTIONS_END)
        }
        return html.toString()
    }

    fun renderFile(file: RtFile): String {
        val html = StringBuilder()
        html.append(DocumentationMarkup.DEFINITION_START)
        html.append("<code>").append(StringUtil.escapeXmlEntities(RtCrates.modulePath(file) ?: file.name)).append("</code>")
        html.append(DocumentationMarkup.DEFINITION_END)
        val doc = markdown(innerDocText(file))
        if (doc.isNotEmpty()) html.append(DocumentationMarkup.CONTENT_START).append(doc).append(DocumentationMarkup.CONTENT_END)
        return html.toString()
    }

    /** What each of the attributes of a contract promises, after the language's reference. */
    val CONTRACT_MARKS: Map<String, String> = linkedMapOf(
        "total" to RattleBundle.message("documentation.provider.it.doesnt.panic.and.it.ends"),
        "never_panics" to RattleBundle.message("documentation.provider.it.doesnt.panic"),
        "unconfined" to RattleBundle.message("documentation.provider.it.may.exit.and.do.any.io"),
        "partial" to RattleBundle.message("documentation.provider.it.may.panic.or.never.return.whatever"),
    )
}
