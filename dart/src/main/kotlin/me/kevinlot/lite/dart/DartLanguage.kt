package me.kevinlot.lite.dart

import com.intellij.lang.Language
import com.intellij.psi.FileViewProvider
import com.intellij.psi.tree.IFileElementType
import me.kevinlot.lite.core.LiteFile
import me.kevinlot.lite.core.LiteFileType
import me.kevinlot.lite.core.LiteParserDefinition
import me.kevinlot.lite.dart.upstream.DartLexer
import me.kevinlot.lite.dart.upstream.DartParser
import me.kevinlot.lite.dart.upstream.DartTokenTypesSets

class DartFile(
    viewProvider: FileViewProvider,
) : LiteFile(
    viewProvider,
    DartLanguage,
    DartFileType,
    "Dart file",
)

class DartParserDefinition : LiteParserDefinition(
    comments = DartTokenTypesSets.COMMENTS,
    element = DartPsi::create,
    file = ::DartFile,
    fileNode = FILE,
    lexer = ::DartLexer,
    parser = ::DartParser,
    strings = DartTokenTypesSets.STRINGS,
) {
    companion object {
        val FILE = IFileElementType("LITE_DART_FILE", DartLanguage)
    }
}

object DartFileType : LiteFileType(
    DartLanguage,
    description = "Dart",
    extension = "dart",
    icon = "/icons/dart.svg",
    name = "Dart (Lite)",
)

object DartLanguage : Language(
    "LiteDart",
) {
    override fun getDisplayName() = "Dart"

    private fun readResolve(): Any = DartLanguage
}
