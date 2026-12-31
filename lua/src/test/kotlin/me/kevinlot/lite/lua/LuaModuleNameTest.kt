package me.kevinlot.lite.lua

import me.kevinlot.lite.core.LinkPath
import org.junit.Assert.assertEquals
import org.junit.Test

class LuaModuleNameTest {
    @Test
    fun `a module is a file or the init file of a folder`() {
        assertEquals(
            listOf(
                LinkPath("app/config.lua"),
                LinkPath("app/config/init.lua"),
            ),
            LuaModuleName("app.config").files,
        )
    }

    @Test
    fun `a renamed module keeps its folders`() {
        assertEquals(
            LuaModuleName("app.settings"),
            LuaModuleName("app.config").renamed("settings.lua"),
        )
        assertEquals(
            LuaModuleName("settings"),
            LuaModuleName("config").renamed("settings.lua"),
        )
    }
}
