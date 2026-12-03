package me.kevinlot.lite.formats

import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlAttributeValue
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.formats.config.DescriptorClassReference
import me.kevinlot.lite.formats.config.PluginDescriptors

/** IntelliJ plugin descriptors: Ctrl/Cmd+Click to the classes and descriptors they name. */
class PluginDescriptorsTest : FmtTestCase() {
    private val resolve get() = MarkedResolve(myFixture)

    private val foo = "src/me/x/Foo.java" to "package me.x;\npublic class <def>Foo {}\nclass Second {}"

    private fun descriptor(body: String) = "META-INF/plugin.xml" to "<idea-plugin>\n$body\n</idea-plugin>"

    fun `test a class written in full`() {
        resolve.check(foo, descriptor("<extensions><x implementationClass=\"me.x.<ref>Foo\"/></extensions>"))
    }

    fun `test a click on its package leads to the class too`() = resolve.check(
        foo,
        descriptor("<applicationListeners><listener class=\"<ref>me.x.Foo\" topic=\"me.x.Foo\"/></applicationListeners>"),
    )

    fun `test a second class of a file`() = resolve.check(
        "src/me/x/Foo.java" to "package me.x;\npublic class Foo {}\nclass <def>Second {}",
        descriptor("<extensions><x implementation=\"me.x.<ref>Second\"/></extensions>"),
    )

    fun `test a nested class`() = resolve.check(
        "src/me/x/Outer.java" to "package me.x;\npublic class Outer { public static class <def>Inner {} }",
        descriptor("<extensions><x implementationClass=\"me.x.Outer\$<ref>Inner\"/></extensions>"),
    )

    fun `test a class of another package has no target`() {
        resolve.none(foo, descriptor("<extensions><x implementationClass=\"me.y.<ref>Foo\"/></extensions>"))
    }

    fun `test a platform class has no target and no error`() {
        val text = "<idea-plugin><projectListeners><listener topic=\"com.intellij.openapi.<ref>Unknown\"/></projectListeners></idea-plugin>"
        resolve.none("META-INF/plugin.xml" to text)
        myFixture.checkHighlighting()
    }

    fun `test plain words and plugin ids are not classes`() {
        resolve.noReference(descriptor("<extensions><x language=\"<ref>JSON\" id=\"me.kevinlot.lite\"/></extensions>"))
    }

    /** The Java plugin links a full name to a Java class in any XML file itself: none of the links is Lite's here. */
    fun `test an xml file that is no descriptor has no links of Lite`() {
        myFixture.addFileToProject("src/me/x/Foo.java", "package me.x;\npublic class Foo {}")
        val file = myFixture.addFileToProject("conf/beans.xml", "<beans><bean implementation=\"me.x.Foo\"/></beans>")
        val value = PsiTreeUtil.findChildOfType(file, XmlAttributeValue::class.java)!!
        assertEmpty(value.references.filterIsInstance<DescriptorClassReference>())
    }

    fun `test an include from the root of the resources`() = resolve.toFile(
        "resources/META-INF/lite-rust.xml",
        "resources/META-INF/lite-rust.xml" to "<idea-plugin/>",
        descriptor(
            "<xi:include xmlns:xi=\"http://www.w3.org/2001/XInclude\" href=\"/META-INF/<ref>lite-rust.xml\" " +
                "xpointer=\"xpointer(/idea-plugin/*)\"/>",
        ),
    )

    fun `test an optional dependency's config file`() = resolve.toFile(
        "terminal/META-INF/lite-terminal.xml",
        "terminal/META-INF/lite-terminal.xml" to "<idea-plugin/>",
        descriptor("<depends optional=\"true\" config-file=\"<ref>lite-terminal.xml\">org.jetbrains.plugins.terminal</depends>"),
    )

    fun `test find usages of a class lists the descriptor`() {
        myFixture.addFileToProject("src/me/x/Foo.java", "package me.x;\npublic class Foo {}")
        myFixture.addFileToProject(
            "META-INF/plugin.xml",
            "<idea-plugin><extensions><x implementationClass=\"me.x.Foo\"/></extensions></idea-plugin>",
        )
        val cls = JavaPsiFacade.getInstance(project).findClass("me.x.Foo", GlobalSearchScope.projectScope(project))!!
        assertEquals(listOf("plugin.xml"), ReferencesSearch.search(cls).findAll().map { it.element.containingFile.name })
    }

    fun `test renaming a class renames its last name only`() {
        myFixture.addFileToProject("src/me/x/Foo.java", "package me.x;\npublic class Foo {}")
        val descriptor = myFixture.addFileToProject(
            "META-INF/plugin.xml",
            "<idea-plugin><extensions><x implementationClass=\"me.x.Foo\"/></extensions></idea-plugin>",
        )
        val cls = JavaPsiFacade.getInstance(project).findClass("me.x.Foo", GlobalSearchScope.projectScope(project))!!
        myFixture.renameElement(cls, "Bar")
        assertEquals("<idea-plugin><extensions><x implementationClass=\"me.x.Bar\"/></extensions></idea-plugin>", descriptor.text)
    }

    /** S4 (SECURITY-REPORT.md): a long package name overflows the stack of the regex of the class names. */
    fun `test a long package name does not overflow the stack`() {
        val name = "a.".repeat(5_000) + "B"
        assertEquals(List(5_000) { "a" }.joinToString(".") to listOf("B"), PluginDescriptors.className(name))
    }
}
