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
import com.jediterm.terminal.ui.JediTermWidget
import com.jediterm.terminal.ui.TerminalPanel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.AWTEvent
import java.awt.Component
import java.awt.KeyboardFocusManager
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.util.Collections
import java.util.WeakHashMap
import javax.swing.SwingUtilities

/*
 * Keys the IDE's terminal does not give the program running in it:
 * - on macOS it sends Cmd+Left / Cmd+Right as Ctrl+A / Ctrl+E (line start / end), hard-coded in its key encoders. Here
 *   they move by word instead: ESC b / ESC f, what Option+Left / Right already send and what readline, zsh and
 *   full-screen programs such as Claude Code read as "previous / next word";
 * - a keymap can bind Ctrl+A, Ctrl+B, Ctrl+R, Ctrl+W to IDE actions the terminal lets run first (select all, close the
 *   tab, rename the session). Here they reach the program as the control characters they are: Claude Code's session
 *   picker reads them (all projects, worktrees, branch filter, rename), the shell too (line start, back, history
 *   search, delete a word).
 */
object TerminalKeys {
    private val WORD_MOVES = mapOf(KeyEvent.VK_LEFT to "\u001bb", KeyEvent.VK_RIGHT to "\u001bf")
    private val CONTROL_LETTERS = setOf(KeyEvent.VK_A, KeyEvent.VK_B, KeyEvent.VK_R, KeyEvent.VK_W)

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

    /**
     * Whether [focused], the focus owner, is where the reworked terminal of [view] takes the keys for its program: the
     * content of one of its editors (the output, the full-screen buffer). A text field of the view, such as the search
     * bar in the editor's header, keeps its keys (SECURITY-REPORT.md, S14).
     */
    fun isInput(
        focused: Component,
        view: Component,
    ): Boolean = focused is EditorComponentImpl && SwingUtilities.isDescendingFrom(focused, view)

    /** The character typed with a key [sequence] already sent: it must not reach the terminal a second time. */
    fun isSent(
        keyChar: Char,
        modifiersEx: Int,
    ): Boolean = modifiersEx == InputEvent.CTRL_DOWN_MASK && CONTROL_LETTERS.any { control(it).single() == keyChar }

    /** Ctrl+letter: the letter's place in the alphabet (Ctrl+A is 1). */
    private fun control(keyCode: Int): String = (keyCode - KeyEvent.VK_A + 1).toChar().toString()
}

private val LOG = Logger.getInstance(TerminalKeys::class.java)

/** The views already listened to, and the parent of their listeners. */
@Service(Service.Level.PROJECT)
class TerminalKeysInstaller : Disposable {
    private val installed = Collections.newSetFromMap(WeakHashMap<TerminalView, Boolean>())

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

    override fun dispose() = installed.clear()
}

/**
 * The key is taken from the IDE's event queue, before the keymap's actions, while a terminal has the focus: a classic
 * one (JediTerm, whose panel has no listener that runs before its own encoder) or a reworked one (whose own dispatcher
 * runs the actions it allows first). The reworked views also listen to their keys ([TerminalKeysInstaller]).
 */
@Service(Service.Level.APP)
class TerminalKeysDispatcher : Disposable {
    init {
        // no lock: the dispatcher reads the focus and writes to the terminal only
        val dispatcher =
            object : IdeEventQueue.NonLockedEventDispatcher {
                override fun dispatch(e: AWTEvent): Boolean = e is KeyEvent && handle(e)
            }
        IdeEventQueue.getInstance().addDispatcher(dispatcher, this)
        LOG.info("Lite terminal keys: watching the event queue for terminals")
    }

    private fun handle(event: KeyEvent): Boolean {
        if (event.id == KeyEvent.KEY_TYPED) return TerminalKeys.isSent(event.keyChar, event.modifiersEx) && send(event, null)
        val sequence = TerminalKeys.sequence(event.keyCode, event.modifiersEx) ?: return false
        return send(event, sequence.takeIf { event.id == KeyEvent.KEY_PRESSED })
    }

    /** Sends [sequence] (none: the key is only kept away) to the focused terminal; false outside one. */
    private fun send(
        event: KeyEvent,
        sequence: String?,
    ): Boolean {
        // in the queue a key event targets the window: the terminal is the focus owner
        val focused = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner ?: return false
        val widget = (focused as? TerminalPanel)?.let {
            SwingUtilities.getAncestorOfClass(JediTermWidget::class.java, it) as? JediTermWidget
        }
        if (widget != null) {
            sequence?.let {
                widget.terminalStarter?.sendString(it, true)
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

    override fun dispose() = Unit
}

class TerminalKeysListener(
    private val project: Project,
) : TerminalTabsManagerListener {
    override fun terminalViewCreated(view: TerminalView) = project.service<TerminalKeysInstaller>().install(view)
}

/** Starts the dispatcher; listens to the terminals restored before this plugin's listener was there. */
class TerminalKeysStartup : ProjectActivity {
    override suspend fun execute(project: Project) {
        withContext(
            Dispatchers.EDT,
        ) {
            LOG.info("Lite terminal keys: starting for ${project.name}")
            service<TerminalKeysDispatcher>()
            TerminalToolWindowTabsManager.getInstance(project).tabs.forEach { project.service<TerminalKeysInstaller>().install(it.view) }
        }
    }
}

/**
 * One line for each key sent to the program of [engine]'s terminal, at the debug level: a day of terminal use sends
 * hundreds of keys, which would push out of `idea.log` the lines that a bug report needs.
 */
internal fun logSent(
    engine: String,
    keyCode: Int,
) = Logger.getInstance(TerminalKeys::class.java).debug("Lite terminal keys: $engine terminal, key $keyCode sent to the program")
