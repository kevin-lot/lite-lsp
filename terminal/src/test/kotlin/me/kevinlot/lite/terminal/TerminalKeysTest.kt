package me.kevinlot.lite.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.DefaultLogger
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.util.SystemInfo
import com.intellij.terminal.frontend.view.TerminalKeyEventImpl
import com.intellij.terminal.frontend.view.TerminalKeyEventsListener
import com.intellij.terminal.frontend.view.TerminalView
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.lang.reflect.Proxy
import java.util.Collections
import javax.swing.JPanel
import org.jetbrains.plugins.terminal.view.TerminalOffset
import org.jetbrains.plugins.terminal.view.TerminalOutputModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class TerminalKeysTest {
    private val cmd = InputEvent.META_DOWN_MASK
    private val ctrl = InputEvent.CTRL_DOWN_MASK

    @Test
    fun `a disposed installer listens to the view again`() {
        val installer = TerminalKeysInstaller()
        val terminal = FakeTerminal()
        installer.install(terminal.view)
        installer.dispose()
        installer.install(terminal.view)
        assertEquals(2, terminal.listeners.size)
    }

    @Test
    fun `a sent key writes no line to the log at the info level`() {
        val terminal = FakeTerminal().also { TerminalKeysInstaller().install(it.view) }
        val logged = Collections.synchronizedList(mutableListOf<String>())
        val previous = Logger.getFactory()
        Logger.setFactory { category ->
            object : DefaultLogger(category) {
                override fun info(message: String?) {
                    logged.add("$category: $message")
                }

                override fun info(
                    message: String?,
                    t: Throwable?,
                ) {
                    info(message)
                }
            }
        }
        try {
            assertTrue(terminal.press(KeyEvent.VK_R, ctrl))
        } finally {
            Logger.setFactory(previous)
        }
        assertEquals(listOf("\u0012"), terminal.sent)
        assertEquals(emptyList<String>(), logged.toList())
    }

    @Test
    fun `a view is listened to once, with the installer as parent`() {
        val installer = TerminalKeysInstaller()
        val terminal = FakeTerminal()
        repeat(3) { installer.install(terminal.view) }
        assertEquals(1, terminal.listeners.size)
        assertSame(installer, terminal.parents.single())
    }

    @Test
    fun `cmd with an arrow moves by word`() {
        assertEquals(
            "\u001bb",
            TerminalKeys.sequence(KeyEvent.VK_LEFT, cmd, mac = true),
        )
        assertEquals(
            "\u001bf",
            TerminalKeys.sequence(KeyEvent.VK_RIGHT, cmd, mac = true),
        )
    }

    @Test
    fun `ctrl a, b, r and w reach the program as control characters, on every system`() {
        for (mac in listOf(true, false)) {
            assertEquals(
                "\u0001",
                TerminalKeys.sequence(KeyEvent.VK_A, ctrl, mac),
            )
            assertEquals(
                "\u0002",
                TerminalKeys.sequence(KeyEvent.VK_B, ctrl, mac),
            )
            assertEquals(
                "\u0012",
                TerminalKeys.sequence(KeyEvent.VK_R, ctrl, mac),
            )
            assertEquals(
                "\u0017",
                TerminalKeys.sequence(KeyEvent.VK_W, ctrl, mac),
            )
        }
    }

    @Test
    fun `each view gets its own word moves`() {
        assumeTrue(SystemInfo.isMac)
        val installer = TerminalKeysInstaller()
        val left = FakeTerminal().also { installer.install(it.view) }
        val right = FakeTerminal().also { installer.install(it.view) }
        assertTrue(left.press(KeyEvent.VK_LEFT, cmd))
        assertTrue(right.press(KeyEvent.VK_RIGHT, cmd))
        assertEquals(listOf("\u001bb"), left.sent)
        assertEquals(listOf("\u001bf"), right.sent)
    }

    @Test
    fun `other control keys and cmd with a letter are left to the terminal`() {
        listOf(
            KeyEvent.VK_C,
            KeyEvent.VK_D,
            KeyEvent.VK_E,
            KeyEvent.VK_LEFT,
            KeyEvent.VK_SPACE,
        ).forEach {
            assertNull(TerminalKeys.sequence(
                it,
                ctrl,
                mac = true,
            ))
        }
        assertNull(TerminalKeys.sequence(
            KeyEvent.VK_A,
            ctrl or InputEvent.SHIFT_DOWN_MASK,
            mac = false,
        ))
        listOf(
            KeyEvent.VK_A,
            KeyEvent.VK_E,
            KeyEvent.VK_W,
        )
            .forEach { assertNull(TerminalKeys.sequence(
                it,
                cmd,
                mac = true,
            )) }
    }

    @Test
    fun `other keys, other modifiers and other systems are left to the terminal`() {
        assertNull(TerminalKeys.sequence(
            KeyEvent.VK_UP,
            cmd,
            mac = true,
        ))
        assertNull(TerminalKeys.sequence(
            KeyEvent.VK_LEFT,
            0,
            mac = true,
        ))
        assertNull(TerminalKeys.sequence(
            KeyEvent.VK_LEFT,
            cmd or InputEvent.SHIFT_DOWN_MASK,
            mac = true,
        ))
        assertNull(TerminalKeys.sequence(
            KeyEvent.VK_LEFT,
            InputEvent.ALT_DOWN_MASK,
            mac = true,
        ))
        assertNull(TerminalKeys.sequence(
            KeyEvent.VK_LEFT,
            cmd,
            mac = false,
        ))
    }

    @Test
    fun `the character typed with a sent control key is kept away`() {
        assertTrue(TerminalKeys.isSent('\u0001', ctrl))
        assertTrue(TerminalKeys.isSent('\u0017', ctrl))
        assertFalse(TerminalKeys.isSent('\u0003', ctrl))
        assertFalse(TerminalKeys.isSent('a', 0))
    }

    @Test
    fun `the reworked terminal keeps every other key`() {
        val terminal = FakeTerminal().also { TerminalKeysInstaller().install(it.view) }
        assertFalse(terminal.press(KeyEvent.VK_LEFT, 0))
        assertFalse(terminal.press(
            KeyEvent.VK_LEFT,
            InputEvent.ALT_DOWN_MASK,
        ))
        assertFalse(terminal.press(
            KeyEvent.VK_LEFT,
            cmd or InputEvent.SHIFT_DOWN_MASK,
        ))
        assertFalse(terminal.press(KeyEvent.VK_C, ctrl))
        assertFalse(terminal.press(KeyEvent.VK_UP, cmd))
        assertTrue(terminal.sent.isEmpty())
    }

    @Test
    fun `the reworked terminal sends a control key to the program`() {
        val terminal = FakeTerminal().also { TerminalKeysInstaller().install(it.view) }
        assertTrue(terminal.press(KeyEvent.VK_W, ctrl))
        assertTrue(terminal.key(
            KeyEvent.KEY_RELEASED,
            KeyEvent.VK_W,
            ctrl,
        ))
        assertEquals(listOf("\u0017"), terminal.sent)
    }

    @Test
    fun `the reworked terminal sends the word move on the press and swallows the release`() {
        assumeTrue(SystemInfo.isMac)
        val terminal = FakeTerminal().also { TerminalKeysInstaller().install(it.view) }
        assertTrue(terminal.press(KeyEvent.VK_LEFT, cmd))
        assertTrue(terminal.key(
            KeyEvent.KEY_RELEASED,
            KeyEvent.VK_LEFT,
            cmd,
        ))
        assertTrue(terminal.press(KeyEvent.VK_RIGHT, cmd))
        assertTrue(terminal.key(
            KeyEvent.KEY_RELEASED,
            KeyEvent.VK_RIGHT,
            cmd,
        ))
        assertEquals(
            listOf("\u001bb", "\u001bf"),
            terminal.sent,
        )
    }
}

