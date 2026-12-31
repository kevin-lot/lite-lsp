package me.kevinlot.lite.shell

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteLexer
import me.kevinlot.lite.shell.ShTokens as T

/**
 * Shell lexer (sh, bash, zsh). A word has one token for each part: `a"b$c"` is a word, a quote, a text, a variable and
 * a quote. The editor can restart where a command starts, outside all brackets.
 */
class ShLexer : LiteLexer() {
    private companion object {
        /** How far the lexer looks for the `))` or the `]=` that tells what a bracket is. */
        const val LOOKAHEAD = 2_000

        const val SPECIAL_PARAMETERS = "!#$*-?@"
        const val TIME = "time"

        val COMMANDS = setOf(Mode.BACKQUOTE, Mode.PARENS)
        val NUMBER = Regex("0[xX][0-9a-fA-F]+|0[0-7]*|[1-9][0-9]*(#[A-Za-z0-9]*)?")

        /** Another command follows them: `time { … }`. */
        val PREFIX_COMMANDS = setOf("coproc", TIME)
        val STARTS_COMMAND = TokenSet.create(T.CASE_END, T.CONNECTOR, T.SEPARATOR)

        fun isBlank(c: Char): Boolean {
            return c == ' ' || c == '\t' || c == '\r' || c == '\u000C'
        }

        fun isDigit(c: Char): Boolean {
            return c in '0'..'9'
        }

        fun isNamePart(c: Char): Boolean {
            return isNameStart(c) || isDigit(c)
        }

        fun isNameStart(c: Char): Boolean {
            return c == '_' || c in 'a'..'z' || c in 'A'..'Z'
        }

        fun isNumber(text: String): Boolean {
            return isDigit(text[0]) && NUMBER.matches(text)
        }
    }

    private val frames = ArrayDeque<Frame>()

    /** The heredocs of the line, whose bodies are not read yet. */
    private val heredocs = ArrayDeque<Heredoc>()
    private var inBackquotes = false

    /** The next word can be a keyword or name a command. */
    private var command = true

    /** The previous token is a part of the current word. */
    private var glued = false
    private var step = Step.NONE
    private var stripsTabs = false

    private val mode: Mode?
        get() {
            return frames
                .lastOrNull()
                ?.mode
        }

    override fun next(): IElementType {
        return when {
            step == Step.BODY -> heredocBody()
            step == Step.OPEN -> open()
            step == Step.MARKER && !atBlank() && ch() != '\n' -> marker()
            else -> when (mode) {
                Mode.ARITHMETIC,
                Mode.INDEX,
                Mode.LET,
                Mode.SQUARE -> arithmetic(frames.last())
                Mode.GLOB,
                Mode.REGEX -> pattern(frames.last())
                Mode.KEY -> key()
                Mode.PARAMETER -> parameter(frames.last())
                Mode.STRING -> string()
                null,
                Mode.ARRAY,
                Mode.BACKQUOTE,
                Mode.CASE,
                Mode.CONDITION,
                Mode.PARENS -> code()
            }
        }
    }

    override fun reset(initialState: Int) {
        frames.clear()
        heredocs.clear()
        inBackquotes = false
        command = true
        glued = false
        step = Step.NONE
        stripsTabs = false
    }

    override fun stateHere(): Int {
        return if (frames.isEmpty() && heredocs.isEmpty() && command && !glued && step == Step.NONE) 0 else 1
    }

    /** Whether the word before the position is `time`. */
    private fun afterTime(): Boolean {
        var i = pos
        while (i > 0 && isBlank(buf[i - 1])) i--
        return i >= TIME.length && matches(i - TIME.length, TIME)
    }

    /** `'…'` of `$'…'`, where `\'` does not close. */
    private fun ansiString(): IElementType {
        pos += 2
        while (pos < end && ch() != '\'') pos += charLength(pos)
        pos = minOf(pos + 1, end)
        return T.RAW_STRING
    }

