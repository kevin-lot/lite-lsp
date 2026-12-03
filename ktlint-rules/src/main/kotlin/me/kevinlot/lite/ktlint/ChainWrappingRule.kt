package me.kevinlot.lite.ktlint

import com.pinterest.ktlint.rule.engine.core.api.AutocorrectDecision
import com.pinterest.ktlint.rule.engine.core.api.ElementType
import com.pinterest.ktlint.rule.engine.core.api.Rule
import com.pinterest.ktlint.rule.engine.core.api.RuleAutocorrectApproveHandler
import com.pinterest.ktlint.rule.engine.core.api.RuleId
import com.pinterest.ktlint.rule.engine.core.api.editorconfig.EditorConfig
import com.pinterest.ktlint.rule.engine.core.api.editorconfig.MAX_LINE_LENGTH_PROPERTY
import com.pinterest.ktlint.rule.engine.core.api.editorconfig.MAX_LINE_LENGTH_PROPERTY_OFF
import com.pinterest.ktlint.rule.engine.core.api.ifAutocorrectAllowed
import com.pinterest.ktlint.rule.engine.core.api.isWhiteSpace20
import com.pinterest.ktlint.rule.engine.core.api.isWhiteSpaceWithNewline20
import com.pinterest.ktlint.rule.engine.core.api.remove
import com.pinterest.ktlint.rule.engine.core.api.upsertWhitespaceBeforeMe
import org.jetbrains.kotlin.com.intellij.lang.ASTNode
import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFunctionLiteral
import org.jetbrains.kotlin.psi.KtImportDirective
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtPackageDirective
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtStringTemplateEntry
import org.jetbrains.kotlin.psi.KtStringTemplateExpression

/**
 * A chain (`a.b().c`, `?.` included) is on one line when it fits in the line length; otherwise every `.` / `?.` starts a
 * line, from the first one after the root on (`file` / `.containingDirectory` / `?.files`), and after a multi-line
 * argument or lambda too (`}` / `.map { … }`). Only the last link may run over several lines (`.forEach { x ->` / … /
 * `}`). A package-qualified name (`com.intellij.psi.PsiManager`) is one root, a multi-line string (`"""…"""`) too.
 * Wrapped when it does not fit, joined when it does. In a wrapped chain, a lambda of a single one-line statement is on the
 * line of its link when it fits there (`.filter { it > 0 }`). The root's own lambda too, first (`guarded { a.b() }` /
 * `.ifEmpty { c }`).
 */
