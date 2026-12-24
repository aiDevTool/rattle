package ai.dev.tools.rattle.ssr

import ai.dev.tools.rattle.ide.templates.RattleTemplateContext
import ai.dev.tools.rattle.lang.RattleFileType
import ai.dev.tools.rattle.lang.RattleLanguage
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.parser.RtParsing
import ai.dev.tools.rattle.psi.RtBlock
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFunction
import com.intellij.codeInsight.template.TemplateContextType
import com.intellij.lang.Language
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.structuralsearch.MatchOptions
import com.intellij.structuralsearch.MatchVariableConstraint
import com.intellij.structuralsearch.PatternContextInfo
import com.intellij.structuralsearch.PredefinedConfigurationUtil
import com.intellij.structuralsearch.StructuralSearchProfileBase
import com.intellij.structuralsearch.impl.matcher.predicates.MatchPredicate
import com.intellij.structuralsearch.plugin.ui.Configuration
import com.intellij.structuralsearch.plugin.ui.UIUtil

/**
 * Search Structurally and Replace Structurally for Rattle. A template is Rattle's code with variables
 * such as `$value$`: items as they stand in a file, or statements or an expression as they stand in a
 * function's body. The platform's own matcher compares the two trees node by node, and a variable takes
 * the place of a name, of an expression, of a type, of a pattern or of all the text of a clause. Between
 * the braces of an impl, a trait or a module it stands for a member, and in a struct's for a field: there
 * the parser reads a lone variable as one ([RtParsing.isTemplate]), which in code is an error. A variable
 * that is an expression can be asked for its type ([RattleExpressionTypePredicate]).
 */
class RattleStructuralSearchProfile : StructuralSearchProfileBase() {
    override fun getVarPrefixes(): Array<String> = arrayOf(VARIABLE_PREFIX)

    override fun isMyLanguage(language: Language): Boolean = language === RattleLanguage

    override fun getDefaultFileType(fileType: LanguageFileType?): LanguageFileType = fileType ?: RattleFileType

    override fun getTemplateContextTypeClass(): Class<out TemplateContextType> = RattleTemplateContext::class.java

    override fun isIdentifier(element: PsiElement?): Boolean = element?.node?.elementType === RtTokens.IDENTIFIER

    /** What stands between the nodes that one variable takes: `$arguments$` takes `a, b`. */
    override fun getVariableDelimiters(): TokenSet = DELIMITERS

    override fun createPatternTree(
        text: String, contextInfo: PatternContextInfo, fileType: LanguageFileType, language: Language, project: Project,
        physical: Boolean,
    ): Array<PsiElement> = patternTree(text, project, physical)

    /**
     * The filter by type is for a variable that stands for an expression; the others that the platform has
     * for every language (text, count) stay as they are.
     */
    override fun isApplicableConstraint(constraintName: String, variableNode: PsiElement?, completePattern: Boolean, target: Boolean): Boolean =
        when (constraintName) {
            UIUtil.TYPE, UIUtil.TYPE_REGEX -> variableNode != null && RattleExpressionTypePredicate.expressionOf(variableNode) != null
            else -> super.isApplicableConstraint(constraintName, variableNode, completePattern, target)
        }

    override fun getCustomPredicates(constraint: MatchVariableConstraint, name: String, options: MatchOptions): List<MatchPredicate> {
        val predicate = RattleExpressionTypePredicate.of(constraint) ?: return emptyList()
        return listOf(predicate)
    }

    override fun getPredefinedTemplates(): Array<Configuration> = arrayOf(
        template("Calls of a method", "\$receiver\$.\$method\$('_arguments*)"),
        template("Calls of unwrap", "\$value\$.unwrap()"),
        template("Comparisons with true", "\$value\$ == true"),
        template("Loops with no condition", "loop { '_statements* }"),
        template("Structs", "struct \$Name\$ { '_fields* }"),
        template("Impls of a trait", "impl \$Trait\$ for \$Type\$ { '_members* }"),
        template("Traits", "trait \$Name\$ { '_members* }"),
        template("Functions that require", "fn \$name\$('_parameters*) requires { \$condition\$ } { '_statements* }"),
        template(
            "Functions that require and ensure",
            "fn \$name\$('_parameters*) -> \$Result\$ requires { \$condition\$ } ensures { \$promise\$ } { '_statements* }",
        ),
    )

    private fun template(name: String, criteria: String): Configuration =
        PredefinedConfigurationUtil.createConfiguration(name, name, criteria, "Rattle", RattleFileType)

    companion object {
        /** A variable `$x$` is read as the name `_____x`, so that a template parses as code. */
        const val VARIABLE_PREFIX: String = RtParsing.TEMPLATE_VARIABLE_PREFIX

        private val DELIMITERS = TokenSet.create(RtTokens.COMMA)

        /** A clause's text is one token, so a variable that is all of it has to stand in it alone. */
        private val VARIABLE_IN_BRACES = Regex("""\{\s*(""" + VARIABLE_PREFIX + """\w+)\s*}""")

        private const val BODY_START = "fn _____body() {\n"

        /**
         * The nodes of a template. It is read as a file's items; if that has errors, as a body's
         * statements; and one expression with no `;` stands for itself, so that it is found wherever
         * such an expression is.
         */
        fun patternTree(template: String, project: Project, physical: Boolean): Array<PsiElement> {
            val text = VARIABLE_IN_BRACES.replace(template) { "{" + it.groupValues[1] + "}" }
            val factory = PsiFileFactory.getInstance(project)
            // The text is parsed here, while it is known for a template, and not at a later look at the tree.
            fun read(text: String): PsiFile = RtParsing.asTemplate {
                factory.createFileFromText("__dummy.rt", RattleLanguage, text, physical, true).also { it.node.firstChildNode }
            }
            val asItems = read(text)
            if (!hasErrors(asItems)) return significant(asItems)
            val asBody = read(BODY_START + text + "\n}")
            val block = PsiTreeUtil.findChildOfType(asBody, RtFunction::class.java)?.let { PsiTreeUtil.getChildOfType(it, RtBlock::class.java) }
            // A template that is neither shows the errors of its reading as items.
            if (block == null || hasErrors(asBody)) return significant(asItems)
            val statements = significant(block).filter { it.node.elementType !== RtTokens.LBRACE && it.node.elementType !== RtTokens.RBRACE }
            val only = statements.singleOrNull()
            if (only != null && only.node.elementType === RtElementTypes.EXPR_STMT && only.node.findChildByType(RtTokens.SEMICOLON) == null) {
                return significant(only)
            }
            return statements.toTypedArray()
        }

        private fun hasErrors(file: PsiFile): Boolean = PsiTreeUtil.findChildOfType(file, PsiErrorElement::class.java) != null

        private fun significant(parent: PsiElement): Array<PsiElement> =
            parent.children.filter { it !is PsiWhiteSpace && it !is PsiComment }.toTypedArray()
    }
}