    private fun arithmetic(frame: Frame): IElementType {
        val c = ch()
        val unquotedLet = frame.mode == Mode.LET && !frame.quoted
        val comment = c == '#' && isBlank(at(pos - 1))
        if (unquotedLet && (c in "\n;&|<>)" || comment) || frame.mode == Mode.INDEX && c == '}') {
            pop()
            glued = !unquotedLet
            return next()
        }
        if (c == '\n' || atBlank()) {
            while (atBlank() || (ch() == '\n' && pos < end && !unquotedLet)) pos += charLength(pos)
            return T.WHITE_SPACE
        }
        return when {
            c == '"' && frame.mode == Mode.LET -> {
                pos++
                frame.quoted = !frame.quoted
                if (frame.quoted) T.OPEN_QUOTE else T.CLOSE_QUOTE
            }
            c in "\"'`$" -> quoteOrExpansion()
            c in "()[]" -> arithmeticBracket(frame)
            isDigit(c) -> {
                skipWhile { isNamePart(it) || it == '#' || it == '.' }
                T.NUMBER
            }
            isNamePart(c) || c in "@.\\" || c > '\u007F' -> {
                while (pos < end && (isNamePart(ch()) || ch() in "@.\\" || ch() > '\u007F')) pos += charLength(pos)
                T.WORD
            }
            else -> operator(T.ARITHMETIC_OPERATORS)
        }
    }

    private fun arithmeticBracket(frame: Frame): IElementType {
        val c = ch()
        pos++
        return when {
            c == '(' -> {
                frame.parens++
                T.LEFT_PAREN
            }
            c == '[' -> {
                frame.squares++
                T.LEFT_SQUARE
            }
            c == ']' && frame.squares > 0 -> {
                frame.squares--
                T.RIGHT_SQUARE
            }
            c == ']' && frame.mode == Mode.INDEX -> {
                pop()
                T.RIGHT_SQUARE
            }
            c == ']' && frame.mode == Mode.SQUARE -> {
                pop()
                T.ARITH_SQUARE_RIGHT
            }
            c == ')' && frame.parens > 0 -> {
                frame.parens--
                T.RIGHT_PAREN
            }
            c == ')' && frame.mode == Mode.ARITHMETIC -> {
                pop()
                if (ch() == ')') {
                    pos++
                    T.ARITHMETIC_CLOSE
                } else {
                    T.RIGHT_PAREN
                }
            }
            c == ']' -> T.RIGHT_SQUARE
            else -> T.RIGHT_PAREN
        }
    }

    /** Whether the `((` at [from] is closed by a `))`: if not, it opens two subshells. */
    private fun arithmeticEnds(from: Int): Boolean {
        var depth = 2
        var i = from + 2
        val limit = minOf(end, i + LOOKAHEAD)
        while (i < limit) {
            when (buf[i]) {
                '(' -> depth++
                ')' -> if (--depth == 1) return at(i + 1) == ')'
            }
            i += charLength(i)
        }
        return true
    }

    /** At a blank, or at a `\` that joins two lines. */
    private fun atBlank(): Boolean {
        return pos < end && (isBlank(ch()) || (ch() == '\\' && ch(1) == '\n'))
    }

    private fun backquote(): IElementType {
        pos++
        if (!inBackquotes) {
            push(Mode.BACKQUOTE)
            inBackquotes = true
            return T.OPEN_BACKQUOTE
        }
        while (mode != Mode.BACKQUOTE) pop()
        inBackquotes = false
        pop()
        return T.CLOSE_BACKQUOTE
    }

    /** The current token is a part of a word: if it is the first, tells what the next word can be. */
    private fun beginWord() {
        if (glued) return
        glued = true
        when (step) {
            Step.FUNCTION_NAME -> {
                step = Step.NONE
                command = true
            }
            Step.LOOP_NAME -> step = Step.IN
            Step.TARGET -> step = Step.NONE
            else -> command = false
        }
    }

