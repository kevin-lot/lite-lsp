// Imported from github.com/JetBrains/intellij-community at 07e76a69869d by tools/import_groovy.py (Apache 2.0, see groovy/THIRD_PARTY_LICENSE-intellij-community.txt). Do not edit.
// Copyright 2000-2024 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package me.kevinlot.lite.groovy.upstream.parser;

import com.intellij.lang.ASTNode;
import com.intellij.lang.Language;
import com.intellij.openapi.project.Project;
import com.intellij.psi.tree.ICompositeElementType;
import com.intellij.psi.tree.IReparseableElementType;
import org.jetbrains.annotations.NotNull;
import me.kevinlot.lite.groovy.GroovyLanguage;
import com.intellij.psi.impl.source.tree.LazyParseableElement;

public abstract class GrCodeBlockElementType extends IReparseableElementType implements ICompositeElementType {

  private final boolean isInsideSwitch;

  protected GrCodeBlockElementType(String debugName, boolean isInsideSwitch) {
    super(debugName, GroovyLanguage.INSTANCE);
    this.isInsideSwitch = isInsideSwitch;
  }

  @Override
  public @NotNull ASTNode createCompositeNode() {
    return createNode(null);
  }

  @Override
  public @NotNull ASTNode createNode(final CharSequence text) {
    return new LazyParseableElement(this, text);
  }

  @Override
  public boolean isParsable(@NotNull CharSequence buffer, @NotNull Language fileLanguage, @NotNull Project project) {
    return GroovyParserUtils.isBlockParseable(buffer);
  }

  public boolean isInsideSwitch() {
    return isInsideSwitch;
  }
}
