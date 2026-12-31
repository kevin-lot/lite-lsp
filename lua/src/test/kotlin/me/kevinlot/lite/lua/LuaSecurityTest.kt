package me.kevinlot.lite.lua

import me.kevinlot.lite.core.LinearTime
import me.kevinlot.lite.core.parseTime
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** A hostile file must not freeze the IDE. */
@RunWith(JUnit4::class)
class LuaSecurityTest : LuaTestCase() {
    @Test
    fun `long chains parse in linear time`() {
        listOf(" + b", ".b", "(b)", "[b]").forEach { link ->
            LinearTime(
                32_000,
                from = 2_000,
            ) { "local a = b" + link.repeat(it) }.check(::parseTime)
        }
        LinearTime(
            32_000,
            from = 2_000,
        ) { "function a" + ".a".repeat(it) }.check(::parseTime)
    }

    private fun parseTime(code: String): Long {
        return parseTime(project, LuaLanguage, "a.lua", code)
    }
}
