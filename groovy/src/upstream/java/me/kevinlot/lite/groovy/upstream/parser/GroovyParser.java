// Imported from github.com/JetBrains/intellij-community at 07e76a69869d by tools/import_groovy.py (Apache 2.0, see groovy/THIRD_PARTY_LICENSE-intellij-community.txt). Do not edit.
// Copyright 2000-2024 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package me.kevinlot.lite.groovy.upstream.parser;

import com.intellij.lang.PsiBuilder;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.Nullable;

import static me.kevinlot.lite.groovy.upstream.parser.GroovyGeneratedParserUtils.adapt_builder_;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.CODE_REFERENCE;

public class GroovyParser extends GroovyGeneratedParser {

  public boolean parseDeep() {
    return false;
  }

  //gsp directives, scriptlets and such
  protected boolean isExtendedSeparator(final @Nullable IElementType tokenType) {
    return false;
  }

  //gsp template statement, for example
  protected boolean parseExtendedStatement(PsiBuilder builder) {
    return false;
  }

  public void parseDocReference(PsiBuilder b) {
    b = adapt_builder_(CODE_REFERENCE, b, this, EXTENDS_SETS_);
    doc_reference(b, 0);
  }
}
