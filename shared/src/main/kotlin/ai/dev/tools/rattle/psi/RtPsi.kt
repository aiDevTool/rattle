package ai.dev.tools.rattle.psi

import ai.dev.tools.rattle.lang.RattleSharedBundle
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.resolve.RtBindings
import ai.dev.tools.rattle.resolve.RtCrates
import ai.dev.tools.rattle.resolve.RtProofState
import ai.dev.tools.rattle.resolve.RtProofs
import com.intellij.icons.AllIcons
import com.intellij.lang.ASTNode
import com.intellij.navigation.ItemPresentation
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.SearchScope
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

    /** The items, with what each call of a macro writes in place of the call. */
    val allItems: List<RtItem> get() = ai.dev.tools.rattle.macros.RtMacroExpansions.items(this)
}

abstract class RtNamedElementImpl(node: ASTNode) : RtElement(node), RtNamedElement {
    override fun getNameIdentifier(): PsiElement? = node.findChildByType(NAME_TOKENS)?.psi

    /** The name as the code means it: `r#type` is the name `type`. */
    override fun getName(): String? = nameIdentifier?.text?.removePrefix("r#")

    override fun setName(name: String): PsiElement {
        val old = nameIdentifier ?: return this
        old.replace(createNameToken(name))
        return this
    }

    protected open fun createNameToken(name: String): PsiElement = RtPsiFactory.createIdentifier(project, name)

    override fun getTextOffset(): Int = nameIdentifier?.textOffset ?: super.getTextOffset()

    /** A variable, a label or a generic parameter is used only inside the item that holds it. */
    override fun getUseScope(): SearchScope {
        val isLocal = this is RtBindingPat || this is RtLabelDecl || this is RtLifetimeParameter || this is RtTypeParameter ||
            this is RtConstParameter || this is RtLevelParameter
        if (!isLocal) return super.getUseScope()
        val item = PsiTreeUtil.getParentOfType(this, RtItem::class.java) ?: containingFile
        // What names a loop is also written in the proofs, as the field `loop-i` of the function's invariants.
        // A variable is also read off the function's records there, as `now.count`.
        val proofs = when (this) {
            is RtBindingPat -> (RtProofs.filesNaming(this) + RtProofState.filesReading(this)).distinct()
            is RtLabelDecl -> RtProofs.filesNaming(this)
            else -> emptyList()
        }
        return if (proofs.isEmpty()) LocalSearchScope(item) else LocalSearchScope(arrayOf(item, *proofs.toTypedArray()))
    }

    override val icon: Icon? get() = null

