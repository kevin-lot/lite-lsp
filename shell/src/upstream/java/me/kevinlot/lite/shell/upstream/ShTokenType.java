// Imported from github.com/JetBrains/intellij-community at 07e76a69869d by tools/import_shell.py (Apache 2.0, see shell/THIRD_PARTY_LICENSE-intellij-community.txt). Do not edit.
// Copyright 2000-2019 JetBrains s.r.o. Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE file.
package me.kevinlot.lite.shell.upstream;

import com.intellij.psi.tree.IElementType;
import me.kevinlot.lite.shell.ShLanguage;
import org.jetbrains.annotations.NonNls;
import org.jetbrains.annotations.NotNull;

public class ShTokenType extends IElementType {
  public ShTokenType(@NonNls @NotNull String debugName) {
    super(debugName, ShLanguage.INSTANCE);
  }
}
