// Imported from github.com/JetBrains/intellij-community at 07e76a69869d by tools/import_python.py (Apache 2.0, see python/THIRD_PARTY_LICENSE-intellij-community.txt). Do not edit.
package me.kevinlot.lite.python.upstream.parsing;

import com.intellij.lang.SyntaxTreeBuilder;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.psi.tree.IElementType;
import me.kevinlot.lite.python.upstream.psi.LanguageLevel;

public class PythonParser {
  protected static final Logger LOGGER = Logger.getInstance(PyParser.class.getName());
  protected LanguageLevel myLanguageLevel;

  public PythonParser() {myLanguageLevel = LanguageLevel.getDefault();}

  public void setLanguageLevel(LanguageLevel languageLevel) {
    myLanguageLevel = languageLevel;
  }

  public void parseRoot(IElementType root, SyntaxTreeBuilder builder) {
    final SyntaxTreeBuilder.Marker rootMarker = builder.mark();
    ParsingContext context = createParsingContext(builder, myLanguageLevel);
    StatementParsing statementParser = context.getStatementParser();
    builder.setTokenTypeRemapper(statementParser); // must be done before touching the caching lexer with eof() call.
    boolean lastAfterSemicolon = false;
    while (!builder.eof()) {
      context.pushScope(context.emptyParsingScope());
      if (lastAfterSemicolon) {
        statementParser.parseSimpleStatement();
      }
      else {
        statementParser.parseStatement();
      }
      lastAfterSemicolon = context.getScope().isAfterSemicolon();
      context.popScope();
    }
    rootMarker.done(root);
  }

  protected ParsingContext createParsingContext(SyntaxTreeBuilder builder, LanguageLevel languageLevel) {
    return new ParsingContext(builder, languageLevel);
  }
}
