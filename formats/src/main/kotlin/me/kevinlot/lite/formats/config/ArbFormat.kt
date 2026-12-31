package me.kevinlot.lite.formats.config

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.search.SearchScope
import com.intellij.refactoring.rename.RenamePsiElementProcessor
import me.kevinlot.lite.core.ArbMessages
import me.kevinlot.lite.core.TextSpan
import me.kevinlot.lite.formats.Cat
import me.kevinlot.lite.formats.Decl
import me.kevinlot.lite.formats.Fmt
import me.kevinlot.lite.formats.FmtFile
import me.kevinlot.lite.formats.FmtWord
import me.kevinlot.lite.formats.Format
import me.kevinlot.lite.formats.FormatId
import me.kevinlot.lite.formats.LinkKey
import me.kevinlot.lite.formats.Linker
import me.kevinlot.lite.formats.Links
import me.kevinlot.lite.formats.R
import me.kevinlot.lite.formats.Ref
import me.kevinlot.lite.formats.Rule

/** Renaming a message renames it in every locale. */
class ArbRenameProcessor : RenamePsiElementProcessor() {
    override fun canProcessElement(element: PsiElement): Boolean {
        return (element.containingFile as? FmtFile)?.format == Arb && (element as? FmtWord)?.decl != null
    }

    override fun prepareRenaming(
        element: PsiElement,
        newName: String,
        allRenames: MutableMap<PsiElement, String>,
        scope: SearchScope,
    ) {
        val key = (element as? FmtWord)?.decl?.key ?: return
        Fmt
            .declarations(
                ArbLinks.siblings(element.containingFile),
                Arb,
                key,
            )
            .forEach { allRenames[it] = newName }
    }
}

/**
 * Flutter's Application Resource Bundle: JSON whose top-level keys are the messages, `@key` holding the description of
 * `key`.
 */
object Arb : Format(
    FormatId("Arb"),
    "ARB",
    "arb",
) {
    override val linker: Linker = ArbLinks
    override val rules = listOf(
        Rule(
            """"[^"\\\n]*+(?:\\.[^"\\\n]*+)*+"(?=\s*:)""",
            Cat.KEY,
        ),
        Rule(R.DQ, Cat.STRING),
        Rule(
            """\b(?:true|false|null)\b""",
            Cat.CONSTANT,
        ),
        Rule(R.NUMBER, Cat.NUMBER),
    )
}

/** A message is declared once per locale: the files beside this one hold the same keys. */
internal object ArbLinks : Linker() {
    private const val KIND = "message:"

    override fun links(
        text: CharSequence,
        fileName: String,
    ): Links {
        val arb = ArbMessages(text)
        return Links(
            arb.messages.map { Decl(it.range, keyOf(it)) },
            arb.described.map { Ref(it.range, listOf(keyOf(it))) },
        )
    }

    /** `@key` describes the `key` of its own file. */
    override fun resolve(
        file: PsiFile,
        ref: Ref,
    ): List<PsiElement>? {
        return ref
            .keys
            .flatMap { Fmt.declarations(listOf(file), Arb, it) }
            .ifEmpty { null }
    }

    override fun scope(file: PsiFile): List<PsiFile> {
        return listOf(file) + siblings(file)
    }

    fun siblings(file: PsiFile): List<PsiFile> {
        return file
            .originalFile
            .containingDirectory
            ?.files
            .orEmpty()
            .filter { it != file.originalFile && (it as? FmtFile)?.format == Arb }
    }

    private fun keyOf(name: TextSpan): LinkKey {
        return LinkKey(KIND + name.text)
    }
}
