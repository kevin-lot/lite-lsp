package me.kevinlot.lite.qml

import me.kevinlot.lite.core.LinearTime
import me.kevinlot.lite.core.parseTime
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** A hostile file must not freeze the IDE. */
@RunWith(JUnit4::class)
class QmlSecurityTest : QmlTestCase() {
    @Test
    fun `long chains parse in linear time`() {
        listOf(" + a", ".a", "(a)", "[a]").forEach { link ->
            LinearTime(
                32_000,
                from = 2_000,
            ) { "Item { a: a" + link.repeat(it) }.check(::parseTime)
        }
        LinearTime(
            32_000,
            from = 2_000,
        ) { "Item { a" + ".a".repeat(it) }.check(::parseTime)
    }

    @Test
    fun `long lists parse in linear time`() {
        listOf(
            "readonly ",
            "a ",
            "a: ",
            "[A, ",
            "a: a.b\n",
        ).forEach { item ->
            LinearTime(
                8_000,
                from = 2_000,
            ) { "Item { " + item.repeat(it) }.check(::parseTime)
        }
    }

    private fun parseTime(code: String): Long {
        return parseTime(project, QmlLanguage, "A.qml", code)
    }
}