    /** The length of the character at [i], with the `\` before it. */
    private fun charLength(i: Int): Int {
        return if (buf[i] == '\\' && i + 1 < end) 2 else 1
    }

    /** The offset after the `[…]` at [i] of a pattern, or of the character that shows that it is not closed. */
    private fun classEnd(i: Int): Int {
        var j = i + 1
        if (at(j) == '^' || at(j) == '!') j++
        if (at(j) == ']') j++
        while (j < end && buf[j] != ']') {
            if (isBlank(buf[j]) || buf[j] in "\n\"'`$") return j
            j = if (matches(j, "[:")) namedClassEnd(j) else j + charLength(j)
        }
        return minOf(j + 1, end)
    }

    private fun closeParen(): IElementType {
        pos++
        val frame = frames.lastOrNull()
        when {
            frame?.mode == Mode.ARRAY && frame.parens > 0 -> {
                frame.parens--
                glued = true
            }
            mode == Mode.ARRAY || mode == Mode.PARENS -> pop()
            mode == Mode.CONDITION -> glued = false
            frame?.phase == Phase.PATTERN -> {
                frame.phase = Phase.BODY
                startCommand()
            }
            else -> {
                startCommand()
                // a `case` without its `esac` does not hide the end of the parentheses around it
                val open = frame?.outsideCase ?: -1
                if (open >= 0 && frames[open].mode == Mode.PARENS) repeat(frames.size - open) { pop() }
            }
        }
        return T.RIGHT_PAREN
    }

    private fun code(): IElementType {
        val c = ch()
        return when {
            c == '\n' && mode != Mode.CONDITION -> linefeed()
            c == '\n' || atBlank() -> {
                while (atBlank() || (ch() == '\n' && mode == Mode.CONDITION)) pos += charLength(pos)
                glued = false
                T.WHITE_SPACE
            }
            c == '#' && !glued -> {
                val type = if (pos == 0 && ch(1) == '!') T.SHEBANG else T.COMMENT
                skipComment()
                type
            }
            c == '`' && inBackquotes -> backquote()
            c in "\"'`$" -> {
                beginWord()
                quoteOrExpansion()
            }
            c == '(' -> openParen()
            c == ')' -> closeParen()
            c in ";&|<>" -> codeOperator()
            else -> word()
        }
    }

    private fun codeOperator(): IElementType {
        val type = operator(T.CODE_OPERATORS)
        if (type == T.PROCESS_OPEN) {
            beginWord()
            push(Mode.PARENS)
            return type
        }
        glued = false
        if (mode == Mode.CONDITION || mode == Mode.ARRAY) return type
        when (type) {
            T.HEREDOC_MARKER_TAG -> {
                step = Step.MARKER
                stripsTabs = pos - start == 3
            }
            T.REDIRECT -> step = Step.TARGET
            in STARTS_COMMAND -> startCommand()
        }
        if (type == T.CASE_END) frames.lastOrNull()?.takeIf { it.mode == Mode.CASE }?.phase = Phase.PATTERN
        return type
    }

    /** At a `$`. */
    private fun dollar(): IElementType {
        val c = ch(1)
        pos++
        return when {
            c == '(' || c == '{' -> {
                step = Step.OPEN
                T.DOLLAR
            }
            c == '[' -> {
                pos++
                push(Mode.SQUARE)
                T.ARITH_SQUARE_LEFT
            }
            isNameStart(c) -> {
                skipWhile(::isNamePart)
                T.VAR
            }
            isDigit(c) || (pos < end && c in SPECIAL_PARAMETERS) -> {
                pos++
                T.VAR
            }
            c == '\'' -> {
                pos--
                ansiString()
            }
            else -> T.DOLLAR
        }
    }

