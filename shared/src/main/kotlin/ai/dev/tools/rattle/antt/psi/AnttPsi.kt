package ai.dev.tools.rattle.antt.psi

import ai.dev.tools.rattle.antt.lexer.AnttTokens
import ai.dev.tools.rattle.antt.resolve.AnttNameReference
import ai.dev.tools.rattle.antt.resolve.AnttNames
import com.intellij.icons.AllIcons
import com.intellij.lang.ASTNode
import com.intellij.navigation.ItemPresentation
import com.intellij.psi.NavigatablePsiElement
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiReference
import com.intellij.psi.impl.source.tree.LeafElement
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.SearchScope
import com.intellij.psi.util.PsiTreeUtil
import javax.swing.Icon

/** A name where it is declared: of a definition, a type, a constructor, a field, a module or a new name after `as`. */
class AnttDefinedName(node: ASTNode) : AnttElement(node), PsiNameIdentifierOwner, NavigatablePsiElement {
    /** The declaration whose name this is. */
    val declaration: PsiElement get() = parent

    /** What it names, in a word. */
    val kind: String
        get() {
            val holder = parent
            return when (holder.node.elementType) {
                AnttElementTypes.DATA_DECL -> "data"
                AnttElementTypes.RECORD_DECL -> "record"
                AnttElementTypes.MOD_DECL, AnttElementTypes.MODULE_DECL -> "module"
                AnttElementTypes.RULESET_DECL -> "ruleset"
                AnttElementTypes.USE_DECL, AnttElementTypes.IMPORT_ITEM -> "alias"
                AnttElementTypes.SIGNATURE -> when (holder.parent?.parent?.node?.elementType) {
                    AnttElementTypes.DATA_DECL -> "constructor"
                    AnttElementTypes.RECORD_DECL -> "field"
                    else -> "definition"
                }
                else -> "name"
            }
        }

    /** Whether it is a new name for something of another module. */
    val isAlias: Boolean
        get() = parent.node.elementType === AnttElementTypes.USE_DECL || parent.node.elementType === AnttElementTypes.IMPORT_ITEM

    /** The type that a constructor or a field belongs to. */
    val owner: AnttDefinedName?
        get() {
            if (parent.node.elementType !== AnttElementTypes.SIGNATURE) return null
            // A signature at a file's top has the file above it, and a folder above that.
            val type = parent.parent?.parent as? AnttNamedDecl ?: return null
            val kind = type.node.elementType
            val isType = kind === AnttElementTypes.DATA_DECL || kind === AnttElementTypes.RECORD_DECL
            return if (isType) type.definedName else null
        }

    /** Whether it is the name of `mod B`, which says that the module has the child `B` in a file of its own. */
    val isModuleLine: Boolean
        get() {
            val type = parent.node.elementType
            return (type === AnttElementTypes.MOD_DECL || type === AnttElementTypes.MODULE_DECL) &&
                parent.node.findChildByType(AnttElementTypes.BLOCK) == null
        }

    override fun getName(): String = AnttNames.plain(text)

    override fun getNameIdentifier(): PsiElement? = firstChild

    override fun getTextOffset(): Int = textRange.startOffset

    override fun setName(name: String): PsiElement {
        (firstChild?.node as? LeafElement)?.replaceWithText(AnttNames.spell(name))
        return this
    }

    override fun getUseScope(): SearchScope {
        // A name of a `where` block is seen in its declaration alone.
        val block = PsiTreeUtil.getParentOfType(this, AnttElement::class.java)?.parent
        val around = block?.parent
        if (block?.node?.elementType === AnttElementTypes.BLOCK && around != null) {
            val holder = around.node.elementType
            if (holder === AnttElementTypes.CLAUSE || holder === AnttElementTypes.SIGNATURE) return LocalSearchScope(around)
        }
        return super.getUseScope()
    }

    override fun getPresentation(): ItemPresentation = object : ItemPresentation {
        override fun getPresentableText(): String = text

        override fun getLocationString(): String? = containingFile?.name

        override fun getIcon(unused: Boolean): Icon = this@AnttDefinedName.icon
    }

    val icon: Icon
        get() = when (kind) {
            "data" -> AllIcons.Nodes.Enum
            "record" -> AllIcons.Nodes.Class
            "module" -> AllIcons.Nodes.Package
            "constructor", "field" -> AllIcons.Nodes.Field
            "alias" -> AllIcons.Nodes.Alias
            else -> AllIcons.Nodes.Function
        }

    override fun getIcon(flags: Int): Icon = icon
}

/** A name where it is used: in a term, in a module's path or in the list of a `use` line. */
class AnttNameRef(node: ASTNode) : AnttElement(node) {
    val referenceName: String get() = AnttNames.plain(text)

