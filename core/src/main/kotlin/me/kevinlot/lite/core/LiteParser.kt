package me.kevinlot.lite.core

import com.intellij.lang.ASTNode
import com.intellij.lang.PsiBuilder
import com.intellij.lang.PsiParser
import com.intellij.lang.impl.PsiBuilderImpl
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import java.util.TreeMap

/**
 * What the hand-written parsers share, so that a language only writes [file] and its constructs. A `step` is a raw
 * token after the current one. The [brackets] give the opening bracket of each closing one.
 */
abstract class LiteParser(
    protected val brackets: Map<IElementType, IElementType> = emptyMap(),
    private val comments: TokenSet = TokenSet.EMPTY,
    private val lineJoin: IElementType? = null,
    private val maxDepth: Int = 200,
    private val name: IElementType? = null,
    private val softKeyword: IElementType? = null,
) : PsiParser {
    private companion object {
        /** The most links of a chain such as `a.b.c`: the builder reads all of them again for each new one. */
        const val MAX_LINKS = 1_000
    }

    protected lateinit var b: PsiBuilder

    /**
     * For each open bracket that closes, the index of its end. One pass, so that a lookahead can skip a group at no
     * cost.
     */
    private var closings: Map<Int, Int> = emptyMap()

    protected var depth = 0

    /** The nodes that [finish] ended, for each token where they start. */
    private val links = TreeMap<Int, Int>()

    /** Reads all the tokens of the file. */
    protected abstract fun file()

    final override fun parse(
        root: IElementType,
        builder: PsiBuilder,
    ): ASTNode {
        b = builder
        links.clear()
        closings = if (brackets.isEmpty()) emptyMap() else matchBrackets()
        val m = b.mark()
        file()
        m.done(root)
        return b.treeBuilt
    }

    protected fun advance() {
        b.advanceLexer()
    }

    /** The step of the significant token after [step]. */
    protected fun after(step: Int): Int {
        var next = step + 1
        while (isTrivia(next)) next++
        return next
    }

    /**
     * The significant tokens from lookahead [from], [limit] at most. The scan is linear, a loop on [la] is quadratic.
     */
    protected inline fun ahead(
        from: Int,
        limit: Int,
        action: (index: Int, type: IElementType) -> Unit,
    ) {
        b.tokenType // skips the trivia: the raw step 0 is then the current token
        var step = 0
        var index = 0
        while (index < from + limit) {
            val type = b.rawLookup(step) ?: return
            if (isTrivia(step++)) continue
            if (index >= from) action(index, type)
            index++
        }
    }

    protected fun at(type: IElementType): Boolean {
        return b.tokenType == type
    }

    protected fun atAny(types: TokenSet): Boolean {
        return b
            .tokenType
            .let { it != null && it in types }
    }

    /** Runs [parse], and takes back all that it read when it gave an error. Returns whether it read the code. */
    @IgnorableReturnValue
    protected fun attempt(parse: () -> Unit): Boolean {
        val m = b.mark()
        parse()
        if ((b as PsiBuilderImpl).hasErrorsAfter(m)) {
            rollback(m)
            return false
        }
        m.drop()
        return true
    }

    /** At the name [word], a keyword only at some places: [soft] makes it one. */
    protected fun atWord(word: String): Boolean {
        return b.tokenType == name && b.tokenText == word
    }

    protected fun atWord(words: Set<String>): Boolean {
        return b.tokenType == name && b.tokenText in words
    }

    /** Whether a line break comes just before the token at [step]. */
    protected fun breaksBefore(step: Int): Boolean {
        return generateSequence(step - 1) { it - 1 }
            .takeWhile(::isTrivia)
            .any(::breaksLine)
    }

    /**
     * Whether the raw token at [step] is trivia with a line break. The token `lineJoin` (`\` at the end of a line)
     * hides its own.
     */
    protected fun breaksLine(step: Int): Boolean {
        if (!isTrivia(step) || b.rawLookup(step) == lineJoin) return false
        val text = b.originalText
        return (b.rawTokenTypeStart(step) until b.rawTokenTypeStart(step + 1)).any { text[it] == '\n' }
    }

    /** The step of the bracket that closes the one at [step], or null when nothing closes it. */
    protected fun closing(step: Int): Int? {
        val current = b.rawTokenIndex()
        return closings[current + step]?.minus(current)
    }

    /** Items up to [close], with a [comma] between them. */
    protected inline fun commaSeparated(
        close: IElementType,
        comma: IElementType,
        item: () -> Unit,
    ) {
        while (!at(close) && !b.eof()) {
            item()
            if (!eat(comma)) break
        }
    }

    /** Runs [parse] one level deeper. */
    protected inline fun deeper(parse: () -> Unit) {
        depth++
        try {
            parse()
        } finally {
            depth--
        }
    }

    @IgnorableReturnValue
    protected open fun eat(type: IElementType): Boolean {
        if (b.tokenType != type) return false
        advance()
        return true
    }

    @IgnorableReturnValue
    protected fun eatWord(word: String): Boolean {
        if (!atWord(word)) return false
        soft()
        return true
    }

    @IgnorableReturnValue
    protected fun expect(
        type: IElementType,
        what: String,
    ): Boolean {
        if (eat(type)) return true
        b.error("$what expected")
        return false
    }

    /** Ends the node at [m], and gives the start of a node around it. Past the limit of links, the node goes on. */
    protected open fun finish(
        m: PsiBuilder.Marker,
        type: IElementType,
    ): PsiBuilder.Marker {
        val count = links.getOrDefault(m.startIndex, 0)
        if (count == MAX_LINKS) return m
        links[m.startIndex] = count + 1
        m.done(type)
        return m.precede()
    }

    /** The step of the current token. */
    protected fun here(): Int {
        b.tokenType // skips the trivia
        return 0
    }

    protected fun isIn(
        step: Int,
        types: TokenSet,
    ): Boolean {
        return b
            .rawLookup(step)
            .let { it != null && it in types }
    }

    /** Whether the raw token at [step] is white space or a comment. */
    protected fun isTrivia(step: Int): Boolean {
        val type = b.rawLookup(step) ?: return false
        return type == TokenType.WHITE_SPACE || type in comments
    }

    protected fun isWord(
        step: Int,
        word: String,
    ): Boolean {
        return b.rawLookup(step) == name && rawText(step) == word
    }

    protected fun la(n: Int): IElementType? {
        return b.lookAhead(n)
    }

    protected fun laText(n: Int): String? {
        return stepOf(n)?.let(::rawText)
    }

    /** One token in a node of its own. */
    protected fun leaf(type: IElementType) {
        val m = b.mark()
        advance()
        m.done(type)
    }

    /** Whether the [n]th token after the current one is the last of its line. */
    protected fun lineEndsAfter(n: Int): Boolean {
        val step = stepOf(n) ?: return true
        val next = generateSequence(step + 1) { it + 1 }.first { !isTrivia(it) || breaksLine(it) }
        return b.rawLookup(next) == null || breaksLine(next)
    }

    protected fun mark(): PsiBuilder.Marker {
        return b.mark()
    }

    /**
     * Bounds the recursion: past the limit of nested constructs (`((((…`), the token is an error, not a stack overflow.
     */
    protected inline fun nested(parse: () -> Unit) {
        if (!tooDeep()) deeper(parse)
    }

    /**
     * As [nested], but past the limit the token stays for the next statement: the construct must have read a token
     * before.
     */
    protected inline fun nestedContent(parse: () -> Unit) {
        if (!tooDeep(skips = false)) deeper(parse)
    }

    /** A line break between the previous significant token and the current one. */
    protected fun onNewLine(): Boolean {
        b.tokenType
        var step = -1
        while (isTrivia(step)) {
            if (breaksLine(step)) return true
            step--
        }
        return false
    }

    protected fun rawText(step: Int): String {
        val from = b.rawTokenTypeStart(step)
        val to = b.rawTokenTypeStart(step + 1)
        return b
            .originalText
            .subSequence(from, to)
            .toString()
    }

    /** Runs [item] until [stop]. An item that reads nothing is an error on its token, so the loop always ends. */
    protected inline fun repeated(
        stop: () -> Boolean,
        problem: String? = null,
        item: () -> Unit,
    ) {
        while (!stop() && !b.eof()) {
            val before = b.currentOffset
            item()
            if (b.currentOffset == before) {
                b.error(problem ?: "Unexpected '${b.tokenText}'")
                advance()
            }
        }
    }

    /** Goes back to [m], and forgets the links after it: the parser reads them again. */
    protected fun rollback(m: PsiBuilder.Marker) {
        val start = m.startIndex
        m.rollbackTo()
        links
            .tailMap(start)
            .clear()
    }

    /** Reads the tokens before the one of raw [index], with the error [problem] when there are some. */
    protected fun skipToIndex(
        index: Int,
        problem: String? = null,
    ) {
        if (here() + b.rawTokenIndex() >= index) return
        problem?.let(b::error)
        while (here() + b.rawTokenIndex() < index) advance()
    }

    /** Reads the current name as the keyword it is at this place. */
    protected fun soft(type: IElementType? = softKeyword) {
        b.tokenType // skips the trivia: the remap must hit the token itself
        type?.let(b::remapCurrentTokenAndRestoreOnRollback)
        advance()
    }

    /** The raw step of the [n]th significant token after the current one. */
    protected fun stepOf(n: Int): Int? {
        b.tokenType
        var step = 0
        var left = n
        while (b.rawLookup(step) != null) {
            if (!isTrivia(step) && left-- == 0) return step
            step++
        }
        return null
    }

    protected fun tooDeep(skips: Boolean = true): Boolean {
        if (depth < maxDepth) return false
        b.error("too deeply nested")
        if (skips) advance()
        return true
    }

    private fun matchBrackets(): Map<Int, Int> {
        val found = HashMap<Int, Int>()
        val open = brackets
            .values
            .associateWith { ArrayDeque<Int>() }
        var index = 0
        while (true) {
            val type = b.rawLookup(index) ?: return found
            open[type]?.addLast(index)
            val start = brackets[type]
                ?.let(open::get)
                ?.removeLastOrNull()
            if (start != null) {
                found[start] = index
                // a bracket opened after the start does not close
                open
                    .values
                    .forEach { starts -> while (starts.isNotEmpty() && starts.last() > start) starts.removeLast() }
            }
            index++
        }
    }
}
