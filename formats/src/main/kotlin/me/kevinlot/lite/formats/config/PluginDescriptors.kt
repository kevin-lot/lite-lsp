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
import me.kevinlot.lite.core.LinkPath
import me.kevinlot.lite.core.PackageName
import me.kevinlot.lite.formats.group

/** A class in the package [pkg]: its [names] are the outer classes, then its own. */
data class ClassName(
    val pkg: PackageName,
    val names: List<String>,
)

/** A class written in full: resolved among the project's sources; renamed on its last name only. */
class DescriptorClassReference(
    value: XmlAttributeValue,
    range: TextRange,
    private val pkg: PackageName,
    private val name: String,
) : PsiPolyVariantReferenceBase<XmlAttributeValue>(
    value,
    range,
    true,
) {
    private companion object {
        val RESOLVER = ResolveCache.PolyVariantResolver<DescriptorClassReference> { ref, _ ->
            val classes = PluginDescriptors.classes(ref.element, ref.pkg, ref.name)
            PsiElementResolveResult.createResults(classes)
        }
    }

    override fun handleElementRename(newElementName: String): PsiElement {
        val last = TextRange(
            rangeInElement.endOffset - name.length,
            rangeInElement.endOffset,
        )
        return ElementManipulators.handleContentChange(element, last, newElementName)
    }

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        return ResolveCache
            .getInstance(element.project)
            .resolveWithCaching(this, RESOLVER, false, incompleteCode)
    }
}

/** A descriptor named by its path: renamed on its file name only. */
class DescriptorFileReference(
    value: XmlAttributeValue,
    range: TextRange,
    private val path: LinkPath,
) : PsiPolyVariantReferenceBase<XmlAttributeValue>(
    value,
    range,
    true,
) {
    override fun handleElementRename(newElementName: String): PsiElement {
        val last = TextRange(
            rangeInElement.endOffset - path.name.length,
            rangeInElement.endOffset,
        )
        return ElementManipulators.handleContentChange(element, last, newElementName)
    }

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        val descriptors = PluginDescriptors.descriptors(element.containingFile, path)
        return PsiElementResolveResult.createResults(descriptors)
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
                    val range = TextRange.from(
                        value.valueTextRange.startOffset - value.textRange.startOffset,
                        text.length,
                    )
                    if (isFileAttribute(attribute)) return arrayOf(DescriptorFileReference(
                        value,
                        range,
                        LinkPath(text),
                    ))
                    val (pkg, names) = PluginDescriptors.className(text) ?: return PsiReference.EMPTY_ARRAY
                    val reference = DescriptorClassReference(value, range, pkg, names.last())
                    return arrayOf(reference)
                }
            },
        )
    }

    /** `<xi:include href="…">`, `<depends config-file="…">`. */
    private fun isFileAttribute(attribute: XmlAttribute): Boolean {
        val tag = attribute.parent ?: return false
        return (attribute.name == "href" && tag.localName == "include")
            || (attribute.name == "config-file" && tag.name == "depends")
    }
}

/*
 * IntelliJ plugin descriptors (`<idea-plugin>`, XML PSI, see lite-xml.xml): a full class name → its declaration in the
 * project. `xi:include href` and `depends config-file` → the descriptor. A platform or library class has no target.
 */
object PluginDescriptors {
    /**
     * `me.x.Foo`, `me.x.Outer$Inner`: a lower-case package, then classes. Possessive groups keep no stack frame per
     * turn. A package of 5 000 parts overflowed the stack. A lower-case part never starts a class, so no match changes.
     */
    private val CLASS = Regex("""[a-z_]\w*(?:\.[a-z_]\w*)*+(?:\.[A-Z]\w*)(?:[.$][A-Z]\w*)*+""")
    private val PACKAGE = Regex(
        """^[ \t]*package\s+([\w.]+)""",
        RegexOption.MULTILINE,
    )

    /** The declarations of class [name] in package [pkg] among the project's sources (Kotlin, Java…). */
    fun classes(
        anchor: PsiElement,
        pkg: PackageName,
        name: String,
    ): List<PsiElement> {
        val project = anchor.project
        val declaration = Regex("""\b(?:class|interface|object|enum|record)\s+(${Regex.escape(name)})\b""")
        val found = mutableListOf<PsiElement>()
        val scope = GlobalSearchScope.projectScope(project)
        PsiSearchHelper
            .getInstance(project)
            .processAllFilesWithWord(
                name,
                scope,
                { file ->
                    val text = file.text
                    if (PACKAGE.find(text)?.groupValues?.get(1) == pkg.value) {
                        declaration
                            .findAll(text)
                            .forEach {
                                val start = it
                                    .group(1)
                                    .range
                                    .first
                                found += named(file, start)
                            }
                    }
                    true
                },
                true,
            )
        return found.distinct()
    }

    /** The class that [value] names, or null. */
    fun className(value: String): ClassName? {
        if (!CLASS.matches(value)) return null
        val parts = value.split('.', '$')
        val first = parts.indexOfFirst { it.first().isUpperCase() }
        return ClassName(
            PackageName(parts.take(first).joinToString(".")),
            parts.drop(first),
        )
    }

    /**
     * The descriptors a `href` or a `config-file` names: by path from the descriptor, else any `META-INF` file of the
     * project.
     */
    fun descriptors(
        anchor: PsiFile,
        path: LinkPath,
    ): List<PsiFile> {
        val relative = path
            .value
            .takeIf { !it.startsWith("/") }
            ?.let { anchor.originalFile.virtualFile?.parent?.findFileByRelativePath(it) }
        if (relative != null) {
            val file = anchor
                .manager
                .findFile(relative)
            return listOfNotNull(file)
        }
        val suffix = if (path.value.startsWith("/")) path.value else "/META-INF/$path"
        val scope = GlobalSearchScope.projectScope(anchor.project)
        val files = FilenameIndex.getVirtualFilesByName(path.name, scope)
        return files
            .filter { it.path.endsWith(suffix) }
            .mapNotNull { anchor.manager.findFile(it) }
    }

    fun isDescriptor(file: PsiFile?): Boolean {
        return (file as? XmlFile)?.rootTag?.name == "idea-plugin"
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
}
