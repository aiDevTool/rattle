package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtConstant
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtEnumItem
import ai.dev.tools.rattle.psi.RtEnumVariant
import ai.dev.tools.rattle.psi.RtExternCrate
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtItemsOwner
import ai.dev.tools.rattle.psi.RtMacroRules
import ai.dev.tools.rattle.psi.RtMembers
import ai.dev.tools.rattle.psi.RtModDecl
import ai.dev.tools.rattle.psi.RtModItem
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.psi.RtStaticItem
import ai.dev.tools.rattle.psi.RtStructItem
import ai.dev.tools.rattle.psi.RtTraitItem
import ai.dev.tools.rattle.psi.RtTypeAlias
import ai.dev.tools.rattle.psi.RtTypeParameter
import ai.dev.tools.rattle.psi.RtUseTree
import com.intellij.psi.PsiElement
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import ai.dev.tools.rattle.macros.RtMacroExpansions
import com.intellij.psi.util.PsiTreeUtil

/** Modules: a file, or a `mod name { .. }` in one. */
object RtModules {
    /** The module that the element is in: a `mod name { .. }` or its file. */
    fun containing(element: PsiElement): PsiElement? {
        var parent = element.parent
        while (parent != null) {
            if (parent is RtModItem) return parent
            if (parent is RtFile) return parent.expandedFrom?.let(::containing) ?: parent
            parent = parent.parent
        }
        val file = element.containingFile as? RtFile
        return file?.expandedFrom?.let(::containing) ?: file
    }

    /** The module that `super` names in [module]. */
    fun parent(module: PsiElement): PsiElement? = when (module) {
        is RtModItem -> containing(module)
        is RtFile -> RtCrates.parentModule(module)
        else -> null
    }

    /** The module that `crate` names at [element]. */
    fun crateRoot(element: PsiElement): PsiElement? {
        val file = element.containingFile?.originalFile as? RtFile ?: return null
        return RtCrates.rootOf(file) ?: file
    }

    /** The items of a module, which for `mod name;` are in another file. */
    fun items(module: PsiElement): RtItemsOwner? = when (module) {
        is RtFile -> module
        is RtModItem -> module.members
        is RtModDecl -> RtCrates.fileOf(module)
        is RtExternCrate -> RtCrates.externCrate(module)
        else -> null
    }
}

/** What an import names. */
object RtUseResolver {
    /** What the tree's own name means: for `b` in `use a::b::c;`, the module `a::b`. */
    fun targets(tree: RtUseTree, context: RtResolveContext): List<PsiElement> = context.guarded(tree, emptyList()) {
        val nameElement = tree.nameElement ?: return@guarded emptyList()
        val name = tree.referenceName ?: return@guarded emptyList()
        val type = nameElement.node.elementType
        val qualifier = tree.qualifier
        if (qualifier != null) {
            val containers = targets(qualifier, context)
            return@guarded when (type) {
                RtTokens.SELF_VALUE -> containers
                RtTokens.SUPER -> containers.mapNotNull { RtModules.parent(it) }
                else -> containers.flatMap { RtContainers.members(it, name, RtNamespace.ITEMS, context, associated = false) }.distinct()
            }
        }
        when (type) {
            RtTokens.CRATE -> listOfNotNull(RtModules.crateRoot(tree))
            RtTokens.SELF_VALUE -> listOfNotNull(RtModules.containing(tree))
            RtTokens.SUPER -> listOfNotNull(RtModules.containing(tree)?.let { RtModules.parent(it) })
            else -> {
                if (isAbsolute(tree)) return@guarded RtCrates.crateNamed(tree, name)
                val item = PsiTreeUtil.getParentOfType(tree, ai.dev.tools.rattle.psi.RtUseItem::class.java) ?: return@guarded emptyList()
                RtLexicalScope.resolve(item, name, RtNamespace.ITEMS, context, itemsOnly = true)
                    .ifEmpty { RtCrates.crateNamed(tree, name) }
                    .ifEmpty { RtCrates.prelude(tree, name, RtNamespace.ITEMS, context) }
            }
        }
    }

