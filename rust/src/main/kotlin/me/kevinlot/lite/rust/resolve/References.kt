package me.kevinlot.lite.rust.resolve

import com.intellij.psi.PsiElement
import me.kevinlot.lite.core.LiteReference
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.rust.lexer.RsTokens
import me.kevinlot.lite.rust.psi.RsFieldLookup
import me.kevinlot.lite.rust.psi.RsMethodCall
import me.kevinlot.lite.rust.psi.RsModDeclItem
import me.kevinlot.lite.rust.psi.RsPatBinding
import me.kevinlot.lite.rust.psi.RsPath
import me.kevinlot.lite.rust.psi.RsStructLiteralField

/** Rust flavour of the shared reference: renames through a Rust identifier token. */
abstract class RsReferenceBase<T : PsiElement>(
    element: T,
    nameElement: () -> PsiElement?,
) : LiteReference<T>(
    element,
    nameElement,
) {
    /** A module has the name of its file. */
    override fun written(
        nameToken: PsiElement,
        newName: String,
    ): String? {
        return newName
            .substringBefore('.')
            .takeIf { nameToken.isA(RsTokens.IDENT) }
    }
}

class RsFieldReference(
    element: RsFieldLookup,
) : RsReferenceBase<RsFieldLookup>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> {
        return NameResolver.resolveField(element)
    }
}

class RsMethodReference(
    element: RsMethodCall,
) : RsReferenceBase<RsMethodCall>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> {
        return NameResolver.resolveMethod(element)
    }
}

class RsModDeclReference(
    element: RsModDeclItem,
) : RsReferenceBase<RsModDeclItem>(
    element,
    { element.nameIdentifier },
) {
    override fun resolveTargets(): List<PsiElement> {
        return listOfNotNull(ModuleTree.resolveModDecl(element))
    }
}

/** Only resolves when the binding is really a path to a unit struct/variant or a const. */
class RsPatBindingReference(
    element: RsPatBinding,
) : RsReferenceBase<RsPatBinding>(
    element,
    { element.nameIdentifier },
) {
    override fun resolveTargets(): List<PsiElement> {
        return NameResolver.resolvePatBinding(element)
    }
}

class RsPathReference(
    element: RsPath,
) : RsReferenceBase<RsPath>(
    element,
    { element.referenceNameElement },
) {
    override fun resolveTargets(): List<PsiElement> {
        return NameResolver.resolvePath(element)
    }
}

class RsStructLiteralFieldReference(
    element: RsStructLiteralField,
) : RsReferenceBase<RsStructLiteralField>(
    element,
    { element.nameElement },
) {
    override fun resolveTargets(): List<PsiElement> {
        return NameResolver.resolveStructLiteralField(element)
    }
}
