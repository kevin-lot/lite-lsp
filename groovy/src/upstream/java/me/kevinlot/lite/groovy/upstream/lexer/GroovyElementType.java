// Imported from github.com/JetBrains/intellij-community at 07e76a69869d by tools/import_groovy.py (Apache 2.0, see groovy/THIRD_PARTY_LICENSE-intellij-community.txt). Do not edit.
// Copyright 2000-2024 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.

package me.kevinlot.lite.groovy.upstream.lexer;

import com.intellij.lang.ASTNode;
import com.intellij.psi.PsiElement;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NonNls;
import org.jetbrains.annotations.NotNull;
import me.kevinlot.lite.groovy.GroovyLanguage;

/**
 * Main classdef for Groovy element types, such as lexems or AST nodes
 */
public class GroovyElementType extends IElementType {
  private final boolean myLeftBound;

  public GroovyElementType(@NonNls String debugName) {
    this(debugName, false);
  }

  public GroovyElementType(String debugName, boolean boundToLeft) {
    super(debugName, GroovyLanguage.INSTANCE);
    myLeftBound = boundToLeft;
  }

  @Override
  public boolean isLeftBound() {
    return myLeftBound;
  }

  public abstract static class PsiCreator extends GroovyElementType {
    protected PsiCreator(String debugName) {
      super(debugName);
    }

    public abstract @NotNull PsiElement createPsi(@NotNull ASTNode node);
  }
}