    /** Whether the path of the tree starts with `::`. */
    private fun isAbsolute(tree: RtUseTree): Boolean {
        val parent = tree.parent
        return parent is RtUseTree && parent.nameElement == null && parent.firstChild?.node?.elementType === RtTokens.COLON_COLON
    }

    /** What a `*` takes the names of. */
    fun globContainers(glob: RtUseTree, context: RtResolveContext): List<PsiElement> {
        val qualifier = glob.qualifier
        return if (qualifier != null) targets(qualifier, context) else listOfNotNull(RtModules.crateRoot(glob))
    }
}

/** The names inside a module, an enum, a trait or a type. */
object RtContainers {
    /**
     * What [name] means in [container]. With [associated], a type has the items of its impls, as `new` is
     * in `Stack::new`.
     */
    fun members(
        container: PsiElement,
        name: String,
        namespaces: Set<RtNamespace>,
        context: RtResolveContext,
        associated: Boolean = true,
    ): List<PsiElement> = when (container) {
        is RtFile, is RtModItem, is RtModDecl, is RtExternCrate -> {
            val items = RtModules.items(container)
            val found = items?.let { RtModuleScope.lookup(it, name, namespaces, context) }.orEmpty()
            if (found.isEmpty() && items is RtFile && RtNamespace.MACROS in namespaces) RtCrates.exportedMacros(items, name) else found
        }
        is RtEnumItem -> {
            val variants = container.variants.filter { it.name == name && RtNamespace.fits(it, namespaces) }
            if (variants.isNotEmpty() || !associated) variants else RtImpls.associated(container, name, namespaces, context)
        }
        is RtStructItem -> if (associated) RtImpls.associated(container, name, namespaces, context) else emptyList()
        is RtTraitItem -> if (associated) named(container.members, name, namespaces) else emptyList()
        is RtTypeAlias -> context.guarded(container, emptyList()) {
            val target = RtTypes.declaration(container.typeElement, context)
            if (target != null) members(target, name, namespaces, context, associated) else emptyList()
        }
        is RtTypeParameter -> if (associated) {
            RtTypes.bounds(container, context).flatMap { named(it.members, name, namespaces) }.distinct()
        } else {
            emptyList()
        }
        is RtImplItem -> if (associated) RtImpls.ofImpl(container, name, namespaces, context) else emptyList()
        else -> emptyList()
    }

    /** Every name in [container] with what it means. */
    fun allMembers(container: PsiElement, context: RtResolveContext, associated: Boolean = true): Map<String, List<PsiElement>> {
        fun group(elements: List<PsiElement>): Map<String, List<PsiElement>> =
            elements.filter { (it as? RtNamedElement)?.name != null }.groupBy { (it as RtNamedElement).name!! }
        return when (container) {
            is RtFile, is RtModItem, is RtModDecl, is RtExternCrate ->
                RtModules.items(container)?.let { RtModuleScope.all(it, context) }.orEmpty()
            is RtEnumItem -> group(container.variants + if (associated) RtImpls.allAssociated(container, context) else emptyList())
            is RtStructItem -> if (associated) group(RtImpls.allAssociated(container, context)) else emptyMap()
            is RtTraitItem -> if (associated) group(container.members?.allItems.orEmpty()) else emptyMap()
            is RtTypeAlias -> context.guarded(container, emptyMap()) {
                RtTypes.declaration(container.typeElement, context)?.let { allMembers(it, context, associated) }.orEmpty()
            }
            is RtTypeParameter ->
                if (associated) group(RtTypes.bounds(container, context).flatMap { it.members?.allItems.orEmpty() }) else emptyMap()
            is RtImplItem -> if (associated) group(RtImpls.allOfImpl(container, context)) else emptyMap()
            else -> emptyMap()
        }
    }

    fun named(members: RtMembers?, name: String, namespaces: Set<RtNamespace>): List<PsiElement> =
        members?.allItems.orEmpty().filter { it is RtNamedElement && it.name == name && RtNamespace.fits(it, namespaces) }
}

