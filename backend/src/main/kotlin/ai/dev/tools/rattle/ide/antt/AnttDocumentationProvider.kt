package ai.dev.tools.rattle.ide.antt

import ai.dev.tools.rattle.antt.lexer.AnttTokens
import ai.dev.tools.rattle.antt.project.AnttProjects
import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.antt.psi.AnttElementTypes
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.antt.psi.AnttNamedDecl
import ai.dev.tools.rattle.antt.resolve.AnttScope
import ai.dev.tools.rattle.ide.RattleBundle
import com.intellij.lang.documentation.AbstractDocumentationProvider
import com.intellij.lang.documentation.DocumentationMarkup
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiWhiteSpace

/** Quick Documentation for AnTT: a name's module, its declaration, and the comment above it. */
class AnttDocumentationProvider : AbstractDocumentationProvider() {
    override fun getQuickNavigateInfo(element: PsiElement?, originalElement: PsiElement?): String? = when (element) {
        is AnttDefinedName -> StringUtil.escapeXmlEntities(AnttDocs.declaration(element))
        is AnttFile -> AnttProjects.virtualFile(element)?.let(AnttProjects::moduleName)?.let { "module $it" }
        else -> null
    }

    override fun generateDoc(element: PsiElement?, originalElement: PsiElement?): String? = when (element) {
        is AnttDefinedName -> AnttDocs.render(element)
        is AnttFile -> AnttDocs.renderFile(element)
        else -> null
    }
}

object AnttDocs {
    private val SPACES = Regex("[ \t]+")

    /**
     * A declaration's text without the block under its `where`, with the spaces of each line squeezed. A
     * type keeps its `where`, which its constructors follow; a signature loses the one of its local functions.
     */
    fun declaration(name: AnttDefinedName): String {
        val holder = name.parent
        val node = holder.node
        if (name.isAlias) return holder.text.trim().replace(SPACES, " ")
        val block = node.findChildByType(AnttElementTypes.BLOCK)
        val end = block?.startOffset ?: node.textRange.endOffset
        var declared = holder.containingFile.text.substring(node.startOffset, end).trimEnd()
        if (block != null && node.elementType === AnttElementTypes.SIGNATURE) declared = declared.removeSuffix("where").trimEnd()
        return declared.lines().joinToString("\n") { line ->
            val squeezed = line.trim().replace(SPACES, " ")
            if (line.startsWith(" ") || line.startsWith("\t")) "  $squeezed" else squeezed
        }
    }

    /** The `--` lines right above a declaration, without their marks. */
    fun comment(declaration: PsiElement): String {
        val lines = ArrayList<String>()
        var before = declaration.prevSibling
        while (before != null) {
            if (before is PsiWhiteSpace) {
                // An empty line parts a comment from what follows it.
                if (before.text.count { it == '\n' } > 1) break
                before = before.prevSibling
                continue
            }
            val type = before.node.elementType
            if (type === AnttTokens.LINE_COMMENT) {
                lines.add(0, before.text.removePrefix("--").removePrefix(" ").removePrefix("| "))
            } else if (type === AnttTokens.BLOCK_COMMENT) {
                lines.addAll(0, before.text.removePrefix("{-").removeSuffix("-}").trim().lines().map { it.trim() })
            } else {
                break
            }
            before = before.prevSibling
        }
        return lines.joinToString("\n").trim()
    }

    private fun place(name: AnttDefinedName): String? {
        val module = AnttProjects.virtualFile(name)?.let(AnttProjects::moduleName)
        val owner = name.owner?.let { "${it.kind} ${it.name}" }
        return listOfNotNull(module, owner).joinToString(" · ").ifEmpty { null }
    }

    fun render(name: AnttDefinedName): String {
        val html = StringBuilder()
        html.append(DocumentationMarkup.DEFINITION_START)
        place(name)?.let {
            html.append(DocumentationMarkup.GRAYED_START).append(StringUtil.escapeXmlEntities(it)).append(DocumentationMarkup.GRAYED_END).append("<br>")
        }
        html.append("<pre>").append(StringUtil.escapeXmlEntities(declaration(name))).append("</pre>")
        html.append(DocumentationMarkup.DEFINITION_END)
        val comment = comment(name.parent)
        if (comment.isNotEmpty()) {
            html.append(DocumentationMarkup.CONTENT_START)
            comment.split(Regex("\n\\s*\n")).forEach { html.append("<p>").append(StringUtil.escapeXmlEntities(it.replace('\n', ' '))).append("</p>") }
            html.append(DocumentationMarkup.CONTENT_END)
        }
        val decl = name.parent as? AnttNamedDecl
        val kind = decl?.node?.elementType
        if (decl != null && (kind === AnttElementTypes.DATA_DECL || kind === AnttElementTypes.RECORD_DECL)) {
            val members = AnttScope.members(decl)
            if (members.isNotEmpty()) {
                html.append(DocumentationMarkup.SECTIONS_START)
                html.append(DocumentationMarkup.SECTION_HEADER_START)
                    .append(if (kind === AnttElementTypes.DATA_DECL) RattleBundle.message("antt.documentation.provider.constructors") else RattleBundle.message("antt.documentation.provider.fields"))
                    .append(DocumentationMarkup.SECTION_SEPARATOR)
                    .append(members.joinToString("<br>") { "<code>${StringUtil.escapeXmlEntities(it.text)}</code>" })
                    .append(DocumentationMarkup.SECTION_END)
                html.append(DocumentationMarkup.SECTIONS_END)
            }
        }
        return html.toString()
    }

    fun renderFile(file: AnttFile): String {
        val module = AnttProjects.virtualFile(file)?.let(AnttProjects::moduleName) ?: file.name
        val html = StringBuilder()
        html.append(DocumentationMarkup.DEFINITION_START).append("<code>module ").append(StringUtil.escapeXmlEntities(module)).append("</code>")
            .append(DocumentationMarkup.DEFINITION_END)
        // The comment at the top of the file says what the module is for.
        val lines = ArrayList<String>()
        var child = file.firstChild
        while (child != null && (child is PsiWhiteSpace || child.node.elementType === AnttTokens.LINE_COMMENT)) {
            if (child !is PsiWhiteSpace) lines += child.text.removePrefix("--").removePrefix(" ")
            child = child.nextSibling
        }
        if (lines.isNotEmpty()) {
            html.append(DocumentationMarkup.CONTENT_START).append("<p>").append(StringUtil.escapeXmlEntities(lines.joinToString(" ")))
                .append("</p>").append(DocumentationMarkup.CONTENT_END)
        }
        return html.toString()
    }
}
