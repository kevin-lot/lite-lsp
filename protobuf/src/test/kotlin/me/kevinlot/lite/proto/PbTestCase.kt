package me.kevinlot.lite.proto

import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.core.TestFile

/** What the tests of the module share: how they read their files, resolve and parse. */
abstract class PbTestCase : BasePlatformTestCase() {
    protected val sample = """
        syntax = "proto2";
        package shapes;
        message Shape {
          optional group Corner = 1 { optional int32 x = 2; }
          oneof form { string name = 3; }
          map<string, int32> tags = 4;
          enum Kind { KIND_A = 0; }
        }
        service Shapes { rpc Get(Shape) returns (Shape); }
        """
        .trimIndent()

    protected val resolve
        get() = MarkedResolve(myFixture, parses = true, single = true)

    protected fun check(vararg files: TestFile) = resolve.check(*files)

    protected fun definitions(code: String): List<PbDefinition> {
        return PsiTreeUtil
            .findChildrenOfType(myFixture.configureByText("a.proto", code), PbDefinition::class.java)
            .toList()
    }

    protected fun referenceAt(code: String): PsiPolyVariantReference {
        val file = myFixture.configureByText("a.proto", code.replace("<ref>", ""))
        return generateSequence(file.findElementAt(code.indexOf("<ref>"))) { it.parent }
            .takeWhile { it !is PsiFile }
            .firstNotNullOf { it.reference } as PsiPolyVariantReference
    }
}
