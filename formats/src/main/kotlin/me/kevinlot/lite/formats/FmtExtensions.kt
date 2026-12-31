package me.kevinlot.lite.formats

import com.intellij.lang.Commenter
import com.intellij.lang.PairedBraceMatcher
import com.intellij.lang.ParserDefinition
import com.intellij.lang.cacheBuilder.WordsScanner
import com.intellij.lang.findUsages.FindUsagesProvider
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile

/**
 * What the IDE asks of a format. It makes the extensions by class name: each format has its own class, the same for all
 * of them.
 */
open class FmtExtensions private constructor(
    private val highlighting: FmtHighlighterFactory,
    private val usages: FmtFindUsagesProvider,
    format: Format,
) : SyntaxHighlighterFactory(),
    Commenter by FmtCommenter(format),
    FindUsagesProvider by usages,
    PairedBraceMatcher by FmtBraceMatcher(format),
    ParserDefinition by FmtParserDefinition(format) {
    constructor(
        format: Format,
    ) : this(
        FmtHighlighterFactory(format),
        FmtFindUsagesProvider(format),
        format,
    )

    override fun getSyntaxHighlighter(
        project: Project?,
        virtualFile: VirtualFile?,
    ): SyntaxHighlighter {
        return highlighting.getSyntaxHighlighter(project, virtualFile)
    }

    // Kotlin does not delegate a Java default method.
    override fun getWordsScanner(): WordsScanner {
        return usages.wordsScanner
    }
}