    /** Whether the `$` at [i] starts an expansion: if not, it is text. */
    private fun expands(i: Int): Boolean {
        if (at(i) != '$' || i + 1 >= end) return false
        val c = buf[i + 1]
        return isNamePart(c) || c in "([{" || c in SPECIAL_PARAMETERS
    }

    /** The lines up to the marker, then the marker. */
    private fun heredocBody(): IElementType {
        val heredoc = heredocs.first()
        val from = pos
        while (pos < end) {
            val line = pos
            if (heredoc.stripsTabs) skipWhile { it == '\t' }
            val marker = pos
            skipLine()
            if (pos - marker == heredoc.marker.length && matches(marker, heredoc.marker)) {
                pos = marker
                if (marker > from) return heredoc.body
                return heredocEnd(heredoc)
            }
            pos = minOf(maxOf(pos + 1, line + 1), end)
        }
        return heredoc.body
    }

    private fun heredocEnd(heredoc: Heredoc): IElementType {
        heredocs.removeFirst()
        startCommand()
        if (heredoc.marker.isEmpty()) return next()
        pos += heredoc.marker.length
        return T.HEREDOC_MARKER_END
    }

    /** Whether a `=` follows the `[…]` at [from]. */
    private fun indexAssigns(from: Int): Boolean {
        var depth = 0
        var quote: Char? = null
        var i = from
        val limit = minOf(end, i + LOOKAHEAD)
        while (i < limit) {
            val c = buf[i]
            when {
                c == quote -> quote = null
                quote != null -> Unit
                c == '\n' -> return false
                c == '"' || c == '\'' -> quote = c
                c == '[' -> depth++
                c == ']' -> if (--depth == 0) return at(i + 1) == '=' || matches(i + 1, "+=")
            }
            i += charLength(i)
        }
        return false
    }

    /** The key of `([key]=value)`. */
    private fun key(): IElementType {
        if (ch() == ']') {
            pos++
            pop()
            return T.RIGHT_SQUARE
        }
        if (ch() in "\"'`$") return quoteOrExpansion()
        while (pos < end && ch() !in "\"'`$]") pos += charLength(pos)
        return wordType(textSoFar())
    }

    private fun keyword(
        word: String,
        type: IElementType,
    ): IElementType {
        pos += word.length
        startCommand()
        when (word) {
            "case" -> {
                push(Mode.CASE, inWord = false)
                command = true
            }
            "esac" -> if (mode == Mode.CASE) pop()
            "eval" -> command = false
            "for",
            "select" -> {
                command = false
                step = Step.LOOP_NAME
            }
            "function" -> step = Step.FUNCTION_NAME
            "let" -> {
                command = false
                push(Mode.LET)
            }
        }
        return type
    }

    private fun linefeed(): IElementType {
        pos++
        glued = false
        if (mode == Mode.ARRAY || frames.lastOrNull()?.phase == Phase.SUBJECT) return T.LINEFEED
        command = true
        when {
            heredocs.isNotEmpty() -> step = Step.BODY
            step != Step.IN -> step = Step.NONE
        }
        return T.LINEFEED
    }

    /** The word after `<<`: a quote or a `\` in it makes the body literal. */
    private fun marker(): IElementType {
        val text = StringBuilder()
        var quote: Char? = null
        var raw = false
        while (pos < end && ch() != '\n' && (quote != null || (!isBlank(ch()) && ch() !in ";&|<>()`"))) {
            val c = ch()
            when {
                c == quote -> quote = null
                quote == null && (c == '"' || c == '\'') -> {
                    quote = c
                    raw = true
                }
                quote == null && c == '\\' && pos + 1 < end -> {
                    pos++
                    text.append(ch())
                    raw = true
                }
                else -> text.append(c)
            }
            pos++
        }
        step = Step.NONE
        if (pos == start) return next()
        heredocs += Heredoc(
            if (raw) T.HEREDOC_RAW else T.HEREDOC_CONTENT,
            text.toString(),
            stripsTabs,
        )
        return T.HEREDOC_MARKER_START
    }

