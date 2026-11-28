// Imported from github.com/JetBrains/intellij-community at 07e76a69869d by tools/import_python.py (Apache 2.0, see python/THIRD_PARTY_LICENSE-intellij-community.txt). Do not edit.
package me.kevinlot.lite.python.upstream.psi;

import com.intellij.lang.ASTNode;
import com.intellij.psi.tree.IReparseableLeafElementType;
import org.jetbrains.annotations.NotNull;

public abstract class PyReparseableTokenType extends PyElementType implements IReparseableLeafElementType<ASTNode> {

  public PyReparseableTokenType(@NotNull String debugName) {
    super(debugName);
  }
}
