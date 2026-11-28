// Imported from github.com/JetBrains/intellij-community at 07e76a69869d by tools/import_groovy.py (Apache 2.0, see groovy/THIRD_PARTY_LICENSE-intellij-community.txt). Do not edit.
package me.kevinlot.lite.groovy.upstream

import com.intellij.DynamicBundle
import org.jetbrains.annotations.PropertyKey

/** Lite: the parser's messages, the keys of upstream's GroovyBundle it uses. */
object GroovyBundle {
    const val BUNDLE: String = "messages.LiteGroovyParserBundle"
    private val instance = DynamicBundle(GroovyBundle::class.java, BUNDLE)

    @JvmStatic
    fun message(@PropertyKey(resourceBundle = BUNDLE) key: String, vararg params: Any?): String = instance.getMessage(key, *params)
}