    /** The offset after the `[:name:]` at [i], or after its `[:name` when it is not one. */
    private fun namedClassEnd(i: Int): Int {
        var j = i + 2
        while (j < end && isNameStart(buf[j])) j++
        return if (matches(j, ":]")) j + 2 else j
    }

    /** Whether ` name {` follows. */
    private fun namedGroup(): Boolean {
        var i = pos
        while (i < end && isBlank(buf[i])) i++
        val name = i
        while (i < end && isNamePart(buf[i])) i++
        if (i == name) return false
        while (i < end && isBlank(buf[i])) i++
        return at(i) == '{'
    }

    /** At the bracket after a `$`, or at the index after a name. */
    private fun open(): IElementType {
        val c = ch()
        pos++
        return when {
            c == '{' -> {
                push(Mode.PARAMETER)
                T.LEFT_CURLY
            }
            c == '[' -> {
                push(Mode.INDEX)
                T.LEFT_SQUARE
            }
            ch() == '(' && arithmeticEnds(pos - 1) -> {
                pos++
                push(Mode.ARITHMETIC)
                T.ARITHMETIC_OPEN
            }
            else -> {
                push(Mode.PARENS)
                T.LEFT_PAREN
            }
        }
    }

    private fun openParen(): IElementType {
        val frame = frames.lastOrNull()
        val inCase = frame?.phase == Phase.PATTERN
        val inBrackets = mode == Mode.CONDITION || mode == Mode.ARRAY || inCase
        val loop = step == Step.LOOP_NAME
        when {
            glued && at(pos - 1) in "?*+@!" -> {
                push(Mode.GLOB)
                return pattern(frames.last())
            }
            glued && at(pos - 1) == '=' -> push(Mode.ARRAY)
            inBrackets -> {
                if (frame?.mode == Mode.ARRAY) frame.parens++
                glued = false
            }
            glued && !command && !parenCloses() -> {
                // `*.log(N)` of zsh
                push(Mode.GLOB)
                return pattern(frames.last())
            }
            ch(1) == '(' && (loop || (command && !glued && arithmeticEnds(pos))) -> {
                pos += 2
                push(Mode.ARITHMETIC, inWord = false)
                return T.ARITHMETIC_OPEN
            }
            else -> push(Mode.PARENS, inWord = false)
        }
        pos++
        return T.LEFT_PAREN
    }

    /** Inside `${…}`: a prefix, a name, an operator, then its text. */
    private fun parameter(frame: Frame): IElementType {
        val c = ch()
        if (c == '}') {
            pos++
            pop()
            return T.RIGHT_CURLY
        }
        if (frame.phase == Phase.NAME) return parameterName(frame)
        if (frame.phase == Phase.OPERATOR) {
            if (c == '[') return open()
            frame.phase = Phase.TEXT
            if (c.toString() in T.PARAMETER_OPERATORS) {
                val type = operator(T.PARAMETER_OPERATORS)
                frame.operator = textSoFar()
                return type
            }
        }
        return parameterText(frame)
    }

    private fun parameterName(frame: Frame): IElementType {
        val c = ch()
        val prefix = (c == '#' || c == '!') && !frame.started && ch(1) != '}'
        return when {
            isNamePart(c) -> {
                frame.phase = Phase.OPERATOR
                skipWhile(::isNamePart)
                wordType(textSoFar())
            }
            prefix && (isNamePart(ch(1)) || ch(1) in SPECIAL_PARAMETERS || ch(1) in "({") || c in "^=~+" -> {
                pos++
                frame.started = true
                T.PARAM_SEPARATOR
            }
            c == '(' -> {
                skipWhile { it != ')' && it != '}' }
                if (ch() == ')') pos++
                T.WORD
            }
            c in "\"'`$" -> {
                frame.phase = Phase.OPERATOR
                quoteOrExpansion()
            }
            c in SPECIAL_PARAMETERS -> {
                frame.phase = Phase.OPERATOR
                pos++
                T.PARAM_SEPARATOR
            }
            else -> {
                frame.phase = Phase.TEXT
                parameterText(frame)
            }
        }
    }