/** What the types in the code name. */
object RtTypes {
    /** The struct, enum, trait or parameter that a type names, through references and parentheses. */
    fun declaration(type: PsiElement?, context: RtResolveContext): PsiElement? {
        var current = type ?: return null
        while (true) {
            current = when (current.node.elementType) {
                RtElementTypes.REF_TYPE, RtElementTypes.PAREN_TYPE, RtElementTypes.POINTER_TYPE ->
                    current.node.getChildren(RtElementTypes.TYPES).firstOrNull()?.psi ?: return null
                RtElementTypes.PATH_TYPE -> {
                    val path = PsiTreeUtil.getChildOfType(current, RtPath::class.java) ?: return null
                    return RtPathResolver.resolve(path, context).firstOrNull()
                }
                else -> return null
            }
        }
    }

    /** The traits that bound a type parameter, beside its name or after `where`. */
    fun bounds(parameter: RtTypeParameter, context: RtResolveContext): List<RtTraitItem> = context.guarded(parameter, emptyList()) {
        val name = parameter.name ?: return@guarded emptyList()
        val paths = ArrayList<RtPath>()
        fun take(bounds: PsiElement?) {
            if (bounds == null) return
            for (bound in bounds.children) {
                val trait = bound.node.findChildByType(RtElementTypes.TRAIT_REF)?.psi ?: continue
                PsiTreeUtil.getChildOfType(trait, RtPath::class.java)?.let { paths += it }
            }
        }
        take(parameter.bounds)
        val owner = parameter.parent?.parent
        val where = owner?.node?.findChildByType(RtElementTypes.WHERE_CLAUSE)?.psi
        for (predicate in where?.children.orEmpty()) {
            val type = predicate.node.getChildren(RtElementTypes.TYPES).firstOrNull()?.psi ?: continue
            if (type.node.elementType === RtElementTypes.PATH_TYPE && type.text == name) {
                take(predicate.node.findChildByType(RtElementTypes.BOUNDS)?.psi)
            }
        }
        paths.flatMap { RtPathResolver.resolve(it, context) }.filterIsInstance<RtTraitItem>().distinct()
    }
}

/** The impls of a type, and what they hold. */
object RtImpls {
    /** The impls of a file by the last name of the type that each is for. */
    fun inFile(file: RtFile): Map<String, List<RtImplItem>> = CachedValuesManager.getCachedValue(file) {
        val found = (PsiTreeUtil.collectElementsOfType(file, RtImplItem::class.java) + RtMacroExpansions.impls(file))
            .groupBy { selfTypeName(it).orEmpty() }
        CachedValueProvider.Result.create(found, PsiModificationTracker.MODIFICATION_COUNT)
    }

    /**
     * The file of an element, which may be a copy that completion made or a macro's expansion, and then
     * the file that a person wrote which it stands for.
     */
    fun ownFiles(element: PsiElement): List<RtFile> {
        val file = element.containingFile as? RtFile ?: return emptyList()
        val original = file.originalFile as? RtFile
        return if (original == null || original === file) listOf(file) else listOf(file, original)
    }

    /** `Stack` for `impl<T> Stack<T>` and for `impl Drop for &mut a::Stack<u8>`. */
    fun selfTypeName(impl: RtImplItem): String? {
        var type = impl.selfType ?: return null
        while (type.node.elementType !== RtElementTypes.PATH_TYPE) {
            type = type.node.getChildren(RtElementTypes.TYPES).firstOrNull()?.psi ?: return null
        }
        return PsiTreeUtil.getChildOfType(type, RtPath::class.java)?.referenceName
    }

    /** The impls for a struct, an enum or a trait's `dyn`. */
    fun of(declaration: RtNamedElement, context: RtResolveContext): List<RtImplItem> = context.guarded("impls" to declaration, emptyList()) {
        val name = declaration.name ?: return@guarded emptyList()
        val candidates = LinkedHashSet<RtImplItem>()
        for (file in ownFiles(declaration)) candidates += inFile(file)[name].orEmpty()
        candidates += RtCrates.implsNamed(declaration, name)
        candidates.filter { impl ->
            val manager = impl.manager
            RtTypes.declaration(impl.selfType, context)?.let { manager.areElementsEquivalent(it, declaration) } == true
        }
    }

