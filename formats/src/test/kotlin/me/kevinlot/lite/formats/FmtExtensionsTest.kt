package me.kevinlot.lite.formats

import com.intellij.lang.LanguageBraceMatching
import com.intellij.lang.LanguageCommenters
import com.intellij.lang.LanguageParserDefinitions
import com.intellij.lang.findUsages.LanguageFindUsages
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.psi.tree.TokenSet
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.formats.data.Log
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** What the IDE gets for each format, through the names of `lite-formats.xml`. */
@RunWith(JUnit4::class)
class FmtExtensionsTest : BasePlatformTestCase() {
    private val formats: List<Format> by lazy {
        FileTypeManager
            .getInstance()
            .registeredFileTypes
            .filterIsInstance<FmtFileType>()
            .map { it.format }
    }

    @Test
    fun `each format but the logs has its braces`() {
        for (format in formats) {
            val left = LanguageBraceMatching.INSTANCE
                .forLanguage(format.language)
                ?.pairs
                ?.map { it.leftBraceType }
            val expected = listOf(Cat.LBRACE, Cat.LBRACKET, Cat.LPAREN).map(format::token)
            assertEquals(
                format.displayName,
                expected.takeIf { format != Log },
                left,
            )
        }
    }

    @Test
    fun `each format has its colors`() {
        for (format in formats) {
            val lexer = SyntaxHighlighterFactory
                .getSyntaxHighlighter(format.language, project, null)
                .highlightingLexer
            lexer.start("a")
            assertSame(
                format.language,
                lexer.tokenType?.language,
            )
        }
    }

    @Test
    fun `each format has its language and its file type`() {
        assertSize(32, formats)
        for (format in formats) {
            assertEquals("Lite${format.id}", format.language.id)
            assertEquals(
                format.displayName,
                format.language.displayName,
            )
            assertEquals(
                "${format.displayName} (Lite)",
                format.language.associatedFileType?.name,
            )
        }
    }

    @Test
    fun `each format has its parser`() {
        for (format in formats) {
            val parser = LanguageParserDefinitions.INSTANCE.forLanguage(format.language)
            assertSame(
                format.fileElementType,
                parser.fileNodeType,
            )
            assertEquals(
                listOf(format.token(Cat.COMMENT)),
                parser.commentTokens.types.toList(),
            )
            assertSame(
                TokenSet.EMPTY,
                parser.stringLiteralElements,
            )
            assertSame(
                TokenSet.WHITE_SPACE,
                parser.whitespaceTokens,
            )
        }
    }

    @Test
    fun `each format with comments has its commenter`() {
        for (format in formats) {
            val commenter = LanguageCommenters.INSTANCE.forLanguage(format.language)
            assertEquals(
                format.lineComment,
                commenter?.lineCommentPrefix,
            )
            assertEquals(
                format.blockComment?.prefix,
                commenter?.blockCommentPrefix,
            )
            assertEquals(
                format.blockComment?.suffix,
                commenter?.blockCommentSuffix,
            )
        }
    }

    @Test
    fun `each format with links but the logs has its find usages`() {
        for (format in formats) {
            val provider = LanguageFindUsages.INSTANCE.forLanguage(format.language)
            assertEquals(
                format.displayName,
                format.linker != null && format != Log,
                provider.wordsScanner != null,
            )
        }
    }
}