    private fun parameterText(frame: Frame): IElementType {
        val operator = frame.operator
        val isPattern = operator.isNotEmpty() && operator[0] in "/#%^,"
        val divider = when (operator) {
            "/",
            "/#",
            "/%",
            "//" -> '/'
            ":" -> ':'
            else -> null
        }
        val c = ch()
        if (c == divider) {
            pos++
            if (c == '/') frame.operator = "#"
            return T.PARAM_SEPARATOR
        }
        // in `"${x:-it's}"`, the quote is text
        val quotes = isPattern || !frame.inString
        if (c == '"' || c == '`' || expands(pos)) return quoteOrExpansion()
        if (quotes && c == '\'' && rawStringCloses()) return rawString()
        if (quotes && c == '$' && ch(1) == '\'') return ansiString()
        pos += charLength(pos)
        while (pos < end && ch() !in "}\"`" && ch() != divider && !expands(pos)) {
            if (quotes && (ch() == '\'' || matches(pos, "$'"))) break
            pos += charLength(pos)
        }
        val text = textSoFar()
        return if (isPattern) T.WORD else wordType(text)
    }

    /** Whether the `(` at the position has nothing in it: `name()`. */
    private fun parenCloses(): Boolean {
        var i = pos + 1
        while (i < end && isBlank(buf[i])) i++
        return at(i) == ')'
    }

    /** The rest of `@(a|b)`, or a regular expression after `=~`: words, with their quotes and expansions. */
    private fun pattern(frame: Frame): IElementType {
        val regex = frame.mode == Mode.REGEX
        if (regex && !frame.started && atBlank()) {
            while (atBlank()) pos += charLength(pos)
            return T.WHITE_SPACE
        }
        frame.started = true
        while (pos < end) {
            val c = ch()
            val outside = frame.parens == 0 && regex
            if (c in "\"'`" || expands(pos) || c == '\n' || (outside && (atBlank() || c == ')'))) break
            when (c) {
                '(' -> frame.parens++
                ')' -> frame.parens--
            }
            pos = if (c == '[' && regex) classEnd(pos) else pos + charLength(pos)
            if (frame.parens == 0 && !regex) {
                pop()
                return T.WORD
            }
        }
        if (pos > start) return T.WORD
        if (ch() in "\"'`$") return quoteOrExpansion()
        pop()
        if (regex) glued = false
        return next()
    }

    private fun pop() {
        val frame = frames.removeLast()
        step = Step.NONE
        command = frame.command
        glued = true
        if (!frame.inWord) startCommand()
    }

    /** Opens a bracket. After one that is not [inWord], a keyword or a command can follow. */
    private fun push(
        mode: Mode,
        inWord: Boolean = true,
    ) {
        val parent = frames.lastOrNull()
        val inString = parent?.mode == Mode.STRING || (parent?.mode == Mode.PARAMETER && parent.inString)
        val outsideCase = if (mode == Mode.CASE) parent?.outsideCase ?: -1 else frames.size
        frames += Frame(
            command,
            inString,
            inWord,
            mode,
            outsideCase,
        )
        step = Step.NONE
        command = mode in COMMANDS
        glued = false
    }

    /** At a quote, a backquote or a `$`. */
    private fun quoteOrExpansion(): IElementType {
        return when (ch()) {
            '"' -> {
                pos++
                push(Mode.STRING)
                T.OPEN_QUOTE
            }
            '\'' -> rawString()
            '`' -> backquote()
            else -> dollar()
        }
    }

    /** To the end of the file when it is not closed. */
    private fun rawString(): IElementType {
        pos++
        skipWhile { it != '\'' }
        pos = minOf(pos + 1, end)
        return T.RAW_STRING
    }

