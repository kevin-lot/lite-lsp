package me.kevinlot.lite.qml

import com.intellij.psi.PsiPolyVariantReference
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** File types and the lexer. */
@RunWith(JUnit4::class)
class QmlLexerTest : QmlTestCase() {
    @Test
    fun `type description file is told apart from a document`() {
        val types = myFixture.addFileToProject(
            "Told/plugins.qmltypes",
            "Module { Component { name: \"ToldItem\" } }",
        ) as QmlFile
        val document = myFixture.addFileToProject("Told/Square.qml", "Item {}") as QmlFile
        assertTrue(types.isTypeInfo)
        assertSame(QmlTypesFileType, types.fileType)
        assertFalse(document.isTypeInfo)
        assertSame(QmlFileType, document.fileType)
        assertEquals("Square", document.componentName)
        val reference = types.rootObject?.typeRef?.reference as PsiPolyVariantReference
        assertEmpty(reference.multiResolve(false).toList())
    }
}
