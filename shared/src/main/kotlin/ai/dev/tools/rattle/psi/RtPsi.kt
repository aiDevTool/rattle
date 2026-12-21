package ai.dev.tools.rattle.psi

import ai.dev.tools.rattle.lexer.RtTokens
import com.intellij.icons.AllIcons
import com.intellij.lang.ASTNode
import com.intellij.navigation.ItemPresentation
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.PsiTreeUtil
import javax.swing.Icon

/** Something that a name declares. */
interface RtNamedElement : PsiNameIdentifierOwner {
    /** What kind of thing it is, for a message: "function", "struct". */
    val kind: String

    val icon: Icon?
}

/** An item: what a file, a module, a trait or an impl holds. */
interface RtItem : PsiElement {
    val isPublic: Boolean get() = node.findChildByType(RtElementTypes.VISIBILITY) != null

    val attributes: List<RtAttribute> get() = PsiTreeUtil.getChildrenOfTypeAsList(this, RtAttribute::class.java)

    /** Whether it has an attribute of this name, as `#[total]` has `total`. */
    fun hasAttribute(name: String): Boolean = attributes.any { it.attributeName == name }
}

/** What holds items: a file, or the braces of a module, a trait or an impl. */
interface RtItemsOwner : PsiElement {
    val items: List<RtItem> get() = PsiTreeUtil.getChildrenOfTypeAsList(this, RtItem::class.java)
}

abstract class RtNamedElementImpl(node: ASTNode) : RtElement(node), RtNamedElement {
    override fun getNameIdentifier(): PsiElement? = node.findChildByType(NAME_TOKENS)?.psi

    /** The name as the code means it: `r#type` is the name `type`. */
    override fun getName(): String? = nameIdentifier?.text?.removePrefix("r#")

    override fun setName(name: String): PsiElement {
        val old = nameIdentifier ?: return this
        old.replace(RtPsiFactory.createIdentifier(project, name))
        return this
    }

    override fun getTextOffset(): Int = nameIdentifier?.textOffset ?: super.getTextOffset()

    override val icon: Icon? get() = null

    override fun getPresentation(): ItemPresentation = object : ItemPresentation {
        override fun getPresentableText(): String = this@RtNamedElementImpl.presentableText

        override fun getLocationString(): String? = null

        override fun getIcon(unused: Boolean): Icon? = this@RtNamedElementImpl.icon
    }

    /** The text for the structure view and for lists of symbols. */
    open val presentableText: String get() = name ?: "<unnamed>"

    companion object {
        private val NAME_TOKENS = TokenSet.create(RtTokens.IDENTIFIER)
    }
}

class RtAttribute(node: ASTNode) : RtElement(node) {
    val isInner: Boolean get() = node.elementType === RtElementTypes.INNER_ATTR

    val meta: RtElement? get() = PsiTreeUtil.getChildOfType(this, RtMeta::class.java)

    /** The attribute's name: `derive` for `#[derive(Drop)]`, and `rattlefmt::skip` in full. */
    val attributeName: String? get() = (meta as? RtMeta)?.metaName
}

class RtMeta(node: ASTNode) : RtElement(node) {
    val path: RtPath? get() = PsiTreeUtil.getChildOfType(this, RtPath::class.java)

    val metaName: String?
        get() = path?.text?.filterNot { it.isWhitespace() } ?: node.findChildByType(RtTokens.UNSAFE)?.text

    val arguments: PsiElement? get() = node.findChildByType(RtElementTypes.META_ARGS)?.psi
}

class RtPath(node: ASTNode) : RtElement(node) {
    /** The path before the last `::`. */
    val qualifier: RtPath? get() = PsiTreeUtil.getChildOfType(this, RtPath::class.java)

    /** The last name, which may be `self`, `Self`, `crate` or `super`. */
    val referenceNameElement: PsiElement? get() = node.findChildByType(SEGMENT_NAMES)?.psi

