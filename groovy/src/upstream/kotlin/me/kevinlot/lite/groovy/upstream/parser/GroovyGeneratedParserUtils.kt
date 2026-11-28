// Imported from github.com/JetBrains/intellij-community at 07e76a69869d by tools/import_groovy.py (Apache 2.0, see groovy/THIRD_PARTY_LICENSE-intellij-community.txt). Do not edit.
// Copyright 2000-2018 JetBrains s.r.o. Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE file.
package me.kevinlot.lite.groovy.upstream.parser

import com.intellij.lang.PsiBuilder
import com.intellij.lang.PsiParser
import com.intellij.lang.parser.GeneratedParserUtilBase
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet

object GroovyGeneratedParserUtils {

  @Suppress("FunctionName")
  @JvmStatic
  fun adapt_builder_(root: IElementType, builder: PsiBuilder, parser: PsiParser, extendsSets: Array<TokenSet>?): PsiBuilder {
    val adapted = GeneratedParserUtilBase.adapt_builder_(root, builder, parser, extendsSets)
    GeneratedParserUtilBase.ErrorState.get(adapted).braces = null
    return adapted
  }
}
