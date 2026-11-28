// Imported from github.com/JetBrains/intellij-community at 07e76a69869d by tools/import_groovy.py (Apache 2.0, see groovy/THIRD_PARTY_LICENSE-intellij-community.txt). Do not edit.
// Copyright 2000-2024 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package me.kevinlot.lite.groovy.upstream.lexer;

import com.intellij.lexer.FlexLexer;
import com.intellij.psi.tree.IElementType;
import com.intellij.psi.tree.TokenSet;
import com.intellij.util.containers.Stack;

import static com.intellij.util.ArrayUtil.indexOf;
import static me.kevinlot.lite.groovy.upstream.lexer.GroovyTokenTypes.mDEC;
import static me.kevinlot.lite.groovy.upstream.lexer.GroovyTokenTypes.mDOLLAR;
import static me.kevinlot.lite.groovy.upstream.lexer.GroovyTokenTypes.mDOLLAR_SLASH_REGEX_END;
import static me.kevinlot.lite.groovy.upstream.lexer.GroovyTokenTypes.mGSTRING_END;
import static me.kevinlot.lite.groovy.upstream.lexer.GroovyTokenTypes.mIDENT;
import static me.kevinlot.lite.groovy.upstream.lexer.GroovyTokenTypes.mINC;
import static me.kevinlot.lite.groovy.upstream.lexer.GroovyTokenTypes.mNUM_BIG_DECIMAL;
import static me.kevinlot.lite.groovy.upstream.lexer.GroovyTokenTypes.mNUM_BIG_INT;
import static me.kevinlot.lite.groovy.upstream.lexer.GroovyTokenTypes.mNUM_DOUBLE;
import static me.kevinlot.lite.groovy.upstream.lexer.GroovyTokenTypes.mNUM_FLOAT;
import static me.kevinlot.lite.groovy.upstream.lexer.GroovyTokenTypes.mNUM_INT;
import static me.kevinlot.lite.groovy.upstream.lexer.GroovyTokenTypes.mRBRACK;
import static me.kevinlot.lite.groovy.upstream.lexer.GroovyTokenTypes.mRCURLY;
import static me.kevinlot.lite.groovy.upstream.lexer.GroovyTokenTypes.mREGEX_END;
import static me.kevinlot.lite.groovy.upstream.lexer.GroovyTokenTypes.mRPAREN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyTokenSets.KEYWORDS;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyTokenSets.STRING_LITERALS;

public abstract class GroovyLexerBase implements FlexLexer {

  // Lite: keywords after which an expression starts
  private static final TokenSet EXPRESSION_STARTS = TokenSet.create(GroovyTokenTypes.kASSERT, GroovyTokenTypes.kCASE,
    GroovyTokenTypes.kDO, GroovyTokenTypes.kELSE, GroovyTokenTypes.kIN, GroovyTokenTypes.kRETURN, GroovyTokenTypes.kTHROW);

  // see groovy.g: allowRegexpLiteral()
  private static final TokenSet DIVISION_IS_EXPECTED_AFTER = TokenSet.orSet(TokenSet.andNot(KEYWORDS, EXPRESSION_STARTS), STRING_LITERALS, TokenSet.create(
    mINC, mDEC,
    mRPAREN, mRBRACK, mRCURLY,
    mGSTRING_END, mREGEX_END, mDOLLAR_SLASH_REGEX_END,
    mNUM_INT, mNUM_FLOAT, mNUM_DOUBLE, mNUM_BIG_INT, mNUM_BIG_DECIMAL,
    mIDENT,
    mDOLLAR
  ));

  public final Stack<Integer> stateStack = new Stack<>();

  protected void resetState() {
    stateStack.clear();
  }

  protected void yybeginstate(int... states) {
    assert states.length > 0;
    for (int state : states) {
      assert state != getInitialState();
      stateStack.push(state);
      yybegin(state);
    }
  }

  protected void yyendstate(int... states) {
    for (int state : states) {
      assert state != getInitialState();
      assert !stateStack.isEmpty() : stateStack;
      int previous = stateStack.pop();
      assert previous == state : "States does not match: previous=" + previous + ", expected=" + state;
    }
    yybegin(stateStack.isEmpty() ? getInitialState() : stateStack.peek());
  }

  protected IElementType storeToken(IElementType tokenType) {
    if (indexOf(getDivisionStates(), yystate()) != -1 && DIVISION_IS_EXPECTED_AFTER.contains(tokenType)) {
      yybeginstate(getDivisionExpectedState());
    }
    return tokenType;
  }

  protected abstract int getInitialState();

  protected abstract int[] getDivisionStates();

  protected abstract int getDivisionExpectedState();
}
