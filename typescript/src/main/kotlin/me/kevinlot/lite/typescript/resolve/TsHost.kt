/*
 * Hooks for a language that embeds JavaScript (QML): the JavaScript resolver and types stay unaware of it,
 * the host plugs in its scopes, the types of its declarations and their members.
 */

package me.kevinlot.lite.typescript.resolve

import com.intellij.openapi.extensions.ExtensionPointName
import com.intellij.psi.PsiElement

/** A host declaration used as a JavaScript value (an `id`, a property…): its type. */
interface TsHostDecl {
    fun hostType(): TsType
}

/** A host element enclosing JavaScript: unqualified names not found in JavaScript scopes are looked up here. */
interface TsHostScope {
    fun hostLookup(
        name: String,
        place: PsiElement,
    ): List<PsiElement>
}

/** A host type (an object type, a component…): its members, for `a.b` in JavaScript. */
interface TsHostType {
    fun hostMembers(name: String): List<PsiElement>
}

/**
 * A host of injected JavaScript (an Angular template): names no JavaScript scope declares are looked up there, before
 * the globals.
 */
interface TsInjectionScope {
    companion object {
        val EP = ExtensionPointName.create<TsInjectionScope>("me.kevinlot.lite.tsInjectionScope")
    }

    /** What [name] is at [place], in a fragment injected in [host]; null when the host is not of this kind. */
    fun lookup(
        name: String,
        place: PsiElement,
        host: PsiElement,
    ): List<PsiElement>?
}
