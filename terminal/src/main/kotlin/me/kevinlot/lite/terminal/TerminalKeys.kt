package me.kevinlot.lite.terminal

import com.intellij.ide.IdeEventQueue
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.impl.EditorComponentImpl
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.util.SystemInfo
import com.intellij.terminal.frontend.toolwindow.TerminalTabsManagerListener
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabsManager
import com.intellij.terminal.frontend.view.TerminalKeyEvent
import com.intellij.terminal.frontend.view.TerminalKeyEventsListener
import com.intellij.terminal.frontend.view.TerminalView
import com.jediterm.terminal.ui.TerminalPanel
import java.awt.AWTEvent
import java.awt.Component
import java.awt.KeyboardFocusManager
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.util.Collections
import java.util.WeakHashMap
import javax.swing.SwingUtilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val LOG = Logger.getInstance(TerminalKeys::class.java)

/**
 * Takes the key from the IDE event queue, before the keymap, while a terminal has the focus. [TerminalKeysInstaller] also listens. JediTerm
 * has no listener before its encoder, and the dispatcher of a reworked terminal runs its allowed actions first.
 */
@Service(Service.Level.APP)
class TerminalKeysDispatcher : Disposable {
    init {
        // no lock: the dispatcher reads the focus and writes to the terminal only
        val dispatcher = object : IdeEventQueue.NonLockedEventDispatcher {
            override fun dispatch(e: AWTEvent): Boolean {
                return e is KeyEvent && handle(e)
            }
        }
        IdeEventQueue
            .getInstance()
            .addDispatcher(dispatcher, this)
        LOG.info("Lite terminal keys: watching the event queue for terminals")
    }

    override fun dispose() {}

    private fun handle(event: KeyEvent): Boolean {
        if (event.id == KeyEvent.KEY_TYPED) return TerminalKeys.isSent(event.keyChar, event.modifiersEx)
            && send(event, null)
        val sequence = TerminalKeys.sequence(event.keyCode, event.modifiersEx) ?: return false
        val sequenceOnPress = sequence.takeIf { event.id == KeyEvent.KEY_PRESSED }
        return send(event, sequenceOnPress)
    }

    private fun reworkedView(focused: Component): TerminalView? {
        return ProjectManager
            .getInstance()
            .openProjects
            .asSequence()
            .filter { !it.isDisposed }
            .flatMap { TerminalToolWindowTabsManager.getInstance(it).tabs }
            .map { it.view }
            .firstOrNull { TerminalKeys.isInput(focused, it.component) }
    }

    /** Sends [sequence] (none: the key is only kept away) to the focused terminal; false outside one. */
    private fun send(
        event: KeyEvent,
        sequence: String?,
    ): Boolean {
        // in the queue a key event targets the window: the terminal is the focus owner
        val focused = KeyboardFocusManager
            .getCurrentKeyboardFocusManager()
            .focusOwner
            ?: return false
        if (focused is TerminalPanel) {
            sequence?.let {
                focused
                    .terminalOutputStream
                    ?.sendString(it, true)
                logSent("classic", event.keyCode)
            }
            return true
        }
        val view = reworkedView(focused) ?: return false
        sequence?.let {
            view.sendText(it)
            logSent("reworked", event.keyCode)
        }
        return true
    }
}

/** The views already listened to, and the parent of their listeners. */
@Service(Service.Level.PROJECT)
class TerminalKeysInstaller : Disposable {
    private val installed = Collections.newSetFromMap(WeakHashMap<TerminalView, Boolean>())

    override fun dispose() {
        installed.clear()
    }

    fun install(view: TerminalView) {
        if (!installed.add(view)) return
        LOG.info("Lite terminal keys: listening to a reworked terminal view")
        view.addKeyEventsListener(
            this,
            object : TerminalKeyEventsListener {
                // true keeps the key away from the terminal's encoder: the release of the key must not reach it either
                override fun beforeKeyEvent(event: TerminalKeyEvent): Boolean {
                    val key = event.awtEvent
                    val sequence = TerminalKeys.sequence(key.keyCode, key.modifiersEx) ?: return false
                    if (key.id == KeyEvent.KEY_PRESSED) {
                        logSent("reworked", key.keyCode)
                        view.sendText(sequence)
                    }
                    return true
                }
            },
        )
    }
}

class TerminalKeysListener(
    private val project: Project,
) : TerminalTabsManagerListener {
    override fun terminalViewCreated(view: TerminalView) {
        project
            .service<TerminalKeysInstaller>()
            .install(view)
    }
}

/** Starts the dispatcher; listens to the terminals restored before this plugin's listener was there. */
class TerminalKeysStartup : ProjectActivity {
    override suspend fun execute(project: Project) {
        withContext(
            Dispatchers.EDT,
        ) {
            LOG.info("Lite terminal keys: starting for ${project.name}")
            service<TerminalKeysDispatcher>()
            val installer = project.service<TerminalKeysInstaller>()
            TerminalToolWindowTabsManager
                .getInstance(project)
                .tabs
                .forEach { installer.install(it.view) }
        }
    }
}

/*
 * Keys that the IDE terminal keeps from its program. On macOS, Cmd+Left/Right become ESC b / ESC f: a word back or
 * forward. Ctrl+A, B, R and W reach the program, not the IDE actions of the keymap. doc/features.md has the reasons.
 */
object TerminalKeys {
    private val WORD_MOVES = mapOf(
        KeyEvent.VK_LEFT to "\u001bb",
        KeyEvent.VK_RIGHT to "\u001bf",
    )
    private val CONTROL_LETTERS = setOf(
        KeyEvent.VK_A,
        KeyEvent.VK_B,
        KeyEvent.VK_R,
        KeyEvent.VK_W,
    )

    /**
     * Whether [focused] is where the reworked terminal of [view] takes keys for its program: the content of one of its
     * editors. A text field of the view, such as the search bar, keeps its keys.
     */
    fun isInput(
        focused: Component,
        view: Component,
    ): Boolean {
        return focused is EditorComponentImpl && SwingUtilities.isDescendingFrom(focused, view)
    }

    /** The character typed with a key [sequence] already sent: it must not reach the terminal a second time. */
    fun isSent(
        keyChar: Char,
        modifiersEx: Int,
    ): Boolean {
        return modifiersEx == InputEvent.CTRL_DOWN_MASK && CONTROL_LETTERS.any { control(it).single() == keyChar }
    }

    /** What the key sends to the program, or null for a key left to the IDE and the terminal. */
    fun sequence(
        keyCode: Int,
        modifiersEx: Int,
        mac: Boolean = SystemInfo.isMac,
    ): String? {
        if (mac && modifiersEx == InputEvent.META_DOWN_MASK) return WORD_MOVES[keyCode]
        if (modifiersEx == InputEvent.CTRL_DOWN_MASK && keyCode in CONTROL_LETTERS) return control(keyCode)
        return null
    }

    /** Ctrl+letter: the letter's place in the alphabet (Ctrl+A is 1). */
    private fun control(keyCode: Int): String {
        return (keyCode - KeyEvent.VK_A + 1)
            .toChar()
            .toString()
    }
}

/**
 * One line for each key sent to the program of [engine]'s terminal, at the debug level: a day of terminal use sends
 * hundreds of keys, which would push out of `idea.log` the lines that a bug report needs.
 */
internal fun logSent(
    engine: String,
    keyCode: Int,
) {
    LOG.debug("Lite terminal keys: $engine terminal, key $keyCode sent to the program")
}