    /** The name before the dot that this one follows, as `List` for the `map` of `List.map`. */
    val qualifier: AnttNameRef?
        get() {
            val dot = prevSibling ?: return null
            if (dot.node.elementType !== AnttTokens.DOT) return null
            val before = dot.prevSibling ?: return null
            if (before is AnttNameRef) return before
            // In a list of names each one stands in an item of its own: `from M use Pos.val`.
            return null
        }

    override fun getReference(): PsiReference = AnttNameReference(this)
}

/** The path of a module on a `use` line. */
class AnttModulePath(node: ASTNode) : AnttElement(node) {
    val segments: List<AnttNameRef> get() = PsiTreeUtil.getChildrenOfTypeAsList(this, AnttNameRef::class.java)

    /** Whether it starts with `package.`, and so at a library. */
    val isAbsolute: Boolean get() = node.firstChildNode?.elementType === AnttTokens.PACKAGE
}

/** One name of a `from .. use` line, perhaps with a new name. */
class AnttImportItem(node: ASTNode) : AnttElement(node) {
    val nameRef: AnttNameRef? get() = PsiTreeUtil.getChildOfType(this, AnttNameRef::class.java)

    val alias: AnttDefinedName? get() = PsiTreeUtil.getChildOfType(this, AnttDefinedName::class.java)

    /** The item before the dot that this one follows: `Pos` for the `val` of `from M use Pos.val`. */
    val qualifier: AnttImportItem?
        get() {
            val dot = PsiTreeUtil.skipWhitespacesAndCommentsBackward(this) ?: return null
            if (dot.node.elementType !== AnttTokens.DOT) return null
            return PsiTreeUtil.skipWhitespacesAndCommentsBackward(dot) as? AnttImportItem
        }

    /** Whether a dot and another name follow, so that this one only leads there. */
    val isQualifier: Boolean
        get() = PsiTreeUtil.skipWhitespacesAndCommentsForward(this)?.node?.elementType === AnttTokens.DOT

    val isGlob: Boolean get() = alias == null && nameRef?.text == "*"

    /** The name that the line brings into its module. */
    val importedName: String? get() = if (isGlob || isQualifier) null else (alias?.name ?: nameRef?.referenceName)
}

/** `use a.b [as c]` or `from a.b use c, d as e`. */
class AnttUseDecl(node: ASTNode) : AnttElement(node) {
    val isFrom: Boolean get() = node.findChildByType(AnttTokens.FROM) != null

    val path: AnttModulePath? get() = PsiTreeUtil.getChildOfType(this, AnttModulePath::class.java)

    /** The new name of `use a.b as c`. */
    val alias: AnttDefinedName? get() = PsiTreeUtil.getChildOfType(this, AnttDefinedName::class.java)

    val items: List<AnttImportItem> get() = PsiTreeUtil.getChildrenOfTypeAsList(this, AnttImportItem::class.java)
}

/** A declaration with a name and perhaps a block: `data`, `record`, `mod`, `ruleset`. */
class AnttNamedDecl(node: ASTNode) : AnttElement(node) {
    val definedName: AnttDefinedName? get() = PsiTreeUtil.getChildOfType(this, AnttDefinedName::class.java)

    val block: PsiElement? get() = node.findChildByType(AnttElementTypes.BLOCK)?.psi

    /** `mod X where` with declarations below it: a module that is a part of its file. */
    val isNamedBlock: Boolean get() = block != null
}

/** `name : type`, with the names that it declares. */
class AnttSignature(node: ASTNode) : AnttElement(node) {
    val definedNames: List<AnttDefinedName> get() = PsiTreeUtil.getChildrenOfTypeAsList(this, AnttDefinedName::class.java)

    val type: PsiElement? get() = node.findChildByType(AnttElementTypes.TERM)?.psi

    val block: PsiElement? get() = node.findChildByType(AnttElementTypes.BLOCK)?.psi
}

object AnttPsi {
    fun create(node: ASTNode): PsiElement = when (node.elementType) {
        AnttElementTypes.DEFINED_NAME -> AnttDefinedName(node)
        AnttElementTypes.NAME_REF -> AnttNameRef(node)
        AnttElementTypes.MODULE_PATH -> AnttModulePath(node)
        AnttElementTypes.IMPORT_ITEM -> AnttImportItem(node)
        AnttElementTypes.USE_DECL -> AnttUseDecl(node)
        AnttElementTypes.DATA_DECL, AnttElementTypes.RECORD_DECL, AnttElementTypes.MOD_DECL, AnttElementTypes.MODULE_DECL,
        AnttElementTypes.RULESET_DECL,
        -> AnttNamedDecl(node)
        AnttElementTypes.SIGNATURE -> AnttSignature(node)
        else -> AnttElement(node)
    }
}