    /** The items called [name] of a type's impls. A trait's own stand in for those that an impl leaves out. */
    fun associated(declaration: RtNamedElement, name: String, namespaces: Set<RtNamespace>, context: RtResolveContext): List<PsiElement> {
        val impls = of(declaration, context)
        val own = impls.flatMap { RtContainers.named(it.members, name, namespaces) }
        if (own.isNotEmpty()) return own
        return impls.flatMap { fromTrait(it, name, namespaces, context) }.distinct()
    }

    fun allAssociated(declaration: RtNamedElement, context: RtResolveContext): List<PsiElement> {
        val impls = of(declaration, context)
        return (impls.flatMap { it.members?.allItems.orEmpty() } + impls.flatMap { traitOf(it, context)?.members?.allItems.orEmpty() }).distinct()
    }

    fun traitOf(impl: RtImplItem, context: RtResolveContext): RtTraitItem? =
        impl.traitPath?.let { RtPathResolver.resolve(it, context) }?.filterIsInstance<RtTraitItem>()?.firstOrNull()

    private fun fromTrait(impl: RtImplItem, name: String, namespaces: Set<RtNamespace>, context: RtResolveContext): List<PsiElement> =
        RtContainers.named(traitOf(impl, context)?.members, name, namespaces)

    /** The impls of a trait. */
    fun ofTrait(trait: RtTraitItem): List<RtImplItem> {
        val name = trait.name ?: return emptyList()
        val context = RtResolveContext()
        val manager = trait.manager
        val candidates = LinkedHashSet<RtImplItem>()
        for (file in ownFiles(trait)) candidates += inFile(file).values.flatten()
        candidates += RtCrates.traitImplsNamed(trait, name)
        return candidates.filter { impl ->
            impl.traitPath?.referenceName == name && traitOf(impl, context)?.let { manager.areElementsEquivalent(it, trait) } == true
        }
    }

    /** The trait's member that a member of an impl stands for. */
    fun superMember(member: RtNamedElement): RtNamedElement? {
        val impl = (member.parent as? RtMembers)?.parent as? RtImplItem ?: return null
        val name = member.name ?: return null
        val trait = traitOf(impl, RtResolveContext()) ?: return null
        return trait.members?.allItems.orEmpty()
            .firstOrNull { it is RtNamedElement && it.name == name && it.node.elementType === member.node.elementType } as? RtNamedElement
    }

    /** The members of impls that stand for a member of a trait. */
    fun implementations(member: RtNamedElement): List<RtNamedElement> {
        val trait = (member.parent as? RtMembers)?.parent as? RtTraitItem ?: return emptyList()
        val name = member.name ?: return emptyList()
        return ofTrait(trait).flatMap { impl ->
            impl.members?.allItems.orEmpty()
                .filter { it is RtNamedElement && it.name == name && it.node.elementType === member.node.elementType }
                .map { it as RtNamedElement }
        }
    }

    /** What `Self::name` means in an impl: its own item, or its trait's, or one of another impl of the type. */
    fun ofImpl(impl: RtImplItem, name: String, namespaces: Set<RtNamespace>, context: RtResolveContext): List<PsiElement> {
        val own = RtContainers.named(impl.members, name, namespaces)
        if (own.isNotEmpty()) return own
        val inherited = fromTrait(impl, name, namespaces, context)
        if (inherited.isNotEmpty()) return inherited
        val declaration = RtTypes.declaration(impl.selfType, context) ?: return emptyList()
        return if (declaration is RtImplItem) emptyList() else RtContainers.members(declaration, name, namespaces, context)
    }

