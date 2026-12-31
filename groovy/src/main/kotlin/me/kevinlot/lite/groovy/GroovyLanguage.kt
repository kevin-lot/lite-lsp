package me.kevinlot.lite.groovy

import com.intellij.lang.Language
import com.intellij.psi.FileViewProvider
import com.intellij.psi.tree.IFileElementType
import me.kevinlot.lite.core.LiteFile
import me.kevinlot.lite.core.LiteFileType
import me.kevinlot.lite.core.LiteParserDefinition
import me.kevinlot.lite.groovy.GroovyTokens as T

class GroovyFile(
    viewProvider: FileViewProvider,
) : LiteFile(
    viewProvider,
    GroovyLanguage,
    GroovyFileType,
    "Groovy file",
)

class GroovyParserDefinition : LiteParserDefinition(
    comments = T.COMMENTS,
    element = GroovyPsi::create,
    file = ::GroovyFile,
    fileNode = FILE,
    lexer = ::GroovyLexer,
    parser = ::GroovyParser,
    strings = T.STRINGS,
    whitespaces = T.WHITESPACES,
) {
    companion object {
        val FILE = IFileElementType("LITE_GROOVY_FILE", GroovyLanguage)
    }
}

object GroovyFileType : LiteFileType(
    GroovyLanguage,
    description = "Groovy source, Gradle build script or Jenkins pipeline",
    displayName = "Groovy (Lite)",
    extension = "groovy",
    icon = "/icons/groovy.svg",
    name = "Groovy (Lite)",
)

/** Groovy 2 to 5: scripts, classes, Gradle build scripts and Jenkins pipelines are one language. */
object GroovyLanguage : Language(
    "LiteGroovy",
) {
    override fun getDisplayName(): String {
        return "Groovy"
    }

    private fun readResolve(): Any {
        return GroovyLanguage
    }
}
