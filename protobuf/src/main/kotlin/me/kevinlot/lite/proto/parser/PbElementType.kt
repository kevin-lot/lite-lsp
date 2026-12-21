package me.kevinlot.lite.proto.parser

import com.intellij.psi.tree.IElementType
import me.kevinlot.lite.proto.PbLanguage

/** Element types of the imported grammar (generated holder: PbTypes). */
class PbElementType(
    debugName: String,
) : IElementType(
    debugName,
    PbLanguage,
)