    val referenceName: String? get() = referenceNameElement?.text?.removePrefix("r#")

    val typeArguments: PsiElement? get() = node.findChildByType(RtElementTypes.TYPE_ARGUMENT_LIST)?.psi

    /** Whether it starts with `::`. */
    val isAbsolute: Boolean
        get() = qualifier == null && node.firstChildNode?.elementType === RtTokens.COLON_COLON

    companion object {
        private val SEGMENT_NAMES =
            TokenSet.create(RtTokens.IDENTIFIER, RtTokens.SELF_VALUE, RtTokens.SELF_TYPE, RtTokens.CRATE, RtTokens.SUPER)
    }
}

class RtFunction(node: ASTNode) : RtNamedElementImpl(node), RtItem {
    override val kind: String get() = if (isMethod) "method" else "function"

    val parameterList: PsiElement? get() = node.findChildByType(RtElementTypes.VALUE_PARAMETER_LIST)?.psi

    val selfParameter: PsiElement? get() = parameterList?.node?.findChildByType(RtElementTypes.SELF_PARAMETER)?.psi

    val isMethod: Boolean get() = selfParameter != null

    val returnType: PsiElement? get() = node.findChildByType(RtElementTypes.RET_TYPE)?.psi

    val clauses: List<RtClause> get() = PsiTreeUtil.getChildrenOfTypeAsList(this, RtClause::class.java)

    val block: RtBlock? get() = PsiTreeUtil.getChildOfType(this, RtBlock::class.java)

    val isUnsafe: Boolean get() = node.findChildByType(RtTokens.UNSAFE) != null

    val isAsync: Boolean get() = node.findChildByType(RtTokens.ASYNC) != null

    val isConst: Boolean get() = node.findChildByType(RtTokens.CONST) != null

    /** Whether its body is machine code: `asm fn`. */
    val isAsm: Boolean get() = node.findChildByType(RtTokens.ASM) != null

    val isTest: Boolean get() = hasAttribute("test")

    /** The signature on one line, without attributes, clauses and body. */
    val signatureText: String
        get() {
            val from = node.findChildByType(RtTokens.FN) ?: return name.orEmpty()
            val to = (node.findChildByType(RtElementTypes.WHERE_CLAUSE) ?: node.findChildByType(RtElementTypes.CLAUSE)
                ?: node.findChildByType(RtElementTypes.BLOCK) ?: node.findChildByType(RtTokens.SEMICOLON))
            val end = to?.startOffset ?: node.textRange.endOffset
            return TextRange(from.startOffset, end).shiftLeft(node.startOffset).substring(text).trim().replace(WHITE_SPACE, " ")
        }

    override val presentableText: String
        get() {
            val parameters = parameterList?.text?.replace(WHITE_SPACE, " ") ?: "()"
            val result = returnType?.text?.replace(WHITE_SPACE, " ")?.let { " $it" }.orEmpty()
            return "${name ?: "<unnamed>"}$parameters$result"
        }

    override val icon: Icon get() = if (isMethod) AllIcons.Nodes.Method else AllIcons.Nodes.Function

    companion object {
        private val WHITE_SPACE = Regex("\\s+")
    }
}

class RtStructItem(node: ASTNode) : RtNamedElementImpl(node), RtItem {
    override val kind: String get() = "struct"

    val namedFields: List<RtNamedElement>
        get() = node.findChildByType(RtElementTypes.NAMED_FIELDS)?.psi
            ?.let { PsiTreeUtil.getChildrenOfTypeAsList(it, RtNamedElement::class.java) }.orEmpty()

    override val icon: Icon get() = AllIcons.Nodes.Class
}

class RtEnumItem(node: ASTNode) : RtNamedElementImpl(node), RtItem {
    override val kind: String get() = "enum"

