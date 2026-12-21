package me.kevinlot.lite.rust.resolve

import com.intellij.psi.PsiElement
import me.kevinlot.lite.core.LiteReference
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.rust.psi.RsElementTypes
import me.kevinlot.lite.rust.psi.RsFieldLookup
import me.kevinlot.lite.rust.psi.RsMethodCall
import me.kevinlot.lite.rust.psi.RsModDeclItem
import me.kevinlot.lite.rust.psi.RsNamedElement
import me.kevinlot.lite.rust.psi.RsPatBinding
import me.kevinlot.lite.rust.psi.RsPath
import me.kevinlot.lite.rust.psi.RsPsiFactory
import me.kevinlot.lite.rust.psi.RsStructLiteralField

/** Rust flavour of the shared reference: renames through a Rust identifier token. */
abstract class RsReferenceBase<T : PsiElement>(
    element: T,
    nameElement: () -> PsiElement?,
) : LiteReference<T>(
    element,
    nameElement,
) {
    override fun renameIdentifier(
        nameToken: PsiElement,
        newName: String,
    ): PsiElement? = nameToken.takeIf { it.isA(RsElementTypes.IDENTIFIER) }?.let { RsPsiFactory(element.project).createIdentifier(newName) }
}

class RsFieldReference(
    element: RsFieldLookup,
) : RsReferenceBase<RsFieldLookup>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> = NameResolver.resolveField(element)
}

class RsMethodReference(
    element: RsMethodCall,
) : RsReferenceBase<RsMethodCall>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> = NameResolver.resolveMethod(element)
}

class RsModDeclReference(
    element: RsModDeclItem,
) : RsReferenceBase<RsModDeclItem>(
    element,
    { element.nameIdentifier },
) {
    override fun resolveTargets(): List<PsiElement> = listOfNotNull(ModuleTree.resolveModDecl(element))
}

/** The name of an item of `impl Trait for X` points to the trait item it implements: usages and rename of that one reach it. */
class RsOverrideReference(
    element: RsNamedElement,
) : RsReferenceBase<RsNamedElement>(
    element,
    { element.nameIdentifier },
) {
    override fun resolveTargets(): List<PsiElement> = RsInheritance.overridden(element)
}

/** Only resolves when the binding is really a path to a unit struct/variant or a const. */
class RsPatBindingReference(
    element: RsPatBinding,
) : RsReferenceBase<RsPatBinding>(
    element,
    { element.nameIdentifier },
) {
    override fun resolveTargets(): List<PsiElement> = NameResolver.resolvePatBinding(element)
}

class RsPathReference(
    element: RsPath,
) : RsReferenceBase<RsPath>(
    element,
    { element.referenceNameElement },
) {
    override fun resolveTargets(): List<PsiElement> = NameResolver.resolvePath(element)
}

class RsStructLiteralFieldReference(
    element: RsStructLiteralField,
) : RsReferenceBase<RsStructLiteralField>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> = NameResolver.resolveStructLiteralField(element)
}
