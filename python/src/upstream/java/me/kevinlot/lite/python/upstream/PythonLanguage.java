// Imported from github.com/JetBrains/intellij-community at 07e76a69869d by tools/import_python.py (Apache 2.0, see python/THIRD_PARTY_LICENSE-intellij-community.txt). Do not edit.
// Copyright 2000-2021 JetBrains s.r.o. Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE file.
package me.kevinlot.lite.python.upstream;

import com.intellij.lang.Language;


public final class PythonLanguage extends Language {

  public static final PythonLanguage INSTANCE = new PythonLanguage();

  public static PythonLanguage getInstance() {
    return INSTANCE;
  }

  private PythonLanguage() {
    super("LitePython");
  }

  @Override
  public boolean isCaseSensitive() {
    return true; // http://jetbrains-feed.appspot.com/message/372001
  }
}