    fun allOfImpl(impl: RtImplItem, context: RtResolveContext): List<PsiElement> {
        val own = impl.members?.allItems.orEmpty() + traitOf(impl, context)?.members?.allItems.orEmpty()
        val declaration = RtTypes.declaration(impl.selfType, context) as? RtNamedElement
        return (own + if (declaration is RtStructItem || declaration is RtEnumItem) allAssociated(declaration, context) else emptyList()).distinct()
    }
}

/** What a path names. */
object RtPathResolver {
    /** The kind of thing that the place of a path asks for. */
    fun namespaces(path: RtPath): Set<RtNamespace> = when (path.parent?.node?.elementType) {
        RtElementTypes.PATH, RtElementTypes.PATH_TYPE, RtElementTypes.TRAIT_REF, RtElementTypes.VISIBILITY,
        RtElementTypes.STRUCT_LITERAL, RtElementTypes.STRUCT_PAT,
        -> RtNamespace.TYPES_ONLY
        RtElementTypes.PATH_EXPR, RtElementTypes.PATH_PAT, RtElementTypes.TUPLE_STRUCT_PAT -> RtNamespace.VALUES_ONLY
        RtElementTypes.MACRO_EXPR, RtElementTypes.MACRO_CALL, RtElementTypes.MACRO_TYPE, RtElementTypes.MACRO_PAT ->
            RtNamespace.MACROS_ONLY
        else -> RtNamespace.TYPES_AND_VALUES
    }

    fun resolve(path: RtPath, context: RtResolveContext = RtResolveContext()): List<PsiElement> = context.guarded(path, emptyList()) {
        val wanted = namespaces(path)
        val found = resolve(path, wanted, context)
        // A place that asks for a value may hold a type's name while the code is being written, and so on.
        if (found.isEmpty() && wanted !== RtNamespace.MACROS_ONLY && wanted !== RtNamespace.TYPES_AND_VALUES) {
            resolve(path, RtNamespace.TYPES_AND_VALUES, context)
        } else {
            found
        }
    }

    /** The macros that a path names where no call is, as the `Coded` of `#[derive(Coded)]` may. */
    fun macros(path: RtPath, context: RtResolveContext = RtResolveContext()): List<RtMacroRules> =
        context.guarded("macros" to path, emptyList()) { resolve(path, RtNamespace.MACROS_ONLY, context).filterIsInstance<RtMacroRules>() }

    private fun resolve(path: RtPath, namespaces: Set<RtNamespace>, context: RtResolveContext): List<PsiElement> {
        val nameElement = path.referenceNameElement ?: return emptyList()
        val name = path.referenceName ?: return emptyList()
        val type = nameElement.node.elementType
        val qualifier = path.qualifier
        if (qualifier != null) {
            val containers = resolve(qualifier, context)
            return when (type) {
                RtTokens.SUPER -> containers.mapNotNull { RtModules.parent(it) }
                RtTokens.SELF_VALUE -> containers
                else -> containers.flatMap { RtContainers.members(it, name, namespaces, context) }.distinct()
            }
        }
        val typeQualifier = path.typeQualifier
        if (typeQualifier != null) {
            // `<T as Trait>::name` is the trait's, and `<T>::name` the type's.
            val trait = typeQualifier.node.findChildByType(RtElementTypes.TRAIT_REF)?.psi
            val container = if (trait != null) {
                PsiTreeUtil.getChildOfType(trait, RtPath::class.java)?.let { resolve(it, context) }?.firstOrNull()
            } else {
                RtTypes.declaration(typeQualifier.node.getChildren(RtElementTypes.TYPES).firstOrNull()?.psi, context)
            }
            return container?.let { RtContainers.members(it, name, namespaces, context) }.orEmpty()
        }
        return when (type) {
            RtTokens.SELF_TYPE -> listOfNotNull(selfType(path, context))
            RtTokens.CRATE -> listOfNotNull(RtModules.crateRoot(path))
            RtTokens.SUPER -> listOfNotNull(RtModules.containing(path)?.let { RtModules.parent(it) })
            RtTokens.SELF_VALUE -> listOfNotNull(selfValue(path) ?: RtModules.containing(path))
            else -> {
                if (path.isAbsolute) return RtCrates.crateNamed(path, name)
                if (namespaces === RtNamespace.MACROS_ONLY) return macro(path, name, context)
                RtLexicalScope.resolve(path, name, namespaces, context)
                    .ifEmpty { if (RtNamespace.TYPES in namespaces) RtCrates.crateNamed(path, name) else emptyList() }
                    .ifEmpty { RtCrates.prelude(path, name, namespaces, context) }
            }
        }
    }

