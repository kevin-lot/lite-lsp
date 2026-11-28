// Imported from github.com/JetBrains/intellij-community at 07e76a69869d by tools/import_groovy.py (Apache 2.0, see groovy/THIRD_PARTY_LICENSE-intellij-community.txt). Do not edit.
// Copyright 2000-2024 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package me.kevinlot.lite.groovy.upstream.parser;

import org.jetbrains.annotations.NotNull;

public class GrBlockElementType extends GrCodeBlockElementType {

  public GrBlockElementType(String debugName) {
    this(debugName, false);
  }

  public GrBlockElementType(String name, boolean isInsideSwitch) {
    super(name, isInsideSwitch);
  }

}