    private fun rawStringCloses(): Boolean {
        var i = pos + 1
        while (i < end && buf[i] != '\n' && i - pos < LOOKAHEAD) {
            if (buf[i] == '\'') return true
            i++
        }
        return false
    }

    /** To the end of the line, or to the backquote that closes the command. */
    private fun skipComment() {
        while (pos < end && ch() != '\n' && !(inBackquotes && ch() == '`')) pos += if (matches(pos, "\\`")) 2 else 1
    }

    private fun startCommand() {
        command = true
        glued = false
        step = Step.NONE
    }

    private fun string(): IElementType {
        if (ch() == '"') {
            pos++
            pop()
            return T.CLOSE_QUOTE
        }
        if (ch() == '`' || expands(pos)) return quoteOrExpansion()
        while (pos < end && ch() != '"' && ch() != '`' && !expands(pos)) pos += charLength(pos)
        return T.STRING_CONTENT
    }

    /** The word [text] when it is a keyword or a bracket here. */
    private fun wholeWord(
        text: String,
        phase: Phase?,
    ): IElementType? {
        val isIn = text == "in" && (step == Step.IN || (phase == Phase.SUBJECT && !command))
        val starts = command && step == Step.NONE && (phase == null || phase == Phase.BODY)
        return when {
            isIn -> {
                if (phase == Phase.SUBJECT) frames.last().phase = Phase.PATTERN
                pos += text.length
                command = false
                step = Step.NONE
                T.kw(text)
            }
            mode == Mode.ARRAY -> null
            mode == Mode.CONDITION -> {
                if (text != "]]") return null
                pos += 2
                pop()
                T.RIGHT_DOUBLE_BRACKET
            }
            phase == Phase.PATTERN -> if (text == "esac") keyword(text, T.kw(text)) else null
            text == "do" && step == Step.IN -> keyword(text, T.kw(text))
            text == "]" -> {
                beginWord()
                pos++
                T.RIGHT_SQUARE
            }
            text == "}" && step == Step.NONE -> {
                pos++
                startCommand()
                T.RIGHT_CURLY
            }
            !starts || text == "in" -> null
            text == "!" -> {
                pos++
                T.BANG
            }
            text == "{" -> {
                pos++
                T.LEFT_CURLY
            }
            text == "[" -> {
                beginWord()
                pos++
                T.LEFT_SQUARE
            }
            text == "[[" -> {
                pos += 2
                push(Mode.CONDITION, inWord = false)
                T.LEFT_DOUBLE_BRACKET
            }
            text == "-p" && afterTime() -> {
                pos += text.length
                glued = true
                T.WORD
            }
            text in PREFIX_COMMANDS -> {
                pos += text.length
                glued = true
                if (text == "coproc" && namedGroup()) step = Step.FUNCTION_NAME
                T.WORD
            }
            else -> T.KEYWORDS[text]?.let { keyword(text, it) }
        }
    }

    private fun word(): IElementType {
        val phase = frames
            .lastOrNull()
            ?.phase
        val inPattern = phase == Phase.PATTERN
        val assign = if (ch() == '+') "+=" else "="
        if (!inPattern && matches(pos, assign)) {
            if (mode == Mode.CONDITION && !glued && matches(pos, "=~")) {
                pos += 2
                push(Mode.REGEX)
                return T.ARITHMETIC_OPERATOR
            }
            beginWord()
            pos += assign.length
            return T.ASSIGN
        }
        if (glued) return wordPart(inPattern)
        val stop = wordEnd(inPattern)
        if (stop == end || isBlank(buf[stop]) || buf[stop] in "\n;&|<>()\\" || (buf[stop] == '`' && inBackquotes)) {
            val text = buf
                .subSequence(pos, stop)
                .toString()
            wholeWord(text, phase)?.let { return it }
        }
        var nameEnd = pos
        if (isNameStart(ch())) while (nameEnd < end && isNamePart(buf[nameEnd])) nameEnd++
        val indexed = nameEnd < stop && buf[nameEnd] == '[' && nameEnd > pos && indexAssigns(nameEnd)
        val assigned = nameEnd == stop && nameEnd > pos && (at(stop) == '=' || matches(stop, "+="))
        if (!inPattern && step == Step.NONE && (indexed || assigned)) {
            // `A=1 B=2 name`: the name of the command comes after them
            pos = nameEnd
            glued = true
            if (indexed) step = Step.OPEN
            return T.WORD
        }
        if (mode == Mode.ARRAY && ch() == '[' && indexAssigns(pos)) {
            beginWord()
            pos++
            push(Mode.KEY)
            return T.LEFT_SQUARE
        }
        return wordPart(inPattern)
    }