    val variants: List<RtEnumVariant>
        get() = node.findChildByType(RtElementTypes.ENUM_BODY)?.psi
            ?.let { PsiTreeUtil.getChildrenOfTypeAsList(it, RtEnumVariant::class.java) }.orEmpty()

    override val icon: Icon get() = AllIcons.Nodes.Enum
}

class RtEnumVariant(node: ASTNode) : RtNamedElementImpl(node) {
    override val kind: String get() = "variant"

    override val icon: Icon get() = AllIcons.Nodes.Field
}

class RtTraitItem(node: ASTNode) : RtNamedElementImpl(node), RtItem {
    override val kind: String get() = "trait"

    val members: RtMembers? get() = PsiTreeUtil.getChildOfType(this, RtMembers::class.java)

    override val icon: Icon get() = AllIcons.Nodes.Interface
}

class RtImplItem(node: ASTNode) : RtElement(node), RtItem {
    val traitRef: PsiElement? get() = node.findChildByType(RtElementTypes.TRAIT_REF)?.psi

    /** The type that the impl is for. */
    val selfType: PsiElement? get() = node.getChildren(RtElementTypes.TYPES).firstOrNull()?.psi

    /** The name of a named impl, as in `impl Ord for Point as ByX`. */
    val implName: String?
        get() = node.findChildByType(RtElementTypes.IMPL_NAME)?.findChildByType(RtTokens.IDENTIFIER)?.text

    val members: RtMembers? get() = PsiTreeUtil.getChildOfType(this, RtMembers::class.java)

    val presentableText: String
        get() {
            val type = selfType?.text?.replace(Regex("\\s+"), " ") ?: "<unknown>"
            val trait = traitRef?.text?.replace(Regex("\\s+"), " ")
            val named = implName?.let { " as $it" }.orEmpty()
            return if (trait != null) "impl $trait for $type$named" else "impl $type"
        }

    override fun getPresentation(): ItemPresentation = object : ItemPresentation {
        override fun getPresentableText(): String = this@RtImplItem.presentableText

        override fun getLocationString(): String? = null

        override fun getIcon(unused: Boolean): Icon = AllIcons.Nodes.AbstractClass
    }
}

class RtTypeAlias(node: ASTNode) : RtNamedElementImpl(node), RtItem {
    override val kind: String get() = "type alias"

    override val icon: Icon get() = AllIcons.Nodes.Type
}

class RtConstant(node: ASTNode) : RtNamedElementImpl(node), RtItem {
    override val kind: String get() = "constant"

    override val icon: Icon get() = AllIcons.Nodes.Constant
}

class RtStaticItem(node: ASTNode) : RtNamedElementImpl(node), RtItem {
    override val kind: String get() = "static"

    val isMutable: Boolean get() = node.findChildByType(RtTokens.MUT) != null

    override val icon: Icon get() = AllIcons.Nodes.Variable
}

/** `mod name { .. }` */
class RtModItem(node: ASTNode) : RtNamedElementImpl(node), RtItem {
    override val kind: String get() = "module"

    val members: RtMembers? get() = PsiTreeUtil.getChildOfType(this, RtMembers::class.java)

    override val icon: Icon get() = AllIcons.Nodes.Package
}

/** `mod name;`, whose items are in a file of that name. */
class RtModDecl(node: ASTNode) : RtNamedElementImpl(node), RtItem {
    override val kind: String get() = "module"

    override val icon: Icon get() = AllIcons.Nodes.Package
}

class RtMacroRules(node: ASTNode) : RtNamedElementImpl(node), RtItem {
    override val kind: String get() = "macro"

    override val presentableText: String get() = "${name ?: "<unnamed>"}!"

    override val icon: Icon get() = AllIcons.Nodes.Template
}

class RtMacroCall(node: ASTNode) : RtElement(node), RtItem {
    val path: RtPath? get() = PsiTreeUtil.getChildOfType(this, RtPath::class.java)

    val macroName: String? get() = path?.referenceName
}