class ChainWrappingRule :
    Rule(
        ruleId = RuleId("lite:chain-wrapping"),
        about = LITE,
        usesEditorConfigProperties = setOf(MAX_LINE_LENGTH_PROPERTY),
        visitorModifiers = RUN_AFTER,
    ),
    RuleAutocorrectApproveHandler {
    private var maxLineLength = MAX_LINE_LENGTH_PROPERTY_OFF

    override fun beforeFirstNode(editorConfig: EditorConfig) {
        maxLineLength = editorConfig[MAX_LINE_LENGTH_PROPERTY]
    }

    // after the children: a chain inside a lambda of this one is settled first
    override fun afterVisitChildNodes(
        node: ASTNode,
        emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
    ) {
        val chain = node.psi as? KtQualifiedExpression ?: return
        val parent = chain.parent as? KtQualifiedExpression
        if (parent?.receiverExpression == chain) return
        // a name of an `import` or a `package`, or an expression inside a string: left as written
        if (PsiTreeUtil.getParentOfType(
                chain,
                KtImportDirective::class.java,
                KtPackageDirective::class.java,
                KtStringTemplateEntry::class.java,
            ) !=
            null
        ) {
            return
        }
        val (root, links) = links(chain)
        if (links.isEmpty()) return
        val operators = links.map { it.operationTokenNode }
        val text = node.psi.containingFile.text
        val rootLiteral = foldableCall(root as? KtCallExpression)
        if (rootLiteral != null && fitsFoldedRoot(text, root)) {
            // the chain is settled on the next run, from its folded root
            emit(rootLiteral.textOffset, FOLD_ROOT, true).ifAutocorrectAllowed { fold(rootLiteral) }
            return
        }
        val rootEnd = root.textRange.endOffset
        val rootLines = root !is KtStringTemplateExpression && root.text.contains('\n')
        val wrapped = operators.all { it.treePrev.isWhiteSpaceWithNewline20 }
        if (!rootLines && !wrapped && isOneLine(text, rootEnd, operators)) return
        if (!rootLines && joinable(text, rootEnd, links)) {
            emit(operators.first().startOffset, JOIN, true).ifAutocorrectAllowed {
                links.mapNotNull(::foldable).forEach(::fold)
                operators.forEach { if (it.treePrev.isWhiteSpace20) it.treePrev.remove() }
            }
            return
        }
        val indent = lineIndent(text, chain.textRange.startOffset) + "    "
        if (wrapped) return foldLambdas(text, indent, links, emit)
        emit(operators.first().startOffset, WRAP, true).ifAutocorrectAllowed {
            val folds = links.filter { fitsFolded(text, indent, it, it == links.last()) }.mapNotNull(::foldable)
            operators.filterNot { it.treePrev.isWhiteSpaceWithNewline20 }.forEach { it.upsertWhitespaceBeforeMe("\n$indent") }
            folds.forEach(::fold)
        }
    }

    /** In a wrapped chain, a lambda over several lines that would fit on the line of its link is folded there. */
    private fun foldLambdas(
        text: String,
        indent: String,
        links: List<KtQualifiedExpression>,
        emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
    ) {
        links.filter { fitsFolded(text, indent, it, it == links.last()) }.forEach { link ->
            val literal = foldable(link) ?: return@forEach
            emit(literal.textOffset, FOLD, true).ifAutocorrectAllowed { fold(literal) }
        }
    }

    /** [link] has a lambda to fold, and would fit on a line of its own, at [indent]. */
    private fun fitsFolded(
        text: String,
        indent: String,
        link: KtQualifiedExpression,
        last: Boolean,
    ): Boolean {
        if (foldable(link) == null) return false
        val line = indent + oneLine(link)
        if (line.contains('\n')) return false
        val end = link.textRange.endOffset
        return fits(line.length + if (last) lineEnd(text, end) - end else 0)
    }

    /** [root], a call of a lambda to fold, would fit on its line with the lambda folded. */
    private fun fitsFoldedRoot(
        text: String,
        root: KtExpression,
    ): Boolean {
        val start = root.textRange.startOffset
        val end = root.textRange.endOffset
        val folded = folded(root.text, foldableCall(root as? KtCallExpression))
        if (folded.contains('\n')) return false
        return fits(start - lineStart(text, start) + folded.length + lineEnd(text, end) - end)
    }

    /** The lambda ending [link], over several lines, of a single one-line statement and no comment: its function literal. */
    private fun foldable(link: KtQualifiedExpression): KtFunctionLiteral? = foldableCall(link.selectorExpression as? KtCallExpression)

    /** The lambda ending [call], over several lines, of a single one-line statement and no comment: its function literal. */
    private fun foldableCall(call: KtCallExpression?): KtFunctionLiteral? {
        if (call == null) return null
        val literal = call.lambdaArguments.lastOrNull()?.getLambdaExpression()?.functionLiteral ?: return null
        if (!literal.text.contains('\n') || PsiTreeUtil.findChildOfType(literal, PsiComment::class.java) != null) return null
        val statement = literal.bodyExpression?.statements?.singleOrNull() ?: return null
        if (statement.text.contains('\n')) return null
        return literal
    }

    /** `.filter {` / `it > 0` / `}` → `.filter { it > 0 }`, as text. */
    private fun oneLine(link: KtQualifiedExpression): String {
        return link.operationTokenNode.text + folded(link.selectorExpression?.text.orEmpty(), foldable(link))
    }

    /** [text], which holds [literal], with the lambda on one line. */
    private fun folded(
        text: String,
        literal: KtFunctionLiteral?,
    ): String {
        if (literal == null) return text
        val parameters = literal.valueParameterList?.let { it.text + " -> " }.orEmpty()
        val statement = literal.bodyExpression?.statements?.single()?.text
        return text.replace(literal.text, "{ $parameters$statement }")
    }

    /** The spaces of a lambda on one line. */
    private fun fold(literal: KtFunctionLiteral) {
        literal.node.getChildren(null).filter { it.isWhiteSpace20 }.forEach { it.treeNext.upsertWhitespaceBeforeMe(" ") }
        val block = literal.bodyExpression?.node ?: return
        listOfNotNull(block.firstChildNode, block.lastChildNode).filter { it.isWhiteSpace20 }.forEach { it.remove() }
    }

    /** The root and the links after it, in order; the links of a package-qualified name belong to the root. */
    private fun links(chain: KtQualifiedExpression): Pair<KtExpression, List<KtQualifiedExpression>> {
        val all = generateSequence(chain) { it.receiverExpression as? KtQualifiedExpression }.toList().reversed()
        val first = all.first().receiverExpression
        val packageEnd = packageEnd(first, all)
        if (packageEnd < 0) return first to all
        return all[packageEnd] to all.drop(packageEnd + 1)
    }

    /** The link that ends a package-qualified name (`com.intellij.psi.PsiManager`), or -1. */
    private fun packageEnd(
        first: KtExpression,
        all: List<KtQualifiedExpression>,
    ): Int {
        if (!isPackagePart(first)) return -1
        val end = all.indexOfFirst { !isPackagePart(it.selectorExpression) }
        if (end < 1) return -1
        val name = (all[end].selectorExpression as? KtCallExpression)?.calleeExpression ?: all[end].selectorExpression
        if (name !is KtNameReferenceExpression || !name.getReferencedName().first().isUpperCase()) return -1
        return end
    }

    private fun isPackagePart(expression: KtExpression?): Boolean {
        return expression is KtNameReferenceExpression && expression.getReferencedName().first().isLowerCase()
    }

    /** Every operator on the line where the root ends, and that line within the length. */
    private fun isOneLine(
        text: String,
        rootEnd: Int,
        operators: List<ASTNode>,
    ): Boolean {
        if (text.substring(rootEnd, operators.last().startOffset).contains('\n')) return false
        return fits(lineEnd(text, rootEnd) - lineStart(text, rootEnd))
    }

    /** The chain would fit on the line where its root ends: no comment, no link but the last over several lines. */
    private fun joinable(
        text: String,
        rootEnd: Int,
        links: List<KtQualifiedExpression>,
    ): Boolean {
        if (links.any { PsiTreeUtil.getChildOfType(it, PsiComment::class.java) != null }) return false
        // ktlint may have opened a lambda of a link over several lines, the line being too long: folded back
        val pieces = links.map(::oneLine)
        if (pieces.dropLast(1).any { it.contains('\n') }) return false
        val last = pieces.last()
        val end = links.last().textRange.endOffset
        val after = if (last.contains('\n')) "" else text.substring(end, lineEnd(text, end))
        val joined = text.substring(lineStart(text, rootEnd), rootEnd) + pieces.joinToString("").substringBefore('\n') + after
        return fits(joined.length)
    }

    private fun fits(length: Int): Boolean = maxLineLength == MAX_LINE_LENGTH_PROPERTY_OFF || length <= maxLineLength

    private fun lineStart(
        text: String,
        offset: Int,
    ): Int = text.lastIndexOf('\n', offset - 1) + 1

    private fun lineEnd(
        text: String,
        offset: Int,
    ): Int = text.indexOf('\n', offset).let { if (it < 0) text.length else it }

    private fun lineIndent(
        text: String,
        offset: Int,
    ): String = text.substring(lineStart(text, offset)).takeWhile { it == ' ' || it == '\t' }

    private companion object {
        const val WRAP = "Chain does not fit on one line: every `.` starts a line, from the first one after the root"
        const val JOIN = "Chain fits on one line: join it"
        const val FOLD = "Lambda of a single statement fits on the line of its link: fold it"
        const val FOLD_ROOT = "Lambda of a single statement fits on the line of the root of the chain: fold it"
        val RUN_AFTER =
            setOf(
                "lite:standard-argument-list-wrapping",
                "standard:binary-expression-wrapping",
                "standard:expression-operand-wrapping",
                "standard:max-line-length",
                "standard:wrapping",
            )
                .map {
                    VisitorModifier.RunAfterRule(
                        RuleId(it),
                        VisitorModifier.RunAfterRule.Mode.REGARDLESS_WHETHER_RUN_AFTER_RULE_IS_LOADED_OR_DISABLED,
                    )
                }
                .toSet()
    }
}