    private fun wordEnd(inPattern: Boolean): Int {
        var i = pos
        while (i < end) {
            val c = buf[i]
            if (isBlank(c) || c in "\n;&|<>()\"'`$" || (c == '\\' && at(i + 1) == '\n')) break
            if (!inPattern && (c == '=' || matches(i, "+="))) break
            i += charLength(i)
        }
        return i
    }

    private fun wordPart(inPattern: Boolean): IElementType {
        pos = wordEnd(inPattern)
        val type = if (inPattern) T.WORD else wordType(textSoFar())
        // the number of `2>file` is not a word of the command
        if (type == T.NUMBER && !glued && (ch() == '<' || ch() == '>')) return type
        beginWord()
        return type
    }

    private fun wordType(text: String): IElementType {
        return if (isNumber(text)) T.NUMBER else T.WORD
    }

    /** What the lexer reads now, when it is not commands. */
    private enum class Mode {
        /** `(( … ))`. */
        ARITHMETIC,

        /** `NAME=( … )`. */
        ARRAY,
        BACKQUOTE,
        CASE,

        /** `[[ … ]]`. */
        CONDITION,

        /** `@( … )`. */
        GLOB,

        /** `NAME[ … ]`. */
        INDEX,

        /** `[ … ]=` in an array. */
        KEY,
        LET,

        /** `${ … }`. */
        PARAMETER,
        PARENS,

        /** After `=~`. */
        REGEX,

        /** `$[ … ]`. */
        SQUARE,
        STRING,
    }

    /** Where the lexer is in a `case` (`case SUBJECT in PATTERN) BODY ;;`) or in a `${NAME OPERATOR TEXT}`. */
    private enum class Phase {
        BODY,
        NAME,
        OPERATOR,
        PATTERN,
        SUBJECT,
        TEXT,
    }

    /** What the previous tokens say about the next one. */
    private enum class Step {
        /** The body of a heredoc starts. */
        BODY,
        FUNCTION_NAME,

        /** After the name of a loop. */
        IN,
        LOOP_NAME,

        /** The marker of a heredoc. */
        MARKER,
        NONE,

        /** The bracket of an expansion or of an index. */
        OPEN,

        /** The target of a redirection. */
        TARGET,
    }

    private data class Heredoc(
        val body: IElementType,
        val marker: String,
        val stripsTabs: Boolean,
    )

    /**
     * An open bracket, and what [command] is after it when it is a part of a word.
     * [outsideCase] is the index of the nearest frame that is not a `case`, this one included, or -1.
     */
    private class Frame(
        val command: Boolean,
        val inString: Boolean,
        val inWord: Boolean,
        val mode: Mode,
        val outsideCase: Int,
    ) {
        var operator = ""
        var parens = 0
        var phase: Phase? = when (mode) {
            Mode.CASE -> Phase.SUBJECT
            Mode.PARAMETER -> Phase.NAME
            else -> null
        }
        var quoted = false
        var squares = 0

        /** The prefix of the parameter is read, or the regular expression has started. */
        var started = false
    }
}