class RtUseItem(node: ASTNode) : RtElement(node), RtItem

class RtExternCrate(node: ASTNode) : RtNamedElementImpl(node), RtItem {
    override val kind: String get() = "crate"
}

class RtExternBlock(node: ASTNode) : RtElement(node), RtItem {
    val members: RtMembers? get() = PsiTreeUtil.getChildOfType(this, RtMembers::class.java)

    /** `extern "C"` */
    val presentableText: String
        get() = node.findChildByType(RtElementTypes.EXTERN_ABI)?.text?.replace(Regex("\\s+"), " ") ?: "extern"

    override fun getPresentation(): ItemPresentation = object : ItemPresentation {
        override fun getPresentableText(): String = this@RtExternBlock.presentableText

        override fun getLocationString(): String? = null

        override fun getIcon(unused: Boolean): Icon = AllIcons.Nodes.Package
    }
}

/** `ghost { from .. use .. };`, which brings AnTT names into a file's clauses. */
class RtGhostUse(node: ASTNode) : RtElement(node), RtItem {
    val anttBlock: RtAnttBlock? get() = PsiTreeUtil.getChildOfType(this, RtAnttBlock::class.java)
}

/** A ghost member of a trait or an impl: `ghost value: { Self → ℕ };` */
class RtGhostItem(node: ASTNode) : RtNamedElementImpl(node), RtItem {
    override val kind: String get() = "ghost member"

    override val presentableText: String get() = "ghost ${name ?: "<unnamed>"}"

    override val icon: Icon get() = AllIcons.Nodes.Property
}

class RtNamedField(node: ASTNode) : RtNamedElementImpl(node) {
    override val kind: String get() = "field"

    val isPinned: Boolean get() = node.findChildByType(RtTokens.PIN) != null

    val typeElement: PsiElement? get() = node.getChildren(RtElementTypes.TYPES).firstOrNull()?.psi

    override val presentableText: String
        get() = "${name ?: "<unnamed>"}: ${typeElement?.text?.replace(Regex("\\s+"), " ").orEmpty()}"

    override val icon: Icon get() = AllIcons.Nodes.Field
}

/** A type's invariant: `ghost even: { n % 2 ≡ 0 }`. */
class RtGhostField(node: ASTNode) : RtNamedElementImpl(node) {
    override val kind: String get() = "invariant"

    override val presentableText: String get() = "ghost ${name ?: "<unnamed>"}"

    override val icon: Icon get() = AllIcons.Nodes.Property
}

class RtTypeParameter(node: ASTNode) : RtNamedElementImpl(node) {
    override val kind: String get() = "type parameter"
}

class RtConstParameter(node: ASTNode) : RtNamedElementImpl(node) {
    override val kind: String get() = "const parameter"
}

class RtLevelParameter(node: ASTNode) : RtNamedElementImpl(node) {
    override val kind: String get() = "level"
}

class RtLifetimeParameter(node: ASTNode) : RtNamedElementImpl(node) {
    override val kind: String get() = "lifetime"

    override fun getNameIdentifier(): PsiElement? = node.findChildByType(RtTokens.LIFETIME)?.psi

    override fun getName(): String? = nameIdentifier?.text
}

/** A label before a loop or a block: `'outer:`. */
class RtLabelDecl(node: ASTNode) : RtNamedElementImpl(node) {
    override val kind: String get() = "label"

    override fun getNameIdentifier(): PsiElement? = node.findChildByType(RtTokens.LIFETIME)?.psi

    override fun getName(): String? = nameIdentifier?.text
}

/** A pattern that binds a variable: `x`, `mut x`, `ref x`, `x @ ..`. */
class RtBindingPat(node: ASTNode) : RtNamedElementImpl(node) {
    override val kind: String get() = "variable"

    val isMutable: Boolean get() = node.findChildByType(RtTokens.MUT) != null

    override val icon: Icon get() = AllIcons.Nodes.Variable
}