    /** The parameter `self` of the function around a path that is a value. */
    private fun selfValue(path: RtPath): PsiElement? {
        if (path.parent?.node?.elementType !== RtElementTypes.PATH_EXPR) return null
        var function = PsiTreeUtil.getParentOfType(path, RtFunction::class.java)
        while (function != null) {
            function.selfParameter?.let { return it }
            if (function.owner != null) return null
            function = PsiTreeUtil.getParentOfType(function, RtFunction::class.java)
        }
        return null
    }

    /** What `Self` names: the type of the impl around it, or the trait, the struct or the enum. */
    fun selfType(place: PsiElement, context: RtResolveContext): PsiElement? {
        var parent = place.parent
        while (parent != null) {
            when (parent) {
                is RtImplItem -> {
                    val own = parent.selfType
                    // The `Self` of `impl Trait for Self::Item` can't name that type.
                    if (own != null && PsiTreeUtil.isAncestor(own, place, false)) return parent
                    return RtTypes.declaration(own, context) ?: parent
                }
                is RtTraitItem, is RtStructItem, is RtEnumItem -> return parent
                is RtFile -> return null
            }
            parent = parent.parent
        }
        return null
    }

    /**
     * A macro is seen from where it is written to the end of what holds it, and through the modules below.
     * So it is looked for in the scopes around the path, then anywhere in the file, and then among those
     * that a crate exports.
     */
    private fun macro(path: RtPath, name: String, context: RtResolveContext): List<PsiElement> {
        val near = RtLexicalScope.resolve(path, name, RtNamespace.MACROS_ONLY, context, itemsOnly = true)
        if (near.isNotEmpty()) return near
        // In a macro's expansion, a name is looked for from where the first call is.
        val written = RtMacroExpansions.source(path)
        val file = written.containingFile
        val inFile = PsiTreeUtil.collectElementsOfType(file, RtMacroRules::class.java).filter { it.name == name }
        if (inFile.isNotEmpty()) return listOf(inFile.lastOrNull { it.textOffset < written.textOffset } ?: inFile.first())
        // One that a macro of this file writes.
        val made = (file?.originalFile as? RtFile)?.let { RtMacroExpansions.writtenMacros(it) }.orEmpty().filter { it.name == name }
        if (made.isNotEmpty()) return listOf(made.last())
        return RtCrates.macroNamed(path, name)
    }
}

/** The lone names in patterns that are values and not new variables. */
object RtBindings {
    fun constants(binding: RtBindingPat): List<PsiElement> = CachedValuesManager.getCachedValue(binding) {
        CachedValueProvider.Result.create(compute(binding), PsiModificationTracker.MODIFICATION_COUNT)
    }

    private fun compute(binding: RtBindingPat): List<PsiElement> {
        val node = binding.node
        // `mut x`, `ref x` and `x @ ..` are variables whatever else has the name.
        if (node.firstChildNode !== node.lastChildNode) return emptyList()
        if (binding.parent?.node?.elementType === RtElementTypes.VALUE_PARAMETER) return emptyList()
        val name = binding.name ?: return emptyList()
        val context = RtResolveContext()
        val found = RtLexicalScope.resolve(binding, name, RtNamespace.VALUES_ONLY, context, itemsOnly = true)
            .ifEmpty { RtCrates.prelude(binding, name, RtNamespace.VALUES_ONLY, context) }
        return found.filter {
            it is RtConstant || it is RtStaticItem || it is RtEnumVariant || (it is RtStructItem && it.isUnitOrTuple)
        }
    }
}
