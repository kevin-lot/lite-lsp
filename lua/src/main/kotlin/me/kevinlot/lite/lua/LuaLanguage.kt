package me.kevinlot.lite.lua

import com.intellij.lang.ASTNode
import com.intellij.lang.Language
import com.intellij.psi.FileViewProvider
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.ILeafElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteFile
import me.kevinlot.lite.core.LiteFileType
import me.kevinlot.lite.core.LiteParserDefinition
import me.kevinlot.lite.lua.upstream.LuaFileParser
import me.kevinlot.lite.lua.upstream.LuaLanguageLevel
import me.kevinlot.lite.lua.upstream.LuaLexer
import me.kevinlot.lite.lua.upstream.LuaTypes as T

/** Builds its own leaves: the only way to give annotation lines a PSI class without an AST factory extension. */
class LuaCommentType(
    debugName: String,
) : IElementType(
    debugName,
    LuaLanguage,
), ILeafElementType {
    override fun createLeafNode(leafText: CharSequence): ASTNode = LuaAnnotation.leaf(this, leafText)
}

class LuaElementType(
    debugName: String,
) : IElementType(
    debugName,
    LuaLanguage,
)

class LuaFile(
    viewProvider: FileViewProvider,
) : LiteFile(
    viewProvider,
    LuaLanguage,
    LuaFileType,
    "Lua file",
)

/** The lexer and parser imported from EmmyLua (`tools/import_lua.py`); the PSI is [LuaPsi]. */
class LuaParserDefinition : LiteParserDefinition(
    comments = LuaTokens.COMMENTS,
    element = LuaPsi::create,
    file = ::LuaFile,
    fileNode = FILE,
    lexer = { LuaLexer(LuaLanguageLevel.LUA54) },
    parser = ::LuaFileParser,
    strings = LuaTokens.STRINGS,
) {
    companion object {
        @JvmField
        val FILE = IFileElementType("LITE_LUA_FILE", LuaLanguage)
    }
}

class LuaTokenType(
    debugName: String,
) : IElementType(
    debugName,
    LuaLanguage,
)

object LuaFileType : LiteFileType(
    LuaLanguage,
    description = "Lua script",
    displayName = "Lua",
    extension = "lua",
    icon = "/icons/lua.svg",
    name = "Lua (Lite)",
)

/** Lua 5.1–5.4 (and LuaJIT): one language. */
object LuaLanguage : Language(
    "LiteLua",
) {
    override fun getDisplayName(): String = "Lua"

    private fun readResolve(): Any = LuaLanguage
}

/** Token sets of the imported lexer, as Lite reads them. */
object LuaTokens {
    private val COMMENT_NAMES = setOf("SHORT_COMMENT", "DOC_COMMENT", "BLOCK_COMMENT")

    val COMMENTS: TokenSet by lazy { TokenSet.create(T.SHORT_COMMENT, T.DOC_COMMENT, T.BLOCK_COMMENT, T.SHEBANG, T.SHEBANG_CONTENT) }

    val STRINGS: TokenSet by lazy { TokenSet.create(T.STRING) }
    val KEYWORDS: TokenSet by lazy {
        TokenSet.create(
            T.AND,
            T.BREAK,
            T.DO,
            T.ELSE,
            T.ELSEIF,
            T.END,
            T.FALSE,
            T.FOR,
            T.FUNCTION,
            T.GOTO,
            T.IF,
            T.IN,
            T.LOCAL,
            T.NIL,
            T.NOT,
            T.OR,
            T.REPEAT,
            T.RETURN,
            T.THEN,
            T.TRUE,
            T.UNTIL,
            T.WHILE,
        )
    }

    /** The token types of the grammar (its `tokenTypeFactory`): comments build their own leaves. */
    @JvmStatic
    fun token(name: String): IElementType = if (name in COMMENT_NAMES) LuaCommentType(name) else LuaTokenType(name)
}
