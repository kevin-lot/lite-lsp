package me.kevinlot.lite.core

import com.intellij.lang.Language
import com.intellij.lang.injection.MultiHostRegistrar
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiLanguageInjectionHost

/** Code that a host holds for another language (`run:`, `{{ … }}`): its [pieces], in order, read as one file. */
class EmbeddedCode(
    val pieces: List<Piece>,
) {
    companion object {
        /**
         * [range] where each of the [replaced] ranges reads as its text (in order, with no overlap), between [prefix]
         * and [suffix].
         */
        fun of(
            range: TextRange,
            replaced: List<TextSpan> = emptyList(),
            prefix: String = "",
            suffix: String = "",
        ): EmbeddedCode {
            val starts = listOf(range.startOffset) + replaced.map { it.range.endOffset }
            val ends = replaced.map { it.range.startOffset } + range.endOffset
            val kept = starts
                .indices
                .filter { starts[it] < ends[it] }
            val pieces = kept.mapIndexed { order, index ->
                val before = if (order == 0) prefix + text(replaced.take(index)) else ""
                val until = kept.getOrNull(order + 1) ?: replaced.size
                val end = if (order == kept.lastIndex) suffix else ""
                Piece(
                    TextRange(starts[index], ends[index]),
                    before,
                    text(replaced.subList(index, until)) + end,
                )
            }
            return EmbeddedCode(pieces)
        }

        private fun text(spans: List<TextSpan>): String {
            return spans.joinToString("") { it.text }
        }
    }

    /**
     * Makes the IDE read the pieces of [host] as [language]. With no piece there is nothing to do: the IDE would throw.
     */
    fun inject(
        registrar: MultiHostRegistrar,
        language: Language,
        host: PsiLanguageInjectionHost,
    ) {
        if (pieces.isEmpty()) return
        pieces
            .fold(
                registrar.startInjecting(language),
            ) { places, piece -> places.addPlace(
                piece.prefix,
                piece.suffix,
                host,
                piece.range,
            ) }
            .doneInjecting()
    }

    operator fun plus(next: EmbeddedCode): EmbeddedCode {
        return EmbeddedCode(pieces + next.pieces)
    }

    fun shiftRight(offset: Int): EmbeddedCode {
        return EmbeddedCode(pieces.map { Piece(
            it.range.shiftRight(offset),
            it.prefix,
            it.suffix,
        ) })
    }

    /** A stretch of the host, with what the language reads before and after it. */
    class Piece(
        val range: TextRange,
        val prefix: String = "",
        val suffix: String = "",
    )
}
