package me.kevinlot.lite.lua

import me.kevinlot.lite.core.LinkPath

/** The module that a `require` names, with a dot for each folder: `app.config`. */
@JvmInline
value class LuaModuleName(
    val value: String,
) {
    /** Where the module can be, from a Lua root: `app/config.lua`, `app/config/init.lua`. */
    val files: List<LinkPath>
        get() {
            val path = value.replace('.', '/')
            return listOf(
                LinkPath("$path.lua"),
                LinkPath("$path/init.lua"),
            )
        }

    /** The module after its file is renamed to [fileName]: the folders stay. */
    fun renamed(fileName: String): LuaModuleName {
        val name = fileName.removeSuffix(".lua")
        val folder = value.substringBeforeLast('.', "")
        if (folder.isEmpty()) return LuaModuleName(name)
        return LuaModuleName("$folder.$name")
    }

    override fun toString(): String {
        return value
    }
}
