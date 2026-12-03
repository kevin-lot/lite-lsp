package me.kevinlot.lite.ktlint

import com.pinterest.ktlint.rule.engine.core.api.ElementType
import com.pinterest.ktlint.rule.engine.core.api.isWhiteSpaceWithNewline20
import org.jetbrains.kotlin.com.intellij.lang.ASTNode
import org.jetbrains.kotlin.psi.KtBinaryExpression

/**
 * An elvis over several lines is a jump: `?:` alone on its line, between its operands, all three at the indent of the
 * line the expression starts on (`a` / `?:` / `b`). What ktlint's indent and chain-wrapping rules say of it is replaced.
 */
internal object Elvis {
    fun isElvis(binary: KtBinaryExpression): Boolean = binary.operationToken == ElementType.ELVIS

    /** `?:` alone on its line. */
    fun isJump(binary: KtBinaryExpression): Boolean {
        if (!isElvis(binary)) return false
        val operator = binary.operationReference.node
        return operator.treePrev.isWhiteSpaceWithNewline20 && operator.treeNext.isWhiteSpaceWithNewline20
    }

    /** The innermost jump whose lines from its `?:` on hold [space], a white space of the tree. */
    fun jumpOf(space: ASTNode): KtBinaryExpression? {
        return generateSequence(space.psi.parent) { it.parent }
            .filterIsInstance<KtBinaryExpression>()
            .firstOrNull { isJump(it) && space.startOffset >= it.operationReference.node.treePrev.startOffset }
    }
}
