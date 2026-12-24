package me.kevinlot.lite.lua

import me.kevinlot.lite.core.LinkPath

/** What a call that loads a file names. */
sealed interface LuaRequired {
    /** Where the file can be, from a Lua root. */
    val files: List<LinkPath>

    /** `dofile("x.lua")`. */
    data class File(
        val path: LinkPath,
    ) : LuaRequired {
        override val files = listOf(path)
    }

    /** `require("a.b")`. */
    data class Module(
        val name: LuaModuleName,
    ) : LuaRequired {
        override val files = name.files
    }
}