/** A clause of a contract: `requires { .. }`, `ensures name { .. }`, `ghost limit: { .. }`. */
class RtClause(node: ASTNode) : RtNamedElementImpl(node) {
    override val kind: String get() = "clause"

    /** `requires`, `ensures`, `ghost`, `total_if` and so on. */
    val keyword: String get() = node.firstChildNode.text

    /** Whether it is about raw memory: `requires*`, `ensures*`. */
    val isSpatial: Boolean get() = node.findChildByType(RtTokens.STAR) != null

    val anttBlock: RtAnttBlock? get() = PsiTreeUtil.getChildOfType(this, RtAnttBlock::class.java)

    override val presentableText: String get() = listOfNotNull(keyword, name).joinToString(" ")
}

/** The braces of AnTT text, with the text between them. */
class RtAnttBlock(node: ASTNode) : RtElement(node) {
    val code: PsiElement? get() = node.findChildByType(RtTokens.ANTT_CODE)?.psi
}

class RtBlock(node: ASTNode) : RtElement(node)

class RtMembers(node: ASTNode) : RtElement(node), RtItemsOwner

object RtPsiElements {
    /** The class of each kind of node. Any other kind is a plain [RtElement]. */
    fun create(node: ASTNode): PsiElement = when (node.elementType) {
        RtElementTypes.FUNCTION -> RtFunction(node)
        RtElementTypes.STRUCT_ITEM -> RtStructItem(node)
        RtElementTypes.ENUM_ITEM -> RtEnumItem(node)
        RtElementTypes.ENUM_VARIANT -> RtEnumVariant(node)
        RtElementTypes.TRAIT_ITEM -> RtTraitItem(node)
        RtElementTypes.IMPL_ITEM -> RtImplItem(node)
        RtElementTypes.TYPE_ALIAS -> RtTypeAlias(node)
        RtElementTypes.CONSTANT -> RtConstant(node)
        RtElementTypes.STATIC_ITEM -> RtStaticItem(node)
        RtElementTypes.MOD_ITEM -> RtModItem(node)
        RtElementTypes.MOD_DECL -> RtModDecl(node)
        RtElementTypes.MACRO_RULES -> RtMacroRules(node)
        RtElementTypes.MACRO_CALL -> RtMacroCall(node)
        RtElementTypes.USE_ITEM -> RtUseItem(node)
        RtElementTypes.EXTERN_CRATE -> RtExternCrate(node)
        RtElementTypes.EXTERN_BLOCK -> RtExternBlock(node)
        RtElementTypes.GHOST_USE -> RtGhostUse(node)
        RtElementTypes.GHOST_ITEM -> RtGhostItem(node)
        RtElementTypes.NAMED_FIELD -> RtNamedField(node)
        RtElementTypes.GHOST_FIELD -> RtGhostField(node)
        RtElementTypes.TYPE_PARAMETER -> RtTypeParameter(node)
        RtElementTypes.CONST_PARAMETER -> RtConstParameter(node)
        RtElementTypes.LEVEL_PARAMETER -> RtLevelParameter(node)
        RtElementTypes.LIFETIME_PARAMETER -> RtLifetimeParameter(node)
        RtElementTypes.LABEL_DECL -> RtLabelDecl(node)
        RtElementTypes.BINDING_PAT -> RtBindingPat(node)
        RtElementTypes.CLAUSE -> RtClause(node)
        RtElementTypes.ANTT_BLOCK -> RtAnttBlock(node)
        RtElementTypes.BLOCK -> RtBlock(node)
        RtElementTypes.MEMBERS -> RtMembers(node)
        RtElementTypes.OUTER_ATTR, RtElementTypes.INNER_ATTR -> RtAttribute(node)
        RtElementTypes.META -> RtMeta(node)
        RtElementTypes.PATH -> RtPath(node)
        else -> RtElement(node)
    }
}
