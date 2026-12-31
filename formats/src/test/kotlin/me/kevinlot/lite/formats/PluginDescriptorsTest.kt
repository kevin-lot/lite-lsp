package me.kevinlot.lite.formats

import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.xml.XmlAttributeValue
import me.kevinlot.lite.core.PackageName
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.firstOf
import me.kevinlot.lite.formats.config.ClassName
import me.kevinlot.lite.formats.config.DescriptorClassReference
import me.kevinlot.lite.formats.config.PluginDescriptors
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** IntelliJ plugin descriptors: Ctrl/Cmd+Click to the classes and descriptors they name. */
@RunWith(JUnit4::class)
class PluginDescriptorsTest : FmtTestCase() {
    private val foo = TestFile(
        "src/me/x/Foo.java",
        "package me.x;\npublic class <def>Foo {}\nclass Second {}",
    )

    @Test
    fun `a class of another package has no target`() {
        resolve.none(
            foo,
            descriptor("<extensions><x implementationClass=\"me.y.<ref>Foo\"/></extensions>"),
        )
    }

    @Test
    fun `a class written in full`() {
        resolve.check(
            foo,
            descriptor("<extensions><x implementationClass=\"me.x.<ref>Foo\"/></extensions>"),
        )
    }

    @Test
    fun `a click on its package leads to the class too`() {
        resolve.check(
            foo,
            descriptor("<applicationListeners><listener class=\"<ref>me.x.Foo\" topic=\"me.x.Foo\"/></applicationListeners>"),
        )
    }

    /** A long package name must not overflow the stack of the regex of the class names. */
    @Test
    fun `a long package name does not overflow the stack`() {
        val name = "a.".repeat(5_000) + "B"
        val pkg = PackageName(List(5_000) { "a" }.joinToString("."))
        assertEquals(
            ClassName(pkg, listOf("B")),
            PluginDescriptors.className(name),
        )
    }

    @Test
    fun `a nested class`() {
        resolve.check(
            TestFile(
                "src/me/x/Outer.java",
                "package me.x;\npublic class Outer { public static class <def>Inner {} }",
            ),
            descriptor("<extensions><x implementationClass=\"me.x.Outer\$<ref>Inner\"/></extensions>"),
        )
    }

    @Test
    fun `a platform class has no target and no error`() {
        val text = (
            "<idea-plugin><projectListeners><listener "
            + "topic=\"com.intellij.openapi.<ref>Unknown\"/></projectListeners></idea-plugin>"
        )
        resolve.none(TestFile("META-INF/plugin.xml", text))
        myFixture.checkHighlighting()
    }

    @Test
    fun `a second class of a file`() {
        resolve.check(
            TestFile(
                "src/me/x/Foo.java",
                "package me.x;\npublic class Foo {}\nclass <def>Second {}",
            ),
            descriptor("<extensions><x implementation=\"me.x.<ref>Second\"/></extensions>"),
        )
    }

    @Test
    fun `an include from the root of the resources`() {
        resolve.toFile(
            "resources/META-INF/lite-rust.xml",
            TestFile(
                "resources/META-INF/lite-rust.xml",
                "<idea-plugin/>",
            ),
            descriptor(
                "<xi:include xmlns:xi=\"http://www.w3.org/2001/XInclude\" href=\"/META-INF/<ref>lite-rust.xml\" "
                + "xpointer=\"xpointer(/idea-plugin/*)\"/>",
            ),
        )
    }

    @Test
    fun `an optional dependency's config file`() {
        resolve.toFile(
            "terminal/META-INF/lite-terminal.xml",
            TestFile(
                "terminal/META-INF/lite-terminal.xml",
                "<idea-plugin/>",
            ),
            descriptor(
                "<depends optional=\"true\" "
                + "config-file=\"<ref>lite-terminal.xml\">org.jetbrains.plugins.terminal</depends>",
            ),
        )
    }

    /** The Java plugin links a full name to a Java class in any XML file itself: none of the links is Lite's here. */
    @Test
    fun `an xml file that is no descriptor has no links of Lite`() {
        myFixture.addFileToProject(
            "src/me/x/Foo.java",
            "package me.x;\npublic class Foo {}",
        )
        val file = myFixture.addFileToProject(
            "conf/beans.xml",
            "<beans><bean implementation=\"me.x.Foo\"/></beans>",
        )
        val value = file.firstOf<XmlAttributeValue>()
        assertEmpty(value.references.filterIsInstance<DescriptorClassReference>())
    }

    @Test
    fun `find usages of a class lists the descriptor`() {
        myFixture.addFileToProject(
            "src/me/x/Foo.java",
            "package me.x;\npublic class Foo {}",
        )
        myFixture.addFileToProject(
            "META-INF/plugin.xml",
            "<idea-plugin><extensions><x implementationClass=\"me.x.Foo\"/></extensions></idea-plugin>",
        )
        val cls = JavaPsiFacade
            .getInstance(project)
            .findClass(
                "me.x.Foo",
                GlobalSearchScope.projectScope(project),
            )
            ?: error("no class me.x.Foo")
        assertEquals(
            listOf("plugin.xml"),
            ReferencesSearch.search(cls).findAll().map { it.element.containingFile.name },
        )
    }

    @Test
    fun `plain words and plugin ids are not classes`() {
        resolve.noReference(descriptor(
            "<extensions><x language=\"<ref>JSON\" id=\"me.kevinlot.lite\"/></extensions>",
        ))
    }

    @Test
    fun `renaming a class renames its last name only`() {
        myFixture.addFileToProject(
            "src/me/x/Foo.java",
            "package me.x;\npublic class Foo {}",
        )
        val descriptor = myFixture.addFileToProject(
            "META-INF/plugin.xml",
            "<idea-plugin><extensions><x implementationClass=\"me.x.Foo\"/></extensions></idea-plugin>",
        )
        val cls = JavaPsiFacade
            .getInstance(project)
            .findClass(
                "me.x.Foo",
                GlobalSearchScope.projectScope(project),
            )
            ?: error("no class me.x.Foo")
        myFixture.renameElement(cls, "Bar")
        assertEquals(
            "<idea-plugin><extensions><x implementationClass=\"me.x.Bar\"/></extensions></idea-plugin>",
            descriptor.text,
        )
    }

    private fun descriptor(body: String): TestFile {
        return TestFile(
            "META-INF/plugin.xml",
            "<idea-plugin>\n$body\n</idea-plugin>",
        )
    }
}
