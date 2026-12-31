package me.kevinlot.lite.lua

import com.intellij.lang.Language
import com.intellij.psi.FileViewProvider
import com.intellij.psi.tree.IFileElementType
import me.kevinlot.lite.core.LiteFile
import me.kevinlot.lite.core.LiteFileType
import me.kevinlot.lite.core.LiteParserDefinition
import me.kevinlot.lite.lua.LuaTokens as T

class LuaFile(
    viewProvider: FileViewProvider,
) : LiteFile(
    viewProvider,
    LuaLanguage,
    LuaFileType,
    "Lua file",
)

class LuaParserDefinition : LiteParserDefinition(
    comments = T.COMMENTS,
    element = LuaPsi::create,
    file = ::LuaFile,
    fileNode = FILE,
    lexer = ::LuaLexer,
    parser = ::LuaParser,
    strings = T.STRINGS,
) {
    companion object {
        @JvmField
        val FILE = IFileElementType("LITE_LUA_FILE", LuaLanguage)
    }
}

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
    override fun getDisplayName(): String {
        return "Lua"
    }

    private fun readResolve(): Any {
        return LuaLanguage
    }
}
