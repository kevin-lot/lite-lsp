// Imported from github.com/JetBrains/intellij-community at 07e76a69869d by tools/import_python.py (Apache 2.0, see python/THIRD_PARTY_LICENSE-intellij-community.txt). Do not edit.
package me.kevinlot.lite.python.upstream.lexer;

import com.intellij.lexer.FlexLexer;

public interface FlexLexerEx extends FlexLexer {

  CharSequence yytext();

  int yylength();

  void yypushback(int number);
}
