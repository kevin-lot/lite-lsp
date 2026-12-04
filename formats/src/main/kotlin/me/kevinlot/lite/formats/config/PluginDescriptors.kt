package me.kevinlot.lite.formats.config

import com.intellij.openapi.util.TextRange
import com.intellij.patterns.XmlPatterns
import com.intellij.psi.ElementManipulators
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiPolyVariantReferenceBase
import com.intellij.psi.PsiReference
import com.intellij.psi.PsiReferenceContributor
import com.intellij.psi.PsiReferenceProvider
import com.intellij.psi.PsiReferenceRegistrar
import com.intellij.psi.ResolveResult
import com.intellij.psi.impl.source.resolve.ResolveCache
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.PsiSearchHelper
import com.intellij.psi.xml.XmlAttribute
import com.intellij.psi.xml.XmlAttributeValue
import com.intellij.psi.xml.XmlFile
import com.intellij.util.ProcessingContext

/*
 * IntelliJ plugin descriptors: an XML file whose root is `<idea-plugin>` (the XML plugin's PSI, loaded with it, see
 * lite-xml.xml). Ctrl/Cmd+Click from a class written in full (`implementationClass="me.x.Foo"`) to its declaration
 * among the project's sources, in any language, and from `xi:include href` or `depends config-file` to the descriptor
 * it names. A platform or library class has no target.
 */
object PluginDescriptors {
    /**
     * `me.x.Foo`, `me.x.Outer.Inner`, `me.x.Outer$Inner`: a package in lower case, then classes. The groups are possessive
     * (`*+`): java.util.regex then keeps no stack frame for each turn, and a package of 5 000 parts overflowed the stack
     * (SECURITY-REPORT.md, S4). A part in lower case never starts like a class, so giving one back changes no match.
     */
    private val CLASS = Regex("""[a-z_]\w*(?:\.[a-z_]\w*)*+(?:\.[A-Z]\w*)(?:[.$][A-Z]\w*)*+""")
    private val PACKAGE = Regex("""^[ \t]*package\s+([\w.]+)""", RegexOption.MULTILINE)

    fun isDescriptor(file: PsiFile?): Boolean = (file as? XmlFile)?.rootTag?.name == "idea-plugin"

    /** [value] names a class: the package and the class names, or null. */
    fun className(value: String): Pair<String, List<String>>? {
        if (!CLASS.matches(value)) return null
        val parts = value.split('.', '$')
        val first = parts.indexOfFirst { it.first().isUpperCase() }
        return parts.take(first).joinToString(".") to parts.drop(first)
    }

    /** The declarations of class [name] in package [pkg] among the project's sources (Kotlin, Java…). */
    fun classes(
        anchor: PsiElement,
        pkg: String,
        name: String,
    ): List<PsiElement> {
        val project = anchor.project
        val declaration = Regex("""\b(?:class|interface|object|enum|record)\s+(${Regex.escape(name)})\b""")
        val found = mutableListOf<PsiElement>()
        PsiSearchHelper.getInstance(project).processAllFilesWithWord(name, GlobalSearchScope.projectScope(project), { file ->
            val text = file.text
            if (PACKAGE.find(text)?.groupValues?.get(1) == pkg) {
                declaration.findAll(text).forEach { found += named(file, it.groups[1]!!.range.first) }
            }
            true
        }, true)
        return found.distinct()
    }

    /** The named element whose name starts at [offset] in [file], else the token there. */
    private fun named(
        file: PsiFile,
        offset: Int,
    ): PsiElement {
        val leaf = file.findElementAt(offset) ?: return file
        val owner = generateSequence(leaf) { it.parent }
            .takeWhile { it !is PsiFile }
            .firstOrNull { it is PsiNameIdentifierOwner && it.nameIdentifier?.textRange?.startOffset == offset }
        return owner ?: leaf
    }

    /** The descriptors a `href` or a `config-file` names: by path from the descriptor, else any `META-INF` file of the project. */
    fun descriptors(
        anchor: PsiFile,
        path: String,
    ): List<PsiFile> {
        val relative = path.takeIf { !it.startsWith("/") }?.let { anchor.originalFile.virtualFile?.parent?.findFileByRelativePath(it) }
        if (relative != null) return listOfNotNull(anchor.manager.findFile(relative))
        val name = path.substringAfterLast('/')
        val suffix = if (path.startsWith("/")) path else "/META-INF/$path"
        val files = FilenameIndex.getVirtualFilesByName(name, GlobalSearchScope.projectScope(anchor.project))
        return files.filter { it.path.endsWith(suffix) }.mapNotNull { anchor.manager.findFile(it) }
    }
}

class PluginDescriptorContributor : PsiReferenceContributor() {
    override fun registerReferenceProviders(registrar: PsiReferenceRegistrar) {
        registrar.registerReferenceProvider(
            XmlPatterns.xmlAttributeValue(),
            object : PsiReferenceProvider() {
                override fun getReferencesByElement(
                    element: PsiElement,
                    context: ProcessingContext,
                ): Array<PsiReference> {
                    val value = element as XmlAttributeValue
                    if (!PluginDescriptors.isDescriptor(value.containingFile)) return PsiReference.EMPTY_ARRAY
                    val attribute = value.parent as? XmlAttribute ?: return PsiReference.EMPTY_ARRAY
                    val text = value.value
                    val range = TextRange.from(value.valueTextRange.startOffset - value.textRange.startOffset, text.length)
                    if (isFileAttribute(attribute)) return arrayOf(DescriptorFileReference(value, range, text))
                    val (pkg, names) = PluginDescriptors.className(text) ?: return PsiReference.EMPTY_ARRAY
                    return arrayOf(DescriptorClassReference(value, range, pkg, names.last()))
                }
            },
        )
    }

    /** `<xi:include href="…">`, `<depends config-file="…">`. */
    private fun isFileAttribute(attribute: XmlAttribute): Boolean {
        val tag = attribute.parent ?: return false
        return (attribute.name == "href" && tag.localName == "include") || (attribute.name == "config-file" && tag.name == "depends")
    }
}

/** A class written in full: resolved among the project's sources; renamed on its last name only. */
class DescriptorClassReference(
    value: XmlAttributeValue,
    range: TextRange,
    private val pkg: String,
    private val name: String,
) : PsiPolyVariantReferenceBase<XmlAttributeValue>(value, range, true) {
    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        return ResolveCache.getInstance(element.project).resolveWithCaching(this, RESOLVER, false, incompleteCode)
    }

    override fun handleElementRename(newElementName: String): PsiElement {
        val last = TextRange(rangeInElement.endOffset - name.length, rangeInElement.endOffset)
        return ElementManipulators.handleContentChange(element, last, newElementName)
    }

    private companion object {
        val RESOLVER = ResolveCache.PolyVariantResolver<DescriptorClassReference> { ref, _ ->
            PsiElementResolveResult.createResults(PluginDescriptors.classes(ref.element, ref.pkg, ref.name))
        }
    }
}

/** A descriptor named by its path: renamed on its file name only. */
class DescriptorFileReference(
    value: XmlAttributeValue,
    range: TextRange,
    private val path: String,
) : PsiPolyVariantReferenceBase<XmlAttributeValue>(value, range, true) {
    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        return PsiElementResolveResult.createResults(PluginDescriptors.descriptors(element.containingFile, path))
    }

    override fun handleElementRename(newElementName: String): PsiElement {
        val name = path.substringAfterLast('/')
        val last = TextRange(rangeInElement.endOffset - name.length, rangeInElement.endOffset)
        return ElementManipulators.handleContentChange(element, last, newElementName)
    }
}
