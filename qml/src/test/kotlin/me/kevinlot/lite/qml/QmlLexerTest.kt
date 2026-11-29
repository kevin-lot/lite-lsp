package me.kevinlot.lite.qml

import com.intellij.psi.PsiPolyVariantReference

/** File types and the lexer. */
class QmlLexerTest : QmlTestCase() {
    fun `test type description file is told apart from a document`() {
        val types = myFixture.addFileToProject("Told/plugins.qmltypes", "Module { Component { name: \"ToldItem\" } }") as QmlFile
        val document = myFixture.addFileToProject("Told/Square.qml", "Item {}") as QmlFile
        assertTrue(types.isTypeInfo)
        assertSame(QmlTypesFileType, types.fileType)
        assertFalse(document.isTypeInfo)
        assertSame(QmlFileType, document.fileType)
        assertEquals("Square", document.componentName)
        assertEmpty(types.rootObject?.typeRef?.reference.let { it as PsiPolyVariantReference }.multiResolve(false).toList())
    }
}