/** A [TerminalView] that records what the plugin does to it: the real one needs a running terminal session. */
private class FakeTerminal {
    val listeners = mutableListOf<TerminalKeyEventsListener>()
    val parents = mutableListOf<Disposable>()
    val sent = mutableListOf<String>()

    val view: TerminalView = fake { proxy, name, args ->
        when (name) {
            "addKeyEventsListener" -> {
                null.also {
                    parents += args[0] as Disposable
                    listeners += args[1] as TerminalKeyEventsListener
                }
            }
            "equals" -> proxy === args[0]
            "hashCode" -> System.identityHashCode(proxy)
            "sendText" -> null.also { sent += args[0] as String }
            else -> error("unexpected call: $name")
        }
    }

    fun key(
        eventType: Int,
        keyCode: Int,
        modifiers: Int,
    ): Boolean {
        val awt = KeyEvent(
            JPanel(),
            eventType,
            0,
            modifiers,
            keyCode,
            KeyEvent.CHAR_UNDEFINED,
        )
        val output: TerminalOutputModel = fake { _, name, _ -> error("unexpected call: $name") }
        return listeners
            .single()
            .beforeKeyEvent(TerminalKeyEventImpl(
                awt,
                TerminalOffset.ZERO,
                output,
            ))
    }

    fun press(
        keyCode: Int,
        modifiers: Int,
    ): Boolean {
        return key(KeyEvent.KEY_PRESSED, keyCode, modifiers)
    }
}

private inline fun <reified T : Any> fake(
    crossinline call: (proxy: Any, name: String, args: Array<out Any?>) -> Any?,
): T {
    val type = T::class.java
    return type.cast(Proxy.newProxyInstance(
        type.classLoader,
        arrayOf(type),
    ) { proxy, method, args -> call(proxy, method.name, args.orEmpty()) })
}