    override fun getPresentation(): ItemPresentation = object : ItemPresentation {
        override fun getPresentableText(): String = this@RtNamedElementImpl.presentableText

        override fun getLocationString(): String? = RtCrates.modulePath(this@RtNamedElementImpl)?.let { RattleSharedBundle.message("psi.in.module", it) }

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
    /** The `<T as Trait>` that a qualified path starts with. */
    val typeQualifier: PsiElement? get() = node.findChildByType(RtElementTypes.TYPE_QUALIFIER)?.psi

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

    val valueParameters: List<RtValueParameter>
        get() = parameterList?.let { PsiTreeUtil.getChildrenOfTypeAsList(it, RtValueParameter::class.java) }.orEmpty()

    val typeParameterList: PsiElement? get() = node.findChildByType(RtElementTypes.TYPE_PARAMETER_LIST)?.psi

    /** The trait or the impl that it is a member of. */
    val owner: PsiElement? get() = (parent as? RtMembers)?.parent?.takeIf { it is RtTraitItem || it is RtImplItem }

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

    /** Whether its name is also a value: `struct Unit;` and `struct Pair(u8, u8);`. */
    val isUnitOrTuple: Boolean get() = node.findChildByType(RtElementTypes.NAMED_FIELDS) == null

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

    val enum: RtEnumItem? get() = parent?.parent as? RtEnumItem

    val namedFields: List<RtNamedElement>
        get() = node.findChildByType(RtElementTypes.NAMED_FIELDS)?.psi
            ?.let { PsiTreeUtil.getChildrenOfTypeAsList(it, RtNamedElement::class.java) }.orEmpty()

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

    val traitPath: RtPath? get() = traitRef?.let { PsiTreeUtil.getChildOfType(it, RtPath::class.java) }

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

    /** The type that it names. A trait's associated type has none. */
    val typeElement: PsiElement? get() = node.getChildren(RtElementTypes.TYPES).firstOrNull()?.psi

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

class RtUseItem(node: ASTNode) : RtElement(node), RtItem {
    val useTree: RtUseTree? get() = PsiTreeUtil.getChildOfType(this, RtUseTree::class.java)
}

/**
 * A part of an import. `use a::{b, c as d};` is the tree `a`, which holds a group of the trees `b` and `c`.
 */
class RtUseTree(node: ASTNode) : RtElement(node) {
    /** Its name, which may be `self`, `super` or `crate`. A `*` and a group have none. */
    val nameElement: PsiElement? get() = node.findChildByType(NAMES)?.psi

    val referenceName: String? get() = nameElement?.text?.removePrefix("r#")

    val isGlob: Boolean get() = node.findChildByType(RtTokens.STAR) != null

    val group: PsiElement? get() = node.findChildByType(RtElementTypes.USE_GROUP)?.psi

    /** The tree that follows its `::`. */
    val child: RtUseTree? get() = PsiTreeUtil.getChildOfType(this, RtUseTree::class.java)

    /** The trees of its group. */
    val groupTrees: List<RtUseTree>
        get() = group?.let { PsiTreeUtil.getChildrenOfTypeAsList(it, RtUseTree::class.java) }.orEmpty()

    /** The tree whose name comes before this one's `::`. */
    val qualifier: RtUseTree?
        get() {
            var tree = parent
            while (tree != null) {
                if (tree is RtUseTree) return if (tree.nameElement != null) tree else tree.qualifier
                if (tree !is RtElement || tree.node.elementType !== RtElementTypes.USE_GROUP) return null
                tree = tree.parent
            }
            return null
        }

    /** Whether the path starts with `::` here. */
    val isAbsolute: Boolean
        get() = nameElement == null && group == null && !isGlob && node.firstChildNode?.elementType === RtTokens.COLON_COLON

    val alias: RtAlias? get() = PsiTreeUtil.getChildOfType(this, RtAlias::class.java)

    /** Whether it ends a path, and so brings a name into the module. */
    val isLeaf: Boolean get() = nameElement != null && node.findChildByType(RtTokens.COLON_COLON) == null

    /** The name that it brings: the alias, or the last name, or for `self` the name before it. */
    val importedName: String?
        get() {
            if (!isLeaf) return null
            val alias = alias
            if (alias != null) return alias.name
            if (nameElement?.node?.elementType === RtTokens.SELF_VALUE) return qualifier?.referenceName
            return referenceName
        }

    /** The trees that end its paths, and its `*`s. */
    val leaves: List<RtUseTree>
        get() {
            val found = ArrayList<RtUseTree>()
            fun walk(tree: RtUseTree) {
                if (tree.isGlob || tree.isLeaf) found += tree
                tree.child?.let(::walk)
                tree.groupTrees.forEach(::walk)
            }
            walk(this)
            return found
        }

    companion object {
        private val NAMES =
            TokenSet.create(RtTokens.IDENTIFIER, RtTokens.SELF_VALUE, RtTokens.SELF_TYPE, RtTokens.CRATE, RtTokens.SUPER)
    }
}

/** The `as name` of an import or of an `extern crate`. */
class RtAlias(node: ASTNode) : RtNamedElementImpl(node) {
    override val kind: String get() = "alias"
}

class RtExternCrate(node: ASTNode) : RtNamedElementImpl(node), RtItem {
    override val kind: String get() = "crate"

    val alias: RtAlias? get() = PsiTreeUtil.getChildOfType(this, RtAlias::class.java)
}

class RtValueParameter(node: ASTNode) : RtElement(node) {
    val pattern: PsiElement? get() = node.getChildren(RtElementTypes.PATTERNS).firstOrNull()?.psi

    val typeElement: PsiElement? get() = node.getChildren(RtElementTypes.TYPES).firstOrNull()?.psi
}

class RtSelfParameter(node: ASTNode) : RtElement(node) {
    val isReference: Boolean get() = node.findChildByType(RtTokens.AND) != null

    val isMutable: Boolean get() = node.findChildByType(RtTokens.MUT) != null

    val typeElement: PsiElement? get() = node.getChildren(RtElementTypes.TYPES).firstOrNull()?.psi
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

    val bounds: PsiElement? get() = node.findChildByType(RtElementTypes.BOUNDS)?.psi

    override val icon: Icon get() = AllIcons.Nodes.Type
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

    override fun createNameToken(name: String): PsiElement = RtPsiFactory.createLifetime(project, name)
}

/** A label before a loop or a block: `'outer:`. */
class RtLabelDecl(node: ASTNode) : RtNamedElementImpl(node) {
    override val kind: String get() = "label"

    override fun getNameIdentifier(): PsiElement? = node.findChildByType(RtTokens.LIFETIME)?.psi

    override fun getName(): String? = nameIdentifier?.text

    override fun createNameToken(name: String): PsiElement = RtPsiFactory.createLifetime(project, name)
}

/** A pattern that binds a variable: `x`, `mut x`, `ref x`, `x @ ..`. */
class RtBindingPat(node: ASTNode) : RtNamedElementImpl(node) {
    override val kind: String
        get() = when (parent?.node?.elementType) {
            RtElementTypes.VALUE_PARAMETER -> "parameter"
            else -> "variable"
        }

    val isMutable: Boolean get() = node.findChildByType(RtTokens.MUT) != null

    /** Whether it is all of a field's pattern, as `x` is in `Point { x, .. }`: the field and the variable are one word. */
    val isFieldShorthand: Boolean
        get() = parent?.node?.let { it.elementType === RtElementTypes.FIELD_PAT && it.findChildByType(RtTokens.COLON) == null } == true

    /**
     * A lone name in a pattern is a variable, unless a constant, a variant or a struct with no fields has that
     * name. Then the pattern is that value, as `None` is, and what it names is here.
     */
    val constants: List<PsiElement> get() = RtBindings.constants(this)

    /** Whether it declares a variable. */
    val isDeclaration: Boolean get() = constants.isEmpty()

    override fun setName(name: String): PsiElement {
        if (isFieldShorthand) {
            // `Point { x }` becomes `Point { x: name }`, since the field keeps its name.
            val field = nameIdentifier?.text ?: return this
            val prefix = text.substring(0, nameIdentifier!!.startOffsetInParent)
            val spelled = RtPsiFactory.spell(name)
            val pattern = RtPsiFactory.createFieldPattern(project, "$field: $prefix$spelled")
            return parent.replace(pattern)
        }
        return super.setName(name)
    }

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

class RtBlock(node: ASTNode) : RtElement(node), RtItemsOwner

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
        RtElementTypes.USE_TREE -> RtUseTree(node)
        RtElementTypes.ALIAS -> RtAlias(node)
        RtElementTypes.VALUE_PARAMETER -> RtValueParameter(node)
        RtElementTypes.SELF_PARAMETER -> RtSelfParameter(node)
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
