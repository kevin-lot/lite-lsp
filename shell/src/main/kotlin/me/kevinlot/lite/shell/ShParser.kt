package me.kevinlot.lite.shell

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteParser
import me.kevinlot.lite.shell.ShElementTypes as E
import me.kevinlot.lite.shell.ShTokens as T

/**
 * Shell parser: functions, commands, variables, sourced scripts and heredocs. The rest of a command is a list of words.
 */
class ShParser : LiteParser(
    comments = T.COMMENTS,
) {
    private companion object {
        /** What can only close a construct around a list of commands. */
        val CLOSERS = TokenSet.create(
            T.CASE_END,
            T.CLOSE_BACKQUOTE,
            T.RIGHT_CURLY,
            T.RIGHT_PAREN,
            T.kw("do"),
            T.kw("done"),
            T.kw("elif"),
            T.kw("else"),
            T.kw("esac"),
            T.kw("fi"),
            T.kw("then"),
        )

        /** The start of a command that is not a list of words. */
        val COMPOUNDS = TokenSet.create(
            T.ARITHMETIC_OPEN,
            T.LEFT_CURLY,
            T.LEFT_DOUBLE_BRACKET,
            T.LEFT_PAREN,
            T.LEFT_SQUARE,
            T.kw("case"),
            T.kw("eval"),
            T.kw("for"),
            T.kw("function"),
            T.kw("if"),
            T.kw("let"),
            T.kw("select"),
            T.kw("until"),
            T.kw("while"),
        )
        val HEREDOC_BODY = TokenSet.create(
            T.HEREDOC_CONTENT,
            T.HEREDOC_MARKER_END,
            T.HEREDOC_RAW,
        )
        val INCLUDES = setOf(".", "source")
        val PREFIXES = setOf("coproc", "time")
        val REDIRECTIONS = TokenSet.create(T.HEREDOC_MARKER_TAG, T.REDIRECT)
    }

    /** How many `{ … }` are open: outside them, a `}` is a word. */
    private var braces = 0

    /** Where the last part of a word ends: a part that starts there continues the word. */
    private var partEnd = -1

    override fun file() {
        repeated({ false }) { item() }
    }

    /** A token of `(( … ))`: Lite reads only the names and the assignments. */
    private fun arithmeticPart() {
        val continues = glued()
        if (!at(T.WORD) || continues) {
            if (!part()) advance()
            return
        }
        val m = mark()
        do {
            part()
        } while (glued() && (at(T.WORD) || at(T.VAR) || at(T.DOLLAR) || at(T.OPEN_QUOTE)))
        m.done(E.LITERAL_EXPRESSION)
        if (!at(T.ASSIGN)) return
        val assignment = m.precede()
        advance()
        assignment.done(E.ASSIGNMENT_EXPRESSION)
    }

    /** A token of `NAME=( … )`, or all of a `( … )` in it. */
    private fun arrayPart() {
        when {
            at(T.LEFT_PAREN) -> delimited(T.RIGHT_PAREN, ::arrayPart)
            else -> token()
        }
    }

    /** `NAME=value`, `NAME[index]+=value` or `NAME=(…)`. */
    private fun assignment() {
        val m = mark()
        leaf(E.LITERAL)
        if (at(T.LEFT_SQUARE)) index()
        expect(T.ASSIGN, "'='")
        partEnd = b.rawTokenTypeStart(0)
        rest()
        m.done(E.ASSIGNMENT_COMMAND)
    }

    private fun atAssignment(): Boolean {
        if (!at(T.WORD) || glued()) return false
        val next = b.rawLookup(1)
        return (next == T.ASSIGN || next == T.LEFT_SQUARE) && ShPsi.NAME.matches(b.tokenText.orEmpty())
    }

    /** `>file`, `2>&1` or `<<EOF`. */
    private fun atRedirection(): Boolean {
        return atAny(REDIRECTIONS) || (at(T.NUMBER) && b.rawLookup(1).let { it != null && it in REDIRECTIONS })
    }

    private fun braceGroup() {
        advance()
        braces++
        list()
        braces--
        expect(T.RIGHT_CURLY, "'}'")
    }

    private fun case() {
        advance()
        while (!at(T.kw("in")) && word()) {}
        newlines()
        expect(T.kw("in"), "'in'")
        newlines()
        repeated(
            { at(T.kw("esac")) || (atAny(CLOSERS) && !at(T.CASE_END)) },
        ) {
            eat(T.LEFT_PAREN)
            while (!at(T.RIGHT_PAREN) && !at(T.kw("esac")) && !b.eof()) token()
            expect(T.RIGHT_PAREN, "')'")
            list()
            eat(T.CASE_END)
            newlines()
        }
        expect(T.kw("esac"), "'esac'")
    }

    /** Whether there is a command. */
    @IgnorableReturnValue
    private fun command(): Boolean {
        while (eat(T.BANG)) {}
        if (!atAny(COMPOUNDS)) return simpleCommand()
        nestedContent { compound() }
        while (atRedirection()) redirection()
        return true
    }

    private fun compound() {
        when (b.tokenType) {
            T.ARITHMETIC_OPEN -> delimited(T.ARITHMETIC_CLOSE, ::arithmeticPart)
            T.LEFT_CURLY -> braceGroup()
            T.LEFT_DOUBLE_BRACKET -> delimited(T.RIGHT_DOUBLE_BRACKET, ::token)
            T.LEFT_PAREN -> parentheses()
            T.LEFT_SQUARE -> test()
            T.kw("case") -> case()
            T.kw("eval") -> {
                advance()
                words()
            }
            T.kw("for") -> forLoop()
            T.kw("function") -> function()
            T.kw("if") -> ifCommand()
            T.kw("let") -> let()
            T.kw("select") -> {
                val m = mark()
                loopHeader()
                loopBody()
                m.done(E.SELECT_COMMAND)
            }
            else -> {
                advance()
                list()
                loopBody()
            }
        }
    }

    /** An opening token, then each [item] up to [close]. */
    private fun delimited(
        close: IElementType,
        item: () -> Unit,
    ) {
        advance()
        nestedContent { while (!at(close) && !at(T.CLOSE_BACKQUOTE) && !b.eof()) item() }
        expect(close, close.toString())
    }

    /** `{…}`, `(…)` or `((…))` after a `$`. */
    private fun expansion() {
        advance()
        when (b.tokenType) {
            T.ARITHMETIC_OPEN -> delimited(T.ARITHMETIC_CLOSE, ::arithmeticPart)
            T.LEFT_CURLY -> {
                val m = mark()
                delimited(
                    T.RIGHT_CURLY,
                ) {
                    when {
                        at(T.LEFT_SQUARE) -> index()
                        else -> token()
                    }
                }
                m.done(E.PARAMETER_EXPANSION)
            }
            T.LEFT_PAREN -> {
                val m = mark()
                parentheses()
                m.done(E.SUBSTITUTION)
            }
        }
    }

    private fun forLoop() {
        advance()
        val m = mark()
        when {
            at(T.ARITHMETIC_OPEN) -> delimited(T.ARITHMETIC_CLOSE, ::arithmeticPart)
            else -> loopNames()
        }
        m.done(E.FOR_CLAUSE)
        eat(T.SEPARATOR)
        loopBody()
    }

    /** `function name { … }` or `name() { … }`. */
    private fun function() {
        val m = mark()
        eat(T.kw("function"))
        expect(T.WORD, "name")
        if (eat(T.LEFT_PAREN)) expect(T.RIGHT_PAREN, "')'")
        newlines()
        val body = command()
        if (!body) b.error("function body expected")
        m.done(E.FUNCTION_DEFINITION)
    }

    /** Whether the current token continues the word before it. */
    private fun glued(): Boolean {
        return !b.eof() && b.currentOffset == partEnd
    }

    private fun ifCommand() {
        advance()
        list()
        expect(T.kw("then"), "'then'")
        list()
        while (eat(T.kw("elif"))) {
            list()
            expect(T.kw("then"), "'then'")
            list()
        }
        if (eat(T.kw("else"))) list()
        expect(T.kw("fi"), "'fi'")
    }

    /** `source path`: the path is its first word. */
    private fun include() {
        advance()
        val path = mark()
        word()
        path.done(E.INCLUDE_PATH)
        words()
    }

    private fun index() {
        delimited(
            T.RIGHT_SQUARE,
        ) {
            when {
                at(T.LEFT_SQUARE) -> index()
                else -> arithmeticPart()
            }
        }
        partEnd = b.rawTokenTypeStart(0)
    }

    private fun item() {
        if (newline() || eat(T.SEPARATOR)) return
        pipeline()
    }

    private fun let() {
        advance()
        while (
            !b.eof()
            && !at(T.SEPARATOR)
            && !at(T.CONNECTOR)
            && !at(T.LINEFEED)
            && !atAny(CLOSERS)
            && !atRedirection()
        ) {
            when {
                at(T.OPEN_QUOTE) -> delimited(T.CLOSE_QUOTE, ::arithmeticPart)
                else -> arithmeticPart()
            }
        }
    }

    /** Whether the name of the command has no argument. */
    private fun lineEndsHere(): Boolean {
        return la(1).let { it == null || it == T.LINEFEED || it == T.SEPARATOR || it == T.CONNECTOR || it in CLOSERS }
    }

    /** Commands, up to a token that closes a construct. */
    private fun list() {
        nestedContent { repeated({ atAny(CLOSERS) }) { item() } }
    }

    private fun loopBody() {
        newlines()
        if (at(T.LEFT_CURLY)) {
            braceGroup()
            return
        }
        expect(T.kw("do"), "'do'")
        list()
        expect(T.kw("done"), "'done'")
    }

    private fun loopHeader() {
        advance()
        loopNames()
        eat(T.SEPARATOR)
    }

    /** `name in a b c`. */
    private fun loopNames() {
        if (!at(T.WORD)) b.error("name expected")
        while (eat(T.WORD)) {}
        val beforeLines = mark()
        newlines()
        if (!eat(T.kw("in"))) {
            beforeLines.rollbackTo()
            return
        }
        beforeLines.drop()
        words()
    }

    /** The end of a line, and the bodies of its heredocs. */
    @IgnorableReturnValue
    private fun newline(): Boolean {
        if (!eat(T.LINEFEED)) return false
        while (atAny(HEREDOC_BODY)) {
            val m = mark()
            if (!at(T.HEREDOC_MARKER_END)) advance()
            expect(
                T.HEREDOC_MARKER_END,
                "end of the heredoc",
            )
            m.done(E.HEREDOC)
        }
        return true
    }

    private fun newlines() {
        while (newline()) {}
    }

    private fun parentheses() {
        advance()
        val outside = braces
        braces = 0
        list()
        braces = outside
        expect(T.RIGHT_PAREN, "')'")
    }

    /** A part of a word, if there is one. */
    @IgnorableReturnValue
    private fun part(): Boolean {
        when (b.tokenType) {
            T.ARITH_SQUARE_LEFT -> delimited(T.ARITH_SQUARE_RIGHT, ::arithmeticPart)
            T.ASSIGN,
            T.NUMBER,
            T.RAW_STRING,
            T.RIGHT_SQUARE,
            T.WORD -> advance()
            T.DOLLAR -> expansion()
            T.LEFT_PAREN -> {
                if (!glued() || b.rawLookup(-1) != T.ASSIGN) return false
                delimited(T.RIGHT_PAREN, ::arrayPart)
            }
            T.LEFT_SQUARE -> {
                if (!glued()) return false
                index()
            }
            T.OPEN_BACKQUOTE -> {
                val m = mark()
                advance()
                val outside = braces
                braces = 0
                list()
                braces = outside
                expect(T.CLOSE_BACKQUOTE, "'`'")
                m.done(E.SUBSTITUTION)
            }
            T.OPEN_QUOTE -> {
                val m = mark()
                delimited(T.CLOSE_QUOTE, ::token)
                m.done(E.STRING)
            }
            T.PROCESS_OPEN -> parentheses()
            T.RIGHT_CURLY -> {
                if (braces > 0) return false
                advance()
            }
            T.VAR -> leaf(E.VARIABLE)
            else -> return false
        }
        partEnd = b.rawTokenTypeStart(0)
        return true
    }

    private fun pipeline() {
        if (!command()) return
        while (eat(T.CONNECTOR)) {
            newlines()
            val next = command()
            if (!next) b.error("command expected")
        }
    }

    private fun redirection() {
        val m = mark()
        eat(T.NUMBER)
        val heredoc = at(T.HEREDOC_MARKER_TAG)
        advance()
        when {
            heredoc -> expect(T.HEREDOC_MARKER_START, "marker")
            else -> if (!word()) b.error("target expected")
        }
        m.done(E.REDIRECTION)
    }

    /** The other parts of the current word. */
    private fun rest() {
        while (glued() && part()) {}
    }

    /** Assignments, a name and its arguments. */
    private fun simpleCommand(): Boolean {
        if (at(T.RIGHT_CURLY)) return false
        val before = b.currentOffset
        val m = mark()
        while (true) {
            when {
                atRedirection() -> redirection()
                atAssignment() -> assignment()
                else -> break
            }
        }
        // `A=1 [ … ]`, `>file { … }`
        if (atAny(COMPOUNDS) && b.currentOffset > before) {
            m.done(E.SIMPLE_COMMAND)
            return command()
        }
        val name = if (at(T.WORD)) b.tokenText else null
        when {
            name != null && la(1) == T.LEFT_PAREN && la(2) == T.RIGHT_PAREN -> {
                m.drop()
                nestedContent { function() }
                return true
            }
            name in INCLUDES && b.currentOffset == before && !lineEndsHere() -> {
                include()
                m.done(E.INCLUDE_COMMAND)
                return true
            }
            name == "test" -> {
                words()
                m.done(E.SIMPLE_COMMAND)
                return true
            }
            name in PREFIXES -> {
                leaf(E.LITERAL)
                partEnd = b.rawTokenTypeStart(0)
                if (at(T.WORD) && b.tokenText == "-p") {
                    leaf(E.LITERAL)
                    partEnd = b.rawTokenTypeStart(0)
                }
                // `coproc NAME { … }`
                if (at(T.WORD) && la(1) == T.LEFT_CURLY) advance()
                if (atAny(COMPOUNDS)) {
                    m.done(E.SIMPLE_COMMAND)
                    return command()
                }
            }
        }
        while (true) {
            when {
                atRedirection() -> redirection()
                atAssignment() -> assignment()
                at(T.WORD) && !glued() -> {
                    leaf(E.LITERAL)
                    partEnd = b.rawTokenTypeStart(0)
                }
                else -> if (!part()) break
            }
        }
        if (b.currentOffset == before) {
            m.drop()
            return false
        }
        m.done(E.SIMPLE_COMMAND)
        return true
    }

    /** `[ … ]`. */
    private fun test() {
        advance()
        while (!at(T.RIGHT_SQUARE)) {
            when {
                atRedirection() -> redirection()
                !part() -> break
            }
        }
        expect(T.RIGHT_SQUARE, "']'")
    }

    /** One token, or all of a quote or of an expansion. */
    private fun token() {
        if (!part() && !newline()) advance()
    }

    /** One word, with no node for its text. */
    @IgnorableReturnValue
    private fun word(): Boolean {
        if (!part()) return false
        rest()
        return true
    }

    private fun words() {
        while (true) {
            when {
                atRedirection() -> redirection()
                !part() -> break
            }
        }
    }
}
