// Imported from github.com/JetBrains/intellij-community at 07e76a69869d by tools/import_groovy.py (Apache 2.0, see groovy/THIRD_PARTY_LICENSE-intellij-community.txt). Do not edit.
// Copyright 2000-2018 JetBrains s.r.o. Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE file.
@file:JvmName("GroovyTokenSets")

package me.kevinlot.lite.groovy.upstream.parser

import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_BOOLEAN
import me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_BYTE
import me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_CHAR
import me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_DOUBLE
import me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_FLOAT
import me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_INT
import me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_LONG
import me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_SHORT
import me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_VOID

internal val primitiveTypes = TokenSet.create(
  KW_BOOLEAN,
  KW_BYTE,
  KW_CHAR,
  KW_DOUBLE,
  KW_FLOAT,
  KW_INT,
  KW_LONG,
  KW_SHORT,
  KW_VOID
)

